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
    fun homeRowShowsLiveThenRecentThenUpcomingGames() {
        fun game(
            id: String,
            startMillis: Long,
            state: LiveTvSportsState = LiveTvSportsState.Upcoming,
            teamId: String = "10",
            league: LiveTvSportsLeague = brasileirao,
        ) = LiveTvSportsEvent(
            id = id,
            league = league,
            name = "Flamengo vs Palmeiras",
            startMillis = startMillis,
            state = state,
            statusDetail = "",
            competitors = listOf(
                LiveTvSportsCompetitor(teamId, "Flamengo", "Flamengo", null, null, true, false),
                LiveTvSportsCompetitor("20", "Palmeiras", "Palmeiras", null, null, false, false),
            ),
            broadcasts = emptyList(),
        )
        val events = listOf(
            game("next", now + 24 * hour),
            game("old", now - 13 * hour, LiveTvSportsState.Finished),
            game("done", now - 5 * hour, LiveTvSportsState.Finished),
            game("live", now - hour, LiveTvSportsState.Live),
            game("far", now + 8 * 24 * hour),
            game("other", now + hour, teamId = "99"),
        ) + (2..6).map { game("later$it", now + it * 24 * hour) }
        val shown = liveTvSportsHomeEvents(events, setOf("espn:10"), now).map { it.id }
        // Ao vivo, encerrado <=12h, proximos <=+7d com teto de 3/time.
        assertEquals(listOf("live", "done", "next", "later2", "later3"), shown)
        assertEquals(emptyList(), liveTvSportsHomeEvents(events, emptySet(), now))
    }

    @Test
    fun homeRowRefreshesFollowedAndNearbyEventLeagues() {
        val team = LiveTvFollowedTeam("espn:10", "Flamengo", leagueId = "bra.1")
        fun game(id: String, league: LiveTvSportsLeague, startMillis: Long) =
            LiveTvSportsEvent(
                id = id,
                league = league,
                name = "Flamengo vs Palmeiras",
                startMillis = startMillis,
                state = LiveTvSportsState.Upcoming,
                statusDetail = "",
                competitors = listOf(
                    LiveTvSportsCompetitor("10", "Flamengo", "Flamengo", null, null, true, false),
                    LiveTvSportsCompetitor("20", "Palmeiras", "Palmeiras", null, null, false, false),
                ),
                broadcasts = emptyList(),
            )
        val events = listOf(
            game("cup", premier, now + 5 * hour),
            game("later", nba, now + 5 * 24 * hour),
        )
        assertEquals(
            setOf("bra.1", "eng.1"),
            liveTvSportsFollowedLeagueIds(listOf(team), events, now),
        )
    }

    @Test
    fun sportComesFromLeaguePath() {
        assertEquals("soccer", liveTvSportsSportOf(brasileirao))
        assertEquals("basketball", liveTvSportsSportOf(nba))
    }
}

class LiveTvSportsDetailsTest {
    private val premier = liveTvSportsLeagues.first { it.id == "eng.1" }

    private fun finishedEvent() = LiveTvSportsEvent(
        id = "401879190",
        league = premier,
        name = "Leeds United at Hull City",
        startMillis = 1_798_556_400_000L,
        state = LiveTvSportsState.Finished,
        statusDetail = "FT",
        competitors = listOf(
            LiveTvSportsCompetitor("357", "Leeds United", "Leeds", null, "5", false, true),
            LiveTvSportsCompetitor("306", "Hull City", "Hull", null, "0", true, false),
        ),
        broadcasts = emptyList(),
    )

    @Test
    fun finishedGameNeverCanWatch() {
        val finished = finishedEvent()
        val live = finished.copy(id = "2", state = LiveTvSportsState.Live)
        val stream = LiveTvSportsAddonEvent(
            addonName = "King Cine", type = "sport", id = "s1",
            name = "Hull x Leeds", poster = null, landscape = true,
            teams = listOf("Hull City", "Leeds United"),
        )
        val keys = liveTvSportsCanWatchKeys(
            events = listOf(finished, live),
            matchedChannels = emptyMap(),
            matchedAddonEvents = mapOf(
                liveTvSportsEventKey(finished) to listOf(stream),
                liveTvSportsEventKey(live) to listOf(stream),
            ),
        )
        assertEquals(setOf(liveTvSportsEventKey(live)), keys)
    }

