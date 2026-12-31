package com.nuvio.app.features.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.glass.ambientLiquidGlass
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.debrid.DirectDebridPlayableResult
import com.nuvio.app.features.debrid.DirectDebridPlaybackResolver
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.smartRuntimeSeconds
import com.nuvio.app.features.usenet.UsenetPlayback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.player_buffering_notice_switch
import nuvio.composeapp.generated.resources.player_buffering_notice_title
import nuvio.composeapp.generated.resources.player_startup_timeout_cancel
import nuvio.composeapp.generated.resources.player_startup_timeout_countdown
import nuvio.composeapp.generated.resources.player_startup_timeout_switch_now
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Clock

// Lote 6 (ideia do Davi, 2026-12-24): aviso pequeno no topo quando a fonte
// trava repetido, oferecendo trocar pra próxima melhor fonte conhecida.
// Nunca troca sozinho; dispensado/expirado não volta no mesmo episódio/filme
// na mesma sessão de player. Só VOD, nunca no buffering inicial.

private const val BUFFERING_POLL_MS = 500L
private const val BUFFERING_LONG_STALL_MS = 8_000L
private const val BUFFERING_MIN_STALL_MS = 800L
private const val BUFFERING_WINDOW_MS = 60_000L
private const val BUFFERING_STALLS_IN_WINDOW = 3
private const val BUFFERING_GRACE_MS = 5_000L
private const val BUFFERING_NOTICE_VISIBLE_MS = 5_000L
private const val BUFFERING_SEEK_JUMP_MS = 10_000L

private fun PlayerScreenRuntime.bufferingNoticeVideoKey(): String =
    "$parentMetaId:$activeVideoId:$activeSeasonNumber:$activeEpisodeNumber"

/**
 * Watches the playback snapshot for repeated/long rebuffering on the current
 * source and, when it crosses the threshold, offers the next best known
 * source. Counting lives in this effect, keyed by video + source, so it
 * never leaks between episodes or sources.
 */
@Composable
internal fun PlayerScreenRuntime.BindBufferingNotice() {
    LaunchedEffect(activeVideoId, activeSeasonNumber, activeEpisodeNumber, activeSourceUrl) {
        if (isLiveTvPlayback) return@LaunchedEffect
        var hasPlayed = false
        var graceUntilMs = 0L
        var stallStartMs: Long? = null
        var lastPositionMs = -1L
        var lastOfferAttemptMs = 0L
        val stallEndsMs = ArrayDeque<Long>()
        while (true) {
            delay(BUFFERING_POLL_MS)
            val now = Clock.System.now().toEpochMilliseconds()
            val snapshot = playbackSnapshot
            if (snapshot.isPlaying && initialLoadCompleted) {
                if (!hasPlayed) {
                    hasPlayed = true
                    graceUntilMs = now + BUFFERING_GRACE_MS
                }
            }
            // A seek jump rebuffers on purpose; give it a grace window.
            if (lastPositionMs >= 0L &&
                abs(snapshot.positionMs - lastPositionMs) > BUFFERING_SEEK_JUMP_MS
            ) {
                graceUntilMs = maxOf(graceUntilMs, now + BUFFERING_GRACE_MS)
                stallStartMs = null
            }
            lastPositionMs = snapshot.positionMs

            val eligible = hasPlayed &&
                !isMiniPresentation &&
                shouldPlay &&
                errorMessage == null &&
                !isScrubbingTimeline &&
                pendingSeekTarget == null &&
                bufferingNoticeCandidate == null &&
                bufferingNoticeDismissedForVideo != bufferingNoticeVideoKey()
            val stalling = eligible &&
                snapshot.isLoading &&
                !snapshot.isOpening &&
                !snapshot.isPlaying &&
                now >= graceUntilMs
            if (!stalling) {
                val started = stallStartMs
                if (started != null) {
                    stallStartMs = null
                    if (eligible && now - started >= BUFFERING_MIN_STALL_MS) {
                        stallEndsMs.addLast(now)
                        while (stallEndsMs.isNotEmpty() &&
                            now - stallEndsMs.first() > BUFFERING_WINDOW_MS
                        ) {
                            stallEndsMs.removeFirst()
                        }
                        if (stallEndsMs.size >= BUFFERING_STALLS_IN_WINDOW &&
                            now - lastOfferAttemptMs >= BUFFERING_WINDOW_MS
                        ) {
                            lastOfferAttemptMs = now
                            offerBufferingNoticeCandidate()
                        }
                    }
                }
                continue
            }
            val started = stallStartMs ?: now.also { stallStartMs = it }
            if (now - started >= BUFFERING_LONG_STALL_MS &&
                now - lastOfferAttemptMs >= BUFFERING_WINDOW_MS
            ) {
                lastOfferAttemptMs = now
                offerBufferingNoticeCandidate()
            }
        }
    }

    // Expires on its own; expiring counts as dismissed for this video.
    LaunchedEffect(bufferingNoticeCandidate) {
        if (bufferingNoticeCandidate == null) return@LaunchedEffect
        delay(BUFFERING_NOTICE_VISIBLE_MS)
        dismissBufferingNotice()
    }
}

