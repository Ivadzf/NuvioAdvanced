package com.nuvio.app.features.player

import com.nuvio.app.features.streams.StreamSubtitle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlayerStartupSubtitlesTest {
    @Test
    fun localUriDetectionMatchesFileAndContentSchemes() {
        assertTrue("file:///storage/emulated/0/Movie.en.srt".isLocalSubtitleUri())
        assertTrue("content://downloads/captions.vtt".isLocalSubtitleUri())
        assertTrue("android.resource://com.nuvio.app/raw/sample".isLocalSubtitleUri())
        assertTrue("/storage/emulated/0/Movie.en.srt".isLocalSubtitleUri())
        assertFalse("https://opensubtitles.example/download/12345".isLocalSubtitleUri())
        assertFalse("http://example.com/sub.srt".isLocalSubtitleUri())
    }

    @Test
    fun downloadedSubtitleDetectionMatchesFileAndPlainPathOnly() {
        assertTrue("file:///storage/emulated/0/Movie.en.srt".isDownloadedSubtitleUri())
        assertTrue("/storage/emulated/0/Movie.en.srt".isDownloadedSubtitleUri())
        assertFalse("content://downloads/captions.vtt".isDownloadedSubtitleUri())
        assertFalse("android.resource://com.nuvio.app/raw/sample".isDownloadedSubtitleUri())
        assertFalse("https://opensubtitles.example/download/12345".isDownloadedSubtitleUri())
    }

    @Test
    fun remoteStreamSidecarsJoinTheAddonPoolWithoutReplacingFetchedAddons() {
        val fetched = listOf(
            AddonSubtitle(
                id = "addon-en",
                url = "https://addon.example/en.srt",
                language = "en",
                display = "English",
                addonName = "OpenSubtitles",
            ),
        )
        val merged = mergeStreamAndAddonSubtitles(
            addonSubtitles = fetched,
            streamSubtitles = listOf(
                StreamSubtitle(
                    url = "https://stream.example/en.srt",
                    language = "en",
                    name = "Stream English",
                ),
                StreamSubtitle(
                    url = "file:///storage/Movie.en.srt",
                    language = "en",
                    name = "Downloaded",
                ),
                StreamSubtitle(
                    url = "content://downloads/captions.vtt",
                    language = "en",
                    name = "Sideloaded",
                ),
            ),
        )

        // Downloaded subtitles join the pool like remote sidecars (#524), ahead of
        // online copies so the automatic pick works offline; content:// stays a
        // startup track because its body cannot be read back for AutoSync.
        assertEquals(
            listOf(
                "https://stream.example/en.srt",
                "file:///storage/Movie.en.srt",
                "https://addon.example/en.srt",
            ),
            merged.map { it.url },
        )
    }
}
