package com.nuvio.app.features.livetv

/**
 * M3U de filmes/séries da própria pessoa, sobre o parser M3U que a TV
 * ao vivo já usa (group-title, tvg-logo, headers de #EXTVLCOPT/#EXTHTTP
 * e do próprio #EXTINF). Categoria = group-title. Série só quando o
 * nome traz o padrão SxxExx (ex.: "Nome da Série S01E02 - Título"):
 * episódios agrupam pelo título antes do padrão; sem padrão, é filme —
 * nada é inventado a partir do nome.
 */

// Tetos por tipo, aplicados na classificação e não na ordem do
// arquivo: lista gigante não trava a tela nem a memória, mas um tipo
// não pode consumir o orçamento do outro. Lista real de filmes+séries
// costuma vir com dezenas de milhares de filmes primeiro e as séries
// depois — um teto único em ordem de arquivo cortava antes da
// primeira série e o Sob demanda mostrava só filmes. Acima do teto
// daquele tipo o restante dele é ignorado (busca/categoria continuam
// valendo p/ o que entrou).
internal const val LIVE_TV_VOD_M3U_MAX_MOVIES = 100_000
internal const val LIVE_TV_VOD_M3U_MAX_SERIES = 50_000
internal const val LIVE_TV_VOD_M3U_MAX_EPISODES = 500_000

internal data class LiveTvVodM3uCatalog(
    val movies: LiveTvVodCatalog,
    val series: LiveTvVodCatalog,
    // Episódios por id do item de série (a lista já traz todos).
    val episodesBySeriesId: Map<String, List<LiveTvVodEpisode>>,
)

private val vodEpisodePattern = Regex(
    """(?i)^(.*?)[\s._\-–—]*S(\d{1,3})\s*E(\d{1,4})\b[\s._\-–—:]*(.*)$""",
)
private val vodYearPattern = Regex("""\((19\d{2}|20\d{2})\)\s*$""")

/**
 * Lê a lista inteira. Lança [LiveTvVodException] InvalidList quando o
 * conteúdo não é M3U (página de erro, HTML, vazio) e EmptyCatalog
 * quando é M3U mas sem nenhuma entrada tocável.
 */
