package com.nuvio.app.features.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.build.AppVersionConfig
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.diagnostics.AudioSupportState
import com.nuvio.app.features.diagnostics.CodecSupportState
import com.nuvio.app.features.diagnostics.DeviceDiagnostics
import com.nuvio.app.features.diagnostics.DiagnosticsReportLabels
import com.nuvio.app.features.diagnostics.DiagnosticsVerdict
import com.nuvio.app.features.diagnostics.NetworkKind
import com.nuvio.app.features.diagnostics.SpeedTestResult
import com.nuvio.app.features.diagnostics.ThermalState
import com.nuvio.app.features.diagnostics.buildDiagnosticsReport
import com.nuvio.app.features.diagnostics.diagnosticsVerdicts
import com.nuvio.app.features.diagnostics.formatMb
import com.nuvio.app.features.diagnostics.formatMbps
import com.nuvio.app.features.diagnostics.readDeviceDiagnostics
import com.nuvio.app.features.diagnostics.runDiagnosticsSpeedTest
import com.nuvio.app.features.streams.ConnectionSpeedStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.diag_audio
import nuvio.composeapp.generated.resources.diag_audio_app
import nuvio.composeapp.generated.resources.diag_audio_device
import nuvio.composeapp.generated.resources.diag_cancel
import nuvio.composeapp.generated.resources.diag_channels
import nuvio.composeapp.generated.resources.diag_connection
import nuvio.composeapp.generated.resources.diag_copy_report
import nuvio.composeapp.generated.resources.diag_copy_report_description
import nuvio.composeapp.generated.resources.diag_free_of
import nuvio.composeapp.generated.resources.diag_hardware
import nuvio.composeapp.generated.resources.diag_hdr_none
import nuvio.composeapp.generated.resources.diag_link
import nuvio.composeapp.generated.resources.diag_memory
import nuvio.composeapp.generated.resources.diag_memory_app
import nuvio.composeapp.generated.resources.diag_network_cellular
import nuvio.composeapp.generated.resources.diag_network_ethernet
import nuvio.composeapp.generated.resources.diag_network_offline
import nuvio.composeapp.generated.resources.diag_network_unknown
import nuvio.composeapp.generated.resources.diag_network_vpn
import nuvio.composeapp.generated.resources.diag_network_wifi
import nuvio.composeapp.generated.resources.diag_no
import nuvio.composeapp.generated.resources.diag_passthrough
import nuvio.composeapp.generated.resources.diag_refresh
import nuvio.composeapp.generated.resources.diag_report_app
import nuvio.composeapp.generated.resources.diag_report_copied
import nuvio.composeapp.generated.resources.diag_report_device
import nuvio.composeapp.generated.resources.diag_report_title
import nuvio.composeapp.generated.resources.diag_screen
import nuvio.composeapp.generated.resources.diag_section_connection
import nuvio.composeapp.generated.resources.diag_section_device
import nuvio.composeapp.generated.resources.diag_section_memory_storage
import nuvio.composeapp.generated.resources.diag_section_report
import nuvio.composeapp.generated.resources.diag_section_verdict
import nuvio.composeapp.generated.resources.diag_section_video_audio
import nuvio.composeapp.generated.resources.diag_signal
import nuvio.composeapp.generated.resources.diag_signal_excellent
import nuvio.composeapp.generated.resources.diag_signal_fair
import nuvio.composeapp.generated.resources.diag_signal_good
import nuvio.composeapp.generated.resources.diag_signal_weak
import nuvio.composeapp.generated.resources.diag_software
import nuvio.composeapp.generated.resources.diag_speed_test
import nuvio.composeapp.generated.resources.diag_speed_test_description
import nuvio.composeapp.generated.resources.diag_speed_test_failed
import nuvio.composeapp.generated.resources.diag_speed_test_run
import nuvio.composeapp.generated.resources.diag_speed_test_running
import nuvio.composeapp.generated.resources.diag_speed_test_warning
import nuvio.composeapp.generated.resources.diag_speed_test_warning_title
import nuvio.composeapp.generated.resources.diag_storage
import nuvio.composeapp.generated.resources.diag_storage_app
import nuvio.composeapp.generated.resources.diag_thermal
import nuvio.composeapp.generated.resources.diag_thermal_hot
import nuvio.composeapp.generated.resources.diag_thermal_normal
import nuvio.composeapp.generated.resources.diag_thermal_warm
import nuvio.composeapp.generated.resources.diag_unknown
import nuvio.composeapp.generated.resources.diag_unsupported
import nuvio.composeapp.generated.resources.diag_up_to
import nuvio.composeapp.generated.resources.diag_verdict_good
import nuvio.composeapp.generated.resources.diag_verdict_good_4k
import nuvio.composeapp.generated.resources.diag_verdict_hevc_not_4k
import nuvio.composeapp.generated.resources.diag_verdict_low_memory
import nuvio.composeapp.generated.resources.diag_verdict_low_storage
import nuvio.composeapp.generated.resources.diag_verdict_mobile_data
import nuvio.composeapp.generated.resources.diag_verdict_no_hevc_hardware
import nuvio.composeapp.generated.resources.diag_verdict_thermal_hot
import nuvio.composeapp.generated.resources.diag_verdict_thermal_warm
import nuvio.composeapp.generated.resources.diag_verdict_wifi_weak
import nuvio.composeapp.generated.resources.diag_video_decoding
import nuvio.composeapp.generated.resources.diag_yes
import org.jetbrains.compose.resources.stringResource