/**
 * Picks the next best already-known source (same ranking auto source
 * selection uses, current source excluded) and shows the notice. With no
 * candidate known, nothing is shown.
 */
private fun PlayerScreenRuntime.offerBufferingNoticeCandidate() {
    val known = sourceStreamsState.groups.flatMap { it.streams }
    if (known.isEmpty()) return
    val tried = buildSet {
        activeStream?.playerSourceIdentityKey()?.let(::add)
        addAll(bufferingNoticeTriedKeys)
    }
    val candidate = nextSourceFallbackCandidate(
        streams = known,
        settings = playerSettingsUiState,
        triedKeys = tried,
        failedAddonId = activeProviderAddonId,
        failedInfoHash = activeStream?.p2pInfoHash ?: currentStreamInfoHash,
        runtimeSeconds = smartRuntimeSeconds(
            contentType ?: parentMetaType,
            parentMetaId,
            activeVideoId,
            activeSeasonNumber,
            activeEpisodeNumber,
        ),
    ) ?: return
    bufferingNoticeCandidate = candidate
}

internal fun PlayerScreenRuntime.dismissBufferingNotice() {
    bufferingNoticeCandidate = null
    bufferingNoticeDismissedForVideo = bufferingNoticeVideoKey()
}

/** User accepted the offer: resolve the candidate and play it from here. */
internal fun PlayerScreenRuntime.acceptBufferingNotice() {
    val candidate = bufferingNoticeCandidate ?: return
    val videoId = activeVideoId ?: run {
        dismissBufferingNotice()
        return
    }
    bufferingNoticeCandidate = null
    bufferingNoticeDismissedForVideo = bufferingNoticeVideoKey()
    candidate.playerSourceIdentityKey()?.let(bufferingNoticeTriedKeys::add)
    val season = activeSeasonNumber
    val episode = activeEpisodeNumber
    scope.launch {
        val playable = if (candidate.needsUsenetPreparation) {
            try {
                UsenetPlayback.prepare(candidate, season, episode)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        } else {
            when (val resolved = DirectDebridPlaybackResolver.resolveToPlayableStream(candidate, season, episode)) {
                is DirectDebridPlayableResult.Success -> resolved.stream
                else -> null
            }
        }
        val url = playable?.playableDirectUrl
        if (playable == null || url.isNullOrBlank()) return@launch
        // Same path the source panel and the error fallback use: keeps the
        // current position, headers, subtitles and stream metadata.
        playReplacementSource(playable, url, videoId)
    }
}

@Composable
internal fun PlayerScreenRuntime.BufferingNotice(modifier: Modifier = Modifier) {
    val candidate: StreamItem = bufferingNoticeCandidate ?: return
    val tokens = MaterialTheme.nuvio
    val density = LocalDensity.current
    var dragX by remember(candidate) { mutableFloatStateOf(0f) }
    val dismissThresholdPx = with(density) { 96.dp.toPx() }
    val shape = RoundedCornerShape(999.dp)

    AnimatedVisibility(
        visible = true,
        modifier = modifier,
        enter = fadeIn() + slideInVertically { -it / 2 },
        exit = fadeOut() + slideOutVertically { -it / 2 },
    ) {
        Row(
            modifier = Modifier
                .offset { IntOffset(dragX.roundToInt(), 0) }
                .widthIn(max = 420.dp)
                .clip(shape)
                .ambientLiquidGlass(
                    shape = shape,
                    tint = Color(0xFF17171A).copy(alpha = 0.72f),
                    fallback = Color(0xFF17171A).copy(alpha = 0.94f),
                    blurRadius = 24.dp,
                    refractionHeight = 10.dp,
                    refractionAmount = 14.dp,
                )
                .border(
                    width = 1.dp,
                    color = Color.White.copy(alpha = 0.1f),
                    shape = shape,
                )
                .pointerInput(candidate) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (abs(dragX) >= dismissThresholdPx) {
                                dismissBufferingNotice()
                            } else {
                                dragX = 0f
                            }
                        },
                        onDragCancel = { dragX = 0f },
                    ) { change, dragAmount ->
                        change.consume()
                        dragX += dragAmount
                    }
                }
                .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(Res.string.player_buffering_notice_title),
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(Res.string.player_buffering_notice_switch),
                color = tokens.colors.onAccent,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(shape)
                    .background(tokens.colors.accent)
                    .clickable { acceptBufferingNotice() }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }
}

