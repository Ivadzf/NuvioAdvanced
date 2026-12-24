package com.nuvio.app.features.diagnostics

// Diagnostico do aparelho (aba "Dispositivo e desempenho" + relatorio
// copiavel), ideia adaptada do ARVIO (ProdigyV21/ARVIO, Apache-2.0):
// mostrar em linguagem simples o que o aparelho aguenta e dar um relatorio
// pronto pra colar no suporte. O modelo nao tem campo de IP, playlist,
// token, URL nem conta — o relatorio nao consegue vazar o que nao existe.

internal enum class ThermalState { NORMAL, WARM, HOT, UNKNOWN }

internal enum class NetworkKind { WIFI, CELLULAR, ETHERNET, VPN, OFFLINE, UNKNOWN }

internal enum class CodecSupportState { HARDWARE, SOFTWARE, UNSUPPORTED, UNKNOWN }

internal enum class DiagVideoCodec(val label: String) {
    H264("H.264 (AVC)"),
    HEVC("HEVC (H.265)"),
    HEVC10("HEVC 10-bit"),
    AV1("AV1"),
    AV1_10("AV1 10-bit"),
    VP9("VP9"),
    VP9_10("VP9 10-bit"),
    MPEG2("MPEG-2"),
    VC1("VC-1"),
    DOLBY_VISION("Dolby Vision"),
}

internal data class VideoCodecSupport(
    val codec: DiagVideoCodec,
    val state: CodecSupportState,
    val maxWidth: Int? = null,
    val maxHeight: Int? = null,
    val maxFps: Int? = null,
) {
    /** Teto de linhas provado pelo decoder; null = nao medido. */
    val maxLines: Int?
        get() = maxHeight
}

internal enum class DiagAudioCodec(val label: String) {
    AAC("AAC"),
    AC3("Dolby Digital"),
    EAC3("Dolby Digital Plus"),
    TRUEHD("Dolby TrueHD / Atmos"),
    DTS("DTS"),
    DTS_HD("DTS-HD MA / DTS:X"),
    FLAC("FLAC"),
    OPUS("Opus"),
}

internal enum class AudioSupportState { DEVICE, APP, UNSUPPORTED, UNKNOWN }

internal data class AudioCodecSupport(
    val codec: DiagAudioCodec,
    val state: AudioSupportState,
)

internal enum class DiagHdr(val label: String) {
    HDR10("HDR10"),
    HDR10_PLUS("HDR10+"),
    DOLBY_VISION("Dolby Vision"),
    HLG("HLG"),
}

internal data class DeviceDiagnostics(
    val deviceName: String,
    val osLabel: String,
    val thermal: ThermalState = ThermalState.UNKNOWN,
    val ramAppMb: Long? = null,
    val ramFreeMb: Long? = null,
    val ramTotalMb: Long? = null,
    val storageAppMb: Long? = null,
    val storageCacheMb: Long? = null,
    val storageFreeMb: Long? = null,
    val storageTotalMb: Long? = null,
    val networkKind: NetworkKind = NetworkKind.UNKNOWN,
    val networkLinkMbps: Int? = null,
    val networkSignalDbm: Int? = null,
    val networkMetered: Boolean? = null,
    val screenWidthPx: Int? = null,
    val screenHeightPx: Int? = null,
    val refreshRatesHz: List<Int> = emptyList(),
    val hdrFormats: Set<DiagHdr> = emptySet(),
    val videoCodecs: List<VideoCodecSupport> = emptyList(),
    val audioCodecs: List<AudioCodecSupport> = emptyList(),
    val audioPassthrough: Boolean? = null,
    val audioOutputChannels: Int? = null,
) {
    fun videoCodec(codec: DiagVideoCodec): VideoCodecSupport? =
        videoCodecs.firstOrNull { it.codec == codec }
}

internal expect fun readDeviceDiagnostics(): DeviceDiagnostics

/** So os codecs de video (barato, com cache no chamador): alimenta o selo
 *  de compatibilidade no card da fonte. */
internal expect fun readVideoCodecSupport(): List<VideoCodecSupport>

internal data class SpeedTestResult(
    val downloadMbps: Double,
    val pingMs: Int?,
)

/** Download + ping (sem upload). Null = nao suportado/falhou. */
internal expect suspend fun runDiagnosticsSpeedTest(): SpeedTestResult?

