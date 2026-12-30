package com.nuvio.app.features.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.livetv.LiveTvPanelFilterChip
import com.nuvio.app.features.livetv.LiveTvSportsCompetitorRow
import com.nuvio.app.features.livetv.LiveTvSportsDetailsRepository
import com.nuvio.app.features.livetv.LiveTvSportsDetailsResult
import com.nuvio.app.features.livetv.LiveTvSportsHubPrefsRepository
import com.nuvio.app.features.livetv.LiveTvSportsLiveBadge
import com.nuvio.app.features.livetv.LiveTvSportsRepository
import com.nuvio.app.features.livetv.LiveTvSportsSession
import com.nuvio.app.features.livetv.LiveTvSportsSpoilerNotice
import com.nuvio.app.features.livetv.LiveTvSportsStandingsTable
import com.nuvio.app.features.livetv.LiveTvSportsState
import com.nuvio.app.features.livetv.LiveTvSportsStatsSections
import com.nuvio.app.features.livetv.LiveTvSportsDetailsBody
import com.nuvio.app.features.livetv.formatSportsStart
import com.nuvio.app.features.livetv.liveTvSportsEventKey
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_close
import nuvio.composeapp.generated.resources.live_tv_sports_broadcast
import nuvio.composeapp.generated.resources.live_tv_sports_standings_empty
import nuvio.composeapp.generated.resources.live_tv_sports_tab_standings
import nuvio.composeapp.generated.resources.live_tv_sports_tab_stats
import nuvio.composeapp.generated.resources.live_tv_sports_vs
import nuvio.composeapp.generated.resources.player_match_details
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

// Detalhes da partida no player (10134, modelo do Enhanced adaptado):
// mesma folha profunda do SportsHub (estatisticas/tabela, anti-spoiler
// valendo) num painel lateral, sem sair do jogo. Placar atualiza
// enquanto o painel esta aberto.

private const val SCORE_CHECK_MILLIS = 30_000L

internal fun PlayerScreenRuntime.openMatchPanel() {
    if (sportsSession == null) return
    showMatchPanel = true
    showSourcesPanel = false
    showEpisodesPanel = false
    showChaptersPanel = false
    showDiscTitlesPanel = false
    showQualityPanel = false
    showSpeedPanel = false
    showLiveChannelsPanel = false
    controlsVisible = false
}

@Composable
internal fun PlayerMatchPanel(
    visible: Boolean,
    session: LiveTvSportsSession,
    onDismiss: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val scores by LiveTvSportsRepository.uiState.collectAsStateWithLifecycle()
    val prefs by LiveTvSportsHubPrefsRepository.prefs.collectAsStateWithLifecycle()
    val event = remember(scores.events, session) { session.currentEvent() }
    val hideScores = prefs.hideScores
    var selectedTab by remember(session) { mutableStateOf("stats") }
    var detailsReloadTick by remember(session) { mutableStateOf(0) }
    val nowMillis = Clock.System.now().toEpochMilliseconds()

    LaunchedEffect(visible) {
        LiveTvSportsHubPrefsRepository.ensureLoaded()
        while (visible) {
            LiveTvSportsRepository.refreshIfStale()
            delay(SCORE_CHECK_MILLIS)
        }
    }
    val detailsResult by produceState<LiveTvSportsDetailsResult?>(
        initialValue = null,
        liveTvSportsEventKey(event),
        detailsReloadTick,
        visible,
    ) {
        if (!visible) return@produceState
        value = LiveTvSportsDetailsRepository.load(
            event = event,
            force = detailsReloadTick > 0,
        )
    }

    PlayerSidePanel(visible = visible, onDismiss = onDismiss, width = 460.dp) {
        Column(modifier = Modifier.fillMaxSize().padding(vertical = 14.dp)) {
            PlayerPanelHeader(
                title = stringResource(Res.string.player_match_details),
                modifier = Modifier.padding(horizontal = 18.dp),
            ) {
                PlayerDialogButton(
                    label = stringResource(Res.string.action_close),
                    onClick = onDismiss,
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = event.league.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = tokens.colors.textMuted,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    when (event.state) {
                        LiveTvSportsState.Live ->
                            LiveTvSportsLiveBadge(statusDetail = event.statusDetail)
                        LiveTvSportsState.Upcoming -> Text(
                            text = formatSportsStart(event.startMillis, nowMillis),
                            style = MaterialTheme.typography.labelLarge,
                            color = tokens.colors.accent,
                            fontWeight = FontWeight.SemiBold,
                        )
                        LiveTvSportsState.Finished -> Text(
                            text = event.statusDetail.ifBlank {
                                formatSportsStart(event.startMillis, nowMillis)
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = tokens.colors.textMuted,
                        )
                    }
                }
                if (event.competitors.size >= 2) {
                    event.competitors.forEach { competitor ->
                        LiveTvSportsCompetitorRow(
                            competitor = competitor,
                            showScore = !hideScores &&
                                event.state != LiveTvSportsState.Upcoming,
                            dimmed = !hideScores &&
                                event.state == LiveTvSportsState.Finished &&
                                event.competitors.any { it.isWinner } &&
                                !competitor.isWinner,
                        )
                    }
                    if (hideScores && event.state != LiveTvSportsState.Upcoming) {
                        Text(
                            text = stringResource(Res.string.live_tv_sports_vs),
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.colors.textMuted,
                        )
                    }
                } else {
                    Text(
                        text = event.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = tokens.colors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (event.broadcasts.isNotEmpty()) {
                    Text(
                        text = stringResource(
                            Res.string.live_tv_sports_broadcast,
                            event.broadcasts.joinToString(", "),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textMuted,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
                ) {
                    LiveTvPanelFilterChip(
                        label = stringResource(Res.string.live_tv_sports_tab_stats),
                        selected = selectedTab == "stats",
                        onClick = { selectedTab = "stats" },
                    )
                    LiveTvPanelFilterChip(
                        label = stringResource(Res.string.live_tv_sports_tab_standings),
                        selected = selectedTab == "standings",
                        onClick = { selectedTab = "standings" },
                    )
                }
                val spoilerHidden = hideScores && event.state != LiveTvSportsState.Upcoming
                when (selectedTab) {
                    "standings" -> {
                        if (spoilerHidden) {
                            LiveTvSportsSpoilerNotice()
                        } else {
                            LiveTvSportsDetailsBody(
                                result = detailsResult,
                                onRetry = { detailsReloadTick += 1 },
                            ) { details ->
                                if (details.standings.isEmpty()) {
                                    Text(
                                        text = stringResource(
                                            Res.string.live_tv_sports_standings_empty,
                                        ),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = tokens.colors.textMuted,
                                    )
                                } else {
                                    LiveTvSportsStandingsTable(
                                        event = event,
                                        groups = details.standings,
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        if (spoilerHidden) {
                            LiveTvSportsSpoilerNotice()
                        } else {
                            LiveTvSportsDetailsBody(
                                result = detailsResult,
                                onRetry = { detailsReloadTick += 1 },
                            ) { details ->
                                LiveTvSportsStatsSections(event = event, details = details)
                            }
                        }
                    }
                }
            }
        }
    }
}
