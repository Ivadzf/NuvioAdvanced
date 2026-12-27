package com.nuvio.app.features.livetv

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.features.downloads.DownloadsRepository
import com.nuvio.app.features.downloads.LiveRecordingSourceKind
import com.nuvio.app.features.downloads.RECORDING_MAX_CONCURRENT
import com.nuvio.app.features.downloads.RecordingAlternateSource
import com.nuvio.app.features.downloads.RecordingStartResult
import com.nuvio.app.features.downloads.liveRecordingSourceKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

// Frente 6 do Lote 2 (2026-12-26): gravar por regras (Tuvora),
// reusando a gravacao atual inteira (circulo vermelho, ate o fim do
// programa, tetos 6h/8GB/500MB, max 2 simultaneas, failover p/ copia
// reserva com aviso, sobrevive a sair do player — e um item comum de
// Downloads, iniciado pelo mesmo enqueueRecording do player).
//
// A regra casa pelo nome no EPG, num canal especifico (identidade
// estavel do organizador) ou em qualquer canal, nos dias escolhidos,
// comecando X min antes e terminando X min depois. "So episodios
// novos" so grava com marcador explicito de estreia/novo no EPG —
// sem marcador, nao inventa: nao grava. Teto da regra conta as
// gravacoes disparadas por ela.
//
// Disparo: com o app aberto, um vigia confere a cada 30s. No Android,
// alarme exato (mesmo padrao dos lembretes) acorda o processo e o
// receiver tenta iniciar pelo mesmo caminho; fabricante/Doze/
// permissao podem atrasar ou barrar, e ai a regra perdida vira aviso
// visivel na lista de regras (nunca some em silencio). No iOS a
// gravacao de canal nao existe hoje, entao regra nao dispara.
// Conflito com as 2 simultaneas: a ocorrencia espera em fila visivel
// ate o fim do programa e nunca derruba gravacao em curso; se nao
// abrir vaga, vira aviso de perdida.

internal enum class LiveTvRecordingRuleMatch {
    Exact,
    Contains,
}

internal data class LiveTvRecordingRule(
    val id: String,
    val programTitle: String,
    val match: LiveTvRecordingRuleMatch = LiveTvRecordingRuleMatch.Contains,
    /** Chaves estaveis do canal; vazio = qualquer canal. */
    val channelKeys: Set<String> = emptySet(),
    val channelName: String = "",
    /** 1=segunda .. 7=domingo (dia local do inicio); vazio = todos. */
    val weekdays: Set<Int> = emptySet(),
    val startEarlyMinutes: Int = 0,
    val endLateMinutes: Int = 0,
    val onlyNewEpisodes: Boolean = false,
    /** Teto de gravacoes disparadas pela regra; null = sem teto. */
    val maxRecordings: Int? = null,
    val recordedCount: Int = 0,
    val isEnabled: Boolean = true,
    val createdAtMillis: Long = 0L,
) {
    val isAnyChannel: Boolean get() = channelKeys.isEmpty()
    val isExhausted: Boolean get() = maxRecordings != null && recordedCount >= maxRecordings
}

internal data class LiveTvRecordingOccurrence(
    val ruleId: String,
    val channel: LiveTvChannel,
    val program: LiveTvEpgProgram,
    val recordStartMillis: Long,
    val recordUntilMillis: Long,
) {
    /**
     * Identidade da ocorrencia p/ nao disparar duas vezes. Regra de
     * qualquer canal: mesmo programa no mesmo horario em varios
     * canais e uma ocorrencia so (grava um canal).
     */
    fun key(anyChannel: Boolean): String = if (anyChannel) {
        "$ruleId|any|${normalizeLiveTvSearchText(program.title)}|${program.startMillis}"
    } else {
        "$ruleId|${liveTvChannelOrganizerKey(channel)}|${program.startMillis}"
    }
}

