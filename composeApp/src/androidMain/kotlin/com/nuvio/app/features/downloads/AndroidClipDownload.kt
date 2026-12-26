package com.nuvio.app.features.downloads

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.player_clip_download_failed_codec
import nuvio.composeapp.generated.resources.player_clip_download_failed_empty
import nuvio.composeapp.generated.resources.player_clip_download_failed_encrypted
import nuvio.composeapp.generated.resources.player_clip_download_failed_live
import nuvio.composeapp.generated.resources.player_clip_download_failed_separate_audio
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jetbrains.compose.resources.getString

// Frente 1: transferencia do trecho no Android. Nunca re-encoda e nunca
// expoe a URL (token) em log/nome: so tempos e contagens vao pro log.
//
// HLS: baixa os segmentos que cobrem o intervalo (com os headers da fonte
// em playlist e segmentos) e concatena no .part; o corte cai nas bordas
// dos segmentos. Arquivo direto: MediaExtractor + MediaMuxer copiam as
// amostras entre os keyframes mais proximos. Pausar/cancelar cancela a
// coroutine (call HTTP cancelada junto); retomar recomeca o trecho do
// zero — trecho e curto e o .part parcial nao e reaproveitavel sem risco
// de arquivo quebrado.

internal data class ClipTransferResult(
    val actualStartMs: Long,
    val actualEndMs: Long,
)

private const val CLIP_TAG = "NuvioClipDownload"

/** How far past the marked end sample copying may run (B-frame reorder margin). */
private const val CLIP_END_MARGIN_US = 2_000_000L

private fun clipFailure(resource: org.jetbrains.compose.resources.StringResource): IOException =
    IOException(runBlocking { getString(resource) })

internal suspend fun transferClipDownload(
    item: DownloadItem,
    partialFile: File,
    client: OkHttpClient = downloadHttpClient,
    onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
): ClipTransferResult {
    val startMs = item.clipStartMs ?: throw clipFailure(Res.string.player_clip_download_failed_empty)
    val endMs = item.clipEndMs ?: throw clipFailure(Res.string.player_clip_download_failed_empty)
    require(File(item.fileName).name == item.fileName && item.fileName.isNotBlank())
    partialFile.parentFile?.mkdirs()
    if (partialFile.exists()) partialFile.delete()

    val kind = clipSourceKind(item.sourceUrl)
    val result = when {
        kind == ClipSourceKind.Hls ->
            transferHlsClip(item, partialFile, startMs, endMs, client, onProgress)
        kind == ClipSourceKind.DirectFile && looksLikeHlsPlaylist(item, client) ->
            transferHlsClip(item, partialFile, startMs, endMs, client, onProgress)
        kind == ClipSourceKind.DirectFile ->
            transferDirectFileClip(item, partialFile, startMs, endMs, onProgress)
        else -> throw clipFailure(Res.string.player_clip_download_failed_empty)
    }
    Log.i(
        CLIP_TAG,
        "clip done marked=${startMs}..${endMs} actual=${result.actualStartMs}..${result.actualEndMs} " +
            "bytes=${partialFile.length()}",
    )
    return result
}

/**
 * Token URLs often have no .m3u8 in the path. When the extension says
 * nothing, peek at the first bytes (Range request, headers respected)
 * instead of handing a playlist to MediaExtractor.
 */
private suspend fun looksLikeHlsPlaylist(item: DownloadItem, client: OkHttpClient): Boolean {
    val url = item.sourceUrl.trim()
    val path = url.substringBefore('?').substringBefore('#').lowercase()
    val knownDirect = listOf(".mp4", ".m4v", ".mkv", ".webm", ".mov", ".avi", ".ts", ".mpg", ".mpeg")
        .any { path.endsWith(it) }
    if (knownDirect || url.startsWith("file:", ignoreCase = true)) return false
    return withContext(Dispatchers.IO) {
        val request = clipRequestBuilder(item, url)
            .header("Range", "bytes=0-1023")
            .build()
        runCatching {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use false
                val head = ByteArray(1024)
                val read = response.body?.byteStream()?.read(head) ?: -1
                read > 0 && String(head, 0, read, Charsets.UTF_8).trimStart().startsWith("#EXTM3U")
            }
        }.getOrDefault(false)
    }
}

