package com.nuvio.app.core.logging

/**
 * Montagem do texto exportado/copiado do log.
 *
 * O log completo (Configuracoes) continua completo, so colapsa linhas
 * identicas consecutivas que tenham sobrado de sessao anterior a
 * versao com dedupe na escrita. O "Copiar log do erro" e um recorte
 * que cabe numa mensagem: janela ao redor do ultimo erro + marcadores
 * de sessao/crash + erros recentes omitidos, dizendo quantas entradas
 * ficaram fora e onde pegar o log completo. Stack do erro ancora nao
 * e cortada.
 */
internal object InAppLogExport {

    const val ERROR_WINDOW_ENTRIES = 220
    const val ERROR_MAX_CHARS = 64_000
    private const val ENTRIES_AFTER_ERROR = 40
    private const val MAX_PINNED_MARKERS = 4
    private const val MAX_OMITTED_ERRORS_LISTED = 5
    private const val OMITTED_ERROR_LINE_CHARS = 400

    /**
     * Colapsa repeticoes identicas consecutivas (nivel+tag+mensagem)
     * numa linha de resumo. Nao mexe em repeticao nao-consecutiva nem
     * em transicao: mudou qualquer campo, fica.
     */
    fun collapseConsecutiveDuplicates(
        entries: List<InAppLogEntry>,
    ): List<InAppLogEntry> {
        if (entries.size < 2) return entries
        val collapsed = mutableListOf<InAppLogEntry>()
        var index = 0
        while (index < entries.size) {
            val first = entries[index]
            var end = index + 1
            while (end < entries.size &&
                entries[end].level == first.level &&
                entries[end].tag == first.tag &&
                entries[end].message == first.message
            ) {
                end++
            }
            collapsed += first
            val repeats = end - index - 1
            if (repeats > 0) {
                val last = entries[end - 1]
                val summaryMessage =
                    "(previous line repeated $repeats more times, ${repeats + 1} total)"
                collapsed += last.copy(
                    message = summaryMessage,
                    line = "${last.timestamp} [${last.level.label}] [${last.tag}] $summaryMessage",
                )
            }
            index = end
        }
        return collapsed
    }

    /**
     * Recorte do erro: janela de [ERROR_WINDOW_ENTRIES] entradas ao
     * redor do ultimo Error (ou do fim, sem erro), marcadores de
     * sessao/crash anteriores a janela e os erros omitidos mais
     * recentes. Teto de caracteres corta a janela pelo comeco e,
     * se ainda precisar, pelo rabo; nunca o erro ancora.
     */
    fun buildErrorDump(
        entries: List<InAppLogEntry>,
        headerLines: List<String>,
        maxWindowEntries: Int = ERROR_WINDOW_ENTRIES,
        maxChars: Int = ERROR_MAX_CHARS,
    ): String = buildWindowDump(
        entries = entries,
        headerLines = headerLines,
        maxWindowEntries = maxWindowEntries,
        maxChars = maxChars,
        anchorOf = { collapsed ->
            collapsed.indexOfLast { it.level == InAppLogLevel.Error }
                .takeIf { it >= 0 } ?: collapsed.lastIndex
        },
        excerptLabel = { included, total, omitted ->
            "Error log excerpt: $included of $total entries " +
                "(window around the last error + session/crash markers), " +
                "$omitted omitted. Full log: Settings > Advanced > Debugging > Copy full log."
        },
        pinnedTags = setOf("App/Session", "App/Crash"),
        includeOmittedErrors = true,
    )

    /**
     * Recorte do crash (botao temporario na selecao de perfis): janela
     * de [ERROR_WINDOW_ENTRIES] entradas ao redor do App/Crash mais
     * recente, com o marcador de sessao anterior a janela fixado.
     * Sem crash no log, mostra as ultimas entradas e diz isso no
     * cabecalho. Mesmo teto de caracteres do recorte do erro; o
     * crash ancora (stack) nunca e cortado.
     */
    fun buildCrashDump(
        entries: List<InAppLogEntry>,
        headerLines: List<String>,
        maxWindowEntries: Int = ERROR_WINDOW_ENTRIES,
        maxChars: Int = ERROR_MAX_CHARS,
    ): String {
        if (entries.isEmpty()) {
            return (headerLines + listOf(
                "Crash log excerpt: no crash entry found in the log (log is empty).",
                "Entries: 0",
                "----",
            )).joinToString("\n")
        }
        val hasCrash = entries.any { it.tag == "App/Crash" }
        return buildWindowDump(
            entries = entries,
            headerLines = headerLines,
            maxWindowEntries = maxWindowEntries,
            maxChars = maxChars,
            anchorOf = { collapsed ->
                collapsed.indexOfLast { it.tag == "App/Crash" }
                    .takeIf { it >= 0 } ?: collapsed.lastIndex
            },
            excerptLabel = { included, total, omitted ->
                if (hasCrash) {
                    "Crash log excerpt: $included of $total entries " +
                        "(window around the most recent crash + session marker), " +
                        "$omitted omitted. Full log: Settings > Advanced > Debugging > Copy full log."
                } else {
                    "Crash log excerpt: no crash entry found in the log; " +
                        "showing the last entries ($included of $total), " +
                        "$omitted omitted. Full log: Settings > Advanced > Debugging > Copy full log."
                }
            },
            pinnedTags = setOf("App/Session"),
            includeOmittedErrors = false,
        )
    }

