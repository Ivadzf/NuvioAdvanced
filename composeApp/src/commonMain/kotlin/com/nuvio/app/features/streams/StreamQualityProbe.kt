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
import kotlinx.coroutines.delay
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
    private const val MAX_CONCURRENT = 8
    private const val PROBE_TIMEOUT_MS = 8_000L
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

    fun verifiedLines(stream: StreamItem): Int? {
        val url = stream.playableDirectUrl ?: return null
        return _results.value[url]
    }

    fun isProbed(stream: StreamItem): Boolean {
        val url = stream.playableDirectUrl ?: return false
        return _results.value.containsKey(url)
    }

    fun isPending(stream: StreamItem): Boolean {
        val url = stream.playableDirectUrl ?: return false
        return url in _pending.value
    }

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

    private suspend fun probeAndRecord(stream: StreamItem, url: String) {
        var outcome: ProbeOutcome = ProbeOutcome.Failed("erro")
        try {
            semaphore.withPermit {
                val client = createApiHttpClient()
                try {
                    outcome = attempt(client, stream, url)
                    if (outcome is ProbeOutcome.Failed && outcome.retryable) {
                        delay(RETRY_DELAY_MS)
                        outcome = attempt(client, stream, url)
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
        record(url, lines)
        mutex.withLock {
            inFlight -= url
            _pending.update { it - url }
            if (lines != null) {
                batchOk++
                failureMarks.remove(url)
            } else {
                val reason = (outcome as? ProbeOutcome.Failed)?.reason ?: "sem-prova"
                batchFailures[reason] = (batchFailures[reason] ?: 0) + 1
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
        data class Proved(val lines: Int) : ProbeOutcome
        data class Failed(val reason: String, val retryable: Boolean = false) : ProbeOutcome
    }

    private fun record(url: String, lines: Int?) {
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
                    parseProbedLines(bytes)?.let { return ProbeOutcome.Proved(it) }
                    // MP4 sem faststart: moov/tkhd no fim do arquivo.
                    val total = totalSize(response)
                    if (total != null && total > MAX_BODY_BYTES && !looksLikePlaylist(bytes)) {
                        probeTail(client, stream, url, total)?.let { return ProbeOutcome.Proved(it) }
                    }
                    return ProbeOutcome.Failed("sem-prova")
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
    ): Int? {
        val start = (total - TAIL_BYTES).coerceAtLeast(0)
        val response = client.get(url) {
            stream.behaviorHints.proxyHeaders?.request?.forEach { (name, value) ->
                header(name, value)
            }
            header(HttpHeaders.Range, "bytes=$start-${total - 1}")
        }
        if (response.status.value !in 200..299) return null
        return parseMp4TkhdHeight(readBounded(response, TAIL_BYTES))
    }

    private fun totalSize(response: HttpResponse): Long? {
        // Content-Range: bytes 0-262143/12345678
        response.headers[HttpHeaders.ContentRange]
            ?.substringAfter('/', "")
            ?.toLongOrNull()
            ?.let { return it }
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
            val count = channel.readAvailable(buffer, total, limit - total)
            if (count == -1) break
            if (count == 0) continue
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

    /** Linhas reais a partir dos primeiros bytes: master HLS ou tkhd de MP4. */
    internal fun parseProbedLines(bytes: ByteArray): Int? {
        if (bytes.isEmpty()) return null
        if (looksLikePlaylist(bytes)) {
            val text = asciiText(bytes, bytes.size)
            return resolutionPattern.findAll(text)
                .mapNotNull { it.groupValues[2].toIntOrNull() }
                .filter { it in 144..4320 }
                .maxOrNull()
        }
        return parseMp4TkhdHeight(bytes)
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
                    if (width in 144..7680 && height in 144..4320) {
                        val currentBest = best
                        if (currentBest == null || height > currentBest) best = height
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
