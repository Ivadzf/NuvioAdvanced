package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.Chip
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.kids.KIDS_ADULT_KEYWORDS
import com.nuvio.app.features.kids.KIDS_MAX_AGE_OPTIONS
import com.nuvio.app.features.kids.KidsModeRepository
import com.nuvio.app.features.kids.KidsPinResult
import com.nuvio.app.features.profiles.PinEntryDialog
import com.nuvio.app.features.profiles.PinVerifyResult
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_save
import nuvio.composeapp.generated.resources.kids_mode_activate
import nuvio.composeapp.generated.resources.kids_mode_activate_with_pin
import nuvio.composeapp.generated.resources.kids_mode_adult_extra_description
import nuvio.composeapp.generated.resources.kids_mode_adult_extra_hint
import nuvio.composeapp.generated.resources.kids_mode_adult_extra_title
import nuvio.composeapp.generated.resources.kids_mode_adult_words_description
import nuvio.composeapp.generated.resources.kids_mode_adult_words_title
import nuvio.composeapp.generated.resources.kids_mode_change_pin
import nuvio.composeapp.generated.resources.kids_mode_exit
import nuvio.composeapp.generated.resources.kids_mode_hide_unknown_description
import nuvio.composeapp.generated.resources.kids_mode_hide_unknown_title
import nuvio.composeapp.generated.resources.kids_mode_honest_notice
import nuvio.composeapp.generated.resources.kids_mode_lock_now
import nuvio.composeapp.generated.resources.kids_mode_max_age_description
import nuvio.composeapp.generated.resources.kids_mode_max_age_free
import nuvio.composeapp.generated.resources.kids_mode_max_age_none
import nuvio.composeapp.generated.resources.kids_mode_max_age_title
import nuvio.composeapp.generated.resources.kids_mode_pack_kids_only_description
import nuvio.composeapp.generated.resources.kids_mode_pack_kids_only_title
import nuvio.composeapp.generated.resources.kids_mode_pack_no_adult_description
import nuvio.composeapp.generated.resources.kids_mode_pack_no_adult_title
import nuvio.composeapp.generated.resources.kids_mode_pack_no_horror_description
import nuvio.composeapp.generated.resources.kids_mode_pack_no_horror_title
import nuvio.composeapp.generated.resources.kids_mode_pack_only_pt_description
import nuvio.composeapp.generated.resources.kids_mode_pack_only_pt_title
import nuvio.composeapp.generated.resources.kids_mode_packs_title
import nuvio.composeapp.generated.resources.kids_mode_pin_confirm_title
import nuvio.composeapp.generated.resources.kids_mode_pin_create_title
import nuvio.composeapp.generated.resources.kids_mode_pin_enter_title
import nuvio.composeapp.generated.resources.kids_mode_pin_mismatch
import nuvio.composeapp.generated.resources.kids_mode_pin_wait
import nuvio.composeapp.generated.resources.kids_mode_pin_wrong
import nuvio.composeapp.generated.resources.kids_mode_status_off
import nuvio.composeapp.generated.resources.kids_mode_status_on
import nuvio.composeapp.generated.resources.kids_mode_title
import nuvio.composeapp.generated.resources.kids_mode_unlock_settings
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

private enum class KidsPinFlow {
    CREATE,
    CONFIRM_CREATE,
    CHANGE,
    CONFIRM_CHANGE,
    UNLOCK,
    EXIT,
}

/**
 * Pagina do modo infantil (Lote 2, Frente 5), por perfil.
 *
 * Desligado: o adulto configura teto/packs/palavras e ativa com PIN
 * (criar + confirmar). Ligado e travado: so sair ou destravar com PIN.
 * Ligado e destravado nesta sessao: configura, troca o PIN, bloqueia
 * de novo ou sai. O filtro vale ate sair, mesmo destravado.
 */