internal object LiveTvRecordingRuleNotice {
    const val STARTED = "started"
    const val WAITING_LIMIT = "waiting_limit"
    const val ALREADY_RECORDING = "already_recording"
    const val MISSED_LIMIT = "missed_limit"
    const val MISSED_STORAGE = "missed_storage"
    const val MISSED_UNSUPPORTED = "missed_unsupported"
    const val MISSED_DRM = "missed_drm"
    const val MISSED_CHANNEL = "missed_channel"
    const val MISSED_WINDOW = "missed_window"
}

internal data class LiveTvRecordingRuleNoticeEntry(
    val code: String,
    val programTitle: String,
    val channelName: String,
    val atMillis: Long,
)

internal data class LiveTvRecordingPending(
    val occurrenceKey: String,
    val ruleId: String,
    val programTitle: String,
    val channelName: String,
    val recordUntilMillis: Long,
)

internal data class LiveTvRecordingRulesState(
    val rules: List<LiveTvRecordingRule> = emptyList(),
    val pending: List<LiveTvRecordingPending> = emptyList(),
    val notices: List<LiveTvRecordingRuleNoticeEntry> = emptyList(),
)

/** Dia da semana ISO (1=segunda..7=domingo) do instante no fuso dado. */
internal fun liveTvIsoWeekday(epochMillis: Long, timeZone: TimeZone): Int =
    Instant.fromEpochMilliseconds(epochMillis)
        .toLocalDateTime(timeZone)
        .dayOfWeek.ordinal + 1

internal fun liveTvRecordingTitleMatches(
    rule: LiveTvRecordingRule,
    programTitle: String,
): Boolean {
    val wanted = normalizeLiveTvSearchText(rule.programTitle)
    if (wanted.isEmpty()) return false
    val actual = normalizeLiveTvSearchText(programTitle)
    return when (rule.match) {
        LiveTvRecordingRuleMatch.Exact -> actual == wanted
        LiveTvRecordingRuleMatch.Contains -> actual.contains(wanted)
    }
}

private val liveTvNewEpisodeMarkers = listOf(
    "novo episodio", "episodio novo", "novo capitulo", "capitulo novo",
    "estreia", "new episode", "premiere", "brand new",
)
private val liveTvRerunMarkers = listOf(
    "reprise", "rerun", "repeat", "replay",
)

/**
 * O EPG diz explicitamente que e episodio novo/estreia? Marcador de
 * reprise vence. Sem marcador nenhum, false — a regra "so novos"
 * nao grava no escuro.
 */
internal fun liveTvProgramIsMarkedNew(program: LiveTvEpgProgram): Boolean {
    val text = normalizeLiveTvSearchText(
        listOfNotNull(program.title, program.description, program.category)
            .joinToString(separator = " "),
    )
    if (liveTvRerunMarkers.any { marker -> text.contains(marker) }) return false
    return liveTvNewEpisodeMarkers.any { marker -> text.contains(marker) }
}

/**
 * Ocorrencias da regra na grade atual, em ordem de inicio. Canal
 * oculto pelo organizador continua gravando (ocultar e so do guia).
 */
internal fun liveTvRecordingOccurrences(
    rule: LiveTvRecordingRule,
    channels: List<LiveTvChannel>,
    epgPrograms: Map<String, List<LiveTvEpgProgram>>,
    timeZone: TimeZone = TimeZone.currentSystemDefault(),
): List<LiveTvRecordingOccurrence> {
    if (!rule.isEnabled || rule.isExhausted) return emptyList()
    val candidates = if (rule.isAnyChannel) {
        channels
    } else {
        channels.filter { channel ->
            liveTvChannelOrganizerKeys(channel).any { it in rule.channelKeys }
        }
    }
    val occurrences = mutableListOf<LiveTvRecordingOccurrence>()
    for (channel in candidates) {
        val programs = epgPrograms[channel.id].orEmpty()
        for (program in programs) {
            if (!liveTvRecordingTitleMatches(rule, program.title)) continue
            if (rule.weekdays.isNotEmpty() &&
                liveTvIsoWeekday(program.startMillis, timeZone) !in rule.weekdays
            ) {
                continue
            }
            if (rule.onlyNewEpisodes && !liveTvProgramIsMarkedNew(program)) continue
            occurrences += LiveTvRecordingOccurrence(
                ruleId = rule.id,
                channel = channel,
                program = program,
                recordStartMillis = program.startMillis -
                    rule.startEarlyMinutes.coerceIn(0, 120) * 60_000L,
                recordUntilMillis = program.endMillis +
                    rule.endLateMinutes.coerceIn(0, 180) * 60_000L,
            )
        }
    }
    val sorted = occurrences.sortedWith(
        compareBy<LiveTvRecordingOccurrence> { it.recordStartMillis }
            .thenBy { it.channel.name.lowercase() },
    )
    return if (rule.isAnyChannel) {
        sorted.distinctBy { occurrence -> occurrence.key(anyChannel = true) }
    } else {
        sorted.distinctBy { occurrence -> occurrence.key(anyChannel = false) }
    }
}