/** Cancela a troca por relogio de abertura so pra fonte atual nesta tentativa. */
internal fun PlayerScreenRuntime.cancelStartupTimeoutSwitch() {
    startupTimeoutCancelledForUrl = activeSourceUrl
    startupTimeoutCountdownSeconds = null
}

/** Pede a troca imediata; o relogio no Effects dispara o fallback existente. */
internal fun PlayerScreenRuntime.switchSourceNowFromStartupTimeout() {
    startupTimeoutSwitchNowRequested = true
    startupTimeoutCountdownSeconds = null
}

/**
 * Origin PR#652: contagem dos ultimos segundos antes de trocar uma fonte que
 * nao comecou, com cancelar (fica nesta fonte) e trocar ja. O relogio e a
 * troca moram no Effects/fallback; aqui e so o aviso.
 */
@Composable
internal fun PlayerScreenRuntime.StartupTimeoutNotice(modifier: Modifier = Modifier) {
    val remainingSeconds = startupTimeoutCountdownSeconds ?: return
    if (initialLoadCompleted || playbackSnapshot.isPlaying || errorMessage != null) return
    val tokens = MaterialTheme.nuvio
    val shape = RoundedCornerShape(999.dp)
    AnimatedVisibility(
        visible = true,
        modifier = modifier,
        enter = fadeIn() + slideInVertically { -it / 2 },
        exit = fadeOut() + slideOutVertically { -it / 2 },
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .clip(shape)
                .ambientLiquidGlass(
                    shape = shape,
                    tint = Color(0xFF17171A).copy(alpha = 0.72f),
                    fallback = Color(0xFF17171A).copy(alpha = 0.94f),
                    blurRadius = 24.dp,
                    refractionHeight = 10.dp,
                    refractionAmount = 14.dp,
                )
                .border(
                    width = 1.dp,
                    color = Color.White.copy(alpha = 0.1f),
                    shape = shape,
                )
                .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(
                    Res.string.player_startup_timeout_countdown,
                    remainingSeconds,
                ),
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(Res.string.player_startup_timeout_cancel),
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(shape)
                    .clickable { cancelStartupTimeoutSwitch() }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
            Text(
                text = stringResource(Res.string.player_startup_timeout_switch_now),
                color = tokens.colors.onAccent,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(shape)
                    .background(tokens.colors.accent)
                    .clickable { switchSourceNowFromStartupTimeout() }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }
}
