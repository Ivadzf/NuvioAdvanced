package com.nuvio.app.features.player

import com.nuvio.app.features.streams.StreamSubtitle

internal fun String.isLocalSubtitleUri(): Boolean {
    val trimmed = trim()
    val scheme = trimmed.substringBefore(':', missingDelimiterValue = "")
        .lowercase()
    return when {
        scheme == "file" || scheme == "content" || scheme == "android.resource" -> true
        ':' !in trimmed && trimmed.startsWith("/") -> true
        else -> false
    }
}

/**
 * A subtitle file on disk (downloaded with the video, or sideloaded by path). Unlike
 * `content://`/`android.resource://`, its body can be read back for AutoSync, so it joins
 * the addon pool below exactly like a remote stream sidecar instead of only ever being a
 * built-in track the sync engine cannot see (Enhanced #524).
 */
internal fun String.isDownloadedSubtitleUri(): Boolean {
    val trimmed = trim()
    val scheme = trimmed.substringBefore(':', missingDelimiterValue = "").lowercase()
    return scheme == "file" || (':' !in trimmed && trimmed.startsWith("/"))
}

internal fun StreamSubtitle.toAddonSubtitle(): AddonSubtitle = AddonSubtitle(
    id = url,
    url = url,
    language = language,
    display = name?.takeIf { it.isNotBlank() } ?: language,
    addonName = name,
)

internal fun mergeStreamAndAddonSubtitles(
    addonSubtitles: List<AddonSubtitle>,
    streamSubtitles: List<StreamSubtitle>,
): List<AddonSubtitle> {
    // Downloaded subtitles come first: they are already on disk, so they win the
    // automatic pick over an online copy of the same language and keep working offline.
    // Only local URIs whose body cannot be read back (content://, android.resource://)
    // stay out of the pool; those remain startup tracks in the player.
    val poolStreamSubtitles = streamSubtitles.filterNot {
        it.url.isLocalSubtitleUri() && !it.url.isDownloadedSubtitleUri()
    }
    if (poolStreamSubtitles.isEmpty()) return addonSubtitles
    return (poolStreamSubtitles.map { it.toAddonSubtitle() } + addonSubtitles)
        .distinctBy { "${it.id}|${it.url}" }
}
