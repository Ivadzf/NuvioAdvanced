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
import nuvio.composeapp.generated.resources.downloads_hls_failed_chosen_audio
import nuvio.composeapp.generated.resources.downloads_hls_failed_chosen_subtitle
import nuvio.composeapp.generated.resources.downloads_hls_failed_codec
import nuvio.composeapp.generated.resources.downloads_hls_failed_empty
import nuvio.composeapp.generated.resources.downloads_hls_failed_encrypted
import nuvio.composeapp.generated.resources.downloads_hls_failed_live
import nuvio.composeapp.generated.resources.downloads_hls_failed_separate_audio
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
// dos segmentos. Audio em faixa separada (EXT-X-MEDIA): baixa video e
// audio em arquivos temporarios e junta num MP4 copiando as amostras
// (sem re-encodar); o nome final troca .ts por .mp4 no scheduler.
// Arquivo direto: MediaExtractor + MediaMuxer copiam as
// amostras entre os keyframes mais proximos. Pausar/cancelar cancela a
// coroutine (call HTTP cancelada junto); retomar recomeca o trecho do
// zero — trecho e curto e o .part parcial nao e reaproveitavel sem risco
// de arquivo quebrado.

internal data class ClipTransferResult(
    val actualStartMs: Long,
    val actualEndMs: Long,
    /** True when separate audio was muxed in: the file is an MP4, not concatenated segments. */
    val muxedSeparateAudio: Boolean = false,
    /** Chosen HLS subtitle (#547) merged to one WebVTT sidecar, when picked. */
    val chosenSubtitle: DownloadedHlsSubtitle? = null,
)

/** Chosen HLS subtitle rendition, merged into one WebVTT sidecar text. */
internal data class DownloadedHlsSubtitle(
    val vttText: String,
    val language: String?,
    val name: String?,
)

/** Outcome of a full-title HLS download. */
internal data class FullHlsTransferResult(
    /** Declared duration of the chosen variant's playlist. */
    val playlistDurationMs: Long,
    /** True when separate audio was muxed in: the file is an MP4, not concatenated segments. */
    val muxedSeparateAudio: Boolean,
    /** Chosen HLS subtitle (#547) merged to one WebVTT sidecar, when picked. */
    val chosenSubtitle: DownloadedHlsSubtitle? = null,
)

private const val CLIP_TAG = "NuvioClipDownload"

/** How far past the marked end sample copying may run (B-frame reorder margin). */
private const val CLIP_END_MARGIN_US = 2_000_000L

/**
 * A playlist that cannot be saved as a file (encrypted, separate
 * audio, live, empty, unplayable codec). Retrying cannot change the
 * playlist, so the scheduler fails the item at once with this message
 * instead of burning its network retries. [reason] lets the transfer
 * fall back to a muxed-audio variant when a separate-audio plan fails
 * on codec/encryption before giving up with the clear message.
 */
internal class HlsDownloadFailureException(
    message: String,
    val reason: HlsFailureReason = HlsFailureReason.Other,
) : IOException(message)

internal enum class HlsFailureReason {
    Encrypted,
    SeparateAudio,
    Live,
    Empty,
    Codec,
    /** The audio/subtitle track picked before downloading is gone/unfetchable. */
    ChosenTrack,
    Other,
}

private fun clipFailure(
    resource: org.jetbrains.compose.resources.StringResource,
    reason: HlsFailureReason = HlsFailureReason.Other,
): IOException = HlsDownloadFailureException(runBlocking { getString(resource) }, reason)

/** Localized refusal for each way an HLS playlist cannot be saved as a file. */
private data class HlsFailureMessages(
    val encrypted: org.jetbrains.compose.resources.StringResource,
    val separateAudio: org.jetbrains.compose.resources.StringResource,
    val live: org.jetbrains.compose.resources.StringResource,
    val empty: org.jetbrains.compose.resources.StringResource,
    val codec: org.jetbrains.compose.resources.StringResource,
    val chosenAudio: org.jetbrains.compose.resources.StringResource,
    val chosenSubtitle: org.jetbrains.compose.resources.StringResource,
)

private val CLIP_HLS_FAILURES = HlsFailureMessages(
    encrypted = Res.string.player_clip_download_failed_encrypted,
    separateAudio = Res.string.player_clip_download_failed_separate_audio,
    live = Res.string.player_clip_download_failed_live,
    empty = Res.string.player_clip_download_failed_empty,
    codec = Res.string.player_clip_download_failed_codec,
    chosenAudio = Res.string.downloads_hls_failed_chosen_audio,
    chosenSubtitle = Res.string.downloads_hls_failed_chosen_subtitle,
)

