package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.AppScreenTab
import com.nuvio.app.features.livetv.LiveTvChannel
import com.nuvio.app.features.livetv.LiveTvEpgSource
import com.nuvio.app.features.livetv.LiveTvPlaylist
import com.nuvio.app.features.livetv.LiveTvPlaylistType
import com.nuvio.app.features.livetv.LiveTvRepository
import com.nuvio.app.features.livetv.LiveTvStalkerSettings
import com.nuvio.app.features.livetv.LiveTvUiState
import com.nuvio.app.features.livetv.LiveTvVodSource
import com.nuvio.app.features.livetv.LiveTvVodSourceType
import com.nuvio.app.features.livetv.liveTvVodSourceHostLabel
import com.nuvio.app.features.livetv.LiveTvXtreamSettings
import com.nuvio.app.features.livetv.rememberLiveTvPlaylistFilePicker
import com.nuvio.app.features.profiles.ProfileRepository
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_remove
import nuvio.composeapp.generated.resources.live_tv_settings_add_local_playlist
import nuvio.composeapp.generated.resources.live_tv_settings_add_url_playlist
import nuvio.composeapp.generated.resources.live_tv_settings_cancel_edit
import nuvio.composeapp.generated.resources.live_tv_settings_configured_playlists
import nuvio.composeapp.generated.resources.live_tv_settings_description
import nuvio.composeapp.generated.resources.live_tv_settings_edit_playlist
import nuvio.composeapp.generated.resources.live_tv_settings_epg_add
import nuvio.composeapp.generated.resources.live_tv_settings_epg_br_description
import nuvio.composeapp.generated.resources.live_tv_settings_epg_br_title
import nuvio.composeapp.generated.resources.live_tv_settings_epg_override_channel_placeholder
import nuvio.composeapp.generated.resources.live_tv_settings_epg_override_clear
import nuvio.composeapp.generated.resources.live_tv_settings_epg_override_current
import nuvio.composeapp.generated.resources.live_tv_settings_epg_override_description
import nuvio.composeapp.generated.resources.live_tv_settings_epg_override_grade_placeholder
import nuvio.composeapp.generated.resources.live_tv_settings_epg_override_none
import nuvio.composeapp.generated.resources.live_tv_settings_epg_override_pick_grade
import nuvio.composeapp.generated.resources.live_tv_settings_epg_override_selected
import nuvio.composeapp.generated.resources.live_tv_settings_epg_override_title
import nuvio.composeapp.generated.resources.live_tv_settings_epg_auto_description
import nuvio.composeapp.generated.resources.live_tv_settings_epg_auto_title
import nuvio.composeapp.generated.resources.live_tv_settings_epg_configured
import nuvio.composeapp.generated.resources.live_tv_settings_epg_description
import nuvio.composeapp.generated.resources.live_tv_settings_epg_label
import nuvio.composeapp.generated.resources.live_tv_settings_epg_loading
import nuvio.composeapp.generated.resources.live_tv_settings_epg_name_placeholder
import nuvio.composeapp.generated.resources.live_tv_settings_epg_none
import nuvio.composeapp.generated.resources.live_tv_settings_epg_refresh
import nuvio.composeapp.generated.resources.live_tv_settings_epg_status
import nuvio.composeapp.generated.resources.live_tv_settings_epg_url_placeholder
import nuvio.composeapp.generated.resources.live_tv_settings_navigation_description
import nuvio.composeapp.generated.resources.live_tv_settings_navigation_title
import nuvio.composeapp.generated.resources.settings_menu_pages_last_visible
import nuvio.composeapp.generated.resources.live_tv_settings_no_playlists
import nuvio.composeapp.generated.resources.live_tv_settings_pick_file_failed
import nuvio.composeapp.generated.resources.live_tv_settings_playlist_disabled
import nuvio.composeapp.generated.resources.live_tv_settings_playlist_enabled
import nuvio.composeapp.generated.resources.live_tv_settings_playlist_label
import nuvio.composeapp.generated.resources.live_tv_settings_playlist_name_label
import nuvio.composeapp.generated.resources.live_tv_settings_playlist_name_placeholder
import nuvio.composeapp.generated.resources.live_tv_settings_playlist_placeholder
import nuvio.composeapp.generated.resources.live_tv_settings_playlist_source_local
import nuvio.composeapp.generated.resources.live_tv_settings_playlist_type_local
import nuvio.composeapp.generated.resources.live_tv_settings_playlist_type_url
import nuvio.composeapp.generated.resources.live_tv_settings_playlist_url_label
import nuvio.composeapp.generated.resources.live_tv_settings_save_playlist
import nuvio.composeapp.generated.resources.live_tv_settings_section_epg
import nuvio.composeapp.generated.resources.live_tv_settings_section_navigation
import nuvio.composeapp.generated.resources.live_tv_settings_section_playlist
import nuvio.composeapp.generated.resources.live_tv_settings_section_providers
import nuvio.composeapp.generated.resources.live_tv_settings_section_reload
import nuvio.composeapp.generated.resources.live_tv_settings_reload_description
import nuvio.composeapp.generated.resources.live_tv_settings_reload_channels
import nuvio.composeapp.generated.resources.live_tv_settings_reload_channels_loading
import nuvio.composeapp.generated.resources.live_tv_settings_reload_channels_status
import nuvio.composeapp.generated.resources.live_tv_settings_reload_epg
import nuvio.composeapp.generated.resources.live_tv_connect
import nuvio.composeapp.generated.resources.live_tv_disconnect
import nuvio.composeapp.generated.resources.live_tv_password
import nuvio.composeapp.generated.resources.live_tv_stalker_description
import nuvio.composeapp.generated.resources.live_tv_stalker_mac
import nuvio.composeapp.generated.resources.live_tv_stalker_portal
import nuvio.composeapp.generated.resources.live_tv_stalker_title
import nuvio.composeapp.generated.resources.live_tv_username
import nuvio.composeapp.generated.resources.live_tv_xtream_description
import nuvio.composeapp.generated.resources.live_tv_xtream_server
import nuvio.composeapp.generated.resources.live_tv_vod_settings_add
import nuvio.composeapp.generated.resources.live_tv_vod_settings_configured
import nuvio.composeapp.generated.resources.live_tv_vod_settings_description
import nuvio.composeapp.generated.resources.live_tv_vod_settings_duplicate
import nuvio.composeapp.generated.resources.live_tv_vod_settings_invalid
import nuvio.composeapp.generated.resources.live_tv_vod_settings_m3u_url
import nuvio.composeapp.generated.resources.live_tv_vod_settings_none
import nuvio.composeapp.generated.resources.live_tv_vod_settings_section
import nuvio.composeapp.generated.resources.live_tv_vod_settings_pick_file
import nuvio.composeapp.generated.resources.live_tv_vod_settings_type_m3u
import nuvio.composeapp.generated.resources.live_tv_vod_settings_type_m3u_file
import nuvio.composeapp.generated.resources.live_tv_vod_settings_type_xtream
import nuvio.composeapp.generated.resources.live_tv_xtream_title
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.livetv.LiveTvSportsAddonRepository
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nuvio.composeapp.generated.resources.live_tv_addon_channels_description
import nuvio.composeapp.generated.resources.live_tv_group_duplicates_description
import nuvio.composeapp.generated.resources.live_tv_group_duplicates_title
import nuvio.composeapp.generated.resources.live_tv_addon_channels_title
import nuvio.composeapp.generated.resources.live_tv_settings_section_addon_channels
import nuvio.composeapp.generated.resources.live_tv_settings_section_sports_sources
import nuvio.composeapp.generated.resources.live_tv_sports_sources_description
import nuvio.composeapp.generated.resources.live_tv_sports_sources_empty
import nuvio.composeapp.generated.resources.live_tv_delete_cancel
import nuvio.composeapp.generated.resources.live_tv_delete_confirm
import nuvio.composeapp.generated.resources.live_tv_delete_epg_message
import nuvio.composeapp.generated.resources.live_tv_delete_epg_title
import nuvio.composeapp.generated.resources.live_tv_delete_playlist_message
import nuvio.composeapp.generated.resources.live_tv_delete_playlist_title
import nuvio.composeapp.generated.resources.live_tv_delete_vod_message
import nuvio.composeapp.generated.resources.live_tv_delete_vod_title
import nuvio.composeapp.generated.resources.live_tv_disconnect_stalker_message
import nuvio.composeapp.generated.resources.live_tv_disconnect_stalker_title
import nuvio.composeapp.generated.resources.live_tv_disconnect_xtream_message
import nuvio.composeapp.generated.resources.live_tv_disconnect_xtream_title
import nuvio.composeapp.generated.resources.live_tv_copy_config_cancel
import nuvio.composeapp.generated.resources.live_tv_copy_config_confirm
import nuvio.composeapp.generated.resources.live_tv_copy_config_confirm_message
import nuvio.composeapp.generated.resources.live_tv_copy_config_confirm_title
import nuvio.composeapp.generated.resources.live_tv_copy_config_description
import nuvio.composeapp.generated.resources.live_tv_copy_config_done
import nuvio.composeapp.generated.resources.live_tv_copy_config_failed
import nuvio.composeapp.generated.resources.live_tv_copy_config_from
import nuvio.composeapp.generated.resources.live_tv_copy_config_no_other_profiles
import nuvio.composeapp.generated.resources.live_tv_copy_config_section
import nuvio.composeapp.generated.resources.live_tv_copy_config_source_empty
import org.jetbrains.compose.resources.stringResource

