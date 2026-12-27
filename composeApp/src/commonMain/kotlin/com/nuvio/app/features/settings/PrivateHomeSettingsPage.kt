package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.privatehome.PrivateHomeRepository
import com.nuvio.app.features.privatehome.PrivatePinResult
import com.nuvio.app.features.profiles.PinEntryDialog
import com.nuvio.app.features.profiles.PinVerifyResult
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.private_home_change_pin
import nuvio.composeapp.generated.resources.private_home_count
import nuvio.composeapp.generated.resources.private_home_create_pin
import nuvio.composeapp.generated.resources.private_home_disable
import nuvio.composeapp.generated.resources.private_home_disable_notice
import nuvio.composeapp.generated.resources.private_home_enable
import nuvio.composeapp.generated.resources.private_home_forgot_pin_notice
import nuvio.composeapp.generated.resources.private_home_gesture_description
import nuvio.composeapp.generated.resources.private_home_gesture_title
import nuvio.composeapp.generated.resources.private_home_hide_entry_description
import nuvio.composeapp.generated.resources.private_home_hide_entry_title
import nuvio.composeapp.generated.resources.private_home_honest_notice
import nuvio.composeapp.generated.resources.private_home_lock_now
import nuvio.composeapp.generated.resources.private_home_lock_on_leave_description
import nuvio.composeapp.generated.resources.private_home_lock_on_leave_title
import nuvio.composeapp.generated.resources.private_home_open
import nuvio.composeapp.generated.resources.private_home_open_with_pin
import nuvio.composeapp.generated.resources.private_home_pin_confirm_title
import nuvio.composeapp.generated.resources.private_home_pin_create_title
import nuvio.composeapp.generated.resources.private_home_pin_enter_title
import nuvio.composeapp.generated.resources.private_home_pin_mismatch
import nuvio.composeapp.generated.resources.private_home_pin_wait
import nuvio.composeapp.generated.resources.private_home_pin_wrong
import nuvio.composeapp.generated.resources.private_home_status_off
import nuvio.composeapp.generated.resources.private_home_status_on
import nuvio.composeapp.generated.resources.private_home_title
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

private enum class PrivatePinFlow {
    CREATE,
    CONFIRM_CREATE,
    CHANGE,
    CONFIRM_CHANGE,
    OPEN,
}

/**
 * Pagina da home privada (Lote 4, Frente 1), por perfil.
 *
 * Desligada: criar PIN liga o cofre. Ligada e travada: so abrir com
 * PIN (a casca do app navega) e o aviso de PIN esquecido sem
 * recuperacao — opcoes e contagem do cofre nao aparecem travado.
 * Destravada: abrir, gesto, esconder entrada, travar ao sair, trocar
 * PIN, bloquear e desligar.
 */
