package com.nuvio.app.features.settings

import com.nuvio.app.features.home.HomeBuiltinRow
import com.nuvio.app.features.home.normalizeHiddenHomeBuiltinRows
import com.nuvio.app.features.home.normalizeHomeBuiltinRowOrder
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.watched.WatchedItem
import kotlin.test.Test
import kotlin.test.assertEquals

class ProfileRecapTest {
    private val dayMs = 24L * 60L * 60L * 1000L
    private val now = 200L * dayMs

    @Test
    fun recapCountsOnlyItemsInsidePeriod() {
        val watched = listOf(
            WatchedItem(id = "m1", type = "movie", name = "A", markedAtEpochMs = now - dayMs),
            WatchedItem(id = "m1", type = "movie", name = "A", markedAtEpochMs = now - 2 * dayMs),
            WatchedItem(id = "m2", type = "movie", name = "B", markedAtEpochMs = now - 40 * dayMs),
            WatchedItem(
                id = "s1", type = "series", name = "C",
                season = 1, episode = 1, markedAtEpochMs = now - dayMs,
            ),
            WatchedItem(
                id = "s1", type = "series", name = "C",
                season = 1, episode = 2, markedAtEpochMs = now - dayMs,
            ),
            WatchedItem(
                id = "s1", type = "series", name = "C",
                season = 1, episode = 2, markedAtEpochMs = now - dayMs,
            ),
        )
        val library = listOf(
            LibraryItem(id = "m1", type = "movie", name = "A", genres = listOf("Drama")),
            LibraryItem(id = "s1", type = "series", name = "C", genres = listOf("Drama", "Crime")),
            LibraryItem(id = "m2", type = "movie", name = "B", genres = listOf("Comedy")),
        )

        val stats = buildProfileRecapStats(
            watchedItems = watched,
            libraryItems = library,
            period = ProfileRecapPeriod.LAST_30_DAYS,
            nowEpochMs = now,
        )

        assertEquals(1, stats.movieCount)
        assertEquals(2, stats.episodeCount)
        assertEquals(1, stats.seriesCount)
        assertEquals(115L + 2L * 42L, stats.estimatedMinutes)
        assertEquals(2, stats.activeDays)
        assertEquals(listOf("Drama", "Crime"), stats.topGenres)
    }

    @Test
    fun builtinRowOrderDefaultsAndNormalizes() {
        assertEquals(HomeBuiltinRow.defaultOrder, normalizeHomeBuiltinRowOrder(emptyList()))
        assertEquals(
            listOf(
                HomeBuiltinRow.MY_TEAMS,
                HomeBuiltinRow.CATALOGS,
                HomeBuiltinRow.FOR_YOU,
                HomeBuiltinRow.CONTINUE_WATCHING,
                HomeBuiltinRow.UPCOMING,
            ),
            normalizeHomeBuiltinRowOrder(listOf("catalogs", "for_you", "catalogs", "bogus")),
        )
        // A stored order from before My teams existed gets it right
        // before Continue Watching, keeping the user's own order.
        assertEquals(
            listOf(
                HomeBuiltinRow.CATALOGS,
                HomeBuiltinRow.MY_TEAMS,
                HomeBuiltinRow.CONTINUE_WATCHING,
                HomeBuiltinRow.UPCOMING,
                HomeBuiltinRow.FOR_YOU,
            ),
            normalizeHomeBuiltinRowOrder(listOf("catalogs", "continue_watching")),
        )
        // Once stored, My teams stays where the user moved it.
        assertEquals(
            listOf(
                HomeBuiltinRow.CONTINUE_WATCHING,
                HomeBuiltinRow.MY_TEAMS,
                HomeBuiltinRow.UPCOMING,
                HomeBuiltinRow.FOR_YOU,
                HomeBuiltinRow.CATALOGS,
            ),
            normalizeHomeBuiltinRowOrder(listOf("continue_watching", "my_teams")),
        )
        // Catalogs block can never be hidden.
        assertEquals(
            setOf(HomeBuiltinRow.FOR_YOU),
            normalizeHiddenHomeBuiltinRows(listOf("catalogs", "for_you")),
        )
    }
}
