package com.nuvio.app.features.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.core.network.SharedOkHttpClient
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray

/**
 * Motor online opcional de tradução de legenda: endpoint gratuito
 * não-oficial do Google Translate (`translate_a/single`, o mesmo do
 * site), em lote com marcadores numerados por cue e cache em memória
 * + disco. Só roda com tradução ligada, motor ONLINE e consentimento
 * online explícito — o texto da legenda sai do aparelho, então nunca
 * é o padrão e nunca roda sem o usuário aceitar.
 *
 * Desenho próprio (inspirado no comportamento observado de apps que
 * usam esse endpoint em lote, sem copiar código de ninguém):
 * - cues pendentes juntam por ~350 ms ou até ~3500 caracteres e vão
 *   num pedido só, cada uma precedida de marcador `@@n@@`; a resposta
 *   é remontada por índice. Marcador perdido/trocado = aquelas cues
 *   caem pra reserva, nunca texto embaralhado na tela.
 * - cache por origem|destino|texto (chave guardada como hash
 *   SHA-256, sem texto de origem no disco), memória LRU + arquivo no
 *   cacheDir com teto de entradas e de tamanho.
 * - 429/erro/sem rede: breaker de sessão (~5 min), status FAILED com
 *   motivo legível, reserva ML Kit se o download foi consentido,
 *   senão a legenda original fica. Nunca trava a reprodução.
 * - geração/par capturados igual ao ML Kit: callback atrasado de
 *   cue/faixa/perfil anterior entra no cache, mas não toca a tela.
 *   Callback sempre na thread principal, como o presenter espera.
 *
 * Português é o genérico do endpoint (`tl=pt`), não pt-BR — a UI não
 * promete variante. Riscos conhecidos do endpoint não-oficial: sem
 * SLA, pode mudar/bloquear (429 por IP) e o texto vai pro Google;
 * por isso é opt-in e o ML Kit continua o padrão offline.
 */
