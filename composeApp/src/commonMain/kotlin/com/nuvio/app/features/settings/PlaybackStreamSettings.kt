package com.nuvio.app.features.settings

import com.nuvio.app.core.ui.Slider
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.features.streams.SmartStreamPreferencesSheet
import com.nuvio.app.features.streams.SmartStreamSettingsRepository
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.items
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogOption
import com.nuvio.app.core.ui.DialogSurface
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.diagnostics.runDiagnosticsSpeedTest
import com.nuvio.app.features.streams.ConnectionSpeedStore
import com.nuvio.app.features.streams.formatAutoPlayCapMbps
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.usenet.BUILT_IN_USENET_GROUP_NAME
import com.nuvio.app.features.usenet.UsenetRepository
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.player.SOURCE_FALLBACK_MAX_SOURCES_RANGE
import com.nuvio.app.features.player.SOURCE_STARTUP_TIMEOUT_SECONDS_RANGE
import com.nuvio.app.features.player.SOURCE_STARTUP_TIMEOUT_SECONDS_STEP
import com.nuvio.app.features.player.STREAM_AUTO_PLAY_TIMEOUT_VALUES
import com.nuvio.app.features.plugins.PluginsUiState
import com.nuvio.app.features.plugins.PluginRepository
import com.nuvio.app.features.streams.StreamAutoPlayMode
import com.nuvio.app.features.streams.StreamAutoPlayPolicy
import com.nuvio.app.features.streams.effectiveDirectPlayAuto
import com.nuvio.app.features.streams.StreamAutoPlaySource
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import com.nuvio.app.features.player.PlayerSettingsUiState

