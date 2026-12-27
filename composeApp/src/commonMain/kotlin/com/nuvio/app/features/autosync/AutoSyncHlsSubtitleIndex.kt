package com.nuvio.app.features.autosync

import com.nuvio.app.features.player.SubtitleSyncCue
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.math.roundToLong

/**
 * Embedded subtitle reference for HLS sources.
 *
 * An HLS subtitle rendition never reaches the container index (there is no Matroska Cues or
 * MP4 moov to read) and, while an add-on subtitle is selected, ExoPlayer does not load the
 * embedded rendition at all — so the live cue store stays empty and AutoSync used to report
 * "no embedded subtitles" for a track the panel clearly listed. This reads the master
 * playlist's subtitle renditions directly and samples WebVTT segments spread across the
 * whole timeline, which is enough for the sampled-reference alignment path.
 */
internal object AutoSyncHlsSubtitleIndex {
    private const val MAX_RENDITIONS = 4
    private const val MAX_SAMPLED_SEGMENTS = 24
    private const val SEGMENT_FETCH_PARALLELISM = 8
    private const val MAX_PLAYLIST_BYTES = 1024 * 1024
    private const val MAX_SEGMENT_BYTES = 512 * 1024
    private const val MIN_SAMPLED_CUES = 8
    private const val MIN_SAMPLED_SPAN_MS = 30_000L

    internal data class Rendition(
        val uri: String,
        val language: String?,
        val name: String?,
        val forced: Boolean,
        val isDefault: Boolean,
        val hearingImpaired: Boolean,
    )

    internal data class Segment(val uri: String, val startMs: Long, val durationMs: Long)

