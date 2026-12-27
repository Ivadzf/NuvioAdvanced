package com.nuvio.app.features.p2p

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TorrServerClientTest {
    @Test
    fun normalizeAddsHttpAndTrimsSlash() {
        assertEquals("http://192.168.0.10:8090", normalizeTorrServerUrl(" 192.168.0.10:8090/ "))
        assertEquals(
            "https://example.com/torr",
            normalizeTorrServerUrl("https://example.com/torr/"),
        )
        assertEquals(
            "http://user:pass@host:8090",
            normalizeTorrServerUrl("http://user:pass@host:8090"),
        )
    }

    @Test
    fun normalizeRejectsInvalid() {
        assertNull(normalizeTorrServerUrl(""))
        assertNull(normalizeTorrServerUrl("ftp://host:8090"))
        assertNull(normalizeTorrServerUrl("http://host:abc"))
        assertNull(normalizeTorrServerUrl("http://host:8090/?token=1"))
        assertNull(normalizeTorrServerUrl("http://ho st:8090"))
    }

    @Test
    fun activeUrlNeedsSwitchAndValidUrl() {
        assertNull(activeTorrServerUrl(P2pSettingsUiState(torrServerUrl = "host:8090")))
        assertNull(
            activeTorrServerUrl(
                P2pSettingsUiState(torrServerEnabled = true, torrServerUrl = "ftp://host"),
            ),
        )
        assertEquals(
            "http://host:8090",
            activeTorrServerUrl(
                P2pSettingsUiState(torrServerEnabled = true, torrServerUrl = "host:8090"),
            ),
        )
    }

    @Test
    fun fileSelectionPrefersFilenameOverFileIdx() {
        // TorrServer ordena por caminho: S01E10 vem antes de S01E02 no id,
        // enquanto o fileIdx do addon segue a ordem original do torrent.
        val files = listOf(
            TorrServerFile(id = 1, path = "Show/S01E01.mkv", length = 100),
            TorrServerFile(id = 2, path = "Show/S01E10.mkv", length = 100),
            TorrServerFile(id = 3, path = "Show/S01E02.mkv", length = 100),
        )
        assertEquals(3, selectTorrServerFile(files, "S01E02.mkv", fileIdx = 1)?.id)
        assertEquals(2, selectTorrServerFile(files, null, fileIdx = 1)?.id)
        assertEquals(1, selectTorrServerFile(files, "missing.mkv", fileIdx = null)?.id)
    }

    @Test
    fun fileSelectionFallsBackToLargestVideo() {
        val files = listOf(
            TorrServerFile(id = 1, path = "readme.txt", length = 9_999),
            TorrServerFile(id = 2, path = "movie/sample.mkv", length = 100),
            TorrServerFile(id = 3, path = "movie/film.mkv", length = 5_000),
        )
        assertEquals(3, selectTorrServerFile(files, null, fileIdx = null)?.id)
        assertNull(selectTorrServerFile(emptyList(), null, null))
    }

    @Test
    fun streamUrlEncodesNameAndHash() {
        val url = torrServerStreamUrl(
            "http://host:8090",
            "abc123",
            TorrServerFile(id = 2, path = "Film (2026)/film name.mkv", length = 1),
        )
        assertEquals(
            "http://host:8090/stream/film%20name.mkv?link=abc123&index=2&play",
            url,
        )
    }

    @Test
    fun parsesFileStatsAndHash() {
        val body = """
            {"hash":"deadbeef","title":"Film","file_stats":[
              {"id":1,"path":"Film/film.mkv","length":1234},
              {"id":2,"path":"Film/subs.srt","length":10}
            ]}
        """.trimIndent()
        assertEquals("deadbeef", parseTorrServerHash(body))
        val files = parseTorrServerFiles(body)
        assertEquals(2, files.size)
        assertEquals(TorrServerFile(1, "Film/film.mkv", 1234), files.first())
        assertTrue(parseTorrServerFiles("not json").isEmpty())
        assertNull(parseTorrServerHash("{}"))
    }

    @Test
    fun credentialsLeaveUrlAndBecomeBasicHeader() {
        val (clean, authorization) = splitTorrServerCredentials("http://user:pass@host:8090")
        assertEquals("http://host:8090", clean)
        assertTrue(authorization.orEmpty().startsWith("Basic "))
        val (plain, none) = splitTorrServerCredentials("http://host:8090")
        assertEquals("http://host:8090", plain)
        assertNull(none)
    }
}
