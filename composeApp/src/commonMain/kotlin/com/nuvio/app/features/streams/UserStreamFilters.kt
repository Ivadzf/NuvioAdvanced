package com.nuvio.app.features.streams

import kotlinx.serialization.Serializable

/**
 * Filtros rapidos e selos criados pelo proprio usuario (desenho proprio,
 * inspirado no conceito de quick filters/badges editaveis): pílulas salvas
 * acima da lista de fontes e selos de texto coloridos somados aos packs
 * importados. Persistidos como um unico JSON por perfil em
 * [StreamBadgeSettingsStorage.loadUserStreamFilters].
 *
 * Padrao (quick filter e selo): palavras separadas por espaco (todas precisam
 * aparecer, sem diferenciar maiusculas) ou regex entre barras, ex.
 * `/1080p|2160p/`, tambem sem diferenciar maiusculas. Regex invalida nao
 * quebra nada: cai para busca pelas palavras do texto interno.
 */
const val USER_QUICK_FILTER_LIMIT = 24
const val USER_STREAM_BADGE_LIMIT = 24

/** Cor padrao de um selo novo, quando o usuario nao escolhe outra. */
const val USER_STREAM_BADGE_DEFAULT_COLOR = "#5B8DEF"

@Serializable
data class UserQuickFilter(
    val id: String = "",
    val name: String = "",
    val pattern: String = "",
)

@Serializable
data class UserStreamBadge(
    val id: String = "",
    val name: String = "",
    val pattern: String = "",
    val colorHex: String = USER_STREAM_BADGE_DEFAULT_COLOR,
)

@Serializable
data class UserStreamFilters(
    val quickFilters: List<UserQuickFilter> = emptyList(),
    val badges: List<UserStreamBadge> = emptyList(),
) {
    val isEmpty: Boolean
        get() = quickFilters.isEmpty() && badges.isEmpty()

    fun normalized(): UserStreamFilters {
        val seenFilterIds = mutableSetOf<String>()
        val normalizedFilters = quickFilters.mapNotNull { filter ->
            val name = filter.name.trim()
            val pattern = filter.pattern.trim()
            if (name.isBlank() || pattern.isBlank()) return@mapNotNull null
            val id = filter.id.trim().ifBlank { "qf-${name.lowercase()}-$pattern" }
            if (!seenFilterIds.add(id)) return@mapNotNull null
            filter.copy(id = id, name = name, pattern = pattern)
        }.take(USER_QUICK_FILTER_LIMIT)
        val seenBadgeIds = mutableSetOf<String>()
        val normalizedBadges = badges.mapNotNull { badge ->
            val name = badge.name.trim()
            val pattern = badge.pattern.trim()
            if (name.isBlank() || pattern.isBlank()) return@mapNotNull null
            val id = badge.id.trim().ifBlank { "ub-${name.lowercase()}-$pattern" }
            if (!seenBadgeIds.add(id)) return@mapNotNull null
            badge.copy(
                id = id,
                name = name,
                pattern = pattern,
                colorHex = normalizeUserBadgeColorHex(badge.colorHex) ?: USER_STREAM_BADGE_DEFAULT_COLOR,
            )
        }.take(USER_STREAM_BADGE_LIMIT)
        return UserStreamFilters(quickFilters = normalizedFilters, badges = normalizedBadges)
    }

    fun upsertQuickFilter(filter: UserQuickFilter): UserStreamFilters {
        val current = normalized()
        val next = if (current.quickFilters.any { it.id == filter.id && filter.id.isNotBlank() }) {
            current.quickFilters.map { existing -> if (existing.id == filter.id) filter else existing }
        } else {
            current.quickFilters + filter
        }
        return current.copy(quickFilters = next).normalized()
    }

    fun deleteQuickFilter(id: String): UserStreamFilters =
        copy(quickFilters = quickFilters.filterNot { it.id == id }).normalized()

    fun upsertBadge(badge: UserStreamBadge): UserStreamFilters {
        val current = normalized()
        val next = if (current.badges.any { it.id == badge.id && badge.id.isNotBlank() }) {
            current.badges.map { existing -> if (existing.id == badge.id) badge else existing }
        } else {
            current.badges + badge
        }
        return current.copy(badges = next).normalized()
    }

    fun deleteBadge(id: String): UserStreamFilters =
        copy(badges = badges.filterNot { it.id == id }).normalized()
}

