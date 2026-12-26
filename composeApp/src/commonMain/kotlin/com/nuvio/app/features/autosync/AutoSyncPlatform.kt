package com.nuvio.app.features.autosync

import kotlin.time.TimeSource

/*
 * The few platform services AutoSync needs. Everything else in the AutoSync engine is shared,
 * so Android, iOS and desktop run the same analysis.
 */

private val autoSyncClockOrigin = TimeSource.Monotonic.markNow()

/** Monotonic milliseconds, the shared stand-in for Android's SystemClock.elapsedRealtime(). */
internal fun autoSyncElapsedRealtimeMs(): Long = autoSyncClockOrigin.elapsedNow().inWholeMilliseconds

/** Monotonic nanoseconds, the shared stand-in for System.nanoTime(). */
internal fun autoSyncNanoTime(): Long = autoSyncClockOrigin.elapsedNow().inWholeNanoseconds

/**
 * Track selection and role flags, with the same values as Media3's `C` constants so flags read
 * from Media3 formats and from container indexes compare equally.
 */
internal object AutoSyncTrackFlags {
    const val SELECTION_FLAG_DEFAULT = 1
    const val SELECTION_FLAG_FORCED = 2
    const val ROLE_FLAG_COMMENTARY = 8
    const val ROLE_FLAG_SUBTITLE = 128
    const val ROLE_FLAG_DESCRIBES_VIDEO = 512
    const val ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND = 1024
    const val ROLE_FLAG_TRANSCRIBES_DIALOG = 4096
}

/** Small access-ordered LRU map. Not thread-safe: callers hold their own lock. */
internal class AutoSyncLruCache<K, V>(private val maxEntries: Int) {
    private val map = LinkedHashMap<K, V>()

    operator fun get(key: K): V? {
        val value = map.remove(key) ?: return null
        map[key] = value
        return value
    }

    operator fun set(key: K, value: V) {
        map.remove(key)
        map[key] = value
        while (map.size > maxEntries) {
            map.remove(map.keys.first())
        }
    }

    fun remove(key: K): V? = map.remove(key)

    fun clear() {
        map.clear()
    }
}

/** `MutableMap.putIfAbsent` for common code: returns the previous value, or null after inserting. */
internal fun <K, V> MutableMap<K, V>.autoSyncPutIfAbsent(key: K, value: V): V? {
    val existing = this[key]
    if (existing == null) this[key] = value
    return existing
}

/** Which HTTP client a request uses; Android keeps a dedicated client for container indexes. */
internal enum class AutoSyncHttpClientKind {
    /** Range requests into the video container: short timeouts, follows redirects. */
    CONTAINER_INDEX,

    /** Subtitle file downloads: Nuvio's shared addon client. */
    SUBTITLE,
}

/** Streaming response body. [read] returns the number of bytes read, or -1 at the end. */
internal interface AutoSyncHttpBody {
    suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int
}

internal class AutoSyncHttpResponse(
    val status: Int,
    val statusText: String,
    val finalUrl: String,
    /** Header names in lower case; repeated headers joined with ",". */
    val headers: Map<String, String>,
    val body: AutoSyncHttpBody,
) {
    fun header(name: String): String? = headers[name.lowercase()]
}

/**
 * A video/subtitle file on disk: a `file:` URI or a plain absolute path. Downloaded
 * playback is the main case (Enhanced #524); `content://` is deliberately not included,
 * because the platform readers below cannot open it without a content resolver.
 */
internal fun autoSyncIsLocalFileUrl(url: String): Boolean {
    val trimmed = url.trim()
    val scheme = trimmed.substringBefore(':', missingDelimiterValue = "").lowercase()
    return scheme == "file" || (':' !in trimmed && trimmed.startsWith("/"))
}

/** Sources AutoSync can work on: streamed over HTTP(S), or downloaded to disk. */
internal fun autoSyncSourceSupportsSync(url: String): Boolean {
    val trimmed = url.trim()
    return trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true) ||
        autoSyncIsLocalFileUrl(trimmed)
}

/** A satisfiable byte range inside a local file, both bounds inclusive. */
internal data class AutoSyncLocalRange(val start: Long, val endInclusive: Long) {
    val length: Long get() = endInclusive - start + 1L
}

/**
 * Parses an HTTP `Range` header against a local file of [totalLength] bytes, the way a
 * range-capable server would answer it. Returns null for a missing/invalid header (serve
 * the whole file) and a range with `endInclusive < start` when nothing is satisfiable
 * (answer 416), so the container index loader sees the same shapes it sees over HTTP.
 */
internal fun parseAutoSyncRangeHeader(value: String?, totalLength: Long): AutoSyncLocalRange? {
    val trimmed = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (!trimmed.startsWith("bytes=", ignoreCase = true)) return null
    val bounds = trimmed.substringAfter('=').trim().split('-', limit = 2)
    if (bounds.size != 2 || totalLength < 0L) return null
    val startText = bounds[0].trim()
    val endText = bounds[1].trim()
    if (startText.isEmpty() && endText.isEmpty()) return null
    if (startText.isEmpty()) {
        // Suffix range: the last N bytes.
        val suffix = endText.toLongOrNull()?.takeIf { it > 0L } ?: return null
        if (totalLength == 0L) return AutoSyncLocalRange(0L, -1L)
        val start = (totalLength - suffix).coerceAtLeast(0L)
        return AutoSyncLocalRange(start, totalLength - 1L)
    }
    val start = startText.toLongOrNull()?.takeIf { it >= 0L } ?: return null
    if (start >= totalLength) return AutoSyncLocalRange(start, start - 1L)
    val end = if (endText.isEmpty()) {
        totalLength - 1L
    } else {
        endText.toLongOrNull()?.takeIf { it >= start } ?: return null
    }
    return AutoSyncLocalRange(start, minOf(end, totalLength - 1L))
}

/**
 * Sends a GET with exactly [headers] and runs [block] while the response is open. The response is
 * closed when [block] returns, and cancelling the caller cancels the network call.
 * [timeoutMs] bounds the whole call, body included; null keeps the client's own timeouts.
 *
 * A local file URL ([autoSyncIsLocalFileUrl]) is read from disk instead, honoring a
 * `Range` header with a 206/`Content-Range` answer, so subtitle bodies and the embedded
 * container index work the same for downloaded playback as for streaming (#524).
 */
internal expect suspend fun <T> autoSyncHttpGet(
    url: String,
    headers: Map<String, String>,
    kind: AutoSyncHttpClientKind,
    timeoutMs: Long?,
    block: suspend (AutoSyncHttpResponse) -> T,
): T

/** True when this platform can decode text in the charset with IANA name [charsetName]. */
internal expect fun autoSyncIsCharsetSupported(charsetName: String): Boolean

/**
 * Decodes [length] bytes from [offset] in [charsetName]. With [strict], malformed or unmappable
 * input returns null; otherwise it is replaced. Returns null for an unsupported charset.
 */
internal expect fun autoSyncDecodeBytes(
    bytes: ByteArray,
    offset: Int,
    length: Int,
    charsetName: String,
    strict: Boolean,
): String?
