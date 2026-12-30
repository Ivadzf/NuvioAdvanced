package com.nuvio.app.features.livetv

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.features.addons.AddonHttpException
import com.nuvio.app.features.addons.httpGetTextWithHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.time.Clock

// Folha profunda do jogo (10131): um pedido de summary da ESPN traz
// estatisticas, momentos, jogadores-chave, escalacao, ultimos 5,
// local/publico e placar por periodo; a tabela vem do endpoint de
// standings (zonas/conferencias). Adaptado do modelo do Enhanced,
// desenho proprio. Sem dado = secao some, nunca inventa; 429 entra
// na mesma pausa nomeada do placar (10126).

internal data class LiveTvSportsTeamStat(
    /** Nome ESPN da estatistica (chave de traducao conhecida). */
    val key: String,
    /** Rotulo que a ESPN declara (fallback p/ esporte sem traducao). */
    val label: String,
    val homeValue: String,
    val awayValue: String,
    val homeNumber: Float?,
    val awayNumber: Float?,
)

internal data class LiveTvSportsMoment(
    val clock: String,
    val text: String,
    val teamName: String?,
)

internal data class LiveTvSportsLeaderRow(
    val category: String,
    val homeName: String?,
    val homeValue: String?,
    val awayName: String?,
    val awayValue: String?,
)

internal data class LiveTvSportsLineup(
    val teamId: String,
    val teamName: String,
    val formation: String?,
    val starters: List<String>,
    val substitutes: List<String>,
)

internal data class LiveTvSportsLastFive(
    val teamId: String,
    val teamName: String,
    /** Letras W/D/L na ordem que a ESPN devolve (recente primeiro). */
    val results: List<String>,
)

internal data class LiveTvSportsStandingEntry(
    val rank: Int,
    val teamId: String,
    val teamName: String,
    val logoUrl: String?,
    val stats: Map<String, String>,
    val noteDescription: String?,
    val noteColor: String?,
)

internal data class LiveTvSportsStandingGroup(
    val name: String?,
    val entries: List<LiveTvSportsStandingEntry>,
)

internal data class LiveTvSportsGameDetails(
    val venue: String? = null,
    val attendance: String? = null,
    val officials: List<String> = emptyList(),
    /** Placar por periodo: (time, [periodos]). */
    val periodScores: List<Pair<String, List<String>>> = emptyList(),
    val stats: List<LiveTvSportsTeamStat> = emptyList(),
    val moments: List<LiveTvSportsMoment> = emptyList(),
    val leaders: List<LiveTvSportsLeaderRow> = emptyList(),
    val lineups: List<LiveTvSportsLineup> = emptyList(),
    val lastFive: List<LiveTvSportsLastFive> = emptyList(),
    val standings: List<LiveTvSportsStandingGroup> = emptyList(),
    /** Videos que a ESPN declara no summary (highlights/replay, 10134). */
    val videos: List<LiveTvSportsVideo> = emptyList(),
) {
    val isEmpty: Boolean
        get() = venue == null && stats.isEmpty() && moments.isEmpty() &&
            leaders.isEmpty() && lineups.isEmpty() && lastFive.isEmpty() &&
            standings.isEmpty() && periodScores.isEmpty()
}

internal sealed interface LiveTvSportsDetailsResult {
    data class Loaded(val details: LiveTvSportsGameDetails) : LiveTvSportsDetailsResult
    data class Failed(val message: String?) : LiveTvSportsDetailsResult
}

internal object LiveTvSportsDetailsRepository {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val headers = mapOf(
        "Accept" to "application/json",
        "User-Agent" to "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36",
    )
    private data class Cached(val atMillis: Long, val details: LiveTvSportsGameDetails)
    private val cache = mutableMapOf<String, Cached>()

