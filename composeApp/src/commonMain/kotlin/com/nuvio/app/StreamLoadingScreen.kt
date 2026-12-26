package com.nuvio.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.player.OpeningOverlay
import com.nuvio.app.features.player.subtitleLoadingStatusMessage
import com.nuvio.app.features.streams.StreamLaunch
import com.nuvio.app.features.streams.StreamsUiState
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.debrid_resolving_stream
import nuvio.composeapp.generated.resources.direct_play_choose_source
import nuvio.composeapp.generated.resources.player_loading_preparing
import nuvio.composeapp.generated.resources.precise_probe_progress
import nuvio.composeapp.generated.resources.precise_probe_skip
import nuvio.composeapp.generated.resources.smart_streams_autoplay_candidate
import nuvio.composeapp.generated.resources.smart_streams_autoplay_searching
import nuvio.composeapp.generated.resources.streams_finding_source
import nuvio.composeapp.generated.resources.streams_loading_subtitles
import nuvio.composeapp.generated.resources.youtube_resolving_stream
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun StreamLoadingScreen(
    launch: StreamLaunch,
    state: StreamsUiState,
    showStatus: Boolean,
    resolvingDebridStream: Boolean,
    resolvingYouTubeStream: Boolean = false,
    onBack: () -> Unit,
    preparingPlayback: Boolean = false,
    /** Replaces the generic preparing text, such as the release automatic fallback is trying. */
    preparingMessage: String? = null,
    /** Play direto automático: cancela a escolha e abre a lista de fontes. */
    onChooseSource: (() -> Unit)? = null,
    /** Sondagem precisa: para de medir e escolhe com o que já tem. */
    onSkipPreciseProbe: (() -> Unit)? = null,
) {
    val preciseProbe = state.preciseProbeProgress
    val message = when {
        !showStatus -> null
        resolvingDebridStream -> stringResource(Res.string.debrid_resolving_stream)
        resolvingYouTubeStream -> stringResource(Res.string.youtube_resolving_stream)
        preparingPlayback -> preparingMessage ?: stringResource(Res.string.player_loading_preparing)
        state.overlayMessage == stringResource(Res.string.streams_loading_subtitles) -> subtitleLoadingStatusMessage()
        state.overlayMessage != null -> state.overlayMessage
        preciseProbe != null -> stringResource(
            Res.string.precise_probe_progress,
            preciseProbe.doneSources,
            preciseProbe.totalSources,
        )
        state.autoPlayStream == null && state.smartAutoPlaySearch != null -> {
            val search = state.smartAutoPlaySearch
            val searching = stringResource(Res.string.smart_streams_autoplay_searching, search.loadedSources, search.totalSources)
            search.candidateSummary?.takeIf { it.isNotBlank() }
                ?.let { "$searching\n" + stringResource(Res.string.smart_streams_autoplay_candidate, it) }
                ?: searching
        }
        state.autoPlayStream != null -> stringResource(Res.string.player_loading_preparing)
        else -> stringResource(Res.string.streams_finding_source)
    }
    // Lista acessível no automático (Frente 1) e sondagem cancelável
    // (Frente 2): botões sobre o overlay, sem quebrar o fluxo de voltar.
    val showChooseSource = onChooseSource != null &&
        state.isDirectAutoPlayFlow && state.autoPlayStream == null
    val showSkipProbe = onSkipPreciseProbe != null && preciseProbe != null
    Box(modifier = Modifier.fillMaxSize()) {
        OpeningOverlay(
            artwork = launch.background ?: launch.poster,
            logo = launch.logo,
            title = launch.title,
            onBack = onBack,
            horizontalSafePadding = 0.dp,
            message = message,
        )
        if (showChooseSource || showSkipProbe) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (showSkipProbe) {
                    LoadingActionButton(
                        text = stringResource(Res.string.precise_probe_skip),
                        onClick = { onSkipPreciseProbe?.invoke() },
                    )
                }
                if (showChooseSource) {
                    LoadingActionButton(
                        text = stringResource(Res.string.direct_play_choose_source),
                        onClick = { onChooseSource?.invoke() },
                    )
                }
            }
        }
    }
}

@Composable
private fun LoadingActionButton(text: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(Color.Black.copy(alpha = 0.45f))
            .border(1.dp, Color.White.copy(alpha = 0.45f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = Color.White,
            maxLines = 1,
        )
    }
}
