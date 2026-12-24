package com.nuvio.app.features.livetv

import com.nuvio.app.core.deeplink.buildLiveTvChannelDeepLinkUrl
import com.nuvio.app.core.deeplink.buildLiveTvSportsDeepLinkUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_reminder_notification_body
import nuvio.composeapp.generated.resources.live_tv_reminder_notification_title
import org.jetbrains.compose.resources.getString
import kotlin.time.Clock

// Lembrete de programa: ideia adaptada das forks IPTV analisadas
// (NuvioPlusIPTV/One-M/Lucid, GPL-3.0), reimplementada sobre o modelo
// do Advanced. Aviso local 5 min antes, persistido, tocar abre o canal.

internal const val LIVE_TV_REMINDER_LEAD_MILLIS = 5L * 60L * 1000L

internal data class LiveTvProgramReminder(
    val channelId: String,
    val channelName: String,
    val programTitle: String,
    val startMillis: Long,
    val endMillis: Long,
    /**
     * Destino do toque quando nao e simplesmente o canal (lembrete de
     * jogo: canal casado ou aba de esportes). Nulo = canal, como antes.
     */
    val deepLinkUrl: String? = null,
) {
    val id: String get() = liveTvReminderId(channelId, startMillis, programTitle)

    /** Quando o aviso dispara: 5 min antes, nunca no passado de quem agenda. */
    fun triggerMillis(nowMillis: Long): Long =
        maxOf(startMillis - LIVE_TV_REMINDER_LEAD_MILLIS, nowMillis + 1_000L)
}

internal fun liveTvReminderId(channelId: String, startMillis: Long, programTitle: String): String =
    "$channelId|$startMillis|${programTitle.hashCode()}"

internal enum class LiveTvReminderToggleResult {
    Added,
    Removed,
    /** Programa ja comecou (ou terminou): nao agenda. */
    AlreadyStarted,
    /** Permissao de notificacao negada: nao agenda e a UI avisa. */
    PermissionDenied,
}

/** Pedido pronto pra plataforma agendar (texto ja localizado). */
internal data class LiveTvReminderNotificationRequest(
    val reminderId: String,
    val title: String,
    val body: String,
    val triggerMillis: Long,
    val deepLinkUrl: String,
)

internal expect object LiveTvReminderPlatform {
    suspend fun notificationsAuthorized(): Boolean

    /** Pede a permissao; chamado so ao criar o primeiro lembrete sem permissao. */
    suspend fun requestAuthorization(): Boolean

    /** Substitui o conjunto agendado por [requests] (vazio cancela tudo). */
    suspend fun scheduleReminders(requests: List<LiveTvReminderNotificationRequest>)
}

internal object LiveTvRemindersRepository {
    private val _reminders = MutableStateFlow<List<LiveTvProgramReminder>>(emptyList())
    val reminders: StateFlow<List<LiveTvProgramReminder>> = _reminders.asStateFlow()

    private var hasLoaded = false
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun ensureLoaded() {
        if (hasLoaded) return
        hasLoaded = true
        val nowMillis = Clock.System.now().toEpochMilliseconds()
        val loaded = decodeLiveTvReminders(LiveTvStorage.loadProgramRemindersBlob().orEmpty())
            .filter { it.endMillis > nowMillis }
            .sortedBy { it.startMillis }
        _reminders.value = loaded
        // Reagenda na abertura: cobre reboot/atualizacao do app e lembrete
        // criado numa sessao em que a plataforma nao chegou a agendar.
        if (loaded.isNotEmpty()) {
            persist(loaded)
            scope.launch { schedule(loaded, nowMillis) }
        }
    }

    fun reminderFor(channelId: String, program: LiveTvEpgProgram): LiveTvProgramReminder? {
        ensureLoaded()
        val id = liveTvReminderId(channelId, program.startMillis, program.title)
        return _reminders.value.firstOrNull { it.id == id }
    }

    /**
     * Liga/desliga o lembrete de [program] em [channel]. Programa que ja
     * comecou nao agenda; sem permissao de notificacao, pede uma vez e,
     * se negada, nao cria (degradacao honesta: nada de sino mentiroso).
     */
    suspend fun toggle(
        channel: LiveTvChannel,
        program: LiveTvEpgProgram,
    ): LiveTvReminderToggleResult = toggleReminder(
        LiveTvProgramReminder(
            channelId = channel.id,
            channelName = channel.name,
            programTitle = program.title,
            startMillis = program.startMillis,
            endMillis = program.endMillis,
        ),
    )

    /**
     * Lembrete de jogo no mesmo sistema do lembrete de programa (aviso
     * 5 min antes). Com canal casado, o toque abre o canal; sem canal,
     * abre a aba de esportes. A chave e estavel por jogo, entao ligar/
     * desligar nao depende de o casamento mudar depois.
     */
    suspend fun toggleGame(
        event: LiveTvSportsEvent,
        matchedChannel: LiveTvChannel?,
    ): LiveTvReminderToggleResult = toggleReminder(
        LiveTvProgramReminder(
            channelId = "sports:${liveTvSportsEventKey(event)}",
            channelName = matchedChannel?.name ?: event.league.label,
            programTitle = liveTvSportsGameTitle(event),
            startMillis = event.startMillis,
            endMillis = event.startMillis + 3L * 60L * 60L * 1000L,
            deepLinkUrl = matchedChannel?.let { buildLiveTvChannelDeepLinkUrl(it.id) }
                ?: buildLiveTvSportsDeepLinkUrl(),
        ),
    )