internal fun LazyListScope.liveTvSettingsContent(
    isTablet: Boolean,
    uiState: LiveTvUiState,
) {
    // Interruptor da aba sempre visivel, mesmo sem lista: quem nao usa
    // canais e justamente quem quer tirar a aba. Esconder nao apaga
    // listas nem addons; religar volta tudo como estava.
    run {
        item {
            SettingsSection(
                title = stringResource(Res.string.live_tv_settings_section_navigation),
                isTablet = isTablet,
            ) {
                SettingsGroup(isTablet = isTablet) {
                    val hiddenMenuTabs by ThemeSettingsRepository.hiddenMenuTabs
                        .collectAsStateWithLifecycle()
                    val liveTvVisible = uiState.isNavigationEnabled &&
                        AppScreenTab.LiveTv !in hiddenMenuTabs
                    val isLastVisibleTab = liveTvVisible && !canHideMenuTab(
                        tab = AppScreenTab.LiveTv,
                        hidden = hiddenMenuTabs,
                        liveTvNavigationEnabled = uiState.isNavigationEnabled,
                    )
                    LiveTvNavigationVisibilityRow(
                        isTablet = isTablet,
                        enabled = liveTvVisible,
                        switchEnabled = !isLastVisibleTab,
                        descriptionOverride = if (isLastVisibleTab) {
                            stringResource(Res.string.settings_menu_pages_last_visible)
                        } else {
                            null
                        },
                        onEnabledChanged = { visible ->
                            // Mesmo interruptor da pagina Menu e paginas:
                            // os dois escrevem juntos p/ nao discordarem.
                            if (visible) {
                                ThemeSettingsRepository.setMenuTabHidden(
                                    AppScreenTab.LiveTv,
                                    hidden = false,
                                )
                                LiveTvRepository.setNavigationEnabled(true)
                            } else if (
                                ThemeSettingsRepository.setMenuTabHidden(
                                    AppScreenTab.LiveTv,
                                    hidden = true,
                                )
                            ) {
                                LiveTvRepository.setNavigationEnabled(false)
                            }
                        },
                    )
                }
            }
        }
    }

    if (uiState.hasPlaylist) {
        item {
            SettingsSection(
                title = stringResource(Res.string.live_tv_settings_section_reload),
                isTablet = isTablet,
            ) {
                SettingsGroup(isTablet = isTablet) {
                    LiveTvManualReloadRow(
                        isTablet = isTablet,
                        uiState = uiState,
                    )
                }
            }
        }
    }

    item {
        SettingsSection(
            title = stringResource(Res.string.live_tv_settings_section_providers),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                LiveTvProviderSettingsRow(isTablet, uiState)
            }
        }
    }

    item {
        SettingsSection(
            title = stringResource(Res.string.live_tv_vod_settings_section),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                LiveTvVodSourcesRow(isTablet = isTablet, uiState = uiState)
            }
        }
    }

    item {
        SettingsSection(
            title = stringResource(Res.string.live_tv_settings_section_addon_channels),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsSwitchRow(
                    title = stringResource(Res.string.live_tv_addon_channels_title),
                    description = stringResource(Res.string.live_tv_addon_channels_description),
                    checked = uiState.isAddonChannelsEnabled,
                    isTablet = isTablet,
                    onCheckedChange = LiveTvRepository::setAddonChannelsEnabled,
                )
                SettingsSwitchRow(
                    title = stringResource(Res.string.live_tv_group_duplicates_title),
                    description = stringResource(Res.string.live_tv_group_duplicates_description),
                    checked = uiState.isGroupDuplicatesEnabled,
                    isTablet = isTablet,
                    onCheckedChange = LiveTvRepository::setGroupDuplicatesEnabled,
                )
            }
        }
    }

    item {
        SettingsSection(
            title = stringResource(Res.string.live_tv_settings_section_sports_sources),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                LiveTvSportsSourcesRows(isTablet)
            }
        }
    }

    item {
        SettingsSection(
            title = stringResource(Res.string.live_tv_settings_section_playlist),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                LiveTvPlaylistSourcesRow(
                    isTablet = isTablet,
                    uiState = uiState,
                    onUrlAdded = LiveTvRepository::addPlaylistUrl,
                    onLocalPlaylistAdded = LiveTvRepository::addLocalPlaylist,
                    onPlaylistUpdated = LiveTvRepository::updatePlaylist,
                    onPlaylistEnabledChanged = LiveTvRepository::setPlaylistEnabled,
                    onPlaylistRemoved = LiveTvRepository::removePlaylist,
                )
            }
        }
    }

    item {
        SettingsSection(
            title = stringResource(Res.string.live_tv_settings_section_epg),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                LiveTvEpgSettingsRow(
                    isTablet = isTablet,
                    uiState = uiState,
                )
            }
        }
    }

    item {
        SettingsSection(
            title = stringResource(Res.string.live_tv_copy_config_section),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                LiveTvCopyConfigRow(isTablet = isTablet)
            }
        }
    }
}

