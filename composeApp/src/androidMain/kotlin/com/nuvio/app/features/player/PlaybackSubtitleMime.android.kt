package com.nuvio.app.features.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import com.nuvio.app.features.streams.StreamSubtitle

/**
 * Startup tracks are only the local subtitles whose body cannot be read back for
 * AutoSync (`content://`, `android.resource://`). A downloaded subtitle file joins the
 * addon pool instead (#524): as a startup track it would duplicate the pool entry,
 * win the automatic pick without ever syncing, and feed its own cues back as the
 * embedded reference. Remote sidecars were never startup tracks.
 */
internal fun startupSubtitleConfigurations(
    subtitles: List<StreamSubtitle>,
): List<MediaItem.SubtitleConfiguration> =
    subtitles.mapNotNull { subtitle ->
        if (!subtitle.url.isLocalSubtitleUri() || subtitle.url.isDownloadedSubtitleUri()) {
            return@mapNotNull null
        }
        MediaItem.SubtitleConfiguration.Builder(Uri.parse(subtitle.url))
            .setMimeType(PlayerSubtitleUtils.mimeTypeFromUrl(subtitle.url))
            .setLanguage(subtitle.language)
            .setLabel(subtitle.name ?: subtitle.language)
            .setRoleFlags(C.ROLE_FLAG_SUBTITLE)
            .build()
    }
