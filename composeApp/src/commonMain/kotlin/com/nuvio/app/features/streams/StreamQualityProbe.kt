package com.nuvio.app.features.streams

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.core.network.createApiHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource

/**
 * Sondagem de qualidade real (Lotes 3–4): o cartão pode declarar 1080p e a
 * variante real ser 360p (casos Rubi e Opala no celular do Davi). Para HLS,
 * lê a playlist master e pega a maior RESOLUTION das variantes; para MP4
 * direto, lê o tkhd (começo ou fim do arquivo, faststart ou não). O que não
 * dá pra provar fica como não verificado e a ordenação trata declarado sem
 * prova como valendo menos que provado igual.
 *
 * Lote 4 — por que a sondagem do Lote 3 quase nunca rodava: o lote vivia num
 * LaunchedEffect(result) na composição. Cada recompute (inclusive o
 * disparado pelos primeiros resultados da própria sondagem) cancelava o
 * lote em andamento, e a chave "já sondei este conjunto" já marcada impedia
 * redisparar — só sobreviviam as respostas mais rápidas. Agora a sondagem
 * roda num escopo próprio, fora da composição: quem chama só enfileira
 * (enqueue é barato e deduplica), e o lote nunca é cancelado por recompute.
 * Sonda a lista inteira (topo primeiro), com nova tentativa em falha
 * transitória e cache de falha com validade curta.
 */
internal object StreamQualityProbe {
    private const val MAX_CONCURRENT = 12
    // Master + playlist da variante + segmento na mesma tentativa.
    private const val PROBE_TIMEOUT_MS = 10_000L
    // Segmento: janela maior p/ achar o SPS (pode vir depois de áudio/PAT).
    private const val SEGMENT_BYTES = 1024 * 1024
    private const val RETRY_DELAY_MS = 800L
    private const val MAX_BODY_BYTES = 256 * 1024
    private const val TAIL_BYTES = 512 * 1024
    private const val MAX_REDIRECTS = 4
    private const val CACHE_LIMIT = 1_000
    private const val FAILURE_TTL_MS = 2 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val semaphore = Semaphore(MAX_CONCURRENT)
    private val mutex = Mutex()
    private val inFlight = mutableSetOf<String>()
    private val failureMarks = mutableMapOf<String, TimeSource.Monotonic.ValueTimeMark>()

    // Contadores diagnósticos do lote corrente (log ao drenar).
    private var batchDispatched = 0
    private var batchOk = 0
    private val batchFailures = mutableMapOf<String, Int>()

    /** url -> linhas reais provadas; null = sondado e não provado. */
    private val _results = MutableStateFlow<Map<String, Int?>>(emptyMap())
    val results: StateFlow<Map<String, Int?>> = _results.asStateFlow()

    /** URLs com sondagem em andamento (selo "verificando…" no topo). */
    private val _pending = MutableStateFlow<Set<String>>(emptySet())
    val pending: StateFlow<Set<String>> = _pending.asStateFlow()

    /** url -> bitrate real medido (Mbps); ausente = não medido. */
    private val _bitrates = MutableStateFlow<Map<String, Double>>(emptyMap())
    val bitrates: StateFlow<Map<String, Double>> = _bitrates.asStateFlow()

    fun verifiedLines(stream: StreamItem): Int? {
        val url = stream.playableDirectUrl ?: return null
        return _results.value[url]
    }

    /** Bitrate real medido da fonte, se a sondagem já mediu. */
    fun measuredMbps(stream: StreamItem): Double? {
        val url = stream.playableDirectUrl ?: return null
        return _bitrates.value[url]
    }

    /**
     * Sondado e falhou (sem prova registrada): na sondagem precisa essa
     * fonte não volta a ser tentada na mesma sessão nem mantém o topo
     * pela qualidade declarada — o ranking a rebaixa (ver
     * SmartStreamRanking.rankForAutoPlay). Provou qualidade sem medir
     * bitrate não é falha: resultado não-nulo.
     */
    fun probeFailed(stream: StreamItem): Boolean {
        val url = stream.playableDirectUrl ?: return false
        val results = _results.value
        return results.containsKey(url) && results[url] == null
    }

    fun isProbed(stream: StreamItem): Boolean {
        val url = stream.playableDirectUrl ?: return false
        return _results.value.containsKey(url)
    }

    fun isPending(stream: StreamItem): Boolean {
        val url = stream.playableDirectUrl ?: return false
        return url in _pending.value
    }

    /** Fonte direta sondável (selo de melhor só se firma com prova dela). */
    fun isProbeable(stream: StreamItem): Boolean = probeableUrl(stream) != null

