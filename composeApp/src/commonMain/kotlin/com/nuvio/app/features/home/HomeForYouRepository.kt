package com.nuvio.app.features.home

import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.tmdb.TmdbService
import com.nuvio.app.features.tmdb.TmdbSettings
import com.nuvio.app.features.tmdb.buildTmdbUrl
import com.nuvio.app.features.tmdb.normalizeTmdbLanguage
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Fileiras "Para você" da home, enxutas: até duas fileiras de recomendações
 * do TMDB a partir dos títulos recentes do perfil ("Porque você assistiu X").
 *
 * Regra de chave: só a chave pessoal do usuário ([TmdbSettings.apiKey]).
 * Nunca a chave do build nem [com.nuvio.app.features.tmdb.TmdbSettingsRepository.effectiveApiKey]:
 * sem chave pessoal, sem fileira e sem nenhuma chamada. O aviso de primeira
 * vez da chave já existe (TmdbKeyNoticeHost) e não é duplicado aqui.
 */
internal data class HomeForYouSeed(
    val id: String,
    /** "movie" ou "series", como o resto da home usa. */
    val type: String,
    val name: String,
    val lastActivityEpochMs: Long,
)

internal data class HomeForYouRow(
    val seed: HomeForYouSeed,
    val items: List<MetaPreview>,
)

/** Gate único das fileiras: ligado, modulo ligado e chave pessoal presente. */
internal fun homeForYouEnabled(settings: TmdbSettings): Boolean =
    settings.enabled && settings.useForYouRows && settings.apiKey.isNotBlank()

/**
 * Sementes do perfil: assistidos + progresso, agrupados por título (episódio
 * assistido conta p/ a série), só ids que o TMDB resolve (tmdb:/tt/digitos) e
 * com nome p/ o título da fileira. Mais recente primeiro.
 */
internal fun homeForYouSeeds(
    watched: List<WatchedItem>,
    progress: List<WatchProgressEntry>,
): List<HomeForYouSeed> {
    val byKey = linkedMapOf<String, HomeForYouSeed>()
    fun offer(id: String, type: String, name: String, epochMs: Long) {
        val normalizedType = normalizeForYouType(type) ?: return
        val normalizedId = id.trim()
        val normalizedName = name.trim()
        if (normalizedName.isBlank() || !isTmdbResolvableId(normalizedId)) return
        val key = "$normalizedType:$normalizedId"
        val current = byKey[key]
        if (current == null || epochMs > current.lastActivityEpochMs) {
            byKey[key] = HomeForYouSeed(
                id = normalizedId,
                type = normalizedType,
                name = normalizedName,
                lastActivityEpochMs = epochMs,
            )
        }
    }
    watched.forEach { item -> offer(item.id, item.type, item.name, item.markedAtEpochMs) }
    progress.forEach { entry ->
        offer(entry.parentMetaId, entry.parentMetaType, entry.title, entry.lastUpdatedEpochMs)
    }
    return byKey.values.sortedByDescending(HomeForYouSeed::lastActivityEpochMs)
}

private fun normalizeForYouType(type: String): String? =
    when (type.trim().lowercase()) {
        "movie", "film" -> "movie"
        "series", "tv", "show", "tvshow" -> "series"
        else -> null
    }

private fun isTmdbResolvableId(id: String): Boolean {
    val raw = id.removePrefix("tmdb:").substringBefore(':').substringBefore('/').trim()
    return raw.isNotBlank() &&
        (raw.all(Char::isDigit) || (raw.startsWith("tt", ignoreCase = true) && raw.drop(2).all(Char::isDigit)))
}

/**
 * Ordem de tentativa das sementes: a mais recente, depois a mais recente do
 * outro tipo (uma fileira de filme e uma de série quando houver), depois o
 * resto por recência. Puro p/ teste.
 */
internal fun orderHomeForYouSeeds(seeds: List<HomeForYouSeed>): List<HomeForYouSeed> {
    if (seeds.size <= 1) return seeds
    val first = seeds.first()
    val otherType = seeds.firstOrNull { it.type != first.type }
    return buildList {
        add(first)
        if (otherType != null) add(otherType)
        seeds.forEach { seed -> if (seed !in this) add(seed) }
    }
}

/**
 * Mapeia recomendações p/ cartoes da home, fora o que o perfil já viu/está
 * vendo (ids em forma tmdb:), sem repetir entre fileiras e com teto igual ao
 * da prévia de catálogo. Puro p/ teste.
 */
