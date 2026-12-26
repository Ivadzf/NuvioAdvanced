package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.features.livetv.LiveTvAudioTrackOption
import com.nuvio.app.features.livetv.LiveTvChannel
import com.nuvio.app.features.livetv.LiveTvChannelSound
import com.nuvio.app.features.livetv.LiveTvRepository
import com.nuvio.app.features.livetv.preferredLiveTvAudioTrackIndex

// Frente 6 do Lote 2: som por canal (Tuvora), por perfil.
// Volume inicial (definido na folha do organizador) aplicado ao
// abrir o canal e no zap, pelo volume combinado existente (sistema
// ate 100%, ganho do motor acima). Faixa de audio preferida: a
// escolha explicita de faixa assistindo ao canal fica guardada p/
// ele e vence a preferencia geral de idioma na proxima abertura.
// Sem ajuste no canal, som atual intacto. Multiview nao e tocado:
// a janela principal segue estas regras, as demais o foco de som
// existente.

/** Canal ao vivo tocando (representante, mesmo apos failover). */
internal fun PlayerScreenRuntime.liveChannelForSound(): LiveTvChannel? {
    if (!isLiveTvPlayback) return null
    val channelId = activeVideoId ?: return null
    val channels = LiveTvRepository.uiState.value.channels
    return channels.firstOrNull { it.id == channelId }
        ?: channels.firstOrNull { channel ->
            channel.alternates.any { alternate -> alternate.id == channelId }
        }
}

internal fun PlayerScreenRuntime.liveChannelSound(): LiveTvChannelSound? {
    val channel = liveChannelForSound() ?: return null
    return LiveTvRepository.uiState.value.channelSound.entryFor(channel)
}

/**
 * Faixa preferida do canal entre [tracks], ou null p/ valer a
 * preferencia geral. So decide com faixa carregada e casando.
 */
internal fun PlayerScreenRuntime.preferredLiveChannelAudioIndex(
    tracks: List<AudioTrack>,
): Int? {
    if (tracks.isEmpty()) return null
    val sound = liveChannelSound() ?: return null
    return preferredLiveTvAudioTrackIndex(
        sound = sound,
        tracks = tracks.map { track ->
            LiveTvAudioTrackOption(
                index = track.index,
                id = track.id,
                label = track.label,
                language = track.language,
            )
        },
    )
}

/** Escolha explicita de faixa no canal ao vivo vira preferencia dele. */
internal fun PlayerScreenRuntime.rememberLiveChannelAudioPreference(track: AudioTrack?) {
    if (track == null) return
    val channel = liveChannelForSound() ?: return
    LiveTvRepository.setChannelAudioPreference(
        channel = channel,
        audioLanguage = track.language,
        audioLabel = track.label,
        audioTrackId = track.id,
    )
    InAppLogger.info("Player/LiveChannelSound", "audio preference saved for channel")
}

@Composable
internal fun PlayerScreenRuntime.LiveChannelSoundEffects() {
    var appliedKey by remember { mutableStateOf<String?>(null) }
    val channelId = activeVideoId
    val controller = playerController
    LaunchedEffect(isLiveTvPlayback, channelId, controller) {
        // Multiview manda no volume das janelas; nao brigar com ele.
        if (!isLiveTvPlayback || channelId.isNullOrBlank() || isMultiviewActive) {
            return@LaunchedEffect
        }
        val sound = liveChannelSound() ?: return@LaunchedEffect
        val volumePercent = sound.volumePercent ?: return@LaunchedEffect
        val key = "$channelId|$volumePercent"
        if (appliedKey == key) return@LaunchedEffect
        // Sem controlador de gesto nem motor ainda, tenta de novo
        // quando o motor chegar (a chave muda com o controller).
        if (gestureController == null && controller == null) return@LaunchedEffect
        setCombinedVolumeLevel(
            target = volumePercent / 100f,
            systemController = gestureController,
            engineController = controller,
        )
        appliedKey = key
        InAppLogger.info(
            "Player/LiveChannelSound",
            "starting volume applied percent=$volumePercent",
        )
    }
}
