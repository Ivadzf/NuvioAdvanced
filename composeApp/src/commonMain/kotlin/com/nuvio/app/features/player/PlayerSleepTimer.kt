package com.nuvio.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.nuvio
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.player_sleep_timer
import nuvio.composeapp.generated.resources.player_sleep_timer_armed_end
import nuvio.composeapp.generated.resources.player_sleep_timer_armed_minutes
import nuvio.composeapp.generated.resources.player_sleep_timer_cancel
import nuvio.composeapp.generated.resources.player_sleep_timer_cancelled
import nuvio.composeapp.generated.resources.player_sleep_timer_continue
import nuvio.composeapp.generated.resources.player_sleep_timer_end_of_item
import nuvio.composeapp.generated.resources.player_sleep_timer_fired_message
import nuvio.composeapp.generated.resources.player_sleep_timer_fired_title
import nuvio.composeapp.generated.resources.player_sleep_timer_minutes
import nuvio.composeapp.generated.resources.player_sleep_timer_note
import nuvio.composeapp.generated.resources.player_sleep_timer_off
import nuvio.composeapp.generated.resources.player_sleep_timer_stay_paused
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

// Frente 4 (miudezas): sleep timer no player (VOD e TV ao vivo). Ideia
// vista nas forks Lucid/One-M (GPL-3.0); implementacao propria.
//
// Regras escolhidas:
// - Timer em minutos e de relogio: continua contando ao trocar de fonte,
//   episodio ou canal, e pausa o que estiver tocando quando vencer.
// - Timer de fim de titulo vale so p/ o titulo armado: segura o autoplay
//   do proximo episodio e pausa no fim de verdade (isEnded). Se a pessoa
//   trocar de episodio na mao antes, ele cancela e avisa.
// - Ao disparar, pausa e mostra o aviso com "continuar assistindo";
//   retomar pelos controles/sessao de midia tambem dispensa o aviso.

internal val PlayerSleepTimerMinuteOptions: List<Int> = listOf(15, 30, 45, 60)

internal fun sleepTimerItemKey(
    videoId: String?,
    parentMetaId: String,
    seasonNumber: Int?,
    episodeNumber: Int?,
): String = "${videoId ?: parentMetaId}:${seasonNumber ?: -1}:${episodeNumber ?: -1}"

internal fun shouldFireSleepTimerAtEnd(
    endOfItemArmed: Boolean,
    armedItemKey: String?,
    currentItemKey: String,
    isEnded: Boolean,
    isLiveTvPlayback: Boolean,
): Boolean = endOfItemArmed && !isLiveTvPlayback && isEnded && armedItemKey == currentItemKey

internal val PlayerScreenRuntime.sleepTimerActive: Boolean
    get() = sleepTimerMinutes != null || sleepTimerEndOfItem

internal fun PlayerScreenRuntime.currentSleepTimerItemKey(): String = sleepTimerItemKey(
    videoId = activeVideoId,
    parentMetaId = parentMetaId,
    seasonNumber = activeSeasonNumber,
    episodeNumber = activeEpisodeNumber,
)

internal fun PlayerScreenRuntime.armSleepTimerMinutes(minutes: Int) {
    sleepTimerJob?.cancel()
    sleepTimerEndOfItem = false
    sleepTimerItemKey = null
    sleepTimerMinutes = minutes
    showSleepTimerPanel = false
    sleepTimerJob = scope.launch {
        NuvioToastController.show(getString(Res.string.player_sleep_timer_armed_minutes, minutes))
        delay(minutes * 60_000L)
        fireSleepTimer()
    }
}

internal fun PlayerScreenRuntime.armSleepTimerEndOfItem() {
    if (isLiveTvPlayback) return
    sleepTimerJob?.cancel()
    sleepTimerJob = null
    sleepTimerMinutes = null
    sleepTimerEndOfItem = true
    sleepTimerItemKey = currentSleepTimerItemKey()
    showSleepTimerPanel = false
    scope.launch {
        NuvioToastController.show(getString(Res.string.player_sleep_timer_armed_end))
    }
}

internal fun PlayerScreenRuntime.cancelSleepTimer(showToast: Boolean = true) {
    val wasActive = sleepTimerActive
    sleepTimerJob?.cancel()
    sleepTimerJob = null
    sleepTimerMinutes = null
    sleepTimerEndOfItem = false
    sleepTimerItemKey = null
    showSleepTimerPanel = false
    if (showToast && wasActive) {
        scope.launch {
            NuvioToastController.show(getString(Res.string.player_sleep_timer_cancelled))
        }
    }
}

