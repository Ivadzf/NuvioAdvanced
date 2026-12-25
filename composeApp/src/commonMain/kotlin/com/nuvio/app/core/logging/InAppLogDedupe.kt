package com.nuvio.app.core.logging

/** Linha de resumo gerada pelo dedupe (ja redigida, pronta p/ escrever). */
internal data class InAppLogSummary(
    val level: InAppLogLevel,
    val tag: String,
    val message: String,
)

/**
 * Enxuga o log na escrita, sem perder transicao nem erro.
 *
 * Mecanismo: a primeira ocorrencia de uma linha repetivel entra na hora
 * (memoria + arquivo). Repeticoes identicas ou equivalentes dentro da
 * janela nao entram; sao contadas e viram uma linha de resumo
 * ("... repeated N more times, M total, last ...") emitida quando a
 * janela expira, antes de um warn/error novo, ou na exportacao/copia.
 * Se o app morrer com resumo pendente, a primeira ocorrencia e o crash
 * estao no arquivo; so a contagem se perde.
 *
 * O que nunca e agregado: Error (sempre entra, com stack), warn fora
 * dos padroes conhecidos, linha com throwable, Player/MPV (fallback,
 * retry de motor, buffering), Navigation (aba), App/Session, App/Crash
 * e Addons/Health (transicoes da frente de saude). Erro/transicao de
 * uma familia conhecida (manifest que falhou, fallback que carregou,
 * fonte assistida que trocou) fecha o resumo pendente daquela familia
 * e a proxima ocorrencia volta a entrar como primeira.
 *
 * Equivalencias alem do identico, so onde o spam foi visto no log real:
 * fallback TMDB vazio/buscando agrega por tipo com amostra de ids, e
 * manifest refresh success do mesmo addon agrega pela sessao inteira.
 * O resto (Watched publish/activation identicos, Sync foreground,
 * linhas Info/Debug identicas em geral) agrega o identico numa janela
 * curta; mudou qualquer campo, e transicao e entra.
 */
internal class InAppLogDedupe {

    internal data class Decision(
        val writeEntry: Boolean,
        val summariesBefore: List<InAppLogSummary>,
    )

    private data class Classification(
        val key: String,
        val windowMs: Long,
        val sessionScoped: Boolean = false,
        val summaryBase: String,
        val sample: String? = null,
        val sampleLabel: String? = null,
    )

    private class Pending(
        val classification: Classification,
        val level: InAppLogLevel,
        val tag: String,
        var suppressed: Int = 0,
        var lastSeenMs: Long,
        var lastTimestampLabel: String,
        val samples: MutableList<String> = mutableListOf(),
    )

    private val pending = linkedMapOf<String, Pending>()

    fun onEntry(
        level: InAppLogLevel,
        tag: String,
        message: String,
        hasThrowable: Boolean,
        nowMs: Long,
        timestampLabel: String,
    ): Decision {
        val summaries = mutableListOf<InAppLogSummary>()

        // Janela vencida fecha o resumo antes da linha atual.
        val expiredKeys = pending.entries
            .filter { (_, entry) ->
                !entry.classification.sessionScoped &&
                    nowMs - entry.lastSeenMs > entry.classification.windowMs
            }
            .map { it.key }
        for (key in expiredKeys) {
            pending.remove(key)?.let { entry ->
                summaryOf(entry)?.let { summaries += it }
            }
        }

        // Transicao/erro de familia conhecida fecha o pendente dela.
        summaries += closeFamilyForTransition(level, tag, message)

        val classification = classify(level, tag, message, hasThrowable)
        if (classification == null) {
            // Warn/error novo sempre entra, com os resumos pendentes
            // antes dele p/ o contexto nao ficar pela metade. Pendente
            // sem repeticao continua valendo (ex.: manifest success da
            // sessao nao volta a repetir so porque houve um warn alheio).
            if (level == InAppLogLevel.Warn || level == InAppLogLevel.Error) {
                summaries += flushSuppressed()
            }
            return Decision(writeEntry = true, summariesBefore = summaries)
        }

        val existing = pending[classification.key]
        if (existing != null) {
            existing.suppressed += 1
            existing.lastSeenMs = nowMs
            existing.lastTimestampLabel = timestampLabel
            classification.sample?.let { sample ->
                if (sample !in existing.samples && existing.samples.size < MAX_SAMPLES) {
                    existing.samples += sample
                }
            }
            return Decision(writeEntry = false, summariesBefore = summaries)
        }

        if (pending.size >= MAX_PENDING_KEYS) {
            val oldestKey = pending.keys.first()
            pending.remove(oldestKey)?.let { entry ->
                summaryOf(entry)?.let { summaries += it }
            }
        }
        pending[classification.key] = Pending(
            classification = classification,
            level = level,
            tag = tag,
            lastSeenMs = nowMs,
            lastTimestampLabel = timestampLabel,
            samples = classification.sample?.let { mutableListOf(it) } ?: mutableListOf(),
        )
        return Decision(writeEntry = true, summariesBefore = summaries)
    }