/** Proxima ocorrencia que ainda nao disparou (p/ mostrar na lista). */
internal fun liveTvNextRecordingOccurrence(
    rule: LiveTvRecordingRule,
    channels: List<LiveTvChannel>,
    epgPrograms: Map<String, List<LiveTvEpgProgram>>,
    firedKeys: Set<String>,
    nowMillis: Long,
    timeZone: TimeZone = TimeZone.currentSystemDefault(),
): LiveTvRecordingOccurrence? =
    liveTvRecordingOccurrences(rule, channels, epgPrograms, timeZone)
        .firstOrNull { occurrence ->
            occurrence.recordUntilMillis > nowMillis &&
                occurrence.key(rule.isAnyChannel) !in firedKeys
        }

/** Plataforma agenda o proximo disparo (Android: alarme exato). */
internal expect object LiveTvRecordingRulePlatform {
    /** [triggerMillis] null cancela. Retorna se conseguiu agendar. */
    fun scheduleNext(triggerMillis: Long?): Boolean
}

internal object LiveTvRecordingRulesRepository {
    private val _state = MutableStateFlow(LiveTvRecordingRulesState())
    val state: StateFlow<LiveTvRecordingRulesState> = _state.asStateFlow()

    private var hasLoaded = false
    private var firedKeys: Set<String> = emptySet()
    private var loopStarted = false
    private var lastEpgRequestAtMillis = 0L
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun ensureLoaded() {
        if (hasLoaded) return
        hasLoaded = true
        // Blob de regras corrompido/storage que falha: abre sem
        // regras (log), nunca derruba abertura nem troca de perfil.
        // O blob gravado nao e sobrescrito aqui.
        val decoded = runCatching {
            decodeLiveTvRecordingRules(LiveTvStorage.loadRecordingRulesBlob().orEmpty())
        }.onFailure { error ->
            InAppLogger.warn("LiveTvRecordingRules", "rules load failed: ${error::class.simpleName}")
        }.getOrDefault(LiveTvRecordingRulesBlob())
        firedKeys = decoded.firedKeys
        _state.value = LiveTvRecordingRulesState(
            rules = decoded.rules,
            notices = decoded.notices,
        )
        if (!loopStarted) {
            loopStarted = true
            scope.launch {
                while (true) {
                    runCatching { tick() }.onFailure { error ->
                        if (error is CancellationException) throw error
                        InAppLogger.warn("LiveTvRecordingRules", "tick failed: ${error::class.simpleName}")
                    }
                    delay(30_000L)
                }
            }
        }
        scope.launch { runCatching { tick() } }
    }

    /** Troca de perfil: regras sao do perfil; recarrega e reagenda. */
    fun onProfileChanged() {
        hasLoaded = false
        firedKeys = emptySet()
        _state.value = LiveTvRecordingRulesState()
        ensureLoaded()
    }

    /** Chamado pelo alarme/boot (Android) e ao abrir a lista de regras. */
    fun wake() {
        ensureLoaded()
        scope.launch { runCatching { tick() } }
    }

    fun upsertRule(rule: LiveTvRecordingRule) {
        ensureLoaded()
        val rules = _state.value.rules
        val updated = if (rules.any { it.id == rule.id }) {
            rules.map { current -> if (current.id == rule.id) rule else current }
        } else {
            rules + rule
        }
        _state.value = _state.value.copy(rules = updated)
        persist()
        wake()
    }