private fun clipRequestBuilder(item: DownloadItem, url: String): Request.Builder =
    Request.Builder().url(url).apply {
        item.sourceHeaders.forEach { (key, value) ->
            if (!key.equals("Range", true) && !key.equals("If-Range", true) &&
                !key.equals("Accept-Encoding", true)
            ) {
                header(key, value)
            }
        }
        header("Accept-Encoding", "identity")
    }

// ---------------------------------------------------------------------------
// HLS: segment concatenation
// ---------------------------------------------------------------------------

private suspend fun transferHlsClip(
    item: DownloadItem,
    partialFile: File,
    startMs: Long,
    endMs: Long,
    client: OkHttpClient,
    onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
): ClipTransferResult = coroutineScope {
    val activeCall = AtomicReference<Call?>()
    val transfer = async(Dispatchers.IO) {
        try {
            val media = fetchHlsMediaPlaylist(item, client, activeCall)
            if (media.playlist.isEncrypted) {
                throw clipFailure(Res.string.player_clip_download_failed_encrypted)
            }
            if (media.playlist.isLive) {
                throw clipFailure(Res.string.player_clip_download_failed_live)
            }
            val selected = selectHlsSegmentsForClip(media.playlist.segments, startMs, endMs)
            if (selected.isEmpty()) {
                throw clipFailure(Res.string.player_clip_download_failed_empty)
            }
            Log.i(CLIP_TAG, "hls clip segments=${selected.size} marked=${startMs}..${endMs}")

            var writtenBytes = 0L
            var segmentsDone = 0
            var writtenInitUri: String? = null
            FileOutputStream(partialFile).use { output ->
                for (segment in selected) {
                    ensureActive()
                    val initUri = segment.initUri
                    if (initUri != null && initUri != writtenInitUri) {
                        writtenBytes += downloadHlsPiece(
                            item = item,
                            client = client,
                            activeCall = activeCall,
                            url = resolveHlsUri(media.baseUrl, initUri),
                            byteRange = segment.initByteRange,
                            output = output,
                        )
                        writtenInitUri = initUri
                    }
                    writtenBytes += downloadHlsPiece(
                        item = item,
                        client = client,
                        activeCall = activeCall,
                        url = resolveHlsUri(media.baseUrl, segment.uri),
                        byteRange = segment.byteRange,
                        output = output,
                    )
                    segmentsDone += 1
                    val estimatedTotal = if (segmentsDone > 0) {
                        writtenBytes * selected.size / segmentsDone
                    } else {
                        null
                    }
                    onProgress(writtenBytes, estimatedTotal)
                }
                output.fd.sync()
            }
            ensureActive()
            if (writtenBytes <= 0L) {
                throw clipFailure(Res.string.player_clip_download_failed_empty)
            }
            onProgress(writtenBytes, writtenBytes)
            ClipTransferResult(
                actualStartMs = selected.first().startMs,
                actualEndMs = selected.last().endMs,
            )
        } catch (error: Exception) {
            // Closing a cancelled HTTP call throws IOException from its blocking read.
            ensureActive()
            throw error
        }
    }
    try {
        transfer.await()
    } finally {
        activeCall.get()?.cancel()
    }
}

private data class FetchedHlsMedia(
    val playlist: HlsPlaylist.Media,
    /** Final playlist URL after redirects; segment URIs resolve against it. */
    val baseUrl: String,
)

private suspend fun fetchHlsMediaPlaylist(
    item: DownloadItem,
    client: OkHttpClient,
    activeCall: AtomicReference<Call?>,
): FetchedHlsMedia {
    var url = item.sourceUrl.trim()
    // Master -> variant -> media. One hop only; a second master is not a
    // playable VOD playlist for clipping purposes.
    repeat(2) { hop ->
        currentCoroutineContext().ensureActive()
        val (text, finalUrl) = fetchHlsText(item, client, activeCall, url)
        when (val playlist = parseHlsPlaylist(text)) {
            is HlsPlaylist.Media -> return FetchedHlsMedia(playlist, finalUrl)
            is HlsPlaylist.Master -> {
                if (hop == 1) throw clipFailure(Res.string.player_clip_download_failed_empty)
                val variant = pickHlsVariantForClip(playlist.variants)
                    ?: throw clipFailure(Res.string.player_clip_download_failed_separate_audio)
                url = resolveHlsUri(finalUrl, variant.uri)
            }
            null -> throw clipFailure(Res.string.player_clip_download_failed_empty)
        }
    }
    throw clipFailure(Res.string.player_clip_download_failed_empty)
}