    /**
     * Resumos do que ja repetiu, p/ exportacao/copia e abertura do
     * visualizador. Pendente sem repeticao fica valendo.
     */
    fun flushSuppressed(): List<InAppLogSummary> {
        val ready = pending.entries.filter { it.value.suppressed > 0 }
        val summaries = ready.mapNotNull { summaryOf(it.value) }
        ready.forEach { pending.remove(it.key) }
        return summaries
    }

    fun clear() {
        pending.clear()
    }

    private fun summaryOf(entry: Pending): InAppLogSummary? {
        if (entry.suppressed <= 0) return null
        val total = entry.suppressed + 1
        val base = entry.classification.summaryBase.let {
            if (it.length <= MAX_SUMMARY_BASE_CHARS) it else it.take(MAX_SUMMARY_BASE_CHARS) + "…"
        }
        val samplesText = if (entry.samples.isNotEmpty() && entry.classification.sampleLabel != null) {
            "; ${entry.classification.sampleLabel}: ${entry.samples.joinToString(", ")}"
        } else {
            ""
        }
        return InAppLogSummary(
            level = entry.level,
            tag = entry.tag,
            message = "$base " +
                "(repeated ${entry.suppressed} more times, $total total, " +
                "last ${entry.lastTimestampLabel}$samplesText)",
        )
    }

    private fun closeFamilyForTransition(
        level: InAppLogLevel,
        tag: String,
        message: String,
    ): List<InAppLogSummary> {
        val keysToClose = when {
            // Manifest falhou: o proximo success e recuperacao, entra.
            tag == "Addons/Manifest" && message.startsWith("refresh failed") ->
                listOfNotNull(extractUrlToken(message)?.let { "manifest-success:$it" })
            // Saude marcou falha de manifest do addon: idem.
            tag == "Addons/Health" && "kind=manifest" in message &&
                "recovered" !in message ->
                listOfNotNull(
                    extractAfter(message, "addon=")?.substringBefore(' ')
                        ?.let { "manifest-success:$it" },
                )
            // Fallback carregou: fecha o vazio/buscando daquele tipo.
            tag == "Metadata/TMDB" && message.startsWith("Standalone fallback loaded") -> {
                val type = extractAfter(message, "type=")?.substringBefore(' ')
                if (type == null) {
                    emptyList()
                } else {
                    listOf("tmdb-fetch:$type", "tmdb-empty:$type")
                }
            }
            // Fonte assistida trocou: activation unchanged volta a contar.
            tag == "WatchedRepository" && message.startsWith("Watched source activated") ->
                pending.keys.filter { it.startsWith("watched-unchanged:") }
            else -> emptyList()
        }
        if (keysToClose.isEmpty()) return emptyList()
        return keysToClose.mapNotNull { key ->
            pending.remove(key)?.let { summaryOf(it) }
        }
    }