    fun deleteRule(ruleId: String) {
        ensureLoaded()
        _state.value = _state.value.copy(
            rules = _state.value.rules.filterNot { it.id == ruleId },
            pending = _state.value.pending.filterNot { it.ruleId == ruleId },
        )
        persist()
        wake()
    }

    fun setRuleEnabled(ruleId: String, enabled: Boolean) {
        ensureLoaded()
        _state.value = _state.value.copy(
            rules = _state.value.rules.map { rule ->
                if (rule.id == ruleId) rule.copy(isEnabled = enabled) else rule
            },
        )
        persist()
        wake()
    }

    fun clearNotices() {
        ensureLoaded()
        _state.value = _state.value.copy(notices = emptyList())
        persist()
    }

    fun nextOccurrence(rule: LiveTvRecordingRule, nowMillis: Long): LiveTvRecordingOccurrence? {
        val live = LiveTvRepository.uiState.value
        return liveTvNextRecordingOccurrence(
            rule = rule,
            channels = live.channels,
            epgPrograms = live.epgPrograms,
            firedKeys = firedKeys,
            nowMillis = nowMillis,
        )
    }

    private suspend fun tick() = mutex.withLock {
        ensureLoaded()
        val rules = _state.value.rules.filter { it.isEnabled && !it.isExhausted }
        if (rules.isEmpty()) {
            LiveTvRecordingRulePlatform.scheduleNext(null)
            if (_state.value.pending.isNotEmpty()) {
                _state.value = _state.value.copy(pending = emptyList())
            }
            return@withLock
        }
        LiveTvRepository.ensureChannelsLoaded()
        val nowMillis = Clock.System.now().toEpochMilliseconds()
        maybeRefreshEpg(nowMillis)
        val live = LiveTvRepository.uiState.value
        val channels = live.channels
        val pending = mutableListOf<LiveTvRecordingPending>()
        var changed = false

        for (rule in rules) {
            val occurrences = liveTvRecordingOccurrences(rule, channels, live.epgPrograms)
            for (occurrence in occurrences) {
                val key = occurrence.key(rule.isAnyChannel)
                if (key in firedKeys) continue
                when {
                    occurrence.recordUntilMillis <= nowMillis -> {
                        // Janela passou sem disparar (app fechado, sem
                        // vaga, canal fora da lista): aviso de perdida,
                        // uma vez so. Ocorrencia velha demais nem avisa.
                        if (occurrence.recordUntilMillis > nowMillis - MISSED_NOTICE_WINDOW_MS &&
                            rule.createdAtMillis <= occurrence.recordUntilMillis
                        ) {
                            addNotice(
                                if ("$key|waiting" in firedKeys) {
                                    LiveTvRecordingRuleNotice.MISSED_LIMIT
                                } else {
                                    LiveTvRecordingRuleNotice.MISSED_WINDOW
                                },
                                occurrence,
                                nowMillis,
                            )
                        }
                        markFired(key)
                        changed = true
                    }
                    occurrence.recordStartMillis <= nowMillis -> {
                        val outcome = tryStart(rule, occurrence, nowMillis)
                        when (outcome) {
                            StartOutcome.Started,
                            StartOutcome.AlreadyRecording,
                            StartOutcome.Missed,
                            -> {
                                markFired(key)
                                changed = true
                            }
                            StartOutcome.Waiting -> {
                                pending += LiveTvRecordingPending(
                                    occurrenceKey = key,
                                    ruleId = rule.id,
                                    programTitle = occurrence.program.title,
                                    channelName = occurrence.channel.name,
                                    recordUntilMillis = occurrence.recordUntilMillis,
                                )
                            }
                        }
                    }
                    else -> Unit // futura: o alarme/vigia pega na hora
                }
            }
            // Canal especifico fora da lista (fonte caiu, addon nao
            // carregou): sem grade nao ha ocorrencia p/ avisar sem
            // falso positivo; a lista de regras mostra "sem proxima
            // na grade" e a regra volta a valer quando o canal voltar.
        }

        if (pending != _state.value.pending) {
            _state.value = _state.value.copy(pending = pending)
        }
        pruneFiredKeys(nowMillis)
        if (changed) persist()
        scheduleNextAlarm(rules, channels, live.epgPrograms, nowMillis)
    }

