package com.nuvio.app.features.discovery

import com.nuvio.app.features.home.HomeCatalogSection
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Descoberta local do perfil adulto: "Picked for you" explicavel e
 * generos bloqueados, sem chave TMDB e sem rede.
 *
 * Picked for you ranqueia titulos que os catalogos da home ja
 * carregaram, com gosto vindo so do aparelho: generos da biblioteca,
 * feedback Like/Not for me e tipo mais assistido. Cada item carrega o
 * porque ([PickedReason]) p/ a fileira mostrar a razao, nunca um
 * rotulo inventado.
 *
 * Genero bloqueado esconde titulo que DECLARA aquele genero no
 * metadado (home, busca, descobrir e catalogo). Titulo sem genero
 * declarado continua aparecendo: sem prova, nao se esconde — o aviso
 * honesto fica na tela de configuracao.
 */

/** Generos canonicos (chave estavel) + nomes como addon/TMDB declaram. */
internal enum class DiscoveryGenre(val key: String, val aliases: List<String>) {
    ACTION("action", listOf("action", "acao")),
    ADVENTURE("adventure", listOf("adventure", "aventura")),
    ANIMATION("animation", listOf("animation", "animacao", "anime")),
    COMEDY("comedy", listOf("comedy", "comedia")),
    CRIME("crime", listOf("crime", "policial")),
    DOCUMENTARY("documentary", listOf("documentary", "documentario")),
    DRAMA("drama", listOf("drama")),
    FAMILY("family", listOf("family", "familia")),
    FANTASY("fantasy", listOf("fantasy", "fantasia")),
    HISTORY("history", listOf("history", "historia")),
    HORROR("horror", listOf("horror", "terror")),
    MUSIC("music", listOf("music", "musica", "musical")),
    MYSTERY("mystery", listOf("mystery", "misterio", "suspense")),
    REALITY("reality", listOf("reality", "reality show")),
    ROMANCE("romance", listOf("romance")),
    SCIFI(
        "scifi",
        listOf("science fiction", "sci-fi", "scifi", "ficcao cientifica", "ficcao"),
    ),
    THRILLER("thriller", listOf("thriller")),
    WAR("war", listOf("war", "guerra")),
    WESTERN("western", listOf("western", "faroeste")),
    ;

    companion object {
        fun fromKey(key: String): DiscoveryGenre? =
            entries.firstOrNull { it.key == key.trim().lowercase() }
    }
}

private val DISCOVERY_ACCENTS: Map<Char, Char> = mapOf(
    'à' to 'a', 'á' to 'a', 'â' to 'a', 'ã' to 'a', 'ä' to 'a',
    'è' to 'e', 'é' to 'e', 'ê' to 'e', 'ë' to 'e',
    'ì' to 'i', 'í' to 'i', 'î' to 'i', 'ï' to 'i',
    'ò' to 'o', 'ó' to 'o', 'ô' to 'o', 'õ' to 'o', 'ö' to 'o',
    'ù' to 'u', 'ú' to 'u', 'û' to 'u', 'ü' to 'u',
    'ç' to 'c', 'ñ' to 'n',
)

internal fun normalizeDiscoveryGenreText(value: String): String =
    value.trim().lowercase()
        .map { char -> DISCOVERY_ACCENTS[char] ?: char }
        .joinToString("")
        .replace('-', ' ')
        .replace(Regex("\\s+"), " ")
        .trim()

/** Nome declarado -> genero canonico, ou null se nao reconhecido. */
internal fun canonicalDiscoveryGenre(raw: String): DiscoveryGenre? {
    val normalized = normalizeDiscoveryGenreText(raw)
    if (normalized.isBlank()) return null
    return DiscoveryGenre.entries.firstOrNull { genre ->
        genre.aliases.any { alias -> normalizeDiscoveryGenreText(alias) == normalized }
    }
}

/** Generos canonicos declarados por um titulo (sem repetir). */
internal fun discoveryGenresOf(genres: List<String>): Set<DiscoveryGenre> =
    genres.mapNotNull(::canonicalDiscoveryGenre).toSet()

@Serializable
internal data class DiscoveryFeedbackEntry(
    /** "tipo:id" estavel do titulo avaliado. */
    val key: String,
    val type: String,
    val id: String,
    val name: String,
    /** Chaves canonicas dos generos declarados na hora do feedback. */
    val genreKeys: List<String> = emptyList(),
    val liked: Boolean,
    val updatedAtEpochMs: Long,
)

