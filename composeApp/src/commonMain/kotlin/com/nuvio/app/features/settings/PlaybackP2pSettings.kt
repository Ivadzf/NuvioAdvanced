package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.deeplink.handleDirectMagnetInput
import com.nuvio.app.features.p2p.P2pConsentDialog
import com.nuvio.app.features.p2p.activeTorrServerUrl
import com.nuvio.app.features.p2p.parseDirectMagnet
import com.nuvio.app.features.p2p.P2pCacheClearResult
import com.nuvio.app.features.p2p.P2pCacheSize
import com.nuvio.app.features.p2p.P2pSettingsRepository
import com.nuvio.app.features.p2p.P2pStreamingEngine
import com.nuvio.app.features.p2p.P2pStreamingState
import com.nuvio.app.features.p2p.P2pTorrentProfile
import com.nuvio.app.features.p2p.TorrServerClient
import com.nuvio.app.features.p2p.TorrServerError
import com.nuvio.app.features.p2p.TorrServerException
import com.nuvio.app.features.p2p.normalizeTorrServerUrl
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun PlaybackP2pSettings(
    isTablet: Boolean,
) {
    var showP2pConsentDialog by remember { mutableStateOf(false) }
    var showP2pProfileDialog by remember { mutableStateOf(false) }
    var showP2pCacheSizeDialog by remember { mutableStateOf(false) }
    val p2pSettings by remember {
        P2pSettingsRepository.ensureLoaded()
        P2pSettingsRepository.uiState
    }.collectAsStateWithLifecycle()
    val p2pCacheState by P2pStreamingEngine.cacheState.collectAsStateWithLifecycle()
    val p2pStreamingState by P2pStreamingEngine.state.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()
    var p2pCacheClearResult by remember { mutableStateOf<P2pCacheClearResult?>(null) }
    var p2pCacheClearFailed by remember { mutableStateOf(false) }
    var torrServerDraft by remember(p2pSettings.torrServerUrl) {
        mutableStateOf(p2pSettings.torrServerUrl)
    }
    var torrServerTestState by remember { mutableStateOf<TorrServerTestState>(TorrServerTestState.Idle) }
    var magnetDraft by remember { mutableStateOf("") }
    var magnetInvalid by remember { mutableStateOf(false) }
    // Magnet colado com o P2P desligado: espera o consentimento p/ tocar.
    var pendingMagnetInput by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(if (isTablet) 18.dp else 12.dp)) {
        SettingsSection(
            title = stringResource(Res.string.settings_playback_section_p2p),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsSwitchRow(
                    title = stringResource(Res.string.settings_p2p_title),
                    description = stringResource(Res.string.settings_p2p_subtitle),
                    checked = p2pSettings.p2pEnabled,
                    isTablet = isTablet,
                    onCheckedChange = { enabled ->
                        if (enabled && !p2pSettings.p2pEnabled) {
                            showP2pConsentDialog = true
                        } else {
                            P2pSettingsRepository.setP2pEnabled(enabled)
                        }
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.settings_p2p_hide_stats_title),
                    description = stringResource(Res.string.settings_p2p_hide_stats_subtitle),
                    checked = p2pSettings.hideTorrentStats,
                    isTablet = isTablet,
                    onCheckedChange = P2pSettingsRepository::setHideTorrentStats,
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.settings_p2p_profile_title),
                    description = p2pProfileLabel(p2pSettings.torrentProfile),
                    isTablet = isTablet,
                    onClick = { showP2pProfileDialog = true },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.settings_p2p_cache_size_title),
                    description = p2pCacheSizeLabel(p2pSettings.cacheSize),
                    isTablet = isTablet,
                    onClick = { showP2pCacheSizeDialog = true },
                )
                SettingsGroupDivider(isTablet = isTablet)
                val cacheClearAvailable = p2pStreamingState !is P2pStreamingState.Connecting &&
                    p2pStreamingState !is P2pStreamingState.Streaming &&
                    !p2pCacheState.isClearing
                SettingsNavigationRow(
                    title = stringResource(Res.string.settings_p2p_clear_cache_title),
                    description = when {
                        p2pCacheState.isClearing ->
                            stringResource(Res.string.settings_p2p_clear_cache_clearing)
                        !cacheClearAvailable ->
                            stringResource(Res.string.settings_p2p_clear_cache_playback_active)
                        p2pCacheClearFailed ->
                            stringResource(Res.string.settings_p2p_clear_cache_failed)
                        p2pCacheClearResult != null -> stringResource(
                            Res.string.settings_p2p_clear_cache_done,
                            formatP2pCacheBytes(p2pCacheClearResult!!.reclaimedBytes),
                        )
                        !p2pCacheState.hasMeasurement ->
                            stringResource(Res.string.settings_p2p_clear_cache_usage_pending)
                        else -> stringResource(
                            Res.string.settings_p2p_clear_cache_usage,
                            formatP2pCacheBytes(p2pCacheState.usedBytes),
                        )
                    },
                    enabled = cacheClearAvailable,
                    isTablet = isTablet,
                    onClick = {
                        p2pCacheClearResult = null
                        p2pCacheClearFailed = false
                        coroutineScope.launch {
                            runCatching { P2pStreamingEngine.clearCache() }
                                .onSuccess { p2pCacheClearResult = it }
                                .onFailure { p2pCacheClearFailed = true }
                        }
                    },
                )
            }
        }

        SettingsSection(
            title = stringResource(Res.string.settings_magnet_direct_section),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = if (isTablet) 20.dp else 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = magnetDraft,
                        onValueChange = { value ->
                            magnetDraft = value
                            magnetInvalid = false
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = false,
                        maxLines = 3,
                        label = {
                            Text(stringResource(Res.string.settings_magnet_direct_title))
                        },
                        placeholder = {
                            Text(stringResource(Res.string.settings_magnet_direct_label))
                        },
                        supportingText = {
                            Text(
                                stringResource(
                                    if (magnetInvalid) {
                                        Res.string.settings_magnet_direct_invalid
                                    } else {
                                        Res.string.settings_magnet_direct_hint
                                    },
                                ),
                            )
                        },
                        isError = magnetInvalid,
                    )
                }
                SettingsGroupDivider(isTablet = isTablet)
                SettingsClickableRow(
                    title = stringResource(Res.string.settings_magnet_direct_play),
                    isTablet = isTablet,
                    onClick = {
                        val input = magnetDraft.trim()
                        if (parseDirectMagnet(input) == null) {
                            magnetInvalid = true
                        } else if (!p2pSettings.p2pEnabled &&
                            activeTorrServerUrl(p2pSettings) == null
                        ) {
                            pendingMagnetInput = input
                            showP2pConsentDialog = true
                        } else {
                            magnetInvalid = !handleDirectMagnetInput(input)
                        }
                    },
                )
            }
        }

        SettingsSection(
            title = stringResource(Res.string.settings_torrserver_section),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsSwitchRow(
                    title = stringResource(Res.string.settings_torrserver_title),
                    description = stringResource(Res.string.settings_torrserver_subtitle),
                    checked = p2pSettings.torrServerEnabled,
                    isTablet = isTablet,
                    onCheckedChange = P2pSettingsRepository::setTorrServerEnabled,
                )
                SettingsGroupDivider(isTablet = isTablet)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = if (isTablet) 20.dp else 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = torrServerDraft,
                        onValueChange = { value ->
                            torrServerDraft = value
                            torrServerTestState = TorrServerTestState.Idle
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(stringResource(Res.string.settings_torrserver_url_label)) },
                        placeholder = { Text("http://192.168.0.10:8090") },
                        supportingText = {
                            Text(stringResource(Res.string.settings_torrserver_url_hint))
                        },
                    )
                }
                SettingsGroupDivider(isTablet = isTablet)
                SettingsClickableRow(
                    title = stringResource(Res.string.settings_torrserver_save),
                    isTablet = isTablet,
                    onClick = {
                        val normalized = normalizeTorrServerUrl(torrServerDraft)
                        if (torrServerDraft.isBlank()) {
                            P2pSettingsRepository.setTorrServerUrl("")
                            torrServerTestState = TorrServerTestState.Saved
                        } else if (normalized == null) {
                            torrServerTestState = TorrServerTestState.Failed(
                                TorrServerError.INVALID_URL,
                                null,
                            )
                        } else {
                            P2pSettingsRepository.setTorrServerUrl(normalized)
                            torrServerDraft = normalized
                            torrServerTestState = TorrServerTestState.Saved
                        }
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.settings_torrserver_test),
                    description = torrServerTestDescription(torrServerTestState),
                    enabled = torrServerTestState !is TorrServerTestState.Testing,
                    isTablet = isTablet,
                    onClick = {
                        val normalized = normalizeTorrServerUrl(torrServerDraft)
                        if (normalized == null) {
                            torrServerTestState = TorrServerTestState.Failed(
                                TorrServerError.INVALID_URL,
                                null,
                            )
                        } else {
                            P2pSettingsRepository.setTorrServerUrl(normalized)
                            torrServerDraft = normalized
                            torrServerTestState = TorrServerTestState.Testing
                            coroutineScope.launch {
                                torrServerTestState = try {
                                    TorrServerTestState.Ok(
                                        TorrServerClient.testConnection(normalized),
                                    )
                                } catch (error: TorrServerException) {
                                    TorrServerTestState.Failed(error.error, error.httpCode)
                                } catch (_: Exception) {
                                    TorrServerTestState.Failed(
                                        TorrServerError.UNREACHABLE,
                                        null,
                                    )
                                }
                            }
                        }
                    },
                )
            }
        }
    }

    if (showP2pProfileDialog) {
        SettingsChoiceDialog(
            title = stringResource(Res.string.settings_p2p_profile_title),
            options = P2pTorrentProfile.entries,
            selected = p2pSettings.torrentProfile,
            label = { p2pProfileLabel(it) },
            description = { profile ->
                when (profile) {
                    P2pTorrentProfile.SOFT ->
                        stringResource(Res.string.settings_p2p_profile_soft_description)
                    P2pTorrentProfile.BALANCED ->
                        stringResource(Res.string.settings_p2p_profile_balanced_description)
                    P2pTorrentProfile.FAST ->
                        stringResource(Res.string.settings_p2p_profile_fast_description)
                }
            },
            onSelect = { profile ->
                P2pSettingsRepository.setTorrentProfile(profile)
                showP2pProfileDialog = false
            },
            onDismiss = { showP2pProfileDialog = false },
        )
    }

    if (showP2pCacheSizeDialog) {
        SettingsChoiceDialog(
            title = stringResource(Res.string.settings_p2p_cache_size_title),
            options = P2pCacheSize.entries,
            selected = p2pSettings.cacheSize,
            label = { p2pCacheSizeLabel(it) },
            description = { p2pCacheSizeDescription(it) },
            onSelect = { size ->
                P2pSettingsRepository.setCacheSize(size)
                p2pCacheClearResult = null
                showP2pCacheSizeDialog = false
            },
            onDismiss = { showP2pCacheSizeDialog = false },
        )
    }

    if (showP2pConsentDialog) {
        P2pConsentDialog(
            onEnableP2p = {
                P2pSettingsRepository.setP2pEnabled(true)
                showP2pConsentDialog = false
                pendingMagnetInput?.let { input ->
                    pendingMagnetInput = null
                    handleDirectMagnetInput(input)
                }
            },
            onDismiss = {
                showP2pConsentDialog = false
                pendingMagnetInput = null
            },
        )
    }
}