private suspend fun fetchHlsText(
    item: DownloadItem,
    client: OkHttpClient,
    activeCall: AtomicReference<Call?>,
    url: String,
): Pair<String, String> {
    currentCoroutineContext().ensureActive()
    val call = client.newCall(clipRequestBuilder(item, url).build())
    activeCall.set(call)
    return call.execute().use { response ->
        if (!response.isSuccessful) throw DownloadHttpException(response.code)
        val text = response.body?.string()
            ?: throw clipFailure(Res.string.player_clip_download_failed_empty)
        text to response.request.url.toString()
    }
}

private suspend fun downloadHlsPiece(
    item: DownloadItem,
    client: OkHttpClient,
    activeCall: AtomicReference<Call?>,
    url: String,
    byteRange: HlsByteRange?,
    output: FileOutputStream,
): Long {
    currentCoroutineContext().ensureActive()
    val builder = clipRequestBuilder(item, url)
    if (byteRange != null) {
        builder.header(
            "Range",
            "bytes=${byteRange.offset}-${byteRange.offset + byteRange.length - 1}",
        )
    }
    val call = client.newCall(builder.build())
    activeCall.set(call)
    return call.execute().use { response ->
        if (!response.isSuccessful) throw DownloadHttpException(response.code)
        val body = response.body ?: throw IOException("Clip segment response is empty")
        var toSkip = if (byteRange != null && response.code == 200) byteRange.offset else 0L
        var remaining = byteRange?.length ?: Long.MAX_VALUE
        var written = 0L
        body.byteStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (remaining > 0L) {
                currentCoroutineContext().ensureActive()
                val size = input.read(buffer)
                if (size == -1) break
                var offsetInBuffer = 0
                var count = size
                if (toSkip > 0L) {
                    val skipped = minOf(toSkip, size.toLong()).toInt()
                    toSkip -= skipped
                    offsetInBuffer += skipped
                    count -= skipped
                }
                if (count > remaining) count = remaining.toInt()
                if (count > 0) {
                    output.write(buffer, offsetInBuffer, count)
                    written += count
                    remaining -= count
                }
            }
        }
        if (byteRange != null && written != byteRange.length) {
            throw IOException("Clip segment ended before all bytes were received")
        }
        written
    }
}

private fun resolveHlsUri(baseUrl: String, uri: String): String =
    runCatching { URI(baseUrl).resolve(uri).toString() }.getOrDefault(uri)

// ---------------------------------------------------------------------------
// Direct file: sample copy between keyframes (no re-encode)
// ---------------------------------------------------------------------------

