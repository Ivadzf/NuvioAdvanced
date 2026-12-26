package com.nuvio.app.features.downloads

import com.nuvio.app.features.addons.httpGetTextWithHeaders
import com.nuvio.app.features.player.PlayerSubtitleCueParser
import com.nuvio.app.features.player.loadAddonSubtitles
import com.nuvio.app.features.streams.StreamSubtitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal object DownloadSubtitles {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun prepare(item: DownloadItem, localVideoUri: String): Unit = withContext(Dispatchers.Default) {
        val storage = DownloadSubtitleStorage(localVideoUri)
        val manifest = readManifest(storage)
        val saved = manifest.tracks.filter { storage.localFileUri(it.fileName) != null }.toMutableList()
        if (manifest.complete && saved.size == manifest.tracks.size) return@withContext
        var nextFileIndex = (saved.maxOfOrNull { it.fileName.substringBefore('.').toIntOrNull() ?: -1 } ?: -1) + 1
        val addonSubtitles = loadAddonSubtitles(item.subtitleRequests).map {
            StreamSubtitle(url = it.url, language = it.language, name = it.display)
        }
        val pending = (item.sourceSubtitles + addonSubtitles)
            .distinctBy { it.url }
            .filter { subtitle ->
                (subtitle.url.startsWith("https://", true) || subtitle.url.startsWith("http://", true)) &&
                    saved.none { it.sourceUrl == subtitle.url }
            }
        for (batch in pending.chunked(4)) {
            val fetched = coroutineScope {
                batch.map { subtitle ->
                    async {
                        val body = try {
                            withTimeoutOrNull(15_000L) {
                                httpGetTextWithHeaders(subtitle.url, subtitle.headers.orEmpty())
                            }?.takeIf { it.isNotBlank() && PlayerSubtitleCueParser.parse(it, subtitle.url).isNotEmpty() }
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            null
                        }
                        subtitle to body
                    }
                }.awaitAll()
            }
            for ((subtitle, body) in fetched) {
                currentCoroutineContext().ensureActive()
                if (body == null) continue
                val extension = PlayerSubtitleCueParser.fileExtension(body, subtitle.url)
                val fileName = "${nextFileIndex++}.$extension"
                try {
                    storage.write(fileName, body)
                    saved += DownloadedSubtitle(subtitle.url, fileName, subtitle.language, subtitle.name)
                    storage.write("manifest.json", json.encodeToString(SubtitleManifest(tracks = saved.toList())))
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                }
            }
        }
        currentCoroutineContext().ensureActive()
        runCatching {
            storage.write("manifest.json", json.encodeToString(SubtitleManifest(complete = true, tracks = saved)))
        }
        Unit
    }

    /**
     * Stores the HLS subtitle rendition the person chose (#547) in the
     * same sidecar storage and manifest as source/addon subtitles, so
     * offline playback offers it and the export-folder move carries it
     * along. Called after [prepare] joined, so the manifest write here
     * cannot race it. Throws when the write fails: completing without
     * the chosen subtitle must not pass silently.
     */
    fun saveChosenHlsSubtitle(
        localVideoUri: String,
        vttText: String,
        language: String?,
        name: String?,
    ) {
        val storage = DownloadSubtitleStorage(localVideoUri)
        val manifest = readManifest(storage)
        val sourceKey = chosenHlsSubtitleKey(language, name)
        val existing = manifest.tracks.firstOrNull { it.sourceUrl == sourceKey }
        val fileName = existing?.fileName ?: run {
            val nextIndex = (manifest.tracks
                .maxOfOrNull { it.fileName.substringBefore('.').toIntOrNull() ?: -1 }
                ?: -1) + 1
            "$nextIndex.vtt"
        }
        storage.write(fileName, vttText)
        val tracks = manifest.tracks.filter { it.sourceUrl != sourceKey } +
            DownloadedSubtitle(
                sourceUrl = sourceKey,
                fileName = fileName,
                language = language?.takeIf { it.isNotBlank() } ?: "und",
                name = name,
            )
        storage.write(
            "manifest.json",
            json.encodeToString(
                SubtitleManifest(complete = manifest.complete, tracks = tracks),
            ),
        )
    }

    /** Manifest key of the chosen HLS subtitle; also how share finds it. */
    fun chosenHlsSubtitleKey(language: String?, name: String?): String =
        "hls-subtitle:${language.orEmpty()}:${name.orEmpty()}"

    /**
     * The chosen HLS subtitle sidecar of a completed item, when it was
     * saved — share hands it out next to the video (#547). Works for
     * the SAF-folder location too, whose subtitle storage is keyed by
     * the content URI.
     */
    fun chosenHlsSubtitle(item: DownloadItem): StreamSubtitle? {
        val selection = item.hlsSubtitleSelection ?: return null
        val localVideoUri = item.localFileUri?.takeIf { it.isNotBlank() } ?: return null
        val storage = DownloadSubtitleStorage(localVideoUri)
        val key = chosenHlsSubtitleKey(selection.language, selection.name)
        val track = readManifest(storage).tracks
            .firstOrNull { it.sourceUrl == key } ?: return null
        val uri = storage.localFileUri(track.fileName) ?: return null
        return StreamSubtitle(url = uri, language = track.language, name = track.name)
    }

    fun localSubtitles(localVideoUri: String): List<StreamSubtitle> {
        if (!localVideoUri.startsWith("file:")) return emptyList()
        val storage = DownloadSubtitleStorage(localVideoUri)
        return readManifest(storage).tracks.mapNotNull { track ->
            val uri = storage.localFileUri(track.fileName) ?: return@mapNotNull null
            StreamSubtitle(url = uri, language = track.language, name = track.name)
        }
    }

    private fun readManifest(storage: DownloadSubtitleStorage): SubtitleManifest =
        runCatching {
            storage.read("manifest.json")?.let { json.decodeFromString<SubtitleManifest>(it) }
        }.getOrNull() ?: SubtitleManifest()
}