@Serializable
internal data class DiscoveryPreferences(
    /** Chaves canonicas de [DiscoveryGenre] escondidas p/ este perfil. */
    val blockedGenreKeys: Set<String> = emptySet(),
    val pickedForYouEnabled: Boolean = true,
    val feedback: List<DiscoveryFeedbackEntry> = emptyList(),
) {
    val blockedGenres: Set<DiscoveryGenre>
        get() = blockedGenreKeys.mapNotNull(DiscoveryGenre::fromKey).toSet()

    val likedEntries: List<DiscoveryFeedbackEntry>
        get() = feedback.filter { it.liked }

    val notForMeKeys: Set<String>
        get() = feedback.filterNot { it.liked }.map { it.key }.toSet()

    val feedbackKeys: Set<String>
        get() = feedback.map { it.key }.toSet()

    fun feedbackFor(key: String): DiscoveryFeedbackEntry? =
        feedback.firstOrNull { it.key == key }
}

private val discoveryJson = Json { ignoreUnknownKeys = true }

internal fun encodeDiscoveryPreferences(preferences: DiscoveryPreferences): String =
    discoveryJson.encodeToString(DiscoveryPreferences.serializer(), preferences)

internal fun decodeDiscoveryPreferences(raw: String?): DiscoveryPreferences {
    if (raw.isNullOrBlank()) return DiscoveryPreferences()
    val decoded = runCatching {
        discoveryJson.decodeFromString(DiscoveryPreferences.serializer(), raw)
    }.getOrNull() ?: return DiscoveryPreferences()
    // Chave de genero desconhecida (versao antiga/futura) nao bloqueia nada.
    return decoded.copy(
        blockedGenreKeys = decoded.blockedGenreKeys
            .mapNotNull { DiscoveryGenre.fromKey(it)?.key }
            .toSet(),
        feedback = decoded.feedback
            .filter { it.key.isNotBlank() && it.id.isNotBlank() }
            .takeLast(DiscoveryFeedbackMaxEntries),
    )
}

internal const val DiscoveryFeedbackMaxEntries = 300

/** Titulo declara genero bloqueado deste perfil? Sem genero, nao. */
internal fun MetaPreview.hasBlockedDiscoveryGenre(preferences: DiscoveryPreferences): Boolean {
    val blocked = preferences.blockedGenres
    if (blocked.isEmpty() || genres.isEmpty()) return false
    return discoveryGenresOf(genres).any { it in blocked }
}

internal fun List<MetaPreview>.metaPreviewsFilteredForBlockedGenres(
    preferences: DiscoveryPreferences,
): List<MetaPreview> =
    if (preferences.blockedGenres.isEmpty()) {
        this
    } else {
        filterNot { it.hasBlockedDiscoveryGenre(preferences) }
    }

internal fun List<HomeCatalogSection>.sectionsFilteredForBlockedGenres(
    preferences: DiscoveryPreferences,
): List<HomeCatalogSection> {
    if (preferences.blockedGenres.isEmpty()) return this
    return mapNotNull { section ->
        val items = section.items.metaPreviewsFilteredForBlockedGenres(preferences)
        if (items.isEmpty()) {
            null
        } else {
            section.copy(items = items, availableItemCount = items.size)
        }
    }
}

/** Porque um titulo entrou no Picked for you (mostrado no card). */
internal sealed interface PickedReason {
    /** Compartilha genero com um titulo que o perfil curtiu. */
    data class BecauseYouLiked(val likedTitle: String) : PickedReason

    /** Generos declarados que batem com o gosto local do perfil. */
    data class MatchesYourTaste(val genreNames: List<String>) : PickedReason

    /** Sem sinal de gosto ainda: popular nos catalogos da home. */
    data object PopularInYourCatalogs : PickedReason
}

internal data class PickedForYouItem(
    val item: MetaPreview,
    val reason: PickedReason,
)

internal const val PickedForYouMaxItems = 18
internal const val PickedForYouMinItems = 4

/**
 * Gosto local por genero canonico: biblioteca salva pesa 1 por titulo
 * (teto por genero p/ um genero nao dominar), Like pesa 3, Not for me
 * tira 2. Puro p/ teste.
 */