    private enum class StartOutcome {
        Started,
        AlreadyRecording,
        Waiting,
        Missed,
    }

    private suspend fun tryStart(
        rule: LiveTvRecordingRule,
        occurrence: LiveTvRecordingOccurrence,
        nowMillis: Long,
    ): StartOutcome {
        val channel = occurrence.channel
        if (DownloadsRepository.activeRecordingForChannel(channel.id) != null) {
            addNotice(LiveTvRecordingRuleNotice.ALREADY_RECORDING, occurrence, nowMillis)
            return StartOutcome.AlreadyRecording
        }
        if (DownloadsRepository.activeRecordings().size >= RECORDING_MAX_CONCURRENT) {
            val waitingKey = occurrence.key(rule.isAnyChannel) + "|waiting"
            if (waitingKey !in firedKeys) {
                markFired(waitingKey)
                addNotice(LiveTvRecordingRuleNotice.WAITING_LIMIT, occurrence, nowMillis)
                persist()
            }
            return StartOutcome.Waiting
        }
        val prepared = runCatching {
            LiveTvRepository.prepareForPlayback(channel)
        }.getOrDefault(channel)
        if (prepared.drm != null) {
            addNotice(LiveTvRecordingRuleNotice.MISSED_DRM, occurrence, nowMillis)
            return StartOutcome.Missed
        }
        if (liveRecordingSourceKind(prepared.streamUrl) == LiveRecordingSourceKind.Unsupported) {
            addNotice(LiveTvRecordingRuleNotice.MISSED_UNSUPPORTED, occurrence, nowMillis)
            return StartOutcome.Missed
        }
        val alternates = prepared.alternates.mapNotNull { alternate ->
            val resolved = runCatching {
                LiveTvRepository.prepareForPlayback(alternate)
            }.getOrDefault(alternate)
            if (resolved.drm != null ||
                liveRecordingSourceKind(resolved.streamUrl) == LiveRecordingSourceKind.Unsupported
            ) {
                null
            } else {
                RecordingAlternateSource(
                    url = resolved.streamUrl,
                    headers = resolved.headers,
                    channelName = resolved.name,
                )
            }
        }
        val result = DownloadsRepository.enqueueRecording(
            channelId = channel.id,
            channelName = channel.name,
            programTitle = occurrence.program.title,
            plannedEndEpochMs = occurrence.recordUntilMillis,
            logo = channel.logoUrl,
            group = channel.group,
            sourceUrl = prepared.streamUrl,
            sourceHeaders = prepared.headers,
            alternates = alternates,
        )
        // So resultado e contagens: URL (token) nunca vai pro log.
        InAppLogger.info(
            "LiveTv/RecordingRules",
            "rule fire result=${result.name} copies=${alternates.size + 1}",
        )
        return when (result) {
            RecordingStartResult.Started -> {
                _state.value = _state.value.copy(
                    rules = _state.value.rules.map { current ->
                        if (current.id == rule.id) {
                            current.copy(recordedCount = current.recordedCount + 1)
                        } else {
                            current
                        }
                    },
                )
                addNotice(LiveTvRecordingRuleNotice.STARTED, occurrence, nowMillis)
                StartOutcome.Started
            }
            RecordingStartResult.AlreadyRecording -> {
                addNotice(LiveTvRecordingRuleNotice.ALREADY_RECORDING, occurrence, nowMillis)
                StartOutcome.AlreadyRecording
            }
            RecordingStartResult.LimitReached -> StartOutcome.Waiting
            RecordingStartResult.StorageLow -> {
                addNotice(LiveTvRecordingRuleNotice.MISSED_STORAGE, occurrence, nowMillis)
                StartOutcome.Missed
            }
            RecordingStartResult.Unsupported -> {
                addNotice(LiveTvRecordingRuleNotice.MISSED_UNSUPPORTED, occurrence, nowMillis)
                StartOutcome.Missed
            }
        }
    }