    fun hasGameReminder(event: LiveTvSportsEvent): Boolean {
        ensureLoaded()
        val id = liveTvReminderId(
            "sports:${liveTvSportsEventKey(event)}",
            event.startMillis,
            liveTvSportsGameTitle(event),
        )
        return _reminders.value.any { it.id == id }
    }

    private suspend fun toggleReminder(
        reminder: LiveTvProgramReminder,
    ): LiveTvReminderToggleResult = mutex.withLock {
        ensureLoaded()
        val nowMillis = Clock.System.now().toEpochMilliseconds()
        val existing = _reminders.value.firstOrNull { it.id == reminder.id }
        if (existing != null) {
            val updated = _reminders.value.filterNot { it.id == existing.id }
            _reminders.value = updated
            persist(updated)
            schedule(updated, nowMillis)
            return@withLock LiveTvReminderToggleResult.Removed
        }
        if (reminder.startMillis <= nowMillis) {
            return@withLock LiveTvReminderToggleResult.AlreadyStarted
        }
        if (!LiveTvReminderPlatform.notificationsAuthorized() &&
            !LiveTvReminderPlatform.requestAuthorization()
        ) {
            return@withLock LiveTvReminderToggleResult.PermissionDenied
        }
        val updated = (_reminders.value.filter { it.endMillis > nowMillis } + reminder)
            .distinctBy { it.id }
            .sortedBy { it.startMillis }
        _reminders.value = updated
        persist(updated)
        schedule(updated, nowMillis)
        LiveTvReminderToggleResult.Added
    }

    private fun persist(reminders: List<LiveTvProgramReminder>) {
        LiveTvStorage.saveProgramRemindersBlob(encodeLiveTvReminders(reminders))
    }

    private suspend fun schedule(reminders: List<LiveTvProgramReminder>, nowMillis: Long) {
        val requests = reminders
            .filter { it.startMillis > nowMillis }
            .map { reminder ->
                LiveTvReminderNotificationRequest(
                    reminderId = reminder.id,
                    title = getString(
                        Res.string.live_tv_reminder_notification_title,
                        reminder.programTitle,
                    ),
                    body = getString(
                        Res.string.live_tv_reminder_notification_body,
                        reminder.channelName,
                        formatLiveTvEpgTime(reminder.startMillis),
                    ),
                    triggerMillis = reminder.triggerMillis(nowMillis),
                    deepLinkUrl = reminder.deepLinkUrl ?: buildLiveTvChannelDeepLinkUrl(reminder.channelId),
                )
            }
        runCatching { LiveTvReminderPlatform.scheduleReminders(requests) }
    }
}

// Persistencia no mesmo estilo dos outros blobs do LiveTV: campos
// separados por \u001F, linhas por \n, com escape dos separadores.
internal fun encodeLiveTvReminders(reminders: List<LiveTvProgramReminder>): String =
    reminders.joinToString("\n") { reminder ->
        listOf(
            reminder.channelId,
            reminder.channelName,
            reminder.programTitle,
            reminder.startMillis.toString(),
            reminder.endMillis.toString(),
            reminder.deepLinkUrl.orEmpty(),
        ).joinToString("\u001F") { escapeLiveTvReminderField(it) }
    }

internal fun decodeLiveTvReminders(blob: String): List<LiveTvProgramReminder> =
    blob.lineSequence()
        .map(String::trim)
        .filter(String::isNotEmpty)
        .mapNotNull { line ->
            val fields = line.split('\u001F').map(::unescapeLiveTvReminderField)
            val startMillis = fields.getOrNull(3)?.toLongOrNull() ?: return@mapNotNull null
            val endMillis = fields.getOrNull(4)?.toLongOrNull() ?: return@mapNotNull null
            val channelId = fields.getOrNull(0)?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            LiveTvProgramReminder(
                channelId = channelId,
                channelName = fields.getOrNull(1).orEmpty(),
                programTitle = fields.getOrNull(2).orEmpty(),
                startMillis = startMillis,
                endMillis = endMillis,
                deepLinkUrl = fields.getOrNull(5)?.takeIf(String::isNotBlank),
            )
        }
        .distinctBy { it.id }
        .toList()

private fun escapeLiveTvReminderField(value: String): String =
    value.replace("\\", "\\\\")
        .replace("\u001F", "\\u001F")
        .replace("\n", "\\n")
        .replace("\r", "\\r")

private fun unescapeLiveTvReminderField(value: String): String {
    val builder = StringBuilder(value.length)
    var index = 0
    while (index < value.length) {
        val char = value[index]
        if (char == '\\' && index + 1 < value.length) {
            when (value[index + 1]) {
                '\\' -> { builder.append('\\'); index += 2 }
                'n' -> { builder.append('\n'); index += 2 }
                'r' -> { builder.append('\r'); index += 2 }
                'u' -> {
                    if (value.startsWith("\\u001F", index)) {
                        builder.append('\u001F')
                        index += 6
                    } else {
                        builder.append(char)
                        index++
                    }
                }
                else -> { builder.append(char); index++ }
            }
        } else {
            builder.append(char)
            index++
        }
    }
    return builder.toString()
}

/** "Flamengo x Palmeiras" (ou o nome do evento, ex.: UFC 335). */
internal fun liveTvSportsGameTitle(event: LiveTvSportsEvent): String =
    if (event.competitors.size >= 2) {
        event.competitors.joinToString(" x ") { it.name }
    } else {
        event.name
    }
