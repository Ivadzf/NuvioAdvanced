package com.nuvio.app.features.player

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayerAirPlayTest {

    @Test
    fun mp4AndHlsLinksPlayOnAppleTv() {
        assertTrue(airPlayFormatSupported("https://cdn.example/filme.mp4", null, null))
        assertTrue(airPlayFormatSupported("https://cdn.example/filme.m4v?token=abc", null, null))
        assertTrue(airPlayFormatSupported("https://cdn.example/live.m3u8", null, null))
        assertTrue(
            airPlayFormatSupported(
                "https://cdn.example/stream",
                streamType = "hls",
                mimeType = null,
            ),
        )
        assertTrue(
            airPlayFormatSupported(
                "https://cdn.example/stream",
                streamType = null,
                mimeType = "application/x-mpegURL",
            ),
        )
        assertTrue(
            airPlayFormatSupported(
                "https://cdn.example/stream",
                streamType = null,
                mimeType = "video/mp4",
            ),
        )
    }

    @Test
    fun mkvAndDashStayOnThePhone() {
        assertFalse(airPlayFormatSupported("https://cdn.example/filme.mkv", null, null))
        assertFalse(airPlayFormatSupported("https://cdn.example/filme.avi", null, null))
        assertFalse(
            airPlayFormatSupported(
                "https://cdn.example/manifest.mpd",
                streamType = "dash",
                mimeType = "application/dash+xml",
            ),
        )
        // A known non-MP4 mime wins over an .mp4-looking path.
        assertFalse(
            airPlayFormatSupported(
                "https://cdn.example/filme.mp4",
                streamType = null,
                mimeType = "video/x-matroska",
            ),
        )
        assertFalse(airPlayFormatSupported("https://cdn.example/stream", null, null))
    }

    @Test
    fun onlyVideoReceiversShowUp() {
        // Feature bit 0 (video) set in the low word.
        assertTrue(airPlayShowsVideo("0x1,0x0"))
        assertTrue(airPlayShowsVideo("0x4A7FDFD5,0xBC157FDE"))
        assertFalse(airPlayShowsVideo("0x0,0x0"))
        assertFalse(airPlayShowsVideo(null))
        assertFalse(airPlayShowsVideo("not-a-number"))
    }
}
