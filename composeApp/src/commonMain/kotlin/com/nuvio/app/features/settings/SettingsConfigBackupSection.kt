package com.nuvio.app.features.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.profiles.NuvioProfile
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.settings_backup_copy_confirm_message
import nuvio.composeapp.generated.resources.settings_backup_copy_confirm_title
import nuvio.composeapp.generated.resources.settings_backup_copy_description
import nuvio.composeapp.generated.resources.settings_backup_copy_no_other_profile
import nuvio.composeapp.generated.resources.settings_backup_copy_pick_title
import nuvio.composeapp.generated.resources.settings_backup_copy_title
import nuvio.composeapp.generated.resources.settings_backup_copying
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.settings_backup_copy_action
import nuvio.composeapp.generated.resources.settings_backup_export
import nuvio.composeapp.generated.resources.settings_backup_export_description
import nuvio.composeapp.generated.resources.settings_backup_export_done
import nuvio.composeapp.generated.resources.settings_backup_export_failed
import nuvio.composeapp.generated.resources.settings_backup_import
import nuvio.composeapp.generated.resources.settings_backup_import_confirm_action
import nuvio.composeapp.generated.resources.settings_backup_import_confirm_message
import nuvio.composeapp.generated.resources.settings_backup_import_confirm_message_sensitive
import nuvio.composeapp.generated.resources.settings_backup_import_confirm_title
import nuvio.composeapp.generated.resources.settings_backup_import_description
import nuvio.composeapp.generated.resources.settings_backup_import_failed
import nuvio.composeapp.generated.resources.settings_backup_import_invalid
import nuvio.composeapp.generated.resources.settings_backup_import_nothing_removed
import nuvio.composeapp.generated.resources.settings_backup_import_summary
import nuvio.composeapp.generated.resources.settings_backup_importing
import nuvio.composeapp.generated.resources.settings_backup_include_sensitive
import nuvio.composeapp.generated.resources.settings_backup_include_sensitive_description
import nuvio.composeapp.generated.resources.settings_backup_password
import nuvio.composeapp.generated.resources.settings_backup_password_confirm
import nuvio.composeapp.generated.resources.settings_backup_password_export_message
import nuvio.composeapp.generated.resources.settings_backup_password_export_title
import nuvio.composeapp.generated.resources.settings_backup_password_import_message
import nuvio.composeapp.generated.resources.settings_backup_password_import_title
import nuvio.composeapp.generated.resources.settings_backup_password_mismatch
import nuvio.composeapp.generated.resources.settings_backup_password_too_short
import nuvio.composeapp.generated.resources.settings_backup_password_wrong
import nuvio.composeapp.generated.resources.settings_backup_section
import nuvio.composeapp.generated.resources.settings_backup_working
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun SettingsConfigBackupSection(isTablet: Boolean) {
    var includeSensitiveData by rememberSaveable { mutableStateOf(false) }
    var pendingImport by remember { mutableStateOf<SettingsConfigImport?>(null) }
    var pendingSealedImport by remember { mutableStateOf<String?>(null) }
    var showExportPassword by remember { mutableStateOf(false) }
    var showCopyPickProfile by remember { mutableStateOf(false) }
    var pendingCopyTarget by remember { mutableStateOf<NuvioProfile?>(null) }
    val profileState by ProfileRepository.state.collectAsStateWithLifecycle()
    val otherProfiles = profileState.profiles.filter {
        it.profileIndex != ProfileRepository.activeProfileId
    }
    val activeProfileName = profileState.activeProfile?.name?.takeIf { it.isNotBlank() }
        ?: stringResource(Res.string.settings_backup_copy_title)
    var isWorking by remember { mutableStateOf(false) }
    val isImporting by SettingsConfigTransfer.isImporting.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    val exportDoneText = stringResource(Res.string.settings_backup_export_done)
    val exportFailedText = stringResource(Res.string.settings_backup_export_failed)
    val importFailedText = stringResource(Res.string.settings_backup_import_failed)
    val importInvalidText = stringResource(Res.string.settings_backup_import_invalid)

    val fileLauncher = rememberSettingsConfigFileLauncher(
        onSaved = { NuvioToastController.show(exportDoneText) },
        onSaveFailed = { NuvioToastController.show(exportFailedText) },
        onLoaded = { content ->
            if (SealedBackup.isSealed(content)) {
                pendingSealedImport = content
            } else {
                // Plain exports from older versions still import.
                val config = SettingsConfigTransfer.parse(content)
                if (config == null) {
                    NuvioToastController.show(importInvalidText)
                } else {
                    pendingImport = config
                }
            }
        },
        onLoadFailed = { NuvioToastController.show(importFailedText) },
    )

    SettingsSection(
        title = stringResource(Res.string.settings_backup_section),
        isTablet = isTablet,
    ) {
        SettingsGroup(isTablet = isTablet) {
            SettingsSwitchRow(
                title = stringResource(Res.string.settings_backup_include_sensitive),
                description = stringResource(Res.string.settings_backup_include_sensitive_description),
                checked = includeSensitiveData,
                isTablet = isTablet,
                onCheckedChange = { includeSensitiveData = it },
            )
            SettingsGroupDivider(isTablet = isTablet)
            SettingsNavigationRow(
                title = stringResource(Res.string.settings_backup_export),
                description = stringResource(
                    if (isWorking) Res.string.settings_backup_working else Res.string.settings_backup_export_description,
                ),
                enabled = !isWorking,
                isTablet = isTablet,
                onClick = { showExportPassword = true },
            )
            SettingsGroupDivider(isTablet = isTablet)
            SettingsNavigationRow(
                title = stringResource(Res.string.settings_backup_import),
                description = stringResource(
                    if (isImporting) Res.string.settings_backup_importing else Res.string.settings_backup_import_description,
                ),
                enabled = !isImporting && !isWorking,
                isTablet = isTablet,
                onClick = fileLauncher::pick,
            )
            SettingsGroupDivider(isTablet = isTablet)
            SettingsNavigationRow(
                title = stringResource(Res.string.settings_backup_copy_title),
                description = stringResource(
                    when {
                        isImporting -> Res.string.settings_backup_copying
                        otherProfiles.isEmpty() -> Res.string.settings_backup_copy_no_other_profile
                        else -> Res.string.settings_backup_copy_description
                    },
                ),
                enabled = !isImporting && !isWorking && otherProfiles.isNotEmpty(),
                isTablet = isTablet,
                onClick = { showCopyPickProfile = true },
            )
        }
    }

    if (showCopyPickProfile) {
        DialogSurface(
            onDismissRequest = { showCopyPickProfile = false },
            title = stringResource(Res.string.settings_backup_copy_pick_title),
        ) {
            Column {
                otherProfiles.forEach { profile ->
                    Text(
                        text = profile.name.takeIf { it.isNotBlank() }
                            ?: stringResource(Res.string.settings_backup_copy_title),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.nuvio.colors.textPrimary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                showCopyPickProfile = false
                                pendingCopyTarget = profile
                            },
                    )
                    Spacer(Modifier.height(12.dp))
                }
            }
            DialogButtons {
                DialogButton(
                    text = stringResource(Res.string.action_cancel),
                    onClick = { showCopyPickProfile = false },
                )
            }
        }
    }

    pendingCopyTarget?.let { target ->
        val targetName = target.name.takeIf { it.isNotBlank() }
            ?: stringResource(Res.string.settings_backup_copy_title)
        DialogSurface(
            onDismissRequest = { pendingCopyTarget = null },
            title = stringResource(Res.string.settings_backup_copy_confirm_title),
        ) {
            Text(
                text = stringResource(
                    Res.string.settings_backup_copy_confirm_message,
                    activeProfileName,
                    targetName,
                ),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.nuvio.colors.textMuted,
            )
            DialogButtons {
                DialogButton(
                    text = stringResource(Res.string.action_cancel),
                    onClick = { pendingCopyTarget = null },
                )
                DialogButton(
                    text = stringResource(Res.string.settings_backup_copy_action),
                    onClick = {
                        pendingCopyTarget = null
                        SettingsConfigTransfer.startCopyToProfile(target.profileIndex, targetName)
                    },
                    style = DialogButtonStyle.Primary,
                )
            }
        }
    }

    if (showExportPassword) {
        var password by remember { mutableStateOf("") }
        var confirmation by remember { mutableStateOf("") }
        val tooShort = password.isNotEmpty() && password.length < SealedBackup.MIN_PASSWORD_LENGTH
        val mismatch = confirmation.isNotEmpty() && confirmation != password
        DialogSurface(
            onDismissRequest = { if (!isWorking) showExportPassword = false },
            title = stringResource(Res.string.settings_backup_password_export_title),
        ) {
            Column {
                Text(
                    text = stringResource(Res.string.settings_backup_password_export_message),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.nuvio.colors.textMuted,
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !isWorking,
                    visualTransformation = PasswordVisualTransformation(),
                    label = { Text(stringResource(Res.string.settings_backup_password)) },
                    supportingText = if (tooShort) {
                        { Text(stringResource(Res.string.settings_backup_password_too_short, SealedBackup.MIN_PASSWORD_LENGTH)) }
                    } else {
                        null
                    },
                    isError = tooShort,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = confirmation,
                    onValueChange = { confirmation = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !isWorking,
                    visualTransformation = PasswordVisualTransformation(),
                    label = { Text(stringResource(Res.string.settings_backup_password_confirm)) },
                    supportingText = if (mismatch) {
                        { Text(stringResource(Res.string.settings_backup_password_mismatch)) }
                    } else {
                        null
                    },
                    isError = mismatch,
                )
            }
            DialogButtons {
                DialogButton(
                    text = stringResource(Res.string.action_cancel),
                    onClick = { showExportPassword = false },
                    enabled = !isWorking,
                )
                DialogButton(
                    text = stringResource(Res.string.settings_backup_export),
                    onClick = {
                        val passwordBytes = password.encodeToByteArray()
                        password = ""
                        confirmation = ""
                        isWorking = true
                        // Build the export on the main thread (repositories),
                        // seal it off-thread (PBKDF2 takes a moment).
                        val plaintext = runCatching {
                            SettingsConfigTransfer.export(includeSensitiveData)
                        }.getOrNull()
                        scope.launch {
                            val content = withContext(Dispatchers.Default) {
                                plaintext?.let {
                                    runCatching {
                                        SettingsConfigTransfer.sealExport(it, includeSensitiveData, passwordBytes)
                                    }.getOrNull()
                                }
                            }
                            passwordBytes.fill(0)
                            isWorking = false
                            showExportPassword = false
                            if (content == null) {
                                NuvioToastController.show(exportFailedText)
                            } else {
                                fileLauncher.save(SettingsConfigTransfer.exportFileName(), content)
                            }
                        }
                    },
                    style = DialogButtonStyle.Primary,
                    enabled = !isWorking && !tooShort && !mismatch &&
                        password.length >= SealedBackup.MIN_PASSWORD_LENGTH && confirmation == password,
                    loading = isWorking,
                )
            }
        }
    }

    pendingSealedImport?.let { sealedContent ->
        var password by remember(sealedContent) { mutableStateOf("") }
        var wrongPassword by remember(sealedContent) { mutableStateOf(false) }
        DialogSurface(
            onDismissRequest = { if (!isWorking) pendingSealedImport = null },
            title = stringResource(Res.string.settings_backup_password_import_title),
        ) {
            Column {
                Text(
                    text = stringResource(Res.string.settings_backup_password_import_message),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.nuvio.colors.textMuted,
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = {
                        password = it
                        wrongPassword = false
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !isWorking,
                    visualTransformation = PasswordVisualTransformation(),
                    label = { Text(stringResource(Res.string.settings_backup_password)) },
                    supportingText = if (wrongPassword) {
                        { Text(stringResource(Res.string.settings_backup_password_wrong)) }
                    } else {
                        null
                    },
                    isError = wrongPassword,
                )
            }
            DialogButtons {
                DialogButton(
                    text = stringResource(Res.string.action_cancel),
                    onClick = { pendingSealedImport = null },
                    enabled = !isWorking,
                )
                DialogButton(
                    text = stringResource(Res.string.settings_backup_import_confirm_action),
                    onClick = {
                        val passwordBytes = password.encodeToByteArray()
                        password = ""
                        isWorking = true
                        scope.launch {
                            val result = withContext(Dispatchers.Default) {
                                SealedBackup.open(sealedContent, passwordBytes)
                            }
                            passwordBytes.fill(0)
                            isWorking = false
                            when (result) {
                                is SealedBackup.OpenResult.Success -> {
                                    val config = SettingsConfigTransfer.parse(result.plaintext)
                                    pendingSealedImport = null
                                    if (config == null) {
                                        NuvioToastController.show(importInvalidText)
                                    } else {
                                        pendingImport = config
                                    }
                                }
                                SealedBackup.OpenResult.WrongPassword -> wrongPassword = true
                                SealedBackup.OpenResult.Invalid -> {
                                    pendingSealedImport = null
                                    NuvioToastController.show(importInvalidText)
                                }
                            }
                        }
                    },
                    style = DialogButtonStyle.Primary,
                    enabled = !isWorking && password.isNotEmpty(),
                    loading = isWorking,
                )
            }
        }
    }

    pendingImport?.let { config ->
        val summary = remember(config) { SettingsConfigTransfer.summarize(config.settings) }
        DialogSurface(
            onDismissRequest = { pendingImport = null },
            title = stringResource(Res.string.settings_backup_import_confirm_title),
        ) {
            Column {
                Text(
                    text = stringResource(
                        if (config.includesSensitiveData) {
                            Res.string.settings_backup_import_confirm_message_sensitive
                        } else {
                            Res.string.settings_backup_import_confirm_message
                        },
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.nuvio.colors.textMuted,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(
                        Res.string.settings_backup_import_summary,
                        summary.addons,
                        summary.playlists,
                        summary.epgSources,
                        summary.vodSources,
                        summary.pluginRepositories,
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.nuvio.colors.textMuted,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(Res.string.settings_backup_import_nothing_removed),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.nuvio.colors.textMuted,
                )
            }
            DialogButtons {
                DialogButton(
                    text = stringResource(Res.string.action_cancel),
                    onClick = { pendingImport = null },
                )
                DialogButton(
                    text = stringResource(Res.string.settings_backup_import_confirm_action),
                    onClick = {
                        pendingImport = null
                        SettingsConfigTransfer.startImport(config.settings)
                    },
                    style = DialogButtonStyle.Primary,
                )
            }
        }
    }
}
