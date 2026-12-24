package com.nuvio.app.features.search

// Frente 4 (miudezas): busca "reacher s2e5" / "t2e5" / "2x05" abre a serie
// ja na temporada/episodio pedidos. Ideia vista na fork Lucid (GPL-3.0);
// implementacao propria, sem codigo copiado.

internal data class EpisodeSearchQuery(
    val title: String,
    val season: Int,
    val episode: Int,
)

// S2E5, T2E5 (com espaco opcional entre as partes) ou 2x05, sempre como
// token solto cercado de espaco/inicio/fim: nao casa dentro de palavra.
private val EpisodeTokenRegex = Regex(
    """(?:^|\s)(?:[st](\d{1,2})\s?e(\d{1,3})|(\d{1,2})x(\d{1,3}))(?=\s|$)""",
    RegexOption.IGNORE_CASE,
)

internal fun parseEpisodeSearchQuery(rawQuery: String): EpisodeSearchQuery? {
    val query = rawQuery.trim()
    if (query.isEmpty()) return null
    val match = EpisodeTokenRegex.find(query) ?: return null
    val season = (match.groupValues[1].ifEmpty { match.groupValues[3] }).toIntOrNull() ?: return null
    val episode = (match.groupValues[2].ifEmpty { match.groupValues[4] }).toIntOrNull() ?: return null
    if (episode < 1) return null
    // Sem titulo nao ha o que buscar: "s2e5" sozinho segue como busca normal.
    val title = (query.substring(0, match.range.first) + " " + query.substring(match.range.last + 1))
        .replace(Regex("""\s+"""), " ")
        .trim()
        .trim('-', ':', ',')
        .trim()
    if (title.isEmpty()) return null
    return EpisodeSearchQuery(title = title, season = season, episode = episode)
}
