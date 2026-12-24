package com.nuvio.app.features.streams

import com.nuvio.app.core.network.createApiHttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Sondagem de qualidade real (Lote 3): o cartão pode declarar 1080p e a
 * variante real ser 360p (caso Rubi no celular do Davi). Para HLS, lê a
 * playlist master e pega a maior RESOLUTION das variantes; para MP4 direto,
 * lê o tkhd dos primeiros bytes. O que não dá pra provar fica como não
 * verificado (null no cache) e a ordenação trata declarado sem prova como
 * valendo menos que provado igual.
 *
 * Cache por URL na sessão, concorrência limitada, timeout curto e só as
 * primeiras fontes relevantes são sondadas — a lista abre na hora com o
 * declarado e reordena conforme as sondagens voltam.
 */
internal object StreamQualityProbe {
    private const val MAX_PROBE_PER_BATCH = 20
    private const val MAX_CONCURRENT = 4
    private const val PROBE_TIMEOUT_MS = 4_000L
    private const val MAX_BODY_BYTES = 256 * 1024
    private const val MAX_REDIRECTS = 3
    private const val CACHE_LIMIT = 500

    /** url -> linhas reais provadas; null = sondado e não provado. */
    private val _results = MutableStateFlow<Map<String, Int?>>(emptyMap())
    val results: StateFlow<Map<String, Int?>> = _results.asStateFlow()

    fun verifiedLines(stream: StreamItem): Int? {
        val url = stream.playableDirectUrl ?: return null
        return _results.value[url]
    }

    fun isProbed(stream: StreamItem): Boolean {
        val url = stream.playableDirectUrl ?: return false
        return _results.value.containsKey(url)
    }

    private fun probeableUrl(stream: StreamItem): String? {
        val url = stream.playableDirectUrl ?: return null
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        if (stream.isTorrentStream || stream.shouldOpenExternally) return null
        return url
    }

    /**
     * Sonda as primeiras [MAX_PROBE_PER_BATCH] fontes diretas ainda não
     * sondadas, na ordem recebida (quem chama passa a lista já ordenada pelo
     * declarado, então sondamos quem está no topo e pode estar mentindo).
     */
    suspend fun probeTop(streams: List<StreamItem>) {
        val candidates = streams
            .mapNotNull { stream -> probeableUrl(stream)?.let { url -> stream to url } }
            .distinctBy { it.second }
            .filter { it.second !in _results.value }
            .take(MAX_PROBE_PER_BATCH)
        if (candidates.isEmpty()) return
        val semaphore = Semaphore(MAX_CONCURRENT)
        val client = createApiHttpClient()
        try {
            coroutineScope {
                candidates.map { (stream, url) ->
                    async {
                        semaphore.withPermit {
                            val lines = try {
                                withTimeoutOrNull(PROBE_TIMEOUT_MS) { probeOne(client, stream, url) }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Throwable) {
                                null
                            }
                            record(url, lines)
                        }
                    }
                }.awaitAll()
            }
        } finally {
            client.close()
        }
    }

    private fun record(url: String, lines: Int?) {
        _results.update { current ->
            if (url in current) {
                current
            } else {
                val next = LinkedHashMap(current)
                if (next.size >= CACHE_LIMIT) next.remove(next.keys.first())
                next[url] = lines
                next
            }
        }
    }

    private suspend fun probeOne(
        client: io.ktor.client.HttpClient,
        stream: StreamItem,
        startUrl: String,
    ): Int? {
        var url = startUrl
        repeat(MAX_REDIRECTS + 1) {
            val response = client.get(url) {
                stream.behaviorHints.proxyHeaders?.request?.forEach { (name, value) ->
                    header(name, value)
                }
                header(HttpHeaders.Range, "bytes=0-${MAX_BODY_BYTES - 1}")
            }
            when (response.status.value) {
                in 300..399 -> {
                    val location = response.headers[HttpHeaders.Location] ?: return null
                    url = resolveRedirect(url, location) ?: return null
                }
                in 200..299 -> {
                    val bytes = readBounded(response)
                    return parseProbedLines(bytes)
                }
                else -> return null
            }
        }
        return null
    }

    private suspend fun readBounded(response: HttpResponse): ByteArray {
        val channel = response.bodyAsChannel()
        val buffer = ByteArray(MAX_BODY_BYTES)
        var total = 0
        while (total < MAX_BODY_BYTES) {
            val count = channel.readAvailable(buffer, total, MAX_BODY_BYTES - total)
            if (count == -1) break
            if (count == 0) continue
            total += count
        }
        return buffer.copyOf(total)
    }

    private fun resolveRedirect(base: String, location: String): String? {
        val trimmed = location.trim()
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
        val head = asciiText(bytes, minOf(bytes.size, 4096))
        if (head.contains("#EXTM3U")) {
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
     * Vale pra MP4/MOV direto quando o moov está no começo (faststart) ou
     * dentro dos primeiros 256 KB; senão fica não verificado.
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
