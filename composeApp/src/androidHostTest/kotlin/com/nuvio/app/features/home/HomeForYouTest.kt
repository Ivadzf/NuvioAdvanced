package com.nuvio.app.features.home

import com.nuvio.app.features.tmdb.TmdbSettings
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeForYouTest {
    @Test
    fun gateRequiresEnabledModuleAndPersonalKey() {
        // Sem chave pessoal: sem fileira, mesmo com tudo ligado (a chave do
        // build nunca entra aqui).
        assertFalse(homeForYouEnabled(TmdbSettings(enabled = true, apiKey = "")))
        assertFalse(homeForYouEnabled(TmdbSettings(enabled = false, apiKey = "user-key")))
        assertFalse(
            homeForYouEnabled(
                TmdbSettings(enabled = true, apiKey = "user-key", useForYouRows = false),
            ),
        )
        assertTrue(homeForYouEnabled(TmdbSettings(enabled = true, apiKey = "user-key")))
        // Padrao do modulo e ligado; quem nao tem chave nao ve mudanca.
        assertTrue(TmdbSettings().useForYouRows)
    }

    @Test
    fun seedsGroupEpisodesSkipUnresolvableAndSortByRecency() {
        val watched = listOf(
            WatchedItem(id = "tt0000001", type = "movie", name = "Filme", markedAtEpochMs = 100L),
            WatchedItem(
                id = "tmdb:42",
                type = "series",
                name = "Serie",
                season = 1,
                episode = 1,
                markedAtEpochMs = 200L,
            ),
            WatchedItem(
                id = "tmdb:42",
                type = "series",
                name = "Serie",
                season = 1,
                episode = 2,
                markedAtEpochMs = 300L,
            ),
            WatchedItem(id = "kitsu:7", type = "series", name = "Anime", markedAtEpochMs = 400L),
            WatchedItem(id = "tt0000002", type = "movie", name = "", markedAtEpochMs = 500L),
        )
        val progress = listOf(
            WatchProgressEntry(
                contentType = "movie",
                parentMetaId = "tt0000003",
                parentMetaType = "movie",
                videoId = "tt0000003",
                title = "Em andamento",
                lastPositionMs = 1L,
                durationMs = 2L,
                lastUpdatedEpochMs = 250L,
            ),
        )

        val seeds = homeForYouSeeds(watched = watched, progress = progress)

        assertEquals(listOf("tmdb:42", "tt0000003", "tt0000001"), seeds.map(HomeForYouSeed::id))
        assertEquals(300L, seeds.first().lastActivityEpochMs)
    }

    @Test
    fun seedOrderPrefersOneMovieAndOneSeries() {
        val seeds = listOf(
            HomeForYouSeed(id = "tt1", type = "movie", name = "A", lastActivityEpochMs = 3L),
            HomeForYouSeed(id = "tt2", type = "movie", name = "B", lastActivityEpochMs = 2L),
            HomeForYouSeed(id = "tt3", type = "series", name = "C", lastActivityEpochMs = 1L),
        )

        assertEquals(listOf("tt1", "tt3", "tt2"), orderHomeForYouSeeds(seeds).map(HomeForYouSeed::id))
    }

    @Test
    fun mappingExcludesWatchedSeedAndDuplicatesAcrossRows() {
        val results = listOf(
            HomeForYouRecommendation(id = 10, title = "Semente"),
            HomeForYouRecommendation(id = 11, title = "Ja visto", posterPath = "/a.jpg"),
            HomeForYouRecommendation(id = 12, name = "Serie nova", mediaType = "tv"),
            HomeForYouRecommendation(id = 12, name = "Repetida", mediaType = "tv"),
            HomeForYouRecommendation(id = 13, title = "Filme novo", releaseDate = "2024-05-01"),
        )

        val items = mapHomeForYouItems(
            results = results,
            seedMediaType = "movie",
            seedTmdbId = 10,
            excludedIds = setOf("tmdb:11"),
            alreadyShownKeys = setOf("movie:tmdb:13"),
        )

        assertEquals(listOf("tmdb:12"), items.map(MetaPreview::id))
        assertEquals("series", items.single().type)
    }
}
