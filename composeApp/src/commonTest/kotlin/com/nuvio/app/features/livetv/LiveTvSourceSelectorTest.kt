package com.nuvio.app.features.livetv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveTvSourceSelectorTest {
    private fun addonChannel(
        id: String,
        group: String?,
        manifestUrl: String = "https://addon.example/manifest.json?token=secret",
        addonName: String = "King Cine",
        alternates: List<LiveTvChannel> = emptyList(),
    ) = LiveTvChannel(
        id = id,
        name = id,
        streamUrl = "",
        group = group,
        playlistId = "addon:$manifestUrl",
        playlistName = addonName,
        addonManifestUrl = manifestUrl,
        addonType = "tv",
        addonMetaId = id,
        alternates = alternates,
    )

    private fun playlistChannel(
        id: String,
        group: String?,
        playlistId: String = "playlist:abc:0",
        playlistName: String = "Minha lista",
        alternates: List<LiveTvChannel> = emptyList(),
    ) = LiveTvChannel(
        id = id,
        name = id,
        streamUrl = "https://example.com/$id.m3u8",
        group = group,
        playlistId = playlistId,
        playlistName = playlistName,
        alternates = alternates,
    )

    @Test
    fun addonSourceKeyNeverCarriesManifestUrlOrToken() {
        val key = liveTvChannelSourceKey(addonChannel("a", "Filmes"))
        assertTrue(key.startsWith("addon:"))
        assertFalse(key.contains("addon.example"))
        assertFalse(key.contains("secret"))
        // Mesmo addon, mesmo hash; addon diferente, chave diferente.
        assertEquals(key, liveTvChannelSourceKey(addonChannel("b", "Series")))
        assertFalse(
            key == liveTvChannelSourceKey(
                addonChannel("c", "Filmes", manifestUrl = "https://other.example/manifest.json"),
            ),
        )
    }

    @Test
    fun sourcesListAddonsAndPlaylistsWithCounts() {
        val channels = listOf(
            playlistChannel("p1", "Abertos"),
            playlistChannel("p2", "Esportes"),
            addonChannel("a1", "Filmes"),
            addonChannel("a2", "Series", addonName = "King Cine"),
            addonChannel(
                "b1",
                "Kids",
                manifestUrl = "https://other.example/manifest.json",
                addonName = "Outro addon",
            ),
        )
        val sources = buildLiveTvChannelSources(channels, "Lista de canais")
        assertEquals(listOf("Minha lista", "King Cine", "Outro addon"), sources.map { it.name })
        assertEquals(listOf(2, 2, 1), sources.map { it.channelCount })
        assertEquals(
            listOf(
                LiveTvChannelSourceKind.Playlist,
                LiveTvChannelSourceKind.Addon,
                LiveTvChannelSourceKind.Addon,
            ),
            sources.map { it.kind },
        )
    }

    @Test
    fun groupedDuplicateCountsInEachSourceWithACopy() {
        val grouped = playlistChannel(
            "globo",
            "Abertos",
            alternates = listOf(addonChannel("globo-addon", "TV Aberta")),
        )
        val sources = buildLiveTvChannelSources(listOf(grouped), "Lista de canais")
        assertEquals(2, sources.size)
        assertEquals(listOf(1, 1), sources.map { it.channelCount })
        // Escolher o addon mantem o canal agrupado no guia.
        val addonKey = sources.first { it.kind == LiveTvChannelSourceKind.Addon }.key
        assertEquals(listOf(grouped), liveTvChannelsForSource(listOf(grouped), addonKey))
        assertTrue(liveTvChannelMatchesSource(grouped, null))
        assertFalse(liveTvChannelMatchesSource(grouped, "playlist:zzz:9"))
    }

    @Test
    fun categoryComesFromSelectedSourceCopy() {
        val grouped = playlistChannel(
            "globo",
            "Abertos",
            alternates = listOf(addonChannel("globo-addon", "TV Aberta")),
        )
        val addonKey = liveTvChannelSourceKey(grouped.alternates.first())
        assertEquals("TV Aberta", liveTvChannelGroupForSource(grouped, addonKey))
        assertEquals("Abertos", liveTvChannelGroupForSource(grouped, null))
        // Categoria propria do organizador manda nas duas visoes.
        assertEquals(
            "Favoritos da casa",
            liveTvChannelGroupForSource(grouped, addonKey, customCategoryName = "Favoritos da casa"),
        )
        assertNull(liveTvChannelGroupForSource(playlistChannel("x", "  "), null))
    }

    @Test
    fun legacyChannelWithoutPlaylistGetsItsOwnSource() {
        val legacy = LiveTvChannel(id = "old", name = "Old", streamUrl = "https://example.com/old.m3u8")
        assertEquals(LIVE_TV_LEGACY_SOURCE_KEY, liveTvChannelSourceKey(legacy))
        val sources = buildLiveTvChannelSources(listOf(legacy), "Lista de canais")
        assertEquals("Lista de canais", sources.single().name)
        assertEquals(LiveTvChannelSourceKind.Playlist, sources.single().kind)
    }

    @Test
    fun xtreamAndStalkerAreProviders() {
        val xtream = playlistChannel("x", "Filmes", playlistId = "provider:xtream", playlistName = "Xtream")
        assertEquals(LiveTvChannelSourceKind.Provider, liveTvChannelSourceKind(xtream))
        assertEquals("provider:xtream", liveTvChannelSourceKey(xtream))
    }
}
