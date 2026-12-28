package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Filtro CAM (lote 6 frente 3): gravacao de cinema explicita continua
 * qualidade baixa mesmo com tag WEB-DL/Blu-ray no mesmo nome; fonte boa
 * sem marcador CAM nunca e escondida pelo filtro.
 */
class SmartStreamCamFilterTest {

    private fun stream(name: String) = StreamItem(
        name = name,
        url = "https://example.com/video.m3u8",
        addonName = "Addon",
        addonId = "addon:test",
    )

    @Test
    fun camTagWinsOverWebDlTag() {
        assertTrue(SmartStreamQuality.read(stream("Filme 2026 1080p CAM WEB-DL")).isLowQuality)
        assertTrue(SmartStreamQuality.read(stream("Filme.2026.HDCAM.1080p.BluRay")).isLowQuality)
        assertTrue(SmartStreamQuality.read(stream("Filme 2026 HDTS 720p")).isLowQuality)
    }

    @Test
    fun goodSourcesAreNotLowQuality() {
        assertFalse(SmartStreamQuality.read(stream("Filme 2026 1080p WEB-DL")).isLowQuality)
        assertFalse(SmartStreamQuality.read(stream("Filme 2026 2160p REMUX Atmos")).isLowQuality)
    }

    @Test
    fun hideLowQualityFilterHidesCam() {
        val cam = SmartStreamQuality.read(stream("Filme 2026 1080p CAM"))
        assertFalse(SmartStreamRanking.matches(cam, SmartStreamFilters(hideLowQuality = true)))
        assertTrue(SmartStreamRanking.matches(cam, SmartStreamFilters(hideLowQuality = false)))
    }
}
