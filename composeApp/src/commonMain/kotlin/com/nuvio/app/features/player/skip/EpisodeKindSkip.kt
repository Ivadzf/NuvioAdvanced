package com.nuvio.app.features.player.skip

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.features.addons.httpRequestRaw
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Whole-episode kinds the user can ask the next-episode flow to jump over
 * (anime filler / recap episodes). Manual selection from the episode list is
 * never blocked: this only steers autoplay and the next-episode card/button.
 */
enum class SkipEpisodeKind(val storedValue: String) {
    FILLER("filler"),
    RECAP("recap");

    companion object {
        fun fromStoredValue(value: String): SkipEpisodeKind? =
            entries.firstOrNull { it.storedValue == value }
    }
}

/** Hard cap so a long filler arc can never loop the resolver forever. */
internal const val MAX_SKIPPED_EPISODES = 25

/**
 * Pure advance rule: starting at [first], keep moving to the following episode
 * while the candidate carries an enabled kind. [kindsOf] returns null when the
 * kind is unknown (no data / lookup failed) — unknown never skips. When no
 * following episode exists the last candidate is kept, so a filler finale
 * still plays instead of dead-ending the series. Returns the chosen episode
 * and how many episodes were jumped over.
 */
internal fun <T> advancePastSkippedEpisodes(
    first: T,
    enabledKinds: Set<SkipEpisodeKind>,
    kindsOf: (T) -> Set<SkipEpisodeKind>?,
    nextOf: (T) -> T?,
): Pair<T, Int> {
    if (enabledKinds.isEmpty()) return first to 0
    var candidate = first
    var skipped = 0
    while (skipped < MAX_SKIPPED_EPISODES) {
        val kinds = kindsOf(candidate) ?: break
        if (kinds.none { it in enabledKinds }) break
        val following = nextOf(candidate) ?: break
        candidate = following
        skipped++
    }
    return candidate to skipped
}

/** Parse a Jikan v4 single-episode body into the kinds it flags. */
internal fun parseJikanEpisodeKinds(body: String): Set<SkipEpisodeKind>? = try {
    val data = Json.parseToJsonElement(body).jsonObject["data"]?.jsonObject
    if (data == null) {
        null
    } else {
        buildSet {
            if (data["filler"]?.jsonPrimitive?.booleanOrNull == true) add(SkipEpisodeKind.FILLER)
            if (data["recap"]?.jsonPrimitive?.booleanOrNull == true) add(SkipEpisodeKind.RECAP)
        }
    }
} catch (_: Exception) {
    null
}

/**
 * Filler/recap data source: Jikan (unofficial MyAnimeList API, no key),
 * `GET /v4/anime/{malId}/episodes/{episode}` flags `filler` / `recap` per
 * episode. Only completed answers are cached; a failure means "unknown" and
 * the episode plays as today. MAL id resolution reuses the same paths as the
 * skip-segment lookup (mal:/kitsu: ids directly, IMDb via Simkl season entry
 * + episode mapping).
 */
internal object EpisodeKindRepository {

    private val cache = HashMap<String, Set<SkipEpisodeKind>>()
    private const val JIKAN_BASE = "https://api.jikan.moe/v4/"
    private const val LOOKUP_TIMEOUT_MS = 4_000L

    suspend fun kindsForEpisode(
        parentMetaId: String,
        season: Int,
        episode: Int,
    ): Set<SkipEpisodeKind>? {
        val cacheKey = "$parentMetaId:$season:$episode"
        cache[cacheKey]?.let { return it }
        val resolved = withTimeoutOrNull(LOOKUP_TIMEOUT_MS) {
            resolveMalEpisode(parentMetaId, season, episode)
        } ?: return null
        val (malId, animeEpisode) = resolved
        val kinds = withTimeoutOrNull(LOOKUP_TIMEOUT_MS) {
            fetchJikanKinds(malId, animeEpisode)
        } ?: return null
        // fetchJikanKinds returns null only on failure; a completed answer
        // (including "neither filler nor recap") is cached for the session.
        cache[cacheKey] = kinds
        return kinds
    }

    private suspend fun resolveMalEpisode(
        parentMetaId: String,
        season: Int,
        episode: Int,
    ): Pair<String, Int>? {
        val id = parentMetaId.trim()
        return when {
            id.startsWith("mal:") -> {
                val malId = id.removePrefix("mal:").substringBefore(':')
                    .takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return null
                malId to episode
            }
            id.startsWith("kitsu:") -> {
                val kitsuId = id.removePrefix("kitsu:").substringBefore(':')
                    .takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return null
                val malId = SkipIntroApi.resolveKitsuToMal(kitsuId).value?.myanimelist?.toString()
                    ?: return null
                malId to episode
            }
            id.startsWith("anilist:") -> {
                val anilistId = id.removePrefix("anilist:").substringBefore(':')
                    .takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return null
                val malId = SimklIdResolver.resolveIdsOutcome("anilist", anilistId)
                    .value?.mal ?: return null
                malId to episode
            }
            id.startsWith("tt") -> {
                val imdbId = id.substringBefore(':')
                val ids = SimklIdResolver.resolveIdsForImdbEpisodeOutcome(imdbId, season, episode)
                    .value ?: return null
                val malId = ids.mal ?: return null
                val animeEpisode = SimklIdResolver.getEpisodeMappingOutcome(ids.simklId, ids.type)
                    .value.orEmpty()
                    .firstOrNull { it.tvdbSeason == season && it.tvdbEpisode == episode }
                    ?.animeEpisode ?: episode
                malId to animeEpisode
            }
            else -> null
        }
    }

    /** Null = lookup failed (unknown); empty set = answered, neither kind. */
    private suspend fun fetchJikanKinds(malId: String, episode: Int): Set<SkipEpisodeKind>? {
        return try {
            val response = httpRequestRaw(
                method = "GET",
                url = "${JIKAN_BASE}anime/$malId/episodes/$episode",
                headers = mapOf("Accept" to "application/json"),
                body = "",
            )
            when (response.status) {
                200 -> parseJikanEpisodeKinds(response.body)
                // Jikan 404: no such episode entry — a completed "no data".
                404 -> emptySet()
                else -> {
                    InAppLogger.debug(
                        "Player/EpisodeKind",
                        "Jikan status=${response.status} mal=$malId e=$episode",
                    )
                    null
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            InAppLogger.debug(
                "Player/EpisodeKind",
                "Jikan failed mal=$malId e=$episode error=${InAppLogger.throwableSummary(error)}",
            )
            null
        }
    }
}
