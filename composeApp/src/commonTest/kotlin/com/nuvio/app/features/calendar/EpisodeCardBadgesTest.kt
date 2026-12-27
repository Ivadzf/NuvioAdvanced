package com.nuvio.app.features.calendar

import com.nuvio.app.core.time.parseZonedIsoDateTimeToEpochMs
import com.nuvio.app.features.watched.watchedItemKeys
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EpisodeCardBadgesTest {

    private val now = parseZonedIsoDateTimeToEpochMs("2026-12-27T12:00:00Z")!!

    private fun series(id: String, vararg episodes: CalendarEpisode) = CalendarSeries(
        contentId = id,
        contentType = "series",
        name = id,
        episodes = episodes.toList(),
        fetchedAt = now,
        nextRefreshAt = now,
    )

    private fun episode(number: Int, released: String) = CalendarEpisode(
        videoId = "tt1:1:$number",
        season = 1,
        episode = number,
        released = released,
    )

    @Test
    fun countsAiredUnwatchedAndFlagsNewWithinSevenDays() {
        val badges = buildEpisodeCardBadges(
            series = listOf(
                series(
                    "tt1",
                    episode(1, "2026-12-01T02:00:00Z"),
                    episode(2, "2026-12-25T02:00:00Z"),
                    episode(3, "2027-01-05T02:00:00Z"),
                ),
            ),
            watched = CalendarWatched(),
            nowMs = now,
        )

        assertEquals(2, badges.getValue("tt1").remainingAired)
        assertTrue(badges.getValue("tt1").hasNewEpisode)
    }

    @Test
    fun watchedAndOldEpisodesDoNotFlagNew() {
        val watchedKeys = watchedItemKeys("series", "tt1", 1, 2).toSet()
        val badges = buildEpisodeCardBadges(
            series = listOf(
                series(
                    "tt1",
                    episode(1, "2026-12-01T02:00:00Z"),
                    episode(2, "2026-12-25T02:00:00Z"),
                ),
            ),
            watched = CalendarWatched(watchedKeys = watchedKeys),
            nowMs = now,
        )

        assertEquals(1, badges.getValue("tt1").remainingAired)
        assertFalse(badges.getValue("tt1").hasNewEpisode)
    }

    @Test
    fun fullyWatchedSeriesHasNoBadge() {
        val badges = buildEpisodeCardBadges(
            series = listOf(series("tt1", episode(1, "2026-12-25T02:00:00Z"))),
            watched = CalendarWatched(completedEpisodes = setOf("tt1|1|1")),
            nowMs = now,
        )

        assertTrue(badges.isEmpty())
    }
}