    private fun probeableUrl(stream: StreamItem): String? {
        val url = stream.playableDirectUrl ?: return null
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        if (stream.isTorrentStream || stream.shouldOpenExternally) return null
        return url
    }

    /**
     * Enfileira a sondagem de TODAS as fontes diretas ainda não provadas, na
     * ordem recebida (quem chama passa o topo ordenado primeiro). Barato de
     * chamar a cada recompute: deduplica por URL, ignora quem já está em
     * andamento ou provado, e falha recente só volta a sondar após o TTL.
     */
    fun enqueue(streams: List<StreamItem>) {
        val candidates = streams
            .mapNotNull { stream -> probeableUrl(stream)?.let { url -> stream to url } }
            .distinctBy { it.second }
        if (candidates.isEmpty()) return
        scope.launch {
            val toProbe = mutex.withLock {
                candidates.filter { (_, url) ->
                    when {
                        url in inFlight -> false
                        _results.value[url] != null -> false
                        else -> {
                            val failedAt = failureMarks[url]
                            failedAt == null ||
                                failedAt.elapsedNow().inWholeMilliseconds >= FAILURE_TTL_MS
                        }
                    }
                }.also { selected ->
                    selected.forEach { inFlight += it.second }
                    if (selected.isNotEmpty()) {
                        batchDispatched += selected.size
                        _pending.update { it + selected.map { pair -> pair.second } }
                    }
                }
            }
            toProbe.forEach { (stream, url) ->
                scope.launch { probeAndRecord(stream, url) }
            }
        }
    }

    /**
     * Sondagem precisa antes da escolha automática (Lote 2, Frente 2):
     * dispara a sondagem das candidatas (mesmo caminho/cache do enqueue,
     * prova no segmento) e espera até todas responderem, o teto de tempo
     * estourar ou [isCancelled] virar true — o que vier primeiro.
     * Cancelar/timeout só para de esperar: quem já foi disparado termina
     * em segundo plano e alimenta o cache (bounded pelo teto de fontes),
     * e quem chama escolhe com o que já tem. Nunca lança por falha de
     * fonte: falha vira "sem prova", como na sondagem comum.
     * [onProgress] recebe (respondidas, total) a cada mudança.
     */
    suspend fun probePrecisely(
        streams: List<StreamItem>,
        timeoutMs: Long,
        onProgress: (done: Int, total: Int) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        val candidates = streams
            .mapNotNull { stream -> probeableUrl(stream)?.let { url -> stream to url } }
            .distinctBy { it.second }
        val total = candidates.size
        if (total == 0) {
            onProgress(0, 0)
            return
        }
        val urls = candidates.map { it.second }.toSet()
        // Respondida = saiu do pendente com resultado registrado (prova,
        // bitrate ou falha — record sempre grava a chave). Só lê flows,
        // sem tocar nos mapas internos fora do mutex.
        fun doneCount(): Int = urls.count { url ->
            url !in _pending.value &&
                (_results.value.containsKey(url) || _bitrates.value.containsKey(url))
        }
        // Bitrate já medido em cache ou falha recente: não redispara.
        // Qualidade provada sem bitrate ainda entra: medir o bitrate é
        // metade do ponto da sondagem precisa (teto de Mbps).
        val toProbe = mutex.withLock {
            candidates.filter { (_, url) ->
                when {
                    url in inFlight -> false
                    _bitrates.value.containsKey(url) -> false
                    else -> {
                        val failedAt = failureMarks[url]
                        failedAt == null ||
                            failedAt.elapsedNow().inWholeMilliseconds >= FAILURE_TTL_MS
                    }
                }
            }.also { selected ->
                selected.forEach { inFlight += it.second }
                if (selected.isNotEmpty()) {
                    batchDispatched += selected.size
                    _pending.update { it + selected.map { pair -> pair.second } }
                }
            }
        }
        toProbe.forEach { (stream, url) ->
            // Precisa é uma tentativa só: repetir fonte que já falhou
            // (Veyra Cinema 3x no celular, 2026-12-26) só atrasa o play;
            // quem falhou é rebaixado no ranking, não tentado de novo.
            scope.launch { probeAndRecord(stream, url, retryOnFailure = false) }
        }
        val deadlineMark = TimeSource.Monotonic.markNow()
        var lastDone = -1
        while (true) {
            val done = doneCount()
            if (done != lastDone) {
                lastDone = done
                onProgress(done, total)
            }
            if (done >= total) return
            if (isCancelled()) return
            if (deadlineMark.elapsedNow().inWholeMilliseconds >= timeoutMs) return
            delay(150L)
        }
    }

