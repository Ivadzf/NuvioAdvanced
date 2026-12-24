@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.player

import android.net.Uri
import android.os.Process
import androidx.media3.common.Format
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.MediaExtractorCompat
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ExtractorsFactory
import com.nuvio.app.features.audiosync.AudioSampleSink
import com.nuvio.app.features.audiosync.AudioSpotSampler
import com.nuvio.app.features.audiosync.AudioSyncDecoder
import com.nuvio.app.features.audiosync.AudioSyncExtractorsFactory
import com.nuvio.app.features.audiosync.SileroVad
import com.nuvio.app.features.audiosync.SileroVadBundle
import com.nuvio.app.features.audiosync.SpeechAnalyzer
import com.nuvio.app.features.audiosync.SpeechTimeline
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

/**
 * Android: ouve trechos do áudio de uma fonte fora do playback, reusando o
 * amostrador/decodificador da sincronia de legenda (um decode só, prioridade
 * de fundo, sem tocar no motor que está tocando — vale p/ Exo e Libmpv).
 * Arquivo direto (MKV/MP4) vai pelo [AudioSpotSampler] com seek; HLS baixa os
 * segmentos dos trechos e extrai o áudio deles, normalizando o tempo pelo
 * relógio da playlist.
 */
internal actual suspend fun sampleAudioEnvelopes(
    url: String,
    headers: Map<String, String>,
    spotsMs: List<Long>,
    spotMs: Long,
): List<AudioEnvelopeSegment>? {
    if (!url.startsWith("http://", ignoreCase = true) &&
        !url.startsWith("https://", ignoreCase = true)
    ) {
        return null
    }
    val job = coroutineContext[Job]
    return withContext(Dispatchers.IO) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        val collector = EnvelopeCollector { job?.isActive != false } ?: return@withContext null
        try {
            val ok = if (isHlsUrl(url)) {
                collector.sampleHls(url, headers, spotsMs, spotMs)
            } else {
                collector.sampleDirect(url, headers, spotsMs, spotMs)
            }
            if (!ok) return@withContext null
            collector.awaitDrained()
            collector.segments(spotsMs, spotMs).takeIf { segments ->
                segments.count { segment -> segment.frames.count { !it.isNaN() } >= MIN_SEGMENT_FRAMES } >= 2
            }
        } finally {
            collector.release()
        }
    }
}

private fun isHlsUrl(url: String): Boolean =
    url.substringBefore('?').substringBefore('#').endsWith(".m3u8", ignoreCase = true)

/**
 * Decodifica o áudio amostrado e guarda o RMS de cada quadro de 32 ms no
 * relógio do arquivo. Só a primeira faixa de áudio é ouvida (música/efeitos e
 * o ritmo das falas são os mesmos entre dublagens da mesma edição).
 */
