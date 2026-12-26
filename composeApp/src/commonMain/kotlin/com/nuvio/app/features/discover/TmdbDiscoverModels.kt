package com.nuvio.app.features.discover

import kotlin.random.Random

/**
 * Descoberta por filtros + FlickPick sobre o TMDB Discover.
 *
 * Complementa o Discover existente da busca (catálogos de addon por
 * tipo/catálogo/gênero): aqui os filtros são os do TMDB (gênero, década,
 * nota mínima, duração, idioma original, ordenação) e a escolha aleatória
 * guiada sorteia uma página e um título dentro dos mesmos filtros.
 * A chave é sempre a do usuário, por perfil (TmdbSettingsRepository);
 * nenhum default novo de chave/idioma é criado aqui.
 */

enum class DiscoverMediaType(val tmdbValue: String, val previewType: String) {
    MOVIE("movie", "movie"),
    TV("tv", "series"),
}

enum class DiscoverSort {
    POPULARITY,
    RATING,
    RECENT,
    ;

    fun tmdbValue(mediaType: DiscoverMediaType): String = when (this) {
        POPULARITY -> "popularity.desc"
        RATING -> "vote_average.desc"
        RECENT -> when (mediaType) {
            DiscoverMediaType.MOVIE -> "primary_release_date.desc"
            DiscoverMediaType.TV -> "first_air_date.desc"
        }
    }
}

/** Década fechada (ex.: 1990 = 1990..1999); null = qualquer ano. */
data class DiscoverFilters(
    val mediaType: DiscoverMediaType = DiscoverMediaType.MOVIE,
    val genreId: Int? = null,
    val decadeStart: Int? = null,
    val minRating: Double = 0.0,
    val maxRuntimeMinutes: Int? = null,
    val originalLanguage: String? = null,
    val sort: DiscoverSort = DiscoverSort.POPULARITY,
)

/** Presets guiados do FlickPick: um toque aplica um conjunto de filtros. */
enum class FlickPickMood {
    ANY,
    HIGHLY_RATED,
    SHORT,
    CLASSIC,
    RECENT,
    BRAZILIAN,
    ;

    fun applyTo(base: DiscoverFilters): DiscoverFilters = when (this) {
        ANY -> base.copy(
            genreId = null,
            decadeStart = null,
            minRating = 0.0,
            maxRuntimeMinutes = null,
            originalLanguage = null,
            sort = DiscoverSort.POPULARITY,
        )
        HIGHLY_RATED -> base.copy(minRating = 7.5, sort = DiscoverSort.RATING)
        SHORT -> base.copy(
            mediaType = DiscoverMediaType.MOVIE,
            maxRuntimeMinutes = 100,
            minRating = maxOf(base.minRating, 6.0),
        )
        CLASSIC -> base.copy(decadeStart = 1980, minRating = maxOf(base.minRating, 7.0))
        RECENT -> base.copy(decadeStart = 2020, sort = DiscoverSort.RECENT)
        BRAZILIAN -> base.copy(originalLanguage = "pt")
    }
}

data class TmdbGenre(
    val id: Int,
    val name: String,
)

/**
 * Parâmetros do `discover/movie|tv`. Valores só com caracteres seguros
 * (números, códigos e ponto), porque buildTmdbUrl não faz URL-encode.
 * Nota mínima exige piso de votos p/ não trazer obscuro com 10.0 de 1 voto.
 */
internal fun tmdbDiscoverQuery(
    filters: DiscoverFilters,
    language: String,
    page: Int,
): Map<String, String> = buildMap {
    put("language", language)
    put("page", page.coerceAtLeast(1).toString())
    put("sort_by", filters.sort.tmdbValue(filters.mediaType))
    put("include_adult", "false")
    filters.genreId?.let { put("with_genres", it.toString()) }
    filters.decadeStart?.let { decade ->
        when (filters.mediaType) {
            DiscoverMediaType.MOVIE -> {
                put("primary_release_date.gte", "$decade-01-01")
                put("primary_release_date.lte", "${decade + 9}-12-31")
            }
            DiscoverMediaType.TV -> {
                put("first_air_date.gte", "$decade-01-01")
                put("first_air_date.lte", "${decade + 9}-12-31")
            }
        }
    }
    if (filters.minRating > 0.0) {
        put("vote_average.gte", filters.minRating.toString())
        put("vote_count.gte", if (filters.sort == DiscoverSort.RATING) "200" else "50")
    } else if (filters.sort == DiscoverSort.RATING) {
        put("vote_count.gte", "200")
    }
    // Duração só existe no discover de filme; série ignora o filtro.
    if (filters.mediaType == DiscoverMediaType.MOVIE) {
        filters.maxRuntimeMinutes?.let { put("with_runtime.lte", it.toString()) }
    }
    filters.originalLanguage?.takeIf { it.isNotBlank() }?.let {
        put("with_original_language", it)
    }
}

/** TMDB pagina até 500; sorteio fica dentro do que existe de verdade. */
internal fun flickPickPage(totalPages: Int, random: Random): Int {
    val capped = totalPages.coerceIn(1, 500)
    return random.nextInt(1, capped + 1)
}

/**
 * Escolhe um item evitando os já sorteados nesta sessão; se todos já
 * saíram, aceita repetir (melhor repetir que travar o reroll).
 */
internal fun <T> flickPickItem(items: List<T>, seenKeys: Set<String>, keyOf: (T) -> String, random: Random): T? {
    if (items.isEmpty()) return null
    val fresh = items.filter { keyOf(it) !in seenKeys }
    val pool = fresh.ifEmpty { items }
    return pool[random.nextInt(pool.size)]
}
