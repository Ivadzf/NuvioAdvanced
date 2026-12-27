package com.nuvio.app.features.player.skip

import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.addons.httpPostJsonWithHeaders
import com.nuvio.app.features.addons.httpRequestRaw
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json

/**
 * Outcome of one skip-intro request. [completed] is false when the request itself failed
 * (network error, timeout handled by the caller, unexpected HTTP status, undecodable body),
 * so callers must not cache the result as a real "no segments" answer (#3162). A completed
 * lookup may still carry a null [value]: the service answered and has nothing for this title.
 */
internal data class SkipLookup<out T>(val value: T?, val completed: Boolean)

/** AniSkip answers 404 for an episode with no skip times: that is a completed lookup. */
internal fun aniSkipStatusCompleted(status: Int): Boolean = status == 200 || status == 404

internal object SkipIntroApi {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private const val ANISKIP_BASE = "https://api.aniskip.com/v2/"
    private const val ARM_BASE = "https://arm.haglund.dev/api/v2/"
    private const val ANIMESKIP_BASE = "https://api.anime-skip.com/"

    // --- IntroDb ---

    suspend fun getIntroDbMovieSegments(imdbId: String): SkipLookup<IntroDbSegmentsResponse> {
        val baseUrl = IntroDbConfig.URL.trimEnd('/')
        if (baseUrl.isBlank()) return SkipLookup(null, completed = true)
        return completedLookup {
            val text = httpGetText(introDbMovieSegmentsUrl(baseUrl, imdbId))
            json.decodeFromString<IntroDbSegmentsResponse>(text)
        }
    }

    suspend fun getIntroDbSegments(
        imdbId: String,
        season: Int,
        episode: Int,
    ): SkipLookup<IntroDbSegmentsResponse> {
        val baseUrl = IntroDbConfig.URL.trimEnd('/')
        if (baseUrl.isBlank()) return SkipLookup(null, completed = true)
        val url = "$baseUrl/segments?imdb_id=$imdbId&season=$season&episode=$episode"
        return completedLookup {
            val text = httpGetText(url)
            json.decodeFromString<IntroDbSegmentsResponse>(text)
        }
    }

    suspend fun submitIntro(
        apiKey: String,
        request: SubmitIntroRequest,
    ): Boolean {
        val baseUrl = IntroDbConfig.URL.trimEnd('/')
        if (baseUrl.isBlank() || apiKey.isBlank()) return false
        val url = "$baseUrl/submit"
        val body = json.encodeToString(SubmitIntroRequest.serializer(), request)
        val headers = mapOf(
            "Authorization" to "Bearer $apiKey",
            "Content-Type" to "application/json"
        )
        return try {
            val response = com.nuvio.app.features.addons.httpRequestRaw(
                method = "POST",
                url = url,
                headers = headers,
                body = body
            )
            response.status == 200 || response.status == 201
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            false
        }
    }

    suspend fun verifyIntroDbApiKey(apiKey: String): Boolean {
        val baseUrl = IntroDbConfig.URL.trimEnd('/')
        if (baseUrl.isBlank() || apiKey.isBlank()) return false
        val url = "$baseUrl/submit"
        val headers = mapOf(
            "Authorization" to "Bearer $apiKey",
            "Content-Type" to "application/json"
        )
        return try {
            val response = com.nuvio.app.features.addons.httpRequestRaw(
                method = "POST",
                url = url,
                headers = headers,
                body = "{}"
            )
            
            // 400 means Auth passed but payload was empty/invalid -> Key is Valid
            if (response.status == 400) return true
            
            // 200/201 would also mean valid (though unexpected with empty body)
            if (response.status == 200 || response.status == 201) return true
            
            // Explicitly handle auth failures
            if (response.status == 401 || response.status == 403) return false
            
            false
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            false
        }
    }

    // --- AniSkip ---

