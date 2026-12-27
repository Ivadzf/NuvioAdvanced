package com.nuvio.app.features.party.voice

import androidx.compose.runtime.Composable

/**
 * iOS na fase 1: voz indisponível, sem anunciar hello. A sessão, o
 * chat e o controle funcionam como sempre; a UI mostra o motivo.
 * WebRTC iOS entra depois se houver demanda.
 */
internal actual val partyVoiceAvailable: Boolean = false

internal actual fun createVoiceRoomEngine(
    transport: SignalingTransport,
    selfMemberId: String,
    isMember: (String) -> Boolean,
): VoiceRoomEngine? = null

@Composable
internal actual fun rememberPartyVoicePermissionRequester(
    onResult: (Boolean) -> Unit,
): () -> Unit = { onResult(false) }

internal actual fun partyVoiceForegroundStart(listenOnly: Boolean) = Unit

internal actual fun partyVoiceForegroundStop() = Unit
