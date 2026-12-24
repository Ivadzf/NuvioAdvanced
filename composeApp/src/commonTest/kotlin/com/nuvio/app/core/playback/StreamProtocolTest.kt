package com.nuvio.app.core.playback

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StreamProtocolTest {

    @Test
    fun httpAndRtspPlayOnExoPlayer() {
        assertTrue(isPlayableStreamUrl("https://cdn.example.com/live.m3u8"))
        assertTrue(isPlayableStreamUrl("http://cdn.example.com/live.ts"))
        assertTrue(isPlayableStreamUrl("rtsp://cam.example.com/stream"))
        assertFalse(streamRequiresLibmpv("rtsp://cam.example.com/stream"))
    }

    @Test
    fun rtmpUdpRtpMmsRequireLibmpv() {
        listOf("rtmp", "rtmps", "udp", "rtp", "mms", "mmsh").forEach { scheme ->
            val url = "$scheme://host.example.com/live"
            assertTrue(isPlayableStreamUrl(url), url)
            assertTrue(streamRequiresLibmpv(url), url)
        }
    }

    @Test
    fun unsupportedProtocolIsNamed() {
        assertEquals("acestream", unsupportedStreamProtocol("acestream://abc"))
        assertEquals("addon", unsupportedStreamProtocol("addon://123/tv/x"))
        assertNull(unsupportedStreamProtocol("https://cdn.example.com/live.m3u8"))
        assertNull(unsupportedStreamProtocol(null))
    }

    @Test
    fun schemeLessAndProtocolRelativeUrlsAreNormalized() {
        assertEquals("https://cdn.example.com/live.m3u8", normalizeStreamUrl("//cdn.example.com/live.m3u8"))
        assertEquals("https://cdn.example.com/live.m3u8", normalizeStreamUrl("cdn.example.com/live.m3u8"))
        assertEquals("rtmp://host/live", normalizeStreamUrl("rtmp://host/live"))
    }

    @Test
    fun protocolPreferenceOrder() {
        assertTrue(streamProtocolRank("https://h/live") < streamProtocolRank("rtsp://h/live"))
        assertTrue(streamProtocolRank("rtsp://h/live") < streamProtocolRank("rtmp://h/live"))
    }
}