private val FULL_HLS_FAILURES = HlsFailureMessages(
    encrypted = Res.string.downloads_hls_failed_encrypted,
    separateAudio = Res.string.downloads_hls_failed_separate_audio,
    live = Res.string.downloads_hls_failed_live,
    empty = Res.string.downloads_hls_failed_empty,
    codec = Res.string.downloads_hls_failed_codec,
    chosenAudio = Res.string.downloads_hls_failed_chosen_audio,
    chosenSubtitle = Res.string.downloads_hls_failed_chosen_subtitle,
)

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
            "muxedSeparateAudio=${result.muxedSeparateAudio} bytes=${partialFile.length()}",
    )
    return result
}

/**
 * Full-title HLS download: every segment of the chosen variant,
 * without re-encoding — the same engine as the clip, over the whole
 * playlist. The largest usable variant wins (separate audio joined
 * into an MP4) unless the item carries a preferred height (batch /
 * Smart Downloads). Returns the playlist's declared duration so the
 * caller can store a total even when probing the file fails.
 *
 * Pausing/resuming restarts from zero, like a clip: a partial
 * concatenation cannot be resumed safely without knowing exactly
 * which segments landed. A separate-audio master downloads video and
 * audio and muxes them into an MP4 without re-encoding. Encrypted
 * and live playlists, and codecs the MP4 cannot copy, fail clearly
 * instead of saving a broken file.
 */
internal suspend fun transferFullHlsDownload(
    item: DownloadItem,
    partialFile: File,
    client: OkHttpClient = downloadHttpClient,
    onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
): FullHlsTransferResult {
    require(File(item.fileName).name == item.fileName && item.fileName.isNotBlank())
    partialFile.parentFile?.mkdirs()
    if (partialFile.exists()) partialFile.delete()

    val outcome = transferHlsPlaylist(
        item = item,
        partialFile = partialFile,
        client = client,
        failures = FULL_HLS_FAILURES,
        pickPlans = { master ->
            pickHlsPlansForDownload(
                master,
                item.hlsPreferredHeight,
                audioSelection = item.hlsAudioSelection,
                subtitleSelection = item.hlsSubtitleSelection,
            )
        },
        selectSegments = { media -> media.segments },
        onProgress = onProgress,
    )
    val tracksOk = if (outcome.muxedSeparateAudio) {
        // The joined MP4 must really carry both tracks; a mux that
        // silently dropped the audio is a failed download, not a file.
        hasAudioAndVideoTracks(partialFile)
    } else {
        hasPlayableTrack(partialFile)
    }
    if (!tracksOk) {
        // Segments concatenated into something with no audio/video
        // track at all (error pages served as segments, a codec the
        // container cannot carry): fail clearly instead of completing
        // a file nothing can play. An extractor that cannot parse the
        // file at all is not proof — that passes, the bytes are the
        // source's own.
        partialFile.delete()
        throw clipFailure(Res.string.downloads_hls_failed_codec, HlsFailureReason.Codec)
    }
    Log.i(
        CLIP_TAG,
        "hls full done segments=${outcome.segmentCount} " +
            "muxedSeparateAudio=${outcome.muxedSeparateAudio} " +
            "durationMs=${outcome.playlistDurationMs} bytes=${partialFile.length()}",
    )
    return FullHlsTransferResult(
        playlistDurationMs = outcome.playlistDurationMs,
        muxedSeparateAudio = outcome.muxedSeparateAudio,
        chosenSubtitle = outcome.chosenSubtitle,
    )
}

/** True only when the file parses and declares a video and an audio track. */
private fun hasAudioAndVideoTracks(file: File): Boolean {
    val extractor = MediaExtractor()
    return try {
        extractor.setDataSource(file.absolutePath)
        var hasVideo = false
        var hasAudio = false
        for (index in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(index)
                .getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith("video/")) hasVideo = true
            if (mime.startsWith("audio/")) hasAudio = true
        }
        hasVideo && hasAudio
    } catch (error: Exception) {
        false
    } finally {
        runCatching { extractor.release() }
    }
}

/** False only when the file parses and declares no audio/video track. */
private fun hasPlayableTrack(file: File): Boolean {
    val extractor = MediaExtractor()
    return try {
        extractor.setDataSource(file.absolutePath)
        (0 until extractor.trackCount).any { index ->
            val mime = extractor.getTrackFormat(index)
                .getString(MediaFormat.KEY_MIME).orEmpty()
            mime.startsWith("video/") || mime.startsWith("audio/")
        }
    } catch (error: Exception) {
        true
    } finally {
        runCatching { extractor.release() }
    }
}

