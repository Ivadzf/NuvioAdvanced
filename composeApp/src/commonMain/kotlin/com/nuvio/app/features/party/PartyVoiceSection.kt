package com.nuvio.app.features.party

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioIconActionButton
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.party.voice.PartyVoiceController
import com.nuvio.app.features.party.voice.PartyVoiceNotice
import com.nuvio.app.features.party.voice.TurnFetchStatus
import com.nuvio.app.features.party.voice.TurnSettingsRepository
import com.nuvio.app.features.party.voice.VoicePeerConnection
import com.nuvio.app.features.party.voice.VoicePeerState
import com.nuvio.app.features.party.voice.rememberPartyVoicePermissionRequester
import com.nuvio.app.features.settings.SettingsSwitchRow
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.party_voice_crowded
import nuvio.composeapp.generated.resources.party_voice_description
import nuvio.composeapp.generated.resources.party_voice_empty
import nuvio.composeapp.generated.resources.party_voice_engine_unavailable
import nuvio.composeapp.generated.resources.party_voice_headphone_hint
import nuvio.composeapp.generated.resources.party_voice_join
import nuvio.composeapp.generated.resources.party_voice_join_failed
import nuvio.composeapp.generated.resources.party_voice_joining
import nuvio.composeapp.generated.resources.party_voice_leave
import nuvio.composeapp.generated.resources.party_voice_listen_only_you
import nuvio.composeapp.generated.resources.party_voice_live_you
import nuvio.composeapp.generated.resources.party_voice_mute
import nuvio.composeapp.generated.resources.party_voice_muted_you
import nuvio.composeapp.generated.resources.party_voice_peer_connected
import nuvio.composeapp.generated.resources.party_voice_peer_connecting
import nuvio.composeapp.generated.resources.party_voice_peer_failed
import nuvio.composeapp.generated.resources.party_voice_peer_listen_only
import nuvio.composeapp.generated.resources.party_voice_peer_local_mute
import nuvio.composeapp.generated.resources.party_voice_peer_local_unmute
import nuvio.composeapp.generated.resources.party_voice_peer_muted
import nuvio.composeapp.generated.resources.party_voice_peer_retry
import nuvio.composeapp.generated.resources.party_voice_peer_speaking
import nuvio.composeapp.generated.resources.party_voice_permission_denied
import nuvio.composeapp.generated.resources.party_voice_ptt_hold
import nuvio.composeapp.generated.resources.party_voice_ptt_holding
import nuvio.composeapp.generated.resources.party_voice_ptt_mode
import nuvio.composeapp.generated.resources.party_voice_ptt_mode_description
import nuvio.composeapp.generated.resources.party_voice_title
import nuvio.composeapp.generated.resources.party_voice_turn_description
import nuvio.composeapp.generated.resources.party_voice_turn_disabled_description
import nuvio.composeapp.generated.resources.party_voice_turn_enabled
import nuvio.composeapp.generated.resources.party_voice_turn_save
import nuvio.composeapp.generated.resources.party_voice_turn_status_auth_rejected
import nuvio.composeapp.generated.resources.party_voice_turn_status_bad_response
import nuvio.composeapp.generated.resources.party_voice_turn_status_configured
import nuvio.composeapp.generated.resources.party_voice_turn_status_http_error
import nuvio.composeapp.generated.resources.party_voice_turn_status_invalid_url
import nuvio.composeapp.generated.resources.party_voice_turn_status_no_session
import nuvio.composeapp.generated.resources.party_voice_turn_status_no_turn
import nuvio.composeapp.generated.resources.party_voice_turn_status_not_configured
import nuvio.composeapp.generated.resources.party_voice_turn_status_ready
import nuvio.composeapp.generated.resources.party_voice_turn_status_ready_expires
import nuvio.composeapp.generated.resources.party_voice_turn_status_unreachable
import nuvio.composeapp.generated.resources.party_voice_turn_test
import nuvio.composeapp.generated.resources.party_voice_turn_testing
import nuvio.composeapp.generated.resources.party_voice_turn_title
import nuvio.composeapp.generated.resources.party_voice_turn_url_label
import nuvio.composeapp.generated.resources.party_voice_unavailable
import nuvio.composeapp.generated.resources.party_voice_unmute
import nuvio.composeapp.generated.resources.party_voice_warning_listen
import nuvio.composeapp.generated.resources.party_voice_warning_message
import nuvio.composeapp.generated.resources.party_voice_warning_mic
import nuvio.composeapp.generated.resources.party_voice_warning_title
import org.jetbrains.compose.resources.stringResource

/**
 * Voz da sessão no painel da party: ligar (entra mutado), mute
 * alternável, apertar para falar, só-ouvir sem permissão, quem está
 * na voz/falando/mutado e erro de par nomeado sem travar a sessão.
 */