private class EnvelopeCollector private constructor(
    private val isActive: () -> Boolean,
    weights: com.nuvio.app.features.audiosync.SileroVadWeights,
) {
    private val frames = ConcurrentHashMap<Int, Float>()
    private val analyzer = SpeechAnalyzer(SileroVad(weights), SpeechTimeline())
    private val decoder = AudioSyncDecoder(analyzer, analyzer, allowVendorDecoders = false)
    private val sink = EnvelopeSink(decoder, isActive)

    init {
        analyzer.chunkListener = object : SpeechAnalyzer.ChunkListener {
            override fun onChunk(frame: Int, chunk: FloatArray, probability: Float) {
                var sum = 0.0
                for (sample in chunk) sum += sample * sample
                frames[frame] = sqrt(sum / chunk.size.coerceAtLeast(1)).toFloat()
            }

            override fun onReset() = Unit
        }
    }

    fun extractorsFactory(): ExtractorsFactory =
        AudioSyncExtractorsFactory(DefaultExtractorsFactory(), sink)

    fun sampleDirect(
        url: String,
        headers: Map<String, String>,
        spotsMs: List<Long>,
        spotMs: Long,
    ): Boolean {
        val dataSourceFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent(headers.headerValue("User-Agent") ?: PlayerPlaybackNetworking.DEFAULT_USER_AGENT)
            .setDefaultRequestProperties(headers.withoutHeader("User-Agent"))
        val sampler = AudioSpotSampler(
            uri = Uri.parse(url),
            dataSourceFactory = dataSourceFactory,
            targetBytes = TARGET_SPOT_BYTES,
            maxBytes = MAX_SPOT_BYTES,
            minSpotMs = MIN_SPOT_AUDIO_MS,
        )
        val result = sampler.run(
            spotsMs = spotsMs,
            spotMs = spotMs,
            maxWorkers = 1,
            newWorker = ::extractorsFactory,
            mayAddConnection = { false },
            isCancelled = { !isActive() },
        ) { _, _ -> }
        return result.sampled > 0 && result.failure == null
    }

    fun sampleHls(
        url: String,
        headers: Map<String, String>,
        spotsMs: List<Long>,
        spotMs: Long,
    ): Boolean {
        val playlist = fetchHlsPlaylist(url, headers) ?: return false
        if (playlist.encrypted) return false
        var sampledSegments = 0
        var downloadedBytes = 0L
        val wanted = playlist.segments.filter { segment ->
            spotsMs.any { spot -> segment.endMs > spot && segment.startMs < spot + spotMs }
        }
        for (segment in wanted) {
            if (!isActive() || downloadedBytes > MAX_HLS_BYTES) break
            val bytes = fetchBytes(segment.url, headers, MAX_SEGMENT_BYTES) ?: continue
            downloadedBytes += bytes.size
            val initBytes = segment.initUrl?.let { fetchBytes(it, headers, MAX_INIT_BYTES) }
            val data = if (initBytes != null) initBytes + bytes else bytes
            if (extractSegment(data, segment.startMs)) sampledSegments++
        }
        return sampledSegments > 0
    }

    /** Extrai o áudio de um segmento HLS, com o tempo ancorado na playlist. */
    private fun extractSegment(data: ByteArray, playlistStartMs: Long): Boolean {
        val extractor = MediaExtractorCompat(
            extractorsFactory(),
            DataSource.Factory { ByteArrayDataSource(data) },
        )
        return try {
            sink.beginSegment(playlistStartMs)
            extractor.setDataSource(Uri.parse("https://localhost/segment"), 0L)
            var audioTracks = 0
            for (index in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(index)
                    .getString(android.media.MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    extractor.selectTrack(index)
                    audioTracks++
                }
            }
            if (audioTracks == 0) return false
            var guard = 0
            while (isActive() && guard++ < MAX_SEGMENT_SAMPLES) {
                if (extractor.sampleTime < 0L) break
                if (!extractor.advance()) break
            }
            true
        } catch (_: Exception) {
            false
        } finally {
            runCatching { extractor.release() }
        }
    }

    fun awaitDrained() = decoder.awaitDrained(DRAIN_TIMEOUT_MS)

    fun release() = decoder.release()

    fun segments(spotsMs: List<Long>, spotMs: Long): List<AudioEnvelopeSegment> =
        spotsMs.map { spotMsStart ->
            val frameCount = (spotMs / ENVELOPE_FRAME_MS).toInt().coerceAtLeast(1)
            val startFrame = (spotMsStart / ENVELOPE_FRAME_MS).toInt()
            AudioEnvelopeSegment(
                startMs = startFrame * ENVELOPE_FRAME_MS,
                frames = FloatArray(frameCount) { index -> frames[startFrame + index] ?: Float.NaN },
            )
        }

    companion object {
        operator fun invoke(isActive: () -> Boolean): EnvelopeCollector? {
            val weights = runCatching { SileroVadBundle.load() }.getOrNull() ?: return null
            return EnvelopeCollector(isActive, weights)
        }
    }
}

/**
 * Entrega as amostras comprimidas ao decodificador. Adota o primeiro formato
 * de áudio e ignora as outras faixas. Em segmento HLS, desloca os tempos p/
 * o relógio da playlist (o PTS do segmento pode começar em qualquer valor).
 */
private class EnvelopeSink(
    private val decoder: AudioSyncDecoder,
    private val isActive: () -> Boolean,
) : AudioSampleSink {
    @Volatile private var adoptedMime: String? = null
    @Volatile private var adoptedLanguage: String? = null
    @Volatile private var segmentStartMs: Long? = null
    @Volatile private var segmentOffsetUs: Long? = null

    fun beginSegment(playlistStartMs: Long) {
        segmentStartMs = playlistStartMs
        segmentOffsetUs = null
        // Sem discontinuity: ela limpa a fila do decodificador a cada
        // segmento; o analisador reinicia sozinho no salto de timestamp.
    }

    override fun wantsSamples(format: Format): Boolean {
        val mime = format.sampleMimeType ?: return false
        if (!mime.startsWith("audio/")) return false
        val adopted = adoptedMime
        if (adopted == null) {
            adoptedMime = mime
            adoptedLanguage = format.language
            return true
        }
        return mime == adopted && format.language == adoptedLanguage
    }

    override fun onSample(format: Format, timeUs: Long, data: ByteArray, offset: Int, size: Int) {
        val startMs = segmentStartMs
        val adjustedUs = if (startMs == null) {
            timeUs
        } else {
            val segmentOffset = segmentOffsetUs ?: (startMs * 1_000L - timeUs).also { segmentOffsetUs = it }
            timeUs + segmentOffset
        }
        while (!decoder.offer(format, adjustedUs, data, offset, size)) {
            if (!decoder.accepts(format) || !isActive()) return
            Thread.sleep(BACKOFF_MS)
        }
    }

    override fun onDiscontinuity() {
        // Seek entre trechos: o analisador reinicia pelo salto de timestamp.
        if (segmentStartMs == null) decoder.discontinuity()
    }
}

private data class HlsSegment(
    val url: String,
    val startMs: Long,
    val endMs: Long,
    val initUrl: String?,
)

