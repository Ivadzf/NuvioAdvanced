package com.nuvio.app.features.livetv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LiveTvChannelGroupsTest {
    private fun channel(id: String, group: String?) = LiveTvChannel(
        id = id,
        name = "Canal $id",
        streamUrl = "https://example.invalid/$id",
        group = group,
    )

    private val channels = listOf(
        channel("1", "Esportes"),
        channel("2", "Filmes"),
        channel("3", "esportes"),
        channel("4", null),
        channel("5", "Filmes"),
    )

    private fun sections(
        sourceKey: String? = null,
        favorites: Set<String> = setOf("2"),
        recents: List<String> = listOf("3", "1", "sumiu"),
    ) = buildLiveTvChannelGroupSections(
        channels = channels,
        sourceKey = sourceKey,
        favoriteChannelIds = favorites,
        recentChannelIds = recents,
        recentsLabel = "Recentes",
        favoritesLabel = "Favoritos",
        uncategorizedLabel = "Sem categoria",
        groupForChannel = { it.group },
    )

    @Test
    fun recentsFirstInUseOrderThenFavoritesThenCategories() {
        val result = sections()
        assertEquals(
            listOf(
                LiveTvChannelGroupKind.Recents,
                LiveTvChannelGroupKind.Favorites,
                LiveTvChannelGroupKind.Category,
                LiveTvChannelGroupKind.Category,
                LiveTvChannelGroupKind.Category,
            ),
            result.map { it.kind },
        )
        // Recentes na ordem de uso, id que sumiu fora.
        assertEquals(listOf("3", "1"), result[0].channels.map { it.id })
        assertEquals(listOf("2"), result[1].channels.map { it.id })
        // Categorias em ordem alfabetica, sem categoria por ultimo;
        // caixa diferente e o mesmo grupo com a primeira grafia.
        assertEquals(
            listOf("Esportes", "Filmes", "Sem categoria"),
            result.drop(2).map { it.title },
        )
        assertEquals(listOf("1", "3"), result[2].channels.map { it.id })
        assertEquals(listOf("2", "5"), result[3].channels.map { it.id })
    }

    @Test
    fun emptySectionsDoNotAppear() {
        val result = sections(favorites = emptySet(), recents = emptyList())
        assertTrue(result.none { it.kind != LiveTvChannelGroupKind.Category })
        assertTrue(
            buildLiveTvChannelGroupSections(
                channels = emptyList(),
                sourceKey = null,
                favoriteChannelIds = setOf("1"),
                recentChannelIds = listOf("1"),
                recentsLabel = "Recentes",
                favoritesLabel = "Favoritos",
                uncategorizedLabel = "Sem categoria",
                groupForChannel = { it.group },
            ).isEmpty(),
        )
    }

    @Test
    fun groupKeyIsScopedBySource() {
        val all = sections(sourceKey = null).map { it.key }
        val oneSource = sections(sourceKey = "lista-a").map { it.key }
        assertTrue(all.intersect(oneSource.toSet()).isEmpty())
        assertEquals(
            liveTvChannelGroupKey("lista-a", "Esportes"),
            liveTvChannelGroupKey("lista-a", " esportes "),
        )
    }

    @Test
    fun collapsedCodecRoundTrips() {
        val keys = setOf(
            liveTvChannelGroupKey(null, "Esportes"),
            liveTvChannelGroupKey("lista-a", "100% Filmes\nHD"),
        )
        assertEquals(
            keys,
            decodeLiveTvCollapsedChannelGroups(
                encodeLiveTvCollapsedChannelGroups(keys),
            ),
        )
        assertTrue(decodeLiveTvCollapsedChannelGroups("").isEmpty())
    }
}
