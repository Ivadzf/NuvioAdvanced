package com.nuvio.app.features.livetv

// Busca por programa no guia + tolerancia a typo: ideia adaptada das
// forks IPTV analisadas (NuvioPlusIPTV/One-M/Lucid, GPL-3.0),
// reimplementada sobre o modelo do Advanced.
//
// A lista do Davi tem ~63 mil canais, entao nada aqui varre canal a
// canal a cada tecla na thread principal: o indice e montado uma vez
// (fora da UI, quando canais/EPG mudam) so com os canais que tem grade,
// com indice invertido por token do titulo. A busca consulta os tokens
// distintos (nao os programas) e intersecta os candidatos.

internal data class LiveTvProgramSearchResult(
    val channel: LiveTvChannel,
    val program: LiveTvEpgProgram,
    /** Primeiro programa futuro do canal no momento em que o indice foi montado. */
    val isNextOnChannel: Boolean,
)

internal class LiveTvProgramSearchIndex private constructor(
    private val entries: List<Entry>,
    private val entryIndexesByToken: Map<String, IntArray>,
) {
    private class Entry(
        val channel: LiveTvChannel,
        val program: LiveTvEpgProgram,
        val normalizedTitle: String,
        val isNextOnChannel: Boolean,
    )

    val isEmpty: Boolean get() = entries.isEmpty()

    /**
     * Todas as exibicoes atuais/futuras que casam com [query], melhor
     * casamento primeiro e, dentro dele, a exibicao mais cedo. Programa
     * que ja terminou nunca aparece. [limit] corta a lista devolvida.
     */
    fun search(
        query: String,
        nowMillis: Long,
        limit: Int = LIVE_TV_PROGRAM_SEARCH_LIMIT,
    ): List<LiveTvProgramSearchResult> {
        val normalizedQuery = normalizeLiveTvSearchText(query)
        val queryTokens = liveTvSearchTokens(normalizedQuery)
        if (normalizedQuery.length < 2 || queryTokens.isEmpty() || entries.isEmpty()) {
            return emptyList()
        }

        // Candidatos por token da busca: pontuacao por entrada.
        var scores: MutableMap<Int, Int>? = null
        for (queryToken in queryTokens) {
            val tokenScores = HashMap<Int, Int>()
            for ((token, entryIndexes) in entryIndexesByToken) {
                val matchScore = liveTvTokenMatchScore(queryToken, token) ?: continue
                for (entryIndex in entryIndexes) {
                    val previous = tokenScores[entryIndex] ?: 0
                    if (matchScore > previous) tokenScores[entryIndex] = matchScore
                }
            }
            if (tokenScores.isEmpty()) return emptyList()
            val accumulated = scores
            if (accumulated == null) {
                scores = tokenScores
            } else {
                // AND entre tokens: quem nao casa um token sai.
                val iterator = accumulated.entries.iterator()
                while (iterator.hasNext()) {
                    val entry = iterator.next()
                    val tokenScore = tokenScores[entry.key]
                    if (tokenScore == null) {
                        iterator.remove()
                    } else {
                        entry.setValue(entry.value + tokenScore)
                    }
                }
                if (accumulated.isEmpty()) return emptyList()
            }
        }

        val phrase = normalizedQuery.trim()
        return scores.orEmpty().entries
            .asSequence()
            .map { (entryIndex, score) -> entries[entryIndex] to score }
            .filter { (entry, _) -> entry.program.endMillis > nowMillis }
            .map { (entry, score) ->
                var total = score
                if (phrase.length >= 3 && entry.normalizedTitle.contains(phrase)) total += 40
                if (entry.program.isAiringAt(nowMillis)) total += 25
                entry to total
            }
            .sortedWith(
                compareByDescending<Pair<Entry, Int>> { it.second }
                    .thenBy { it.first.program.startMillis }
                    .thenBy { it.first.channel.name.lowercase() },
            )
            .take(limit)
            .map { (entry, _) ->
                LiveTvProgramSearchResult(
                    channel = entry.channel,
                    program = entry.program,
                    isNextOnChannel = entry.isNextOnChannel,
                )
            }
            .toList()
    }

    companion object {
        /**
         * Monta o indice a partir da visao publicada (canais ja agrupados:
         * duplicado nao gera exibicao repetida) e da grade casada. So
         * entram programas que ainda nao terminaram em [nowMillis] e que
         * comecam dentro da janela carregada do EPG (+48 h).
         */
        fun build(
            channels: List<LiveTvChannel>,
            epgPrograms: Map<String, List<LiveTvEpgProgram>>,
            nowMillis: Long,
        ): LiveTvProgramSearchIndex {
            if (channels.isEmpty() || epgPrograms.isEmpty()) {
                return LiveTvProgramSearchIndex(emptyList(), emptyMap())
            }
            val windowEnd = nowMillis + LIVE_TV_EPG_FUTURE_WINDOW_MILLIS
            val entries = ArrayList<Entry>()
            val indexesByToken = HashMap<String, MutableList<Int>>()
            for (channel in channels) {
                val programs = epgPrograms[channel.id] ?: continue
                var nextMarked = false
                for (program in programs) {
                    if (program.endMillis <= nowMillis || program.startMillis >= windowEnd) continue
                    val normalizedTitle = normalizeLiveTvSearchText(program.title)
                    val tokens = liveTvSearchTokens(normalizedTitle)
                    if (tokens.isEmpty()) continue
                    val isNext = !nextMarked && program.startMillis > nowMillis
                    if (isNext) nextMarked = true
                    val entryIndex = entries.size
                    entries += Entry(channel, program, normalizedTitle, isNext)
                    for (token in tokens.toSet()) {
                        indexesByToken.getOrPut(token) { mutableListOf() } += entryIndex
                    }
                }
            }
            return LiveTvProgramSearchIndex(
                entries = entries,
                entryIndexesByToken = indexesByToken.mapValues { (_, indexes) ->
                    IntArray(indexes.size) { indexes[it] }
                },
            )
        }
    }
}

