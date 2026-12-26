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
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.downloads.DownloadItem
import com.nuvio.app.features.downloads.DownloadsRepository
import com.nuvio.app.features.downloads.LiveRecordingSourceKind
import com.nuvio.app.features.downloads.RecordingAlternateSource
import com.nuvio.app.features.downloads.RecordingStartResult
import com.nuvio.app.features.downloads.formatBytes
import com.nuvio.app.features.downloads.formatClipTime
import com.nuvio.app.features.downloads.liveRecordingSourceKind
import com.nuvio.app.features.livetv.LiveTvEpgProgram
import com.nuvio.app.features.livetv.LiveTvRepository
import com.nuvio.app.features.livetv.currentProgram
import com.nuvio.app.features.livetv.formatLiveTvEpgTime
import kotlin.time.Clock
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.player_live_record
import nuvio.composeapp.generated.resources.player_live_record_already
import nuvio.composeapp.generated.resources.player_live_record_blocked_drm
import nuvio.composeapp.generated.resources.player_live_record_blocked_storage
import nuvio.composeapp.generated.resources.player_live_record_blocked_unsupported
import nuvio.composeapp.generated.resources.player_live_record_limit
import nuvio.composeapp.generated.resources.player_live_record_manual
import nuvio.composeapp.generated.resources.player_live_record_no_epg
import nuvio.composeapp.generated.resources.player_live_record_now
import nuvio.composeapp.generated.resources.player_live_record_note
import nuvio.composeapp.generated.resources.player_live_record_started
import nuvio.composeapp.generated.resources.player_live_record_started_until
import nuvio.composeapp.generated.resources.player_live_record_status
import nuvio.composeapp.generated.resources.player_live_record_stop
import nuvio.composeapp.generated.resources.player_live_record_stopping
import nuvio.composeapp.generated.resources.player_live_record_until_program_end
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

// Frente 2 (2026-12-26): gravar canal de TV no player ao vivo.
// Comecar/parar na mao e, quando ha EPG, gravar ate o fim do programa
// atual. A gravacao e um item de downloads: sobrevive a sair do player
// (job foreground + notificacao com parar), tetos e failover de copia
// ficam registrados no item. Bloqueios com aviso claro, sem enfileirar:
// DRM declarado e protocolo/formato nao gravavel (DASH, rtsp/rtmp/udp).

/** Why this channel cannot be recorded, or null when it can. */
internal fun PlayerScreenRuntime.liveRecordingBlockedReason(): StringResource? = when {
    activeStream?.behaviorHints?.clearKeys != null ->
        Res.string.player_live_record_blocked_drm
    PlaybackDrmRegistry.forUrl(activeSourceUrl) != null ->
        Res.string.player_live_record_blocked_drm
    liveRecordingSourceKind(activeSourceUrl) == LiveRecordingSourceKind.Unsupported ->
        Res.string.player_live_record_blocked_unsupported
    else -> null
}

/**
 * EPG program airing on this channel now. After a failover the playing
 * copy id is an alternate, so the representative channel (whose id keys
 * the guide) is found through its alternates too.
 */
internal fun PlayerScreenRuntime.currentLiveProgram(nowMillis: Long): LiveTvEpgProgram? {
    val state = LiveTvRepository.uiState.value
    val channelId = activeVideoId ?: return null
    state.epgPrograms[channelId]?.currentProgram(nowMillis)?.let { return it }
    val representative = state.channels.firstOrNull { channel ->
        channel.alternates.any { alternate -> alternate.id == channelId }
    } ?: return null
    return state.epgPrograms[representative.id]?.currentProgram(nowMillis)
}

internal fun PlayerScreenRuntime.openLiveRecordingPanel() {
    showLiveRecordingPanel = true
    controlsActivityTick += 1
}

