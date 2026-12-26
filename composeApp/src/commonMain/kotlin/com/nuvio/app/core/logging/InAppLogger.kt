package com.nuvio.app.core.logging

import co.touchlab.kermit.LogWriter
import co.touchlab.kermit.Logger
import co.touchlab.kermit.Severity
import co.touchlab.kermit.platformLogWriter
import com.nuvio.app.core.build.AppVersionConfig
import kotlin.time.Clock
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

private const val DEFAULT_MAX_LOG_LINES = 3_000
private const val MAX_LOG_MESSAGE_CHARS = 2_000
private const val MAX_LOG_STACK_CHARS = 12_000

internal expect fun currentInAppLogTimestamp(): String

/** Rotulo curto da plataforma/aparelho p/ cabecalho do log (sem IP/conta). */
internal expect fun inAppLogPlatformLabel(): String

/**
 * Arquivo do log no aparelho. Implementacao por plataforma com teto e
 * rotacao; [append] com flush=true grava na hora (warn/error/crash), o
 * resto pode agrupar. Nada sobe sozinho: o arquivo so sai se a pessoa
 * copiar/compartilhar.
 */
internal expect object InAppLogPersistence {
    fun loadPreviousLines(): List<String>
    fun append(line: String, flush: Boolean)
    fun clear()
}

/** Handler de crash nao tratado (Android/desktop); iOS sem handler proprio. */
internal expect fun installInAppCrashHandler()

enum class InAppLogLevel(val label: String) {
    Debug("Debug"),
    Info("Info"),
    Warn("Warn"),
    Error("Error"),
}

data class InAppLogEntry(
    val timestamp: String,
    val level: InAppLogLevel,
    val tag: String,
    val category: String,
    val message: String,
    val line: String,
)

/**
 * Log do app mostrado em Configuracoes -> Avancado -> Depuracao.
 *
 * Completo o bastante p/ diagnosticar pelo relato: carimbo com data e
 * milissegundo, nivel, area, stack trace em warn/error com throwable,
 * ponte do Kermit (os Logger.withTag do app inteiro caem aqui, nao so
 * no logcat), sessao anterior carregada do arquivo e crash gravado com
 * stack antes do processo morrer.
 *
 * Privacidade: todo texto passa por [InAppLogRedaction] antes de ir pra
 * memoria ou pro arquivo — sem IP, token, chave, credencial de playlist,
 * MAC, conta ou config de addon no caminho da URL. O arquivo fica no
 * aparelho, com teto/rotação.
 *
 * Volume: [InAppLogDedupe] agrega repeticao identica/equivalente na
 * escrita com contagem (primeira ocorrencia sempre entra; erro,
 * transicao, Player, navegacao, sessao, crash e saude de addon nunca
 * sao agregados). Exportacao completa colapsa repeticao consecutiva
 * que tenha sobrado de sessao antiga; o copiar do erro e um recorte
 * ao redor do ultimo erro (ver [InAppLogExport]).
 */
object InAppLogger {
    val maxRetainedEntries: Int = DEFAULT_MAX_LOG_LINES

    private val maxLines = DEFAULT_MAX_LOG_LINES
    private val _entries = MutableStateFlow<List<InAppLogEntry>>(emptyList())
    private val _lines = MutableStateFlow<List<String>>(emptyList())

    val entries: StateFlow<List<InAppLogEntry>> = _entries.asStateFlow()

    /**
     * Backward-compatible text-only view for existing callers.
     */
    val lines: StateFlow<List<String>> = _lines.asStateFlow()

    @Volatile
    private var sessionInitialized = false

    private val logLock = SynchronizedObject()
    private val dedupe = InAppLogDedupe()

    /**
     * Uma vez por processo: carrega a sessao anterior do arquivo, instala
     * a ponte do Kermit e o handler de crash, e marca o comeco da sessao
     * com versao do app e plataforma. Chamado cedo no Android
     * (Application) e no AppGate nas outras plataformas.
     */
    fun initializeSession() {
        if (sessionInitialized) return
        sessionInitialized = true
        synchronized(logLock) { dedupe.clear() }
        runCatching { installInAppCrashHandler() }
        runCatching {
            Logger.setLogWriters(listOf(platformLogWriter(), KermitInAppLogWriter))
        }
        val previous = runCatching { InAppLogPersistence.loadPreviousLines() }
            .getOrDefault(emptyList())
        if (previous.isNotEmpty()) {
            val restored = parsePersistedEntries(previous)
            if (restored.isNotEmpty()) {
                _entries.update { current ->
                    val merged = (restored + current).takeLast(maxLines)
                    syncLines(merged)
                    merged
                }
            }
        }
        info(
            "App/Session",
            "Session started app=${AppVersionConfig.VERSION_NAME} (${AppVersionConfig.VERSION_CODE}) " +
                "platform=${inAppLogPlatformLabel()} previousEntries=${previous.size}",
        )
    }

