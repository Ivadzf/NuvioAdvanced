package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * "Maior qualidade" nao pode inverter faixa (relato do Davi 2026-12-24):
 * compatibilidade e prova so desempatam dentro da mesma qualidade, e o
 * teto do aparelho nao achata 4K com 1080p.
 */
class SmartStreamHighestQualityTest {

    private fun info(
        resolution: SmartResolution? = null,
        verifiedLines: Int? = null,
    ) = SmartStreamInfo(
        resolution = resolution,
        hdr = null,
        codec = null,
        audio = emptySet(),
        source = null,
        sizeBytes = null,
        instant = SmartInstant.YES,
        isLowQuality = false,
        verifiedLines = verifiedLines,
    )

    private fun assertBefore(
        aInfo: SmartStreamInfo,
        aCompatibility: StreamCompatibility,
        bInfo: SmartStreamInfo,
        bCompatibility: StreamCompatibility,
    ) {
        assertTrue(
            SmartStreamRanking.compareHighestQuality(aInfo, aCompatibility, bInfo, bCompatibility) < 0,
        )
        assertTrue(
            SmartStreamRanking.compareHighestQuality(bInfo, bCompatibility, aInfo, aCompatibility) > 0,
        )
    }

    @Test
    fun declared4kBeatsProven1080() {
        // King Cine 4K sem selo de qualidade real nao cai pra baixo dos
        // 1080p reais so por falta de prova.
        assertBefore(
            info(SmartResolution.UHD4K), StreamCompatibility.NONE,
            info(SmartResolution.FHD1080, verifiedLines = 1080), StreamCompatibility.NONE,
        )
    }

    @Test
    fun heavy1080BeatsCompatible720() {
        // O selo "Vai pesar" avisa, mas nao joga 720p compativel pra cima.
        assertBefore(
            info(SmartResolution.FHD1080), StreamCompatibility.HEAVY,
            info(SmartResolution.HD720, verifiedLines = 720), StreamCompatibility.NONE,
        )
    }

    @Test
    fun wontPlay4kStillAbove1080() {
        assertBefore(
            info(SmartResolution.UHD4K), StreamCompatibility.WONT_PLAY,
            info(SmartResolution.FHD1080, verifiedLines = 1080), StreamCompatibility.NONE,
        )
    }

    @Test
    fun provenBeatsDeclaredWithinSameQuality() {
        assertBefore(
            info(SmartResolution.FHD1080, verifiedLines = 1080), StreamCompatibility.NONE,
            info(SmartResolution.FHD1080), StreamCompatibility.NONE,
        )
    }

    @Test
    fun compatibleBeatsHeavyWithinSameQuality() {
        assertBefore(
            info(SmartResolution.FHD1080, verifiedLines = 1080), StreamCompatibility.NONE,
            info(SmartResolution.FHD1080, verifiedLines = 1080), StreamCompatibility.HEAVY,
        )
    }

    @Test
    fun provenLowerQualityLosesToDeclaredHigherBand() {
        // Declarado 4K provado 1080p vale 1080p: nao passa de 4K declarado
        // nem fica abaixo de 720p.
        assertBefore(
            info(SmartResolution.UHD4K), StreamCompatibility.NONE,
            info(SmartResolution.UHD4K, verifiedLines = 1080), StreamCompatibility.NONE,
        )
        assertBefore(
            info(SmartResolution.UHD4K, verifiedLines = 1080), StreamCompatibility.NONE,
            info(SmartResolution.HD720, verifiedLines = 720), StreamCompatibility.NONE,
        )
    }
}
