package com.nuvio.app.features.discover

import com.nuvio.app.core.time.isoEpochDay
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.privatehome.PrivateHomeRepository
import com.nuvio.app.features.privatehome.privateKeys
import com.nuvio.app.features.tmdb.TmdbService
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import com.nuvio.app.features.tmdb.buildTmdbUrl
import com.nuvio.app.features.tmdb.normalizeTmdbLanguage
import com.nuvio.app.features.watched.WatchedClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.random.Random

sealed interface DiscoverResult {
    data class Page(val items: List<MetaPreview>, val totalPages: Int) : DiscoverResult
    data object NeedsKey : DiscoverResult
    data object Failed : DiscoverResult
}

data class FavoriteMovieRelease(
    val item: LibraryItem,
    val releaseDateIso: String,
)

sealed interface FavoriteReleasesResult {
    data class Loaded(val releases: List<FavoriteMovieRelease>) : FavoriteReleasesResult
    data object NeedsKey : FavoriteReleasesResult
    data object Failed : FavoriteReleasesResult
}

/**
 * TMDB Discover/FlickPick + lançamentos de filmes favoritos.
 *
 * Chave e idioma vêm das configurações TMDB do perfil atual
 * (TmdbSettingsRepository, defaults existentes); sem chave do usuário
 * nada é buscado e a UI mostra o aviso p/ configurar.
 */
object TmdbDiscoverRepository {
    private val json = Json { ignoreUnknownKeys = true }
    private val genreCache = mutableMapOf<String, List<TmdbGenre>>()
    private var releasesCacheKey: String? = null
    private var releasesCache: List<FavoriteMovieRelease> = emptyList()
    private var releasesCacheAtMs: Long = 0L

    private fun apiKey(): String = TmdbSettingsRepository.effectiveApiKey()

    private fun language(): String =
        normalizeTmdbLanguage(TmdbSettingsRepository.snapshot().language)

    suspend fun genres(mediaType: DiscoverMediaType): List<TmdbGenre> {
        val key = apiKey()
        if (key.isBlank()) return emptyList()
        val lang = language()
        val cacheKey = "${mediaType.tmdbValue}:$lang"
        genreCache[cacheKey]?.let { return it }
        val body = fetch<TmdbGenreListResponse>(
            endpoint = "genre/${mediaType.tmdbValue}/list",
            apiKey = key,
            query = mapOf("language" to lang),
        ) ?: return emptyList()
        val genres = body.genres
            .filter { it.id > 0 && it.name.isNotBlank() }
            .map { TmdbGenre(id = it.id, name = it.name) }
            .sortedBy { it.name.lowercase() }
        if (genres.isNotEmpty()) genreCache[cacheKey] = genres
        return genres
    }

    suspend fun discover(filters: DiscoverFilters, page: Int): DiscoverResult {
        val key = apiKey()
        if (key.isBlank()) return DiscoverResult.NeedsKey
        val body = fetch<TmdbDiscoverPageResponse>(
            endpoint = "discover/${filters.mediaType.tmdbValue}",
            apiKey = key,
            query = tmdbDiscoverQuery(filters, language(), page),
        ) ?: return DiscoverResult.Failed
        return DiscoverResult.Page(
            items = body.results.mapNotNull { it.toMetaPreview(filters.mediaType) },
            totalPages = body.totalPages.coerceAtLeast(1),
        )
    }

    /**
     * Sorteio guiado: primeira página só p/ saber quantas existem, depois
     * página e título aleatórios dentro dos filtros, sem repetir os já
     * sorteados na sessão enquanto houver título novo na página.
     */
    suspend fun flickPick(
        filters: DiscoverFilters,
        seenKeys: Set<String>,
        random: Random = Random.Default,
    ): DiscoverResult {
        val first = discover(filters, page = 1)
        if (first !is DiscoverResult.Page) return first
        if (first.items.isEmpty()) return first
        val page = flickPickPage(first.totalPages, random)
        val pool = if (page == 1) {
            first
        } else {
            when (val drawn = discover(filters, page)) {
                is DiscoverResult.Page -> if (drawn.items.isEmpty()) first else drawn
                else -> first
            }
        }
        val picked = flickPickItem(pool.items, seenKeys, { "${it.type}:${it.id}" }, random)
            ?: return DiscoverResult.Page(items = emptyList(), totalPages = pool.totalPages)
        return DiscoverResult.Page(items = listOf(picked), totalPages = pool.totalPages)
    }

