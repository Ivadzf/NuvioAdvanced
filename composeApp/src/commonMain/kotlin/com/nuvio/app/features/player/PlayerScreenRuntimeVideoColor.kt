package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect

/**
 * Cor do vídeo: reaplica ao abrir o player e a cada troca de fonte/motor
 * (o controller muda), no mesmo molde do night mode. O valor salvo por
 * perfil é a fonte; o painel só escreve nele.
 */
@Composable
internal fun PlayerScreenRuntime.BindVideoColorEffects() {
    val videoColor = playerSettingsUiState.videoColor
    LaunchedEffect(playerController, videoColor) {
        playerController?.setVideoColor(videoColor)
    }
}

internal fun PlayerScreenRuntime.setVideoColor(settings: VideoColorSettings) {
    PlayerSettingsRepository.setVideoColor(settings)
    playerController?.setVideoColor(settings.normalized())
}
