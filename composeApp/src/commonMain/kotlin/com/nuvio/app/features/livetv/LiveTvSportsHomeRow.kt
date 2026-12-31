package com.nuvio.app.features.livetv

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.LocalDynamicArtworkBackgroundActive
import com.nuvio.app.core.ui.NuvioShelfSection
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.ScreenActivityEffect
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.PosterShape
import com.nuvio.app.features.kids.KidsModeRepository
import com.nuvio.app.features.kids.channelsFilteredForKids
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_reminder_added
import nuvio.composeapp.generated.resources.live_tv_reminder_already_started
import nuvio.composeapp.generated.resources.live_tv_reminder_permission_denied
import nuvio.composeapp.generated.resources.live_tv_reminder_removed
import nuvio.composeapp.generated.resources.live_tv_sports_my_teams
import nuvio.composeapp.generated.resources.live_tv_sports_team_followed
import nuvio.composeapp.generated.resources.live_tv_sports_team_unfollowed
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

// Fileira My teams da Home (modelo do Enhanced 2f40c0d/e42fbc9,
// adaptado): fileira nativa HomeBuiltinRow.MY_TEAMS, oculta/reordena
// nas Configuracoes da Home e o interruptor do seletor de times
// espelha a mesma fonte. So busca com a Home ativa, time seguido e
// fileira visivel; a folha do jogo so monta apos o primeiro toque
// (canais/addons/casamento nao pesam na abertura da Home).

private const val HOME_REFRESH_MILLIS = 30_000L
private const val HOME_RECENT_MILLIS = 12L * 60L * 60L * 1000L
private const val HOME_LATE_START_MILLIS = 3L * 60L * 60L * 1000L
private const val HOME_UPCOMING_MILLIS = 7L * 24L * 60L * 60L * 1000L
private const val HOME_UPCOMING_PER_TEAM = 3
private const val HOME_ROW_LIMIT = 20

/** Altura reservada abaixo do hero mobile quando a fileira aparece. */
internal val LiveTvSportsHomeRowReserveHeight = 176.dp

/**
 * Selecao da fileira (pura): ao vivo primeiro, encerrados das ultimas
 * 12h do mais recente, proximos ate +7 dias com teto de 3 por time
 * seguido; total de 20. Proximo que ja devia ter comecado (atraso da
 * fonte) entra com folga de 3h.
 */
internal fun liveTvSportsHomeEvents(
    events: List<LiveTvSportsEvent>,
    followedTeamKeys: Set<String>,
    nowMillis: Long,
): List<LiveTvSportsEvent> {
    if (followedTeamKeys.isEmpty()) return emptyList()
    val mine = events
        .filter { it.hasFollowedTeam(followedTeamKeys) }
        .distinctBy { liveTvSportsEventKey(it) }
    val live = mine
        .filter { it.state == LiveTvSportsState.Live }
        .sortedBy { it.startMillis }
    val finished = mine
        .filter {
            it.state == LiveTvSportsState.Finished &&
                it.startMillis <= nowMillis &&
                it.startMillis >= nowMillis - HOME_RECENT_MILLIS
        }
        .sortedByDescending { it.startMillis }
    val shownPerTeam = mutableMapOf<String, Int>()
    val upcoming = mine
        .filter {
            it.state == LiveTvSportsState.Upcoming &&
                it.startMillis >= nowMillis - HOME_LATE_START_MILLIS &&
                it.startMillis <= nowMillis + HOME_UPCOMING_MILLIS
        }
        .sortedBy { it.startMillis }
        .filter { event ->
            val teams = event.competitors
                .map { liveTvSportsTeamKey(it) }
                .filter { it in followedTeamKeys }
            val isShown = teams.any { (shownPerTeam[it] ?: 0) < HOME_UPCOMING_PER_TEAM }
            if (isShown) {
                teams.forEach { shownPerTeam[it] = (shownPerTeam[it] ?: 0) + 1 }
            }
            isShown
        }
    return (live + finished + upcoming).take(HOME_ROW_LIMIT)
}