internal fun parseLiveTvVodM3u(
    payload: String,
    sourceId: String,
    sourceName: String,
    maxMovies: Int = LIVE_TV_VOD_M3U_MAX_MOVIES,
    maxSeries: Int = LIVE_TV_VOD_M3U_MAX_SERIES,
    maxEpisodes: Int = LIVE_TV_VOD_M3U_MAX_EPISODES,
): LiveTvVodM3uCatalog {
    val trimmed = payload.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
    val looksLikeM3u = trimmed.startsWith("#EXTM3U", ignoreCase = true) ||
        trimmed.contains("#EXTINF", ignoreCase = true)
    if (!looksLikeM3u) {
        throw LiveTvVodException(LiveTvVodError.InvalidList, sourceName)
    }
    // Sem corte aqui: o parser base já leu a lista inteira, então
    // cortar em ordem de arquivo não economiza a leitura — só some
    // com o tipo que vem depois na lista. O teto é por tipo, abaixo.
    val entries = parseM3uPlaylist(payload)
        .filter { entry ->
            entry.streamUrl.startsWith("http://", ignoreCase = true) ||
                entry.streamUrl.startsWith("https://", ignoreCase = true)
        }
    if (entries.isEmpty()) {
        throw LiveTvVodException(LiveTvVodError.EmptyCatalog, sourceName)
    }

    val movies = mutableListOf<LiveTvVodItem>()
    val seriesByKey = linkedMapOf<String, LiveTvVodItem>()
    val episodesBySeriesId = linkedMapOf<String, MutableList<LiveTvVodEpisode>>()
    var episodeCount = 0

    for (entry in entries) {
        // Todos os orçamentos cheios: nada mais entra, para de varrer.
        if (movies.size >= maxMovies &&
            seriesByKey.size >= maxSeries &&
            episodeCount >= maxEpisodes
        ) {
            break
        }
        val categoryName = entry.group?.trim()?.takeIf(String::isNotBlank)
        val categoryId = categoryName?.let { name -> "$sourceId:cat:${name.lowercase()}" }
        // SxxExx no nome exibido ou no tvg-name (lista real mistura).
        val episodeMatch = vodEpisodePattern.find(entry.name.trim())
            ?: entry.tvgName?.trim()?.let { tvgName -> vodEpisodePattern.find(tvgName) }
        val seriesTitle = episodeMatch?.groupValues?.get(1)?.let(::cleanVodTitle)
            ?.takeIf(String::isNotBlank)
        if (episodeMatch == null || seriesTitle == null) {
            if (movies.size >= maxMovies) continue
            val (title, year) = splitVodYear(cleanVodTitle(entry.name))
            movies += LiveTvVodItem(
                id = "$sourceId:movie:${entry.streamUrl.hashCode().toUInt().toString(16)}",
                remoteId = entry.streamUrl,
                kind = LiveTvVodKind.Movies,
                name = title.ifBlank { entry.name.trim() },
                posterUrl = entry.logoUrl,
                categoryId = categoryId,
                year = year,
                extension = vodExtensionOf(entry.streamUrl) ?: entry.streamType,
                sourceId = sourceId,
                sourceName = sourceName,
                streamUrl = entry.streamUrl,
                headers = entry.headers.ifEmpty { emptyMap() },
            )
        } else {
            if (episodeCount >= maxEpisodes) continue
            val season = episodeMatch.groupValues[2].toIntOrNull() ?: 1
            val episodeNumber = episodeMatch.groupValues[3].toIntOrNull() ?: 0
            val episodeTitle = cleanVodTitle(episodeMatch.groupValues[4])
            val (title, year) = splitVodYear(seriesTitle)
            val seriesKey = "$sourceId:series:${title.lowercase()}"
            val existing = seriesByKey[seriesKey]
            // Série nova além do teto não entra; episódio de série que
            // já entrou continua entrando até o teto de episódios.
            if (existing == null && seriesByKey.size >= maxSeries) continue
            val seriesItem = existing ?: LiveTvVodItem(
                id = seriesKey,
                remoteId = seriesKey,
                kind = LiveTvVodKind.Series,
                name = title,
                posterUrl = entry.logoUrl,
                categoryId = categoryId,
                year = year,
                sourceId = sourceId,
                sourceName = sourceName,
            ).also { created -> seriesByKey[seriesKey] = created }
            val episodes = episodesBySeriesId.getOrPut(seriesKey) { mutableListOf() }
            val duplicate = episodes.any { episode ->
                episode.season == season && episode.episodeNumber == episodeNumber &&
                    episode.streamUrl == entry.streamUrl
            }
            if (!duplicate) {
                episodeCount += 1
                episodes += LiveTvVodEpisode(
                    id = "$seriesKey:s${season}e$episodeNumber:${entry.streamUrl.hashCode().toUInt().toString(16)}",
                    season = season,
                    episodeNumber = episodeNumber,
                    title = episodeTitle.ifBlank { "S${season}E$episodeNumber" },
                    // Logo repetido em todo episódio da série: reaproveita
                    // a mesma String do item em vez de guardar centenas
                    // de cópias iguais (novela com 1.000+ episódios).
                    imageUrl = if (entry.logoUrl == seriesItem.posterUrl) {
                        seriesItem.posterUrl
                    } else {
                        entry.logoUrl
                    },
                    streamUrl = entry.streamUrl,
                    extension = vodExtensionOf(entry.streamUrl) ?: entry.streamType ?: "mp4",
                    headers = entry.headers.ifEmpty { emptyMap() },
                )
            }
        }
    }

    if (movies.isEmpty() && seriesByKey.isEmpty()) {
        throw LiveTvVodException(LiveTvVodError.EmptyCatalog, sourceName)
    }

    val series = seriesByKey.values.toList()
    return LiveTvVodM3uCatalog(
        movies = LiveTvVodCatalog(
            categories = vodCategoriesOf(movies, entries),
            items = movies.distinctBy { it.id },
        ),
        series = LiveTvVodCatalog(
            categories = vodCategoriesOf(series, entries),
            items = series,
        ),
        episodesBySeriesId = episodesBySeriesId.mapValues { (_, episodes) ->
            episodes.sortedWith(compareBy({ it.season }, { it.episodeNumber }, { it.title.lowercase() }))
        },
    )
}

// Categorias na ordem em que aparecem na lista, só as com item do tipo.
private fun vodCategoriesOf(
    items: List<LiveTvVodItem>,
    entries: List<LiveTvChannel>,
): List<LiveTvVodCategory> {
    val usedIds = items.mapNotNull { it.categoryId }.toSet()
    if (usedIds.isEmpty()) return emptyList()
    val sourceId = items.first().sourceId
    val seen = linkedMapOf<String, String>()
    entries.forEach { entry ->
        val name = entry.group?.trim()?.takeIf(String::isNotBlank) ?: return@forEach
        val id = "$sourceId:cat:${name.lowercase()}"
        if (id in usedIds && id !in seen) seen[id] = name
    }
    return seen.map { (id, name) -> LiveTvVodCategory(id = id, name = name) }
}

private fun cleanVodTitle(raw: String): String =
    raw.replace('_', ' ').replace(Regex("""\s+"""), " ").trim(' ', '-', '–', '—', '.', ':')

private fun splitVodYear(title: String): Pair<String, String?> {
    val match = vodYearPattern.find(title) ?: return title to null
    val withoutYear = title.removeRange(match.range).trim()
    return if (withoutYear.isBlank()) title to null else withoutYear to match.groupValues[1]
}

private fun vodExtensionOf(url: String): String? {
    val path = url.substringBefore('?').substringBefore('#')
    val extension = path.substringAfterLast('.', missingDelimiterValue = "")
        .trim()
        .lowercase()
    return extension.takeIf { it.length in 2..5 && it.all(Char::isLetterOrDigit) }
}