/** `#RRGGBB` normalizado (maiusculas, com `#`), ou null se nao for hex de 6 digitos. */
internal fun normalizeUserBadgeColorHex(value: String): String? {
    val hex = value.trim().removePrefix("#")
    if (hex.length != 6 || hex.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
    return "#${hex.uppercase()}"
}

/** Texto interno de um padrao `/regex/`, ou null se nao estiver nessa forma. */
internal fun userPatternRegexBody(pattern: String): String? {
    val trimmed = pattern.trim()
    if (trimmed.length < 2 || !trimmed.startsWith("/") || !trimmed.endsWith("/")) return null
    return trimmed.substring(1, trimmed.length - 1)
}

/** True quando o padrao esta na forma `/regex/` mas a regex nao compila. */
internal fun isInvalidUserRegexPattern(pattern: String): Boolean {
    val body = userPatternRegexBody(pattern) ?: return false
    if (body.isBlank()) return true
    return runCatching { Regex(body, RegexOption.IGNORE_CASE) }.isFailure
}

/**
 * Padrao do usuario compilado uma vez. [matches] recebe o texto ja em
 * minusculas (palavras) — a regex e insensivel a maiusculas por opcao.
 */
internal class UserPatternMatcher private constructor(
    private val words: List<String>,
    private val regex: Regex?,
) {
    fun matches(haystackLowercase: String): Boolean =
        regex?.containsMatchIn(haystackLowercase) ?: words.all { haystackLowercase.contains(it) }

    companion object {
        fun compile(pattern: String): UserPatternMatcher? {
            val trimmed = pattern.trim()
            if (trimmed.isBlank()) return null
            val body = userPatternRegexBody(trimmed)
            if (body != null) {
                val regex = if (body.isBlank()) {
                    null
                } else {
                    runCatching { Regex(body, RegexOption.IGNORE_CASE) }.getOrNull()
                }
                if (regex != null) return UserPatternMatcher(words = emptyList(), regex = regex)
                // Fallback seguro: regex invalida vira busca pelas palavras
                // do texto interno (sem os metacaracteres), em vez de nao
                // casar nada ou quebrar.
                val fallbackWords = body.lowercase().split(NON_WORD).filter { it.isNotEmpty() }
                if (fallbackWords.isEmpty()) return null
                return UserPatternMatcher(words = fallbackWords, regex = null)
            }
            val words = trimmed.lowercase().split(WHITESPACE).filter { it.isNotEmpty() }
            if (words.isEmpty()) return null
            return UserPatternMatcher(words = words, regex = null)
        }

        private val WHITESPACE = Regex("\\s+")
        private val NON_WORD = Regex("[^a-z0-9\u00E0-\u00FF]+")
    }
}

// Cache de uma entrada p/ busca/quick filter: a mesma regex nao recompila a
// cada fonte da lista. A troca e uma referencia so; corrida benigna no pior
// caso recompila. Selos compilam o proprio matcher em StreamBadgeMatcher.
private var cachedUserPattern: Pair<String, UserPatternMatcher?>? = null

internal fun cachedUserPatternMatcher(pattern: String): UserPatternMatcher? {
    val cached = cachedUserPattern
    if (cached != null && cached.first == pattern) return cached.second
    val matcher = UserPatternMatcher.compile(pattern)
    cachedUserPattern = pattern to matcher
    return matcher
}

/** Texto pesquisavel de uma fonte (mesmos campos da busca da lista), em minusculas. */
internal fun StreamItem.searchHaystackLowercase(): String = buildString {
    name?.let { append(it).append(' ') }
    title?.let { append(it).append(' ') }
    description?.let { append(it).append(' ') }
    sourceName?.let { append(it).append(' ') }
    append(addonName).append(' ')
    behaviorHints.filename?.let { append(it).append(' ') }
    badges.forEach { badge -> append(badge.name).append(' ') }
}.lowercase()

/** True se a fonte casa com o padrao do usuario (palavras ou `/regex/`). */
internal fun StreamItem.matchesUserPattern(pattern: String): Boolean {
    val matcher = cachedUserPatternMatcher(pattern) ?: return true
    return matcher.matches(searchHaystackLowercase())
}
