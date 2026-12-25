package com.nuvio.app.features.livetv

import com.nuvio.app.features.addons.AddonCatalog
import com.nuvio.app.features.addons.AddonExtraProperty
import com.nuvio.app.features.addons.AddonManifest
import com.nuvio.app.features.addons.AddonResource
import com.nuvio.app.features.addons.ManagedAddon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveTvAddonChannelsTest {

    private fun addon(catalogs: List<AddonCatalog>, resources: List<AddonResource>) = ManagedAddon(
        manifestUrl = "https://example.com/manifest.json",
        manifest = AddonManifest(
            id = "org.example.tv",
            name = "Example TV",
            description = "",
            version = "1.0.0",
            resources = resources,
            types = listOf("tv"),
            catalogs = catalogs,
            transportUrl = "https://example.com/manifest.json",
        ),
    )

    @Test
    fun picksGenreCatalogOverPerCategoryDuplicates() {
        val catalogs = listOf(
            AddonCatalog(
                type = "tv",
                id = "main",
                name = "Example TV",
                extra = listOf(
                    AddonExtraProperty("genre", options = listOf("Aberta", "Esportes")),
                    AddonExtraProperty("skip"),
                ),
            ),
            AddonCatalog(type = "tv", id = "main-aberta", name = "Example TV — Aberta"),
            AddonCatalog(type = "movie", id = "movies", name = "Movies"),
        )
        val refs = liveTvAddonCatalogsOf(
            addon(catalogs, listOf(AddonResource("stream", listOf("tv")))),
        )
        assertEquals(listOf("main"), refs.map { it.catalogId })
    }

    @Test
    fun ignoresAddonsWithoutTvStream() {
        val catalogs = listOf(AddonCatalog(type = "tv", id = "main", name = "Example TV"))
        assertTrue(
            liveTvAddonCatalogsOf(addon(catalogs, listOf(AddonResource("catalog", listOf("tv"))))).isEmpty(),
        )
        assertTrue(
            liveTvAddonCatalogsOf(
                addon(
                    listOf(AddonCatalog(type = "sports", id = "games", name = "Games")),
                    listOf(AddonResource("stream", listOf("sports"))),
                ),
            ).isEmpty(),
        )
    }

    @Test
    fun catalogSignatureChangesWhenManifestArrives() {
        val ref = LiveTvAddonCatalogRef(
            manifestUrl = "https://example.com/manifest.json",
            addonName = "Example TV",
            type = "tv",
            catalogId = "main",
            catalogName = "Example TV",
        )
        assertEquals("", liveTvAddonCatalogSignature(emptyList()))
        assertEquals(
            liveTvAddonCatalogSignature(listOf(ref)),
            liveTvAddonCatalogSignature(listOf(ref.copy())),
        )
        assertTrue(
            liveTvAddonCatalogSignature(listOf(ref)) !=
                liveTvAddonCatalogSignature(listOf(ref.copy(catalogId = "other"))),
        )
    }

    @Test
    fun parsesCatalogMetasIntoGroupedChannels() {
        val ref = LiveTvAddonCatalogRef(
            manifestUrl = "https://example.com/manifest.json",
            addonName = "King Cine",
            type = "tv",
            catalogId = "kingcine-tv",
            catalogName = "King Cine TV",
        )
        val payload = """
            {"metas":[
              {"id":"kc-tv:1","type":"tv","name":"Band","poster":"https://img/band.webp","genres":["TV Aberta"]},
              {"id":"kc-tv:2","type":"tv","name":"Sem Genero"}
            ]}
        """.trimIndent()
        val channels = parseLiveTvAddonCatalog(payload, ref)
        assertEquals(2, channels.size)
        assertEquals("King Cine · TV Aberta", channels[0].group)
        assertEquals("King Cine", channels[0].playlistName)
        assertTrue(channels[0].isAddonChannel)
        assertEquals("kc-tv:1", channels[0].addonMetaId)
    }

    @Test
    fun parsesStreamWithDeclaredHeaders() {
        val payload = """
            {"streams":[
              {"name":"x","url":"https://cdn.example.com/live.m3u8",
               "headers":{"User-Agent":"UA-1"},
               "behaviorHints":{"proxyHeaders":{"request":{"Referer":"https://example.com/"}}}}
            ]}
        """.trimIndent()
        val resolved = parseLiveTvAddonStream(payload)
        assertEquals("https://cdn.example.com/live.m3u8", resolved?.first)
        assertEquals("UA-1", resolved?.second?.get("User-Agent"))
        assertEquals("https://example.com/", resolved?.second?.get("Referer"))
    }

    @Test
    fun parsesNonHttpProtocolsAndPrefersHttp() {
        val rtmpOnly = """
            {"streams":[{"name":"x","url":"rtmp://host.example.com/live"}]}
        """.trimIndent()
        assertEquals("rtmp://host.example.com/live", parseLiveTvAddonStream(rtmpOnly)?.first)

        val mixed = """
            {"streams":[
              {"name":"a","url":"rtmp://host.example.com/live"},
              {"name":"b","url":"https://cdn.example.com/live.m3u8"}
            ]}
        """.trimIndent()
        assertEquals("https://cdn.example.com/live.m3u8", parseLiveTvAddonStream(mixed)?.first)

        val schemeLess = """
            {"streams":[{"name":"x","url":"//cdn.example.com/live.m3u8"}]}
        """.trimIndent()
        assertEquals("https://cdn.example.com/live.m3u8", parseLiveTvAddonStream(schemeLess)?.first)
    }

    @Test
    fun unplayableProtocolsAreReportedByName() {
        val payload = """
            {"streams":[{"name":"x","url":"acestream://abc"}]}
        """.trimIndent()
        val result = parseLiveTvAddonStreamResult(payload)
        assertNull(result.stream)
        assertEquals(listOf("acestream"), result.seenProtocols)
    }
}
