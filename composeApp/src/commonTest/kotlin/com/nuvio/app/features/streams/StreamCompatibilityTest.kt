package com.nuvio.app.features.streams

import com.nuvio.app.features.diagnostics.CodecSupportState
import com.nuvio.app.features.diagnostics.DeviceDiagnostics
import com.nuvio.app.features.diagnostics.DiagnosticsReportLabels
import com.nuvio.app.features.diagnostics.DiagnosticsVerdict
import com.nuvio.app.features.diagnostics.DiagVideoCodec
import com.nuvio.app.features.diagnostics.NetworkKind
import com.nuvio.app.features.diagnostics.VideoCodecSupport
import com.nuvio.app.features.diagnostics.buildDiagnosticsReport
import com.nuvio.app.features.diagnostics.diagnosticsVerdicts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StreamCompatibilityTest {

    // Aparelho do Davi: HEVC hardware ate 1080p60, sem HEVC 10-bit, sem DV,
    // AV1 so software ate 720p.
    private val daviPhone = listOf(
        VideoCodecSupport(DiagVideoCodec.H264, CodecSupportState.HARDWARE, 1920, 1080, 60),
        VideoCodecSupport(DiagVideoCodec.HEVC, CodecSupportState.HARDWARE, 1920, 1080, 60),
        VideoCodecSupport(DiagVideoCodec.HEVC10, CodecSupportState.UNSUPPORTED),
        VideoCodecSupport(DiagVideoCodec.AV1, CodecSupportState.SOFTWARE, 1280, 720, 60),
        VideoCodecSupport(DiagVideoCodec.AV1_10, CodecSupportState.SOFTWARE, 1280, 720, 60),
        VideoCodecSupport(DiagVideoCodec.VP9, CodecSupportState.HARDWARE, 1920, 1080, 60),
        VideoCodecSupport(DiagVideoCodec.VP9_10, CodecSupportState.SOFTWARE, 1280, 720, 34),
        VideoCodecSupport(DiagVideoCodec.MPEG2, CodecSupportState.UNSUPPORTED),
        VideoCodecSupport(DiagVideoCodec.VC1, CodecSupportState.UNSUPPORTED),
        VideoCodecSupport(DiagVideoCodec.DOLBY_VISION, CodecSupportState.UNSUPPORTED),
    )

    private fun info(
        resolution: SmartResolution? = null,
        hdr: SmartHdr? = null,
        codec: SmartCodec? = null,
        verifiedLines: Int? = null,
    ) = SmartStreamInfo(
        resolution = resolution,
        hdr = hdr,
        codec = codec,
        audio = emptySet(),
        source = null,
        sizeBytes = null,
        instant = SmartInstant.YES,
        isLowQuality = false,
        verifiedLines = verifiedLines,
    )

    @Test
    fun hevc4kAboveHardwareCeilingIsHeavy() {
        val result = evaluateCompatibility(
            info(SmartResolution.UHD4K, codec = SmartCodec.HEVC),
            "Filme 2160p HEVC",
            daviPhone,
        )
        assertEquals(StreamCompatibility.HEAVY, result)
    }

    @Test
    fun hevc1080WithinCeilingHasNoBadge() {
        val result = evaluateCompatibility(
            info(SmartResolution.FHD1080, codec = SmartCodec.HEVC),
            "Filme 1080p HEVC",
            daviPhone,
        )
        assertEquals(StreamCompatibility.NONE, result)
    }

    @Test
    fun dolbyVisionHevc10WithoutDecoderWontPlay() {
        val result = evaluateCompatibility(
            info(SmartResolution.UHD4K, hdr = SmartHdr.DOLBY_VISION, codec = SmartCodec.HEVC),
            "Filme 2160p DV HEVC",
            daviPhone,
        )
        assertEquals(StreamCompatibility.WONT_PLAY, result)
    }

    @Test
    fun hdr10HevcMapsTo10BitSupport() {
        val result = evaluateCompatibility(
            info(SmartResolution.FHD1080, hdr = SmartHdr.HDR10, codec = SmartCodec.HEVC),
            "Filme 1080p HDR10 HEVC",
            daviPhone,
        )
        assertEquals(StreamCompatibility.WONT_PLAY, result)
    }

    @Test
    fun av1SoftwareOnlyIsHeavy() {
        val result = evaluateCompatibility(
            info(SmartResolution.FHD1080, codec = SmartCodec.AV1),
            "Filme 1080p AV1",
            daviPhone,
        )
        assertEquals(StreamCompatibility.HEAVY, result)
    }

    @Test
    fun noDeclaredCodecMeansNoBadgeEvenAt4k() {
        val result = evaluateCompatibility(
            info(SmartResolution.UHD4K),
            "Filme 2160p Dublado",
            daviPhone,
        )
        assertEquals(StreamCompatibility.NONE, result)
    }

    @Test
    fun commonH2641080HasNoBadge() {
        val result = evaluateCompatibility(
            info(SmartResolution.FHD1080, codec = SmartCodec.H264),
            "Filme 1080p x264",
            daviPhone,
        )
        assertEquals(StreamCompatibility.NONE, result)
    }

    @Test
    fun verifiedLinesWinOverDeclaredResolution() {
        // Declarado 4K, provado 1080p no segmento: dentro do teto.
        val result = evaluateCompatibility(
            info(SmartResolution.UHD4K, codec = SmartCodec.HEVC, verifiedLines = 1080),
            "Filme 2160p HEVC",
            daviPhone,
        )
        assertEquals(StreamCompatibility.NONE, result)
    }

    @Test
    fun unknownSupportMeansNoBadge() {
        val unknown = daviPhone.map { it.copy(state = CodecSupportState.UNKNOWN) }
        val result = evaluateCompatibility(
            info(SmartResolution.UHD4K, hdr = SmartHdr.DOLBY_VISION, codec = SmartCodec.HEVC),
            "Filme 2160p DV HEVC",
            unknown,
        )
        assertEquals(StreamCompatibility.NONE, result)
    }

    @Test
    fun verdictFlagsWeakWifiAndHevcCeiling() {
        val diagnostics = DeviceDiagnostics(
            deviceName = "Xiaomi teste",
            osLabel = "Android 15",
            networkKind = NetworkKind.WIFI,
            networkLinkMbps = 72,
            videoCodecs = daviPhone,
        )
        // 72 Mb/s nao e fraco pelo corte de 50; o teto HEVC aparece.
        assertEquals(
            listOf(DiagnosticsVerdict.HEVC_NOT_4K),
            diagnosticsVerdicts(diagnostics),
        )
        val weak = diagnostics.copy(networkLinkMbps = 24)
        assertTrue(DiagnosticsVerdict.WIFI_WEAK in diagnosticsVerdicts(weak))
    }

    @Test
    fun reportHasNoIpPlaylistOrToken() {
        val labels = DiagnosticsReportLabels(
            title = "Relatorio", app = "App", device = "Aparelho",
            thermal = "Temperatura", thermalNormal = "Normal",
            thermalWarm = "Esquentando", thermalHot = "Quente",
            memory = "Memoria", memoryApp = "app", freeOf = "livres de",
            storage = "Armazenamento", storageAppCache = "app+cache",
            connection = "Conexao", networkWifi = "Wi-Fi",
            networkCellular = "Dados moveis", networkEthernet = "Ethernet",
            networkVpn = "VPN", networkOffline = "Offline",
            networkUnknown = "Desconhecida", link = "link", signal = "sinal",
            speedTest = "Velocidade", screen = "Tela", refresh = "atualizacao",
            hdrNone = "sem HDR", videoDecoding = "Video", hardware = "Hardware",
            software = "Software", unsupported = "Nao suportado",
            unknown = "Desconhecido", upTo = "ate", audio = "Audio",
            audioDevice = "aparelho", audioApp = "app", passthrough = "Passthrough",
            yes = "sim", no = "nao", channels = "canais",
        )
        val report = buildDiagnosticsReport(
            d = DeviceDiagnostics(
                deviceName = "Xiaomi teste",
                osLabel = "Android 15",
                networkKind = NetworkKind.WIFI,
                networkLinkMbps = 72,
                networkSignalDbm = -56,
                videoCodecs = daviPhone,
            ),
            appVersionLabel = "Nuvio Advanced 1.1.0 (168)",
            labels = labels,
        )
        assertTrue("HEVC (H.265): Hardware, ate 1080p 60 fps" in report)
        assertFalse("192.168" in report)
        assertFalse("http" in report.lowercase())
        assertFalse("token" in report.lowercase())
    }
}