// Aba "Dispositivo e desempenho": veredito em linguagem simples, secoes de
// aparelho/conexao/video-audio/memoria e o relatorio copiavel pro suporte.

internal fun LazyListScope.deviceDiagnosticsSettingsContent(isTablet: Boolean) {
    item {
        DeviceDiagnosticsSection(isTablet = isTablet)
    }
}

@Composable
private fun DeviceDiagnosticsSection(isTablet: Boolean) {
    var diagnostics by remember { mutableStateOf<DeviceDiagnostics?>(null) }
    var speedTest by remember { mutableStateOf<SpeedTestResult?>(null) }
    var speedTestRunning by remember { mutableStateOf(false) }
    var speedTestFailed by remember { mutableStateOf(false) }
    var showSpeedWarning by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val clipboardManager = LocalClipboardManager.current
    val labels = diagnosticsReportLabels()
    val copiedMessage = stringResource(Res.string.diag_report_copied)

    LaunchedEffect(Unit) {
        diagnostics = withContext(Dispatchers.Default) {
            runCatching { readDeviceDiagnostics() }.getOrNull()
        }
    }

    val d = diagnostics
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (d == null) {
            Text(
                text = stringResource(Res.string.diag_speed_test_running),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.nuvio.colors.textMuted,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            return@Column
        }

        SettingsSection(
            title = stringResource(Res.string.diag_section_verdict),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                Column(
                    modifier = Modifier.padding(
                        horizontal = if (isTablet) 20.dp else 16.dp,
                        vertical = 14.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    diagnosticsVerdicts(d).forEach { verdict ->
                        Text(
                            text = verdictText(verdict),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.nuvio.colors.textPrimary,
                        )
                    }
                }
            }
        }

        SettingsSection(
            title = stringResource(Res.string.diag_section_device),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                DiagnosticsRow(
                    title = d.deviceName,
                    value = d.osLabel,
                    isTablet = isTablet,
                )
                if (d.thermal != ThermalState.UNKNOWN) {
                    SettingsGroupDivider(isTablet = isTablet)
                    DiagnosticsRow(
                        title = stringResource(Res.string.diag_thermal),
                        value = when (d.thermal) {
                            ThermalState.NORMAL -> stringResource(Res.string.diag_thermal_normal)
                            ThermalState.WARM -> stringResource(Res.string.diag_thermal_warm)
                            ThermalState.HOT -> stringResource(Res.string.diag_thermal_hot)
                            ThermalState.UNKNOWN -> stringResource(Res.string.diag_unknown)
                        },
                        isTablet = isTablet,
                    )
                }
                if (d.screenWidthPx != null && d.screenHeightPx != null) {
                    SettingsGroupDivider(isTablet = isTablet)
                    val refresh = d.refreshRatesHz.takeIf { it.isNotEmpty() }
                        ?.let { " · ${it.joinToString(", ")} Hz" }.orEmpty()
                    val hdr = if (d.hdrFormats.isEmpty()) {
                        stringResource(Res.string.diag_hdr_none)
                    } else {
                        d.hdrFormats.joinToString(", ") { it.label }
                    }
                    DiagnosticsRow(
                        title = stringResource(Res.string.diag_screen),
                        value = "${d.screenWidthPx}×${d.screenHeightPx}$refresh · $hdr",
                        isTablet = isTablet,
                    )
                }
            }
        }

        SettingsSection(
            title = stringResource(Res.string.diag_section_connection),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                val networkParts = listOfNotNull(
                    networkKindText(d.networkKind),
                    d.networkLinkMbps?.takeIf { it > 0 }
                        ?.let { "${stringResource(Res.string.diag_link)} $it Mb/s" },
                    d.networkSignalDbm?.let { dbm ->
                        "${stringResource(Res.string.diag_signal)} $dbm dBm (${signalQualityText(dbm)})"
                    },
                )
                DiagnosticsRow(
                    title = stringResource(Res.string.diag_connection),
                    value = networkParts.joinToString(" · "),
                    isTablet = isTablet,
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.diag_speed_test),
                    description = when {
                        speedTestRunning -> stringResource(Res.string.diag_speed_test_running)
                        speedTestFailed -> stringResource(Res.string.diag_speed_test_failed)
                        speedTest != null -> {
                            val ping = speedTest?.pingMs?.let { " · ping $it ms" }.orEmpty()
                            "${formatMbps(speedTest?.downloadMbps ?: 0.0)} Mb/s$ping"
                        }
                        else -> stringResource(Res.string.diag_speed_test_description)
                    },
                    enabled = !speedTestRunning,
                    isTablet = isTablet,
                    onClick = { showSpeedWarning = true },
                )
            }
        }

        SettingsSection(
            title = stringResource(Res.string.diag_section_video_audio),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                DiagnosticsSubHeader(
                    text = stringResource(Res.string.diag_video_decoding),
                    isTablet = isTablet,
                )
                d.videoCodecs.forEach { support ->
                    SettingsGroupDivider(isTablet = isTablet)
                    val ceiling = support.maxLines?.let { lines ->
                        val fps = support.maxFps?.let { " · $it fps" }.orEmpty()
                        "${stringResource(Res.string.diag_up_to)} ${lines}p$fps"
                    }
                    DiagnosticsRow(
                        title = support.codec.label,
                        value = ceiling,
                        badge = when (support.state) {
                            CodecSupportState.HARDWARE ->
                                stringResource(Res.string.diag_hardware) to DiagGreen
                            CodecSupportState.SOFTWARE ->
                                stringResource(Res.string.diag_software) to DiagAmber
                            CodecSupportState.UNSUPPORTED ->
                                stringResource(Res.string.diag_unsupported) to DiagRed
                            CodecSupportState.UNKNOWN ->
                                stringResource(Res.string.diag_unknown) to DiagGray
                        },
                        isTablet = isTablet,
                    )
                }
                if (d.audioCodecs.isNotEmpty()) {
                    SettingsGroupDivider(isTablet = isTablet)
                    DiagnosticsSubHeader(
                        text = stringResource(Res.string.diag_audio),
                        isTablet = isTablet,
                    )
                    d.audioCodecs.forEach { support ->
                        SettingsGroupDivider(isTablet = isTablet)
                        DiagnosticsRow(
                            title = support.codec.label,
                            value = null,
                            badge = when (support.state) {
                                AudioSupportState.DEVICE ->
                                    stringResource(Res.string.diag_audio_device) to DiagBlue
                                AudioSupportState.APP ->
                                    stringResource(Res.string.diag_audio_app) to DiagBlue
                                AudioSupportState.UNSUPPORTED ->
                                    stringResource(Res.string.diag_unsupported) to DiagRed
                                AudioSupportState.UNKNOWN ->
                                    stringResource(Res.string.diag_unknown) to DiagGray
                            },
                            isTablet = isTablet,
                        )
                    }
                }
                d.audioPassthrough?.let { passthrough ->
                    SettingsGroupDivider(isTablet = isTablet)
                    val channels = d.audioOutputChannels
                        ?.let { " · $it ${stringResource(Res.string.diag_channels)}" }.orEmpty()
                    DiagnosticsRow(
                        title = stringResource(Res.string.diag_passthrough),
                        value = (if (passthrough) {
                            stringResource(Res.string.diag_yes)
                        } else {
                            stringResource(Res.string.diag_no)
                        }) + channels,
                        isTablet = isTablet,
                    )
                }
            }
        }

        SettingsSection(
            title = stringResource(Res.string.diag_section_memory_storage),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                var firstRow = true
                if (d.ramTotalMb != null) {
                    val parts = listOfNotNull(
                        d.ramAppMb?.let {
                            "${stringResource(Res.string.diag_memory_app)} ${formatMb(it)}"
                        },
                        d.ramFreeMb?.let {
                            "${formatMb(it)} ${stringResource(Res.string.diag_free_of)} " +
                                formatMb(d.ramTotalMb)
                        },
                    )
                    DiagnosticsRow(
                        title = stringResource(Res.string.diag_memory),
                        value = parts.joinToString(" · "),
                        isTablet = isTablet,
                    )
                    firstRow = false
                }
                if (d.storageTotalMb != null) {
                    if (!firstRow) SettingsGroupDivider(isTablet = isTablet)
                    val parts = listOfNotNull(
                        d.storageAppMb?.let { app ->
                            val cache = d.storageCacheMb
                                ?.let { " (${formatMb(it)} cache)" }.orEmpty()
                            "${stringResource(Res.string.diag_storage_app)} ${formatMb(app)}$cache"
                        },
                        d.storageFreeMb?.let {
                            "${formatMb(it)} ${stringResource(Res.string.diag_free_of)} " +
                                formatMb(d.storageTotalMb)
                        },
                    )
                    DiagnosticsRow(
                        title = stringResource(Res.string.diag_storage),
                        value = parts.joinToString(" · "),
                        isTablet = isTablet,
                    )
                }
            }
        }

        SettingsSection(
            title = stringResource(Res.string.diag_section_report),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsNavigationRow(
                    title = stringResource(Res.string.diag_copy_report),
                    description = stringResource(Res.string.diag_copy_report_description),
                    isTablet = isTablet,
                    onClick = {
                        val report = buildDiagnosticsReport(
                            d = d,
                            appVersionLabel = appVersionLabel(),
                            labels = labels,
                            speedTest = speedTest,
                        )
                        clipboardManager.setText(AnnotatedString(report))
                        NuvioToastController.show(copiedMessage)
                    },
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
    }

    if (showSpeedWarning) {
        AlertDialog(
            onDismissRequest = { showSpeedWarning = false },
            title = { Text(stringResource(Res.string.diag_speed_test_warning_title)) },
            text = { Text(stringResource(Res.string.diag_speed_test_warning)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showSpeedWarning = false
                        speedTestRunning = true
                        speedTestFailed = false
                        scope.launch {
                            val result = runCatching { runDiagnosticsSpeedTest() }.getOrNull()
                            // Frente 4: medição real alimenta o teto do
                            // autoplay ciente da conexão (validade curta).
                            result?.let { ConnectionSpeedStore.recordSpeedTestMbps(it.downloadMbps) }
                            speedTest = result
                            speedTestFailed = result == null
                            speedTestRunning = false
                        }
                    },
                ) {
                    Text(stringResource(Res.string.diag_speed_test_run))
                }
            },
            dismissButton = {
                TextButton(onClick = { showSpeedWarning = false }) {
                    Text(stringResource(Res.string.diag_cancel))
                }
            },
        )
    }
}

