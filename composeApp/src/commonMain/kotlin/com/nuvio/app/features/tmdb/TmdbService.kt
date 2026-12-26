package com.nuvio.app.features.tmdb

import co.touchlab.kermit.Logger
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.watched.WatchedClock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.concurrent.Volatile

object TmdbService {
    private val log = Logger.withTag("TmdbService")
    private val json = Json { ignoreUnknownKeys = true }
    private val imdbToTmdbCache = linkedMapOf<String, String>()
    private val tmdbToImdbCache = linkedMapOf<String, String>()
    private val cacheMutex = Mutex()

    /** Lock-free copy of [tmdbToImdbCache] for callers that cannot suspend. */
    @Volatile
    private var tmdbToImdbSnapshot: Map<String, String> = emptyMap()
    private const val MaxSavedImdbIds = 2000
    private var savedImdbIdsLoaded = false

    suspend fun ensureTmdbId(videoId: String, mediaType: String, fallbackImdbId: String? = null): String? {
        val apiKey = TmdbSettingsRepository.effectiveApiKey()

        val normalized = videoId
            .removePrefix("tmdb:")
            .removePrefix("movie:")
            .removePrefix("series:")
            .substringBefore(':')
            .substringBefore('/')
            .trim()

        if (normalized.isBlank()) return null
        if (normalized.all(Char::isDigit)) {
            InAppLogger.debug("Metadata/TMDB", "ensureTmdbId alreadyTmdb id=$normalized type=$mediaType")
            return normalized
        }
        if (normalized.startsWith("tt", ignoreCase = true)) {
            InAppLogger.debug("Metadata/TMDB", "ensureTmdbId imdb=$normalized type=$mediaType")
            return imdbToTmdb(imdbId = normalized, mediaType = mediaType, apiKey = apiKey)
        }

        val normalizedFallback = fallbackImdbId
            ?.trim()
            ?.substringBefore(':')
            ?.takeIf { it.startsWith("tt", ignoreCase = true) }
        if (normalizedFallback != null) {
            InAppLogger.debug("Metadata/TMDB", "ensureTmdbId fallbackImdb=$normalizedFallback type=$mediaType")
            return imdbToTmdb(imdbId = normalizedFallback, mediaType = mediaType, apiKey = apiKey)
        }

        return null
    }

    suspend fun tmdbToImdb(tmdbId: Int, mediaType: String): String? {
        val apiKey = TmdbSettingsRepository.effectiveApiKey()

        val cacheKey = "$tmdbId:${normalizeMediaType(mediaType)}"
        cacheMutex.withLock {
            loadSavedImdbIds()
            tmdbToImdbCache[cacheKey]?.let { cached ->
                if (cached.startsWith("tt")) {
                    InAppLogger.debug("Metadata/TMDB", "cache hit tmdbToImdb key=$cacheKey")
                    return cached
                }
                if (isFreshNegativeImdbId(cached, WatchedClock.nowEpochMs())) {
                    InAppLogger.debug("Metadata/TMDB", "cache hit tmdbToImdb negative key=$cacheKey")
                    return null
                }
            }
        }

        val endpoint = when (normalizeMediaType(mediaType)) {
            "tv" -> "tv/$tmdbId/external_ids"
            else -> "movie/$tmdbId/external_ids"
        }
        // A failed request (offline, bad key, rate limit) says nothing about the
        // title, so only a successful response without an IMDb id is cached as
        // a negative; otherwise every tap on such a title refetched external_ids.
        val body = fetch<TmdbExternalIdsResponse>(endpoint = endpoint, apiKey = apiKey) ?: return null
        val imdbId = body.imdbId?.trim()?.takeIf(String::isNotBlank)
        if (imdbId == null) {
            cacheMutex.withLock {
                tmdbToImdbCache[cacheKey] = negativeImdbIdValue(WatchedClock.nowEpochMs())
                tmdbToImdbSnapshot = tmdbToImdbCache.toMap()
                saveImdbIds()
            }
            InAppLogger.debug("Metadata/TMDB", "tmdbToImdb no imdb id tmdbId=$tmdbId type=${normalizeMediaType(mediaType)}")
            return null
        }

        cacheMutex.withLock {
            tmdbToImdbCache[cacheKey] = imdbId
            imdbToTmdbCache["$imdbId:${normalizeMediaType(mediaType)}"] = tmdbId.toString()
            tmdbToImdbSnapshot = tmdbToImdbCache.toMap()
            saveImdbIds()
        }
        InAppLogger.info("Metadata/TMDB", "tmdbToImdb tmdbId=$tmdbId type=${normalizeMediaType(mediaType)} imdb=$imdbId")
        return imdbId
    }