/** Acoes que a folha da Home precisa do shell (canal com zap, meta). */
data class LiveTvSportsHomeActions(
    val onChannelClick: (LiveTvChannel, List<String>) -> Unit = { _, _ -> },
    val onEventClick: (MetaPreview) -> Unit = {},
)

@Stable
internal class LiveTvSportsHomeRowState {
    var events by mutableStateOf<List<LiveTvSportsEvent>>(emptyList())
    var isEnabled by mutableStateOf(false)
    var hideScores by mutableStateOf(false)
    var hasOpenedEvent by mutableStateOf(false)
        private set
    var openEventKey by mutableStateOf<String?>(null)
        private set

    val isVisible by derivedStateOf { isEnabled && events.isNotEmpty() }

    fun open(event: LiveTvSportsEvent) {
        hasOpenedEvent = true
        openEventKey = liveTvSportsEventKey(event)
    }

    fun close() {
        openEventKey = null
    }
}

@Composable
internal fun rememberLiveTvSportsHomeRow(
    homeListState: LazyListState,
    profileId: Int,
    enabled: Boolean,
): LiveTvSportsHomeRowState {
    val row = remember(profileId) { LiveTvSportsHomeRowState() }
    val teams by remember {
        LiveTvSportsTeamsRepository.ensureLoaded()
        LiveTvSportsTeamsRepository.teams
    }.collectAsStateWithLifecycle()
    val hubPrefs by remember {
        LiveTvSportsHubPrefsRepository.ensureLoaded()
        LiveTvSportsHubPrefsRepository.prefs
    }.collectAsStateWithLifecycle()
    val isEnabled = enabled && teams.isNotEmpty()

    LaunchedEffect(isEnabled, hubPrefs.hideScores) {
        row.isEnabled = isEnabled
        row.hideScores = hubPrefs.hideScores
        if (!isEnabled) row.close()
    }
    // Loop de 30s so com a Home ativa (nao coberta por outra tela),
    // time seguido e fileira visivel; o repository tem os portoes de
    // 60s/5min/6h e a pausa do 429, entao o tick e barato.
    ScreenActivityEffect(isEnabled, teams, profileId) { active ->
        if (!active) return@ScreenActivityEffect
        if (!isEnabled) {
            row.events = emptyList()
            return@ScreenActivityEffect
        }
        val followedKeys = teams.mapTo(mutableSetOf()) { it.key }
        suspend fun publishSelection(events: List<LiveTvSportsEvent>) {
            val shown = withContext(Dispatchers.Default) {
                liveTvSportsHomeEvents(
                    events = events,
                    followedTeamKeys = followedKeys,
                    nowMillis = Clock.System.now().toEpochMilliseconds(),
                )
            }
            val isAtTop = homeListState.firstVisibleItemIndex == 0 &&
                homeListState.firstVisibleItemScrollOffset == 0
            if (row.events.isEmpty() && shown.isNotEmpty() && isAtTop) {
                homeListState.requestScrollToItem(0)
            }
            row.events = shown
        }
        launch {
            LiveTvSportsRepository.uiState
                .map { it.events }
                .distinctUntilChanged()
                .collect { events -> publishSelection(events) }
        }
        while (true) {
            LiveTvSportsRepository.refreshFollowed(teams)
            // Re-seleciona no tick mesmo sem evento novo: encerrado
            // sai da janela de 12h e proximo entra na de 7 dias.
            publishSelection(LiveTvSportsRepository.uiState.value.events)
            delay(HOME_REFRESH_MILLIS)
        }
    }
    return row
}