internal const val LIVE_TV_PROGRAM_SEARCH_LIMIT = 60

/** Minusculas, sem acento, espacos normalizados. Base da busca de canal e de programa. */
internal fun normalizeLiveTvSearchText(value: String): String {
    val folded = foldEpgAccents(value.lowercase())
    val builder = StringBuilder(folded.length)
    var lastWasSpace = true
    for (char in folded) {
        if (char.isLetterOrDigit()) {
            builder.append(char)
            lastWasSpace = false
        } else if (!lastWasSpace) {
            builder.append(' ')
            lastWasSpace = true
        }
    }
    return builder.toString().trim()
}

internal fun liveTvSearchTokens(normalizedText: String): List<String> =
    normalizedText.split(' ').filter { it.isNotEmpty() }

/**
 * Pontuacao de um token da busca contra um token do titulo, ou null se
 * nao casa. Exato > prefixo > subsequencia > erro de digitacao pequeno
 * (distancia de edicao 1, ou 2 em token longo). Token curto (<=3) so
 * casa exato/prefixo, pra nao trazer a grade inteira.
 */
internal fun liveTvTokenMatchScore(queryToken: String, titleToken: String): Int? = when {
    queryToken == titleToken -> 100
    titleToken.startsWith(queryToken) -> 80
    queryToken.length >= 4 && isLiveTvSubsequence(queryToken, titleToken) -> 50
    queryToken.length >= 4 && liveTvEditDistanceAtMost(
        queryToken,
        titleToken,
        maxDistance = if (queryToken.length >= 7) 2 else 1,
    ) -> 40
    else -> null
}

private fun isLiveTvSubsequence(needle: String, haystack: String): Boolean {
    if (needle.length > haystack.length) return false
    var index = 0
    for (char in haystack) {
        if (char == needle[index]) {
            index++
            if (index == needle.length) return true
        }
    }
    return false
}

/** Levenshtein com corte cedo: so responde se a distancia fica em [maxDistance]. */
private fun liveTvEditDistanceAtMost(a: String, b: String, maxDistance: Int): Boolean {
    if (kotlin.math.abs(a.length - b.length) > maxDistance) return false
    var previous = IntArray(b.length + 1) { it }
    var current = IntArray(b.length + 1)
    for (i in 1..a.length) {
        current[0] = i
        var rowMin = current[0]
        for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            current[j] = minOf(
                previous[j] + 1,
                current[j - 1] + 1,
                previous[j - 1] + cost,
            )
            if (current[j] < rowMin) rowMin = current[j]
        }
        if (rowMin > maxDistance) return false
        val swap = previous
        previous = current
        current = swap
    }
    return previous[b.length] <= maxDistance
}