    private fun maybeRefreshEpg(nowMillis: Long) {
        val live = LiveTvRepository.uiState.value
        val epgEmpty = live.epgPrograms.isEmpty()
        val stale = nowMillis - lastEpgRequestAtMillis > EPG_REFRESH_INTERVAL_MS
        if (live.channels.isNotEmpty() && (epgEmpty || stale) &&
            nowMillis - lastEpgRequestAtMillis > 5L * 60L * 1000L
        ) {
            lastEpgRequestAtMillis = nowMillis
            LiveTvRepository.reloadEpg()
        }
    }

    private fun scheduleNextAlarm(
        rules: List<LiveTvRecordingRule>,
        channels: List<LiveTvChannel>,
        epgPrograms: Map<String, List<LiveTvEpgProgram>>,
        nowMillis: Long,
    ) {
        val nextTrigger = rules
            .mapNotNull { rule ->
                liveTvNextRecordingOccurrence(rule, channels, epgPrograms, firedKeys, nowMillis)
                    ?.recordStartMillis
            }
            .minOrNull()
        // Sem ocorrencia conhecida (grade curta/sem EPG ainda), acorda
        // de tempos em tempos p/ reler a grade antes do programa.
        val trigger = when {
            nextTrigger == null -> nowMillis + RECHECK_INTERVAL_MS
            nextTrigger <= nowMillis -> nowMillis + 60_000L
            else -> nextTrigger
        }
        LiveTvRecordingRulePlatform.scheduleNext(trigger)
    }

    private fun addNotice(
        code: String,
        occurrence: LiveTvRecordingOccurrence,
        atMillis: Long,
    ) = addNotice(code, occurrence.program.title, occurrence.channel.name, atMillis)

    private fun addNotice(
        code: String,
        programTitle: String,
        channelName: String,
        atMillis: Long,
    ) {
        val entry = LiveTvRecordingRuleNoticeEntry(
            code = code,
            programTitle = programTitle,
            channelName = channelName,
            atMillis = atMillis,
        )
        _state.value = _state.value.copy(
            notices = (listOf(entry) + _state.value.notices).take(MAX_NOTICES),
        )
    }

    private fun markFired(key: String) {
        firedKeys = firedKeys + key
    }

    private fun pruneFiredKeys(nowMillis: Long) {
        if (firedKeys.size < 500) return
        val cutoff = nowMillis - FIRED_KEY_RETENTION_MS
        firedKeys = firedKeys.filterTo(linkedSetOf()) { key ->
            val startMillis = key.substringAfterLast('|').toLongOrNull()
            startMillis == null || startMillis > cutoff
        }
    }

    private fun persist() {
        runCatching {
            LiveTvStorage.saveRecordingRulesBlob(
                encodeLiveTvRecordingRules(
                    rules = _state.value.rules,
                    firedKeys = firedKeys,
                    notices = _state.value.notices,
                ),
            )
        }.onFailure { error ->
            InAppLogger.warn("LiveTvRecordingRules", "rules persist failed: ${error::class.simpleName}")
        }
    }

    private const val MAX_NOTICES = 20
    private const val MISSED_NOTICE_WINDOW_MS = 48L * 60L * 60L * 1000L
    private const val FIRED_KEY_RETENTION_MS = 30L * 24L * 60L * 60L * 1000L
    private const val EPG_REFRESH_INTERVAL_MS = 30L * 60L * 1000L
    private const val RECHECK_INTERVAL_MS = 3L * 60L * 60L * 1000L
}

internal data class LiveTvRecordingRulesBlob(
    val rules: List<LiveTvRecordingRule> = emptyList(),
    val firedKeys: Set<String> = emptySet(),
    val notices: List<LiveTvRecordingRuleNoticeEntry> = emptyList(),
)