@Composable
internal fun PlaybackStreamSettings(
    isTablet: Boolean,
    settings: PlayerSettingsUiState,
) {
    var showReuseCacheDurationDialog by remember { mutableStateOf(false) }
    var showAutoPlayModeDialog by remember { mutableStateOf(false) }
    var showSmartStreamPreferences by remember { mutableStateOf(false) }
    val smartStreamSettings by SmartStreamSettingsRepository.state.collectAsStateWithLifecycle()
    val smartAutoPlay = smartStreamSettings.autoPlay
    var showAutoPlaySourceDialog by remember { mutableStateOf(false) }
    var showAutoPlayAddonSelectionDialog by remember { mutableStateOf(false) }
    var showAutoPlayPluginSelectionDialog by remember { mutableStateOf(false) }
    var showAutoPlayRegexDialog by remember { mutableStateOf(false) }
    var showAutoPlayCapDialog by remember { mutableStateOf(false) }
    var showDirectPlayDialog by remember { mutableStateOf(false) }
    var showAutoPlayMinQualityDialog by remember { mutableStateOf(false) }
    var showAutoPlayMaxQualityDialog by remember { mutableStateOf(false) }
    var measuredMbps by remember { mutableStateOf(ConnectionSpeedStore.measuredMbps()) }
    var measuringSpeed by remember { mutableStateOf(false) }
    val settingsScope = rememberCoroutineScope()
    val pluginsEnabled = AppFeaturePolicy.pluginsEnabled
    val addonUiState by AddonRepository.uiState.collectAsStateWithLifecycle()
    val pluginUiState = if (pluginsEnabled) {
        val state by PluginRepository.uiState.collectAsStateWithLifecycle()
        state
    } else {
        PluginsUiState(pluginsEnabled = false)
    }
    val hapticFeedback = LocalHapticFeedback.current
    Column(verticalArrangement = Arrangement.spacedBy(if (isTablet) 18.dp else 12.dp)) {
        SettingsSection(
            title = stringResource(Res.string.settings_playback_section_stream_selection),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                // Play direto (Lote 2, Frente 1), por perfil: reproduzir
                // automaticamente ou escolher fonte na lista. Sem mexer,
                // mostra o que o modo de seleção atual já fazia.
                val directPlayAuto = effectiveDirectPlayAuto(
                    directPlayAuto = smartStreamSettings.directPlayAuto,
                    smartAutoPlay = smartAutoPlay,
                    mode = settings.streamAutoPlayMode,
                    regexConfigured = StreamAutoPlayPolicy.isRegexSelectionConfigured(
                        settings.streamAutoPlayRegex,
                    ),
                )
                SettingsNavigationRow(
                    title = stringResource(Res.string.direct_play_title),
                    description = stringResource(
                        if (directPlayAuto) {
                            Res.string.direct_play_auto
                        } else {
                            Res.string.direct_play_choose_list
                        },
                    ),
                    isTablet = isTablet,
                    onClick = { showDirectPlayDialog = true },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.settings_playback_reuse_last_link),
                    description = stringResource(Res.string.settings_playback_reuse_last_link_description),
                    checked = settings.streamReuseLastLinkEnabled,
                    isTablet = isTablet,
                    onCheckedChange = PlayerSettingsRepository::setStreamReuseLastLinkEnabled,
                )
                if (settings.streamReuseLastLinkEnabled) {
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsNavigationRow(
                        title = stringResource(Res.string.settings_playback_last_link_cache_duration),
                        description = formatReuseCacheDuration(settings.streamReuseLastLinkCacheHours),
                        isTablet = isTablet,
                        onClick = { showReuseCacheDurationDialog = true },
                    )
                }
            }
        }

        SettingsSection(
            title = stringResource(Res.string.smart_streams_settings_section),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsNavigationRow(
                    title = stringResource(Res.string.smart_streams_settings_row),
                    description = stringResource(Res.string.smart_streams_settings_row_description),
                    isTablet = isTablet,
                    onClick = { showSmartStreamPreferences = true },
                )
            }
        }

        SettingsSection(
            title = stringResource(Res.string.settings_playback_section_stream_auto_play),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsNavigationRow(
                    title = stringResource(Res.string.settings_playback_stream_selection_mode),
                    description = if (smartAutoPlay) {
                        stringResource(Res.string.smart_streams_autoplay_mode)
                    } else {
                        stringResource(settings.streamAutoPlayMode.labelRes)
                    },
                    isTablet = isTablet,
                    onClick = { showAutoPlayModeDialog = true },
                )
                if (!smartAutoPlay && settings.streamAutoPlayMode == StreamAutoPlayMode.REGEX_MATCH) {
                    SettingsGroupDivider(isTablet = isTablet)
                    val notSetLabel = stringResource(Res.string.settings_playback_not_set)
                    SettingsNavigationRow(
                        title = stringResource(Res.string.settings_playback_regex_pattern),
                        description = settings.streamAutoPlayRegex.ifBlank { notSetLabel },
                        isTablet = isTablet,
                        onClick = { showAutoPlayRegexDialog = true },
                    )
                }
                // Frente 1: vale pra fonte manual e automatica, junto com a
                // troca de motor (codec tenta motor, fonte morta troca de fonte).
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.settings_playback_fallback_next_source),
                    description = stringResource(
                        Res.string.settings_playback_fallback_next_source_description,
                    ),
                    checked = settings.streamAutoPlayFallbackOnFailure,
                    enabled = !settings.externalPlayerEnabled,
                    isTablet = isTablet,
                    onCheckedChange = PlayerSettingsRepository::setStreamAutoPlayFallbackOnFailure,
                )
                if (settings.streamAutoPlayFallbackOnFailure) {
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSliderRow(
                        title = stringResource(Res.string.settings_playback_fallback_max_sources),
                        value = settings.streamAutoPlayFallbackMaxSources,
                        valueText = { count -> count.toString() },
                        valueRange = SOURCE_FALLBACK_MAX_SOURCES_RANGE,
                        step = 1,
                        isTablet = isTablet,
                        enabled = !settings.externalPlayerEnabled,
                        onValueChange = PlayerSettingsRepository::setStreamAutoPlayFallbackMaxSources,
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSliderRow(
                        title = stringResource(Res.string.settings_playback_fallback_startup_timeout),
                        description = stringResource(
                            Res.string.settings_playback_fallback_startup_timeout_description,
                        ),
                        value = settings.streamAutoPlayFallbackStartupTimeoutSeconds,
                        valueText = { seconds ->
                            if (seconds <= 0) {
                                stringResource(Res.string.settings_playback_fallback_startup_timeout_off)
                            } else {
                                stringResource(Res.string.settings_playback_timeout_seconds, seconds)
                            }
                        },
                        valueRange = SOURCE_STARTUP_TIMEOUT_SECONDS_RANGE,
                        step = SOURCE_STARTUP_TIMEOUT_SECONDS_STEP,
                        isTablet = isTablet,
                        enabled = !settings.externalPlayerEnabled,
                        onValueChange = PlayerSettingsRepository::setStreamAutoPlayFallbackStartupTimeoutSeconds,
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_playback_parallel_resolve),
                        description = stringResource(
                            Res.string.settings_playback_parallel_resolve_description,
                        ),
                        checked = settings.streamAutoPlayParallelResolveEnabled,
                        enabled = !settings.externalPlayerEnabled,
                        isTablet = isTablet,
                        onCheckedChange = PlayerSettingsRepository::setStreamAutoPlayParallelResolveEnabled,
                    )
                }
                SettingsGroupDivider(isTablet = isTablet)
                val timeoutSec = settings.streamAutoPlayTimeoutSeconds
                val timeoutLabel = when (timeoutSec) {
                    0 -> stringResource(Res.string.settings_playback_timeout_instant)
                    Int.MAX_VALUE -> stringResource(Res.string.settings_playback_timeout_unlimited)
                    else -> stringResource(Res.string.settings_playback_timeout_seconds, timeoutSec)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = if (isTablet) 18.dp else 16.dp, vertical = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = stringResource(Res.string.settings_playback_stream_timeout),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = stringResource(Res.string.settings_playback_stream_timeout_description),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        ValueBox(text = timeoutLabel, modifier = Modifier.wrapContentWidth())
                    }
                    val timeoutIndex = STREAM_AUTO_PLAY_TIMEOUT_VALUES.indexOf(timeoutSec)
                        .coerceAtLeast(0)
                    val maxIndex = (STREAM_AUTO_PLAY_TIMEOUT_VALUES.size - 1).toFloat()
                    var sliderValue by remember(timeoutIndex) { mutableFloatStateOf(timeoutIndex.toFloat()) }
                    var lastHapticStep by remember(timeoutIndex) { mutableStateOf(timeoutIndex.toFloat()) }
                    Slider(
                        value = sliderValue,
                        onValueChange = {
                            val snapped = snapToStep(it, 1f)
                            sliderValue = snapped

                            if (snapped != lastHapticStep) {
                                lastHapticStep = snapped
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        },
                        onValueChangeFinished = {
                            val index = sliderValue.toInt().coerceIn(0, STREAM_AUTO_PLAY_TIMEOUT_VALUES.size - 1)
                            PlayerSettingsRepository.setStreamAutoPlayTimeoutSeconds(STREAM_AUTO_PLAY_TIMEOUT_VALUES[index])
                        },
                        valueRange = 0f..maxIndex,
                        steps = calculateSteps(0f, maxIndex, 1f),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.settings_playback_source_scope),
                    description = stringResource(settings.streamAutoPlaySource.labelRes(pluginsEnabled)),
                    isTablet = isTablet,
                    onClick = { showAutoPlaySourceDialog = true },
                )
                if (settings.streamAutoPlaySource != StreamAutoPlaySource.ENABLED_PLUGINS_ONLY) {
                    SettingsGroupDivider(isTablet = isTablet)
                    val addonSubtitle = if (settings.streamAutoPlaySelectedAddons.isEmpty()) {
                        stringResource(Res.string.settings_playback_all_addons)
                    } else {
                        stringResource(
                            Res.string.settings_playback_selected_count,
                            settings.streamAutoPlaySelectedAddons.size,
                        )
                    }
                    SettingsNavigationRow(
                        title = stringResource(Res.string.settings_playback_allowed_addons),
                        description = addonSubtitle,
                        isTablet = isTablet,
                        onClick = { showAutoPlayAddonSelectionDialog = true },
                    )
                }
                if (pluginsEnabled && settings.streamAutoPlaySource != StreamAutoPlaySource.INSTALLED_ADDONS_ONLY) {
                    SettingsGroupDivider(isTablet = isTablet)
                    val pluginSubtitle = if (settings.streamAutoPlaySelectedPlugins.isEmpty()) {
                        stringResource(Res.string.settings_playback_all_plugins)
                    } else {
                        stringResource(
                            Res.string.settings_playback_selected_count,
                            settings.streamAutoPlaySelectedPlugins.size,
                        )
                    }
                    SettingsNavigationRow(
                        title = stringResource(Res.string.settings_playback_allowed_plugins),
                        description = pluginSubtitle,
                        isTablet = isTablet,
                        onClick = { showAutoPlayPluginSelectionDialog = true },
                    )
                }
            }
        }

        // Frente 4: autoplay ciente da conexão + regras simples, por
        // perfil. Padrão tudo desligado = comportamento atual. Regra é
        // preferência na ordenação, nunca esconde fonte nem trava o play.
        SettingsSection(
            title = stringResource(Res.string.autoplay_connection_section),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsNavigationRow(
                    title = stringResource(Res.string.autoplay_connection_max_mbps),
                    description = smartStreamSettings.autoPlayMaxMbps?.let { cap ->
                        stringResource(Res.string.autoplay_connection_mbps_value, cap)
                    } ?: stringResource(Res.string.autoplay_connection_off),
                    isTablet = isTablet,
                    onClick = { showAutoPlayCapDialog = true },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.autoplay_connection_use_measured),
                    description = stringResource(Res.string.autoplay_connection_use_measured_description),
                    checked = smartStreamSettings.autoPlayUseMeasuredSpeed,
                    isTablet = isTablet,
                    onCheckedChange = { checked ->
                        SmartStreamSettingsRepository.update { it.copy(autoPlayUseMeasuredSpeed = checked) }
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                val measureFailedMessage = stringResource(Res.string.autoplay_connection_measure_failed)
                SettingsNavigationRow(
                    title = stringResource(Res.string.autoplay_connection_measure_now),
                    description = when {
                        measuringSpeed -> stringResource(Res.string.autoplay_connection_measure_running)
                        measuredMbps != null -> stringResource(
                            Res.string.autoplay_connection_measure_value,
                            formatAutoPlayCapMbps(measuredMbps ?: 0.0),
                        )
                        else -> stringResource(Res.string.autoplay_connection_measure_none)
                    },
                    enabled = !measuringSpeed,
                    isTablet = isTablet,
                    onClick = {
                        measuringSpeed = true
                        settingsScope.launch {
                            val result = runCatching { runDiagnosticsSpeedTest() }.getOrNull()
                            if (result != null) {
                                ConnectionSpeedStore.recordSpeedTestMbps(result.downloadMbps)
                                measuredMbps = ConnectionSpeedStore.measuredMbps()
                            } else {
                                NuvioToastController.show(measureFailedMessage)
                            }
                            measuringSpeed = false
                        }
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.autoplay_connection_dubbed_only),
                    description = stringResource(Res.string.autoplay_connection_dubbed_only_description),
                    checked = smartStreamSettings.autoPlayDubbedOnly,
                    isTablet = isTablet,
                    onCheckedChange = { checked ->
                        SmartStreamSettingsRepository.update { it.copy(autoPlayDubbedOnly = checked) }
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.autoplay_connection_min_quality),
                    description = autoPlayQualityLabel(smartStreamSettings.autoPlayMinLines),
                    isTablet = isTablet,
                    onClick = { showAutoPlayMinQualityDialog = true },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.autoplay_connection_max_quality),
                    description = autoPlayQualityLabel(smartStreamSettings.autoPlayMaxLines),
                    isTablet = isTablet,
                    onClick = { showAutoPlayMaxQualityDialog = true },
                )
                SettingsGroupDivider(isTablet = isTablet)
                // Addon preferido nao duplica: e a prioridade de addon da
                // Frente 2, editada nas Preferencias Smart Streams.
                SettingsNavigationRow(
                    title = stringResource(Res.string.autoplay_connection_preferred_addon),
                    description = stringResource(
                        Res.string.autoplay_connection_preferred_addon_description,
                    ),
                    isTablet = isTablet,
                    onClick = { showSmartStreamPreferences = true },
                )
                SettingsGroupDivider(isTablet = isTablet)
                // Sondagem precisa (Lote 2, Frente 2), por perfil,
                // desligada por padrão: mede qualidade/bitrate reais das
                // primeiras candidatas antes da escolha automática.
                SettingsSwitchRow(
                    title = stringResource(Res.string.precise_probe_title),
                    description = stringResource(Res.string.precise_probe_description),
                    checked = smartStreamSettings.preciseProbeBeforeAutoPlay,
                    isTablet = isTablet,
                    onCheckedChange = { checked ->
                        SmartStreamSettingsRepository.update {
                            it.copy(preciseProbeBeforeAutoPlay = checked)
                        }
                    },
                )
            }
        }
    }

    if (showDirectPlayDialog) {
        val directPlayAuto = effectiveDirectPlayAuto(
            directPlayAuto = smartStreamSettings.directPlayAuto,
            smartAutoPlay = smartAutoPlay,
            mode = settings.streamAutoPlayMode,
            regexConfigured = StreamAutoPlayPolicy.isRegexSelectionConfigured(
                settings.streamAutoPlayRegex,
            ),
        )
        DialogSurface(
            onDismissRequest = { showDirectPlayDialog = false },
            title = stringResource(Res.string.direct_play_title),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DialogOption(
                    text = stringResource(Res.string.direct_play_auto),
                    description = stringResource(Res.string.direct_play_auto_description),
                    selected = directPlayAuto,
                    onClick = {
                        SmartStreamSettingsRepository.update {
                            it.copy(directPlayAuto = true)
                        }
                        showDirectPlayDialog = false
                    },
                )
                DialogOption(
                    text = stringResource(Res.string.direct_play_choose_list),
                    description = stringResource(Res.string.direct_play_choose_list_description),
                    selected = !directPlayAuto,
                    onClick = {
                        SmartStreamSettingsRepository.update {
                            it.copy(directPlayAuto = false)
                        }
                        showDirectPlayDialog = false
                    },
                )
            }
            DialogButtons {
                DialogButton(
                    text = stringResource(Res.string.action_done),
                    onClick = { showDirectPlayDialog = false },
                )
            }
        }
    }

    if (showReuseCacheDurationDialog) {
        ReuseCacheDurationDialog(
            selectedHours = settings.streamReuseLastLinkCacheHours,
            onDurationSelected = { hours ->
                PlayerSettingsRepository.setStreamReuseLastLinkCacheHours(hours)
                showReuseCacheDurationDialog = false
            },
            onDismiss = { showReuseCacheDurationDialog = false },
        )
    }

    if (showSmartStreamPreferences) {
        SmartStreamPreferencesSheet(onDismiss = { showSmartStreamPreferences = false })
    }

    if (showAutoPlayModeDialog) {
        StreamAutoPlayModeDialog(
            selectedMode = settings.streamAutoPlayMode,
            smartSelected = smartAutoPlay,
            onModeSelected = {
                SmartStreamSettingsRepository.update { current -> current.copy(autoPlay = false) }
                PlayerSettingsRepository.setStreamAutoPlayMode(it)
                showAutoPlayModeDialog = false
            },
            onSmartSelected = {
                SmartStreamSettingsRepository.update { current -> current.copy(autoPlay = true) }
                showAutoPlayModeDialog = false
            },
            onDismiss = { showAutoPlayModeDialog = false },
        )
    }

    if (showAutoPlaySourceDialog) {
        StreamAutoPlaySourceDialog(
            pluginsEnabled = pluginsEnabled,
            selectedSource = settings.streamAutoPlaySource,
            onSourceSelected = {
                PlayerSettingsRepository.setStreamAutoPlaySource(it)
                showAutoPlaySourceDialog = false
            },
            onDismiss = { showAutoPlaySourceDialog = false },
        )
    }

    if (showAutoPlayAddonSelectionDialog) {
        val usenetEnabled = if (UsenetRepository.isSupported) {
            val usenetState by remember {
                UsenetRepository.ensureLoaded()
                UsenetRepository.uiState
            }.collectAsStateWithLifecycle()
            usenetState.sources.enabled
        } else {
            false
        }
        val addonNames = addonUiState.addons
            .enabledAddons()
            .mapNotNull { it.manifest }
            .filter { manifest -> manifest.resources.any { resource -> resource.name == "stream" } }
            .map { it.name }
            // Auto-play counts built-in Usenet among the addons, so it can be allowed like one.
            .plus(listOfNotNull(BUILT_IN_USENET_GROUP_NAME.takeIf { usenetEnabled }))
            .distinct()
            .sorted()
        StreamAutoPlayProviderSelectionDialog(
            title = stringResource(Res.string.settings_playback_allowed_addons),
            allLabel = stringResource(Res.string.settings_playback_all_addons),
            items = addonNames,
            selectedItems = settings.streamAutoPlaySelectedAddons,
            onSelectionSaved = {
                PlayerSettingsRepository.setStreamAutoPlaySelectedAddons(it)
                showAutoPlayAddonSelectionDialog = false
            },
            onDismiss = { showAutoPlayAddonSelectionDialog = false },
        )
    }

    if (pluginsEnabled && showAutoPlayPluginSelectionDialog) {
        val pluginNames = pluginUiState.scrapers
            .filter { it.enabled }
            .map { it.name }
            .distinct()
            .sorted()
        StreamAutoPlayProviderSelectionDialog(
            title = stringResource(Res.string.settings_playback_allowed_plugins),
            allLabel = stringResource(Res.string.settings_playback_all_plugins),
            items = pluginNames,
            selectedItems = settings.streamAutoPlaySelectedPlugins,
            onSelectionSaved = {
                PlayerSettingsRepository.setStreamAutoPlaySelectedPlugins(it)
                showAutoPlayPluginSelectionDialog = false
            },
            onDismiss = { showAutoPlayPluginSelectionDialog = false },
        )
    }

    if (showAutoPlayRegexDialog) {
        StreamAutoPlayRegexDialog(
            initialRegex = settings.streamAutoPlayRegex,
            onSave = {
                PlayerSettingsRepository.setStreamAutoPlayRegex(it)
                showAutoPlayRegexDialog = false
            },
            onDismiss = { showAutoPlayRegexDialog = false },
        )
    }

    if (showAutoPlayCapDialog) {
        val offLabel = stringResource(Res.string.autoplay_connection_off)
        AutoPlayOptionDialog(
            title = stringResource(Res.string.autoplay_connection_max_mbps),
            options = listOf<Pair<Int?, String>>(
                null to offLabel,
                5 to stringResource(Res.string.autoplay_connection_mbps_value, 5),
                10 to stringResource(Res.string.autoplay_connection_mbps_value, 10),
                15 to stringResource(Res.string.autoplay_connection_mbps_value, 15),
                25 to stringResource(Res.string.autoplay_connection_mbps_value, 25),
                40 to stringResource(Res.string.autoplay_connection_mbps_value, 40),
                80 to stringResource(Res.string.autoplay_connection_mbps_value, 80),
            ),
            selected = smartStreamSettings.autoPlayMaxMbps,
            onSelected = { cap ->
                SmartStreamSettingsRepository.update { it.copy(autoPlayMaxMbps = cap) }
                showAutoPlayCapDialog = false
            },
            onDismiss = { showAutoPlayCapDialog = false },
        )
    }

    if (showAutoPlayMinQualityDialog) {
        val anyLabel = stringResource(Res.string.autoplay_connection_any_quality)
        AutoPlayOptionDialog(
            title = stringResource(Res.string.autoplay_connection_min_quality),
            options = listOf<Pair<Int?, String>>(
                null to anyLabel,
                720 to autoPlayQualityLabel(720),
                1080 to autoPlayQualityLabel(1080),
                2160 to autoPlayQualityLabel(2160),
            ),
            selected = smartStreamSettings.autoPlayMinLines,
            onSelected = { lines ->
                SmartStreamSettingsRepository.update { it.copy(autoPlayMinLines = lines) }
                showAutoPlayMinQualityDialog = false
            },
            onDismiss = { showAutoPlayMinQualityDialog = false },
        )
    }

    if (showAutoPlayMaxQualityDialog) {
        val anyLabel = stringResource(Res.string.autoplay_connection_any_quality)
        AutoPlayOptionDialog(
            title = stringResource(Res.string.autoplay_connection_max_quality),
            options = listOf<Pair<Int?, String>>(
                null to anyLabel,
                480 to autoPlayQualityLabel(480),
                720 to autoPlayQualityLabel(720),
                1080 to autoPlayQualityLabel(1080),
            ),
            selected = smartStreamSettings.autoPlayMaxLines,
            onSelected = { lines ->
                SmartStreamSettingsRepository.update { it.copy(autoPlayMaxLines = lines) }
                showAutoPlayMaxQualityDialog = false
            },
            onDismiss = { showAutoPlayMaxQualityDialog = false },
        )
    }

}