    fun debug(tag: String, message: String) = log(InAppLogLevel.Debug, tag, message)
    fun info(tag: String, message: String) = log(InAppLogLevel.Info, tag, message)
    fun warn(tag: String, message: String) = log(InAppLogLevel.Warn, tag, message)
    fun error(tag: String, message: String) = log(InAppLogLevel.Error, tag, message)

    fun warn(tag: String, message: String, throwable: Throwable?) =
        log(InAppLogLevel.Warn, tag, message, throwable)

    fun error(tag: String, message: String, throwable: Throwable?) =
        log(InAppLogLevel.Error, tag, message, throwable)

    fun log(level: InAppLogLevel, tag: String, message: String) {
        log(level, tag, message, throwable = null)
    }

    fun log(level: InAppLogLevel, tag: String, message: String, throwable: Throwable?) {
        val fullMessage = InAppLogRedaction.redact(message.trim())
        if (fullMessage.isEmpty() && throwable == null) return
        val trimmedMessage = if (fullMessage.length <= MAX_LOG_MESSAGE_CHARS) {
            fullMessage
        } else {
            fullMessage.take(MAX_LOG_MESSAGE_CHARS) + "… (+${fullMessage.length - MAX_LOG_MESSAGE_CHARS} chars)"
        }
        val stack = throwable?.let { error ->
            val text = InAppLogRedaction.redact(error.stackTraceToString().trim())
            if (text.length <= MAX_LOG_STACK_CHARS) {
                text
            } else {
                text.take(MAX_LOG_STACK_CHARS) + "\n… (stack truncated)"
            }
        }
        val body = when {
            stack.isNullOrEmpty() -> trimmedMessage
            trimmedMessage.isEmpty() -> stack
            else -> "$trimmedMessage\n$stack"
        }

        val timestamp = currentInAppLogTimestamp()
        val safeTag = InAppLogRedaction.redact(tag.trim()).ifEmpty { "App" }
        synchronized(logLock) {
            val decision = dedupe.onEntry(
                level = level,
                tag = safeTag,
                message = trimmedMessage,
                hasThrowable = throwable != null,
                nowMs = Clock.System.now().toEpochMilliseconds(),
                timestampLabel = timestamp,
            )
            decision.summariesBefore.forEach { summary ->
                writeEntryLocked(summary.level, summary.tag, summary.message, timestamp)
            }
            if (decision.writeEntry) {
                writeEntryLocked(level, safeTag, body, timestamp)
            }
        }
    }

    /** Escreve sem passar pelo dedupe. Chamador segura [logLock]. */
    private fun writeEntryLocked(
        level: InAppLogLevel,
        tag: String,
        body: String,
        timestamp: String,
    ) {
        val line = buildString {
            append(timestamp)
            append(" [")
            append(level.label)
            append("] [")
            append(tag)
            append("] ")
            append(body)
        }
        appendEntry(
            InAppLogEntry(
                timestamp = timestamp,
                level = level,
                tag = tag,
                category = deriveCategory(tag),
                message = body,
                line = line,
            ),
        )
        runCatching {
            InAppLogPersistence.append(
                line = line,
                flush = level == InAppLogLevel.Warn || level == InAppLogLevel.Error,
            )
        }
    }

    /**
     * Fecha os resumos de repeticao pendentes como linhas do log.
     * Chamado na exportacao/copia e ao abrir o visualizador, p/ a
     * contagem aparecer; repeticao futura volta a contar do zero.
     */
    fun flushPendingSummaries() {
        synchronized(logLock) {
            val timestamp = currentInAppLogTimestamp()
            dedupe.flushSuppressed().forEach { summary ->
                writeEntryLocked(summary.level, summary.tag, summary.message, timestamp)
            }
        }
    }