    suspend fun load(event: LiveTvSportsEvent, force: Boolean = false): LiveTvSportsDetailsResult {
        val key = liveTvSportsEventKey(event)
        val now = Clock.System.now().toEpochMilliseconds()
        val ttl = if (event.state == LiveTvSportsState.Live) 60_000L else 10 * 60_000L
        if (!force) {
            cache[key]?.takeIf { now - it.atMillis < ttl }?.let {
                return LiveTvSportsDetailsResult.Loaded(it.details)
            }
        }
        if (now < LiveTvSportsRepository.rateLimitedUntilMillis()) {
            cache[key]?.let { return LiveTvSportsDetailsResult.Loaded(it.details) }
            return LiveTvSportsDetailsResult.Failed("rate-limited")
        }
        return try {
            val details = withContext(Dispatchers.Default) {
                coroutineScope {
                    val summaryDeferred = async {
                        fetchJson(
                            "https://site.api.espn.com/apis/site/v2/sports/" +
                                "${event.league.path}/summary?event=${event.id}",
                        )
                    }
                    val standingsDeferred = async {
                        runCatching {
                            fetchJson(
                                "https://site.api.espn.com/apis/v2/sports/" +
                                    "${event.league.path}/standings",
                            )
                        }.getOrNull()
                    }
                    val summary = summaryDeferred.await()
                    val standingsRoot = standingsDeferred.await()
                    parseLiveTvSportsDetails(summary, standingsRoot, event)
                }
            }
            cache[key] = Cached(Clock.System.now().toEpochMilliseconds(), details)
            LiveTvSportsDetailsResult.Loaded(details)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            if ((error as? AddonHttpException)?.statusCode == 429) {
                LiveTvSportsRepository.noteRateLimited()
            }
            InAppLogger.warn(
                "LiveTvSports",
                "ESPN summary ${event.league.id} failed: ${error.message ?: error::class.simpleName}",
            )
            cache[key]?.let { return LiveTvSportsDetailsResult.Loaded(it.details) }
            LiveTvSportsDetailsResult.Failed(error.message)
        }
    }

    private suspend fun fetchJson(url: String): JsonObject {
        val text = withTimeoutOrNull(20_000L) { httpGetTextWithHeaders(url, headers) }
            ?: error("timeout")
        return json.parseToJsonElement(text) as? JsonObject ?: error("unreadable response")
    }
}

// ---------------------------------------------------------------------------------------------
// Parser (puro, testavel)
// ---------------------------------------------------------------------------------------------

private fun JsonObject.dStr(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotBlank)

private fun JsonObject.dObj(key: String): JsonObject? = this[key] as? JsonObject

private fun JsonObject.dArr(key: String): List<JsonElement> =
    (this[key] as? JsonArray)?.toList().orEmpty()

private fun List<JsonElement>.dObjs(): List<JsonObject> = mapNotNull { it as? JsonObject }

private fun JsonObject.dLogo(): String? =
    dStr("logo") ?: dArr("logos").dObjs().firstOrNull()?.dStr("href")

/** Ordem preferida das estatisticas de futebol (o resto entra depois). */
private val preferredStatKeys = listOf(
    "possessionPct", "totalShots", "shotsOnTarget", "wonCorners",
    "accuratePasses", "passPct", "foulsCommitted", "offsides", "saves",
    "yellowCards", "redCards",
)

