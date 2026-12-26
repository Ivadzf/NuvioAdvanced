package com.nuvio.app.features.discover

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TmdbDiscoverModelsTest {

    @Test
    fun movieQueryCarriesAllFilters() {
        val query = tmdbDiscoverQuery(
            filters = DiscoverFilters(
                mediaType = DiscoverMediaType.MOVIE,
                genreId = 28,
                decadeStart = 1990,
                minRating = 7.5,
                maxRuntimeMinutes = 120,
                originalLanguage = "pt",
                sort = DiscoverSort.RATING,
            ),
            language = "pt-BR",
            page = 3,
        )
        assertEquals("pt-BR", query["language"])
        assertEquals("3", query["page"])
        assertEquals("vote_average.desc", query["sort_by"])
        assertEquals("28", query["with_genres"])
        assertEquals("1990-01-01", query["primary_release_date.gte"])
        assertEquals("1999-12-31", query["primary_release_date.lte"])
        assertEquals("7.5", query["vote_average.gte"])
        assertEquals("200", query["vote_count.gte"])
        assertEquals("120", query["with_runtime.lte"])
        assertEquals("pt", query["with_original_language"])
    }

    @Test
    fun tvQueryUsesFirstAirDateAndIgnoresRuntime() {
        val query = tmdbDiscoverQuery(
            filters = DiscoverFilters(
                mediaType = DiscoverMediaType.TV,
                decadeStart = 2010,
                maxRuntimeMinutes = 60,
                sort = DiscoverSort.RECENT,
            ),
            language = "en",
            page = 1,
        )
        assertEquals("first_air_date.desc", query["sort_by"])
        assertEquals("2010-01-01", query["first_air_date.gte"])
        assertEquals("2019-12-31", query["first_air_date.lte"])
        assertNull(query["with_runtime.lte"])
        assertNull(query["vote_average.gte"])
    }

    @Test
    fun ratingSortWithoutMinRatingStillFloorsVotes() {
        val query = tmdbDiscoverQuery(
            filters = DiscoverFilters(sort = DiscoverSort.RATING),
            language = "en",
            page = 0,
        )
        assertEquals("1", query["page"])
        assertEquals("200", query["vote_count.gte"])
    }

    @Test
    fun moodsApplyGuidedFilters() {
        val base = DiscoverFilters(mediaType = DiscoverMediaType.TV, genreId = 18)
        val short = FlickPickMood.SHORT.applyTo(base)
        assertEquals(DiscoverMediaType.MOVIE, short.mediaType)
        assertEquals(100, short.maxRuntimeMinutes)
        assertEquals(18, short.genreId)

        val any = FlickPickMood.ANY.applyTo(
            base.copy(decadeStart = 1980, minRating = 8.0, originalLanguage = "pt"),
        )
        assertNull(any.genreId)
        assertNull(any.decadeStart)
        assertEquals(0.0, any.minRating)
        assertNull(any.originalLanguage)

        assertEquals("pt", FlickPickMood.BRAZILIAN.applyTo(base).originalLanguage)
        assertEquals(7.5, FlickPickMood.HIGHLY_RATED.applyTo(base).minRating)
    }

    @Test
    fun flickPickPageStaysWithinRealPages() {
        val random = Random(42)
        repeat(200) {
            assertTrue(flickPickPage(totalPages = 3, random = random) in 1..3)
            assertTrue(flickPickPage(totalPages = 900, random = random) in 1..500)
            assertEquals(1, flickPickPage(totalPages = 0, random = random))
        }
    }

    @Test
    fun flickPickItemAvoidsSeenUntilExhausted() {
        val items = listOf("a", "b", "c")
        val random = Random(7)
        repeat(50) {
            val picked = flickPickItem(items, seenKeys = setOf("a", "b"), keyOf = { it }, random = random)
            assertEquals("c", picked)
        }
        val repeatPick = flickPickItem(items, seenKeys = setOf("a", "b", "c"), keyOf = { it }, random = random)
        assertTrue(repeatPick in items)
        assertNull(flickPickItem(emptyList<String>(), seenKeys = emptySet(), keyOf = { it }, random = random))
    }
}