    /**
     * Crash nao tratado: grava com stack e flush imediato antes de o
     * handler original encerrar o processo. Na proxima abertura a sessao
     * anterior (com o crash) volta pro visualizador.
     */
    fun logCrash(threadName: String, throwable: Throwable) {
        log(
            InAppLogLevel.Error,
            "App/Crash",
            "Uncaught exception thread=$threadName",
            throwable,
        )
    }

    fun logMpv(platform: String, prefix: String, level: String, message: String) {
        val normalizedLevel = when (level.trim().lowercase()) {
            "fatal", "error" -> InAppLogLevel.Error
            "warn", "warning" -> InAppLogLevel.Warn
            "info", "status" -> InAppLogLevel.Info
            else -> InAppLogLevel.Debug
        }
        val tag = buildString {
            append("MPV")
            val safePlatform = platform.trim()
            if (safePlatform.isNotEmpty()) {
                append('/')
                append(safePlatform)
            }
            val safePrefix = prefix.trim()
            if (safePrefix.isNotEmpty()) {
                append('/')
                append(safePrefix)
            }
        }
        log(normalizedLevel, tag, message)
    }

    fun redactUrl(url: String?, maxLength: Int = 180): String =
        InAppLogRedaction.redactUrl(url, maxLength)

    /** Texto qualquer seguro p/ log (mesma redacao aplicada a toda linha). */
    fun redact(text: String): String = InAppLogRedaction.redact(text)

    fun headerKeys(headers: Map<String, String>?): String {
        val keys = headers.orEmpty().keys
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .sortedBy { it.lowercase() }
        return keys.joinToString(separator = ",").ifBlank { "none" }
    }

    fun throwableSummary(error: Throwable): String {
        val type = error::class.simpleName ?: "Throwable"
        val message = error.message?.trim().orEmpty()
        return InAppLogRedaction.redact(if (message.isBlank()) type else "$type: $message")
    }

    fun dump(): String {
        flushPendingSummaries()
        return InAppLogExport.collapseConsecutiveDuplicates(entries.value)
            .joinToString(separator = "\n") { it.line }
    }

    private fun headerLines(): List<String> = listOf(
        "Nuvio Advanced log",
        "App: ${AppVersionConfig.VERSION_NAME} (${AppVersionConfig.VERSION_CODE})",
        "Platform: ${inAppLogPlatformLabel()}",
        "Exported: ${currentInAppLogTimestamp()}",
    )

    /** Log completo com cabecalho, pronto p/ colar/compartilhar. */
    fun dumpWithHeader(): String {
        flushPendingSummaries()
        val current = entries.value
        val collapsed = InAppLogExport.collapseConsecutiveDuplicates(current)
        return buildString {
            headerLines().forEach { appendLine(it) }
            appendLine(
                "Entries: ${current.size} (session + previous, redacted: " +
                    "no IP/token/playlist credential/account/addon config)",
            )
            if (collapsed.size < current.size) {
                appendLine(
                    "Repeated identical lines collapsed: ${current.size - collapsed.size}",
                )
            }
            appendLine("----")
            append(collapsed.joinToString(separator = "\n") { it.line })
        }
    }

    /**
     * Recorte p/ o "Copiar log do erro": janela ao redor do ultimo
     * erro + sessao/crash, com o que foi omitido dito no cabecalho.
     * O log completo continua em [dumpWithHeader].
     */
    fun dumpForError(): String {
        flushPendingSummaries()
        return InAppLogExport.buildErrorDump(entries.value, headerLines())
    }

    /**
     * Recorte p/ o botao temporario na selecao de perfis: janela ao
     * redor do crash mais recente (ou ultimas entradas, sem crash),
     * com cabecalho de sessao/versao. O log completo continua em
     * [dumpWithHeader].
     */
    fun dumpForCrash(): String {
        flushPendingSummaries()
        return InAppLogExport.buildCrashDump(entries.value, headerLines())
    }

    fun clear() {
        synchronized(logLock) {
            dedupe.clear()
            _entries.value = emptyList()
            syncLines(emptyList())
            runCatching { InAppLogPersistence.clear() }
        }
    }

    private fun appendEntry(entry: InAppLogEntry) {
        _entries.update { current ->
            val updated = if (current.size < maxLines) {
                current + entry
            } else {
                current.drop(current.size - maxLines + 1) + entry
            }
            syncLines(updated)
            updated
        }
    }

    private fun syncLines(entries: List<InAppLogEntry>) {
        _lines.value = entries.map { it.line }
    }