internal fun LazyListScope.kidsModeSettingsContent(isTablet: Boolean) {
    item(key = "kids_mode") {
        val kidsState by remember {
            KidsModeRepository.ensureLoaded()
            KidsModeRepository.state
        }.collectAsStateWithLifecycle()
        val config = kidsState.config
        val tokens = MaterialTheme.nuvio
        var pinFlow by remember { mutableStateOf<KidsPinFlow?>(null) }
        var pendingPin by remember { mutableStateOf("") }
        var extraDraft by remember(config.adultKeywordsExtra) {
            mutableStateOf(config.adultKeywordsExtra.joinToString(", "))
        }

        val pinMismatchMessage = stringResource(Res.string.kids_mode_pin_mismatch)
        val pinWrongMessage = stringResource(Res.string.kids_mode_pin_wrong)

        Column {
            SettingsSection(
                title = stringResource(Res.string.kids_mode_title),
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
                                if (kidsState.isActive) {
                                    Res.string.kids_mode_status_on
                                } else {
                                    Res.string.kids_mode_status_off
                                },
                            ),
                            style = MaterialTheme.typography.bodyLarge,
                            color = tokens.colors.textPrimary,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(Res.string.kids_mode_honest_notice),
                            style = MaterialTheme.typography.bodyMedium,
                            color = tokens.colors.textMuted,
                        )
                    }
                    when {
                        kidsState.isLocked -> {
                            SettingsGroupDivider(isTablet = isTablet)
                            SettingsClickableRow(
                                title = stringResource(Res.string.kids_mode_unlock_settings),
                                isTablet = isTablet,
                                onClick = { pinFlow = KidsPinFlow.UNLOCK },
                            )
                            SettingsGroupDivider(isTablet = isTablet)
                            SettingsClickableRow(
                                title = stringResource(Res.string.kids_mode_exit),
                                isTablet = isTablet,
                                onClick = { pinFlow = KidsPinFlow.EXIT },
                            )
                        }
                        kidsState.isActive -> {
                            SettingsGroupDivider(isTablet = isTablet)
                            SettingsClickableRow(
                                title = stringResource(Res.string.kids_mode_lock_now),
                                isTablet = isTablet,
                                onClick = { KidsModeRepository.lockSession() },
                            )
                            SettingsGroupDivider(isTablet = isTablet)
                            SettingsClickableRow(
                                title = stringResource(Res.string.kids_mode_exit),
                                isTablet = isTablet,
                                onClick = { KidsModeRepository.exitKidsMode() },
                            )
                        }
                        else -> {
                            SettingsGroupDivider(isTablet = isTablet)
                            SettingsClickableRow(
                                title = stringResource(
                                    if (config.hasPin) {
                                        Res.string.kids_mode_activate_with_pin
                                    } else {
                                        Res.string.kids_mode_activate
                                    },
                                ),
                                isTablet = isTablet,
                                onClick = {
                                    if (config.hasPin) {
                                        KidsModeRepository.activate()
                                    } else {
                                        pinFlow = KidsPinFlow.CREATE
                                    }
                                },
                            )
                        }
                    }
                }
            }

            if (!kidsState.isLocked) {
                Spacer(modifier = Modifier.height(20.dp))
                SettingsSection(
                    title = stringResource(Res.string.kids_mode_max_age_title),
                    isTablet = isTablet,
                ) {
                    SettingsGroup(isTablet = isTablet) {
                        SettingsChipRow(
                            title = stringResource(Res.string.kids_mode_max_age_title),
                            description = stringResource(
                                Res.string.kids_mode_max_age_description,
                            ),
                            isTablet = isTablet,
                        ) {
                            KIDS_MAX_AGE_OPTIONS.forEach { option ->
                                Chip(
                                    label = when (option) {
                                        null -> stringResource(Res.string.kids_mode_max_age_none)
                                        0 -> stringResource(Res.string.kids_mode_max_age_free)
                                        else -> option.toString()
                                    },
                                    selected = config.maxAge == option,
                                    onClick = {
                                        KidsModeRepository.updateSettings {
                                            it.copy(maxAge = option)
                                        }
                                    },
                                )
                            }
                        }
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsSwitchRow(
                            title = stringResource(Res.string.kids_mode_hide_unknown_title),
                            description = stringResource(
                                Res.string.kids_mode_hide_unknown_description,
                            ),
                            checked = config.hideUnknownRating,
                            isTablet = isTablet,
                            onCheckedChange = { checked ->
                                KidsModeRepository.updateSettings {
                                    it.copy(hideUnknownRating = checked)
                                }
                            },
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))
                SettingsSection(
                    title = stringResource(Res.string.kids_mode_packs_title),
                    isTablet = isTablet,
                ) {
                    SettingsGroup(isTablet = isTablet) {
                        SettingsSwitchRow(
                            title = stringResource(Res.string.kids_mode_pack_kids_only_title),
                            description = stringResource(
                                Res.string.kids_mode_pack_kids_only_description,
                            ),
                            checked = config.kidsOnlyPack,
                            isTablet = isTablet,
                            onCheckedChange = { checked ->
                                KidsModeRepository.updateSettings {
                                    it.copy(kidsOnlyPack = checked)
                                }
                            },
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsSwitchRow(
                            title = stringResource(Res.string.kids_mode_pack_no_horror_title),
                            description = stringResource(
                                Res.string.kids_mode_pack_no_horror_description,
                            ),
                            checked = config.noHorrorPack,
                            isTablet = isTablet,
                            onCheckedChange = { checked ->
                                KidsModeRepository.updateSettings {
                                    it.copy(noHorrorPack = checked)
                                }
                            },
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsSwitchRow(
                            title = stringResource(Res.string.kids_mode_pack_no_adult_title),
                            description = stringResource(
                                Res.string.kids_mode_pack_no_adult_description,
                            ),
                            checked = config.noAdultChannelsPack,
                            isTablet = isTablet,
                            onCheckedChange = { checked ->
                                KidsModeRepository.updateSettings {
                                    it.copy(noAdultChannelsPack = checked)
                                }
                            },
                        )
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsSwitchRow(
                            title = stringResource(Res.string.kids_mode_pack_only_pt_title),
                            description = stringResource(
                                Res.string.kids_mode_pack_only_pt_description,
                            ),
                            checked = config.onlyPortuguesePack,
                            isTablet = isTablet,
                            onCheckedChange = { checked ->
                                KidsModeRepository.updateSettings {
                                    it.copy(onlyPortuguesePack = checked)
                                }
                            },
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))
                SettingsSection(
                    title = stringResource(Res.string.kids_mode_adult_words_title),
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
                                    Res.string.kids_mode_adult_words_description,
                                    KIDS_ADULT_KEYWORDS.joinToString(", "),
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = tokens.colors.textMuted,
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = stringResource(Res.string.kids_mode_adult_extra_title),
                                style = MaterialTheme.typography.bodyLarge,
                                color = tokens.colors.textPrimary,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = stringResource(
                                    Res.string.kids_mode_adult_extra_description,
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = tokens.colors.textMuted,
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            OutlinedTextField(
                                value = extraDraft,
                                onValueChange = { extraDraft = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = false,
                                placeholder = {
                                    Text(
                                        text = stringResource(
                                            Res.string.kids_mode_adult_extra_hint,
                                        ),
                                    )
                                },
                            )
                        }
                        SettingsClickableRow(
                            title = stringResource(Res.string.action_save),
                            isTablet = isTablet,
                            onClick = {
                                val words = extraDraft.split(',')
                                    .map { it.trim() }
                                    .filter { it.isNotBlank() }
                                    .distinct()
                                KidsModeRepository.updateSettings {
                                    it.copy(adultKeywordsExtra = words)
                                }
                            },
                        )
                        if (config.hasPin) {
                            SettingsGroupDivider(isTablet = isTablet)
                            SettingsClickableRow(
                                title = stringResource(Res.string.kids_mode_change_pin),
                                isTablet = isTablet,
                                onClick = { pinFlow = KidsPinFlow.CHANGE },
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
                        KidsPinFlow.CREATE, KidsPinFlow.CHANGE ->
                            Res.string.kids_mode_pin_create_title
                        KidsPinFlow.CONFIRM_CREATE, KidsPinFlow.CONFIRM_CHANGE ->
                            Res.string.kids_mode_pin_confirm_title
                        KidsPinFlow.UNLOCK, KidsPinFlow.EXIT ->
                            Res.string.kids_mode_pin_enter_title
                    },
                ),
                onVerify = { pin ->
                    when (activeFlow) {
                        KidsPinFlow.CREATE, KidsPinFlow.CHANGE -> {
                            pendingPin = pin
                            PinVerifyResult(unlocked = true)
                        }
                        KidsPinFlow.CONFIRM_CREATE, KidsPinFlow.CONFIRM_CHANGE ->
                            if (pin == pendingPin) {
                                PinVerifyResult(unlocked = true)
                            } else {
                                PinVerifyResult(unlocked = false, message = pinMismatchMessage)
                            }
                        KidsPinFlow.UNLOCK, KidsPinFlow.EXIT ->
                            when (KidsModeRepository.verifyPin(pin)) {
                                KidsPinResult.UNLOCKED -> PinVerifyResult(unlocked = true)
                                KidsPinResult.WAIT -> PinVerifyResult(
                                    unlocked = false,
                                    retryAfterSeconds =
                                        KidsModeRepository.pinWaitRemainingSeconds(),
                                    message = getString(
                                        Res.string.kids_mode_pin_wait,
                                        KidsModeRepository.pinWaitRemainingSeconds(),
                                    ),
                                )
                                KidsPinResult.WRONG_PIN, KidsPinResult.NO_PIN ->
                                    PinVerifyResult(unlocked = false, message = pinWrongMessage)
                            }
                    }
                },
                onDismiss = {
                    pinFlow = null
                    pendingPin = ""
                },
                onVerified = { pin ->
                    when (activeFlow) {
                        KidsPinFlow.CREATE -> pinFlow = KidsPinFlow.CONFIRM_CREATE
                        KidsPinFlow.CHANGE -> pinFlow = KidsPinFlow.CONFIRM_CHANGE
                        KidsPinFlow.CONFIRM_CREATE -> {
                            KidsModeRepository.setPin(pin = pin, activate = true)
                            pinFlow = null
                            pendingPin = ""
                        }
                        KidsPinFlow.CONFIRM_CHANGE -> {
                            KidsModeRepository.setPin(pin = pin, activate = false)
                            pinFlow = null
                            pendingPin = ""
                        }
                        KidsPinFlow.UNLOCK -> pinFlow = null
                        KidsPinFlow.EXIT -> {
                            KidsModeRepository.exitKidsMode()
                            pinFlow = null
                        }
                    }
                },
            )
        }
    }
}