@Composable
private fun autoPlayQualityLabel(lines: Int?): String = when (lines) {
    null -> stringResource(Res.string.autoplay_connection_any_quality)
    2160 -> "4K"
    else -> "${lines}p"
}

@Composable
private fun <T> AutoPlayOptionDialog(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelected: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    DialogSurface(
        onDismissRequest = onDismiss,
        title = title,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { (value, label) ->
                DialogOption(
                    text = label,
                    selected = value == selected,
                    onClick = { onSelected(value) },
                )
            }
        }
        DialogButtons {
            DialogButton(
                text = stringResource(Res.string.action_done),
                onClick = onDismiss,
            )
        }
    }
}

@Composable
private fun formatReuseCacheDuration(hours: Int): String = when {
    hours < 24 && hours == 1 -> stringResource(Res.string.settings_playback_duration_hour_one, hours)
    hours < 24 -> stringResource(Res.string.settings_playback_duration_hours, hours)
    hours % 24 == 0 -> {
        val days = hours / 24
        if (days == 1) stringResource(Res.string.settings_playback_duration_day_one, days)
        else stringResource(Res.string.settings_playback_duration_days, days)
    }
    else -> stringResource(Res.string.settings_playback_duration_hours, hours)
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun ReuseCacheDurationDialog(
    selectedHours: Int,
    onDurationSelected: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val options = listOf(1, 2, 3, 6, 12, 24, 48, 72, 168)

    DialogSurface(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.settings_playback_last_link_cache_duration),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { hours ->
                val isSelected = hours == selectedHours
                DialogOption(
                    text = formatReuseCacheDuration(hours),
                    selected = isSelected,
                    onClick = { onDurationSelected(hours) },
                )
            }
        }

        DialogButtons {
            DialogButton(
                text = stringResource(Res.string.action_done),
                onClick = onDismiss,
            )
        }
    }
}

internal fun StreamAutoPlaySource.labelRes(pluginsEnabled: Boolean): StringResource = when (this) {
    StreamAutoPlaySource.ALL_SOURCES ->
        if (pluginsEnabled) Res.string.settings_playback_source_scope_all_sources
        else Res.string.settings_playback_source_scope_all_addons
    StreamAutoPlaySource.INSTALLED_ADDONS_ONLY -> Res.string.settings_playback_source_scope_installed_addons_only
    StreamAutoPlaySource.ENABLED_PLUGINS_ONLY -> Res.string.settings_playback_source_scope_enabled_plugins_only
}

internal val StreamAutoPlayMode.labelRes: StringResource
    get() = when (this) {
        StreamAutoPlayMode.MANUAL -> Res.string.settings_playback_stream_selection_mode_manual
        StreamAutoPlayMode.FIRST_STREAM -> Res.string.settings_playback_stream_selection_mode_first_stream
        StreamAutoPlayMode.REGEX_MATCH -> Res.string.settings_playback_stream_selection_mode_regex
    }