    /**
     * Reconstroi entradas do arquivo: linha com carimbo abre entrada nova,
     * o resto (stack trace) continua a anterior. Formato antigo
     * (HH:mm:ss) tambem e aceito.
     */
    private fun parsePersistedEntries(lines: List<String>): List<InAppLogEntry> {
        val entries = mutableListOf<InAppLogEntry>()
        for (stored in lines) {
            // Re-redige na leitura: linha gravada por versao anterior a
            // uma correcao de redacao nao volta com segredo.
            val raw = InAppLogRedaction.redact(stored)
            val match = persistedLineRegex.matchEntire(raw)
            if (match != null) {
                val (timestamp, levelLabel, tag, message) = match.destructured
                val level = InAppLogLevel.values().firstOrNull { it.label == levelLabel }
                    ?: InAppLogLevel.Info
                entries += InAppLogEntry(
                    timestamp = timestamp,
                    level = level,
                    tag = tag,
                    category = deriveCategory(tag),
                    message = message,
                    line = raw,
                )
            } else if (entries.isNotEmpty() && raw.isNotBlank()) {
                val last = entries.last()
                entries[entries.lastIndex] = last.copy(
                    message = last.message + "\n" + raw,
                    line = last.line + "\n" + raw,
                )
            }
        }
        return entries.takeLast(maxLines)
    }

    private val persistedLineRegex = Regex(
        """^(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}(?:\.\d{3})?|\d{2}:\d{2}:\d{2}) \[(Debug|Info|Warn|Error)\] \[([^\]]+)\] (.*)$""",
    )

    private fun deriveCategory(tag: String): String {
        val root = tag.substringBefore('/').substringBefore(':').trim()
        val normalized = root.lowercase()
        return when {
            normalized.startsWith("player") -> "Player"
            normalized.startsWith("livetv") || normalized.startsWith("live") -> "LiveTV"
            normalized.startsWith("stream") || normalized.startsWith("smartstream") -> "Streams"
            normalized.startsWith("addon") -> "Addon"
            normalized in setOf("mpv", "exoplayer", "p2p", "pip") -> "Player"
            normalized == "debrid" -> "Streams"
            normalized in setOf("plugins", "plugin", "pluginruntime") -> "Plugin"
            normalized in setOf("metadata", "tmdb", "mdblist", "trakt", "simkl") -> "Metadata"
            normalized in setOf("network", "http", "datasource", "supabase") -> "Network"
            normalized == "sports" -> "LiveTV"
            normalized in setOf("navigation", "nav") -> "Navigation"
            normalized in setOf(
                "app", "application", "deeplink", "sync", "auth", "profile",
            ) -> "App"
            else -> root.toTitleCaseOrDefault("Other")
        }
    }

    private fun String.toTitleCaseOrDefault(default: String): String {
        val value = trim()
        if (value.isEmpty()) return default
        return value.take(1).uppercase() + value.drop(1).lowercase()
    }
}

/**
 * Ponte do Kermit: os Logger.withTag espalhados pelo app (player,
 * failover, sync, auth...) tambem caem no log do app, com stack quando
 * ha throwable. Verbose fica fora p/ nao pesar.
 */
private object KermitInAppLogWriter : LogWriter() {
    override fun isLoggable(tag: String, severity: Severity): Boolean =
        severity >= Severity.Debug

    override fun log(severity: Severity, message: String, tag: String, throwable: Throwable?) {
        val level = when (severity) {
            Severity.Verbose, Severity.Debug -> InAppLogLevel.Debug
            Severity.Info -> InAppLogLevel.Info
            Severity.Warn -> InAppLogLevel.Warn
            Severity.Error, Severity.Assert -> InAppLogLevel.Error
        }
        InAppLogger.log(level, tag.ifBlank { "App" }, message, throwable)
    }
}

/**
 * Small Swift/Java friendly facade. Swift calls this as InAppLogBridge.shared.*
 * from MPVPlayerBridge.swift.
 */
object InAppLogBridge {
    fun debug(tag: String, message: String) = InAppLogger.debug(tag, message)
    fun info(tag: String, message: String) = InAppLogger.info(tag, message)
    fun warn(tag: String, message: String) = InAppLogger.warn(tag, message)
    fun error(tag: String, message: String) = InAppLogger.error(tag, message)

    fun mpv(platform: String, prefix: String, level: String, message: String) {
        InAppLogger.logMpv(platform = platform, prefix = prefix, level = level, message = message)
    }
}