internal fun discoveryGenreAffinity(
    libraryGenres: List<List<String>>,
    feedback: List<DiscoveryFeedbackEntry>,
): Map<DiscoveryGenre, Double> {
    val affinity = mutableMapOf<DiscoveryGenre, Double>()
    val libraryCounts = mutableMapOf<DiscoveryGenre, Int>()
    libraryGenres.forEach { genres ->
        discoveryGenresOf(genres).forEach { genre ->
            libraryCounts[genre] = (libraryCounts[genre] ?: 0) + 1
        }
    }
    libraryCounts.forEach { (genre, count) ->
        affinity[genre] = (affinity[genre] ?: 0.0) + count.coerceAtMost(5).toDouble()
    }
    feedback.forEach { entry ->
        val weight = if (entry.liked) 3.0 else -2.0
        entry.genreKeys.mapNotNull(DiscoveryGenre::fromKey).forEach { genre ->
            affinity[genre] = (affinity[genre] ?: 0.0) + weight
        }
    }
    return affinity
}

/**
 * Ranqueia candidatos locais (catalogos ja carregados na home, na
 * ordem em que aparecem) p/ a fileira Picked for you.
 *
 * Fora: ja avaliado (Like sai da fileira, Not for me nao volta),
 * excluido pelo chamador (assistido/em andamento/biblioteca/privado/
 * ja mostrado em outra fileira) e genero bloqueado. Nota: afinidade
 * dos generos declarados + tipo mais assistido + popularidade/nota
 * quando o metadado traz + posicao no catalogo como desempate fraco.
 * Sem sinal de gosto, vira "popular nos seus catalogos" honesto.
 */
internal fun pickedForYouItems(
    candidates: List<MetaPreview>,
    preferences: DiscoveryPreferences,
    genreAffinity: Map<DiscoveryGenre, Double>,
    typeAffinity: Map<String, Double>,
    excludedKeys: Set<String>,
    limit: Int = PickedForYouMaxItems,
): List<PickedForYouItem> {
    if (!preferences.pickedForYouEnabled || limit <= 0) return emptyList()
    val seen = mutableSetOf<String>()
    val scored = mutableListOf<Triple<MetaPreview, Double, PickedReason>>()
    candidates.forEachIndexed { index, item ->
        val key = item.stableKey()
        if (!seen.add(key)) return@forEachIndexed
        // excludedKeys vem com tipo em minusculas ("movie:tt...").
        val normalizedKey = "${item.type.trim().lowercase()}:${item.id.trim()}"
        if (normalizedKey in excludedKeys || key in preferences.feedbackKeys) {
            return@forEachIndexed
        }
        if (item.hasBlockedDiscoveryGenre(preferences)) return@forEachIndexed
        val declared = item.genres.mapNotNull { raw ->
            canonicalDiscoveryGenre(raw)?.let { genre -> genre to raw.trim() }
        }.distinctBy { it.first }
        val matched = declared
            .filter { (genre, _) -> (genreAffinity[genre] ?: 0.0) > 0.0 }
            .sortedByDescending { (genre, _) -> genreAffinity[genre] ?: 0.0 }
        val genreScore = declared.sumOf { (genre, _) -> genreAffinity[genre] ?: 0.0 }
        // Genero que o perfil rejeitou pesa contra, mesmo sem match positivo.
        val typeScore = (typeAffinity[item.type.trim().lowercase()] ?: 0.0) * 0.25
        val popularityScore = (item.popularity ?: 0.0).coerceIn(0.0, 100.0) / 100.0
        val ratingScore = (item.imdbRating?.toDoubleOrNull() ?: 0.0).coerceIn(0.0, 10.0) / 20.0
        val positionScore = 1.0 / (index + 10)
        val score = genreScore + typeScore + popularityScore + ratingScore + positionScore
        val likedSimilar = preferences.likedEntries.firstOrNull { entry ->
            val likedGenres = entry.genreKeys.mapNotNull(DiscoveryGenre::fromKey).toSet()
            declared.any { (genre, _) -> genre in likedGenres }
        }
        val reason = when {
            likedSimilar != null -> PickedReason.BecauseYouLiked(likedSimilar.name)
            matched.isNotEmpty() -> PickedReason.MatchesYourTaste(
                matched.take(2).map { (_, displayName) -> displayName },
            )
            else -> PickedReason.PopularInYourCatalogs
        }
        scored += Triple(item, score, reason)
    }
    return scored
        .sortedByDescending { it.second }
        .take(limit)
        .map { (item, _, reason) -> PickedForYouItem(item = item, reason = reason) }
}