@Serializable
private data class SubtitleManifest(
    val complete: Boolean = false,
    val tracks: List<DownloadedSubtitle> = emptyList(),
)

@Serializable
private data class DownloadedSubtitle(
    val sourceUrl: String,
    val fileName: String,
    val language: String,
    val name: String? = null,
)

/** One downloaded subtitle segment: playlist timing plus its WebVTT text. */
internal data class HlsSubtitleSegmentText(
    val startMs: Long,
    val durationMs: Long,
    val text: String,
)

/**
 * Joins segmented HLS WebVTT into one sidecar .vtt — the format the
 * subtitle storage and the offline player already read, nothing new
 * invented. Cue times are normalized to the title timeline:
 * X-TIMESTAMP-MAP LOCAL wins when the segment declares it (absolute =
 * cue - LOCAL + segment start, which covers both local-clock and
 * absolute-clock segments); without it, each segment votes between
 * local and absolute cue times by which window its cues fall in.
 * Overlapping repeats across segment borders are deduplicated.
 * Null when no segment carries a parseable cue (fragmented-MP4 text,
 * error pages): the caller fails the chosen subtitle clearly.
 */
internal fun mergeHlsSubtitleVtt(segments: List<HlsSubtitleSegmentText>): String? {
    data class Cue(val startMs: Long, val endMs: Long, val text: String)

    val cues = mutableListOf<Cue>()
    for (segment in segments) {
        val parsed = PlayerSubtitleCueParser.parse(segment.text, "segment.vtt")
        if (parsed.isEmpty()) continue
        val localOffsetMs = parseVttTimestampMapLocalMs(segment.text)
        val offsetMs = when {
            localOffsetMs != null -> segment.startMs - localOffsetMs
            segment.startMs == 0L -> 0L
            else -> {
                val toleranceMs = 2_000L
                val absoluteVotes = parsed.count { cue ->
                    cue.startTimeMs >= segment.startMs - toleranceMs &&
                        cue.startTimeMs < segment.startMs + segment.durationMs + toleranceMs
                }
                val localVotes = parsed.count { cue ->
                    cue.startTimeMs >= -toleranceMs &&
                        cue.startTimeMs < segment.durationMs + toleranceMs
                }
                if (absoluteVotes > localVotes) 0L else segment.startMs
            }
        }
        for (cue in parsed) {
            val startMs = (cue.startTimeMs + offsetMs).coerceAtLeast(0L)
            val endMs = (cue.endTimeMs + offsetMs).coerceAtLeast(startMs + 1L)
            cues += Cue(startMs, endMs, cue.text)
        }
    }
    if (cues.isEmpty()) return null
    val ordered = cues
        .distinctBy { Triple(it.startMs, it.endMs, it.text) }
        .sortedWith(compareBy<Cue> { it.startMs }.thenBy { it.endMs })
    return buildString {
        append("WEBVTT\n\n")
        for (cue in ordered) {
            append(formatVttTime(cue.startMs))
            append(" --> ")
            append(formatVttTime(cue.endMs))
            append('\n')
            append(cue.text)
            append("\n\n")
        }
    }
}

/** LOCAL clock of an X-TIMESTAMP-MAP header, in ms; null when absent. */
private fun parseVttTimestampMapLocalMs(text: String): Long? {
    val line = text.lineSequence()
        .firstOrNull { it.trimStart().startsWith("X-TIMESTAMP-MAP", ignoreCase = true) }
        ?: return null
    val local = line.substringAfter("LOCAL:", "")
        .substringBefore(',')
        .trim()
        .takeIf { it.isNotEmpty() }
        ?: return null
    val parts = local.split(':')
    if (parts.size !in 2..3) return null
    val secondsParts = parts.last().split('.')
    val hours = if (parts.size == 3) parts[0].toLongOrNull() ?: return null else 0L
    val minutes = parts[parts.size - 2].toLongOrNull() ?: return null
    val seconds = secondsParts[0].toLongOrNull() ?: return null
    val millis = secondsParts.getOrNull(1)
        ?.padEnd(3, '0')?.take(3)?.toLongOrNull() ?: 0L
    return ((hours * 60L + minutes) * 60L + seconds) * 1_000L + millis
}

private fun formatVttTime(timeMs: Long): String {
    val totalSeconds = timeMs / 1_000L
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    val millis = timeMs % 1_000L
    return hours.toString().padStart(2, '0') + ":" +
        minutes.toString().padStart(2, '0') + ":" +
        seconds.toString().padStart(2, '0') + "." +
        millis.toString().padStart(3, '0')
}

internal expect class DownloadSubtitleStorage(localVideoUri: String) {
    fun read(fileName: String): String?
    fun write(fileName: String, text: String)
    fun localFileUri(fileName: String): String?
    fun remove()
}