internal object OnlineSubtitleTranslator {
    private const val ENDPOINT = "https://translate.googleapis.com/translate_a/single"
    private const val USER_AGENT = "NuvioAdvanced/Android"
    private const val FLUSH_DELAY_MS = 350L
    private const val MAX_BATCH_CHARS = 3500
    private const val MAX_CACHE_ENTRIES = 4000
    private const val MAX_PENDING_CALLBACKS = 8
    private const val BREAKER_MS = 5 * 60 * 1000L
    private const val MAX_DISK_CACHE_BYTES = 2L * 1024L * 1024L
    private const val DISK_CACHE_FILE = "subtitle_translate_online_cache.tsv"
    private const val MARKER_OVERHEAD = 8

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "subtitle-translate-online").apply { isDaemon = true }
    }
    private val httpClient: OkHttpClient by lazy {
        SharedOkHttpClient.base.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private val memoryCache = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, String>,
        ): Boolean = size > MAX_CACHE_ENTRIES
    }
    private val diskCache = LinkedHashMap<String, String>()
    @Volatile
    private var diskCacheFile: File? = null
    @Volatile
    private var diskCacheLoaded = false

    @Volatile
    private var breakerUntilMs = 0L

    private class PendingCallback(
        val generation: Long,
        val source: String,
        val target: String,
        val onTranslated: () -> Unit,
    )

    private class PendingItem(
        val rawText: String,
        val text: String,
        val cacheKey: String,
        val source: String,
        val target: String,
        val callbacks: MutableList<PendingCallback>,
    )

    private val lock = Any()
    private val queue = mutableListOf<PendingItem>()
    private val pendingByKey = mutableMapOf<String, PendingItem>()
    private var flushScheduled = false

    private val flushRunnable = Runnable {
        synchronized(lock) { flushScheduled = false }
        flushQueue()
    }

    /**
     * Liga o cache em disco (cacheDir do app). Chamado pelo storage
     * na inicialização; sem isso, só o cache em memória funciona.
     * A leitura do arquivo roda fora da thread principal.
     */
    fun initialize(context: Context) {
        val file = File(context.cacheDir, DISK_CACHE_FILE)
        if (diskCacheFile == file) return
        diskCacheFile = file
        executor.execute { loadDiskCache(file) }
    }

    /**
     * Tradução pronta do cache ([SubtitleTranslationResult.Ready]),
     * em lote ([SubtitleTranslationResult.Pending], cue segurada até
     * [onTranslated] na thread principal — só se a geração/par
     * capturados ainda forem os atuais e houver tradução pra
     * mostrar) ou [SubtitleTranslationResult.Unavailable] quando não
     * vai traduzir agora e o original entra sem segurar.
     */
    fun translateAsync(
        rawText: String,
        onTranslated: () -> Unit,
    ): SubtitleTranslationResult {
        val settings = SubtitleTranslateRepository.current()
        if (!settings.enabled ||
            settings.engine != SubtitleTranslateEngine.ONLINE ||
            !settings.onlineConsented
        ) {
            return SubtitleTranslationResult.Unavailable
        }
        val text = cleanSubtitleTranslateText(rawText)
        if (text.isEmpty()) return SubtitleTranslationResult.Unavailable
        // Origem: dica normalizada ou detecção automática do endpoint.
        val source = normalizeTranslateLanguageCode(
            SubtitleTranslateRepository.sourceLanguageHint,
        ) ?: "auto"
        val target = settings.targetLanguage
        if (source == target) return SubtitleTranslationResult.Unavailable
        val cacheKey = cacheKey(source, target, text)
        cachedTranslation(cacheKey)
            ?.let { return SubtitleTranslationResult.Ready(it) }

        val callback = PendingCallback(
            generation = SubtitleTranslateRepository.generation,
            source = source,
            target = target,
            onTranslated = onTranslated,
        )
        val item: PendingItem
        val alreadyPending: Boolean
        synchronized(lock) {
            val existing = pendingByKey[cacheKey]
            if (existing != null) {
                if (existing.callbacks.size < MAX_PENDING_CALLBACKS) {
                    existing.callbacks += callback
                }
                item = existing
                alreadyPending = true
            } else {
                item = PendingItem(
                    rawText = rawText,
                    text = text,
                    cacheKey = cacheKey,
                    source = source,
                    target = target,
                    callbacks = mutableListOf(callback),
                )
                pendingByKey[cacheKey] = item
                alreadyPending = false
            }
        }
        if (alreadyPending) return SubtitleTranslationResult.Pending

        if (System.currentTimeMillis() < breakerUntilMs) {
            // Breaker aberto: nem tenta a rede, reserva direto. Sem
            // reserva consentida, não segura a cue à toa.
            if (!settings.downloadConsented) {
                synchronized(lock) {
                    if (pendingByKey[cacheKey] === item) {
                        pendingByKey.remove(cacheKey)
                    }
                }
                return SubtitleTranslationResult.Unavailable
            }
            fallbackToMlKit(listOf(item))
            return cachedTranslation(cacheKey)
                ?.let { SubtitleTranslationResult.Ready(it) }
                ?: SubtitleTranslationResult.Pending
        }
        val flushNow = synchronized(lock) {
            queue += item
            queue.sumOf { queued -> queued.text.length } >= MAX_BATCH_CHARS
        }
        if (flushNow) {
            mainHandler.removeCallbacks(flushRunnable)
            synchronized(lock) { flushScheduled = false }
            flushQueue()
        } else {
            synchronized(lock) {
                if (!flushScheduled) {
                    flushScheduled = true
                    mainHandler.postDelayed(flushRunnable, FLUSH_DELAY_MS)
                }
            }
        }
        return SubtitleTranslationResult.Pending
    }

    private fun flushQueue() {
        val items = synchronized(lock) {
            val drained = queue.toList()
            queue.clear()
            drained
        }
        if (items.isEmpty()) return
        executor.execute { processItems(items) }
    }

    private fun processItems(items: List<PendingItem>) {
        val groups = items.groupBy { item -> "${item.source}|${item.target}" }
        groups.values.forEach { group ->
            var chunk = mutableListOf<PendingItem>()
            var chunkChars = 0
            fun dispatchChunk() {
                if (chunk.isEmpty()) return
                val toProcess = chunk
                chunk = mutableListOf()
                chunkChars = 0
                runCatching { processChunk(toProcess) }
                    .onFailure { error ->
                        InAppLogger.warn(
                            "Player/Translate",
                            "online translate chunk failed: ${error::class.simpleName}",
                        )
                        toProcess.forEach { item -> finishItem(item, null) }
                    }
            }
            group.forEach { item ->
                val itemChars = item.text.length + MARKER_OVERHEAD
                if (chunk.isNotEmpty() && chunkChars + itemChars > MAX_BATCH_CHARS) {
                    dispatchChunk()
                }
                chunk += item
                chunkChars += itemChars
            }
            dispatchChunk()
        }
    }

    private fun processChunk(chunk: List<PendingItem>) {
        // Consentimento revogado/motor trocado com cue na fila: nada
        // sai do aparelho, a cue fica no original.
        val settings = SubtitleTranslateRepository.current()
        if (!settings.enabled ||
            settings.engine != SubtitleTranslateEngine.ONLINE ||
            !settings.onlineConsented
        ) {
            chunk.forEach { item -> finishItem(item, null) }
            return
        }
        if (System.currentTimeMillis() < breakerUntilMs) {
            fallbackToMlKit(chunk)
            return
        }
        val batchText = chunk.mapIndexed { index, item ->
            "@@$index@@\n${item.text}"
        }.joinToString(separator = "\n")
        val translatedBatch = try {
            requestTranslation(
                source = googleLanguageCode(chunk.first().source),
                target = googleLanguageCode(chunk.first().target),
                text = batchText,
            )
        } catch (error: OnlineTranslateException) {
            openBreaker(error.detail)
            fallbackToMlKit(chunk)
            return
        } catch (error: Exception) {
            // Sem rede, timeout, JSON inesperado: mesmo caminho.
            InAppLogger.warn(
                "Player/Translate",
                "online translate failed: ${error::class.simpleName}",
            )
            openBreaker(
                "A tradução online falhou (rede indisponível ou resposta " +
                    "inesperada). Tentando de novo em alguns minutos; a " +
                    "legenda original continua na tela.",
            )
            fallbackToMlKit(chunk)
            return
        }
        val byIndex = parseMarkedBatch(translatedBatch, chunk.size)
        if (byIndex == null) {
            InAppLogger.warn(
                "Player/Translate",
                "online translate marker mismatch cues=${chunk.size}",
            )
            SubtitleTranslateRepository.reportFailureDetail(
                "A tradução online devolveu um lote que não deu pra " +
                    "remontar com segurança; essas falas ficaram no " +
                    "original ou na tradução do aparelho.",
            )
            SubtitleTranslateRepository.reportStatus(SubtitleTranslateStatus.FAILED)
            fallbackToMlKit(chunk)
            return
        }
        val translatedItems = chunk.mapIndexed { index, item ->
            item to byIndex.getValue(index)
        }
        persistToDiskCache(translatedItems)
        SubtitleTranslateRepository.reportStatus(SubtitleTranslateStatus.READY)
        translatedItems.forEach { (item, translated) ->
            finishItem(item, translated)
        }
    }

    private class OnlineTranslateException(val detail: String) : Exception(detail)

    /** Um pedido ao endpoint; devolve o texto traduzido remontado. */
    private fun requestTranslation(source: String, target: String, text: String): String {
        val body = FormBody.Builder()
            .add("client", "gtx")
            .add("sl", source)
            .add("tl", target)
            .add("dt", "t")
            .add("q", text)
            .build()
        val request = Request.Builder()
            .url(ENDPOINT)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .post(body)
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (response.code == 429) {
                throw OnlineTranslateException(
                    "A tradução online foi limitada pelo serviço (429). " +
                        "Tentando de novo em alguns minutos; a legenda " +
                        "original continua na tela.",
                )
            }
            if (!response.isSuccessful) {
                throw OnlineTranslateException(
                    "A tradução online respondeu erro ${response.code}. " +
                        "Tentando de novo em alguns minutos; a legenda " +
                        "original continua na tela.",
                )
            }
            val payload = response.body?.string().orEmpty()
            val root = JSONArray(payload)
            val segments = root.optJSONArray(0)
                ?: throw OnlineTranslateException(
                    "A tradução online devolveu uma resposta inesperada. " +
                        "A legenda original continua na tela.",
                )
            val joined = StringBuilder()
            for (index in 0 until segments.length()) {
                val segment = segments.optJSONArray(index) ?: continue
                joined.append(segment.optString(0))
            }
            return joined.toString()
        }
    }

    /**
     * Remonta o lote pelos marcadores `@@n@@`. Null se qualquer
     * marcador sumiu, duplicou ou saiu de ordem — nesse caso nada do
     * lote é aplicado (reserva assume), pra nunca mostrar a fala
     * traduzida na cue errada.
     */
    private fun parseMarkedBatch(translated: String, expectedCount: Int): Map<Int, String>? {
        val markerRegex = Regex("""@\s*@\s*(\d+)\s*@\s*@""")
        val matches = markerRegex.findAll(translated).toList()
        if (matches.size != expectedCount) return null
        val result = mutableMapOf<Int, String>()
        matches.forEachIndexed { position, match ->
            val index = match.groupValues[1].toIntOrNull() ?: return null
            if (index != position) return null
            val segmentStart = match.range.last + 1
            val segmentEnd = if (position + 1 < matches.size) {
                matches[position + 1].range.first
            } else {
                translated.length
            }
            val segment = translated.substring(segmentStart, segmentEnd)
                .lineSequence()
                .map { line -> line.trim() }
                .filter { line -> line.isNotEmpty() }
                .joinToString(separator = "\n")
            if (segment.isEmpty()) return null
            result[index] = segment
        }
        return result
    }

    private fun openBreaker(detail: String) {
        breakerUntilMs = System.currentTimeMillis() + BREAKER_MS
        InAppLogger.warn("Player/Translate", "online translate breaker open")
        SubtitleTranslateRepository.reportFailureDetail(detail)
        SubtitleTranslateRepository.reportStatus(SubtitleTranslateStatus.FAILED)
    }

    /**
     * Reserva: ML Kit se o download foi consentido (o resultado entra
     * no cache online, pra próxima chamada da mesma cue já voltar
     * pronta), senão a cue fica no original sem callback — chamar o
     * presenter sem tradução nova só geraria um ciclo de refresh.
     */
    private fun fallbackToMlKit(items: List<PendingItem>) {
        items.forEach { item ->
            // Sai do mapa de pendentes já: se a reserva falhar, o
            // callback dela nunca vem e o item não pode bloquear
            // pedidos futuros da mesma cue. Pedido repetido durante
            // a reserva cria item novo e o ML Kit dedupe por dentro.
            synchronized(lock) {
                if (pendingByKey[item.cacheKey] === item) {
                    pendingByKey.remove(item.cacheKey)
                }
            }
            val settings = SubtitleTranslateRepository.current()
            if (!settings.downloadConsented) {
                finishItem(item, null)
                return@forEach
            }
            val ready = MlKitSubtitleTranslator.translateAsync(item.rawText) {
                val translated = MlKitSubtitleTranslator.translateAsync(item.rawText) {}
                finishItem(
                    item,
                    (translated as? SubtitleTranslationResult.Ready)?.text,
                )
            }
            when (ready) {
                is SubtitleTranslationResult.Ready -> finishItem(item, ready.text)
                // Reserva indisponível (modelo baixando/sem
                // consentimento): fecha sem tradução em vez de deixar
                // o item pendurado bloqueando a mesma cue.
                SubtitleTranslationResult.Unavailable -> finishItem(item, null)
                SubtitleTranslationResult.Pending -> Unit
            }
        }
    }

    /**
     * Fecha um pedido: guarda no cache (se traduziu) e avisa na
     * thread principal só quem ainda está na mesma geração/par.
     * Sem tradução, ninguém é avisado e o original fica.
     */
    private fun finishItem(item: PendingItem, translated: String?) {
        val callbacks = synchronized(lock) {
            if (pendingByKey[item.cacheKey] === item) {
                pendingByKey.remove(item.cacheKey)
            }
            item.callbacks.toList()
        }
        if (translated.isNullOrBlank()) return
        synchronized(memoryCache) { memoryCache[item.cacheKey] = translated }
        callbacks.forEach { callback ->
            if (isStillCurrent(callback)) {
                mainHandler.post { callback.onTranslated() }
            }
        }
    }

    private fun isStillCurrent(callback: PendingCallback): Boolean {
        if (callback.generation != SubtitleTranslateRepository.generation) {
            return false
        }
        val settings = SubtitleTranslateRepository.current()
        if (!settings.enabled ||
            settings.engine != SubtitleTranslateEngine.ONLINE ||
            !settings.onlineConsented
        ) {
            return false
        }
        if (settings.targetLanguage != callback.target) return false
        val source = normalizeTranslateLanguageCode(
            SubtitleTranslateRepository.sourceLanguageHint,
        ) ?: "auto"
        return source == callback.source
    }

    private fun cachedTranslation(cacheKey: String): String? {
        synchronized(memoryCache) { memoryCache[cacheKey] }?.let { return it }
        if (!diskCacheLoaded) return null
        val fromDisk = synchronized(diskCache) { diskCache[cacheKey] } ?: return null
        synchronized(memoryCache) { memoryCache[cacheKey] = fromDisk }
        return fromDisk
    }

    private fun cacheKey(source: String, target: String, text: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$source|$target|$text".toByteArray(Charsets.UTF_8))
        return digest.joinToString(separator = "") { byte ->
            "%02x".format(byte.toInt() and 0xff)
        }
    }

    /**
     * Código pro endpoint: quase tudo igual ao ML Kit; chinês pede a
     * variante simplificada. "pt" continua genérico, sem promessa de
     * pt-BR, e "auto" é a detecção de origem do endpoint.
     */
    private fun googleLanguageCode(code: String): String = when (code) {
        "zh" -> "zh-CN"
        else -> code
    }

    private fun loadDiskCache(file: File) {
        runCatching {
            if (!file.isFile) return@runCatching
            file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { line ->
                    val separator = line.indexOf('\t')
                    if (separator <= 0) return@forEach
                    val key = line.substring(0, separator)
                    val value = runCatching {
                        String(
                            Base64.decode(line.substring(separator + 1), Base64.DEFAULT),
                            Charsets.UTF_8,
                        )
                    }.getOrNull() ?: return@forEach
                    if (value.isNotBlank()) {
                        synchronized(diskCache) { diskCache[key] = value }
                    }
                }
            }
            synchronized(diskCache) { trimDiskCacheLocked() }
        }.onFailure { error ->
            InAppLogger.warn(
                "Player/Translate",
                "online translate disk cache load failed: ${error::class.simpleName}",
            )
        }
        diskCacheLoaded = true
    }

    /** Append no arquivo (thread do executor); reescreve se passar do teto. */
    private fun persistToDiskCache(translatedItems: List<Pair<PendingItem, String>>) {
        val file = diskCacheFile ?: return
        runCatching {
            synchronized(diskCache) {
                translatedItems.forEach { (item, translated) ->
                    diskCache[item.cacheKey] = translated
                }
                trimDiskCacheLocked()
            }
            if (file.isFile && file.length() > MAX_DISK_CACHE_BYTES) {
                val snapshot = synchronized(diskCache) { diskCache.toMap() }
                file.bufferedWriter(Charsets.UTF_8).use { writer ->
                    snapshot.forEach { (key, value) ->
                        writer.write(key)
                        writer.write("\t")
                        writer.write(
                            Base64.encodeToString(
                                value.toByteArray(Charsets.UTF_8),
                                Base64.NO_WRAP,
                            ),
                        )
                        writer.newLine()
                    }
                }
            } else {
                file.appendText(
                    translatedItems.joinToString(separator = "") { (item, translated) ->
                        item.cacheKey + "\t" + Base64.encodeToString(
                            translated.toByteArray(Charsets.UTF_8),
                            Base64.NO_WRAP,
                        ) + "\n"
                    },
                    Charsets.UTF_8,
                )
            }
        }.onFailure { error ->
            InAppLogger.warn(
                "Player/Translate",
                "online translate disk cache save failed: ${error::class.simpleName}",
            )
        }
    }

    /** Chamador segura o lock de [diskCache]. */
    private fun trimDiskCacheLocked() {
        while (diskCache.size > MAX_CACHE_ENTRIES) {
            val eldest = diskCache.keys.firstOrNull() ?: break
            diskCache.remove(eldest)
        }
    }

}
