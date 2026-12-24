package com.nuvio.app.features.player

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.streams.StreamItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.player_audio_source_sync_already
import nuvio.composeapp.generated.resources.player_audio_source_sync_done
import nuvio.composeapp.generated.resources.player_audio_source_sync_failed
import org.jetbrains.compose.resources.getString
import kotlin.math.abs

/**
 * Frente 2 do JOTV: ao escolher o som de outra fonte, a sincronia dispara
 * sozinha em segundo plano (legenda embutida dos dois arquivos, senão
 * correlação dos envelopes — ver [measureExternalAudioShift]). Só aplica com
 * certeza, no mesmo atraso do ajuste manual; mexer no atraso à mão, trocar o
 * som, a fonte ou o episódio cancela a tentativa. Deslocamento de até 40 ms
 * não vale um corte no som: avisa que já estavam juntos e não mexe.
 */
internal fun PlayerScreenRuntime.startExternalAudioAutoSync(audioStream: StreamItem, audioUrl: String) {
    cancelExternalAudioAutoSync()
    val generation = ++externalAudioAutoSyncGeneration
    val videoUrl = activeSourceUrl
    val videoHeaders = activeSourceHeaders
    val audioHeaders = sanitizePlaybackHeaders(audioStream.behaviorHints.proxyHeaders?.request)
    val positionMs = playbackSnapshot.positionMs.coerceAtLeast(0L)
    val durationMs = playbackSnapshot.durationMs
    val delayAtStartMs = audioDelayMs
    if (delayBeforeExternalAudioSyncMs == null) delayBeforeExternalAudioSyncMs = delayAtStartMs
    val videoIdAtStart = activeVideoId
    externalAudioAutoSyncJob = scope.launch {
        try {
            val result = measureExternalAudioShift(
                videoUrl = videoUrl,
                videoHeaders = videoHeaders,
                audioUrl = audioUrl,
                audioHeaders = audioHeaders,
                positionMs = positionMs,
                durationMs = durationMs,
            )
            // Trocou som/fonte/episódio ou mexeu no atraso à mão: manual ganha.
            if (generation != externalAudioAutoSyncGeneration) return@launch
            if (activeSourceAudioUrl != audioUrl || activeSourceUrl != videoUrl) return@launch
            if (activeVideoId != videoIdAtStart) return@launch
            if (audioDelayMs != delayAtStartMs) {
                InAppLogger.info("Player/AudioSync", "manual delay won, auto sync skipped")
                return@launch
            }
            if (result == null) {
                NuvioToastController.show(getString(Res.string.player_audio_source_sync_failed))
                return@launch
            }
            if (abs(result.shiftMs) <= ALREADY_IN_SYNC_MS) {
                // Já estavam juntos: o atraso certo é zero.
                if (audioDelayMs != 0) setAudioDelay(0)
                NuvioToastController.show(getString(Res.string.player_audio_source_sync_already))
                return@launch
            }
            val delayMs = audioDelayForShiftMs(result.shiftMs)
            setAudioDelay(delayMs)
            InAppLogger.info(
                "Player/AudioSync",
                "applied delayMs=$delayMs shiftMs=${result.shiftMs} subtitles=${result.viaEmbeddedSubtitles}",
            )
            NuvioToastController.show(
                getString(Res.string.player_audio_source_sync_done, formatSyncDelay(delayMs)),
            )
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            InAppLogger.info("Player/AudioSync", "auto sync failed: ${error.message}")
        }
    }
}

internal fun PlayerScreenRuntime.cancelExternalAudioAutoSync() {
    externalAudioAutoSyncGeneration++
    externalAudioAutoSyncJob?.cancel()
    externalAudioAutoSyncJob = null
}

private fun formatSyncDelay(delayMs: Int): String {
    val sign = if (delayMs > 0) "+" else if (delayMs < 0) "-" else ""
    val absolute = abs(delayMs)
    val seconds = absolute / 1_000
    val millis = absolute % 1_000
    return if (millis == 0) "$sign${seconds}s" else "$sign$seconds.${millis.toString().padStart(3, '0').trimEnd('0')}s"
}

private const val ALREADY_IN_SYNC_MS = 40L