    fun looksLikePlaylist(bytes: ByteArray): Boolean {
        var index = 0
        // Skip a UTF-8 BOM and leading whitespace some CDNs prepend.
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        ) {
            index = 3
        }
        while (index < bytes.size && bytes[index].toInt().toChar().isWhitespace()) index++
        val magic = "#EXTM3U"
        if (bytes.size - index < magic.length) return false
        return magic.indices.all { offset -> bytes[index + offset].toInt().toChar() == magic[offset] }
    }

    suspend fun load(
        sourceUrl: String,
        sourceHeaders: Map<String, String>,
        masterText: String?,
        startedAtNs: Long,
    ): IndexedEmbeddedTimeline? {
        val master = masterText?.takeIf { it.contains("#EXTM3U") }
            ?: fetchText(sourceUrl, sourceHeaders, MAX_PLAYLIST_BYTES)
            ?: return null
        val renditions = parseSubtitleRenditions(master, sourceUrl)
        if (renditions.isEmpty()) {
            // A master playlist with no subtitle rendition is proof, like the container
            // paths: report no tracks instead of waiting on the live store.
            return if (master.contains("#EXT-X-STREAM-INF") || master.contains("#EXT-X-MEDIA")) {
                IndexedEmbeddedTimeline(
                    tracks = emptyList(),
                    source = "hls-no-subtitle-renditions",
                    bytesDownloaded = master.length.toLong(),
                    rangeRequests = 0,
                    loadMs = (autoSyncNanoTime() - startedAtNs) / 1_000_000L,
                    skipLiveFallbackWait = true,
                    noSubtitleTracks = true,
                )
            } else {
                null
            }
        }

        val tracks = mutableListOf<ReferenceTrack>()
        var bytesDownloaded = master.length.toLong()
        for ((index, rendition) in renditions.take(MAX_RENDITIONS).withIndex()) {
            val playlist = fetchText(rendition.uri, sourceHeaders, MAX_PLAYLIST_BYTES) ?: continue
            bytesDownloaded += playlist.length
            val segments = parseSegments(playlist, rendition.uri)
            if (segments.isEmpty()) continue
            val sampled = sampleSegments(segments)
            val cues = fetchSegmentCues(sampled, sourceHeaders)
            bytesDownloaded += cues.second
            val timeline = cues.first
            if (timeline.size < MIN_SAMPLED_CUES) continue
            val spanMs = timeline.last().startTimeMs - timeline.first().startTimeMs
            if (spanMs < MIN_SAMPLED_SPAN_MS) continue

            var selectionFlags = 0
            if (rendition.isDefault) {
                selectionFlags = selectionFlags or AutoSyncTrackFlags.SELECTION_FLAG_DEFAULT
            }
            if (rendition.forced) {
                selectionFlags = selectionFlags or AutoSyncTrackFlags.SELECTION_FLAG_FORCED
            }
            var roleFlags = AutoSyncTrackFlags.ROLE_FLAG_SUBTITLE
            if (rendition.hearingImpaired) {
                roleFlags = roleFlags or AutoSyncTrackFlags.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND
            }
            tracks += ReferenceTrack(
                key = "hls-rendition:$index",
                language = rendition.language,
                cues = timeline,
                label = rendition.name,
                selectionFlags = selectionFlags,
                roleFlags = roleFlags,
                generation = -1L,
                sampled = sampled.size < segments.size,
            )
        }
        if (tracks.isEmpty()) return null
        return IndexedEmbeddedTimeline(
            tracks = tracks,
            source = "hls-subtitle-rendition",
            bytesDownloaded = bytesDownloaded,
            rangeRequests = 0,
            loadMs = (autoSyncNanoTime() - startedAtNs) / 1_000_000L,
        )
    }

    private suspend fun fetchSegmentCues(
        segments: List<Segment>,
        sourceHeaders: Map<String, String>,
    ): Pair<List<SubtitleSyncCue>, Long> {
        var bytes = 0L
        val perSegment = mutableListOf<List<SubtitleSyncCue>>()
        for (chunk in segments.chunked(SEGMENT_FETCH_PARALLELISM)) {
            val fetched = coroutineScope {
                chunk.map { segment ->
                    async { segment to fetchText(segment.uri, sourceHeaders, MAX_SEGMENT_BYTES) }
                }.awaitAll()
            }
            for ((segment, body) in fetched) {
                if (body == null) continue
                bytes += body.length
                perSegment += offsetSegmentCues(
                    cues = AutoSyncSubtitleCueParser.parse(body, sourceUrl = segment.uri),
                    segmentStartMs = segment.startMs,
                )
            }
        }
        val cues = perSegment.flatten()
            .filter { it.text.isNotBlank() }
            .distinctBy { cue -> "${cue.startTimeMs}:${cue.endTimeMs}:${cue.text}" }
            .sortedBy { it.startTimeMs }
        return cues to bytes
    }

    /**
     * WebVTT segment cues usually carry absolute media time; some packagers emit times
     * relative to the segment. A cue that starts well before its segment cannot be absolute,
     * so the whole segment is shifted by the segment start in that case.
     */
    internal fun offsetSegmentCues(
        cues: List<SubtitleSyncCue>,
        segmentStartMs: Long,
    ): List<SubtitleSyncCue> {
        if (cues.isEmpty() || segmentStartMs <= 0L) return cues
        val firstStart = cues.minOf { it.startTimeMs }
        if (firstStart >= segmentStartMs - SEGMENT_TIME_TOLERANCE_MS) return cues
        return cues.map { cue ->
            cue.copy(
                startTimeMs = cue.startTimeMs + segmentStartMs,
                endTimeMs = cue.endTimeMs + segmentStartMs,
            )
        }
    }

    private const val SEGMENT_TIME_TOLERANCE_MS = 2_000L

    internal fun sampleSegments(segments: List<Segment>): List<Segment> {
        if (segments.size <= MAX_SAMPLED_SEGMENTS) return segments
        val step = segments.size.toDouble() / MAX_SAMPLED_SEGMENTS
        return (0 until MAX_SAMPLED_SEGMENTS).map { slot ->
            segments[(slot * step).toInt().coerceIn(0, segments.lastIndex)]
        }.distinctBy { it.uri }
    }

    internal fun parseSubtitleRenditions(master: String, masterUrl: String): List<Rendition> {
        val renditions = mutableListOf<Rendition>()
        for (rawLine in master.lineSequence()) {
            val line = rawLine.trim()
            if (!line.startsWith("#EXT-X-MEDIA:")) continue
            val attributes = parseAttributes(line.substringAfter("#EXT-X-MEDIA:"))
            if (!attributes["TYPE"].equals("SUBTITLES", ignoreCase = true)) continue
            val uri = attributes["URI"]?.takeIf { it.isNotBlank() } ?: continue
            val characteristics = attributes["CHARACTERISTICS"].orEmpty()
            renditions += Rendition(
                uri = resolveUri(masterUrl, uri),
                language = attributes["LANGUAGE"]?.takeIf { it.isNotBlank() },
                name = attributes["NAME"]?.takeIf { it.isNotBlank() },
                forced = attributes["FORCED"].equals("YES", ignoreCase = true),
                isDefault = attributes["DEFAULT"].equals("YES", ignoreCase = true),
                hearingImpaired = characteristics.contains(
                    "public.accessibility.transcribes-spoken-dialog",
                    ignoreCase = true,
                ) || characteristics.contains("SDH", ignoreCase = true),
            )
        }
        return renditions
    }

    internal fun parseSegments(playlist: String, playlistUrl: String): List<Segment> {
        val segments = mutableListOf<Segment>()
        var nextDurationMs = 0L
        var startMs = 0L
        for (rawLine in playlist.lineSequence()) {
            val line = rawLine.trim()
            when {
                line.startsWith("#EXTINF:") -> {
                    val seconds = line.substringAfter("#EXTINF:")
                        .substringBefore(',')
                        .trim()
                        .toDoubleOrNull()
                    nextDurationMs = seconds?.let { (it * 1_000.0).roundToLong() } ?: 0L
                }
                line.isEmpty() || line.startsWith("#") -> Unit
                else -> {
                    segments += Segment(
                        uri = resolveUri(playlistUrl, line),
                        startMs = startMs,
                        durationMs = nextDurationMs,
                    )
                    startMs += nextDurationMs
                    nextDurationMs = 0L
                }
            }
        }
        return segments
    }

    internal fun parseAttributes(payload: String): Map<String, String> {
        val attributes = mutableMapOf<String, String>()
        var index = 0
        while (index < payload.length) {
            val equals = payload.indexOf('=', index)
            if (equals < 0) break
            val key = payload.substring(index, equals).trim().uppercase()
            var valueEnd: Int
            val value: String
            if (equals + 1 < payload.length && payload[equals + 1] == '"') {
                val closing = payload.indexOf('"', equals + 2)
                if (closing < 0) break
                value = payload.substring(equals + 2, closing)
                valueEnd = closing + 1
            } else {
                val comma = payload.indexOf(',', equals + 1)
                valueEnd = if (comma < 0) payload.length else comma
                value = payload.substring(equals + 1, valueEnd).trim()
            }
            if (key.isNotEmpty()) attributes[key] = value
            index = valueEnd
            while (index < payload.length && (payload[index] == ',' || payload[index] == ' ')) index++
        }
        return attributes
    }

    internal fun resolveUri(baseUrl: String, reference: String): String {
        val trimmed = reference.trim()
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return trimmed
        }
        val schemeEnd = baseUrl.indexOf("://")
        if (schemeEnd < 0) return trimmed
        val authorityEnd = baseUrl.indexOf('/', schemeEnd + 3)
        val origin = if (authorityEnd < 0) baseUrl else baseUrl.substring(0, authorityEnd)
        if (trimmed.startsWith("//")) {
            return baseUrl.substring(0, schemeEnd + 1) + trimmed
        }
        if (trimmed.startsWith("/")) return origin + trimmed
        val basePath = baseUrl.substringBefore('?').substringBefore('#')
        val directory = basePath.substringBeforeLast('/', missingDelimiterValue = origin)
        return "$directory/$trimmed"
    }

    private suspend fun fetchText(
        url: String,
        sourceHeaders: Map<String, String>,
        maxBytes: Int,
    ): String? = try {
        val response = AutoSyncSubtitleHttp.get(
            url = url,
            headers = mapOf("Accept" to "*/*") + sourceHeaders,
            maxResponseBodyBytes = maxBytes,
        )
        response.body.takeIf { response.status in 200..299 && it.isNotBlank() }
    } catch (cancel: kotlinx.coroutines.CancellationException) {
        throw cancel
    } catch (_: Exception) {
        null
    }
}