@Composable
private fun p2pProfileLabel(profile: P2pTorrentProfile): String = when (profile) {
    P2pTorrentProfile.SOFT -> stringResource(Res.string.settings_p2p_profile_soft)
    P2pTorrentProfile.BALANCED -> stringResource(Res.string.settings_p2p_profile_balanced)
    P2pTorrentProfile.FAST -> stringResource(Res.string.settings_p2p_profile_fast)
}

@Composable
private fun p2pCacheSizeLabel(size: P2pCacheSize): String = when (size) {
    P2pCacheSize.MEMORY_ONLY -> stringResource(Res.string.settings_p2p_cache_memory_only)
    P2pCacheSize.NONE -> stringResource(Res.string.settings_p2p_cache_none)
    P2pCacheSize.GB_2 -> stringResource(Res.string.settings_p2p_cache_2_gb)
    P2pCacheSize.GB_5 -> stringResource(Res.string.settings_p2p_cache_5_gb)
    P2pCacheSize.GB_10 -> stringResource(Res.string.settings_p2p_cache_10_gb)
}

@Composable
private fun p2pCacheSizeDescription(size: P2pCacheSize): String? = when (size) {
    P2pCacheSize.MEMORY_ONLY -> stringResource(Res.string.settings_p2p_cache_memory_only_description)
    else -> null
}