@Composable
internal fun PartyVoiceSection(party: ActiveParty) {
    val tokens = MaterialTheme.nuvio
    val haptic = LocalHapticFeedback.current
    val voice by PartyVoiceController.state.collectAsStateWithLifecycle()
    var showWarning by remember { mutableStateOf(false) }
    val requestPermission = rememberPartyVoicePermissionRequester { granted ->
        if (granted) {
            PartyVoiceController.join(listenOnly = false)
        } else {
            PartyVoiceController.joinListenOnlyAfterPermissionDenied()
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = if (voice.joined && !voice.muted && !voice.listenOnly) {
                    Icons.Rounded.Mic
                } else {
                    Icons.Rounded.MicOff
                },
                contentDescription = null,
                tint = tokens.colors.textSecondary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = stringResource(Res.string.party_voice_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = tokens.colors.textPrimary,
            )
        }

        when {
            !voice.available -> PartyNote(stringResource(Res.string.party_voice_unavailable))
            !voice.joined -> {
                PartyNote(stringResource(Res.string.party_voice_description))
                DialogButton(
                    text = stringResource(
                        if (voice.joining) {
                            Res.string.party_voice_joining
                        } else {
                            Res.string.party_voice_join
                        },
                    ),
                    onClick = { showWarning = true },
                    style = DialogButtonStyle.Primary,
                    loading = voice.joining,
                    enabled = !voice.joining,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            else -> {
                val selfLabel = when {
                    voice.listenOnly -> Res.string.party_voice_listen_only_you
                    voice.pushToTalkMode && voice.pushToTalkHeld -> Res.string.party_voice_live_you
                    voice.pushToTalkMode -> Res.string.party_voice_muted_you
                    voice.muted -> Res.string.party_voice_muted_you
                    else -> Res.string.party_voice_live_you
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SpeakingDot(
                        speaking = voice.selfSpeaking && !voice.listenOnly &&
                            (!voice.muted || voice.pushToTalkHeld),
                    )
                    Text(
                        text = stringResource(selfLabel),
                        style = MaterialTheme.typography.bodyLarge,
                        color = tokens.colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                }

                if (!voice.listenOnly) {
                    if (voice.pushToTalkMode) {
                        PushToTalkButton(
                            held = voice.pushToTalkHeld,
                            onHeldChange = { held ->
                                haptic.performHapticFeedback(
                                    if (held) {
                                        HapticFeedbackType.LongPress
                                    } else {
                                        HapticFeedbackType.Confirm
                                    },
                                )
                                PartyVoiceController.setPushToTalkHeld(held)
                            },
                        )
                    } else {
                        DialogButton(
                            text = stringResource(
                                if (voice.muted) {
                                    Res.string.party_voice_unmute
                                } else {
                                    Res.string.party_voice_mute
                                },
                            ),
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                                PartyVoiceController.setMuted(!voice.muted)
                            },
                            style = if (voice.muted) {
                                DialogButtonStyle.Primary
                            } else {
                                DialogButtonStyle.Secondary
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    SettingsSwitchRow(
                        title = stringResource(Res.string.party_voice_ptt_mode),
                        description = stringResource(Res.string.party_voice_ptt_mode_description),
                        checked = voice.pushToTalkMode,
                        isTablet = false,
                        horizontalPadding = 0.dp,
                        onCheckedChange = { enabled ->
                            PartyVoiceController.setPushToTalkMode(enabled)
                        },
                    )
                    PartyNote(stringResource(Res.string.party_voice_headphone_hint))
                }

                if (voice.peers.isEmpty()) {
                    PartyNote(stringResource(Res.string.party_voice_empty))
                } else {
                    voice.peers.forEach { peer ->
                        key(peer.memberId) {
                            VoicePeerRow(
                                party = party,
                                peer = peer,
                            )
                        }
                    }
                    if (voice.peers.size + 1 > 6) {
                        PartyNote(
                            stringResource(
                                Res.string.party_voice_crowded,
                                voice.peers.size + 1,
                            ),
                        )
                    }
                }

                DialogButton(
                    text = stringResource(Res.string.party_voice_leave),
                    onClick = { PartyVoiceController.leave() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        val notice = voice.notice
        if (notice != null) {
            val noticeText = when (notice) {
                PartyVoiceNotice.PermissionDeniedListenOnly ->
                    stringResource(Res.string.party_voice_permission_denied)
                PartyVoiceNotice.EngineUnavailable ->
                    stringResource(Res.string.party_voice_engine_unavailable)
                PartyVoiceNotice.JoinFailed ->
                    stringResource(Res.string.party_voice_join_failed)
            }
            PartyNote(noticeText)
        }

        if (voice.available) {
            PartyVoiceTurnBlock()
        }
    }

    if (showWarning) {
        DialogSurface(
            onDismissRequest = { showWarning = false },
            title = stringResource(Res.string.party_voice_warning_title),
            message = stringResource(Res.string.party_voice_warning_message),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DialogButton(
                    text = stringResource(Res.string.party_voice_warning_mic),
                    onClick = {
                        showWarning = false
                        requestPermission()
                    },
                    style = DialogButtonStyle.Primary,
                    modifier = Modifier.fillMaxWidth(),
                )
                DialogButton(
                    text = stringResource(Res.string.party_voice_warning_listen),
                    onClick = {
                        showWarning = false
                        PartyVoiceController.join(listenOnly = true)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                DialogButtons {
                    DialogButton(
                        text = stringResource(Res.string.action_cancel),
                        onClick = { showWarning = false },
                    )
                }
            }
        }
    }
}

@Composable
private fun PushToTalkButton(
    held: Boolean,
    onHeldChange: (Boolean) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (held) tokens.colors.accent else tokens.colors.surfaceCard,
            )
            .border(1.dp, tokens.colors.borderDefault, RoundedCornerShape(14.dp))
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        onHeldChange(true)
                        try {
                            tryAwaitRelease()
                        } finally {
                            onHeldChange(false)
                        }
                    },
                )
            }
            .padding(vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(
                if (held) {
                    Res.string.party_voice_ptt_holding
                } else {
                    Res.string.party_voice_ptt_hold
                },
            ),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
            color = if (held) tokens.colors.onAccent else tokens.colors.textPrimary,
        )
    }
}

@Composable
private fun VoicePeerRow(
    party: ActiveParty,
    peer: VoicePeerState,
) {
    val tokens = MaterialTheme.nuvio
    val member = party.member(peer.memberId)
    val name = member?.displayName ?: peer.memberId
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (member != null) {
                PartyAvatar(member = member, size = 40.dp)
            }
            SpeakingDot(speaking = peer.speaking && !peer.locallyMuted)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = tokens.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val statusText = when (peer.connection) {
                    VoicePeerConnection.Connecting ->
                        stringResource(Res.string.party_voice_peer_connecting)
                    VoicePeerConnection.Failed ->
                        stringResource(Res.string.party_voice_peer_failed, name)
                    VoicePeerConnection.Connected -> when {
                        peer.speaking && !peer.locallyMuted ->
                            stringResource(Res.string.party_voice_peer_speaking)
                        peer.listenOnly ->
                            stringResource(Res.string.party_voice_peer_listen_only)
                        peer.muted -> stringResource(Res.string.party_voice_peer_muted)
                        else -> stringResource(Res.string.party_voice_peer_connected)
                    }
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (peer.connection == VoicePeerConnection.Failed) {
                        tokens.colors.accent
                    } else {
                        tokens.colors.textMuted
                    },
                )
            }
            Icon(
                imageVector = if (peer.muted || peer.listenOnly) {
                    Icons.Rounded.MicOff
                } else {
                    Icons.Rounded.Mic
                },
                contentDescription = null,
                tint = tokens.colors.textMuted,
                modifier = Modifier.size(18.dp),
            )
            NuvioIconActionButton(
                icon = if (peer.locallyMuted) {
                    Icons.Rounded.VolumeOff
                } else {
                    Icons.Rounded.VolumeUp
                },
                contentDescription = stringResource(
                    if (peer.locallyMuted) {
                        Res.string.party_voice_peer_local_unmute
                    } else {
                        Res.string.party_voice_peer_local_mute
                    },
                ),
                tint = tokens.colors.textSecondary,
                onClick = {
                    PartyVoiceController.setPeerMuted(peer.memberId, !peer.locallyMuted)
                },
            )
        }
        if (peer.connection == VoicePeerConnection.Failed) {
            DialogButton(
                text = stringResource(Res.string.party_voice_peer_retry),
                onClick = { PartyVoiceController.retryPeer(peer.memberId) },
                modifier = Modifier.fillMaxWidth(),
            )
        } else if (!peer.locallyMuted) {
            Slider(
                value = peer.volume,
                onValueChange = { volume ->
                    PartyVoiceController.setPeerVolume(peer.memberId, volume)
                },
                valueRange = 0f..1f,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun SpeakingDot(speaking: Boolean) {
    val tokens = MaterialTheme.nuvio
    Box(
        modifier = Modifier
            .size(10.dp)
            .clip(CircleShape)
            .background(
                if (speaking) tokens.colors.accent else tokens.colors.borderDefault,
            ),
    )
}

/**
 * Relay TURN: por padrão o relay do Advanced, já pré-preenchido;
 * dá pra trocar por um próprio (por perfil) ou desligar (só
 * conexão direta). Apagar a URL volta ao padrão. Com falha, a voz
 * entra só com STUN e o status diz o motivo, nunca em silêncio.
 */
@Composable
private fun PartyVoiceTurnBlock() {
    val tokens = MaterialTheme.nuvio
    val voice by PartyVoiceController.state.collectAsStateWithLifecycle()
    val savedUrl by remember {
        TurnSettingsRepository.ensureLoaded()
        TurnSettingsRepository.endpointUrl
    }.collectAsStateWithLifecycle()
    val relayDisabled by remember {
        TurnSettingsRepository.relayDisabled
    }.collectAsStateWithLifecycle()
    var draft by remember(savedUrl) { mutableStateOf(savedUrl) }
    var invalidUrl by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { PartyVoiceController.refreshTurnConfiguration() }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(Res.string.party_voice_turn_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = tokens.colors.textPrimary,
        )
        PartyNote(stringResource(Res.string.party_voice_turn_description))
        SettingsSwitchRow(
            title = stringResource(Res.string.party_voice_turn_enabled),
            description = stringResource(
                Res.string.party_voice_turn_disabled_description,
            ),
            checked = !relayDisabled,
            isTablet = false,
            horizontalPadding = 0.dp,
            onCheckedChange = { enabled ->
                PartyVoiceController.setTurnRelayDisabled(!enabled)
            },
        )
        OutlinedTextField(
            value = draft,
            onValueChange = { value ->
                draft = value
                invalidUrl = false
            },
            label = { Text(stringResource(Res.string.party_voice_turn_url_label)) },
            singleLine = true,
            enabled = !voice.turnTesting && !relayDisabled,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DialogButton(
                text = stringResource(Res.string.party_voice_turn_save),
                onClick = {
                    invalidUrl = !PartyVoiceController.saveTurnUrl(draft)
                },
                enabled = !voice.turnTesting && !relayDisabled,
                modifier = Modifier.weight(1f),
            )
            DialogButton(
                text = stringResource(
                    if (voice.turnTesting) {
                        Res.string.party_voice_turn_testing
                    } else {
                        Res.string.party_voice_turn_test
                    },
                ),
                onClick = {
                    if (PartyVoiceController.saveTurnUrl(draft)) {
                        invalidUrl = false
                        PartyVoiceController.testTurn()
                    } else {
                        invalidUrl = true
                    }
                },
                style = DialogButtonStyle.Primary,
                loading = voice.turnTesting,
                enabled = !voice.turnTesting && !relayDisabled,
                modifier = Modifier.weight(1f),
            )
        }
        PartyNote(
            if (invalidUrl) {
                stringResource(Res.string.party_voice_turn_status_invalid_url)
            } else {
                turnStatusText(
                    status = voice.turnStatus,
                    httpCode = voice.turnHttpCode,
                    expiresInSeconds = voice.turnExpiresInSeconds,
                )
            },
        )
    }
}

@Composable
private fun turnStatusText(
    status: TurnFetchStatus,
    httpCode: Int?,
    expiresInSeconds: Long?,
): String = when (status) {
    TurnFetchStatus.NotConfigured ->
        stringResource(Res.string.party_voice_turn_status_not_configured)
    TurnFetchStatus.Configured ->
        stringResource(Res.string.party_voice_turn_status_configured)
    TurnFetchStatus.Ready -> {
        val minutes = expiresInSeconds?.let { seconds -> (seconds / 60L).toInt() }
        if (minutes != null && minutes > 0) {
            stringResource(Res.string.party_voice_turn_status_ready_expires, minutes)
        } else {
            stringResource(Res.string.party_voice_turn_status_ready)
        }
    }
    TurnFetchStatus.InvalidUrl ->
        stringResource(Res.string.party_voice_turn_status_invalid_url)
    TurnFetchStatus.NoSession ->
        stringResource(Res.string.party_voice_turn_status_no_session)
    TurnFetchStatus.AuthRejected ->
        stringResource(Res.string.party_voice_turn_status_auth_rejected)
    TurnFetchStatus.HttpError -> stringResource(
        Res.string.party_voice_turn_status_http_error,
        httpCode ?: 0,
    )
    TurnFetchStatus.Unreachable ->
        stringResource(Res.string.party_voice_turn_status_unreachable)
    TurnFetchStatus.BadResponse ->
        stringResource(Res.string.party_voice_turn_status_bad_response)
    TurnFetchStatus.NoTurnServers ->
        stringResource(Res.string.party_voice_turn_status_no_turn)
}