internal fun PlayerScreenRuntime.startLiveRecording(untilProgramEnd: Boolean) {
    val blocked = liveRecordingBlockedReason()
    if (blocked != null) {
        scope.launch { NuvioToastController.show(getString(blocked)) }
        return
    }
    val channelId = activeVideoId?.takeIf { it.isNotBlank() } ?: return
    val nowMillis = Clock.System.now().toEpochMilliseconds()
    val program = currentLiveProgram(nowMillis)
    val plannedEnd = if (untilProgramEnd) program?.endMillis else null
    val channelName = activeStreamTitle
    val sourceUrl = activeSourceUrl
    val sourceHeaders = activeSourceHeaders
    val logo = activeLogo
    val group = activeStreamSubtitle
    val alternates = liveAlternateChannels
    showLiveRecordingPanel = false
    controlsActivityTick += 1
    scope.launch {
        // Backup copies resolve the same way playback failover resolves
        // them (addon/Stalker); DRM or unrecordable copies stay out.
        val resolvedAlternates = alternates.mapNotNull { alternate ->
            val prepared = runCatching {
                LiveTvRepository.prepareForPlayback(alternate)
            }.getOrDefault(alternate)
            if (prepared.drm != null ||
                liveRecordingSourceKind(prepared.streamUrl) == LiveRecordingSourceKind.Unsupported
            ) {
                null
            } else {
                RecordingAlternateSource(
                    url = prepared.streamUrl,
                    headers = prepared.headers,
                    channelName = prepared.name,
                )
            }
        }
        val result = DownloadsRepository.enqueueRecording(
            channelId = channelId,
            channelName = channelName,
            programTitle = program?.title,
            plannedEndEpochMs = plannedEnd,
            logo = logo,
            group = group,
            sourceUrl = sourceUrl,
            sourceHeaders = sourceHeaders,
            alternates = resolvedAlternates,
        )
        // Result and copy count only: source URLs (tokens) never log.
        InAppLogger.info(
            "Player/LiveRecording",
            "start result=${result.name} untilProgramEnd=$untilProgramEnd " +
                "copies=${resolvedAlternates.size + 1} hasEpg=${program != null}",
        )
        val message = when (result) {
            RecordingStartResult.Started -> if (plannedEnd != null) {
                getString(
                    Res.string.player_live_record_started_until,
                    formatLiveTvEpgTime(plannedEnd),
                )
            } else {
                getString(Res.string.player_live_record_started)
            }
            RecordingStartResult.AlreadyRecording ->
                getString(Res.string.player_live_record_already)
            RecordingStartResult.LimitReached ->
                getString(Res.string.player_live_record_limit)
            RecordingStartResult.StorageLow ->
                getString(Res.string.player_live_record_blocked_storage)
            RecordingStartResult.Unsupported ->
                getString(Res.string.player_live_record_blocked_unsupported)
        }
        NuvioToastController.show(message)
    }
}

internal fun PlayerScreenRuntime.stopLiveRecording() {
    val channelId = activeVideoId ?: return
    val active = DownloadsRepository.activeRecordingForChannel(channelId) ?: return
    DownloadsRepository.stopRecording(active.id)
    showLiveRecordingPanel = false
    controlsActivityTick += 1
    InAppLogger.info("Player/LiveRecording", "stop requested from player")
    scope.launch {
        NuvioToastController.show(getString(Res.string.player_live_record_stopping))
    }
}

@Composable
internal fun PlayerLiveRecordingPanel(
    visible: Boolean,
    channelName: String,
    program: LiveTvEpgProgram?,
    blockedReason: StringResource?,
    activeRecording: DownloadItem?,
    nowMillis: Long,
    onRecordUntilProgramEnd: () -> Unit,
    onRecordManual: () -> Unit,
    onStopRecording: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!visible) return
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
                .widthIn(min = 280.dp, max = 380.dp)
                .padding(horizontal = 24.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Color.Black.copy(alpha = 0.88f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(Res.string.player_live_record),
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = channelName,
                color = Color.White.copy(alpha = 0.85f),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (activeRecording != null) {
                val startedAt = activeRecording.recordingStartedAtEpochMs
                    ?: activeRecording.createdAtEpochMs
                Text(
                    text = stringResource(
                        Res.string.player_live_record_status,
                        formatClipTime((nowMillis - startedAt).coerceAtLeast(0L)),
                        formatBytes(activeRecording.downloadedBytes),
                    ),
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(Res.string.player_live_record_note),
                    color = Color.White.copy(alpha = 0.7f),
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    Button(onClick = onStopRecording) {
                        Text(stringResource(Res.string.player_live_record_stop))
                    }
                }
            } else if (blockedReason != null) {
                Text(
                    text = stringResource(blockedReason),
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                if (program != null) {
                    Text(
                        text = stringResource(
                            Res.string.player_live_record_now,
                            program.title,
                            formatLiveTvEpgTime(program.endMillis),
                        ),
                        color = Color.White.copy(alpha = 0.85f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    Text(
                        text = stringResource(Res.string.player_live_record_no_epg),
                        color = Color.White.copy(alpha = 0.85f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Text(
                    text = stringResource(Res.string.player_live_record_note),
                    color = Color.White.copy(alpha = 0.7f),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (program != null) {
                    Button(
                        onClick = onRecordUntilProgramEnd,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            stringResource(
                                Res.string.player_live_record_until_program_end,
                                formatLiveTvEpgTime(program.endMillis),
                            ),
                        )
                    }
                }
                TextButton(
                    onClick = onRecordManual,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(Res.string.player_live_record_manual))
                }
            }
        }
    }
}

/** Active recording of [channelId] from the downloads list, live-updated. */
@Composable
internal fun rememberActiveLiveRecording(channelId: String?): DownloadItem? {
    val downloadsState by DownloadsRepository.uiState.collectAsStateWithLifecycle()
    if (channelId.isNullOrBlank()) return null
    return downloadsState.items.firstOrNull { item ->
        item.isRecording && item.isActive && item.videoId == channelId
    }
}
