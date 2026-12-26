package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Sondagem precisa pesa bitrate real (correção do Davi, 2026-12-26):
 * o fallback era 1080p provado com bitrate péssimo, parecendo 480p —
 * resolução sozinha segurava ele no topo.
 */
class SmartStreamPerceivedQualityTest {

    private fun info(
        verifiedLines: Int?,
        measuredMbps: Double?,
        codec: SmartCodec? = SmartCodec.H264,
    ) = SmartStreamInfo(
        resolution = null,
        hdr = null,
        codec = codec,
        audio = emptySet(),
        source = null,
        sizeBytes = null,
        instant = SmartInstant.YES,
        isLowQuality = false,
        verifiedLines = verifiedLines,
        measuredMbps = measuredMbps,
    )

    @Test
    fun trashBitrate1080PerceivesAs480() {
        assertEquals(480, SmartStreamRanking.perceivedLines(info(1080, 1.2)))
        assertEquals(360, SmartStreamRanking.perceivedLines(info(1080, 0.7)))
    }

    @Test
    fun goodBitrateKeepsLines() {
        assertEquals(1080, SmartStreamRanking.perceivedLines(info(1080, 8.0)))
        assertEquals(720, SmartStreamRanking.perceivedLines(info(720, 3.0)))
        // HEVC rende mais por bit: 1080p a 3 Mbps se sustenta.
        assertEquals(1080, SmartStreamRanking.perceivedLines(info(1080, 3.0, SmartCodec.HEVC)))
    }

    @Test
    fun noMeasuredBitrateChangesNothing() {
        assertEquals(1080, SmartStreamRanking.perceivedLines(info(1080, null)))
    }

    @Test
    fun trash1080DropsBehindGood720WhenBitrateAware() {
        val trash = info(1080, 1.2)
        val good = info(720, 4.0)
        // Sem pesar bitrate, 1080p provado ganha (comportamento atual).
        assertTrue(
            SmartStreamRanking.compareHighestQuality(
                trash, StreamCompatibility.NONE, good, StreamCompatibility.NONE,
            ) < 0,
        )
        // Pesando, o 720p bom passa na frente.
        assertTrue(
            SmartStreamRanking.compareHighestQuality(
                trash, StreamCompatibility.NONE, good, StreamCompatibility.NONE,
                bitrateAware = true,
            ) > 0,
        )
    }
}