private fun formatP2pCacheBytes(bytes: Long): String {
    val gibibyte = 1024.0 * 1024.0 * 1024.0
    val mebibyte = 1024.0 * 1024.0
    return if (bytes >= gibibyte) {
        "${kotlin.math.round(bytes / gibibyte * 10.0) / 10.0} GB"
    } else {
        "${kotlin.math.round(bytes / mebibyte * 10.0) / 10.0} MB"
    }
}

private sealed interface TorrServerTestState {
    data object Idle : TorrServerTestState
    data object Testing : TorrServerTestState
    data object Saved : TorrServerTestState
    data class Ok(val version: String) : TorrServerTestState
    data class Failed(val error: TorrServerError, val httpCode: Int?) : TorrServerTestState
}

@Composable
private fun torrServerTestDescription(state: TorrServerTestState): String = when (state) {
    TorrServerTestState.Idle -> stringResource(Res.string.settings_torrserver_test_hint)
    TorrServerTestState.Testing -> stringResource(Res.string.settings_torrserver_testing)
    TorrServerTestState.Saved -> stringResource(Res.string.settings_torrserver_saved)
    is TorrServerTestState.Ok -> if (state.version.isBlank()) {
        stringResource(Res.string.settings_torrserver_test_ok_no_version)
    } else {
        stringResource(Res.string.settings_torrserver_test_ok, state.version)
    }
    is TorrServerTestState.Failed -> stringResource(
        Res.string.settings_torrserver_test_failed,
        when (state.error) {
            TorrServerError.INVALID_URL -> stringResource(Res.string.torrserver_error_invalid_url)
            TorrServerError.UNREACHABLE -> stringResource(Res.string.torrserver_error_unreachable)
            TorrServerError.AUTH_REQUIRED -> stringResource(Res.string.torrserver_error_auth)
            TorrServerError.HTTP_ERROR ->
                stringResource(Res.string.torrserver_error_http, state.httpCode ?: 0)
            TorrServerError.BAD_RESPONSE ->
                stringResource(Res.string.torrserver_error_bad_response)
            TorrServerError.METADATA_TIMEOUT ->
                stringResource(Res.string.torrserver_error_metadata)
            TorrServerError.NO_VIDEO_FILE -> stringResource(Res.string.torrserver_error_no_file)
        },
    )
}