    /**
     * The cached TMDB -> IMDb mapping, for callers that cannot suspend. Loads the ids saved on
     * earlier launches on first use when the cache lock is free; a contended lock just answers
     * from the snapshot instead of blocking a UI or search path.
     */
    fun cachedTmdbToImdb(tmdbId: Int, mediaType: String): String? {
        val cacheKey = "$tmdbId:${normalizeMediaType(mediaType)}"
        tmdbToImdbSnapshot[cacheKey]?.takeIf { it.startsWith("tt") }?.let { return it }
        if (cacheMutex.tryLock()) {
            try {
                loadSavedImdbIds()
                tmdbToImdbSnapshot = tmdbToImdbCache.toMap()
            } finally {
                cacheMutex.unlock()
            }
        }
        return tmdbToImdbSnapshot[cacheKey]?.takeIf { it.startsWith("tt") }
    }

    /**
     * Records a TMDB -> IMDb mapping learned without an external_ids request
     * (e.g. the addon meta for a tmdb: route already carried the IMDb id), so
     * the next tap on the title resolves from the persistent cache.
     */
    suspend fun rememberTmdbImdbMapping(tmdbId: Int, mediaType: String, imdbId: String) {
        val normalizedImdbId = imdbId.trim().substringBefore(':')
        if (tmdbId <= 0 || !normalizedImdbId.startsWith("tt", ignoreCase = true)) return
        val normalizedType = normalizeMediaType(mediaType)
        cacheMutex.withLock {
            loadSavedImdbIds()
            if (tmdbToImdbCache["$tmdbId:$normalizedType"] == normalizedImdbId) return
            tmdbToImdbCache["$tmdbId:$normalizedType"] = normalizedImdbId
            imdbToTmdbCache["$normalizedImdbId:$normalizedType"] = tmdbId.toString()
            tmdbToImdbSnapshot = tmdbToImdbCache.toMap()
            saveImdbIds()
        }
    }

    /** Called with [cacheMutex] held: fills the in-memory cache with the ids saved on earlier launches. */
    private fun loadSavedImdbIds() {
        if (savedImdbIdsLoaded) return
        savedImdbIdsLoaded = true
        parseImdbIdCache(TmdbSettingsStorage.loadImdbIdCache()).forEach { (key, imdbId) ->
            if (key !in tmdbToImdbCache) {
                tmdbToImdbCache[key] = imdbId
            }
        }
    }

    /** Called with [cacheMutex] held: keeps the newest ids for the next launch. */
    private fun saveImdbIds() {
        TmdbSettingsStorage.saveImdbIdCache(
            formatImdbIdCache(tmdbToImdbCache.entries.toList().takeLast(MaxSavedImdbIds)),
        )
    }

    private suspend fun imdbToTmdb(imdbId: String, mediaType: String, apiKey: String): String? {
        val normalizedType = normalizeMediaType(mediaType)
        val cacheKey = "$imdbId:$normalizedType"
        cacheMutex.withLock {
            loadSavedImdbIds()
            imdbToTmdbCache[cacheKey]?.let {
                InAppLogger.debug("Metadata/TMDB", "cache hit imdbToTmdb key=$cacheKey")
                return it
            }
            // Mappings saved by tmdbToImdb answer the reverse direction too,
            // without another find/ request after a relaunch.
            tmdbToImdbCache.entries.firstOrNull { (key, value) ->
                value == imdbId && key.endsWith(":$normalizedType")
            }?.let { (key, _) ->
                val tmdbId = key.substringBefore(':')
                imdbToTmdbCache[cacheKey] = tmdbId
                InAppLogger.debug("Metadata/TMDB", "cache hit imdbToTmdb reversed key=$cacheKey")
                return tmdbId
            }
        }

        val body = fetch<TmdbFindResponse>(
            endpoint = "find/$imdbId",
            apiKey = apiKey,
            query = mapOf("external_source" to "imdb_id"),
        ) ?: return null

        val resultId = when (normalizedType) {
            "movie" -> body.movieResults.firstOrNull()?.id
            "tv" -> body.tvResults.firstOrNull()?.id
            else -> body.movieResults.firstOrNull()?.id ?: body.tvResults.firstOrNull()?.id
        }?.takeIf { it > 0 }?.toString()

        if (resultId != null) {
            cacheMutex.withLock {
                imdbToTmdbCache[cacheKey] = resultId
                tmdbToImdbCache["$resultId:$normalizedType"] = imdbId
                tmdbToImdbSnapshot = tmdbToImdbCache.toMap()
                saveImdbIds()
            }
            InAppLogger.info("Metadata/TMDB", "imdbToTmdb imdb=$imdbId type=$normalizedType tmdb=$resultId")
        } else {
            log.d { "No TMDB ID found for $imdbId ($normalizedType)" }
            InAppLogger.debug("Metadata/TMDB", "no mapping imdb=$imdbId type=$normalizedType")
        }

        return resultId
    }

