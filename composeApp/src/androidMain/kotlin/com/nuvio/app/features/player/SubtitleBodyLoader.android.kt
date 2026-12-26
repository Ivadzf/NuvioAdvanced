package com.nuvio.app.features.player

import com.nuvio.app.features.addons.httpGetTextWithHeaders
import com.nuvio.app.features.autosync.SubtitleCharsetDetector
import java.io.File
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Downloaded subtitles are validated text files; anything past this is not one. */
private const val MAX_LOCAL_SUBTITLE_BYTES = 16L * 1024L * 1024L

/**
 * Body of a subtitle the player is about to show: downloaded/sideloaded files are read
 * from disk (charset-detected, like AutoSync reads them), everything else over HTTP.
 * Without this, a downloaded subtitle picked from the pool could not be attached by the
 * sidecar/libass paths at all, since they only knew how to fetch (#524).
 */
internal suspend fun loadSubtitleBodyText(
    url: String,
    headers: Map<String, String> = emptyMap(),
): String {
    if (!url.isDownloadedSubtitleUri()) {
        return httpGetTextWithHeaders(url = url, headers = headers)
    }
    return withContext(Dispatchers.IO) {
        val trimmed = url.trim()
        val file = if (trimmed.startsWith("file:", ignoreCase = true)) {
            File(URI(trimmed))
        } else {
            File(trimmed)
        }
        check(file.isFile) { "subtitle file is missing" }
        check(file.length() <= MAX_LOCAL_SUBTITLE_BYTES) { "subtitle file is too large" }
        SubtitleCharsetDetector.decode(file.readBytes())
    }
}