    /**
     * Agenda de lançamentos dos favoritos: filmes da biblioteca cuja data
     * real de estreia (TMDB) está entre 7 dias atrás e 180 dias à frente.
     * Episódios de séries já vivem no calendário da Biblioteca; aqui entra
     * só o que ele não cobre (filme com releaseInfo só de ano).
     * Candidatos limitados e com concorrência baixa p/ não martelar a API
     * com a chave do usuário.
     */
    suspend fun favoriteMovieReleases(): FavoriteReleasesResult {
        val key = apiKey()
        if (key.isBlank()) return FavoriteReleasesResult.NeedsKey
        LibraryRepository.ensureLoaded()
        val todayIso = isoDateToday()
        val currentYear = todayIso.take(4).toIntOrNull() ?: return FavoriteReleasesResult.Failed
        // Filme do cofre nao entra na agenda fora da home privada.
        val privateState = PrivateHomeRepository.state.value
        val candidates = LibraryRepository.uiState.value.items
            .filterNot { privateState.isPrivate(it.privateKeys()) }
            .filter { it.type.equals("movie", ignoreCase = true) }
            .filter { item ->
                val year = item.releaseInfo?.let { YEAR_PATTERN.find(it)?.value?.toIntOrNull() }
                year == null || year >= currentYear - 1
            }
            .distinctBy { it.id }
            .take(MAX_RELEASE_CANDIDATES)
        val cacheKey = candidates.joinToString(",") { it.id } + "@$todayIso"
        val nowMs = WatchedClock.nowEpochMs()
        if (cacheKey == releasesCacheKey && nowMs - releasesCacheAtMs < RELEASES_CACHE_MS) {
            return FavoriteReleasesResult.Loaded(releasesCache)
        }
        val windowStart = isoDateOffset(todayIso, -7) ?: return FavoriteReleasesResult.Failed
        val windowEnd = isoDateOffset(todayIso, 180) ?: return FavoriteReleasesResult.Failed
        val permits = Semaphore(RELEASE_FETCH_CONCURRENCY)
        val releases = coroutineScope {
            candidates.map { item ->
                async {
                    permits.withPermit {
                        val tmdbId = item.tmdbId?.takeIf { it > 0 }
                            ?: TmdbService.ensureTmdbId(item.id, "movie", item.imdbId)
                                ?.toIntOrNull()
                            ?: return@withPermit null
                        val details = fetch<TmdbMovieDetailsResponse>(
                            endpoint = "movie/$tmdbId",
                            apiKey = key,
                            query = mapOf("language" to language()),
                        ) ?: return@withPermit null
                        val date = details.releaseDate?.takeIf { it.length == 10 }
                            ?: return@withPermit null
                        if (date < windowStart || date > windowEnd) return@withPermit null
                        FavoriteMovieRelease(item = item, releaseDateIso = date)
                    }
                }
            }.awaitAll().filterNotNull()
        }.sortedWith(compareBy<FavoriteMovieRelease> { it.releaseDateIso }.thenBy { it.item.name.lowercase() })
        releasesCacheKey = cacheKey
        releasesCache = releases
        releasesCacheAtMs = nowMs
        return FavoriteReleasesResult.Loaded(releases)
    }

    private fun isoDateToday(): String {
        val epochDay = WatchedClock.nowEpochMs() / DAY_MS
        return com.nuvio.app.core.time.isoDateFromEpochDay(epochDay)
    }

    private fun isoDateOffset(iso: String, days: Long): String? {
        val epochDay = runCatching { isoEpochDay(iso) }.getOrNull() ?: return null
        return com.nuvio.app.core.time.isoDateFromEpochDay(epochDay + days)
    }

    private suspend inline fun <reified T> fetch(
        endpoint: String,
        apiKey: String,
        query: Map<String, String> = emptyMap(),
    ): T? = try {
        val payload = httpGetText(buildTmdbUrl(endpoint = endpoint, apiKey = apiKey, query = query))
        json.decodeFromString<T>(payload)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) {
        null
    }

    private const val DAY_MS = 86_400_000L
    private const val MAX_RELEASE_CANDIDATES = 60
    private const val RELEASE_FETCH_CONCURRENCY = 4
    private const val RELEASES_CACHE_MS = 6L * 60L * 60L * 1000L
    private val YEAR_PATTERN = Regex("\\d{4}")
}

private fun TmdbDiscoverItemResponse.toMetaPreview(mediaType: DiscoverMediaType): MetaPreview? {
    if (id <= 0) return null
    val title = (title ?: name)?.takeIf { it.isNotBlank() } ?: return null
    val date = releaseDate ?: firstAirDate
    return MetaPreview(
        id = "tmdb:$id",
        type = mediaType.previewType,
        name = title,
        poster = tmdbImageUrl(posterPath, "w500") ?: tmdbImageUrl(backdropPath, "w780"),
        banner = tmdbImageUrl(backdropPath, "w780"),
        description = overview?.takeIf { it.isNotBlank() },
        releaseInfo = date?.take(4),
        rawReleaseDate = date,
        popularity = popularity,
        voteCount = voteCount,
        imdbRating = voteAverage?.takeIf { it > 0.0 }?.let { rating ->
            val rounded = (rating * 10).toInt() / 10.0
            rounded.toString()
        },
        language = originalLanguage,
    )
}

private fun tmdbImageUrl(path: String?, size: String): String? {
    val clean = path?.trim()?.takeIf { it.isNotBlank() } ?: return null
    val suffix = if (clean.startsWith("/")) clean else "/$clean"
    return "https://image.tmdb.org/t/p/$size$suffix"
}

@Serializable
private data class TmdbGenreListResponse(
    val genres: List<TmdbGenreResponse> = emptyList(),
)

@Serializable
private data class TmdbGenreResponse(
    val id: Int,
    val name: String = "",
)

@Serializable
private data class TmdbDiscoverPageResponse(
    val results: List<TmdbDiscoverItemResponse> = emptyList(),
    @SerialName("total_pages") val totalPages: Int = 1,
)

@Serializable
private data class TmdbDiscoverItemResponse(
    val id: Int,
    val title: String? = null,
    val name: String? = null,
    val overview: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
    @SerialName("backdrop_path") val backdropPath: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    @SerialName("vote_average") val voteAverage: Double? = null,
    @SerialName("vote_count") val voteCount: Int? = null,
    val popularity: Double? = null,
    @SerialName("original_language") val originalLanguage: String? = null,
)

@Serializable
private data class TmdbMovieDetailsResponse(
    @SerialName("release_date") val releaseDate: String? = null,
)