    private suspend inline fun <reified T> fetch(
        endpoint: String,
        apiKey: String,
        query: Map<String, String> = emptyMap(),
    ): T? {
        val url = buildTmdbUrl(endpoint = endpoint, apiKey = apiKey, query = query)
        InAppLogger.info("Metadata/TMDB", "GET endpoint=$endpoint url=${InAppLogger.redactUrl(url)}")
        return runCatching {
            val payload = httpGetText(url)
            InAppLogger.info("Metadata/TMDB", "GET endpoint=$endpoint ok chars=${payload.length}")
            json.decodeFromString<T>(payload)
        }.onFailure { error ->
            log.w { "TMDB request failed for $endpoint: ${error.message}" }
            InAppLogger.warn("Metadata/TMDB", "GET endpoint=$endpoint failed: ${InAppLogger.throwableSummary(error)}")
        }.getOrNull()
    }

    internal fun normalizeMediaType(mediaType: String): String =
        when (mediaType.trim().lowercase()) {
            "movie", "film" -> "movie"
            "tv", "series", "show", "tvshow" -> "tv"
            else -> mediaType.trim().lowercase()
        }
}

/**
 * Persistent TMDB -> IMDb cache format: one `tmdbId:type=imdbId` line per
 * title. A title TMDB has no IMDb id for is stored as `-<epochMs>` (the day
 * that was learned) and trusted for [NegativeImdbIdTtlMs]; an IMDb id can be
 * added on TMDB later, so a negative must not stick forever. The mapping is
 * the same for every profile, so the storage key is deliberately not
 * profile-scoped (the API key that fills it stays the user's, per profile).
 */
internal const val NegativeImdbIdTtlMs = 7L * 24 * 60 * 60 * 1000

internal fun negativeImdbIdValue(nowEpochMs: Long): String = "-$nowEpochMs"

internal fun isFreshNegativeImdbId(value: String, nowEpochMs: Long): Boolean {
    val learnedAt = value.removePrefix("-").toLongOrNull() ?: return false
    return value.startsWith("-") && nowEpochMs - learnedAt in 0 until NegativeImdbIdTtlMs
}

internal fun parseImdbIdCache(raw: String?): Map<String, String> =
    raw?.lineSequence()
        ?.mapNotNull { line ->
            val key = line.substringBefore('=', "")
            val value = line.substringAfter('=', "")
            val isPositive = value.startsWith("tt")
            val isNegative = value.startsWith("-") && value.drop(1).toLongOrNull() != null
            if (key.isNotEmpty() && (isPositive || isNegative)) key to value else null
        }
        ?.toMap()
        .orEmpty()

internal fun formatImdbIdCache(entries: List<Map.Entry<String, String>>): String =
    entries.joinToString("\n") { "${it.key}=${it.value}" }

internal fun buildTmdbUrl(
    endpoint: String,
    apiKey: String,
    query: Map<String, String> = emptyMap(),
): String {
    val params = linkedMapOf("api_key" to apiKey)
    query.forEach { (key, value) ->
        if (value.isNotBlank()) {
            params[key] = value
        }
    }
    return buildString {
        append("https://api.themoviedb.org/3/")
        append(endpoint.removePrefix("/"))
        if (params.isNotEmpty()) {
            append("?")
            append(params.entries.joinToString("&") { (key, value) -> "$key=$value" })
        }
    }
}

@Serializable
private data class TmdbFindResponse(
    @SerialName("movie_results") val movieResults: List<TmdbExternalResult> = emptyList(),
    @SerialName("tv_results") val tvResults: List<TmdbExternalResult> = emptyList(),
)

@Serializable
private data class TmdbExternalResult(
    val id: Int,
)

@Serializable
private data class TmdbExternalIdsResponse(
    @SerialName("imdb_id") val imdbId: String? = null,
)