    private fun classify(
        level: InAppLogLevel,
        tag: String,
        message: String,
        hasThrowable: Boolean,
    ): Classification? {
        if (hasThrowable || level == InAppLogLevel.Error) return null
        if (isExcludedTag(tag)) return null

        // Padroes conhecidos (warn incluso so aqui).
        if (tag == "Metadata/TMDB") {
            val type = extractAfter(message, "type=")?.substringBefore(' ')
            val id = extractAfter(message, "id=")?.substringBefore(' ')
            when {
                message.startsWith("Fetching standalone fallback meta") && type != null ->
                    return Classification(
                        key = "tmdb-fetch:$type",
                        windowMs = TMDB_WINDOW_MS,
                        summaryBase = "Fetching standalone fallback meta type=$type",
                        sample = id,
                        sampleLabel = "sample ids",
                    )
                message.startsWith("Standalone fallback returned empty") && type != null ->
                    return Classification(
                        key = "tmdb-empty:$type",
                        windowMs = TMDB_WINDOW_MS,
                        summaryBase = "Standalone fallback returned empty type=$type",
                        sample = id,
                        sampleLabel = "sample ids",
                    )
            }
        }
        if (tag == "Addons/Manifest" && message.startsWith("refresh success")) {
            val url = extractUrlToken(message)
            if (url != null) {
                return Classification(
                    key = "manifest-success:$url",
                    windowMs = 0L,
                    sessionScoped = true,
                    summaryBase = message,
                )
            }
        }
        if (tag == "WatchedRepository" &&
            message.startsWith("Watched source activation unchanged")
        ) {
            return Classification(
                key = "watched-unchanged:$message",
                windowMs = WATCHED_WINDOW_MS,
                summaryBase = message,
            )
        }
        if (tag == "WatchedRepository" && message.startsWith("Watched publish")) {
            return Classification(
                key = "watched-publish:$message",
                windowMs = WATCHED_WINDOW_MS,
                summaryBase = message,
            )
        }
        if (tag == "Sync/Foreground" || tag == "App/Foreground") {
            return Classification(
                key = "foreground:$tag:$message",
                windowMs = FOREGROUND_WINDOW_MS,
                summaryBase = message,
            )
        }

        // Warn fora dos padroes: sempre entra.
        if (level == InAppLogLevel.Warn) return null

        // Info/Debug identicos em janela curta.
        return Classification(
            key = "identical:${level.label}:$tag:$message",
            windowMs = IDENTICAL_WINDOW_MS,
            summaryBase = message,
        )
    }

    private fun isExcludedTag(tag: String): Boolean =
        tag == "Navigation" ||
            tag == "App/Session" ||
            tag == "App/Crash" ||
            tag == "App/DeepLink" ||
            tag == "Addons/Health" ||
            // Player inteiro fora: SourceFallback, EngineRetry, Cast,
            // buffering e qualidade sao diagnostico de reproducao.
            tag.startsWith("Player") ||
            tag == "ExoPlayer" ||
            tag == "MPV" ||
            tag.startsWith("MPV/")

    /** url=<redigida> no fim da linha (success) ou antes de ": erro" (failed). */
    private fun extractUrlToken(message: String): String? {
        val rest = extractAfter(message, "url=") ?: return null
        return rest.substringBefore(' ').removeSuffix(":").ifEmpty { null }
    }

    private fun extractAfter(message: String, marker: String): String? {
        val index = message.indexOf(marker)
        if (index < 0) return null
        return message.drop(index + marker.length).trim().ifEmpty { null }
    }

    private companion object {
        const val MAX_PENDING_KEYS = 512
        const val MAX_SAMPLES = 3
        const val MAX_SUMMARY_BASE_CHARS = 320
        const val IDENTICAL_WINDOW_MS = 5 * 60_000L
        const val FOREGROUND_WINDOW_MS = 15 * 60_000L
        const val WATCHED_WINDOW_MS = 30 * 60_000L
        const val TMDB_WINDOW_MS = 30 * 60_000L
    }
}
