package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Lote 2, Frentes 1+2: play direto explícito por perfil (automático ou
 * lista, padrão = comportamento atual) e sondagem precisa opcional
 * (bitrate medido manda sobre a estimativa no teto de Mbps).
 */
class DirectPlayAutoPlayTest {

    @Test
    fun explicitChoiceWinsOverExistingMode() {
        assertTrue(
            effectiveDirectPlayAuto(
                directPlayAuto = true,
                smartAutoPlay = false,
                mode = StreamAutoPlayMode.MANUAL,
                regexConfigured = false,
            ),
        )
        assertFalse(
            effectiveDirectPlayAuto(
                directPlayAuto = false,
                smartAutoPlay = true,
                mode = StreamAutoPlayMode.FIRST_STREAM,
                regexConfigured = true,
            ),
        )
    }

    @Test
    fun unsetKeepsCurrentBehaviour() {
        // Manual sem inteligente: lista, como hoje.
        assertFalse(
            effectiveDirectPlayAuto(null, smartAutoPlay = false, StreamAutoPlayMode.MANUAL, false),
        )
        // Inteligente ligado: automático, como hoje.
        assertTrue(
            effectiveDirectPlayAuto(null, smartAutoPlay = true, StreamAutoPlayMode.MANUAL, false),
        )
        // Primeira fonte: automático, como hoje.
        assertTrue(
            effectiveDirectPlayAuto(null, smartAutoPlay = false, StreamAutoPlayMode.FIRST_STREAM, false),
        )
        // Regex só com padrão configurado.
        assertFalse(
            effectiveDirectPlayAuto(null, smartAutoPlay = false, StreamAutoPlayMode.REGEX_MATCH, false),
        )
        assertTrue(
            effectiveDirectPlayAuto(null, smartAutoPlay = false, StreamAutoPlayMode.REGEX_MATCH, true),
        )
    }

    @Test
    fun settingsRoundTripDirectPlayAndPreciseProbe() {
        val settings = SmartStreamSettings(
            directPlayAuto = false,
            preciseProbeBeforeAutoPlay = true,
        )
        val decoded = SmartStreamSettingsRepository.decode(
            SmartStreamSettingsRepository.encode(settings),
        )
        assertEquals(false, decoded.directPlayAuto)
        assertTrue(decoded.preciseProbeBeforeAutoPlay)

        val automatic = SmartStreamSettings(directPlayAuto = true)
        assertEquals(
            true,
            SmartStreamSettingsRepository.decode(
                SmartStreamSettingsRepository.encode(automatic),
            ).directPlayAuto,
        )

        // Payload antigo sem as chaves novas: padrão atual intacto.
        val legacy = SmartStreamSettingsRepository.decode("sort=BEST_MATCH;auto=1")
        assertNull(legacy.directPlayAuto)
        assertFalse(legacy.preciseProbeBeforeAutoPlay)
        assertTrue(legacy.autoPlay)
    }

    @Test
    fun measuredBitrateOverridesSizeEstimateInCapTier() {
        // Tamanho declarado sugere 40 Mbps (não cabe no teto de 10), mas o
        // bitrate medido no segmento é 8: cabe, medido manda.
        val info = SmartStreamInfo(
            resolution = SmartResolution.FHD1080,
            hdr = null,
            codec = null,
            audio = emptySet(),
            source = null,
            sizeBytes = (40.0 * 337_500_000.0).toLong(),
            instant = SmartInstant.YES,
            isLowQuality = false,
            measuredMbps = 8.0,
        )
        assertEquals(8.0, estimatedStreamMbps(info, runtimeSeconds = 45 * 60))
        assertEquals(2, autoPlayCapTier(info, runtimeSeconds = 45 * 60, capMbps = 10.0))

        // E o contrário: declarado pequeno, medido grande — estoura.
        val heavyMeasured = info.copy(
            sizeBytes = (4.0 * 337_500_000.0).toLong(),
            measuredMbps = 25.0,
        )
        assertEquals(0, autoPlayCapTier(heavyMeasured, runtimeSeconds = 45 * 60, capMbps = 10.0))
    }

    @Test
    fun segmentBitrateMeasurementMath() {
        // Segmento de 6 s com 6 MB = 8 Mbps.
        assertEquals(8.0, StreamQualityProbe.measuredMbpsFromBytes(6_000_000L, 6.0))
        // Sem tamanho ou sem duração: nenhum número inventado.
        assertNull(StreamQualityProbe.measuredMbpsFromBytes(null, 6.0))
        assertNull(StreamQualityProbe.measuredMbpsFromBytes(6_000_000L, null))
        assertNull(StreamQualityProbe.measuredMbpsFromBytes(0L, 6.0))
        // Fora da faixa sã (vinheta/erro): null.
        assertNull(StreamQualityProbe.measuredMbpsFromBytes(6_000_000L, 0.01))
    }

    @Test
    fun playlistSegmentsCarryExtinfDurations() {
        val segments = StreamQualityProbe.playlistMediaSegments(
            listOf(
                "#EXTM3U",
                "#EXT-X-TARGETDURATION:6",
                "#EXTINF:6.006,",
                "seg1.ts",
                "#EXTINF:4.5,",
                "seg2.ts",
                "seg3.ts",
            ),
        )
        assertEquals(3, segments.size)
        assertEquals("seg1.ts", segments[0].first)
        assertEquals(6.006, segments[0].second)
        assertEquals(4.5, segments[1].second)
        assertNull(segments[2].second)
    }

    @Test
    fun mvhdDurationParsesVersionZero() {
        // mvhd v0: timescale 1000, duration 3_600_000 -> 3600 s.
        val bytes = ByteArray(64)
        fun put32(offset: Int, value: Int) {
            bytes[offset] = (value ushr 24).toByte()
            bytes[offset + 1] = (value ushr 16).toByte()
            bytes[offset + 2] = (value ushr 8).toByte()
            bytes[offset + 3] = value.toByte()
        }
        put32(0, 32) // box size
        "mvhd".forEachIndexed { index, char -> bytes[4 + index] = char.code.toByte() }
        // version/flags em 8..11 = 0; creation/modification 12..19 = 0
        put32(20, 1000)
        put32(24, 3_600_000)
        assertEquals(3600.0, StreamQualityProbe.parseMvhdDurationSeconds(bytes))
        assertNull(StreamQualityProbe.parseMvhdDurationSeconds(ByteArray(64)))
    }

    @Test
    fun preciseCandidatesCapAndDedupe() {
        fun stream(name: String, url: String?) = StreamItem(
            name = name,
            url = url,
            addonName = "King Cine",
            addonId = "kingcine",
        )
        val ranked = (1..12).map { stream("Fonte $it", "https://example.com/$it.m3u8") } +
            stream("Duplicada", "https://example.com/1.m3u8") +
            stream("Sem URL", null)
        val candidates = preciseProbeCandidates(
            rankedStreams = ranked,
            isProbeable = { it.playableDirectUrl != null },
        )
        assertEquals(PRECISE_PROBE_MAX_SOURCES, candidates.size)
        assertEquals(
            candidates.map { it.playableDirectUrl }.distinct().size,
            candidates.size,
        )
    }
}
