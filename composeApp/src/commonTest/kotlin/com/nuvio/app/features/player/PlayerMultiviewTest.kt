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
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
    fun windowLimitCountsTheMainWindow() {
        // totalWindows conta o principal: teto 2 = principal + 1 janela.
        // A guarda antiga na insercao (`secundarias + 1 > max`) deixava a
        // 3a janela entrar com teto 2 quando a resolucao assincrona de
        // duas selecoes terminava depois da trava inicial.
        assertTrue(multiviewCanAddWindow(totalWindows = 1, maxWindows = 2))
        assertFalse(multiviewCanAddWindow(totalWindows = 2, maxWindows = 2))
        assertFalse(multiviewCanAddWindow(totalWindows = 3, maxWindows = 2))
        assertTrue(multiviewCanAddWindow(totalWindows = 3, maxWindows = 4))
        assertFalse(multiviewCanAddWindow(totalWindows = 4, maxWindows = 4))
        // Teto que caiu durante a sessao nao derruba janela aberta, so
        // bloqueia a proxima: total acima do teto novo nao adiciona.
        assertFalse(multiviewCanAddWindow(totalWindows = 4, maxWindows = 2))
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
    fun sameChannelByCopyNameOrUrlIsDuplicate() {
        // Principal aberto por uma copia (addon) e painel entregando o
        // representante de outra fonte: id e URL diferentes, mesmo canal.
        val mainKeys = multiviewMainIdentityKeys(
            mainId = "addon:king|tv|band",
            mainName = "Band",
            mainUrl = "https://a.example/band.m3u8",
        )
        val playlistCopy = LiveTvChannel(
            id = "live:123:4",
            name = "BR: Band [FHD]",
            streamUrl = "https://b.example/band.m3u8",
        )
        assertTrue(multiviewIsSameChannel(playlistCopy, listOf(mainKeys)))

        // Copia reserva com o id do principal tambem e o mesmo canal.
        val grouped = LiveTvChannel(
            id = "live:999:1",
            name = "Outro nome",
            streamUrl = "https://c.example/x.m3u8",
            alternates = listOf(
                LiveTvChannel(id = "addon:king|tv|band", name = "Band", streamUrl = "https://a.example/band.m3u8"),
            ),
        )
        assertTrue(multiviewIsSameChannel(grouped, listOf(mainKeys)))

        // Canal diferente de verdade entra.
        val other = LiveTvChannel(
            id = "live:555:2",
            name = "Record",
            streamUrl = "https://b.example/record.m3u8",
        )
        assertFalse(multiviewIsSameChannel(other, listOf(mainKeys)))
        // Afiliada com cidade no nome nao e o mesmo canal.
        val affiliate = LiveTvChannel(
            id = "live:556:3",
            name = "Band SP",
            streamUrl = "https://b.example/bandsp.m3u8",
        )
        assertFalse(multiviewIsSameChannel(affiliate, listOf(mainKeys)))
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