private data class HlsPlaylist(val segments: List<HlsSegment>, val encrypted: Boolean)

/** Lê a playlist (master vira a variante de menor banda) e os tempos dela. */
private fun fetchHlsPlaylist(url: String, headers: Map<String, String>): HlsPlaylist? {
    var currentUrl = url
    repeat(3) {
        val body = fetchText(currentUrl, headers) ?: return null
        if (!body.trimStart().startsWith("#EXTM3U")) return null
        val variant = lowestBandwidthVariant(body, currentUrl)
        if (variant != null) {
            currentUrl = variant
            return@repeat
        }
        return parseMediaPlaylist(body, currentUrl)
    }
    return null
}

private fun lowestBandwidthVariant(body: String, baseUrl: String): String? {
    var bestUrl: String? = null
    var bestBandwidth = Long.MAX_VALUE
    var pendingBandwidth: Long? = null
    for (rawLine in body.lineSequence()) {
        val line = rawLine.trim()
        when {
            line.startsWith("#EXT-X-STREAM-INF") -> {
                pendingBandwidth = Regex("BANDWIDTH=(\\d+)").find(line)?.groupValues?.get(1)?.toLongOrNull()
            }
            line.isNotEmpty() && !line.startsWith("#") && pendingBandwidth != null -> {
                if (pendingBandwidth < bestBandwidth) {
                    bestBandwidth = pendingBandwidth
                    bestUrl = resolveUrl(baseUrl, line)
                }
                pendingBandwidth = null
            }
        }
    }
    return bestUrl
}

private fun parseMediaPlaylist(body: String, baseUrl: String): HlsPlaylist {
    val segments = ArrayList<HlsSegment>()
    var encrypted = false
    var initUrl: String? = null
    var pendingDurationMs: Long? = null
    var cursorMs = 0L
    for (rawLine in body.lineSequence()) {
        val line = rawLine.trim()
        when {
            line.startsWith("#EXT-X-KEY") && !line.contains("METHOD=NONE") -> encrypted = true
            line.startsWith("#EXT-X-MAP") -> {
                initUrl = Regex("URI=\"([^\"]+)\"").find(line)?.groupValues?.get(1)
                    ?.let { resolveUrl(baseUrl, it) }
            }
            line.startsWith("#EXTINF:") -> {
                pendingDurationMs = line.removePrefix("#EXTINF:").substringBefore(',')
                    .toDoubleOrNull()?.times(1_000)?.toLong()
            }
            line.isNotEmpty() && !line.startsWith("#") -> {
                val durationMs = pendingDurationMs ?: 0L
                segments += HlsSegment(
                    url = resolveUrl(baseUrl, line),
                    startMs = cursorMs,
                    endMs = cursorMs + durationMs,
                    initUrl = initUrl,
                )
                cursorMs += durationMs
                pendingDurationMs = null
            }
        }
    }
    return HlsPlaylist(segments = segments, encrypted = encrypted)
}

private fun resolveUrl(baseUrl: String, reference: String): String =
    runCatching { URL(URL(baseUrl), reference).toString() }.getOrDefault(reference)

private fun fetchText(url: String, headers: Map<String, String>): String? =
    fetchBytes(url, headers, MAX_PLAYLIST_BYTES)?.decodeToString()

private fun fetchBytes(url: String, headers: Map<String, String>, maxBytes: Int): ByteArray? {
    var connection: HttpURLConnection? = null
    return try {
        connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty(
                "User-Agent",
                headers.headerValue("User-Agent") ?: PlayerPlaybackNetworking.DEFAULT_USER_AGENT,
            )
            headers.withoutHeader("User-Agent").forEach { (key, value) -> setRequestProperty(key, value) }
        }
        if (connection.responseCode !in 200..299) return null
        connection.inputStream.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
                if (out.size() > maxBytes) return null
            }
            out.toByteArray()
        }
    } catch (_: Exception) {
        null
    } finally {
        connection?.disconnect()
    }
}

private fun Map<String, String>.headerValue(name: String): String? =
    entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

private fun Map<String, String>.withoutHeader(name: String): Map<String, String> =
    filterKeys { !it.equals(name, ignoreCase = true) }

private const val TARGET_SPOT_BYTES = 120L * 1_000_000L
private const val MAX_SPOT_BYTES = 220L * 1_000_000L
private const val MIN_SPOT_AUDIO_MS = 8_000L
private const val MIN_SEGMENT_FRAMES = 150
private const val DRAIN_TIMEOUT_MS = 15_000L
private const val BACKOFF_MS = 5L
private const val MAX_HLS_BYTES = 160L * 1_000_000L
private const val MAX_SEGMENT_BYTES = 48 * 1024 * 1024
private const val MAX_INIT_BYTES = 4 * 1024 * 1024
private const val MAX_PLAYLIST_BYTES = 4 * 1024 * 1024
private const val MAX_SEGMENT_SAMPLES = 20_000
private const val CONNECT_TIMEOUT_MS = 10_000
private const val READ_TIMEOUT_MS = 20_000