internal fun PlayerScreenRuntime.fireSleepTimer() {
    sleepTimerJob = null
    sleepTimerMinutes = null
    sleepTimerEndOfItem = false
    sleepTimerItemKey = null
    showSleepTimerPanel = false
    cancelNextEpisodeAutoPlay()
    shouldPlay = false
    playerController?.pause()
    controlsVisible = false
    sleepTimerFiredPlaybackPaused = false
    sleepTimerFired = true
}

internal fun PlayerScreenRuntime.maybeFireSleepTimerAtEnd() {
    if (
        shouldFireSleepTimerAtEnd(
            endOfItemArmed = sleepTimerEndOfItem,
            armedItemKey = sleepTimerItemKey,
            currentItemKey = currentSleepTimerItemKey(),
            isEnded = playbackSnapshot.isEnded,
            isLiveTvPlayback = isLiveTvPlayback,
        )
    ) {
        fireSleepTimer()
    }
}

// Troca manual de episodio cancela o timer de fim de titulo (com aviso);
// o timer em minutos nao e afetado.
internal fun PlayerScreenRuntime.onSleepTimerItemChanged() {
    if (!sleepTimerEndOfItem) return
    if (sleepTimerItemKey == currentSleepTimerItemKey()) return
    cancelSleepTimer(showToast = true)
}

// Retomar enquanto o aviso esta aberto (controles, sessao de midia, PiP)
// responde o aviso, igual ao "ainda assistindo".
internal fun PlayerScreenRuntime.onSleepTimerPlaybackChanged(isPlaying: Boolean) {
    if (!sleepTimerFired) return
    if (!isPlaying) {
        sleepTimerFiredPlaybackPaused = true
    } else if (sleepTimerFiredPlaybackPaused) {
        sleepTimerFired = false
        shouldPlay = true
    }
}

internal fun PlayerScreenRuntime.onSleepTimerContinue() {
    sleepTimerFired = false
    if (playbackSnapshot.isEnded && nextEpisodeInfo?.hasAired == true) {
        playNextEpisode()
        return
    }
    if (playbackSnapshot.isEnded) {
        playerController?.seekTo(0L)
    }
    shouldPlay = true
    playerController?.play()
}

@Composable
internal fun PlayerSleepTimerPanel(
    visible: Boolean,
    armedMinutes: Int?,
    endOfItemArmed: Boolean,
    showEndOfItemOption: Boolean,
    onSelectMinutes: (Int) -> Unit,
    onSelectEndOfItem: () -> Unit,
    onCancelTimer: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!visible) return
    val accent = MaterialTheme.nuvio.colors.accent
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 260.dp, max = 340.dp)
                .padding(horizontal = 24.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Color.Black.copy(alpha = 0.88f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(vertical = 16.dp),
        ) {
            Text(
                text = stringResource(Res.string.player_sleep_timer),
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            PlayerSleepTimerMinuteOptions.forEach { minutes ->
                PlayerSleepTimerOptionRow(
                    label = stringResource(Res.string.player_sleep_timer_minutes, minutes),
                    selected = armedMinutes == minutes,
                    accent = accent,
                    onClick = { onSelectMinutes(minutes) },
                )
            }
            if (showEndOfItemOption) {
                PlayerSleepTimerOptionRow(
                    label = stringResource(Res.string.player_sleep_timer_end_of_item),
                    selected = endOfItemArmed,
                    accent = accent,
                    onClick = onSelectEndOfItem,
                )
            }
            if (armedMinutes != null || endOfItemArmed) {
                PlayerSleepTimerOptionRow(
                    label = stringResource(Res.string.player_sleep_timer_cancel),
                    selected = false,
                    accent = accent,
                    onClick = onCancelTimer,
                )
            } else {
                PlayerSleepTimerOptionRow(
                    label = stringResource(Res.string.player_sleep_timer_off),
                    selected = true,
                    accent = accent,
                    onClick = onDismiss,
                )
            }
            Text(
                text = stringResource(Res.string.player_sleep_timer_note),
                color = Color.White.copy(alpha = 0.7f),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun PlayerSleepTimerOptionRow(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = if (selected) accent else Color.White,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
        if (selected) {
            Text(
                text = "●",
                color = accent,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
internal fun PlayerSleepTimerFiredPrompt(
    visible: Boolean,
    onContinue: () -> Unit,
    onStayPaused: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!visible) return
    Column(
        modifier = modifier
            .widthIn(min = 260.dp, max = 360.dp)
            .padding(horizontal = 24.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Color.Black.copy(alpha = 0.88f))
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(Res.string.player_sleep_timer_fired_title),
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = stringResource(Res.string.player_sleep_timer_fired_message),
            color = Color.White.copy(alpha = 0.8f),
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onStayPaused) {
                Text(stringResource(Res.string.player_sleep_timer_stay_paused))
            }
            Button(onClick = onContinue) {
                Text(stringResource(Res.string.player_sleep_timer_continue))
            }
        }
    }
}
