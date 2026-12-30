package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.livetv.LiveTvRepository
import com.nuvio.app.features.livetv.LiveTvSportsSession
import com.nuvio.app.features.livetv.LiveTvSportsSource
import com.nuvio.app.features.livetv.LiveTvSportsState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.player_error_source_startup_timeout
import nuvio.composeapp.generated.resources.player_error_stream_ended_early
import nuvio.composeapp.generated.resources.player_sports_reconnecting
import nuvio.composeapp.generated.resources.player_sports_switching_source
import org.jetbrains.compose.resources.getString

// Troca automatica de fonte do SportsHub (10134, modelo do Enhanced
// adaptado): fonte do jogo que falha com erro duro, acaba antes da
// hora ou pendura carregando troca sozinha -- primeiro tenta a mesma
// stream com link novo (link ao vivo expira), depois a proxima fonte
// casada (canal/addon, qualidade perto da atual). Buffering comum nao
// troca sozinho: so o relogio de abertura configurado (0 = desligado)
// e erro duro chegam aqui. Highlights/replay nao tem substituta ao
// vivo; jogo encerrado nao volta pra canal.

private const val MAX_SPORTS_FALLBACKS = 8
private const val SPORTS_STABLE_PLAYBACK_MS = 60_000L

internal fun PlayerScreenRuntime.resetSportsFallback() {
    sportsFallbackJob?.cancel()
    sportsFallbackJob = null
    forgetFailedSportsSources()
}

private fun PlayerScreenRuntime.forgetFailedSportsSources() {
    sportsFallbackTriedKeys.clear()
    sportsFallbackRenewedKeys.clear()
    sportsFallbackAttempts = 0
}

@Composable
internal fun PlayerScreenRuntime.BindSportsFallbackEffects(isLoading: Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(activeSourceUrl, isLoading, initialLoadCompleted, errorMessage) {
        val session = sportsSession ?: return@LaunchedEffect
        if (errorMessage != null) return@LaunchedEffect
        if (!isLoading) {
            // Tocando estavel: as fontes que falharam voltam a ser candidatas.
            delay(SPORTS_STABLE_PLAYBACK_MS)
            if (playbackSnapshot.isPlaying) forgetFailedSportsSources()
        } else if (!session.isReplay && (initialLoadCompleted || isLiveSource)) {
            // Pendurada carregando (rebuffer infinito ou canal que nao
            // abre): mesmo relogio de abertura do VOD; 0 desliga.
            val timeoutSeconds =
                playerSettingsUiState.streamAutoPlayFallbackStartupTimeoutSeconds
            if (timeoutSeconds <= 0) return@LaunchedEffect
            delay(timeoutSeconds * 1_000L)
            if (shouldPlay && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                trySportsFallbackAfterError(
                    getString(Res.string.player_error_source_startup_timeout, timeoutSeconds),
                )
            }
        }
    }
}

/** Stream acabou mas o jogo nao: troca pra outra fonte casada. */
internal fun PlayerScreenRuntime.trySportsFallbackAfterEnd(): Boolean {
    if (sportsFallbackJob?.isActive == true) return true
    val session = sportsSession ?: return false
    if (errorMessage != null || session.isReplay) return false
    if (session.currentEvent().state == LiveTvSportsState.Finished) return false
    return startSportsFallback(message = null)
}

internal fun PlayerScreenRuntime.trySportsFallbackAfterError(message: String?): Boolean {
    if (sportsFallbackJob?.isActive == true) return true
    return startSportsFallback(message)
}

private fun PlayerScreenRuntime.startSportsFallback(message: String?): Boolean {
    val session = sportsSession ?: return false
    if (isPartyControlLocked || isNetworkOffline()) return false
    if (sportsFallbackAttempts >= MAX_SPORTS_FALLBACKS) return false
    val failedUrl = activeSourceUrl
    if (failedUrl.isBlank()) return false
    val current = session.source(
        url = failedUrl,
        addonId = activeProviderAddonId,
        videoId = activeSportsChannelId ?: activeVideoId,
        title = activeStreamTitle,
        subtitle = activeStreamSubtitle,
    )
    if (current?.isHighlights == true) return false
    val canRenew = current != null &&
        current.channel == null &&
        initialLoadCompleted &&
        current.key !in sportsFallbackRenewedKeys
    val canSwitch = !session.isReplay &&
        session.currentEvent().state != LiveTvSportsState.Finished
    if (!canRenew && !canSwitch) return false

    current?.key?.let(sportsFallbackTriedKeys::add)
    errorMessage = null
    sportsFallbackJob = scope.launch {
        val replaced = (canRenew && current != null &&
            renewSportsSource(session, current, failedUrl)) ||
            (canSwitch && playNextSportsSource(session, current, failedUrl))
        if (replaced || activeSourceUrl != failedUrl) return@launch
        errorMessage = message ?: getString(Res.string.player_error_stream_ended_early)
        controlsVisible = !playerControlsLocked
    }
    return true
}

private suspend fun PlayerScreenRuntime.renewSportsSource(
    session: LiveTvSportsSession,
    current: LiveTvSportsSource,
    failedUrl: String,
): Boolean {
    sportsFallbackRenewedKeys += current.key
    NuvioToastController.show(getString(Res.string.player_sports_reconnecting))
    val renewed = session.withNewLink(current.stream, isDead = true)
    val url = renewed?.playableDirectUrl
    if (renewed == null || url == null || url == failedUrl || activeSourceUrl != failedUrl) {
        return false
    }
    InAppLogger.info(
        "Player/Sports",
        "source stopped, playing it again with a new link addon=${renewed.addonName}",
    )
    switchToSource(renewed, saveForReuse = false)
    return activeSourceUrl != failedUrl
}

private suspend fun PlayerScreenRuntime.playNextSportsSource(
    session: LiveTvSportsSession,
    current: LiveTvSportsSource?,
    failedUrl: String,
): Boolean {
    while (sportsFallbackAttempts < MAX_SPORTS_FALLBACKS) {
        val next = session.nextSource(current, sportsFallbackTriedKeys)
            ?: run {
                session.loadMissing()
                session.nextSource(current, sportsFallbackTriedKeys)
            }
            ?: return false
        sportsFallbackTriedKeys += next.key
        sportsFallbackAttempts++

        val channel = next.channel?.channel
        if (channel != null) {
            val prepared = try {
                LiveTvRepository.prepareForPlayback(channel)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                continue
            }
            if (activeSourceUrl != failedUrl) return true
            if (prepared.streamUrl.isBlank() || prepared.streamUrl == failedUrl) continue
            showSportsSourceSwitch(channel.name)
            switchToPreparedLiveChannel(prepared)
            return true
        }

        val playable = session.withNewLink(next.stream)
        if (activeSourceUrl != failedUrl) return true
        val url = playable?.playableDirectUrl
        if (playable == null || url == null || url == failedUrl) continue
        showSportsSourceSwitch(
            "${playable.addonName} · ${playable.streamLabel.lineSequence().first()}",
        )
        switchToSource(playable, saveForReuse = false)
        if (activeSourceUrl != failedUrl) return true
    }
    return false
}

private suspend fun PlayerScreenRuntime.showSportsSourceSwitch(name: String) {
    InAppLogger.info(
        "Player/Sports",
        "source failed, switching to $name attempt=$sportsFallbackAttempts",
    )
    NuvioToastController.show(getString(Res.string.player_sports_switching_source, name))
}
