package com.nuvio.app.features.livetv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveTvCatchupTest {
    // 2026-11-05T20:00:00Z
    private val start = 1_793_908_800_000L
    private val hour = 3_600_000L
    private val program = LiveTvEpgProgram("Jornal", start, start + hour)
    private val now = start + 3 * hour

    private fun channel(url: String, catchup: LiveTvCatchup?) =
        LiveTvChannel(id = "1", name = "Canal", streamUrl = url, catchup = catchup)

    @Test
    fun xtreamReplayUsesTimeshiftHlsInServerTimezone() {
        val ch = channel(
            "http://host:80/live/user/pass/42.ts",
            LiveTvCatchup(type = "xc", days = 7, serverTimezone = "America/Sao_Paulo"),
        )
        assertTrue(ch.isCatchupAvailable(program, now))
        // 20:00Z = 17:00 em Sao Paulo; 60 minutos de programa.
        assertEquals(
            "http://host:80/timeshift/user/pass/60/2026-11-05:17-00/42.m3u8",
            buildLiveTvCatchupUrl(ch, program, now),
        )
    }

    @Test
    fun airingProgramReplaysOnlyTheAiredPart() {
        val ch = channel(
            "http://host/live/user/pass/42.m3u8",
            LiveTvCatchup(type = "xc", days = 3, serverTimezone = "UTC"),
        )
        val airingNow = start + 30 * 60_000L
        assertTrue(ch.isCatchupAvailable(program, airingNow))
        assertEquals(
            "http://host/timeshift/user/pass/30/2026-11-05:20-00/42.m3u8",
            buildLiveTvCatchupUrl(ch, program, airingNow),
        )
    }

    @Test
    fun noDeclarationNoReplay() {
        val ch = channel("http://host/live/user/pass/42.ts", null)
        assertFalse(ch.hasCatchup())
        assertFalse(ch.isCatchupAvailable(program, now))
        assertNull(buildLiveTvCatchupUrl(ch, program, now))
    }

    @Test
    fun outsideArchiveWindowNoReplay() {
        val ch = channel(
            "http://host/live/user/pass/42.ts",
            LiveTvCatchup(type = "xc", days = 1, serverTimezone = "UTC"),
        )
        assertFalse(ch.isCatchupAvailable(program, start + 25 * hour))
        // Programa futuro nunca e reprise.
        assertFalse(ch.isCatchupAvailable(program, start - hour))
    }

    @Test
    fun m3uTemplateAndShiftAndFlussonic() {
        val template = channel(
            "http://host/live/canal.m3u8",
            LiveTvCatchup(
                type = "default",
                source = "http://host/archive/{utc}-{duration}.m3u8",
                days = 2,
            ),
        )
        assertEquals(
            "http://host/archive/${start / 1000}-3600.m3u8",
            buildLiveTvCatchupUrl(template, program, now),
        )

        val shift = channel("http://host/live/canal.m3u8", LiveTvCatchup(type = "shift", days = 2))
        assertEquals(
            "http://host/live/canal.m3u8?utc=${start / 1000}&lutc=${now / 1000}",
            buildLiveTvCatchupUrl(shift, program, now),
        )

        val flussonic = channel(
            "http://host/canal/index.m3u8",
            LiveTvCatchup(type = "flussonic", days = 2),
        )
        assertEquals(
            "http://host/canal/index-${start / 1000}-3600.m3u8",
            buildLiveTvCatchupUrl(flussonic, program, now),
        )
    }

    @Test
    fun stalkerReplayNeedsArchivedProgramMark() {
        val ch = channel(
            "http://portal/stream",
            LiveTvCatchup(type = LiveTvCatchup.TYPE_STALKER, days = 7),
        )
        assertFalse(ch.isCatchupAvailable(program, now))
        assertTrue(ch.isCatchupAvailable(program.copy(archiveProgramId = "123"), now))
        // URL do Stalker so sai do create_link do portal, nunca montada aqui.
        assertNull(buildLiveTvCatchupUrl(ch, program.copy(archiveProgramId = "123"), now))
    }

    @Test
    fun groupedCopyWithArchiveServesTheGroup() {
        val withArchive = channel(
            "http://host/live/user/pass/42.ts",
            LiveTvCatchup(type = "xc", days = 7, serverTimezone = "UTC"),
        ).copy(id = "2")
        val grouped = channel("http://other/canal.m3u8", null).copy(alternates = listOf(withArchive))
        assertTrue(grouped.hasCatchup())
        assertTrue(grouped.isCatchupAvailable(program, now))
        assertEquals(withArchive, grouped.catchupCopy())
    }

    @Test
    fun parsesM3uCatchupDeclarations() {
        val playlist = """
            #EXTM3U catchup="xc" catchup-days="3"
            #EXTINF:-1 tvg-id="a" catchup="default" catchup-days="7" catchup-source="http://h/{utc}.m3u8",Canal A
            http://h/a.m3u8
            #EXTINF:-1 tvg-id="b" timeshift="5",Canal B
            http://h/live/u/p/9.ts
            #EXTINF:-1 tvg-id="c" catchup="0",Canal C
            http://h/c.m3u8
            #EXTINF:-1 tvg-id="d",Canal D
            http://h/live/u/p/10.ts
        """.trimIndent()
        val channels = parseM3uPlaylist(playlist)
        assertEquals(4, channels.size)
        assertEquals("default", channels[0].catchup?.type)
        assertEquals(7, channels[0].catchup?.days)
        assertEquals("shift", channels[1].catchup?.type)
        assertEquals(5, channels[1].catchup?.days)
        // Desligado no canal vence o padrao do cabecalho.
        assertNull(channels[2].catchup)
        // Sem declaracao propria: vale o cabecalho.
        assertEquals("xc", channels[3].catchup?.type)
        assertEquals(3, channels[3].catchup?.days)
    }

    @Test
    fun parsesM3uWithoutAnyCatchupDeclaration() {
        val channels = parseM3uPlaylist(
            """
            #EXTM3U
            #EXTINF:-1 tvg-id="a",Canal A
            http://h/live/u/p/9.ts
            """.trimIndent(),
        )
        assertNull(channels.single().catchup)
    }
}