    private fun buildWindowDump(
        entries: List<InAppLogEntry>,
        headerLines: List<String>,
        maxWindowEntries: Int,
        maxChars: Int,
        anchorOf: (List<InAppLogEntry>) -> Int,
        excerptLabel: (included: Int, total: Int, omitted: Int) -> String,
        pinnedTags: Set<String>,
        includeOmittedErrors: Boolean,
    ): String {
        val collapsed = collapseConsecutiveDuplicates(entries)
        val collapsedCount = entries.size - collapsed.size
        if (collapsed.isEmpty()) {
            return (headerLines + listOf("Entries: 0", "----")).joinToString("\n")
        }

        val anchor = anchorOf(collapsed)
        var windowStart = maxOf(0, anchor - (maxWindowEntries - ENTRIES_AFTER_ERROR - 1))
        var windowEnd = minOf(collapsed.lastIndex, anchor + ENTRIES_AFTER_ERROR)
        // Completa a janela p/ tras ou p/ frente se um lado faltou.
        val missing = maxWindowEntries - (windowEnd - windowStart + 1)
        if (missing > 0) {
            windowStart = maxOf(0, windowStart - missing)
        }
        val stillMissing = maxWindowEntries - (windowEnd - windowStart + 1)
        if (stillMissing > 0) {
            windowEnd = minOf(collapsed.lastIndex, windowEnd + stillMissing)
        }

        fun pinnedBefore(start: Int): List<Int> =
            collapsed.indices
                .filter { index ->
                    index < start && collapsed[index].tag in pinnedTags
                }
                .takeLast(MAX_PINNED_MARKERS)

        fun assemble(start: Int): String {
            val pinned = pinnedBefore(start)
            val included = pinned.toSet() + (start..windowEnd).toSet()
            val omitted = collapsed.size - included.size
            val omittedErrors = if (includeOmittedErrors) {
                collapsed.indices
                    .filter { index ->
                        index !in included && collapsed[index].level == InAppLogLevel.Error
                    }
                    .takeLast(MAX_OMITTED_ERRORS_LISTED)
            } else {
                emptyList()
            }
            return buildString {
                headerLines.forEach { appendLine(it) }
                appendLine(excerptLabel(included.size, collapsed.size, omitted))
                if (collapsedCount > 0) {
                    appendLine("Repeated identical lines collapsed: $collapsedCount")
                }
                appendLine("----")
                var previousIndex = -1
                for (index in included.sorted()) {
                    if (previousIndex >= 0 && index > previousIndex + 1) {
                        appendLine("... (${index - previousIndex - 1} entries omitted) ...")
                    }
                    appendLine(collapsed[index].line)
                    previousIndex = index
                }
                if (omittedErrors.isNotEmpty()) {
                    appendLine("----")
                    appendLine("Recent errors outside the window (truncated):")
                    omittedErrors.forEach { index ->
                        val line = collapsed[index].line
                        appendLine(
                            if (line.length <= OMITTED_ERROR_LINE_CHARS) {
                                line
                            } else {
                                line.take(OMITTED_ERROR_LINE_CHARS) + "…"
                            },
                        )
                    }
                }
            }.trimEnd()
        }

        var text = assemble(windowStart)
        while (text.length > maxChars && windowStart < anchor) {
            windowStart++
            text = assemble(windowStart)
        }
        // Ainda grande (linhas longas depois do erro): corta o rabo,
        // mantendo o erro ancora e as entradas logo depois dele.
        while (text.length > maxChars && windowEnd > anchor + 5) {
            windowEnd--
            text = assemble(windowStart)
        }
        return text
    }
}