internal fun encodeLiveTvRecordingRules(
    rules: List<LiveTvRecordingRule>,
    firedKeys: Set<String>,
    notices: List<LiveTvRecordingRuleNoticeEntry>,
): String {
    val lines = mutableListOf<String>()
    rules.forEach { rule ->
        lines += listOf(
            "rule",
            rule.id,
            rule.programTitle,
            rule.match.name,
            rule.channelKeys.joinToString(","),
            rule.channelName,
            rule.weekdays.sorted().joinToString(","),
            rule.startEarlyMinutes.toString(),
            rule.endLateMinutes.toString(),
            if (rule.onlyNewEpisodes) "1" else "0",
            rule.maxRecordings?.toString().orEmpty(),
            rule.recordedCount.toString(),
            if (rule.isEnabled) "1" else "0",
            rule.createdAtMillis.toString(),
        ).joinToString("\u001F") { escapeLiveTvOrganizerField(it) }
    }
    firedKeys.forEach { key ->
        lines += listOf("fired", key)
            .joinToString("\u001F") { escapeLiveTvOrganizerField(it) }
    }
    notices.forEach { notice ->
        lines += listOf(
            "notice",
            notice.code,
            notice.programTitle,
            notice.channelName,
            notice.atMillis.toString(),
        ).joinToString("\u001F") { escapeLiveTvOrganizerField(it) }
    }
    return lines.joinToString("\n")
}

internal fun decodeLiveTvRecordingRules(blob: String): LiveTvRecordingRulesBlob {
    val rules = mutableListOf<LiveTvRecordingRule>()
    val firedKeys = linkedSetOf<String>()
    val notices = mutableListOf<LiveTvRecordingRuleNoticeEntry>()
    blob.lineSequence().map(String::trim).filter(String::isNotEmpty).forEach { line ->
        val fields = line.split('\u001F').map(::unescapeLiveTvOrganizerField)
        when (fields.getOrNull(0)) {
            "rule" -> {
                val id = fields.getOrNull(1)?.takeIf(String::isNotBlank) ?: return@forEach
                val title = fields.getOrNull(2)?.takeIf(String::isNotBlank) ?: return@forEach
                rules += LiveTvRecordingRule(
                    id = id,
                    programTitle = title,
                    match = LiveTvRecordingRuleMatch.entries
                        .firstOrNull { it.name == fields.getOrNull(3) }
                        ?: LiveTvRecordingRuleMatch.Contains,
                    channelKeys = fields.getOrNull(4).orEmpty()
                        .split(',').map(String::trim).filter(String::isNotBlank).toSet(),
                    channelName = fields.getOrNull(5).orEmpty(),
                    weekdays = fields.getOrNull(6).orEmpty()
                        .split(',').mapNotNull { it.trim().toIntOrNull() }
                        .filter { it in 1..7 }.toSet(),
                    startEarlyMinutes = fields.getOrNull(7)?.toIntOrNull()
                        ?.coerceIn(0, 120) ?: 0,
                    endLateMinutes = fields.getOrNull(8)?.toIntOrNull()
                        ?.coerceIn(0, 180) ?: 0,
                    onlyNewEpisodes = fields.getOrNull(9) == "1",
                    maxRecordings = fields.getOrNull(10)?.toIntOrNull()?.takeIf { it > 0 },
                    recordedCount = fields.getOrNull(11)?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                    isEnabled = fields.getOrNull(12) != "0",
                    createdAtMillis = fields.getOrNull(13)?.toLongOrNull() ?: 0L,
                )
            }
            "fired" -> fields.getOrNull(1)?.takeIf(String::isNotBlank)?.let { firedKeys += it }
            "notice" -> {
                val code = fields.getOrNull(1)?.takeIf(String::isNotBlank) ?: return@forEach
                notices += LiveTvRecordingRuleNoticeEntry(
                    code = code,
                    programTitle = fields.getOrNull(2).orEmpty(),
                    channelName = fields.getOrNull(3).orEmpty(),
                    atMillis = fields.getOrNull(4)?.toLongOrNull() ?: 0L,
                )
            }
            else -> Unit
        }
    }
    return LiveTvRecordingRulesBlob(
        rules = rules.distinctBy { it.id },
        firedKeys = firedKeys,
        notices = notices.take(20),
    )
}