/**
 * Token URLs often have no .m3u8 in the path. When the extension says
 * nothing, peek at the first bytes (Range request, headers respected)
 * instead of handing a playlist to MediaExtractor.
 */
internal suspend fun looksLikeHlsPlaylist(item: DownloadItem, client: OkHttpClient): Boolean {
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
): ClipTransferResult {
    val outcome = transferHlsPlaylist(
        item = item,
        partialFile = partialFile,
        client = client,
        failures = CLIP_HLS_FAILURES,
        pickPlans = { master ->
            pickHlsPlansForClip(
                master,
                audioSelection = item.hlsAudioSelection,
                subtitleSelection = item.hlsSubtitleSelection,
            )
        },
        selectSegments = { media ->
            selectHlsSegmentsForClip(media.segments, startMs, endMs)
        },
        onProgress = onProgress,
    )
    Log.i(
        CLIP_TAG,
        "hls clip segments=${outcome.segmentCount} " +
            "muxedSeparateAudio=${outcome.muxedSeparateAudio} marked=${startMs}..${endMs}",
    )
    return ClipTransferResult(
        actualStartMs = outcome.firstStartMs,
        actualEndMs = outcome.lastEndMs,
        muxedSeparateAudio = outcome.muxedSeparateAudio,
        chosenSubtitle = outcome.chosenSubtitle,
    )
}

private data class HlsTransferOutcome(
    val segmentCount: Int,
    val firstStartMs: Long,
    val lastEndMs: Long,
    /** Declared duration of the whole media playlist. */
    val playlistDurationMs: Long,
    /** True when separate audio was muxed in: the file is an MP4. */
    val muxedSeparateAudio: Boolean,
    /** Bytes of the finished partial file. */
    val finalBytes: Long,
    /** Chosen HLS subtitle (#547), fetched before the video segments. */
    val chosenSubtitle: DownloadedHlsSubtitle? = null,
)

/**
 * Shared HLS transfer for clip and full download. A direct media
 * playlist and a muxed-audio variant concatenate their selected
 * segments (init segment and byte ranges included) in playlist order
 * with the source headers on every request. A separate-audio plan
 * downloads the video and audio segment sets to temp files and muxes
 * them into an MP4 by copying samples — never re-encoding; a codec
 * the MP4 cannot copy (or an encrypted audio playlist) falls back to
 * the muxed plan when one exists, else fails with the clear message.
 * Progress is estimated from segment durations until the file closes.
 */