    private suspend fun probeAndRecord(
        stream: StreamItem,
        url: String,
        retryOnFailure: Boolean = true,
    ) {
        var outcome: ProbeOutcome = ProbeOutcome.Failed("erro")
        try {
            semaphore.withPermit {
                val client = createApiHttpClient()
                try {
                    outcome = attempt(client, stream, url)
                    if (retryOnFailure && outcome is ProbeOutcome.Failed && outcome.retryable) {
                        val measuredBeforeRetry = outcome.measuredMbps
                        delay(RETRY_DELAY_MS)
                        val retried = attempt(client, stream, url)
                        // Bitrate medido na 1ª tentativa não se perde se a
                        // 2ª provar qualidade sem medir de novo.
                        outcome = when (retried) {
                            is ProbeOutcome.Proved ->
                                if (retried.measuredMbps != null) retried
                                else retried.copy(measuredMbps = measuredBeforeRetry)
                            is ProbeOutcome.Failed ->
                                if (retried.measuredMbps != null) retried
                                else retried.copy(measuredMbps = measuredBeforeRetry)
                        }
                    }
                } finally {
                    client.close()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            outcome = ProbeOutcome.Failed("excecao", retryable = true)
        }
        val lines = (outcome as? ProbeOutcome.Proved)?.lines
        record(url, lines, outcome.measuredMbps)
        mutex.withLock {
            inFlight -= url
            _pending.update { it - url }
            if (lines != null) {
                batchOk++
                if (outcome.measuredMbps != null) {
                    failureMarks.remove(url)
                } else {
                    // Provou qualidade mas não mediu bitrate: marca pra
                    // sondagem precisa não remediar a mesma fonte em loop
                    // dentro do TTL (a comum já pula quem provou).
                    failureMarks[url] = TimeSource.Monotonic.markNow()
                }
            } else {
                val reason = (outcome as? ProbeOutcome.Failed)?.reason ?: "sem-prova"
                // Por addon+motivo: dá pra ver se um addon inteiro (ex.:
                // King Cine) está falhando e por quê, sem expor URL/token.
                val key = "${stream.addonName}|$reason"
                batchFailures[key] = (batchFailures[key] ?: 0) + 1
                failureMarks[url] = TimeSource.Monotonic.markNow()
            }
            if (inFlight.isEmpty() && batchDispatched > 0) {
                InAppLogger.info(
                    "SmartStreams",
                    "sondagem qualidade: disparadas=$batchDispatched ok=$batchOk " +
                        "falhas=${batchFailures.entries.joinToString(",") { "${it.key}:${it.value}" }}",
                )
                batchDispatched = 0
                batchOk = 0
                batchFailures.clear()
            }
        }
    }

    private suspend fun attempt(client: HttpClient, stream: StreamItem, url: String): ProbeOutcome {
        return try {
            withTimeoutOrNull(PROBE_TIMEOUT_MS) { probeOne(client, stream, url) }
                ?: ProbeOutcome.Failed("timeout", retryable = true)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            ProbeOutcome.Failed("rede", retryable = true)
        }
    }

    private sealed interface ProbeOutcome {
        /** Bitrate real medido nesta tentativa, quando deu pra medir. */
        val measuredMbps: Double?

        data class Proved(
            val lines: Int,
            override val measuredMbps: Double? = null,
        ) : ProbeOutcome

        data class Failed(
            val reason: String,
            val retryable: Boolean = false,
            override val measuredMbps: Double? = null,
        ) : ProbeOutcome
    }

    private fun record(url: String, lines: Int?, measuredMbps: Double? = null) {
        _results.update { current ->
            if (current[url] != null && lines == null) {
                current
            } else {
                val next = LinkedHashMap(current)
                if (next.size >= CACHE_LIMIT && url !in next) next.remove(next.keys.first())
                next[url] = lines
                next
            }
        }
        val mbps = measuredMbps?.takeIf { it > 0.0 && it.isFinite() } ?: return
        _bitrates.update { current ->
            if (current[url] == mbps) {
                current
            } else {
                val next = LinkedHashMap(current)
                if (next.size >= CACHE_LIMIT && url !in next) next.remove(next.keys.first())
                next[url] = mbps
                next
            }
        }
    }

    private suspend fun probeOne(
        client: HttpClient,
        stream: StreamItem,
        startUrl: String,
    ): ProbeOutcome {
        // Fragmento (#video.m3u8) é dica pro player, não vai pro servidor.
        var url = startUrl.substringBefore('#')
        var useRange = !isHlsUrl(url)
        repeat(MAX_REDIRECTS + 1) {
            val response = client.get(url) {
                stream.behaviorHints.proxyHeaders?.request?.forEach { (name, value) ->
                    header(name, value)
                }
                if (useRange) header(HttpHeaders.Range, "bytes=0-${MAX_BODY_BYTES - 1}")
            }
            when (response.status.value) {
                in 300..399 -> {
                    val location = response.headers[HttpHeaders.Location]
                        ?: return ProbeOutcome.Failed("redirect-sem-destino")
                    url = resolveRedirect(url, location)
                        ?: return ProbeOutcome.Failed("redirect-invalido")
                    useRange = !isHlsUrl(url)
                }
                416 -> {
                    // Servidor não aceita Range: tenta de novo sem, lendo só
                    // os primeiros bytes do corpo.
                    if (!useRange) return ProbeOutcome.Failed("http-416")
                    useRange = false
                }
                in 200..299 -> {
                    val bytes = readBounded(response, MAX_BODY_BYTES)
                    if (looksLikePlaylist(bytes)) {
                        // A RESOLUTION da master pode mentir (Opala/AnimeFire:
                        // master declara 1920x1080, segmento real é 480p).
                        // Playlist SÓ prova no segmento da maior variante:
                        // a RESOLUTION declarada NÃO é prova (fix4 — como
                        // reserva ela contava provada=1080, sem selo real,
                        // e a Opala ganhava do Citrino provado no segmento;
                        // de quebra, toda fonte "provava" igual ao declarado
                        // e parecia que só ~3 tinham sido testadas).
                        val measurement = probePlaylistSegment(client, stream, url, bytes, depth = 0)
                        measurement.lines?.let {
                            return ProbeOutcome.Proved(it, measurement.measuredMbps)
                        }
                        return ProbeOutcome.Failed(
                            "segmento-sem-prova",
                            retryable = true,
                            measuredMbps = measurement.measuredMbps,
                        )
                    }
                    val total = totalSize(response)
                    parseProbedLines(bytes)?.let { lines ->
                        return ProbeOutcome.Proved(
                            lines,
                            measuredMbpsFromFile(total, parseMvhdDurationSeconds(bytes)),
                        )
                    }
                    // MP4 sem faststart: moov/tkhd no fim do arquivo.
                    if (total != null && total > MAX_BODY_BYTES && !looksLikePlaylist(bytes)) {
                        val tail = probeTail(client, stream, url, total)
                        tail?.lines?.let {
                            return ProbeOutcome.Proved(it, tail.measuredMbps)
                        }
                        return ProbeOutcome.Failed(
                            "sem-prova",
                            measuredMbps = tail?.measuredMbps,
                        )
                    }
                    return ProbeOutcome.Failed(
                        "sem-prova",
                        measuredMbps = measuredMbpsFromFile(
                            total,
                            parseMvhdDurationSeconds(bytes),
                        ),
                    )
                }
                429, in 500..599 -> return ProbeOutcome.Failed(
                    "http-${response.status.value}",
                    retryable = true,
                )
                else -> return ProbeOutcome.Failed("http-${response.status.value}")
            }
        }
        return ProbeOutcome.Failed("redirects-demais")
    }

    private suspend fun probeTail(
        client: HttpClient,
        stream: StreamItem,
        url: String,
        total: Long,
    ): ProbeMeasurement? {
        val start = (total - TAIL_BYTES).coerceAtLeast(0)
        val response = client.get(url) {
            stream.behaviorHints.proxyHeaders?.request?.forEach { (name, value) ->
                header(name, value)
            }
            header(HttpHeaders.Range, "bytes=$start-${total - 1}")
        }
        if (response.status.value !in 200..299) return null
        val bytes = readBounded(response, TAIL_BYTES)
        return ProbeMeasurement(
            lines = parseMp4TkhdHeight(bytes),
            measuredMbps = measuredMbpsFromFile(total, parseMvhdDurationSeconds(bytes)),
        )
    }

    /** Linhas provadas + bitrate medido de uma sondagem (qualquer um pode faltar). */
    private data class ProbeMeasurement(
        val lines: Int? = null,
        val measuredMbps: Double? = null,
    )

    private fun totalSize(response: HttpResponse): Long? {
        // Content-Range: bytes 0-262143/12345678
        response.headers[HttpHeaders.ContentRange]
            ?.substringAfter('/', "")
            ?.toLongOrNull()
            ?.let { return it }
        // 206 sem Content-Range: Content-Length é só o pedaço, não o total.
        if (response.status.value == 206) return null
        return response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
    }

    private fun isHlsUrl(url: String): Boolean =
        url.substringBefore('?').endsWith(".m3u8", ignoreCase = true)

    private fun looksLikePlaylist(bytes: ByteArray): Boolean =
        asciiText(bytes, minOf(bytes.size, 4096)).contains("#EXTM3U")

    private suspend fun readBounded(response: HttpResponse, limit: Int): ByteArray {
        val channel = response.bodyAsChannel()
        val buffer = ByteArray(limit)
        var total = 0
        while (total < limit) {
            // Timeout tem que liberar a vaga do semáforo: sem ensureActive,
            // leitura que não cancela vira zumbi segurando a concorrência.
            currentCoroutineContext().ensureActive()
            val count = channel.readAvailable(buffer, total, limit - total)
            if (count == -1) break
            if (count == 0) {
                delay(10)
                continue
            }
            total += count
        }
        return buffer.copyOf(total)
    }

    private fun resolveRedirect(base: String, location: String): String? {
        val trimmed = location.trim().substringBefore('#')
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
        val schemeEnd = base.indexOf("://")
        if (schemeEnd < 0) return null
        val authorityEnd = base.indexOf('/', schemeEnd + 3)
        val origin = if (authorityEnd < 0) base else base.substring(0, authorityEnd)
        return when {
            trimmed.startsWith("//") -> base.substring(0, schemeEnd) + ":" + trimmed
            trimmed.startsWith("/") -> origin + trimmed
            else -> {
                val pathEnd = base.lastIndexOf('/')
                if (pathEnd <= schemeEnd + 2) "$origin/$trimmed" else base.substring(0, pathEnd + 1) + trimmed
            }
        }
    }

    private val resolutionPattern = Regex("""RESOLUTION=(\d+)x(\d+)""", RegexOption.IGNORE_CASE)

    /**
     * Classe de qualidade por largura E altura: 3840x1600 é 4K (o Lote 4
     * lia só a altura e marcava "1080p real" no Aventurina), 1920x800 é
     * 1080p, 1280x536 é 720p. Sem cap de aparelho.
     */
    internal fun qualityClass(width: Int, height: Int): Int? {
        if (width !in 144..7680 || height !in 144..4320) return null
        return when {
            width >= 3800 || height >= 2000 -> 2160
            width >= 2500 || height >= 1400 -> 1440
            width >= 1800 || height >= 1000 -> 1080
            width >= 1200 || height >= 700 -> 720
            width >= 800 || height >= 470 -> 480
            else -> height
        }
    }

    /** Linhas reais a partir dos primeiros bytes: master HLS ou tkhd de MP4. */
    internal fun parseProbedLines(bytes: ByteArray): Int? {
        if (bytes.isEmpty()) return null
        if (looksLikePlaylist(bytes)) {
            val text = asciiText(bytes, bytes.size)
            // Maior variante da master (por área), sem cap.
            return resolutionPattern.findAll(text)
                .mapNotNull { match ->
                    val w = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
                    val h = match.groupValues[2].toIntOrNull() ?: return@mapNotNull null
                    qualityClass(w, h)?.let { cls -> (w.toLong() * h) to cls }
                }
                .maxByOrNull { it.first }?.second
        }
        return parseMp4TkhdHeight(bytes)
    }

    /**
     * Playlist: segue a maior variante (master) ou lê o init/primeiros
     * segmentos (variante única) e prova a resolução no tkhd (fMP4) ou no
     * SPS H.264 (TS/Annex B) — RESOLUTION/BANDWIDTH da master são só
     * declaração, nunca prova. Junto, mede o bitrate real do primeiro
     * segmento de mídia: tamanho total do segmento (Content-Range/
     * Content-Length, ou o corpo inteiro quando coube) ÷ duração do
     * #EXTINF dele. Sem tamanho ou sem duração, bitrate fica null —
     * nenhum número inventado.
     */
    private suspend fun probePlaylistSegment(
        client: HttpClient,
        stream: StreamItem,
        playlistUrl: String,
        playlistBytes: ByteArray,
        depth: Int,
    ): ProbeMeasurement {
        if (depth > 1) return ProbeMeasurement()
        val lines = asciiText(playlistBytes, playlistBytes.size).lines().map { it.trim() }
        // Master: maior variante por área declarada (BANDWIDTH desempata) —
        // é o segmento dela que tem que provar a qualidade anunciada.
        var bestVariant: String? = null
        var bestArea = -1L
        var bestBandwidth = -1L
        lines.forEachIndexed { index, line ->
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                val bandwidth = Regex("""BANDWIDTH=(\d+)""").find(line)
                    ?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                val area = resolutionPattern.find(line)?.let { match ->
                    val w = match.groupValues[1].toLongOrNull() ?: 0L
                    val h = match.groupValues[2].toLongOrNull() ?: 0L
                    w * h
                } ?: 0L
                val uri = lines.drop(index + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                if (uri != null && (area > bestArea || (area == bestArea && bandwidth >= bestBandwidth))) {
                    bestArea = area
                    bestBandwidth = bandwidth
                    bestVariant = uri
                }
            }
        }
        if (bestVariant != null) {
            val variantUrl = resolveRedirect(playlistUrl, bestVariant!!)
                ?: return ProbeMeasurement()
            val variantBytes = fetchBytes(client, stream, variantUrl, MAX_BODY_BYTES)
                ?: return ProbeMeasurement()
            if (!looksLikePlaylist(variantBytes)) {
                // Variante serviu mídia direto (sem playlist): prova nela.
                return ProbeMeasurement(
                    lines = parseMp4TkhdHeight(variantBytes)
                        ?: parseH264SpsLines(variantBytes),
                )
            }
            return probePlaylistSegment(client, stream, variantUrl, variantBytes, depth + 1)
        }
        // Variante única: init segment (fMP4) e/ou primeiros segmentos
        // (extensão disfarçada tipo .jpg não importa — lê os bytes). Tenta
        // até 3: o primeiro pode ser vinheta/áudio sem SPS legível.
        val mapUri = lines.firstOrNull { it.startsWith("#EXT-X-MAP") }
            ?.let { Regex("""URI="([^"]+)""").find(it)?.groupValues?.get(1) }
        val mediaSegments = playlistMediaSegments(lines)
        val segmentUris = listOfNotNull(mapUri) +
            mediaSegments.map { it.first }.take(3)
        var measuredMbps: Double? = null
        for (segmentUri in segmentUris.distinct()) {
            val segmentUrl = resolveRedirect(playlistUrl, segmentUri) ?: continue
            val fetched = fetchBytesWithSize(client, stream, segmentUrl, SEGMENT_BYTES)
                ?: continue
            val (segmentBytes, segmentTotalBytes) = fetched
            if (measuredMbps == null && segmentUri != mapUri) {
                val durationSeconds = mediaSegments
                    .firstOrNull { it.first == segmentUri }?.second
                measuredMbps = measuredMbpsFromBytes(segmentTotalBytes, durationSeconds)
            }
            val proved = parseMp4TkhdHeight(segmentBytes) ?: parseH264SpsLines(segmentBytes)
            if (proved != null) return ProbeMeasurement(proved, measuredMbps)
        }
        return ProbeMeasurement(measuredMbps = measuredMbps)
    }

    /**
     * Segmentos de mídia da playlist com a duração do #EXTINF de cada um
     * (uri -> segundos, null sem EXTINF legível), na ordem da playlist.
     */
    internal fun playlistMediaSegments(lines: List<String>): List<Pair<String, Double?>> {
        val segments = mutableListOf<Pair<String, Double?>>()
        var pendingDuration: Double? = null
        for (line in lines) {
            when {
                line.startsWith("#EXTINF:") -> {
                    pendingDuration = line.removePrefix("#EXTINF:")
                        .substringBefore(',')
                        .trim()
                        .toDoubleOrNull()
                        ?.takeIf { it > 0.0 && it.isFinite() }
                }
                line.isNotEmpty() && !line.startsWith("#") -> {
                    segments += line to pendingDuration
                    pendingDuration = null
                }
            }
        }
        return segments
    }

    /**
     * Bitrate medido: bytes reais ÷ duração real. Null fora da faixa
     * sã (segmento de vinheta/áudio ou duração errada não vira número).
     */
    internal fun measuredMbpsFromBytes(totalBytes: Long?, durationSeconds: Double?): Double? {
        val bytes = totalBytes?.takeIf { it > 0L } ?: return null
        val duration = durationSeconds?.takeIf { it > 0.0 && it.isFinite() } ?: return null
        val mbps = bytes * 8.0 / duration / 1_000_000.0
        return mbps.takeIf { it in 0.05..300.0 }
    }

    /** Bitrate de arquivo direto: tamanho total ÷ duração do mvhd. */
    internal fun measuredMbpsFromFile(totalBytes: Long?, durationSeconds: Double?): Double? =
        measuredMbpsFromBytes(totalBytes, durationSeconds)

    /**
     * Duração do MP4 pelo mvhd (timescale/duration), nos bytes já lidos
     * (começo ou cauda). Null sem mvhd legível ou fora da faixa sã.
     */
    internal fun parseMvhdDurationSeconds(bytes: ByteArray): Double? {
        var index = 0
        while (index + 8 <= bytes.size) {
            if (bytes[index] == 'm'.code.toByte() &&
                bytes[index + 1] == 'v'.code.toByte() &&
                bytes[index + 2] == 'h'.code.toByte() &&
                bytes[index + 3] == 'd'.code.toByte() &&
                index >= 4
            ) {
                val boxStart = index - 4
                val boxSize = readUInt32(bytes, boxStart)
                if (boxSize in 32..4096 && boxStart + boxSize <= bytes.size) {
                    val version = bytes[boxStart + 8].toInt() and 0xFF
                    val timescale: Long
                    val duration: Long
                    when (version) {
                        1 -> {
                            timescale = readUInt32(bytes, boxStart + 32).toLong() and 0xFFFFFFFFL
                            duration = (readUInt32(bytes, boxStart + 36).toLong() shl 32) or
                                (readUInt32(bytes, boxStart + 40).toLong() and 0xFFFFFFFFL)
                        }
                        0 -> {
                            timescale = readUInt32(bytes, boxStart + 20).toLong() and 0xFFFFFFFFL
                            duration = readUInt32(bytes, boxStart + 24).toLong() and 0xFFFFFFFFL
                        }
                        else -> return null
                    }
                    if (timescale <= 0L || duration <= 0L) return null
                    val seconds = duration.toDouble() / timescale.toDouble()
                    return seconds.takeIf { it in 30.0..21_600.0 }
                }
            }
            index++
        }
        return null
    }

    /** GET limitado com headers da stream e redirects manuais (segmento). */
    private suspend fun fetchBytes(
        client: HttpClient,
        stream: StreamItem,
        startUrl: String,
        limit: Int,
    ): ByteArray? = fetchBytesWithSize(client, stream, startUrl, limit)?.first

    /**
     * Igual ao [fetchBytes], mas devolve também o tamanho total do
     * recurso quando o servidor declara (Content-Range/Content-Length)
     * ou quando o corpo inteiro coube no limite. Null = tamanho
     * desconhecido, bitrate não se inventa.
     */
    private suspend fun fetchBytesWithSize(
        client: HttpClient,
        stream: StreamItem,
        startUrl: String,
        limit: Int,
    ): Pair<ByteArray, Long?>? {
        var url = startUrl.substringBefore('#')
        var useRange = true
        repeat(MAX_REDIRECTS + 2) {
            val response = client.get(url) {
                stream.behaviorHints.proxyHeaders?.request?.forEach { (name, value) ->
                    header(name, value)
                }
                if (useRange) header(HttpHeaders.Range, "bytes=0-${limit - 1}")
            }
            when (response.status.value) {
                in 300..399 -> {
                    val location = response.headers[HttpHeaders.Location] ?: return null
                    url = resolveRedirect(url, location) ?: return null
                }
                in 200..299 -> {
                    val bytes = readBounded(response, limit)
                    val total = totalSize(response)
                        ?: bytes.size.toLong().takeIf { bytes.size < limit }
                    return bytes to total
                }
                // CDN que recusa Range em segmento disfarçado: tenta sem
                // (a leitura continua limitada aos primeiros bytes).
                403, 416 -> {
                    if (!useRange) return null
                    useRange = false
                }
                else -> return null
            }
        }
        return null
    }

    /**
     * Resolução pelo SPS H.264 (NAL tipo 7) dentro de TS ou Annex B puro —
     * é a prova que sobra pra playlist de variante única sem RESOLUTION.
     */
    internal fun parseH264SpsLines(bytes: ByteArray): Int? {
        var index = 0
        while (index + 4 < bytes.size) {
            val startCode = when {
                bytes[index] == 0.toByte() && bytes[index + 1] == 0.toByte() &&
                    bytes[index + 2] == 1.toByte() -> 3
                bytes[index] == 0.toByte() && bytes[index + 1] == 0.toByte() &&
                    bytes[index + 2] == 0.toByte() && bytes[index + 3] == 1.toByte() -> 4
                else -> 0
            }
            if (startCode == 0) {
                index++
                continue
            }
            val nalStart = index + startCode
            // forbidden_zero_bit limpo + tipo 7: reduz falso SPS dentro do TS.
            if (nalStart < bytes.size && (bytes[nalStart].toInt() and 0x9F) == 7) {
                parseSpsNal(bytes, nalStart)?.let { return it }
            }
            index = nalStart + 1
        }
        return null
    }

    private fun parseSpsNal(bytes: ByteArray, nalStart: Int): Int? {
        // RBSP: remove emulation prevention (00 00 03 -> 00 00), teto 256 B.
        val rbsp = mutableListOf<Byte>()
        var i = nalStart + 1
        val end = minOf(bytes.size, nalStart + 257)
        while (i < end) {
            if (i + 2 < end && bytes[i] == 0.toByte() && bytes[i + 1] == 0.toByte() &&
                bytes[i + 2] == 3.toByte()
            ) {
                rbsp += 0.toByte(); rbsp += 0.toByte(); i += 3
            } else {
                rbsp += bytes[i]; i++
            }
        }
        val reader = BitReader(rbsp.toByteArray())
        val profileIdc = reader.u(8)
        reader.u(8); reader.u(8) // constraint flags + level
        reader.ue() // sps id
        var chromaFormatIdc = 1
        if (profileIdc in intArrayOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135)) {
            chromaFormatIdc = reader.ue()
            if (chromaFormatIdc == 3) reader.u(1)
            reader.ue(); reader.ue() // bit depths
            reader.u(1) // qpprime
            if (reader.u(1) == 1) return null // scaling matrices: não prova
        }
        reader.ue() // log2_max_frame_num
        when (reader.ue()) { // pic_order_cnt_type
            0 -> reader.ue()
            1 -> {
                reader.u(1); reader.se(); reader.se()
                repeat(reader.ue()) { reader.se() }
            }
        }
        reader.ue() // max_num_ref_frames
        reader.u(1) // gaps
        val widthMbs = reader.ue() + 1
        val heightMapUnits = reader.ue() + 1
        val frameMbsOnly = reader.u(1)
        if (frameMbsOnly == 0) reader.u(1) // mb_adaptive
        reader.u(1) // direct_8x8
        var cropLeft = 0; var cropRight = 0; var cropTop = 0; var cropBottom = 0
        if (reader.u(1) == 1) {
            cropLeft = reader.ue(); cropRight = reader.ue()
            cropTop = reader.ue(); cropBottom = reader.ue()
        }
        if (reader.failed) return null
        val subWidthC = if (chromaFormatIdc == 1 || chromaFormatIdc == 2) 2 else 1
        val subHeightC = if (chromaFormatIdc == 1) 2 else 1
        val cropUnitX = if (chromaFormatIdc == 0) 1 else subWidthC
        val cropUnitY = if (chromaFormatIdc == 0) 2 - frameMbsOnly
            else subHeightC * (2 - frameMbsOnly)
        val width = widthMbs * 16 - (cropLeft + cropRight) * cropUnitX
        val height = (2 - frameMbsOnly) * heightMapUnits * 16 -
            (cropTop + cropBottom) * cropUnitY
        return qualityClass(width, height)
    }

    private class BitReader(private val data: ByteArray) {
        private var bitPos = 0
        var failed = false
            private set

        fun u(bits: Int): Int {
            var value = 0
            repeat(bits) {
                val byteIndex = bitPos / 8
                if (byteIndex >= data.size) {
                    failed = true
                    return 0
                }
                val bit = (data[byteIndex].toInt() shr (7 - bitPos % 8)) and 1
                value = (value shl 1) or bit
                bitPos++
            }
            return value
        }

        fun ue(): Int {
            var zeros = 0
            while (true) {
                if (failed || zeros > 31) {
                    failed = true
                    return 0
                }
                if (u(1) == 1) break
                zeros++
            }
            return (1 shl zeros) - 1 + if (zeros == 0) 0 else u(zeros)
        }

        fun se(): Int {
            val codeNum = ue()
            return if (codeNum % 2 == 0) -(codeNum / 2) else (codeNum + 1) / 2
        }
    }

    /**
     * tkhd: caixa com largura/altura em ponto fixo 16.16 nos últimos 8 bytes.
     * Vale pra MP4/MOV direto com moov no começo (faststart) ou no fim
     * (sondagem da cauda); senão fica não verificado.
     */
    private fun parseMp4TkhdHeight(bytes: ByteArray): Int? {
        var best: Int? = null
        var index = 0
        while (index + 8 <= bytes.size) {
            if (bytes[index] == 't'.code.toByte() &&
                bytes[index + 1] == 'k'.code.toByte() &&
                bytes[index + 2] == 'h'.code.toByte() &&
                bytes[index + 3] == 'd'.code.toByte() &&
                index >= 4
            ) {
                val boxStart = index - 4
                val boxSize = readUInt32(bytes, boxStart)
                if (boxSize in 32..4096 && boxStart + boxSize <= bytes.size) {
                    val width = readUInt32(bytes, boxStart + boxSize - 8) ushr 16
                    val height = readUInt32(bytes, boxStart + boxSize - 4) ushr 16
                    val cls = qualityClass(width, height)
                    if (cls != null) {
                        val currentBest = best
                        if (currentBest == null || cls > currentBest) best = cls
                    }
                }
            }
            index++
        }
        return best
    }

    private fun asciiText(bytes: ByteArray, length: Int): String {
        val chars = CharArray(length)
        for (i in 0 until length) {
            val b = bytes[i].toInt() and 0xFF
            chars[i] = if (b in 9..126) b.toChar() else ' '
        }
        return chars.concatToString()
    }

    private fun readUInt32(bytes: ByteArray, offset: Int): Int {
        if (offset < 0 || offset + 4 > bytes.size) return 0
        return ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
    }
}