    @Test
    fun leaguesExpandedWithBrazilTopAndWindows() {
        assertTrue(liveTvSportsLeagues.size >= 60)
        assertEquals("bra.1", liveTvSportsLeagues.first().id)
        assertEquals(11, premier.fetchWindowDays)
        assertTrue(liveTvSportsLeagues.any { it.id == "conmebol.sudamericana" })
        assertTrue(liveTvSportsLeagues.any { it.path == "tennis/atp" })
        assertEquals(
            liveTvSportsLeagues.size,
            liveTvSportsLeagues.map { it.id }.distinct().size,
        )
    }

    @Test
    fun parseDetailsStatsMomentsLineupLastFiveStandings() {
        val summary = kotlinx.serialization.json.Json.parseToJsonElement(
            """
            {
              "boxscore": {"teams": [
                {"team": {"id": "306"}, "statistics": [
                  {"name": "possessionPct", "displayName": "Possession", "displayValue": "28.9"},
                  {"name": "totalShots", "displayName": "Shots", "displayValue": "2"}
                ]},
                {"team": {"id": "357"}, "statistics": [
                  {"name": "possessionPct", "displayName": "Possession", "displayValue": "71.1"},
                  {"name": "totalShots", "displayName": "Shots", "displayValue": "15"}
                ]}
              ]},
              "keyEvents": [
                {"type": {"text": "Penalty - Scored"}, "scoringPlay": true,
                 "clock": {"displayValue": "5'"}, "shortText": "Calvert-Lewin Penalty",
                 "team": {"displayName": "Leeds United"}},
                {"type": {"text": "Shot"}, "scoringPlay": false,
                 "clock": {"displayValue": "9'"}, "text": "Shot missed"}
              ],
              "rosters": [
                {"team": {"id": "306", "displayName": "Hull City"}, "formation": "4-2-3-1",
                 "roster": [
                   {"starter": true, "jersey": "19", "athlete": {"displayName": "Tzolakis"}},
                   {"starter": false, "subbedIn": true, "jersey": "12",
                    "athlete": {"displayName": "Phillips"}}
                 ]}
              ],
              "lastFiveGames": [
                {"team": {"id": "306", "displayName": "Hull City"},
                 "events": [{"gameResult": "D"}, {"gameResult": "W"}]}
              ],
              "gameInfo": {"venue": {"fullName": "MKM Stadium",
                "address": {"city": "Hull"}}, "attendance": 24468},
              "header": {"competitions": [{"competitors": [
                {"team": {"displayName": "Hull City"},
                 "linescores": [{"displayValue": "0"}, {"displayValue": "0"}]},
                {"team": {"displayName": "Leeds United"},
                 "linescores": [{"displayValue": "3"}, {"displayValue": "2"}]}
              ]}]}
            }
            """.trimIndent(),
        ) as kotlinx.serialization.json.JsonObject
        val standings = kotlinx.serialization.json.Json.parseToJsonElement(
            """
            {"children": [{"name": "Premier League", "standings": {"entries": [
              {"team": {"id": "359", "displayName": "Arsenal"},
               "note": {"description": "Champions League", "color": "#81D6AC"},
               "stats": [{"name": "rank", "displayValue": "1"},
                         {"name": "points", "displayValue": "38"}]},
              {"team": {"id": "306", "displayName": "Hull City"},
               "stats": [{"name": "rank", "displayValue": "10"},
                         {"name": "points", "displayValue": "25"}]}
            ]}}]}
            """.trimIndent(),
        ) as kotlinx.serialization.json.JsonObject
        val details = parseLiveTvSportsDetails(summary, standings, finishedEvent())
        assertEquals("MKM Stadium, Hull", details.venue)
        assertEquals("24468", details.attendance)
        assertEquals(1, details.moments.size)
        assertEquals("5'", details.moments.single().clock)
        val possession = details.stats.first { it.key == "possessionPct" }
        assertEquals("28.9", possession.homeValue)
        assertEquals("71.1", possession.awayValue)
        assertEquals("4-2-3-1", details.lineups.single().formation)
        assertEquals(listOf("19 Tzolakis"), details.lineups.single().starters)
        assertEquals(listOf("12 Phillips"), details.lineups.single().substitutes)
        assertEquals(listOf("D", "W"), details.lastFive.single().results)
        assertEquals(2, details.periodScores.size)
        val table = details.standings.single()
        assertEquals("Arsenal", table.entries.first().teamName)
        assertEquals("Champions League", table.entries.first().noteDescription)
        assertFalse(details.isEmpty)
    }
}
