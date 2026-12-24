package com.nuvio.app.features.player

import com.nuvio.app.features.diagnostics.CodecSupportState
import com.nuvio.app.features.diagnostics.DeviceDiagnostics
import com.nuvio.app.features.diagnostics.DiagVideoCodec
import com.nuvio.app.features.diagnostics.NetworkKind
import com.nuvio.app.features.diagnostics.ThermalState
import com.nuvio.app.features.diagnostics.VideoCodecSupport
import com.nuvio.app.features.livetv.LiveTvChannel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlayerMultiviewTest {

    private fun diagnostics(
        ramTotalMb: Long? = 8_192L,
        ramFreeMb: Long? = 3_072L,
        thermal: ThermalState = ThermalState.NORMAL,
        networkKind: NetworkKind = NetworkKind.WIFI,
        networkLinkMbps: Int? = 144,
        networkMetered: Boolean? = false,
        hevcState: CodecSupportState = CodecSupportState.HARDWARE,
        hevcMaxLines: Int? = 1080,
    ) = DeviceDiagnostics(
        deviceName = "test",
        osLabel = "test",
        thermal = thermal,
        ramTotalMb = ramTotalMb,
        ramFreeMb = ramFreeMb,
        networkKind = networkKind,
        networkLinkMbps = networkLinkMbps,
        networkMetered = networkMetered,
        videoCodecs = listOf(
            VideoCodecSupport(DiagVideoCodec.HEVC, hevcState, maxHeight = hevcMaxLines),
            VideoCodecSupport(DiagVideoCodec.H264, CodecSupportState.HARDWARE, maxHeight = 1080),
        ),
    )

    @Test
    fun strongDeviceWithGoodWifiAllowsFour() {
        // Perfil tipo Xiaomi 8 GB, HEVC hardware 1080p: 4 so se o link
        // medido do Wi-Fi sustentar.
        assertEquals(4, multiviewCapacity(diagnostics()).maxWindows)
    }

    @Test
    fun weakWifiLinkCapsAtTwo() {
        // Wi-Fi 2.4 GHz com link baixo medido: grade de 2, sem promessa.
        assertEquals(2, multiviewCapacity(diagnostics(networkLinkMbps = 72)).maxWindows)
        assertEquals(2, multiviewCapacity(diagnostics(networkLinkMbps = 36)).maxWindows)
    }

    @Test
    fun lowRamOrHotOrSoftwareDecoderCapsAtTwo() {
        assertEquals(2, multiviewCapacity(diagnostics(ramTotalMb = 4_096L)).maxWindows)
        assertEquals(2, multiviewCapacity(diagnostics(ramFreeMb = 900L)).maxWindows)
        assertEquals(2, multiviewCapacity(diagnostics(thermal = ThermalState.HOT)).maxWindows)
        assertEquals(
            2,
            multiviewCapacity(
                diagnostics(
                    hevcState = CodecSupportState.SOFTWARE,
                    hevcMaxLines = null,
                ).copy(
                    videoCodecs = listOf(
                        VideoCodecSupport(DiagVideoCodec.HEVC, CodecSupportState.SOFTWARE),
                        VideoCodecSupport(DiagVideoCodec.H264, CodecSupportState.SOFTWARE),
                    ),
                ),
            ).maxWindows,
        )
    }

    @Test
    fun unknownDiagnosticsCapsAtTwo() {
        val unknown = DeviceDiagnostics(deviceName = "test", osLabel = "test")
        assertEquals(2, multiviewCapacity(unknown).maxWindows)
    }

    @Test
    fun secondaryHeightCapFollowsGridAndNetwork() {
        val strong = multiviewCapacity(diagnostics())
        assertEquals(720, multiviewSecondaryMaxHeightPx(2, strong))
        assertEquals(480, multiviewSecondaryMaxHeightPx(3, strong))
        assertEquals(480, multiviewSecondaryMaxHeightPx(4, strong))
        val weak = multiviewCapacity(diagnostics(networkLinkMbps = 36))
        assertEquals(480, multiviewSecondaryMaxHeightPx(2, weak))
    }

    @Test
    fun rectsCoverScreenWithoutOverlap() {
        for (landscape in listOf(true, false)) {
            for (total in 2..4) {
                val rects = multiviewRects(total, landscape)
                assertEquals(total, rects.size)
                val area = rects.sumOf { (it.width * it.height).toDouble() }
                assertEquals(1.0, area, absoluteTolerance = 0.001)
                // Principal sempre no canto inicial: so encolhe.
                assertEquals(0f, rects.first().x)
                assertEquals(0f, rects.first().y)
            }
        }
    }

    @Test
    fun onlyFocusedWindowSounds() {
        assertEquals(1f, multiviewVolumeFor(0, focusedIndex = 0, audibleLevel = 1f))
        assertEquals(0f, multiviewVolumeFor(1, focusedIndex = 0, audibleLevel = 1f))
        assertEquals(0f, multiviewVolumeFor(0, focusedIndex = 2, audibleLevel = 1f))
        assertEquals(0.8f, multiviewVolumeFor(2, focusedIndex = 2, audibleLevel = 0.8f))
    }

    @Test
    fun failoverWalksAlternatesOnce() {
        fun channel(id: String) = LiveTvChannel(id = id, name = id, streamUrl = "http://x/$id")
        val main = channel("a").copy(alternates = listOf(channel("b"), channel("c")))
        var window = MultiviewWindowState(channel = main, playable = main)
        assertEquals("b", multiviewNextAlternate(window)?.id)
        window = window.copy(triedIds = window.triedIds + "b")
        assertEquals("c", multiviewNextAlternate(window)?.id)
        window = window.copy(triedIds = window.triedIds + "c")
        assertNull(multiviewNextAlternate(window))
    }
}
