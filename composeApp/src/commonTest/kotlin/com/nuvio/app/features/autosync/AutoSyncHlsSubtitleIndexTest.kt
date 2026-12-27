package com.nuvio.app.features.autosync

import com.nuvio.app.features.player.SubtitleSyncCue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AutoSyncHlsSubtitleIndexTest {
    @Test
    fun `parses subtitle renditions and resolves relative uris`() {
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="English",URI="audio/en.m3u8"
            #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="subs",NAME="Português (Brasil)",LANGUAGE="pt-BR",DEFAULT=YES,FORCED=NO,URI="subs/pt-br.m3u8"
            #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="subs",NAME="English SDH",LANGUAGE="en",CHARACTERISTICS="public.accessibility.transcribes-spoken-dialog",URI="/subs/en.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=5000000,SUBTITLES="subs"
            video/1080.m3u8
        """.trimIndent()

        val renditions = AutoSyncHlsSubtitleIndex.parseSubtitleRenditions(
            master,
            "https://cdn.example.com/show/master.m3u8?token=abc",
        )

        assertEquals(2, renditions.size)
        assertEquals("https://cdn.example.com/show/subs/pt-br.m3u8", renditions[0].uri)
        assertEquals("pt-BR", renditions[0].language)
        assertTrue(renditions[0].isDefault)
        assertFalse(renditions[0].forced)
        assertEquals("https://cdn.example.com/subs/en.m3u8", renditions[1].uri)
        assertTrue(renditions[1].hearingImpaired)
    }

    @Test
    fun `parses segments with cumulative starts`() {
        val playlist = """
            #EXTM3U
            #EXT-X-TARGETDURATION:10
            #EXTINF:9.5,
            seg0.vtt
            #EXTINF:10.0,
            seg1.vtt
            #EXT-X-ENDLIST
        """.trimIndent()

        val segments = AutoSyncHlsSubtitleIndex.parseSegments(
            playlist,
            "https://cdn.example.com/show/subs/pt-br.m3u8",
        )

        assertEquals(2, segments.size)
        assertEquals(0L, segments[0].startMs)
        assertEquals(9_500L, segments[1].startMs)
        assertEquals("https://cdn.example.com/show/subs/seg1.vtt", segments[1].uri)
    }

    @Test
    fun `offsets relative segment cues but keeps absolute ones`() {
        val relative = listOf(SubtitleSyncCue(startTimeMs = 1_000L, endTimeMs = 3_000L, text = "Olá"))
        val shifted = AutoSyncHlsSubtitleIndex.offsetSegmentCues(relative, segmentStartMs = 600_000L)
        assertEquals(601_000L, shifted.single().startTimeMs)
        assertEquals(603_000L, shifted.single().endTimeMs)

        val absolute = listOf(SubtitleSyncCue(startTimeMs = 601_000L, endTimeMs = 603_000L, text = "Olá"))
        assertEquals(absolute, AutoSyncHlsSubtitleIndex.offsetSegmentCues(absolute, segmentStartMs = 600_000L))
    }

    @Test
    fun `samples segments spread across the timeline`() {
        val segments = (0 until 300).map { index ->
            AutoSyncHlsSubtitleIndex.Segment(
                uri = "https://cdn.example.com/seg$index.vtt",
                startMs = index * 10_000L,
                durationMs = 10_000L,
            )
        }

        val sampled = AutoSyncHlsSubtitleIndex.sampleSegments(segments)

        assertEquals(24, sampled.size)
        assertEquals(0L, sampled.first().startMs)
        assertTrue(sampled.last().startMs > 2_800_000L)
    }

    @Test
    fun `recognizes playlist probe bytes`() {
        assertTrue(AutoSyncHlsSubtitleIndex.looksLikePlaylist("#EXTM3U\n#EXT-X-VERSION:3".encodeToByteArray()))
        assertFalse(AutoSyncHlsSubtitleIndex.looksLikePlaylist(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte())))
    }
}