@Composable
internal fun LiveTvSportsHomeSection(
    row: LiveTvSportsHomeRowState,
    sectionPadding: Dp,
    tvInitialFocusFirstItem: Boolean,
    modifier: Modifier = Modifier,
) {
    val tokens = MaterialTheme.nuvio
    val nowMillis = rememberLiveTvEpgNowMillis()
    // Fundo dinamico: cartao translucido deixa a cor da arte passar,
    // com borda clara p/ nao sumir no wash.
    val isOnArtworkColor = LocalDynamicArtworkBackgroundActive.current
    val firstEventKey = row.events.firstOrNull()?.let { liveTvSportsEventKey(it) }
    NuvioShelfSection(
        title = stringResource(Res.string.live_tv_sports_my_teams),
        entries = row.events,
        modifier = modifier,
        headerHorizontalPadding = sectionPadding,
        rowContentPadding = PaddingValues(horizontal = sectionPadding),
        key = { event -> liveTvSportsEventKey(event) },
        animatePlacement = true,
    ) { event ->
        val isFirstItem = liveTvSportsEventKey(event) == firstEventKey
        LiveTvSportsGameCard(
            event = event,
            hideScores = row.hideScores,
            nowMillis = nowMillis,
            modifier = Modifier
                .width(LiveTvSportsGameCardWidth)
                .heightIn(min = LiveTvSportsGameCardMinHeight)
                .then(
                    if (isOnArtworkColor) {
                        Modifier.border(
                            width = 1.dp,
                            color = Color.White.copy(alpha = 0.12f),
                            shape = tokens.shapes.compactCard,
                        )
                    } else {
                        Modifier
                    },
                ),
            containerColor = if (isOnArtworkColor) {
                tokens.colors.surface.copy(alpha = 0.72f)
            } else {
                null
            },
            isFirstItem = isFirstItem,
            tvInitialFocusFirstItem = isFirstItem && tvInitialFocusFirstItem,
            onClick = { row.open(event) },
        )
    }
}

private class LiveTvSportsHomeMatches(
    val channels: List<LiveTvSportsChannelMatch> = emptyList(),
    val addonEvents: List<LiveTvSportsAddonEvent> = emptyList(),
)

/**
 * Folha do jogo aberta da Home. So monta apos o primeiro toque:
 * canais, catalogos de addon e casamento (indice + EPG + addon,
 * fora da thread principal) nao rodam na abertura da Home.
 */