internal fun appVersionLabel(): String =
    "Nuvio Advanced ${AppVersionConfig.VERSION_NAME} (${AppVersionConfig.VERSION_CODE})"

/** Relatorio pronto pra copiar, p/ tela de erro do player tambem. */
@Composable
internal fun rememberDiagnosticsReportText(): String? {
    val labels = diagnosticsReportLabels()
    var report by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(labels) {
        report = withContext(Dispatchers.Default) {
            runCatching {
                buildDiagnosticsReport(
                    d = readDeviceDiagnostics(),
                    appVersionLabel = appVersionLabel(),
                    labels = labels,
                )
            }.getOrNull()
        }
    }
    return report
}

@Composable
internal fun diagnosticsReportLabels(): DiagnosticsReportLabels = DiagnosticsReportLabels(
    title = stringResource(Res.string.diag_report_title),
    app = stringResource(Res.string.diag_report_app),
    device = stringResource(Res.string.diag_report_device),
    thermal = stringResource(Res.string.diag_thermal),
    thermalNormal = stringResource(Res.string.diag_thermal_normal),
    thermalWarm = stringResource(Res.string.diag_thermal_warm),
    thermalHot = stringResource(Res.string.diag_thermal_hot),
    memory = stringResource(Res.string.diag_memory),
    memoryApp = stringResource(Res.string.diag_memory_app),
    freeOf = stringResource(Res.string.diag_free_of),
    storage = stringResource(Res.string.diag_storage),
    storageAppCache = stringResource(Res.string.diag_storage_app),
    connection = stringResource(Res.string.diag_connection),
    networkWifi = stringResource(Res.string.diag_network_wifi),
    networkCellular = stringResource(Res.string.diag_network_cellular),
    networkEthernet = stringResource(Res.string.diag_network_ethernet),
    networkVpn = stringResource(Res.string.diag_network_vpn),
    networkOffline = stringResource(Res.string.diag_network_offline),
    networkUnknown = stringResource(Res.string.diag_network_unknown),
    link = stringResource(Res.string.diag_link),
    signal = stringResource(Res.string.diag_signal),
    speedTest = stringResource(Res.string.diag_speed_test),
    screen = stringResource(Res.string.diag_screen),
    refresh = stringResource(Res.string.diag_refresh),
    hdrNone = stringResource(Res.string.diag_hdr_none),
    videoDecoding = stringResource(Res.string.diag_video_decoding),
    hardware = stringResource(Res.string.diag_hardware),
    software = stringResource(Res.string.diag_software),
    unsupported = stringResource(Res.string.diag_unsupported),
    unknown = stringResource(Res.string.diag_unknown),
    upTo = stringResource(Res.string.diag_up_to),
    audio = stringResource(Res.string.diag_audio),
    audioDevice = stringResource(Res.string.diag_audio_device),
    audioApp = stringResource(Res.string.diag_audio_app),
    passthrough = stringResource(Res.string.diag_passthrough),
    yes = stringResource(Res.string.diag_yes),
    no = stringResource(Res.string.diag_no),
    channels = stringResource(Res.string.diag_channels),
)

