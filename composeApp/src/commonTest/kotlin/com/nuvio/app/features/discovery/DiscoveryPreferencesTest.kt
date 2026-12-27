package com.nuvio.app.features.discovery

import com.nuvio.app.features.home.HomeCatalogSection
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.catalog.CatalogTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DiscoveryPreferencesTest {
    private fun item(
        id: String,
        type: String = "movie",
        genres: List<String> = emptyList(),
        popularity: Double? = null,
    ) = MetaPreview(
        id = id,
        type = type,
        name = "Title $id",
        genres = genres,
        popularity = popularity,
    )

    @Test
    fun canonicalGenreMatchesEnglishAndPortugueseDeclarations() {
        assertEquals(DiscoveryGenre.HORROR, canonicalDiscoveryGenre("Horror"))
        assertEquals(DiscoveryGenre.HORROR, canonicalDiscoveryGenre("Terror"))
        assertEquals(DiscoveryGenre.ACTION, canonicalDiscoveryGenre("Ação"))
        assertEquals(DiscoveryGenre.SCIFI, canonicalDiscoveryGenre("Sci-Fi"))
        assertEquals(DiscoveryGenre.SCIFI, canonicalDiscoveryGenre("Ficção científica"))
        assertEquals(null, canonicalDiscoveryGenre("Neo-noir"))
        assertEquals(null, canonicalDiscoveryGenre(""))
    }

    @Test
    fun blockedGenreHidesOnlyTitlesDeclaringIt() {
        val preferences = DiscoveryPreferences(blockedGenreKeys = setOf("horror"))
        val items = listOf(
            item("tt1", genres = listOf("Terror", "Drama")),
            item("tt2", genres = listOf("Comédia")),
            // Sem genero declarado: sem prova, continua aparecendo.
            item("tt3"),
        )
        assertEquals(
            listOf("tt2", "tt3"),
            items.metaPreviewsFilteredForBlockedGenres(preferences).map { it.id },
        )
        // Sem bloqueio, lista original intacta.
        assertEquals(items, items.metaPreviewsFilteredForBlockedGenres(DiscoveryPreferences()))
    }

    @Test
    fun blockedGenreDropsEmptySections() {
        val preferences = DiscoveryPreferences(blockedGenreKeys = setOf("horror"))
        val section = HomeCatalogSection(
            key = "row",
            title = "Row",
            subtitle = "",
            addonName = "Addon",
            target = CatalogTarget.Addon(
                manifestUrl = "https://example.invalid/manifest.json",
                contentType = "movie",
                catalogId = "catalog",
            ),
            items = listOf(item("tt1", genres = listOf("Horror"))),
            availableItemCount = 1,
            hasMore = false,
        )
        assertTrue(listOf(section).sectionsFilteredForBlockedGenres(preferences).isEmpty())
    }

    @Test
    fun preferencesRoundTripAndDropUnknownGenreKeys() {
        val preferences = DiscoveryPreferences(
            blockedGenreKeys = setOf("horror", "not-a-genre"),
            pickedForYouEnabled = false,
            feedback = listOf(
                DiscoveryFeedbackEntry(
                    key = "movie:tt1",
                    type = "movie",
                    id = "tt1",
                    name = "Title tt1",
                    genreKeys = listOf("action"),
                    liked = true,
                    updatedAtEpochMs = 42L,
                ),
            ),
        )
        val decoded = decodeDiscoveryPreferences(encodeDiscoveryPreferences(preferences))
        assertEquals(setOf("horror"), decoded.blockedGenreKeys)
        assertFalse(decoded.pickedForYouEnabled)
        assertEquals(preferences.feedback, decoded.feedback)
        assertEquals(DiscoveryPreferences(), decodeDiscoveryPreferences(null))
        assertEquals(DiscoveryPreferences(), decodeDiscoveryPreferences("not json"))
    }

    @Test
    fun pickedRanksByLocalTasteAndExplainsWhy() {
        val feedback = listOf(
            DiscoveryFeedbackEntry(
                key = "movie:tt9",
                type = "movie",
                id = "tt9",
                name = "Liked One",
                genreKeys = listOf("action"),
                liked = true,
                updatedAtEpochMs = 1L,
            ),
            DiscoveryFeedbackEntry(
                key = "movie:tt8",
                type = "movie",
                id = "tt8",
                name = "Rejected One",
                genreKeys = listOf("romance"),
                liked = false,
                updatedAtEpochMs = 2L,
            ),
        )
        val preferences = DiscoveryPreferences(feedback = feedback)
        val affinity = discoveryGenreAffinity(
            libraryGenres = listOf(listOf("Drama"), listOf("Drama", "Crime")),
            feedback = feedback,
        )
        val picks = pickedForYouItems(
            candidates = listOf(
                item("tt1", genres = listOf("Romance")),
                item("tt2", genres = listOf("Action")),
                item("tt3", genres = listOf("Drama")),
                item("tt8", genres = listOf("Romance")),
                item("tt4", popularity = 90.0),
            ),
            preferences = preferences,
            genreAffinity = affinity,
            typeAffinity = mapOf("movie" to 4.0),
            excludedKeys = setOf("movie:tt4"),
        )
        // Not for me (tt8) e excluido (tt4) fora; acao curtida no topo.
        assertEquals(listOf("tt2", "tt3", "tt1"), picks.map { it.item.id })
        assertEquals(PickedReason.BecauseYouLiked("Liked One"), picks[0].reason)
        assertEquals(PickedReason.MatchesYourTaste(listOf("Drama")), picks[1].reason)
    }

    @Test
    fun pickedColdStartIsPopularAndHonest() {
        val picks = pickedForYouItems(
            candidates = listOf(
                item("tt1", popularity = 10.0),
                item("tt2", popularity = 80.0),
            ),
            preferences = DiscoveryPreferences(),
            genreAffinity = emptyMap(),
            typeAffinity = emptyMap(),
            excludedKeys = emptySet(),
        )
        assertEquals("tt2", picks.first().item.id)
        assertTrue(picks.all { it.reason == PickedReason.PopularInYourCatalogs })
    }

    @Test
    fun pickedRespectsBlockedGenresAndToggle() {
        val candidates = listOf(item("tt1", genres = listOf("Horror")), item("tt2"))
        val blocked = pickedForYouItems(
            candidates = candidates,
            preferences = DiscoveryPreferences(blockedGenreKeys = setOf("horror")),
            genreAffinity = emptyMap(),
            typeAffinity = emptyMap(),
            excludedKeys = emptySet(),
        )
        assertEquals(listOf("tt2"), blocked.map { it.item.id })
        val disabled = pickedForYouItems(
            candidates = candidates,
            preferences = DiscoveryPreferences(pickedForYouEnabled = false),
            genreAffinity = emptyMap(),
            typeAffinity = emptyMap(),
            excludedKeys = emptySet(),
        )
        assertTrue(disabled.isEmpty())
    }
}
