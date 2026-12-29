package com.nuvio.app.features.livetv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LiveTvSportsTest {
    private val start = 1_000_000_000_000L
    private val hour = 60L * 60L * 1000L

    private fun channel(id: String, name: String) =
        LiveTvChannel(id = id, name = name, streamUrl = "http://a/$id")

    private fun event(
        broadcasts: List<String> = emptyList(),
        home: String = "Flamengo",
        away: String = "São Paulo",
    ) = LiveTvSportsEvent(
        id = "1",
        league = LiveTvSportsLeague("bra.1", "Brasileirão Série A", "soccer/bra.1"),
        name = "$away at $home",
        startMillis = start,
        state = LiveTvSportsState.Upcoming,
        statusDetail = "",
        competitors = listOf(
            LiveTvSportsCompetitor(id = "10", name = home, shortName = home, logoUrl = null, score = null, isHome = true, isWinner = false),
            LiveTvSportsCompetitor(id = "20", name = away, shortName = away, logoUrl = null, score = null, isHome = false, isWinner = false),
        ),
        broadcasts = broadcasts,
    )

    @Test
    fun normalizeFoldsAccentsAndNoise() {
        assertEquals("sao paulo", normalizeSportsName("SÃO PAULO HD"))
        assertEquals("premiere 2", normalizeSportsName("Premiere 2 FHD"))
    }

    @Test
    fun indexMatchesTeamChannelAndDeclaredBroadcaster() {
        val index = LiveTvSportsChannelIndex(
            listOf(
                channel("1", "FLAMENGO x SAO PAULO"),
                channel("2", "Premiere 2 HD"),
                channel("3", "Globo RJ"),
                channel("4", "Filmes 24h"),
            ),
        )
        val matched = index.match(event(broadcasts = listOf("Premiere 2")))
        assertEquals(listOf("1", "2"), matched.map { it.channel.id })
        assertTrue(matched.none { it.viaEpg })
    }

    @Test
    fun indexDoesNotInventChannelWithoutBroadcaster() {
        // Brasileirao na ESPN nao declara emissora: sem canal de jogo,
        // nada casa (a UI diz "canal nao identificado na sua lista").
        val index = LiveTvSportsChannelIndex(
            listOf(channel("1", "Globo RJ"), channel("2", "Premiere Clubes")),
        )
        assertTrue(index.match(event()).isEmpty())
    }

    @Test
    fun epgSupportFindsProgramCitingBothTeamsInWindow() {
        val globo = channel("1", "Globo RJ")
        val matched = matchSportsEpgChannels(
            event = event(),
            channelsById = mapOf("1" to globo),
            epgPrograms = mapOf(
                "1" to listOf(
                    LiveTvEpgProgram("Futebol: Flamengo x São Paulo", start, start + 2 * hour),
                    LiveTvEpgProgram("Jornal Nacional", start + 5 * hour, start + 6 * hour),
                ),
            ),
        )
        assertEquals(listOf("1"), matched.map { it.channel.id })
        assertTrue(matched.single().viaEpg)
    }

    @Test
    fun epgSupportIgnoresProgramOutsideWindow() {
        val matched = matchSportsEpgChannels(
            event = event(),
            channelsById = mapOf("1" to channel("1", "Globo RJ")),
            epgPrograms = mapOf(
                "1" to listOf(
                    LiveTvEpgProgram("Flamengo x São Paulo (reprise)", start + 10 * hour, start + 12 * hour),
                ),
            ),
        )
        assertTrue(matched.isEmpty())
    }

    @Test
    fun sportsCatalogTypesIncludeSingularForms() {
        // Addons declaring type "sport"/"event" (singular) must reach the
        // sports tab, not only "sports"/"events".
        for (type in listOf("tv", "sport", "sports", "channel", "channels", "event", "events", "Sport", "EVENT")) {
            assertTrue(isLiveTvSportsCatalogType(type), type)
        }
        for (type in listOf("movie", "series", "anime", "")) {
            assertFalse(isLiveTvSportsCatalogType(type), type)
        }
    }

    @Test
    fun followedTeamsRoundTripAndKey() {
        val teams = listOf(
            LiveTvFollowedTeam("espn:10", "Flamengo"),
            LiveTvFollowedTeam("name:sao paulo", "São Paulo"),
        )
        assertEquals(teams, decodeLiveTvFollowedTeams(encodeLiveTvFollowedTeams(teams)))
        assertEquals("espn:10", liveTvSportsTeamKey(event().competitors.first()))
        assertTrue(event().hasFollowedTeam(setOf("espn:20")))
        assertFalse(event().hasFollowedTeam(setOf("espn:99")))
    }

    @Test
    fun gameReminderTitleAndBlobKeepDeepLink() {
        assertEquals("Flamengo x São Paulo", liveTvSportsGameTitle(event()))
        val reminder = LiveTvProgramReminder(
            channelId = "sports:bra.1:1",
            channelName = "Brasileirão Série A",
            programTitle = "Flamengo x São Paulo",
            startMillis = start,
            endMillis = start + 3 * hour,
            deepLinkUrl = "nuvio://live-tv?section=sports",
        )
        assertEquals(listOf(reminder), decodeLiveTvReminders(encodeLiveTvReminders(listOf(reminder))))
        // Blob antigo (5 campos, sem deep link) continua lendo.
        val old = decodeLiveTvReminders("c1\u001FGlobo\u001FJornal\u001F$start\u001F${start + hour}")
        assertEquals(1, old.size)
        assertEquals(null, old.single().deepLinkUrl)
    }
}

class LiveTvSportsSnapshotTest {
    @Test
    fun espnSnapshotRoundTrips() {
        val snapshot = LiveTvSportsSnapshot(
            events = listOf(
                LiveTvSportsEvent(
                    id = "42",
                    league = liveTvSportsLeagues.first(),
                    name = "Flamengo x São Paulo",
                    startMillis = 1_700_000_000_000L,
                    state = LiveTvSportsState.Live,
                    statusDetail = "67'",
                    competitors = listOf(
                        LiveTvSportsCompetitor("10", "Flamengo", "FLA", "https://a/logo.png", "2", true, false),
                        LiveTvSportsCompetitor("20", "São Paulo", "SAO", null, "1", false, false),
                    ),
                    broadcasts = listOf("Premiere 2"),
                ),
            ),
            updatedAtMillis = 1_700_000_100_000L,
            rateLimitedUntilMillis = 1_700_001_000_000L,
        )
        assertEquals(snapshot, decodeLiveTvSportsSnapshot(encodeLiveTvSportsSnapshot(snapshot)))
        assertEquals(null, decodeLiveTvSportsSnapshot("not json"))
    }

    @Test
    fun addonCatalogSnapshotRoundTrips() {
        val byKey = mapOf(
            "https://addon.example/manifest.json|sport|live" to listOf(
                LiveTvSportsAddonEvent(
                    addonName = "Addon",
                    type = "sport",
                    id = "game-1",
                    name = "Flamengo x São Paulo",
                    poster = null,
                    landscape = true,
                    teams = listOf("Flamengo", "São Paulo"),
                ),
            ),
        )
        val decoded = decodeLiveTvSportsAddonSnapshot(
            encodeLiveTvSportsAddonSnapshot(byKey, savedAtMs = 123L),
        )
        assertEquals(byKey, decoded?.first)
        assertEquals(123L, decoded?.second)
    }
}