@Composable
private fun verdictText(verdict: DiagnosticsVerdict): String = stringResource(
    when (verdict) {
        DiagnosticsVerdict.THERMAL_HOT -> Res.string.diag_verdict_thermal_hot
        DiagnosticsVerdict.THERMAL_WARM -> Res.string.diag_verdict_thermal_warm
        DiagnosticsVerdict.WIFI_WEAK -> Res.string.diag_verdict_wifi_weak
        DiagnosticsVerdict.MOBILE_DATA -> Res.string.diag_verdict_mobile_data
        DiagnosticsVerdict.NO_HEVC_HARDWARE -> Res.string.diag_verdict_no_hevc_hardware
        DiagnosticsVerdict.HEVC_NOT_4K -> Res.string.diag_verdict_hevc_not_4k
        DiagnosticsVerdict.LOW_STORAGE -> Res.string.diag_verdict_low_storage
        DiagnosticsVerdict.LOW_MEMORY -> Res.string.diag_verdict_low_memory
        DiagnosticsVerdict.GOOD_4K -> Res.string.diag_verdict_good_4k
        DiagnosticsVerdict.GOOD -> Res.string.diag_verdict_good
    },
)

@Composable
private fun networkKindText(kind: NetworkKind): String = stringResource(
    when (kind) {
        NetworkKind.WIFI -> Res.string.diag_network_wifi
        NetworkKind.CELLULAR -> Res.string.diag_network_cellular
        NetworkKind.ETHERNET -> Res.string.diag_network_ethernet
        NetworkKind.VPN -> Res.string.diag_network_vpn
        NetworkKind.OFFLINE -> Res.string.diag_network_offline
        NetworkKind.UNKNOWN -> Res.string.diag_network_unknown
    },
)

