package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import nuvio.composeapp.generated.resources.private_home_cancel
import nuvio.composeapp.generated.resources.private_home_count
import nuvio.composeapp.generated.resources.private_home_delete
import nuvio.composeapp.generated.resources.private_home_delete_confirm
import nuvio.composeapp.generated.resources.private_home_delete_message
import nuvio.composeapp.generated.resources.private_home_delete_title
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
import nuvio.composeapp.generated.resources.private_home_pin_confirm_title
import nuvio.composeapp.generated.resources.private_home_pin_create_title
import nuvio.composeapp.generated.resources.private_home_pin_enter_title
import nuvio.composeapp.generated.resources.private_home_pin_mismatch
import nuvio.composeapp.generated.resources.private_home_pin_wait
import nuvio.composeapp.generated.resources.private_home_pin_wrong
import nuvio.composeapp.generated.resources.private_home_remove_pin
import nuvio.composeapp.generated.resources.private_home_remove_pin_confirm
import nuvio.composeapp.generated.resources.private_home_remove_pin_message
import nuvio.composeapp.generated.resources.private_home_remove_pin_title
import nuvio.composeapp.generated.resources.private_home_status_off
import nuvio.composeapp.generated.resources.private_home_status_on
import nuvio.composeapp.generated.resources.private_home_title
import nuvio.composeapp.generated.resources.private_home_unlock_settings
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

private enum class PrivatePinFlow {
    CREATE,
    CONFIRM_CREATE,
    CHANGE,
    CONFIRM_CHANGE,
    UNLOCK,
    DELETE,
    REMOVE_PIN,
}

/**
 * Pagina da home privada (Lote 4, Frente 1), por perfil.
 *
 * Desligada: criar PIN liga o cofre. Ligada e travada: so destravar
 * com PIN e o aviso de PIN esquecido sem recuperacao — opcoes e
 * contagem do cofre nao aparecem travado. Destravar aqui fica nas
 * configuracoes (nunca navega sozinho pro cofre): entrar no cofre so
 * pelo botao "Abrir a home privada" ja destravado ou pelo gesto.
 * Destravada: abrir, gesto, esconder entrada, travar ao sair, trocar
 * PIN, remover PIN, bloquear, desligar e excluir o cofre.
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
        var confirmDelete by remember { mutableStateOf(false) }
        var confirmRemovePin by remember { mutableStateOf(false) }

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
                                    Res.string.private_home_unlock_settings,
                                ),
                                isTablet = isTablet,
                                onClick = { pinFlow = PrivatePinFlow.UNLOCK },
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
                            SettingsGroupDivider(isTablet = isTablet)
                            SettingsClickableRow(
                                title = stringResource(
                                    Res.string.private_home_remove_pin,
                                ),
                                isTablet = isTablet,
                                onClick = { confirmRemovePin = true },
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
                        if (config.hasPin || privateState.items.isNotEmpty()) {
                            SettingsGroupDivider(isTablet = isTablet)
                            SettingsClickableRow(
                                title = stringResource(
                                    Res.string.private_home_delete,
                                ),
                                isTablet = isTablet,
                                onClick = { confirmDelete = true },
                            )
                        }
                    }
                }
            }
        }

        if (confirmDelete) {
            AlertDialog(
                onDismissRequest = { confirmDelete = false },
                title = {
                    Text(stringResource(Res.string.private_home_delete_title))
                },
                text = {
                    Text(
                        stringResource(
                            Res.string.private_home_delete_message,
                            privateState.items.size,
                        ),
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            confirmDelete = false
                            // Sem PIN (removido antes, lista guardada)
                            // nao ha o que confirmar: exclui direto.
                            if (config.hasPin) {
                                pinFlow = PrivatePinFlow.DELETE
                            } else {
                                PrivateHomeRepository.deleteVault()
                            }
                        },
                    ) {
                        Text(
                            stringResource(
                                Res.string.private_home_delete_confirm,
                            ),
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmDelete = false }) {
                        Text(stringResource(Res.string.private_home_cancel))
                    }
                },
            )
        }
        if (confirmRemovePin) {
            AlertDialog(
                onDismissRequest = { confirmRemovePin = false },
                title = {
                    Text(
                        stringResource(Res.string.private_home_remove_pin_title),
                    )
                },
                text = {
                    Text(
                        stringResource(
                            Res.string.private_home_remove_pin_message,
                        ),
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            confirmRemovePin = false
                            pinFlow = PrivatePinFlow.REMOVE_PIN
                        },
                    ) {
                        Text(
                            stringResource(
                                Res.string.private_home_remove_pin_confirm,
                            ),
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmRemovePin = false }) {
                        Text(stringResource(Res.string.private_home_cancel))
                    }
                },
            )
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
                        PrivatePinFlow.UNLOCK,
                        PrivatePinFlow.DELETE,
                        PrivatePinFlow.REMOVE_PIN,
                        -> Res.string.private_home_pin_enter_title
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
                        PrivatePinFlow.UNLOCK,
                        PrivatePinFlow.DELETE,
                        PrivatePinFlow.REMOVE_PIN,
                        -> when (PrivateHomeRepository.verifyPin(pin)) {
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
                        PrivatePinFlow.UNLOCK -> {
                            // verifyPin ja destravou a sessao: fica nas
                            // configuracoes, sem requestEntry. Antes
                            // destravava e a casca navegava pro cofre
                            // em milissegundos, e sair do cofre com
                            // "bloquear ao sair" travava de novo — as
                            // opcoes nunca ficavam acessiveis. Entrar
                            // no cofre so pelo botao "Abrir a home
                            // privada" (ja destravado) ou pelo gesto.
                            pinFlow = null
                        }
                        PrivatePinFlow.DELETE -> {
                            pinFlow = null
                            PrivateHomeRepository.deleteVault()
                        }
                        PrivatePinFlow.REMOVE_PIN -> {
                            pinFlow = null
                            PrivateHomeRepository.removePin()
                        }
                    }
                },
            )
        }
    }
}