internal enum class DiagnosticsVerdict {
    THERMAL_HOT,
    THERMAL_WARM,
    WIFI_WEAK,
    MOBILE_DATA,
    NO_HEVC_HARDWARE,
    HEVC_NOT_4K,
    LOW_STORAGE,
    LOW_MEMORY,
    GOOD_4K,
    GOOD,
}

/** Veredito curto em regras simples; no maximo 3, o mais importante primeiro. */
internal fun diagnosticsVerdicts(d: DeviceDiagnostics): List<DiagnosticsVerdict> {
    val verdicts = mutableListOf<DiagnosticsVerdict>()
    when (d.thermal) {
        ThermalState.HOT -> verdicts += DiagnosticsVerdict.THERMAL_HOT
        ThermalState.WARM -> verdicts += DiagnosticsVerdict.THERMAL_WARM
        else -> Unit
    }
    val link = d.networkLinkMbps
    if (d.networkKind == NetworkKind.WIFI && link != null && link in 1 until 50) {
        verdicts += DiagnosticsVerdict.WIFI_WEAK
    }
    if (d.networkKind == NetworkKind.CELLULAR && d.networkMetered == true) {
        verdicts += DiagnosticsVerdict.MOBILE_DATA
    }
    val hevc = d.videoCodec(DiagVideoCodec.HEVC)
    if (hevc != null && hevc.state != CodecSupportState.UNKNOWN) {
        if (hevc.state != CodecSupportState.HARDWARE) {
            verdicts += DiagnosticsVerdict.NO_HEVC_HARDWARE
        } else if ((hevc.maxLines ?: 0) in 1 until 2160) {
            verdicts += DiagnosticsVerdict.HEVC_NOT_4K
        }
    }
    if ((d.storageFreeMb ?: Long.MAX_VALUE) < 2_048L) {
        verdicts += DiagnosticsVerdict.LOW_STORAGE
    }
    if ((d.ramFreeMb ?: Long.MAX_VALUE) < 512L) {
        verdicts += DiagnosticsVerdict.LOW_MEMORY
    }
    if (verdicts.isEmpty()) {
        val hevc4k = hevc?.state == CodecSupportState.HARDWARE && (hevc.maxLines ?: 0) >= 2160
        verdicts += if (hevc4k) DiagnosticsVerdict.GOOD_4K else DiagnosticsVerdict.GOOD
    }
    return verdicts.take(3)
}

internal fun formatMb(mb: Long): String = when {
    mb >= 1024L -> {
        val tenths = (mb * 10 + 512) / 1024
        "${tenths / 10}.${tenths % 10} GB"
    }
    else -> "$mb MB"
}

internal fun formatMbps(mbps: Double): String {
    val tenths = (mbps * 10).toLong()
    return "${tenths / 10}.${tenths % 10}"
}

/** Rotulos localizados do relatorio; a tela preenche via string resources. */
internal data class DiagnosticsReportLabels(
    val title: String,
    val app: String,
    val device: String,
    val thermal: String,
    val thermalNormal: String,
    val thermalWarm: String,
    val thermalHot: String,
    val memory: String,
    val memoryApp: String,
    val freeOf: String,
    val storage: String,
    val storageAppCache: String,
    val connection: String,
    val networkWifi: String,
    val networkCellular: String,
    val networkEthernet: String,
    val networkVpn: String,
    val networkOffline: String,
    val networkUnknown: String,
    val link: String,
    val signal: String,
    val speedTest: String,
    val screen: String,
    val refresh: String,
    val hdrNone: String,
    val videoDecoding: String,
    val hardware: String,
    val software: String,
    val unsupported: String,
    val unknown: String,
    val upTo: String,
    val audio: String,
    val audioDevice: String,
    val audioApp: String,
    val passthrough: String,
    val yes: String,
    val no: String,
    val channels: String,
)