private suspend fun transferDirectFileClip(
    item: DownloadItem,
    partialFile: File,
    startMs: Long,
    endMs: Long,
    onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
): ClipTransferResult = withContext(Dispatchers.IO) {
    val extractor = MediaExtractor()
    var muxer: MediaMuxer? = null
    var muxerStarted = false
    try {
        val url = item.sourceUrl.trim()
        if (url.startsWith("file:", ignoreCase = true)) {
            extractor.setDataSource(File(URI(url)).absolutePath)
        } else {
            val headers = item.sourceHeaders.filterKeys { key ->
                !key.equals("Range", true) && !key.equals("Accept-Encoding", true)
            }
            extractor.setDataSource(url, headers)
        }

        var videoTrack = -1
        var audioTrack = -1
        for (index in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME).orEmpty()
            if (videoTrack < 0 && mime.startsWith("video/")) videoTrack = index
            if (audioTrack < 0 && mime.startsWith("audio/")) audioTrack = index
        }
        if (videoTrack < 0 && audioTrack < 0) {
            throw clipFailure(Res.string.player_clip_download_failed_codec)
        }
        // Dual audio: the first audio track is copied (the playing track is
        // not known here); noted as a limit in the feature list.
        val selectedTracks = listOf(videoTrack, audioTrack).filter { it >= 0 }
        selectedTracks.forEach { extractor.selectTrack(it) }

        val outputMuxer = MediaMuxer(
            partialFile.absolutePath,
            MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
        )
        muxer = outputMuxer
        val muxerTrackByExtractorTrack = mutableMapOf<Int, Int>()
        for (track in selectedTracks) {
            val format = extractor.getTrackFormat(track)
            val muxerTrack = try {
                outputMuxer.addTrack(format)
            } catch (error: IllegalArgumentException) {
                throw clipFailure(Res.string.player_clip_download_failed_codec)
            }
            muxerTrackByExtractorTrack[track] = muxerTrack
        }
        if (videoTrack >= 0) {
            val videoFormat = extractor.getTrackFormat(videoTrack)
            if (videoFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                runCatching {
                    outputMuxer.setOrientationHint(videoFormat.getInteger(MediaFormat.KEY_ROTATION))
                }
            }
        }
        outputMuxer.start()
        muxerStarted = true

        val startUs = startMs * 1_000L
        val endUs = endMs * 1_000L
        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

        var buffer = ByteBuffer.allocate(1024 * 1024)
        val bufferInfo = MediaCodec.BufferInfo()
        var baseUs: Long? = null
        var actualStartUs = startUs
        var actualEndUs = startUs
        var writtenSamples = 0
        var samplesSinceProgress = 0

        while (true) {
            if (!isActive) throw CancellationException("Clip download cancelled")
            val sampleSize = extractor.sampleSize
            if (sampleSize < 0L) break
            val trackIndex = extractor.sampleTrackIndex
            val muxerTrack = muxerTrackByExtractorTrack[trackIndex]
            val sampleTimeUs = extractor.sampleTime
            if (muxerTrack == null || sampleTimeUs < 0L) {
                extractor.advance()
                continue
            }
            if (writtenSamples > 0 && sampleTimeUs > endUs + CLIP_END_MARGIN_US) break
            val isVideo = trackIndex == videoTrack
            if (baseUs == null && isVideo) {
                // The keyframe the cut really starts on.
                baseUs = minOf(startUs, sampleTimeUs)
                actualStartUs = sampleTimeUs
            }
            if (!isVideo && sampleTimeUs < startUs) {
                extractor.advance()
                continue
            }
            if (sampleSize > buffer.capacity()) {
                buffer = ByteBuffer.allocate(sampleSize.toInt())
            }
            buffer.clear()
            val read = extractor.readSampleData(buffer, 0)
            if (read < 0) break
            val base = baseUs ?: startUs
            bufferInfo.set(
                0,
                read,
                (sampleTimeUs - base).coerceAtLeast(0L),
                if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else {
                    0
                },
            )
            outputMuxer.writeSampleData(muxerTrack, buffer, bufferInfo)
            writtenSamples += 1
            if (sampleTimeUs > actualEndUs) actualEndUs = sampleTimeUs
            samplesSinceProgress += 1
            if (samplesSinceProgress >= 32) {
                samplesSinceProgress = 0
                val fraction = if (endUs > startUs) {
                    ((sampleTimeUs - startUs).toDouble() / (endUs - startUs).toDouble())
                        .coerceIn(0.0, 1.0)
                } else {
                    0.0
                }
                val bytes = partialFile.length()
                val estimatedTotal = if (fraction > 0.02) {
                    (bytes / fraction).toLong().coerceAtLeast(bytes)
                } else {
                    null
                }
                onProgress(bytes, estimatedTotal)
            }
            extractor.advance()
        }

        if (writtenSamples == 0) {
            throw clipFailure(Res.string.player_clip_download_failed_empty)
        }
        outputMuxer.stop()
        muxerStarted = false
        val bytes = partialFile.length()
        onProgress(bytes, bytes)
        ClipTransferResult(
            actualStartMs = actualStartUs / 1_000L,
            actualEndMs = actualEndUs / 1_000L,
        )
    } finally {
        if (muxerStarted) {
            runCatching { muxer?.stop() }
        }
        runCatching { muxer?.release() }
        runCatching { extractor.release() }
    }
}
