package com.nuvio.app.features.calendar

import com.nuvio.app.core.time.parseZonedIsoDateTimeToEpochMs
import com.nuvio.app.core.time.releaseCountdown
import com.nuvio.app.core.time.releaseHasExactTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpcomingEpisodesTest {

    private val now = parseZonedIsoDateTimeToEpochMs("2026-12-31T12:00:00Z")!!

    private fun series(id: String, name: String = id, vararg episodes: CalendarEpisode) = CalendarSeries(
        contentId = id,
        contentType = "series",
        name = name,
        episodes = episodes.toList(),
        fetchedAt = now,
        nextRefreshAt = now,
    )

    private fun episode(number: Int, released: String, season: Int = 1) = CalendarEpisode(
        videoId = "tt1:$season:$number",
        season = season,
        episode = number,
        released = released,
    )

    @Test
    fun onlyFutureSortedByReleaseWithLimit() {
        val upcoming = upcomingEpisodes(
            series = listOf(
                series(
                    "tt1",
                    episodes = arrayOf(
                        episode(1, "2026-12-30T02:00:00Z"),
                        episode(3, "2027-01-03T02:00:00Z"),
                        episode(2, "2027-01-01T02:00:00Z"),
                    ),
                ),
                series("tt2", episodes = arrayOf(episode(1, "2026-12-31T18:00:00Z"))),
            ),
            nowMs = now,
            limit = 2,
        )

        assertEquals(listOf("tt2", "tt1"), upcoming.map { it.contentId })
        assertEquals(listOf(1, 2), upcoming.map { it.episode })
    }

    @Test
    fun sameEpisodeFromSiblingTargetsCountsOnce() {
        val upcoming = upcomingEpisodes(
            series = listOf(
                series("tt1", name = "Show", episodes = arrayOf(episode(2, "2027-01-01T02:00:00Z"))),
                series("tmdb:9", name = "show", episodes = arrayOf(episode(2, "2027-01-01T02:00:00Z"))),
            ),
            nowMs = now,
        )

        assertEquals(1, upcoming.size)
    }

    @Test
    fun exactTimeOnlyWhenTimestampCarriesHour() {
        assertTrue(releaseHasExactTime("2027-01-01T02:00:00Z"))
        assertTrue(releaseHasExactTime("2027-01-01T02:00:00"))
        assertFalse(releaseHasExactTime("2027-01-01"))
        assertFalse(releaseHasExactTime(null))
        assertFalse(releaseHasExactTime(""))
    }

    @Test
    fun countdownDecomposesExactInstantRoundingMinutesUp() {
        val releasedAt = now + (2 * 24 + 5) * 3_600_000L + 11 * 60_000L + 30_000L
        val countdown = releaseCountdown(
            releasedAt = releasedAt,
            hasExactTime = true,
            nowMs = now,
            todayEpochDay = 0L,
            releaseEpochDay = 0L,
        )

        assertEquals(2L, countdown?.days)
        assertEquals(5L, countdown?.hours)
        assertEquals(12L, countdown?.minutes)
        assertTrue(countdown?.hasExactTime == true)
    }

    @Test
    fun countdownDateOnlyCountsCalendarDaysWithoutInventedHour() {
        val countdown = releaseCountdown(
            releasedAt = now + 3_600_000L,
            hasExactTime = false,
            nowMs = now,
            todayEpochDay = 100L,
            releaseEpochDay = 103L,
        )

        assertEquals(3L, countdown?.days)
        assertEquals(0L, countdown?.hours)
        assertEquals(0L, countdown?.minutes)
        assertFalse(countdown?.hasExactTime == true)
    }

    @Test
    fun countdownNullOnceAired() {
        assertNull(
            releaseCountdown(
                releasedAt = now,
                hasExactTime = true,
                nowMs = now,
                todayEpochDay = 0L,
                releaseEpochDay = 0L,
            ),
        )
        assertNull(
            releaseCountdown(
                releasedAt = now + 1L,
                hasExactTime = false,
                nowMs = now,
                todayEpochDay = 101L,
                releaseEpochDay = 100L,
            ),
        )
    }
}