internal fun buildDiagnosticsReport(
    d: DeviceDiagnostics,
    appVersionLabel: String,
    labels: DiagnosticsReportLabels,
    speedTest: SpeedTestResult? = null,
): String = buildString {
    appendLine(labels.title)
    appendLine("${labels.app}: $appVersionLabel")
    appendLine("${labels.device}: ${d.deviceName} · ${d.osLabel}")
    when (d.thermal) {
        ThermalState.NORMAL -> appendLine("${labels.thermal}: ${labels.thermalNormal}")
        ThermalState.WARM -> appendLine("${labels.thermal}: ${labels.thermalWarm}")
        ThermalState.HOT -> appendLine("${labels.thermal}: ${labels.thermalHot}")
        ThermalState.UNKNOWN -> Unit
    }
    if (d.ramTotalMb != null) {
        val parts = listOfNotNull(
            d.ramAppMb?.let { "${labels.memoryApp} ${formatMb(it)}" },
            d.ramFreeMb?.let { "${formatMb(it)} ${labels.freeOf} ${formatMb(d.ramTotalMb)}" },
        )
        if (parts.isNotEmpty()) appendLine("${labels.memory}: ${parts.joinToString(" · ")}")
    }
    if (d.storageTotalMb != null) {
        val parts = listOfNotNull(
            d.storageAppMb?.let { app ->
                val cache = d.storageCacheMb?.let { " (${formatMb(it)} cache)" }.orEmpty()
                "${labels.storageAppCache} ${formatMb(app)}$cache"
            },
            d.storageFreeMb?.let { "${formatMb(it)} ${labels.freeOf} ${formatMb(d.storageTotalMb)}" },
        )
        if (parts.isNotEmpty()) appendLine("${labels.storage}: ${parts.joinToString(" · ")}")
    }
    val networkLabel = when (d.networkKind) {
        NetworkKind.WIFI -> labels.networkWifi
        NetworkKind.CELLULAR -> labels.networkCellular
        NetworkKind.ETHERNET -> labels.networkEthernet
        NetworkKind.VPN -> labels.networkVpn
        NetworkKind.OFFLINE -> labels.networkOffline
        NetworkKind.UNKNOWN -> labels.networkUnknown
    }
    val networkParts = listOfNotNull(
        networkLabel,
        d.networkLinkMbps?.takeIf { it > 0 }?.let { "${labels.link} $it Mb/s" },
        d.networkSignalDbm?.let { "${labels.signal} $it dBm" },
    )
    appendLine("${labels.connection}: ${networkParts.joinToString(" · ")}")
    speedTest?.let { result ->
        val ping = result.pingMs?.let { " · ping $it ms" }.orEmpty()
        appendLine("${labels.speedTest}: ${formatMbps(result.downloadMbps)} Mb/s$ping")
    }
    if (d.screenWidthPx != null && d.screenHeightPx != null) {
        val refresh = d.refreshRatesHz.takeIf { it.isNotEmpty() }
            ?.let { " · ${labels.refresh} ${it.joinToString(", ")} Hz" }.orEmpty()
        val hdr = if (d.hdrFormats.isEmpty()) {
            labels.hdrNone
        } else {
            d.hdrFormats.joinToString(", ") { it.label }
        }
        appendLine("${labels.screen}: ${d.screenWidthPx}×${d.screenHeightPx}$refresh · HDR: $hdr")
    }
    if (d.videoCodecs.isNotEmpty()) {
        appendLine("${labels.videoDecoding}:")
        d.videoCodecs.forEach { support ->
            val state = when (support.state) {
                CodecSupportState.HARDWARE -> labels.hardware
                CodecSupportState.SOFTWARE -> labels.software
                CodecSupportState.UNSUPPORTED -> labels.unsupported
                CodecSupportState.UNKNOWN -> labels.unknown
            }
            val ceiling = support.maxLines?.let { lines ->
                val fps = support.maxFps?.let { " $it fps" }.orEmpty()
                ", ${labels.upTo} ${lines}p$fps"
            }.orEmpty()
            appendLine("  ${support.codec.label}: $state$ceiling")
        }
    }
    if (d.audioCodecs.isNotEmpty()) {
        appendLine("${labels.audio}:")
        d.audioCodecs.forEach { support ->
            val state = when (support.state) {
                AudioSupportState.DEVICE -> labels.audioDevice
                AudioSupportState.APP -> labels.audioApp
                AudioSupportState.UNSUPPORTED -> labels.unsupported
                AudioSupportState.UNKNOWN -> labels.unknown
            }
            appendLine("  ${support.codec.label}: $state")
        }
    }
    d.audioPassthrough?.let { passthrough ->
        val channels = d.audioOutputChannels?.let { " · $it ${labels.channels}" }.orEmpty()
        appendLine("${labels.passthrough}: ${if (passthrough) labels.yes else labels.no}$channels")
    }
}.trimEnd()
