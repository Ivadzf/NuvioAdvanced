package com.nuvio.app.features.livetv

import com.nuvio.app.features.streams.StreamItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Testes puros do lote 10134 (painel trocar fonte + troca automatica),
// escritos e nao executados nesta VM -- CI/celular decidem.

class LiveTvSportsSessionTest {
    private val brasileirao = liveTvSportsLeagues.first { it.id == "bra.1" }
    private val cricket = liveTvSportsLeagues.first { it.id == "cricket-ipl" }
    private val hour = 3_600_000L
    private val now = 1_798_556_400_000L

    private fun event(
        state: LiveTvSportsState = LiveTvSportsState.Live,
        league: LiveTvSportsLeague = brasileirao,
        startMillis: Long = now - hour,
        teams: List<String> = listOf("Flamengo", "Palmeiras"),
    ) = LiveTvSportsEvent(
        id = "1",
        league = league,
        name = teams.joinToString(" vs "),
        startMillis = startMillis,
        state = state,
        statusDetail = "",
        competitors = teams.mapIndexed { index, name ->
            LiveTvSportsCompetitor(
                id = "$index",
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

    private fun addonEvent(
        id: String,
        name: String = "Flamengo x Palmeiras",
        addonName: String = "King Cine",
        manifestUrl: String = "https://example.invalid/manifest.json",
    ) = LiveTvSportsAddonEvent(
        addonName = addonName,
        manifestUrl = manifestUrl,
        type = "sport",
        id = id,
        name = name,
        poster = null,
        landscape = true,
        teams = listOf("Flamengo", "Palmeiras"),
    )

    private fun stream(name: String, url: String) = StreamItem(
        name = name,
        description = null,
        url = url,
        addonName = "King Cine",
        addonId = "addon:test",
    )

    private fun channel(id: String, name: String, viaEpg: Boolean = false) =
        LiveTvSportsChannelMatch(
            channel = LiveTvChannel(
                id = id,
                name = name,
                streamUrl = "https://example.invalid/$id.m3u8",
                group = "Esportes",
            ),
            viaEpg = viaEpg,
        )

    @Test
    fun sourceGroupsListAllMatchedAddonStreamsHighlightsLast() {
        val live = addonEvent("a1")
        val highlights = addonEvent("a2", name = "Flamengo x Palmeiras Highlights")
        val streams = mapOf(
            live.streamKey to LiveTvSportsStreams(
                listOf(stream("1080p", "https://example.invalid/1"), stream("720p", "https://example.invalid/2")),
                now,
            ),
            highlights.streamKey to LiveTvSportsStreams(
                listOf(stream("Highlights 720p", "https://example.invalid/3")),
                now,
            ),
        )
        val groups = sportsSourceGroups(listOf(highlights, live), streams)
        assertEquals(2, groups.size)
        assertEquals(2, groups.first().streams.size)
        assertTrue(groups.last().addonName.contains("Highlights"))
    }

    @Test
    fun nextSourcePrefersSameKindAndCloseQuality() {
        val item = addonEvent("a1")
        val streams = mapOf(
            item.streamKey to LiveTvSportsStreams(
                listOf(
                    stream("Fonte 1080p", "https://example.invalid/1080"),
                    stream("Fonte 720p", "https://example.invalid/720"),
                    stream("Fonte 360p", "https://example.invalid/360"),
                ),
                now,
            ),
        )
        val channels = listOf(channel("c1", "Premiere"))
        val sources = sportsSources(listOf(item), streams, channels)
        val current = sources.first { it.stream.name == "Fonte 1080p" }
        val next = nextSportsSource(sources, current, triedKeys = setOf(current.key))
        assertEquals("Fonte 720p", next?.stream?.name)
    }

    @Test
    fun nextSourceFromChannelPrefersChannelAndEpgLast() {
        val item = addonEvent("a1")
        val streams = mapOf(
            item.streamKey to LiveTvSportsStreams(
                listOf(stream("Fonte 1080p", "https://example.invalid/1080")),
                now,
            ),
        )
        val channels = listOf(
            channel("c1", "Premiere"),
            channel("c2", "SporTV", viaEpg = true),
            channel("c3", "ESPN"),
        )
        val sources = sportsSources(listOf(item), streams, channels)
        val current = sources.first { it.channel?.channel?.id == "c1" }
        val next = nextSportsSource(sources, current, triedKeys = setOf(current.key))
        assertEquals("c3", next?.channel?.channel?.id)
        val last = nextSportsSource(
            sources,
            current,
            triedKeys = setOf(current.key, next!!.key),
        )
        // Canal so pela grade fica depois da fonte de addon.
        assertEquals("Fonte 1080p", last?.stream?.name)
    }

    @Test
    fun nextSourceNeverPicksHighlightsOrTried() {
        val highlights = addonEvent("a2", name = "Flamengo x Palmeiras Highlights")
        val streams = mapOf(
            highlights.streamKey to LiveTvSportsStreams(
                listOf(stream("Highlights 1080p", "https://example.invalid/h")),
                now,
            ),
        )
        val sources = sportsSources(listOf(highlights), streams, emptyList())
        assertNull(nextSportsSource(sources, current = null, triedKeys = emptySet()))
    }

    @Test
    fun finishedGameSessionHasNoLiveChannels() {
        val session = LiveTvSportsSession(
            event = event(state = LiveTvSportsState.Finished),
            items = listOf(addonEvent("a1")),
            matches = listOf(channel("c1", "Premiere"), channel("c2", "ESPN")),
        )
        assertTrue(session.isReplay)
        assertTrue(session.channelIds.isEmpty())
        assertNull(session.channel("c1"))
    }

    @Test
    fun multiDayCricketStillMatchesAddonListing() {
        // Cricket de varios dias: comecou 4 dias atras, segue ao vivo e
        // o catalogo lista o jogo de hoje -- casamento por times, sem
        // janela de tempo, continua achando (fix do Enhanced ja valia).
        val game = event(
            league = cricket,
            startMillis = now - 4 * 24 * hour,
            teams = listOf("Australia", "New Zealand"),
        )
        val listed = LiveTvSportsAddonEvent(
            addonName = "Nuvio Live Sports",
            manifestUrl = "https://example.invalid/manifest.json",
            type = "tv",
            id = "nuvio_sport_1",
            name = "Australia vs New Zealand",
            poster = null,
            landscape = true,
            teams = listOf("Australia", "New Zealand"),
        )
        assertEquals(listOf(listed), matchSportsAddonEvents(game, listOf(listed)))
    }

    @Test
    fun espnVideosParseHighlightsWithKindAndDuration() {
        val root = Json.parseToJsonElement(
            """
            {"videos":[
              {"id":"9","headline":"Flamengo vs Palmeiras Highlights","duration":605,
               "links":{"source":{"HLS":{"href":"https://example.invalid/h.m3u8"}}},
               "tracking":{"coverageType":"Game Highlight"}},
              {"id":"10","headline":"Sem link","links":{"source":{}}}
            ]}
            """.trimIndent(),
        ) as JsonObject
        val videos = parseEspnSportsVideos(root)
        assertEquals(1, videos.size)
        assertEquals(LiveTvSportsVideoKind.Highlights, videos.first().kind)
        assertEquals("10:05", videos.first().duration)
        assertEquals("ESPN", videos.first().provider)
    }

    @Test
    fun youTubeVideosNeedVerifiedChannelNamingBothTeams() {
        val game = event(state = LiveTvSportsState.Finished, startMillis = now - 2 * hour)
        fun renderer(id: String, title: String, verified: Boolean) = """
            {"videoRenderer":{"videoId":"$id",
             "title":{"runs":[{"text":"$title"}]},
             "publishedTimeText":{"simpleText":"1 hour ago"},
             "lengthText":{"simpleText":"10:24"},
             "ownerText":{"runs":[{"text":"Canal Oficial"}]},
             "ownerBadges":${if (verified) """[{"metadataBadgeRenderer":{"style":"BADGE_STYLE_TYPE_VERIFIED"}}]""" else "[]"}
            }}
        """.trimIndent()
        val root = Json.parseToJsonElement(
            """{"contents":[
              ${renderer("abcdefghijk", "Flamengo vs Palmeiras Highlights", verified = true)},
              ${renderer("lmnopqrstuv", "Flamengo vs Palmeiras Highlights", verified = false)},
              ${renderer("wxyz1234567", "Flamengo Highlights", verified = true)}
            ]}""",
        )
        val videos = parseYouTubeSportsVideos(root, game, now)
        assertEquals(1, videos.size)
        assertEquals("abcdefghijk", videos.first().youTubeId)
        assertEquals(LiveTvSportsVideoKind.Highlights, videos.first().kind)
    }

    @Test
    fun qualityRankOrdersKnownQualities() {
        assertEquals("4K", sportsStreamQuality("Fonte 2160p HEVC"))
        assertEquals("1080p", sportsStreamQuality("FHD"))
        assertNull(sportsStreamQuality("Fonte sem qualidade"))
        assertTrue(sportsQualityRank("4K") > sportsQualityRank("720p"))
        assertTrue(sportsQualityRank(null) > sportsQualityRank("360p"))
    }
}