internal fun parseLiveTvSportsDetails(
    summary: JsonObject,
    standingsRoot: JsonObject?,
    event: LiveTvSportsEvent,
): LiveTvSportsGameDetails {
    val home = event.competitors.firstOrNull { it.isHome }
    val away = event.competitors.firstOrNull { !it.isHome }

    // Estatisticas do time: casa os dois lados pelo id do time.
    val boxTeams = summary.dObj("boxscore")?.dArr("teams").orEmpty().dObjs()
    fun statsOf(competitor: LiveTvSportsCompetitor?): Map<String, JsonObject> {
        val team = boxTeams.firstOrNull { it.dObj("team")?.dStr("id") == competitor?.id }
            ?: boxTeams.getOrNull(if (competitor?.isHome == true) 0 else 1)
            ?: return emptyMap()
        return team.dArr("statistics").dObjs()
            .mapNotNull { stat -> stat.dStr("name")?.let { it to stat } }
            .toMap()
    }
    val homeStats = statsOf(home)
    val awayStats = statsOf(away)
    val statKeys = (homeStats.keys + awayStats.keys)
        .filter { key -> key !in setOf("streak", "shotPct", "penaltyKickGoals", "penaltyKickShots") }
        .sortedWith(
            compareBy<String> { preferredStatKeys.indexOf(it).takeIf { i -> i >= 0 } ?: Int.MAX_VALUE }
                .thenBy { it },
        )
        .take(14)
    val stats = statKeys.mapNotNull { key ->
        val homeStat = homeStats[key]
        val awayStat = awayStats[key]
        val homeValue = homeStat?.dStr("displayValue") ?: return@mapNotNull null
        val awayValue = awayStat?.dStr("displayValue") ?: return@mapNotNull null
        LiveTvSportsTeamStat(
            key = key,
            label = homeStat.dStr("label") ?: homeStat.dStr("displayName") ?: key,
            homeValue = homeValue,
            awayValue = awayValue,
            homeNumber = homeValue.replace("%", "").replace(",", ".").toFloatOrNull(),
            awayNumber = awayValue.replace("%", "").replace(",", ".").toFloatOrNull(),
        )
    }

    // Momentos: gol/cartao/substituicao/penalti e lance de pontuacao
    // dos outros esportes; chute/defesa genericos ficam fora.
    val moments = summary.dArr("keyEvents").dObjs().mapNotNull { item ->
        val typeText = item.dObj("type")?.dStr("text").orEmpty()
        val scoring = (item["scoringPlay"] as? JsonPrimitive)?.contentOrNull == "true"
        val interesting = scoring || listOf(
            "goal", "card", "substitution", "penalty", "touchdown",
            "home run", "three point",
        ).any { typeText.lowercase().contains(it) }
        if (!interesting) return@mapNotNull null
        val text = item.dStr("shortText")?.takeIf { it.length > 3 }
            ?: item.dStr("text") ?: return@mapNotNull null
        LiveTvSportsMoment(
            clock = item.dObj("clock")?.dStr("displayValue").orEmpty(),
            text = text,
            teamName = item.dObj("team")?.dStr("displayName"),
        )
    }.take(24)

    // Jogadores-chave: pareia a categoria dos dois times.
    val leaderTeams = summary.dArr("leaders").dObjs()
    fun leadersOf(competitor: LiveTvSportsCompetitor?): Map<String, JsonObject> {
        val team = leaderTeams.firstOrNull { it.dObj("team")?.dStr("id") == competitor?.id }
            ?: return emptyMap()
        return team.dArr("leaders").dObjs()
            .mapNotNull { category -> category.dStr("name")?.let { it to category } }
            .toMap()
    }
    val homeLeaders = leadersOf(home)
    val awayLeaders = leadersOf(away)
    val leaders = (homeLeaders.keys + awayLeaders.keys).distinct().take(6).map { category ->
        fun first(categoryMap: Map<String, JsonObject>): Pair<String?, String?> {
            val leader = categoryMap[category]?.dArr("leaders").orEmpty().dObjs().firstOrNull()
                ?: return null to null
            return (leader.dObj("athlete")?.dStr("shortName")
                ?: leader.dObj("athlete")?.dStr("displayName")) to leader.dStr("displayValue")
        }
        val (homeName, homeValue) = first(homeLeaders)
        val (awayName, awayValue) = first(awayLeaders)
        LiveTvSportsLeaderRow(
            category = homeLeaders[category]?.dStr("displayName")
                ?: awayLeaders[category]?.dStr("displayName") ?: category,
            homeName = homeName,
            homeValue = homeValue,
            awayName = awayName,
            awayValue = awayValue,
        )
    }.filter { it.homeName != null || it.awayName != null }

    // Escalacao com formacao (futebol; outros esportes sem roster somem).
    val lineups = summary.dArr("rosters").dObjs().mapNotNull { roster ->
        val team = roster.dObj("team") ?: return@mapNotNull null
        val players = roster.dArr("roster").dObjs()
        fun playerName(player: JsonObject): String? {
            val name = player.dObj("athlete")?.dStr("displayName") ?: return null
            val jersey = player.dStr("jersey")
            return if (jersey != null) "$jersey $name" else name
        }
        val starters = players
            .filter { (it["starter"] as? JsonPrimitive)?.contentOrNull == "true" }
            .mapNotNull(::playerName)
        if (starters.isEmpty()) return@mapNotNull null
        LiveTvSportsLineup(
            teamId = team.dStr("id").orEmpty(),
            teamName = team.dStr("displayName").orEmpty(),
            formation = roster.dStr("formation"),
            starters = starters,
            substitutes = players
                .filter {
                    (it["starter"] as? JsonPrimitive)?.contentOrNull != "true" &&
                        (it["subbedIn"] as? JsonPrimitive)?.contentOrNull == "true"
                }
                .mapNotNull(::playerName),
        )
    }

    val lastFive = summary.dArr("lastFiveGames").dObjs().mapNotNull { item ->
        val team = item.dObj("team") ?: return@mapNotNull null
        val results = item.dArr("events").dObjs()
            .mapNotNull { it.dStr("gameResult") }
            .take(5)
        if (results.isEmpty()) return@mapNotNull null
        LiveTvSportsLastFive(
            teamId = team.dStr("id").orEmpty(),
            teamName = team.dStr("displayName").orEmpty(),
            results = results,
        )
    }

    val gameInfo = summary.dObj("gameInfo")
    val venue = gameInfo?.dObj("venue")?.let { venueObj ->
        val name = venueObj.dStr("fullName") ?: venueObj.dStr("shortName")
        val city = venueObj.dObj("address")?.dStr("city")
        listOfNotNull(name, city).joinToString(", ").takeIf(String::isNotBlank)
    }
    val officials = gameInfo?.dArr("officials").orEmpty().dObjs()
        .mapNotNull { it.dStr("displayName") ?: it.dStr("fullName") }

    // Placar por periodo do header (quartos/tempos/periodos).
    val headerCompetitors = summary.dObj("header")?.dArr("competitions")
        .orEmpty().dObjs().firstOrNull()?.dArr("competitors").orEmpty().dObjs()
    val periodScores = headerCompetitors.mapNotNull { competitor ->
        val periods = competitor.dArr("linescores").dObjs()
            .mapNotNull { it.dStr("displayValue") }
        if (periods.size < 2) return@mapNotNull null
        val name = competitor.dObj("team")?.dStr("displayName")
            ?: competitor.dObj("athlete")?.dStr("displayName") ?: return@mapNotNull null
        name to periods
    }

    return LiveTvSportsGameDetails(
        venue = venue,
        attendance = gameInfo?.dStr("attendance"),
        officials = officials,
        periodScores = periodScores,
        stats = stats,
        moments = moments,
        leaders = leaders,
        lineups = lineups,
        lastFive = lastFive,
        standings = parseLiveTvSportsStandings(standingsRoot, summary),
        videos = parseEspnSportsVideos(summary),
    )
}