private suspend fun transferHlsPlaylist(
    item: DownloadItem,
    partialFile: File,
    client: OkHttpClient,
    failures: HlsFailureMessages,
    pickPlans: (HlsPlaylist.Master) -> List<HlsDownloadPlan>,
    selectSegments: (HlsPlaylist.Media) -> List<HlsSegment>,
    onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
): HlsTransferOutcome = coroutineScope {
    val activeCall = AtomicReference<Call?>()
    val transfer = async(Dispatchers.IO) {
        try {
            val outcome = when (val start = fetchHlsStart(item, client, activeCall, failures)) {
                is FetchedHlsStart.DirectMedia -> {
                    if (item.hlsAudioSelection != null) {
                        throw clipFailure(
                            failures.chosenAudio,
                            HlsFailureReason.ChosenTrack,
                        )
                    }
                    if (item.hlsSubtitleSelection != null) {
                        throw clipFailure(
                            failures.chosenSubtitle,
                            HlsFailureReason.ChosenTrack,
                        )
                    }
                    transferHlsPlan(
                        item = item,
                        partialFile = partialFile,
                        client = client,
                        activeCall = activeCall,
                        failures = failures,
                        videoMedia = start.media,
                        audioMedia = null,
                        audioLanguage = null,
                        chosenSubtitle = null,
                        selectSegments = selectSegments,
                        onProgress = onProgress,
                    )
                }
                is FetchedHlsStart.MasterPlaylist -> {
                    val plans = pickPlans(start.master)
                    if (plans.isEmpty()) {
                        // With an explicit track choice, empty plans mean
                        // the chosen audio/subtitle is no longer in the
                        // playlist: fail naming that, never substitute.
                        if (item.hlsAudioSelection != null) {
                            throw clipFailure(
                                failures.chosenAudio,
                                HlsFailureReason.ChosenTrack,
                            )
                        }
                        if (item.hlsSubtitleSelection != null) {
                            throw clipFailure(
                                failures.chosenSubtitle,
                                HlsFailureReason.ChosenTrack,
                            )
                        }
                        throw clipFailure(failures.separateAudio, HlsFailureReason.SeparateAudio)
                    }
                    var result: HlsTransferOutcome? = null
                    for ((index, plan) in plans.withIndex()) {
                        try {
                            result = transferHlsMasterPlan(
                                item = item,
                                partialFile = partialFile,
                                client = client,
                                activeCall = activeCall,
                                failures = failures,
                                masterBaseUrl = start.baseUrl,
                                plan = plan,
                                selectSegments = selectSegments,
                                onProgress = onProgress,
                            )
                            break
                        } catch (error: HlsDownloadFailureException) {
                            val canFallBack = index < plans.lastIndex &&
                                (error.reason == HlsFailureReason.Codec ||
                                    error.reason == HlsFailureReason.Encrypted)
                            if (!canFallBack) throw error
                            Log.i(
                                CLIP_TAG,
                                "hls separate-audio plan failed (${error.reason}), " +
                                    "falling back to the muxed variant",
                            )
                            if (partialFile.exists()) partialFile.delete()
                        }
                    }
                    result ?: throw clipFailure(failures.empty, HlsFailureReason.Empty)
                }
            }
            ensureActive()
            if (outcome.finalBytes <= 0L) {
                throw clipFailure(failures.empty, HlsFailureReason.Empty)
            }
            onProgress(outcome.finalBytes, outcome.finalBytes)
            outcome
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

/** Resolves one master plan to its media playlists, then transfers it. */
private suspend fun transferHlsMasterPlan(
    item: DownloadItem,
    partialFile: File,
    client: OkHttpClient,
    activeCall: AtomicReference<Call?>,
    failures: HlsFailureMessages,
    masterBaseUrl: String,
    plan: HlsDownloadPlan,
    selectSegments: (HlsPlaylist.Media) -> List<HlsSegment>,
    onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
): HlsTransferOutcome {
    if (plan.hasSeparateAudio && hlsCodecsNotCopyableToMp4(plan.variant.codecs)) {
        // Declared AC3/EAC3/DTS/Opus/VP9...: the MP4 join cannot copy
        // it, so fail (or fall back) before downloading anything.
        throw clipFailure(failures.codec, HlsFailureReason.Codec)
    }
    val videoMedia = fetchHlsMediaAt(
        item, client, activeCall, failures,
        resolveHlsUri(masterBaseUrl, plan.variant.uri),
    )
    val rendition = plan.audioRendition
    val renditionUri = rendition?.uri
    val audioMedia = if (renditionUri != null) {
        fetchHlsMediaAt(
            item, client, activeCall, failures,
            resolveHlsUri(masterBaseUrl, renditionUri),
        )
    } else {
        null
    }
    // The chosen subtitle downloads first, before gigabytes of video:
    // if it cannot be fetched or merged, the download fails now with
    // the clear message instead of completing without it (#547).
    val chosenSubtitle = plan.subtitleRendition?.let { subtitle ->
        fetchChosenHlsSubtitle(
            item = item,
            client = client,
            activeCall = activeCall,
            failures = failures,
            masterBaseUrl = masterBaseUrl,
            rendition = subtitle,
            selectSegments = selectSegments,
        )
    }
    return transferHlsPlan(
        item = item,
        partialFile = partialFile,
        client = client,
        activeCall = activeCall,
        failures = failures,
        videoMedia = videoMedia,
        audioMedia = audioMedia,
        audioLanguage = rendition?.language,
        chosenSubtitle = chosenSubtitle,
        selectSegments = selectSegments,
        onProgress = onProgress,
    )
}

/**
 * Downloads the subtitle rendition the person chose (#547) and merges
 * its WebVTT segments into one sidecar text. Encrypted, live, empty or
 * non-WebVTT (fragmented-MP4 text) subtitle playlists fail with the
 * chosen-subtitle message; plain network/HTTP errors keep their type
 * so the scheduler's normal retries still apply.
 */
private suspend fun fetchChosenHlsSubtitle(
    item: DownloadItem,
    client: OkHttpClient,
    activeCall: AtomicReference<Call?>,
    failures: HlsFailureMessages,
    masterBaseUrl: String,
    rendition: HlsSubtitleRendition,
    selectSegments: (HlsPlaylist.Media) -> List<HlsSegment>,
): DownloadedHlsSubtitle {
    fun chosenFailure(): IOException =
        clipFailure(failures.chosenSubtitle, HlsFailureReason.ChosenTrack)
    val renditionUri = rendition.uri ?: throw chosenFailure()
    val (text, baseUrl) = fetchHlsText(
        item, client, activeCall,
        resolveHlsUri(masterBaseUrl, renditionUri), failures,
    )
    val media = parseHlsPlaylist(text) as? HlsPlaylist.Media
        ?: throw chosenFailure()
    if (media.isEncrypted || media.isLive) throw chosenFailure()
    val selected = selectSegments(media)
    if (selected.isEmpty()) throw chosenFailure()
    if (selected.any { it.initUri != null || it.byteRange != null }) {
        // Fragmented-MP4 / byte-range text is not WebVTT segments;
        // saving it as a sidecar would produce a broken subtitle.
        throw chosenFailure()
    }
    val segmentTexts = mutableListOf<HlsSubtitleSegmentText>()
    for (batch in selected.chunked(8)) {
        val fetched = coroutineScope {
            batch.map { segment ->
                async(Dispatchers.IO) {
                    val (segmentText, _) = fetchHlsText(
                        item, client, activeCall,
                        resolveHlsUri(baseUrl, segment.uri), failures,
                    )
                    HlsSubtitleSegmentText(
                        startMs = segment.startMs,
                        durationMs = segment.durationMs,
                        text = segmentText,
                    )
                }
            }.map { it.await() }
        }
        segmentTexts += fetched
        currentCoroutineContext().ensureActive()
    }
    val merged = mergeHlsSubtitleVtt(segmentTexts) ?: throw chosenFailure()
    Log.i(
        CLIP_TAG,
        "hls chosen subtitle segments=${selected.size} chars=${merged.length}",
    )
    return DownloadedHlsSubtitle(
        vttText = merged,
        language = rendition.language,
        name = rendition.name,
    )
}

/**
 * Transfers one resolved plan: concatenation when [audioMedia] is
 * null, otherwise video+audio segment sets joined into an MP4.
 */
private suspend fun transferHlsPlan(
    item: DownloadItem,
    partialFile: File,
    client: OkHttpClient,
    activeCall: AtomicReference<Call?>,
    failures: HlsFailureMessages,
    videoMedia: FetchedHlsMedia,
    audioMedia: FetchedHlsMedia?,
    audioLanguage: String?,
    chosenSubtitle: DownloadedHlsSubtitle?,
    selectSegments: (HlsPlaylist.Media) -> List<HlsSegment>,
    onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
): HlsTransferOutcome {
    if (videoMedia.playlist.isEncrypted || audioMedia?.playlist?.isEncrypted == true) {
        throw clipFailure(failures.encrypted, HlsFailureReason.Encrypted)
    }
    if (videoMedia.playlist.isLive || audioMedia?.playlist?.isLive == true) {
        throw clipFailure(failures.live, HlsFailureReason.Live)
    }
    val videoSelected = selectSegments(videoMedia.playlist)
    if (videoSelected.isEmpty()) {
        throw clipFailure(failures.empty, HlsFailureReason.Empty)
    }
    val audioSelected = audioMedia?.let { selectSegments(it.playlist) }
    if (audioMedia != null && audioSelected.isNullOrEmpty()) {
        // The audio playlist covers none of the selected range: saving
        // the video alone would silently drop the sound.
        throw clipFailure(failures.separateAudio, HlsFailureReason.SeparateAudio)
    }

    val totalDurationMs = videoSelected.sumOf { it.durationMs } +
        (audioSelected?.sumOf { it.durationMs } ?: 0L)
    val progress = HlsSegmentProgress(totalDurationMs, onProgress)

    if (audioMedia == null || audioSelected == null) {
        val written = downloadHlsSegments(
            item, client, activeCall, videoMedia, videoSelected, partialFile, progress,
        )
        return HlsTransferOutcome(
            segmentCount = videoSelected.size,
            firstStartMs = videoSelected.first().startMs,
            lastEndMs = videoSelected.last().endMs,
            playlistDurationMs = videoMedia.playlist.totalDurationMs,
            muxedSeparateAudio = false,
            finalBytes = written,
            chosenSubtitle = chosenSubtitle,
        )
    }

    // Separate audio: stage both segment sets, then join by copying
    // samples into an MP4. Temps live beside the partial and are
    // always removed; pausing/cancelling restarts from zero like the
    // concatenation path.
    val videoTemp = File(partialFile.path + ".video")
    val audioTemp = File(partialFile.path + ".audio")
    try {
        downloadHlsSegments(
            item, client, activeCall, videoMedia, videoSelected, videoTemp, progress,
        )
        downloadHlsSegments(
            item, client, activeCall, audioMedia, audioSelected, audioTemp, progress,
        )
        currentCoroutineContext().ensureActive()
        val muxedBytes = muxSeparateAudioHls(
            videoFile = videoTemp,
            audioFile = audioTemp,
            outputFile = partialFile,
            audioLanguage = audioLanguage,
            failures = failures,
        )
        return HlsTransferOutcome(
            segmentCount = videoSelected.size + audioSelected.size,
            firstStartMs = videoSelected.first().startMs,
            lastEndMs = videoSelected.last().endMs,
            playlistDurationMs = videoMedia.playlist.totalDurationMs,
            muxedSeparateAudio = true,
            finalBytes = muxedBytes,
            chosenSubtitle = chosenSubtitle,
        )
    } finally {
        if (videoTemp.exists()) videoTemp.delete()
        if (audioTemp.exists()) audioTemp.delete()
    }
}

/** Byte progress estimated from segment durations, shared by both segment sets. */
private class HlsSegmentProgress(
    private val totalDurationMs: Long,
    private val onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
) {
    private var writtenBytes = 0L
    private var doneDurationMs = 0L

    fun segmentDone(bytes: Long, durationMs: Long) {
        writtenBytes += bytes
        doneDurationMs += durationMs
        val estimatedTotal = if (doneDurationMs > 0L && totalDurationMs > 0L) {
            (writtenBytes.toDouble() * totalDurationMs.toDouble() /
                doneDurationMs.toDouble()).toLong()
                .coerceAtLeast(writtenBytes)
        } else {
            null
        }
        onProgress(writtenBytes, estimatedTotal)
    }
}

/** Downloads [selected] segments (init + byte ranges) concatenated into [outputFile]. */
private suspend fun downloadHlsSegments(
    item: DownloadItem,
    client: OkHttpClient,
    activeCall: AtomicReference<Call?>,
    media: FetchedHlsMedia,
    selected: List<HlsSegment>,
    outputFile: File,
    progress: HlsSegmentProgress,
): Long {
    var writtenBytes = 0L
    var writtenInitUri: String? = null
    FileOutputStream(outputFile).use { output ->
        for (segment in selected) {
            currentCoroutineContext().ensureActive()
            var segmentBytes = 0L
            val initUri = segment.initUri
            if (initUri != null && initUri != writtenInitUri) {
                segmentBytes += downloadHlsPiece(
                    item = item,
                    client = client,
                    activeCall = activeCall,
                    url = resolveHlsUri(media.baseUrl, initUri),
                    byteRange = segment.initByteRange,
                    output = output,
                )
                writtenInitUri = initUri
            }
            segmentBytes += downloadHlsPiece(
                item = item,
                client = client,
                activeCall = activeCall,
                url = resolveHlsUri(media.baseUrl, segment.uri),
                byteRange = segment.byteRange,
                output = output,
            )
            writtenBytes += segmentBytes
            progress.segmentDone(segmentBytes, segment.durationMs)
        }
        output.fd.sync()
    }
    return writtenBytes
}

/**
 * Joins a video-only and an audio-only segment file into one MP4 by
 * copying samples (MediaExtractor + MediaMuxer, no re-encode).
 * Timestamps keep their relative offset so A/V sync survives segment
 * clocks that start away from zero; samples interleave by PTS, which
 * the MP4 muxer requires. A codec the muxer refuses, a missing track
 * or an unparsable segment file fails clearly with the codec /
 * separate-audio message instead of saving a broken file.
 */
private suspend fun muxSeparateAudioHls(
    videoFile: File,
    audioFile: File,
    outputFile: File,
    audioLanguage: String?,
    failures: HlsFailureMessages,
): Long {
    val videoExtractor = MediaExtractor()
    val audioExtractor = MediaExtractor()
    var muxer: MediaMuxer? = null
    var muxerStarted = false
    try {
        try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            audioExtractor.setDataSource(audioFile.absolutePath)
        } catch (error: IOException) {
            throw clipFailure(failures.codec, HlsFailureReason.Codec)
        }
        val videoTrack = firstTrackOfKind(videoExtractor, "video/")
        if (videoTrack < 0) {
            throw clipFailure(failures.codec, HlsFailureReason.Codec)
        }
        val audioTrack = firstTrackOfKind(audioExtractor, "audio/")
        if (audioTrack < 0) {
            throw clipFailure(failures.separateAudio, HlsFailureReason.SeparateAudio)
        }
        videoExtractor.selectTrack(videoTrack)
        audioExtractor.selectTrack(audioTrack)
        if (videoExtractor.sampleSize < 0L) {
            throw clipFailure(failures.codec, HlsFailureReason.Codec)
        }
        if (audioExtractor.sampleSize < 0L) {
            throw clipFailure(failures.separateAudio, HlsFailureReason.SeparateAudio)
        }

        val outputMuxer = MediaMuxer(
            outputFile.absolutePath,
            MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
        )
        muxer = outputMuxer
        val videoFormat = videoExtractor.getTrackFormat(videoTrack)
        val audioFormat = audioExtractor.getTrackFormat(audioTrack)
        if (!audioLanguage.isNullOrBlank() &&
            !audioFormat.containsKey(MediaFormat.KEY_LANGUAGE)
        ) {
            runCatching { audioFormat.setString(MediaFormat.KEY_LANGUAGE, audioLanguage) }
        }
        val videoMuxerTrack = try {
            outputMuxer.addTrack(videoFormat)
        } catch (error: IllegalArgumentException) {
            throw clipFailure(failures.codec, HlsFailureReason.Codec)
        }
        val audioMuxerTrack = try {
            outputMuxer.addTrack(audioFormat)
        } catch (error: IllegalArgumentException) {
            throw clipFailure(failures.codec, HlsFailureReason.Codec)
        }
        if (videoFormat.containsKey(MediaFormat.KEY_ROTATION)) {
            runCatching {
                outputMuxer.setOrientationHint(videoFormat.getInteger(MediaFormat.KEY_ROTATION))
            }
        }
        outputMuxer.start()
        muxerStarted = true

        // Relative A/V offset is sync: both clocks shift by the same base.
        val firstVideoUs = videoExtractor.sampleTime
        val firstAudioUs = audioExtractor.sampleTime
        val baseUs = when {
            firstVideoUs >= 0L && firstAudioUs >= 0L -> minOf(firstVideoUs, firstAudioUs)
            firstVideoUs >= 0L -> firstVideoUs
            else -> firstAudioUs.coerceAtLeast(0L)
        }

        val video = MuxTrackState(videoExtractor, videoMuxerTrack)
        val audio = MuxTrackState(audioExtractor, audioMuxerTrack)
        var buffer = ByteBuffer.allocate(1024 * 1024)
        val bufferInfo = MediaCodec.BufferInfo()
        var samplesSinceCheck = 0

        while (true) {
            val videoTimeUs = if (video.extractor.sampleSize >= 0L) {
                video.extractor.sampleTime
            } else {
                Long.MAX_VALUE
            }
            val audioTimeUs = if (audio.extractor.sampleSize >= 0L) {
                audio.extractor.sampleTime
            } else {
                Long.MAX_VALUE
            }
            if (videoTimeUs == Long.MAX_VALUE && audioTimeUs == Long.MAX_VALUE) break
            val track = if (audioTimeUs < videoTimeUs) audio else video
            val sampleSize = track.extractor.sampleSize
            val sampleTimeUs = track.extractor.sampleTime
            if (sampleSize < 0L || sampleTimeUs < 0L) {
                track.extractor.advance()
                continue
            }
            if (sampleSize > MAX_MUX_SAMPLE_BYTES) {
                throw clipFailure(failures.codec, HlsFailureReason.Codec)
            }
            if (sampleSize > buffer.capacity()) {
                buffer = ByteBuffer.allocate(sampleSize.toInt())
            }
            buffer.clear()
            val read = track.extractor.readSampleData(buffer, 0)
            if (read < 0) {
                track.extractor.advance()
                continue
            }
            // A timestamp reset mid-playlist (discontinuity) would send
            // PTS hours backwards; shift the rest of the track forward
            // instead. B-frame reorder stays well under the threshold.
            var ptsUs = sampleTimeUs - baseUs + track.offsetUs
            if (track.lastPtsUs >= 0L && ptsUs < track.lastPtsUs - MUX_DISCONTINUITY_US) {
                track.offsetUs += track.lastPtsUs - ptsUs + MUX_DISCONTINUITY_STEP_US
                ptsUs = sampleTimeUs - baseUs + track.offsetUs
            }
            bufferInfo.set(
                0,
                read,
                ptsUs.coerceAtLeast(0L),
                if (track.extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else {
                    0
                },
            )
            try {
                outputMuxer.writeSampleData(track.muxerTrack, buffer, bufferInfo)
            } catch (error: IllegalArgumentException) {
                throw clipFailure(failures.codec, HlsFailureReason.Codec)
            } catch (error: IllegalStateException) {
                throw clipFailure(failures.codec, HlsFailureReason.Codec)
            }
            track.lastPtsUs = ptsUs
            track.samples += 1
            samplesSinceCheck += 1
            if (samplesSinceCheck >= 64) {
                samplesSinceCheck = 0
                currentCoroutineContext().ensureActive()
            }
            track.extractor.advance()
        }

        if (video.samples == 0) {
            throw clipFailure(failures.codec, HlsFailureReason.Codec)
        }
        if (audio.samples == 0) {
            throw clipFailure(failures.separateAudio, HlsFailureReason.SeparateAudio)
        }
        try {
            outputMuxer.stop()
        } catch (error: IllegalStateException) {
            throw clipFailure(failures.codec, HlsFailureReason.Codec)
        }
        muxerStarted = false
        Log.i(
            CLIP_TAG,
            "hls mux done videoSamples=${video.samples} audioSamples=${audio.samples} " +
                "bytes=${outputFile.length()}",
        )
        return outputFile.length()
    } finally {
        if (muxerStarted) {
            runCatching { muxer?.stop() }
        }
        runCatching { muxer?.release() }
        runCatching { videoExtractor.release() }
        runCatching { audioExtractor.release() }
    }
}

private class MuxTrackState(
    val extractor: MediaExtractor,
    val muxerTrack: Int,
) {
    var lastPtsUs: Long = -1L
    var offsetUs: Long = 0L
    var samples: Int = 0
}

/** Largest single sample the mux copy will buffer; beyond this the file is not sane media. */
private const val MAX_MUX_SAMPLE_BYTES = 64L * 1024L * 1024L

/** Backward PTS jump larger than this is a clock reset, not B-frame reorder. */
private const val MUX_DISCONTINUITY_US = 1_000_000L

/** Forward step applied after a clock reset so the track stays monotonic. */
private const val MUX_DISCONTINUITY_STEP_US = 40_000L

private fun firstTrackOfKind(extractor: MediaExtractor, mimePrefix: String): Int {
    for (index in 0 until extractor.trackCount) {
        val mime = extractor.getTrackFormat(index)
            .getString(MediaFormat.KEY_MIME).orEmpty()
        if (mime.startsWith(mimePrefix)) return index
    }
    return -1
}

private data class FetchedHlsMedia(
    val playlist: HlsPlaylist.Media,
    /** Final playlist URL after redirects; segment URIs resolve against it. */
    val baseUrl: String,
)

private sealed interface FetchedHlsStart {
    data class DirectMedia(val media: FetchedHlsMedia) : FetchedHlsStart

    data class MasterPlaylist(
        val master: HlsPlaylist.Master,
        /** Final master URL after redirects; variant/rendition URIs resolve against it. */
        val baseUrl: String,
    ) : FetchedHlsStart
}

private suspend fun fetchHlsStart(
    item: DownloadItem,
    client: OkHttpClient,
    activeCall: AtomicReference<Call?>,
    failures: HlsFailureMessages,
): FetchedHlsStart {
    val (text, finalUrl) = fetchHlsText(item, client, activeCall, item.sourceUrl.trim(), failures)
    return when (val playlist = parseHlsPlaylist(text)) {
        is HlsPlaylist.Media -> FetchedHlsStart.DirectMedia(FetchedHlsMedia(playlist, finalUrl))
        is HlsPlaylist.Master -> FetchedHlsStart.MasterPlaylist(playlist, finalUrl)
        null -> throw clipFailure(failures.empty, HlsFailureReason.Empty)
    }
}

private suspend fun fetchHlsMediaAt(
    item: DownloadItem,
    client: OkHttpClient,
    activeCall: AtomicReference<Call?>,
    failures: HlsFailureMessages,
    url: String,
): FetchedHlsMedia {
    val (text, finalUrl) = fetchHlsText(item, client, activeCall, url, failures)
    return when (val playlist = parseHlsPlaylist(text)) {
        is HlsPlaylist.Media -> FetchedHlsMedia(playlist, finalUrl)
        // Master -> variant -> media is one hop; a second master is not
        // a playable VOD playlist for saving purposes.
        is HlsPlaylist.Master -> throw clipFailure(failures.empty, HlsFailureReason.Empty)
        null -> throw clipFailure(failures.empty, HlsFailureReason.Empty)
    }
}

private suspend fun fetchHlsText(
    item: DownloadItem,
    client: OkHttpClient,
    activeCall: AtomicReference<Call?>,
    url: String,
    failures: HlsFailureMessages,
): Pair<String, String> {
    currentCoroutineContext().ensureActive()
    val call = client.newCall(clipRequestBuilder(item, url).build())
    activeCall.set(call)
    return call.execute().use { response ->
        if (!response.isSuccessful) throw DownloadHttpException(response.code)
        val text = response.body?.string()
            ?: throw clipFailure(failures.empty, HlsFailureReason.Empty)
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