internal fun mapHomeForYouItems(
    results: List<HomeForYouRecommendation>,
    seedMediaType: String,
    seedTmdbId: Int,
    excludedIds: Set<String>,
    alreadyShownKeys: Set<String>,
): List<MetaPreview> {
    val seen = alreadyShownKeys.toMutableSet()
    return results.asSequence()
        .filter { it.id > 0 && it.id != seedTmdbId }
        .filter { "tmdb:${it.id}" !in excludedIds && it.id.toString() !in excludedIds }
        .mapNotNull { recommendation ->
            val type = when (recommendation.mediaType?.trim()?.lowercase()) {
                "tv" -> "series"
                "movie" -> "movie"
                else -> if (seedMediaType == "tv") "series" else "movie"
            }
            val title = recommendation.title?.trim()?.takeIf(String::isNotBlank)
                ?: recommendation.name?.trim()?.takeIf(String::isNotBlank)
                ?: recommendation.originalTitle?.trim()?.takeIf(String::isNotBlank)
                ?: recommendation.originalName?.trim()?.takeIf(String::isNotBlank)
                ?: return@mapNotNull null
            val item = MetaPreview(
                id = "tmdb:${recommendation.id}",
                type = type,
                name = title,
                poster = forYouImageUrl(recommendation.posterPath, "w500")
                    ?: forYouImageUrl(recommendation.backdropPath, "w780"),
                banner = forYouImageUrl(recommendation.backdropPath, "w1280"),
                posterShape = PosterShape.Poster,
                description = recommendation.overview?.trim()?.takeIf(String::isNotBlank),
                releaseInfo = (recommendation.releaseDate ?: recommendation.firstAirDate)
                    ?.take(4)?.takeIf { year -> year.length == 4 && year.all(Char::isDigit) },
                rawReleaseDate = recommendation.releaseDate ?: recommendation.firstAirDate,
            )
            item.takeIf { seen.add(it.stableKey()) }
        }
        .take(HomeForYouMaxItemsPerRow)
        .toList()
}

private fun forYouImageUrl(path: String?, size: String): String? {
    val normalized = path?.trim()?.takeIf(String::isNotBlank) ?: return null
    return "https://image.tmdb.org/t/p/$size/${normalized.removePrefix("/")}"
}

internal const val HomeForYouMaxRows = 2
internal const val HomeForYouMaxItemsPerRow = 18
internal const val HomeForYouMinItemsPerRow = 4
private const val HomeForYouMaxSeedAttempts = 6

@Serializable
internal data class HomeForYouRecommendationResponse(
    val results: List<HomeForYouRecommendation> = emptyList(),
)

@Serializable
internal data class HomeForYouRecommendation(
    val id: Int,
    val title: String? = null,
    val name: String? = null,
    @SerialName("original_title") val originalTitle: String? = null,
    @SerialName("original_name") val originalName: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
    @SerialName("backdrop_path") val backdropPath: String? = null,
    val overview: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    @SerialName("media_type") val mediaType: String? = null,
)

internal object HomeForYouRepository {
    private val json = Json { ignoreUnknownKeys = true }

    // Cache de uma entrada só (perfil + sementes + excluídos + idioma +
    // hash da chave): voltar p/ home não repete chamada, trocar de perfil
    // ou de chave não vaza fileira do outro. A chave em si nunca é guardada.
    private var cachedKey: String? = null
    private var cachedRows: List<HomeForYouRow> = emptyList()

    suspend fun load(
        profileId: Int,
        settings: TmdbSettings,
        seeds: List<HomeForYouSeed>,
        excludedIds: Set<String>,
    ): List<HomeForYouRow> {
        if (!homeForYouEnabled(settings) || seeds.isEmpty()) return emptyList()
        val candidates = orderHomeForYouSeeds(seeds).take(HomeForYouMaxSeedAttempts)
        val language = normalizeTmdbLanguage(settings.language)
        val cacheKey = buildString {
            append(profileId).append('|').append(language).append('|')
            append(settings.apiKey.hashCode()).append('|')
            append(excludedIds.hashCode()).append('|')
            candidates.forEach { append(it.type).append(':').append(it.id).append(',') }
        }
        if (cacheKey == cachedKey) return cachedRows

        val rows = mutableListOf<HomeForYouRow>()
        val shownKeys = mutableSetOf<String>()
        var anyFetchSucceeded = false
        for (seed in candidates) {
            if (rows.size >= HomeForYouMaxRows) break
            val mediaType = if (seed.type == "series") "tv" else "movie"
            // Com chave pessoal presente, ensureTmdbId usa exatamente ela
            // (o fallback do build só entra com a pessoal em branco, e o
            // gate acima já barrou esse caso).
            val tmdbId = TmdbService.ensureTmdbId(seed.id, mediaType)?.toIntOrNull() ?: continue
            val response = fetchRecommendations(
                mediaType = mediaType,
                tmdbId = tmdbId,
                language = language,
                apiKey = settings.apiKey,
            ) ?: continue
            anyFetchSucceeded = true
            val items = mapHomeForYouItems(
                results = response.results,
                seedMediaType = mediaType,
                seedTmdbId = tmdbId,
                excludedIds = excludedIds,
                alreadyShownKeys = shownKeys,
            )
            if (items.size < HomeForYouMinItemsPerRow) continue
            shownKeys += items.map(MetaPreview::stableKey)
            rows += HomeForYouRow(seed = seed, items = items)
        }
        // Falha de rede não vira cache vazio grudado na sessão.
        if (anyFetchSucceeded) {
            cachedKey = cacheKey
            cachedRows = rows
        }
        return rows
    }

    private suspend fun fetchRecommendations(
        mediaType: String,
        tmdbId: Int,
        language: String,
        apiKey: String,
    ): HomeForYouRecommendationResponse? {
        if (apiKey.isBlank()) return null
        val url = buildTmdbUrl(
            endpoint = "$mediaType/$tmdbId/recommendations",
            apiKey = apiKey,
            query = mapOf("language" to language, "page" to "1"),
        )
        return runCatching {
            json.decodeFromString<HomeForYouRecommendationResponse>(httpGetText(url))
        }.getOrNull()
    }
}