/**
 * Tabela: endpoint de standings primeiro (zonas/conferencias); se ele
 * falhar, a tabela embutida no summary segura o basico.
 */
internal fun parseLiveTvSportsStandings(
    standingsRoot: JsonObject?,
    summary: JsonObject? = null,
): List<LiveTvSportsStandingGroup> {
    fun entriesOf(entries: List<JsonObject>): List<LiveTvSportsStandingEntry> =
        entries.mapIndexedNotNull { index, entry ->
            val teamObj = entry.dObj("team")
            val teamName = teamObj?.dStr("displayName") ?: entry.dStr("team")
                ?: return@mapIndexedNotNull null
            val stats = entry.dArr("stats").dObjs().mapNotNull { stat ->
                val name = stat.dStr("name") ?: return@mapNotNull null
                val value = stat.dStr("displayValue") ?: return@mapNotNull null
                name to value
            }.toMap()
            LiveTvSportsStandingEntry(
                rank = stats["rank"]?.toIntOrNull() ?: index + 1,
                teamId = teamObj?.dStr("id") ?: entry.dStr("id").orEmpty(),
                teamName = teamName,
                logoUrl = teamObj?.dLogo()
                    ?: entry.dArr("logo").dObjs().firstOrNull()?.dStr("href"),
                stats = stats,
                noteDescription = entry.dObj("note")?.dStr("description"),
                noteColor = entry.dObj("note")?.dStr("color"),
            )
        }.sortedBy { it.rank }

    val children = standingsRoot?.dArr("children").orEmpty().dObjs()
    val fromEndpoint = children.mapNotNull { child ->
        val entries = entriesOf(
            child.dObj("standings")?.dArr("entries").orEmpty().dObjs(),
        )
        if (entries.isEmpty()) {
            null
        } else {
            LiveTvSportsStandingGroup(
                name = child.dStr("name")?.takeIf { children.size > 1 },
                entries = entries,
            )
        }
    }
    if (fromEndpoint.isNotEmpty()) return fromEndpoint

    val embedded = summary?.dObj("standings")?.dArr("groups").orEmpty().dObjs()
    return embedded.mapNotNull { group ->
        val entries = entriesOf(
            group.dObj("standings")?.dArr("entries").orEmpty().dObjs(),
        )
        if (entries.isEmpty()) {
            null
        } else {
            LiveTvSportsStandingGroup(
                name = group.dStr("header")?.takeIf { embedded.size > 1 },
                entries = entries,
            )
        }
    }
}