    suspend fun getAniSkipTimes(
        malId: String,
        episode: Int,
    ): SkipLookup<AniSkipResponse> {
        val types = "types=op&types=ed&types=recap&types=mixed-op&types=mixed-ed"
        val url = "${ANISKIP_BASE}skip-times/$malId/$episode?$types&episodeLength=0"
        // Raw request: httpGetText throws on 404, which would look like a network failure.
        // AniSkip uses 404 for "no skip times for this episode", a completed lookup.
        return try {
            val response = httpRequestRaw(
                method = "GET",
                url = url,
                headers = mapOf("Accept" to "application/json"),
                body = "",
            )
            when {
                response.status == 404 -> SkipLookup(null, completed = true)
                aniSkipStatusCompleted(response.status) ->
                    SkipLookup(json.decodeFromString<AniSkipResponse>(response.body), completed = true)
                else -> SkipLookup(null, completed = false)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            SkipLookup(null, completed = false)
        }
    }

    // --- ARM API (ID resolution) ---

    suspend fun resolveImdbToAll(imdbId: String): SkipLookup<List<ArmEntry>> {
        val url = "${ARM_BASE}imdb?id=$imdbId&include=myanimelist,anilist,kitsu"
        return completedLookup {
            val text = httpGetText(url)
            json.decodeFromString<List<ArmEntry>>(text)
        }
    }

    suspend fun resolveMalToImdb(malId: String): SkipLookup<ArmEntry> {
        val url = "${ARM_BASE}ids?source=myanimelist&id=$malId&include=imdb"
        return completedLookup {
            val text = httpGetText(url)
            json.decodeFromString<ArmEntry>(text)
        }
    }

    suspend fun resolveMalToAnilist(malId: String): SkipLookup<ArmEntry> {
        val url = "${ARM_BASE}ids?source=myanimelist&id=$malId&include=anilist"
        return completedLookup {
            val text = httpGetText(url)
            json.decodeFromString<ArmEntry>(text)
        }
    }

    suspend fun resolveKitsuToMal(kitsuId: String): SkipLookup<ArmEntry> {
        val url = "${ARM_BASE}ids?source=kitsu&id=$kitsuId&include=myanimelist"
        return completedLookup {
            val text = httpGetText(url)
            json.decodeFromString<ArmEntry>(text)
        }
    }

    suspend fun resolveKitsuToAnilist(kitsuId: String): SkipLookup<ArmEntry> {
        val url = "${ARM_BASE}ids?source=kitsu&id=$kitsuId&include=anilist"
        return completedLookup {
            val text = httpGetText(url)
            json.decodeFromString<ArmEntry>(text)
        }
    }

    suspend fun resolveKitsuToImdb(kitsuId: String): SkipLookup<ArmEntry> {
        val url = "${ARM_BASE}ids?source=kitsu&id=$kitsuId&include=imdb"
        return completedLookup {
            val text = httpGetText(url)
            json.decodeFromString<ArmEntry>(text)
        }
    }

    // --- Anime-Skip GraphQL ---

    suspend fun queryAnimeSkip(clientId: String, graphqlQuery: String): SkipLookup<AnimeSkipGraphqlResponse> {
        val body = json.encodeToString(
            kotlinx.serialization.json.JsonObject.serializer(),
            kotlinx.serialization.json.buildJsonObject {
                put("query", kotlinx.serialization.json.JsonPrimitive(graphqlQuery))
            }
        )
        val headers = mapOf(
            "X-Client-ID" to clientId,
            "Content-Type" to "application/json",
        )
        return completedLookup {
            val text = httpPostJsonWithHeaders(ANIMESKIP_BASE + "graphql", body, headers)
            json.decodeFromString<AnimeSkipGraphqlResponse>(text)
        }
    }

    private suspend fun <T> completedLookup(block: suspend () -> T): SkipLookup<T> =
        try {
            SkipLookup(block(), completed = true)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            SkipLookup(null, completed = false)
        }
}

internal fun introDbMovieSegmentsUrl(baseUrl: String, imdbId: String): String =
    "${baseUrl.trimEnd('/')}/segments?imdb_id=$imdbId&is_movie=true"
