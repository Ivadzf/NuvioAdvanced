package com.nuvio.app.features.livetv

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LiveTvSportsHubTest {
    // 2026-12-29T15:00:00Z (meio-dia em Sao Paulo)
    private val now = 1_798_556_400_000L
    private val hour = 3_600_000L
    private val zone = TimeZone.of("America/Sao_Paulo")

    private fun event(
        id: String,
        league: LiveTvSportsLeague,
        startMillis: Long,
        state: LiveTvSportsState,
        teams: List<String> = listOf("Flamengo", "Palmeiras"),
    ) = LiveTvSportsEvent(
        id = id,
        league = league,
        name = teams.joinToString(" vs "),
        startMillis = startMillis,
        state = state,
        statusDetail = "",
        competitors = teams.mapIndexed { index, name ->
            LiveTvSportsCompetitor(
                id = "$id-$index",
                name = name,
                shortName = name,
                logoUrl = null,
                score = null,
                isHome = index == 1,
                isWinner = false,
            )
        },
        broadcasts = emptyList(),
    )

    private val brasileirao = liveTvSportsLeagues.first { it.id == "bra.1" }
    private val premier = liveTvSportsLeagues.first { it.id == "eng.1" }
    private val nba = liveTvSportsLeagues.first { it.id == "nba" }

    @Test
    fun liveGameBelongsToTodayOnly() {
        val live = event("1", brasileirao, now - 26 * hour, LiveTvSportsState.Live)
        assertEquals(listOf(live), liveTvSportsEventsOnDay(listOf(live), 0, now, zone))
        assertTrue(liveTvSportsEventsOnDay(listOf(live), -1, now, zone).isEmpty())
        assertTrue(liveTvSportsEventsOnDay(listOf(live), 1, now, zone).isEmpty())
    }

    @Test
    fun dayStripFiltersByLocalDay() {
        val yesterday = event("2", brasileirao, now - 24 * hour, LiveTvSportsState.Finished)
        val tomorrow = event("3", premier, now + 24 * hour, LiveTvSportsState.Upcoming)
        val events = listOf(yesterday, tomorrow)
        assertEquals(listOf(yesterday), liveTvSportsEventsOnDay(events, -1, now, zone))
        assertEquals(listOf(tomorrow), liveTvSportsEventsOnDay(events, 1, now, zone))
        assertTrue(liveTvSportsEventsOnDay(events, 0, now, zone).isEmpty())
    }

    @Test
    fun favoriteLeagueComesFirstThenBrazilTop() {
        val events = listOf(
            event("a", premier, now + hour, LiveTvSportsState.Upcoming),
            event("b", brasileirao, now + hour, LiveTvSportsState.Upcoming),
            event("c", nba, now + hour, LiveTvSportsState.Upcoming),
        )
        val plain = liveTvSportsGroupByLeague(events, emptySet())
        assertEquals(listOf("bra.1", "eng.1", "nba"), plain.map { it.league.id })
        val favorite = liveTvSportsGroupByLeague(events, setOf("nba"))
        assertEquals(listOf("nba", "bra.1", "eng.1"), favorite.map { it.league.id })
    }

    @Test
    fun groupOrdersLiveFirstAndCountsLive() {
        val events = listOf(
            event("f", brasileirao, now - 2 * hour, LiveTvSportsState.Finished),
            event("u", brasileirao, now + hour, LiveTvSportsState.Upcoming),
            event("l", brasileirao, now - hour, LiveTvSportsState.Live),
        )
        val group = liveTvSportsGroupByLeague(events, emptySet()).single()
        assertEquals(listOf("l", "u", "f"), group.events.map { it.id })
        assertEquals(1, group.liveCount)
    }

    @Test
    fun prefsCodecRoundTrips() {
        val prefs = LiveTvSportsHubPrefs(
            favoriteLeagueIds = setOf("bra.1", "nba"),
            collapsedLeagueIds = setOf("eng.1"),
            hideScores = true,
        )
        assertEquals(prefs, decodeLiveTvSportsHubPrefs(encodeLiveTvSportsHubPrefs(prefs)))
        assertEquals(LiveTvSportsHubPrefs(), decodeLiveTvSportsHubPrefs(""))
        assertFalse(decodeLiveTvSportsHubPrefs("hideScores=0").hideScores)
    }

    @Test
    fun addonStreamsGroupByChannelKeepingAll() {
        fun stream(addon: String, id: String) = LiveTvSportsAddonEvent(
            addonName = addon,
            type = "sport",
            id = id,
            name = "Flamengo x Palmeiras",
            poster = null,
            landscape = true,
            teams = listOf("Flamengo", "Palmeiras"),
        )
        val grouped = liveTvSportsGroupAddonStreams(
            listOf(stream("King Cine", "1"), stream("Outro", "2"), stream("King Cine", "3")),
        )
        assertEquals(listOf("King Cine", "Outro"), grouped.map { it.first })
        assertEquals(2, grouped.first().second.size)
    }

    @Test
    fun sportComesFromLeaguePath() {
        assertEquals("soccer", liveTvSportsSportOf(brasileirao))
        assertEquals("basketball", liveTvSportsSportOf(nba))
    }
}
