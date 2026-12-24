package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StreamTransportTest {

    private fun stream(
        url: String? = null,
        infoHash: String? = null,
        description: String? = null,
        debridCacheStatus: StreamDebridCacheStatus? = null,
        nzbUrl: String? = null,
        nzbServers: List<String> = emptyList(),
    ) = StreamItem(
        name = "Fonte",
        description = description,
        url = url,
        infoHash = infoHash,
        addonName = "Addon",
        addonId = "addon:test",
        debridCacheStatus = debridCacheStatus,
        nzbUrl = nzbUrl,
        nzbServers = nzbServers,
    )

    @Test
    fun directUrlsShowScheme() {
        assertEquals(
            StreamTransportKind.HTTPS,
            stream(url = "https://cdn.example/video.m3u8").transport()?.kind,
        )
        assertEquals(
            StreamTransportKind.HTTP,
            stream(url = "http://cdn.example/video.mp4").transport()?.kind,
        )
    }

    @Test
    fun torrentIsP2pWithDeclaredSeedsOnly() {
        val withSeeds = stream(infoHash = "abc", description = "1080p 👤 14")
        assertEquals(StreamTransportKind.P2P, withSeeds.transport()?.kind)
        assertEquals(14, withSeeds.transport()?.seeds)
        assertNull(stream(infoHash = "abc").transport()?.seeds)
    }

    @Test
    fun debridCacheStateDrivesTone() {
        val cached = stream(
            infoHash = "abc",
            debridCacheStatus = StreamDebridCacheStatus(
                providerId = "realdebrid",
                providerName = "Real-Debrid",
                state = StreamDebridCacheState.CACHED,
            ),
        )
        assertEquals(StreamTransportKind.DEBRID_READY, cached.transport()?.kind)

        val notCached = stream(
            infoHash = "abc",
            debridCacheStatus = StreamDebridCacheStatus(
                providerId = "realdebrid",
                providerName = "Real-Debrid",
                state = StreamDebridCacheState.NOT_CACHED,
            ),
        )
        assertEquals(StreamTransportKind.DEBRID_DOWNLOAD, notCached.transport()?.kind)
    }

    @Test
    fun usenetAndNntpAreDistinct() {
        assertEquals(
            StreamTransportKind.USENET,
            stream(nzbUrl = "https://indexer.example/file.nzb").transport()?.kind,
        )
        assertEquals(
            StreamTransportKind.NNTP,
            stream(
                nzbUrl = "https://indexer.example/file.nzb",
                nzbServers = listOf("news.example"),
            ).transport()?.kind,
        )
    }
}