@Composable
internal fun LiveTvSportsHomeSheet(
    row: LiveTvSportsHomeRowState,
    actions: LiveTvSportsHomeActions,
) {
    if (!row.hasOpenedEvent || !row.isEnabled) return
    val openEventKey = row.openEventKey
    val sportsState by LiveTvSportsRepository.uiState.collectAsStateWithLifecycle()
    val liveTvState by LiveTvRepository.uiState.collectAsStateWithLifecycle()
    val addonState by LiveTvSportsAddonRepository.uiState.collectAsStateWithLifecycle()
    val teams by LiveTvSportsTeamsRepository.teams.collectAsStateWithLifecycle()
    val hubPrefs by LiveTvSportsHubPrefsRepository.prefs.collectAsStateWithLifecycle()
    val reminders by remember {
        LiveTvRemindersRepository.ensureLoaded()
        LiveTvRemindersRepository.reminders
    }.collectAsStateWithLifecycle()
    val kidsState by remember {
        KidsModeRepository.ensureLoaded()
        KidsModeRepository.state
    }.collectAsStateWithLifecycle()
    val nowMillis = rememberLiveTvEpgNowMillis()
    val scope = rememberCoroutineScope()

    LaunchedEffect(openEventKey) {
        if (openEventKey == null) return@LaunchedEffect
        LiveTvRepository.ensureChannelsLoaded()
        LiveTvSportsAddonRepository.refreshIfStale()
    }

    val event = openEventKey?.let { key ->
        sportsState.events.firstOrNull { liveTvSportsEventKey(it) == key }
    }
    LaunchedEffect(openEventKey, event == null) {
        if (openEventKey != null && event == null) row.close()
    }
    if (event == null) return

    // Mesma lista organizada da aba TV (oculto fora, infantil filtra).
    val organizedChannels = remember(
        liveTvState.channels,
        liveTvState.channelOrganizer,
        kidsState.config,
    ) {
        applyLiveTvChannelOrganization(
            channels = liveTvState.channels,
            organizer = liveTvState.channelOrganizer,
            showHidden = false,
        ).channelsFilteredForKids(kidsState.config)
    }
    val channelIndex by produceState<LiveTvSportsChannelIndex?>(
        initialValue = null,
        organizedChannels,
    ) {
        value = withContext(Dispatchers.Default) {
            runCatching { LiveTvSportsChannelIndex(organizedChannels) }.getOrNull()
        }
    }
    val matches by produceState(
        initialValue = LiveTvSportsHomeMatches(),
        openEventKey,
        channelIndex,
        organizedChannels,
        liveTvState.epgPrograms,
        addonState.events,
        event.state,
    ) {
        if (event.state == LiveTvSportsState.Finished) {
            value = LiveTvSportsHomeMatches()
            return@produceState
        }
        val index = channelIndex
        value = withContext(Dispatchers.Default) {
            runCatching {
                val byName = index?.match(event).orEmpty()
                val channels = if (byName.isEmpty() &&
                    event.startMillis - Clock.System.now().toEpochMilliseconds() <=
                    48L * 60L * 60L * 1000L
                ) {
                    matchSportsEpgChannelsBatch(
                        events = listOf(event),
                        channelsById = organizedChannels.associateBy { it.id },
                        epgPrograms = liveTvState.epgPrograms,
                    )[liveTvSportsEventKey(event)].orEmpty()
                } else {
                    byName
                }
                LiveTvSportsHomeMatches(
                    channels = channels,
                    addonEvents = matchSportsAddonEvents(event, addonState.events),
                )
            }.getOrDefault(LiveTvSportsHomeMatches())
        }
    }

    val followedTeamKeys = remember(teams) { teams.map { it.key }.toSet() }
    val hasReminder = reminders.any { reminder ->
        reminder.id == liveTvReminderId(
            "sports:${liveTvSportsEventKey(event)}",
            event.startMillis,
            liveTvSportsGameTitle(event),
        )
    }
    LiveTvSportsGameSheet(
        event = event,
        channels = matches.channels,
        addonEvents = matches.addonEvents,
        nowMillis = nowMillis,
        hideScores = hubPrefs.hideScores,
        followedTeamKeys = followedTeamKeys,
        hasReminder = hasReminder,
        onDismiss = { row.close() },
        onChannelClick = { channel ->
            LiveTvSportsSessions.remember(
                channel.id,
                LiveTvSportsSession(
                    event = event,
                    items = matches.addonEvents,
                    matches = matches.channels,
                ),
            )
            LiveTvRepository.markChannelWatched(channel)
            row.close()
            actions.onChannelClick(channel, organizedChannels.map { it.id })
        },
        onAddonEventClick = { addonEvent ->
            LiveTvSportsSessions.remember(
                addonEvent.id,
                LiveTvSportsSession(
                    event = event,
                    items = matches.addonEvents,
                    matches = matches.channels,
                ),
            )
            row.close()
            actions.onEventClick(
                MetaPreview(
                    id = addonEvent.id,
                    type = addonEvent.type,
                    name = addonEvent.name,
                    poster = addonEvent.poster,
                    posterShape = if (addonEvent.landscape) {
                        PosterShape.Landscape
                    } else {
                        PosterShape.Poster
                    },
                ),
            )
        },
        onToggleFollowTeam = { competitor, leagueId ->
            val nowFollowing = LiveTvSportsTeamsRepository.toggle(competitor, leagueId)
            scope.launch {
                NuvioToastController.show(
                    getString(
                        if (nowFollowing) {
                            Res.string.live_tv_sports_team_followed
                        } else {
                            Res.string.live_tv_sports_team_unfollowed
                        },
                        competitor.name,
                    ),
                )
            }
        },
        onToggleReminder = { gameEvent, channel ->
            scope.launch {
                val message = when (LiveTvRemindersRepository.toggleGame(gameEvent, channel)) {
                    LiveTvReminderToggleResult.Added ->
                        getString(Res.string.live_tv_reminder_added)
                    LiveTvReminderToggleResult.Removed ->
                        getString(Res.string.live_tv_reminder_removed)
                    LiveTvReminderToggleResult.AlreadyStarted ->
                        getString(Res.string.live_tv_reminder_already_started)
                    LiveTvReminderToggleResult.PermissionDenied ->
                        getString(Res.string.live_tv_reminder_permission_denied)
                }
                NuvioToastController.show(message)
            }
        },
    )
}