internal fun LazyListScope.privateHomeSettingsContent(isTablet: Boolean) {
    item(key = "private_home") {
        val privateState by remember {
            PrivateHomeRepository.ensureLoaded()
            PrivateHomeRepository.state
        }.collectAsStateWithLifecycle()
        val config = privateState.config
        val tokens = MaterialTheme.nuvio
        var pinFlow by remember { mutableStateOf<PrivatePinFlow?>(null) }
        var pendingPin by remember { mutableStateOf("") }

        val pinMismatchMessage = stringResource(Res.string.private_home_pin_mismatch)
        val pinWrongMessage = stringResource(Res.string.private_home_pin_wrong)

        Column {
            SettingsSection(
                title = stringResource(Res.string.private_home_title),
                isTablet = isTablet,
            ) {
                SettingsGroup(isTablet = isTablet) {
                    Column(
                        modifier = Modifier.padding(
                            horizontal = if (isTablet) 20.dp else 16.dp,
                            vertical = 14.dp,
                        ),
                    ) {
                        Text(
                            text = stringResource(
                                if (privateState.isActive) {
                                    Res.string.private_home_status_on
                                } else {
                                    Res.string.private_home_status_off
                                },
                            ),
                            style = MaterialTheme.typography.bodyLarge,
                            color = tokens.colors.textPrimary,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(Res.string.private_home_honest_notice),
                            style = MaterialTheme.typography.bodyMedium,
                            color = tokens.colors.textMuted,
                        )
                        if (privateState.isActive && !privateState.isLocked) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = stringResource(
                                    Res.string.private_home_count,
                                    privateState.items.size,
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = tokens.colors.textMuted,
                            )
                        }
                    }
                    when {
                        privateState.isLocked -> {
                            SettingsGroupDivider(isTablet = isTablet)
                            SettingsClickableRow(
                                title = stringResource(
                                    Res.string.private_home_open_with_pin,
                                ),
                                isTablet = isTablet,
                                onClick = { pinFlow = PrivatePinFlow.OPEN },
                            )
                            Column(
                                modifier = Modifier.padding(
                                    horizontal = if (isTablet) 20.dp else 16.dp,
                                    vertical = 14.dp,
                                ),
                            ) {
                                Text(
                                    text = stringResource(
                                        Res.string.private_home_forgot_pin_notice,
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = tokens.colors.textMuted,
                                )
                            }
                        }
                        privateState.isActive -> {
                            SettingsGroupDivider(isTablet = isTablet)
                            SettingsClickableRow(
                                title = stringResource(Res.string.private_home_open),
                                isTablet = isTablet,
                                onClick = { PrivateHomeRepository.requestEntry() },
                            )
                            SettingsGroupDivider(isTablet = isTablet)
                            SettingsClickableRow(
                                title = stringResource(Res.string.private_home_lock_now),
                                isTablet = isTablet,
                                onClick = { PrivateHomeRepository.lockSession() },
                            )
                        }
                        else -> {
                            SettingsGroupDivider(isTablet = isTablet)
                            SettingsClickableRow(
                                title = stringResource(
                                    if (config.hasPin) {
                                        Res.string.private_home_enable
                                    } else {
                                        Res.string.private_home_create_pin
                                    },
                                ),
                                isTablet = isTablet,
                                onClick = {
                                    if (config.hasPin) {
                                        PrivateHomeRepository.enable()
                                    } else {
                                        pinFlow = PrivatePinFlow.CREATE
                                    }
                                },
                            )
                        }
                    }
                }
            }

            if (!privateState.isLocked) {
                Spacer(modifier = Modifier.height(20.dp))
                SettingsSection(
                    title = stringResource(Res.string.private_home_gesture_title),
                    isTablet = isTablet,
                ) {
                    SettingsGroup(isTablet = isTablet) {
                        SettingsSwitchRow(
                            title = stringResource(Res.string.private_home_gesture_title),
                            description = stringResource(
                                Res.string.private_home_gesture_description,
                            ),
                            checked = config.gestureEnabled,
                            isTablet = isTablet,
                            onCheckedChange = { checked ->
                                PrivateHomeRepository.updateSettings {
                                    it.copy(gestureEnabled = checked)
                                }
                            },
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsSwitchRow(
                            title = stringResource(
                                Res.string.private_home_hide_entry_title,
                            ),
                            description = stringResource(
                                Res.string.private_home_hide_entry_description,
                            ),
                            checked = config.hideSettingsEntry,
                            isTablet = isTablet,
                            onCheckedChange = { checked ->
                                PrivateHomeRepository.updateSettings {
                                    it.copy(hideSettingsEntry = checked)
                                }
                            },
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsSwitchRow(
                            title = stringResource(
                                Res.string.private_home_lock_on_leave_title,
                            ),
                            description = stringResource(
                                Res.string.private_home_lock_on_leave_description,
                            ),
                            checked = config.lockOnLeave,
                            isTablet = isTablet,
                            onCheckedChange = { checked ->
                                PrivateHomeRepository.updateSettings {
                                    it.copy(lockOnLeave = checked)
                                }
                            },
                        )
                        if (config.hasPin) {
                            SettingsGroupDivider(isTablet = isTablet)
                            SettingsClickableRow(
                                title = stringResource(
                                    Res.string.private_home_change_pin,
                                ),
                                isTablet = isTablet,
                                onClick = { pinFlow = PrivatePinFlow.CHANGE },
                            )
                        }
                        if (privateState.isActive) {
                            SettingsGroupDivider(isTablet = isTablet)
                            Column(
                                modifier = Modifier.padding(
                                    horizontal = if (isTablet) 20.dp else 16.dp,
                                    vertical = 14.dp,
                                ),
                            ) {
                                Text(
                                    text = stringResource(
                                        Res.string.private_home_disable_notice,
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = tokens.colors.textMuted,
                                )
                            }
                            SettingsClickableRow(
                                title = stringResource(Res.string.private_home_disable),
                                isTablet = isTablet,
                                onClick = { PrivateHomeRepository.disable() },
                            )
                        }
                    }
                }
            }
        }

        val activeFlow = pinFlow
        if (activeFlow != null) {
            PinEntryDialog(
                profileName = stringResource(
                    when (activeFlow) {
                        PrivatePinFlow.CREATE, PrivatePinFlow.CHANGE ->
                            Res.string.private_home_pin_create_title
                        PrivatePinFlow.CONFIRM_CREATE, PrivatePinFlow.CONFIRM_CHANGE ->
                            Res.string.private_home_pin_confirm_title
                        PrivatePinFlow.OPEN ->
                            Res.string.private_home_pin_enter_title
                    },
                ),
                onVerify = { pin ->
                    when (activeFlow) {
                        PrivatePinFlow.CREATE, PrivatePinFlow.CHANGE -> {
                            pendingPin = pin
                            PinVerifyResult(unlocked = true)
                        }
                        PrivatePinFlow.CONFIRM_CREATE, PrivatePinFlow.CONFIRM_CHANGE ->
                            if (pin == pendingPin) {
                                PinVerifyResult(unlocked = true)
                            } else {
                                PinVerifyResult(
                                    unlocked = false,
                                    message = pinMismatchMessage,
                                )
                            }
                        PrivatePinFlow.OPEN ->
                            when (PrivateHomeRepository.verifyPin(pin)) {
                                PrivatePinResult.UNLOCKED ->
                                    PinVerifyResult(unlocked = true)
                                PrivatePinResult.WAIT ->
                                    PinVerifyResult(
                                        unlocked = false,
                                        retryAfterSeconds =
                                            PrivateHomeRepository.pinWaitRemainingSeconds(),
                                        message = getString(
                                            Res.string.private_home_pin_wait,
                                            PrivateHomeRepository.pinWaitRemainingSeconds(),
                                        ),
                                    )
                                PrivatePinResult.WRONG_PIN,
                                PrivatePinResult.NO_PIN,
                                -> PinVerifyResult(
                                    unlocked = false,
                                    message = pinWrongMessage,
                                )
                            }
                    }
                },
                onDismiss = {
                    pinFlow = null
                    pendingPin = ""
                },
                onVerified = { pin ->
                    when (activeFlow) {
                        PrivatePinFlow.CREATE -> pinFlow = PrivatePinFlow.CONFIRM_CREATE
                        PrivatePinFlow.CHANGE -> pinFlow = PrivatePinFlow.CONFIRM_CHANGE
                        PrivatePinFlow.CONFIRM_CREATE,
                        PrivatePinFlow.CONFIRM_CHANGE,
                        -> {
                            PrivateHomeRepository.setPin(pin)
                            pinFlow = null
                            pendingPin = ""
                        }
                        PrivatePinFlow.OPEN -> {
                            pinFlow = null
                            PrivateHomeRepository.requestEntry()
                        }
                    }
                },
            )
        }
    }
}
