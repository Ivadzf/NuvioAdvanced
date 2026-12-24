package com.nuvio.app.features.diagnostics

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.Foundation.NSProcessInfo
import platform.Foundation.thermalState
import platform.UIKit.UIDevice
import platform.UIKit.UIScreen
import platform.VideoToolbox.VTIsHardwareDecodeSupported

// iOS: leitura enxuta (o lote e Android-first). O que nao da pra medir
// fica null/UNKNOWN e some da tela e do relatorio, sem inventar dado.

private const val CODEC_H264: UInt = 0x61766331u
private const val CODEC_HEVC: UInt = 0x68766331u
private const val CODEC_AV1: UInt = 0x61763031u

@OptIn(ExperimentalForeignApi::class)
internal actual fun readDeviceDiagnostics(): DeviceDiagnostics {
    val device = UIDevice.currentDevice
    val screen = UIScreen.mainScreen
    val size = screen.nativeBounds.useContents { size.width to size.height }
    return DeviceDiagnostics(
        deviceName = device.model,
        osLabel = "${device.systemName} ${device.systemVersion}",
        // NSProcessInfoThermalState: 0 nominal, 1 fair, 2 serious, 3 critical.
        thermal = when (NSProcessInfo.processInfo.thermalState.value.toInt()) {
            0 -> ThermalState.NORMAL
            1 -> ThermalState.WARM
            2, 3 -> ThermalState.HOT
            else -> ThermalState.UNKNOWN
        },
        ramTotalMb = (NSProcessInfo.processInfo.physicalMemory / 1048576UL).toLong(),
        screenWidthPx = size.first.toInt(),
        screenHeightPx = size.second.toInt(),
        refreshRatesHz = listOf(screen.maximumFramesPerSecond).filter { it > 0 },
        hdrFormats = if (screen.potentialEDRHeadroom > 1.0) {
            setOf(DiagHdr.HDR10, DiagHdr.DOLBY_VISION)
        } else {
            emptySet()
        },
        videoCodecs = readVideoCodecSupport(),
    )
}

internal actual fun readVideoCodecSupport(): List<VideoCodecSupport> =
    DiagVideoCodec.entries.map { codec ->
        val fourCc = when (codec) {
            DiagVideoCodec.H264 -> CODEC_H264
            DiagVideoCodec.HEVC, DiagVideoCodec.HEVC10 -> CODEC_HEVC
            DiagVideoCodec.AV1, DiagVideoCodec.AV1_10 -> CODEC_AV1
            else -> null
        }
        VideoCodecSupport(
            codec = codec,
            state = when {
                fourCc == null -> CodecSupportState.UNKNOWN
                runCatching { VTIsHardwareDecodeSupported(fourCc) }.getOrDefault(false) ->
                    CodecSupportState.HARDWARE
                else -> CodecSupportState.SOFTWARE
            },
        )
    }

internal actual suspend fun runDiagnosticsSpeedTest(): SpeedTestResult? = null
