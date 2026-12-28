package com.nuvio.app.features.p2p

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DirectMagnetTest {

    @Test
    fun `parses magnet with name and trackers`() {
        val magnet = parseDirectMagnet(
            "magnet:?xt=urn:btih:0123456789ABCDEF0123456789abcdef01234567" +
                "&dn=Meu.Filme.2026.1080p&tr=udp%3A%2F%2Ftracker.example%3A1337%2Fannounce" +
                "&tr=udp%3A%2F%2Ftracker.example%3A1337%2Fannounce",
        )
        assertEquals("0123456789abcdef0123456789abcdef01234567", magnet?.infoHash)
        assertEquals("Meu Filme 2026 1080p", magnet?.title)
        assertEquals(listOf("udp://tracker.example:1337/announce"), magnet?.trackers)
    }

    @Test
    fun `parses bare hash and base32 hash`() {
        assertEquals(
            "0123456789abcdef0123456789abcdef01234567",
            parseDirectMagnet(" 0123456789abcdef0123456789abcdef01234567 ")?.infoHash,
        )
        assertEquals(
            "0123456789abcdef0123456789abcdef01234567",
            parseDirectMagnet("aerukz4jvpg66ajdivtytk6n54asgrlh")?.infoHash,
        )
        assertEquals(
            "0123456789abcdef0123456789abcdef01234567",
            parseDirectMagnet(
                "magnet:?xt=urn:btih:AERUKZ4JVPG66AJDIVTYTK6N54ASGRLH",
            )?.infoHash,
        )
    }

    @Test
    fun `parses v2 btmh topic`() {
        val hash = "a".repeat(64)
        assertEquals(hash, parseDirectMagnet("magnet:?xt=urn:btmh:1220$hash")?.infoHash)
    }

    @Test
    fun `rejects non magnet input`() {
        assertNull(parseDirectMagnet(""))
        assertNull(parseDirectMagnet("https://example.com/file.torrent"))
        assertNull(parseDirectMagnet("magnet:?dn=sem-hash"))
        assertNull(parseDirectMagnet("xyz"))
    }

    @Test
    fun `extracts magnet from shared text`() {
        val magnet = extractDirectMagnetFromText(
            "olha isso magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Filme ok",
        )
        assertEquals("0123456789abcdef0123456789abcdef01234567", magnet?.infoHash)
        assertEquals("Filme", magnet?.title)
    }
}