// Apagar lista/fonte e destrutivo e sem volta: sempre confirma antes,
// nomeando o que vai sair. Vale p/ playlist, lista VOD, fonte do guia
// e desconectar Xtream/Stalker (que apaga as credenciais salvas).
@Composable
private fun LiveTvDeleteConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.live_tv_delete_cancel))
            }
        },
    )
}

// Copiar de outro perfil (frente 4): o destino e sempre o perfil ativo,
// com confirmacao antes de substituir. O que copia e o que nao copia
// esta na descricao e em LiveTvStorage; credenciais ficam no aparelho.
@Composable
private fun LiveTvCopyConfigRow(isTablet: Boolean) {
    val horizontalPadding = if (isTablet) 20.dp else 16.dp
    val verticalPadding = if (isTablet) 16.dp else 14.dp
    val profileState by ProfileRepository.state.collectAsStateWithLifecycle()
    val otherProfiles = profileState.profiles
        .filter { it.profileIndex != ProfileRepository.activeProfileId }
    var pendingSourceName by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSourceIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    var resultMessage by rememberSaveable { mutableStateOf<String?>(null) }
    val doneMessage = pendingSourceName?.let {
        stringResource(Res.string.live_tv_copy_config_done, it)
    }
    val failedMessage = pendingSourceName?.let {
        stringResource(Res.string.live_tv_copy_config_failed, it)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(Res.string.live_tv_copy_config_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (otherProfiles.isEmpty()) {
            Text(
                text = stringResource(Res.string.live_tv_copy_config_no_other_profiles),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            otherProfiles.forEach { profile ->
                val hasConfig = LiveTvRepository.hasConfigForProfile(profile.profileIndex)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(
                        onClick = {
                            resultMessage = null
                            pendingSourceName = profile.name
                            pendingSourceIndex = profile.profileIndex
                        },
                        enabled = hasConfig,
                    ) {
                        Text(stringResource(Res.string.live_tv_copy_config_from, profile.name))
                    }
                    if (!hasConfig) {
                        Text(
                            text = stringResource(
                                Res.string.live_tv_copy_config_source_empty,
                                profile.name,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        resultMessage?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    val sourceName = pendingSourceName
    val sourceIndex = pendingSourceIndex
    if (sourceName != null && sourceIndex != null && resultMessage == null) {
        AlertDialog(
            onDismissRequest = {
                pendingSourceName = null
                pendingSourceIndex = null
            },
            title = {
                Text(stringResource(Res.string.live_tv_copy_config_confirm_title))
            },
            text = {
                Text(
                    stringResource(
                        Res.string.live_tv_copy_config_confirm_message,
                        sourceName,
                    ),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val copied = LiveTvRepository.copyConfigFromProfile(sourceIndex)
                        resultMessage = if (copied) doneMessage else failedMessage
                        pendingSourceName = null
                        pendingSourceIndex = null
                    },
                ) {
                    Text(stringResource(Res.string.live_tv_copy_config_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingSourceName = null
                        pendingSourceIndex = null
                    },
                ) {
                    Text(stringResource(Res.string.live_tv_copy_config_cancel))
                }
            },
        )
    }
}

@Composable
private fun LiveTvManualReloadRow(
    isTablet: Boolean,
    uiState: LiveTvUiState,
) {
    LaunchedEffect(Unit) {
        LiveTvRepository.ensureChannelsLoaded()
    }
    val horizontalPadding = if (isTablet) 20.dp else 16.dp
    val verticalPadding = if (isTablet) 16.dp else 14.dp
    val matchedChannelCount = uiState.channels.count { channel -> !uiState.epgPrograms[channel.id].isNullOrEmpty() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(Res.string.live_tv_settings_reload_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = LiveTvRepository::reloadChannels,
                enabled = !uiState.isLoading,
            ) {
                Text(stringResource(Res.string.live_tv_settings_reload_channels))
            }
            OutlinedButton(
                onClick = LiveTvRepository::reloadEpg,
                enabled = uiState.channels.isNotEmpty() && !uiState.isLoading && !uiState.isEpgLoading,
            ) {
                Text(stringResource(Res.string.live_tv_settings_reload_epg))
            }
        }

        when {
            uiState.isLoading -> Text(
                text = stringResource(Res.string.live_tv_settings_reload_channels_loading),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            uiState.channels.isNotEmpty() -> Text(
                text = stringResource(Res.string.live_tv_settings_reload_channels_status, uiState.channels.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        uiState.errorMessage?.takeIf(String::isNotBlank)?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        when {
            uiState.isEpgLoading -> Text(
                text = stringResource(Res.string.live_tv_settings_epg_loading),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            uiState.channels.isNotEmpty() && !uiState.isLoading -> Text(
                text = stringResource(Res.string.live_tv_settings_epg_status, matchedChannelCount, uiState.channels.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LiveTvEpgSettingsRow(
    isTablet: Boolean,
    uiState: LiveTvUiState,
) {
    LaunchedEffect(Unit) {
        LiveTvRepository.ensureChannelsLoaded()
    }
    val horizontalPadding = if (isTablet) 20.dp else 16.dp
    val verticalPadding = if (isTablet) 16.dp else 14.dp
    var draftName by rememberSaveable { mutableStateOf("") }
    var draftUrl by rememberSaveable { mutableStateOf("") }
    val normalizedName = draftName.trim()
    val normalizedUrl = draftUrl.trim()
    val matchedChannelCount = uiState.channels.count { channel -> !uiState.epgPrograms[channel.id].isNullOrEmpty() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(Res.string.live_tv_settings_epg_auto_title),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = stringResource(Res.string.live_tv_settings_epg_auto_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = uiState.isEpgAutoDetectEnabled,
                onCheckedChange = LiveTvRepository::setEpgAutoDetectEnabled,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(Res.string.live_tv_settings_epg_br_title),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = stringResource(Res.string.live_tv_settings_epg_br_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = uiState.isEpgBrFallbackEnabled,
                onCheckedChange = LiveTvRepository::setEpgBrFallbackEnabled,
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

        LiveTvEpgOverrideSection(uiState = uiState)

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(Res.string.live_tv_settings_epg_label),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = stringResource(Res.string.live_tv_settings_epg_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        OutlinedTextField(
            value = draftName,
            onValueChange = { draftName = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(Res.string.live_tv_settings_epg_name_placeholder)) },
            colors = liveTvOutlinedTextFieldColors(),
        )

        OutlinedTextField(
            value = draftUrl,
            onValueChange = { draftUrl = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(Res.string.live_tv_settings_epg_url_placeholder)) },
            colors = liveTvOutlinedTextFieldColors(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = {
                    LiveTvRepository.addEpgSource(normalizedName.takeIf(String::isNotBlank), normalizedUrl)
                    draftName = ""
                    draftUrl = ""
                },
                enabled = normalizedUrl.isNotBlank(),
            ) {
                Text(stringResource(Res.string.live_tv_settings_epg_add))
            }
            OutlinedButton(
                onClick = { LiveTvRepository.refreshEpg() },
                enabled = uiState.channels.isNotEmpty() && !uiState.isEpgLoading,
            ) {
                Text(stringResource(Res.string.live_tv_settings_epg_refresh))
            }
        }

        when {
            uiState.isEpgLoading -> Text(
                text = stringResource(Res.string.live_tv_settings_epg_loading),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            uiState.channels.isNotEmpty() -> Text(
                text = stringResource(Res.string.live_tv_settings_epg_status, matchedChannelCount, uiState.channels.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        uiState.epgErrorMessage?.takeIf(String::isNotBlank)?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

        Text(
            text = stringResource(Res.string.live_tv_settings_epg_configured),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Medium,
        )

        if (uiState.epgSources.isEmpty()) {
            Text(
                text = stringResource(Res.string.live_tv_settings_epg_none),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                uiState.epgSources.forEach { source ->
                    LiveTvEpgSourceRow(
                        source = source,
                        onEnabledChanged = { isEnabled -> LiveTvRepository.setEpgSourceEnabled(source.id, isEnabled) },
                        onRemove = { LiveTvRepository.removeEpgSource(source.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveTvEpgSourceRow(
    source: LiveTvEpgSource,
    onEnabledChanged: (Boolean) -> Unit,
    onRemove: () -> Unit,
) {
    var showDeleteConfirm by rememberSaveable(source.id) { mutableStateOf(false) }
    val enabledLabel = stringResource(
        if (source.isEnabled) {
            Res.string.live_tv_settings_playlist_enabled
        } else {
            Res.string.live_tv_settings_playlist_disabled
        },
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = source.name,
                        modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "($enabledLabel)",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (source.isEnabled) {
                            LiveTvPlaylistEnabledColor
                        } else {
                            LiveTvPlaylistDisabledColor
                        },
                        maxLines = 1,
                    )
                }
                Text(
                    text = source.url,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(
                checked = source.isEnabled,
                onCheckedChange = onEnabledChanged,
            )
        }
        TextButton(onClick = { showDeleteConfirm = true }) {
            Text(stringResource(Res.string.action_remove))
        }
    }

    if (showDeleteConfirm) {
        LiveTvDeleteConfirmDialog(
            title = stringResource(Res.string.live_tv_delete_epg_title),
            message = stringResource(Res.string.live_tv_delete_epg_message, source.name),
            confirmLabel = stringResource(Res.string.live_tv_delete_confirm),
            onConfirm = {
                showDeleteConfirm = false
                onRemove()
            },
            onDismiss = { showDeleteConfirm = false },
        )
    }
}

@Composable
private fun LiveTvProviderSettingsRow(isTablet: Boolean, uiState: LiveTvUiState) {
    val padding = if (isTablet) 20.dp else 16.dp
    var xtreamServer by rememberSaveable(uiState.xtreamSettings.serverUrl) { mutableStateOf(uiState.xtreamSettings.serverUrl) }
    var xtreamUser by rememberSaveable(uiState.xtreamSettings.username) { mutableStateOf(uiState.xtreamSettings.username) }
    var xtreamPassword by rememberSaveable(uiState.xtreamSettings.password) { mutableStateOf(uiState.xtreamSettings.password) }
    var stalkerPortal by rememberSaveable(uiState.stalkerSettings.portalUrl) { mutableStateOf(uiState.stalkerSettings.portalUrl) }
    var stalkerMac by rememberSaveable(uiState.stalkerSettings.macAddress) { mutableStateOf(uiState.stalkerSettings.macAddress) }
    var stalkerUser by rememberSaveable(uiState.stalkerSettings.username) { mutableStateOf(uiState.stalkerSettings.username) }
    var stalkerPassword by rememberSaveable(uiState.stalkerSettings.password) { mutableStateOf(uiState.stalkerSettings.password) }
    var pendingDisconnect by rememberSaveable { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxWidth().padding(padding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(Res.string.live_tv_xtream_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(stringResource(Res.string.live_tv_xtream_description), color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(xtreamServer, { xtreamServer = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(Res.string.live_tv_xtream_server)) })
        OutlinedTextField(xtreamUser, { xtreamUser = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(Res.string.live_tv_username)) })
        OutlinedTextField(xtreamPassword, { xtreamPassword = it }, Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation(), label = { Text(stringResource(Res.string.live_tv_password)) })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { LiveTvRepository.saveXtreamSettings(LiveTvXtreamSettings(xtreamServer, xtreamUser, xtreamPassword)) },
                enabled = xtreamServer.isNotBlank() && xtreamUser.isNotBlank() && xtreamPassword.isNotBlank(),
            ) { Text(stringResource(Res.string.live_tv_connect)) }
            if (uiState.xtreamSettings.isConfigured) OutlinedButton(onClick = { pendingDisconnect = "xtream" }) { Text(stringResource(Res.string.live_tv_disconnect)) }
        }

        HorizontalDivider()
        Text(stringResource(Res.string.live_tv_stalker_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(stringResource(Res.string.live_tv_stalker_description), color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(stalkerPortal, { stalkerPortal = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(Res.string.live_tv_stalker_portal)) })
        OutlinedTextField(stalkerMac, { stalkerMac = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(Res.string.live_tv_stalker_mac)) })
        OutlinedTextField(stalkerUser, { stalkerUser = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(Res.string.live_tv_username)) })
        OutlinedTextField(stalkerPassword, { stalkerPassword = it }, Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation(), label = { Text(stringResource(Res.string.live_tv_password)) })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { LiveTvRepository.saveStalkerSettings(LiveTvStalkerSettings(stalkerPortal, stalkerMac, stalkerUser, stalkerPassword)) },
                enabled = stalkerPortal.isNotBlank() && stalkerMac.isNotBlank(),
            ) { Text(stringResource(Res.string.live_tv_connect)) }
            if (uiState.stalkerSettings.isConfigured) OutlinedButton(onClick = { pendingDisconnect = "stalker" }) { Text(stringResource(Res.string.live_tv_disconnect)) }
        }
    }

    when (pendingDisconnect) {
        "xtream" -> LiveTvDeleteConfirmDialog(
            title = stringResource(Res.string.live_tv_disconnect_xtream_title),
            message = stringResource(
                Res.string.live_tv_disconnect_xtream_message,
                liveTvVodSourceHostLabel(uiState.xtreamSettings.serverUrl),
            ),
            confirmLabel = stringResource(Res.string.live_tv_disconnect),
            onConfirm = {
                pendingDisconnect = null
                LiveTvRepository.removeXtream()
            },
            onDismiss = { pendingDisconnect = null },
        )
        "stalker" -> LiveTvDeleteConfirmDialog(
            title = stringResource(Res.string.live_tv_disconnect_stalker_title),
            message = stringResource(
                Res.string.live_tv_disconnect_stalker_message,
                liveTvVodSourceHostLabel(uiState.stalkerSettings.portalUrl),
            ),
            confirmLabel = stringResource(Res.string.live_tv_disconnect),
            onConfirm = {
                pendingDisconnect = null
                LiveTvRepository.removeStalker()
            },
            onDismiss = { pendingDisconnect = null },
        )
    }
}

@Composable
private fun LiveTvNavigationVisibilityRow(
    isTablet: Boolean,
    enabled: Boolean,
    switchEnabled: Boolean = true,
    descriptionOverride: String? = null,
    onEnabledChanged: (Boolean) -> Unit,
) {
    val horizontalPadding = if (isTablet) 20.dp else 16.dp
    val verticalPadding = if (isTablet) 16.dp else 14.dp

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(Res.string.live_tv_settings_navigation_title),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = descriptionOverride
                    ?: stringResource(Res.string.live_tv_settings_navigation_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = enabled,
            onCheckedChange = onEnabledChanged,
            enabled = switchEnabled,
        )
    }
}

@Composable
private fun LiveTvPlaylistSourcesRow(
    isTablet: Boolean,
    uiState: LiveTvUiState,
    onUrlAdded: (String?, String) -> Unit,
    onLocalPlaylistAdded: (String?, String?, String, String?) -> Unit,
    onPlaylistUpdated: (playlistId: String, name: String, source: String) -> Unit,
    onPlaylistEnabledChanged: (playlistId: String, isEnabled: Boolean) -> Unit,
    onPlaylistRemoved: (String) -> Unit,
) {
    val horizontalPadding = if (isTablet) 20.dp else 16.dp
    val verticalPadding = if (isTablet) 16.dp else 14.dp
    var draftName by rememberSaveable { mutableStateOf("") }
    var draftUrl by rememberSaveable { mutableStateOf("") }
    var filePickerError by rememberSaveable { mutableStateOf<String?>(null) }
    val normalizedName = draftName.trim()
    val normalizedUrl = draftUrl.trim()
    val fallbackPickFileFailed = stringResource(Res.string.live_tv_settings_pick_file_failed)
    val filePicker = rememberLiveTvPlaylistFilePicker(
        onPlaylistLoaded = { fileName, content, reference ->
            filePickerError = null
            onLocalPlaylistAdded(
                normalizedName.takeIf(String::isNotBlank),
                fileName,
                content,
                reference,
            )
            draftName = ""
        },
        onError = { message ->
            filePickerError = message.ifBlank { fallbackPickFileFailed }
        },
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(Res.string.live_tv_settings_playlist_label),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = stringResource(Res.string.live_tv_settings_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        OutlinedTextField(
            value = draftName,
            onValueChange = { draftName = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(Res.string.live_tv_settings_playlist_name_placeholder)) },
            colors = liveTvOutlinedTextFieldColors(),
        )

        OutlinedTextField(
            value = draftUrl,
            onValueChange = { draftUrl = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(Res.string.live_tv_settings_playlist_placeholder)) },
            colors = liveTvOutlinedTextFieldColors(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = {
                    onUrlAdded(normalizedName.takeIf(String::isNotBlank), normalizedUrl)
                    draftName = ""
                    draftUrl = ""
                },
                enabled = normalizedUrl.isNotBlank(),
            ) {
                Text(stringResource(Res.string.live_tv_settings_add_url_playlist))
            }
            OutlinedButton(
                onClick = filePicker::launch,
                enabled = filePicker.canPickFiles,
            ) {
                Text(stringResource(Res.string.live_tv_settings_add_local_playlist))
            }
        }

        filePickerError?.takeIf(String::isNotBlank)?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

        Text(
            text = stringResource(Res.string.live_tv_settings_configured_playlists),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Medium,
        )

        if (uiState.playlists.isEmpty()) {
            Text(
                text = stringResource(Res.string.live_tv_settings_no_playlists),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                uiState.playlists.forEach { playlist ->
                    LiveTvPlaylistRow(
                        playlist = playlist,
                        onUpdate = { name, source -> onPlaylistUpdated(playlist.id, name, source) },
                        onEnabledChanged = { isEnabled -> onPlaylistEnabledChanged(playlist.id, isEnabled) },
                        onRemove = { onPlaylistRemoved(playlist.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveTvPlaylistRow(
    playlist: LiveTvPlaylist,
    onUpdate: (name: String, source: String) -> Unit,
    onEnabledChanged: (Boolean) -> Unit,
    onRemove: () -> Unit,
) {
    var isEditing by rememberSaveable(playlist.id) { mutableStateOf(false) }
    var showDeleteConfirm by rememberSaveable(playlist.id) { mutableStateOf(false) }
    var draftName by rememberSaveable(playlist.id) { mutableStateOf(playlist.name) }
    // Local: rascunho sem o conteudo inteiro da lista (estado salvo
    // gigante); editar lista local e so o nome.
    var draftSource by rememberSaveable(playlist.id) {
        mutableStateOf(if (playlist.type == LiveTvPlaylistType.Url) playlist.source else "")
    }
    val sourceLabel = when (playlist.type) {
        LiveTvPlaylistType.Url -> playlist.source
        LiveTvPlaylistType.LocalFile -> stringResource(Res.string.live_tv_settings_playlist_source_local)
    }
    val enabledLabel = stringResource(
        if (playlist.isEnabled) {
            Res.string.live_tv_settings_playlist_enabled
        } else {
            Res.string.live_tv_settings_playlist_disabled
        },
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (isEditing) {
            OutlinedTextField(
                value = draftName,
                onValueChange = { draftName = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(Res.string.live_tv_settings_playlist_name_label)) },
                colors = liveTvOutlinedTextFieldColors(),
            )
            if (playlist.type == LiveTvPlaylistType.Url) {
                OutlinedTextField(
                    value = draftSource,
                    onValueChange = { draftSource = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(Res.string.live_tv_settings_playlist_url_label)) },
                    colors = liveTvOutlinedTextFieldColors(),
                )
            } else {
                Text(
                    text = sourceLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        onUpdate(draftName, draftSource)
                        isEditing = false
                    },
                    enabled = draftName.trim().isNotBlank() &&
                        (playlist.type == LiveTvPlaylistType.LocalFile ||
                            draftSource.trim().isNotBlank()),
                ) {
                    Text(stringResource(Res.string.live_tv_settings_save_playlist))
                }
                OutlinedButton(
                    onClick = {
                        draftName = playlist.name
                        draftSource =
                            if (playlist.type == LiveTvPlaylistType.Url) playlist.source else ""
                        isEditing = false
                    },
                ) {
                    Text(stringResource(Res.string.live_tv_settings_cancel_edit))
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = playlist.name,
                                modifier = Modifier.weight(1f, fill = false),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "($enabledLabel)",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (playlist.isEnabled) {
                                    LiveTvPlaylistEnabledColor
                                } else {
                                    LiveTvPlaylistDisabledColor
                                },
                                maxLines = 1,
                            )
                        }
                        Text(
                            text = sourceLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Switch(
                        checked = playlist.isEnabled,
                        onCheckedChange = onEnabledChanged,
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { isEditing = true }) {
                        Text(stringResource(Res.string.live_tv_settings_edit_playlist))
                    }
                    TextButton(onClick = { showDeleteConfirm = true }) {
                        Text(stringResource(Res.string.action_remove))
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        LiveTvDeleteConfirmDialog(
            title = stringResource(Res.string.live_tv_delete_playlist_title),
            message = stringResource(Res.string.live_tv_delete_playlist_message, playlist.name),
            confirmLabel = stringResource(Res.string.live_tv_delete_confirm),
            onConfirm = {
                showDeleteConfirm = false
                onRemove()
            },
            onDismiss = { showDeleteConfirm = false },
        )
    }
}

private val LiveTvPlaylistEnabledColor = Color(0xFF2E7D32)
private val LiveTvPlaylistDisabledColor = Color(0xFFC62828)

@Composable
private fun liveTvOutlinedTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f),
    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f),
    focusedContainerColor = MaterialTheme.colorScheme.surface,
    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
)

@Composable
private fun LiveTvSportsSourcesRows(isTablet: Boolean) {
    val addonsState by AddonRepository.uiState.collectAsStateWithLifecycle()
    val state by LiveTvSportsAddonRepository.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(addonsState.addons) {
        LiveTvSportsAddonRepository.syncCatalogs()
    }
    val horizontalPadding = if (isTablet) 20.dp else 16.dp
    Text(
        text = stringResource(
            if (state.catalogs.isEmpty()) Res.string.live_tv_sports_sources_empty
            else Res.string.live_tv_sports_sources_description,
        ),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = horizontalPadding, vertical = 14.dp),
    )
    state.catalogs.forEach { catalog ->
        SettingsGroupDivider(isTablet = isTablet)
        SettingsSwitchRow(
            title = catalog.catalogName,
            description = catalog.addonName,
            checked = catalog.key in state.enabledKeys,
            isTablet = isTablet,
            onCheckedChange = { enabled -> LiveTvSportsAddonRepository.setEnabled(catalog, enabled) },
        )
    }
}

@Composable
private fun LiveTvEpgOverrideSection(uiState: LiveTvUiState) {
    var channelQuery by rememberSaveable { mutableStateOf("") }
    var gradeQuery by rememberSaveable { mutableStateOf("") }
    var selectedChannelId by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedChannel = uiState.channels.firstOrNull { it.id == selectedChannelId }
    val channelResults = remember(channelQuery, uiState.channels) {
        val query = channelQuery.trim()
        if (query.length < 2) {
            emptyList()
        } else {
            uiState.channels.filter { it.name.contains(query, ignoreCase = true) }.take(20)
        }
    }
    val gradeResults = remember(gradeQuery, uiState.epgChannelOptions) {
        val query = gradeQuery.trim()
        if (query.length < 2) {
            emptyList()
        } else {
            uiState.epgChannelOptions.filter { it.name.contains(query, ignoreCase = true) }.take(20)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(Res.string.live_tv_settings_epg_override_title),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = stringResource(Res.string.live_tv_settings_epg_override_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (uiState.epgOverrides.isEmpty()) {
            Text(
                text = stringResource(Res.string.live_tv_settings_epg_override_none),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            uiState.epgOverrides.entries.forEach { (channelId, epgKey) ->
                val channelName = uiState.channels.firstOrNull { it.id == channelId }?.name ?: channelId
                val gradeName = uiState.epgChannelOptions.firstOrNull { it.epgKey == epgKey }?.name ?: epgKey
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(
                            Res.string.live_tv_settings_epg_override_current,
                            channelName,
                            gradeName,
                        ),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    TextButton(onClick = { LiveTvRepository.setEpgOverride(channelId, null) }) {
                        Text(stringResource(Res.string.live_tv_settings_epg_override_clear))
                    }
                }
            }
        }

        OutlinedTextField(
            value = channelQuery,
            onValueChange = { channelQuery = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(Res.string.live_tv_settings_epg_override_channel_placeholder)) },
            colors = liveTvOutlinedTextFieldColors(),
        )
        channelResults.forEach { channel: LiveTvChannel ->
            TextButton(
                onClick = {
                    selectedChannelId = channel.id
                    channelQuery = channel.name
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = channel.name,
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (selectedChannel != null) {
            Text(
                text = stringResource(
                    Res.string.live_tv_settings_epg_override_selected,
                    selectedChannel.name,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
            )
            OutlinedTextField(
                value = gradeQuery,
                onValueChange = { gradeQuery = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(Res.string.live_tv_settings_epg_override_grade_placeholder)) },
                colors = liveTvOutlinedTextFieldColors(),
            )
            gradeResults.forEach { option ->
                TextButton(
                    onClick = {
                        LiveTvRepository.setEpgOverride(selectedChannel.id, option.epgKey)
                        gradeQuery = ""
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(
                            Res.string.live_tv_settings_epg_override_pick_grade,
                            option.name,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveTvVodSourcesRow(isTablet: Boolean, uiState: LiveTvUiState) {
    val horizontalPadding = if (isTablet) 20.dp else 16.dp
    val verticalPadding = if (isTablet) 16.dp else 14.dp
    var draftType by rememberSaveable { mutableStateOf(LiveTvVodSourceType.M3uUrl) }
    var draftName by rememberSaveable { mutableStateOf("") }
    var draftUrl by rememberSaveable { mutableStateOf("") }
    var draftUser by rememberSaveable { mutableStateOf("") }
    var draftPassword by rememberSaveable { mutableStateOf("") }
    var draftError by rememberSaveable { mutableStateOf<String?>(null) }
    val invalidMessage = stringResource(Res.string.live_tv_vod_settings_invalid)
    val duplicateMessage = stringResource(Res.string.live_tv_vod_settings_duplicate)
    val pickFileFailedMessage = stringResource(Res.string.live_tv_settings_pick_file_failed)
    val vodFilePicker = rememberLiveTvPlaylistFilePicker(
        onPlaylistLoaded = { fileName, content, reference ->
            val added = LiveTvRepository.addVodLocalSource(
                name = draftName.trim().takeIf(String::isNotBlank),
                fileName = fileName,
                reference = reference,
                content = content,
            )
            if (added) {
                draftError = null
                draftName = ""
            } else {
                draftError = if (content.isBlank() || reference.isNullOrBlank()) {
                    invalidMessage
                } else {
                    duplicateMessage
                }
            }
        },
        onError = { message ->
            draftError = message.ifBlank { pickFileFailedMessage }
        },
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(Res.string.live_tv_vod_settings_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (draftType == LiveTvVodSourceType.M3uUrl) {
                Button(onClick = { draftType = LiveTvVodSourceType.M3uUrl }) {
                    Text(stringResource(Res.string.live_tv_vod_settings_type_m3u))
                }
            } else {
                OutlinedButton(onClick = { draftType = LiveTvVodSourceType.M3uUrl }) {
                    Text(stringResource(Res.string.live_tv_vod_settings_type_m3u))
                }
            }
            if (draftType == LiveTvVodSourceType.Xtream) {
                Button(onClick = { draftType = LiveTvVodSourceType.Xtream }) {
                    Text(stringResource(Res.string.live_tv_vod_settings_type_xtream))
                }
            } else {
                OutlinedButton(onClick = { draftType = LiveTvVodSourceType.Xtream }) {
                    Text(stringResource(Res.string.live_tv_vod_settings_type_xtream))
                }
            }
            if (draftType == LiveTvVodSourceType.M3uLocalFile) {
                Button(onClick = { draftType = LiveTvVodSourceType.M3uLocalFile }) {
                    Text(stringResource(Res.string.live_tv_vod_settings_type_m3u_file))
                }
            } else {
                OutlinedButton(onClick = { draftType = LiveTvVodSourceType.M3uLocalFile }) {
                    Text(stringResource(Res.string.live_tv_vod_settings_type_m3u_file))
                }
            }
        }

        OutlinedTextField(
            value = draftName,
            onValueChange = { draftName = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(Res.string.live_tv_settings_playlist_name_placeholder)) },
            colors = liveTvOutlinedTextFieldColors(),
        )
        if (draftType != LiveTvVodSourceType.M3uLocalFile) {
            OutlinedTextField(
                value = draftUrl,
                onValueChange = { draftUrl = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = {
                    Text(
                        stringResource(
                            if (draftType == LiveTvVodSourceType.M3uUrl) {
                                Res.string.live_tv_vod_settings_m3u_url
                            } else {
                                Res.string.live_tv_xtream_server
                            },
                        ),
                    )
                },
                colors = liveTvOutlinedTextFieldColors(),
            )
        }
        if (draftType == LiveTvVodSourceType.Xtream) {
            OutlinedTextField(
                value = draftUser,
                onValueChange = { draftUser = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(Res.string.live_tv_username)) },
                colors = liveTvOutlinedTextFieldColors(),
            )
            OutlinedTextField(
                value = draftPassword,
                onValueChange = { draftPassword = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                label = { Text(stringResource(Res.string.live_tv_password)) },
                colors = liveTvOutlinedTextFieldColors(),
            )
        }

        if (draftType == LiveTvVodSourceType.M3uLocalFile) {
            Button(
                onClick = vodFilePicker::launch,
                enabled = vodFilePicker.canPickFiles,
            ) {
                Text(stringResource(Res.string.live_tv_vod_settings_pick_file))
            }
        }
        if (draftType != LiveTvVodSourceType.M3uLocalFile) Button(
            onClick = {
                val url = draftUrl.trim()
                val validUrl = url.startsWith("http://", ignoreCase = true) ||
                    url.startsWith("https://", ignoreCase = true)
                val validFields = validUrl && when (draftType) {
                    LiveTvVodSourceType.M3uUrl -> true
                    LiveTvVodSourceType.Xtream ->
                        draftUser.isNotBlank() && draftPassword.isNotBlank()
                    // Arquivo local entra pelo seletor, nao por este botao.
                    LiveTvVodSourceType.M3uLocalFile -> false
                }
                if (!validFields) {
                    draftError = invalidMessage
                } else {
                    val added = LiveTvRepository.addVodSource(
                        name = draftName.trim().takeIf(String::isNotBlank),
                        type = draftType,
                        url = url,
                        username = draftUser,
                        password = draftPassword,
                    )
                    if (added) {
                        draftError = null
                        draftName = ""
                        draftUrl = ""
                        draftUser = ""
                        draftPassword = ""
                    } else {
                        draftError = duplicateMessage
                    }
                }
            },
        ) {
            Text(stringResource(Res.string.live_tv_vod_settings_add))
        }

        draftError?.takeIf(String::isNotBlank)?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

        Text(
            text = stringResource(Res.string.live_tv_vod_settings_configured),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Medium,
        )

        if (uiState.vodSources.isEmpty()) {
            Text(
                text = stringResource(Res.string.live_tv_vod_settings_none),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                uiState.vodSources.forEach { source ->
                    LiveTvVodSourceRow(
                        source = source,
                        onEnabledChanged = { isEnabled ->
                            LiveTvRepository.setVodSourceEnabled(source.id, isEnabled)
                        },
                        onRemove = { LiveTvRepository.removeVodSource(source.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveTvVodSourceRow(
    source: LiveTvVodSource,
    onEnabledChanged: (Boolean) -> Unit,
    onRemove: () -> Unit,
) {
    var showDeleteConfirm by rememberSaveable(source.id) { mutableStateOf(false) }
    val typeLabel = stringResource(
        when (source.type) {
            LiveTvVodSourceType.M3uUrl -> Res.string.live_tv_vod_settings_type_m3u
            LiveTvVodSourceType.Xtream -> Res.string.live_tv_vod_settings_type_xtream
            LiveTvVodSourceType.M3uLocalFile -> Res.string.live_tv_vod_settings_type_m3u_file
        },
    )
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = source.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // So tipo + host: a URL pode carregar a credencial.
                // Arquivo local nao mostra a referencia (URI do aparelho).
                Text(
                    text = if (source.type == LiveTvVodSourceType.M3uLocalFile) {
                        typeLabel
                    } else {
                        "$typeLabel · ${liveTvVodSourceHostLabel(source.url)}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(
                checked = source.isEnabled,
                onCheckedChange = onEnabledChanged,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { showDeleteConfirm = true }) {
                Text(stringResource(Res.string.action_remove))
            }
        }
    }

    if (showDeleteConfirm) {
        LiveTvDeleteConfirmDialog(
            title = stringResource(Res.string.live_tv_delete_vod_title),
            message = stringResource(Res.string.live_tv_delete_vod_message, source.name),
            confirmLabel = stringResource(Res.string.live_tv_delete_confirm),
            onConfirm = {
                showDeleteConfirm = false
                onRemove()
            },
            onDismiss = { showDeleteConfirm = false },
        )
    }
}