@Composable
private fun signalQualityText(dbm: Int): String = stringResource(
    when {
        dbm >= -50 -> Res.string.diag_signal_excellent
        dbm >= -60 -> Res.string.diag_signal_good
        dbm >= -70 -> Res.string.diag_signal_fair
        else -> Res.string.diag_signal_weak
    },
)

@Composable
private fun DiagnosticsSubHeader(text: String, isTablet: Boolean) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.nuvio.colors.textMuted,
        modifier = Modifier.padding(
            horizontal = if (isTablet) 20.dp else 16.dp,
            vertical = 12.dp,
        ),
    )
}

@Composable
private fun DiagnosticsRow(
    title: String,
    value: String?,
    isTablet: Boolean,
    badge: Pair<String, Color>? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = if (isTablet) 20.dp else 16.dp,
                vertical = 12.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.nuvio.colors.textPrimary,
            )
            if (!value.isNullOrBlank()) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.nuvio.colors.textMuted,
                )
            }
        }
        if (badge != null) {
            Spacer(modifier = Modifier.width(12.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(badge.second.copy(alpha = 0.16f))
                    .border(1.dp, badge.second.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    text = badge.first,
                    color = badge.second,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

private val DiagGreen = Color(0xFF4ADE80)
private val DiagAmber = Color(0xFFFBBF24)
private val DiagRed = Color(0xFFF87171)
private val DiagBlue = Color(0xFF93C5FD)
private val DiagGray = Color(0xFFD1D5DB)
