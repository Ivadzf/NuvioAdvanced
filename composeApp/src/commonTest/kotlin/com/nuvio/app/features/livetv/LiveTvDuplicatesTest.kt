package com.nuvio.app.features.livetv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LiveTvDuplicatesTest {
    private fun channel(id: String, name: String, url: String, logo: String? = null) =
        LiveTvChannel(id = id, name = name, streamUrl = url, logoUrl = logo)

    @Test
    fun groupsSameNormalizedNameKeepingFirstAndAlternatesInOrder() {
        val grouped = groupLiveTvDuplicates(
            listOf(
                channel("1", "Band", "http://a/band"),
                channel("2", "Globo RJ", "http://a/globo-rj"),
                channel("3", "BR: Band [FHD]", "http://b/band", logo = "http://b/logo.png"),
                channel("4", "Band HD", "http://c/band"),
            ),
        )
        assertEquals(2, grouped.size)
        assertEquals("1", grouped[0].id)
        assertEquals(listOf("3", "4"), grouped[0].alternates.map { it.id })
        // Logo completa da copia quando o representante nao tem.
        assertEquals("http://b/logo.png", grouped[0].logoUrl)
        assertEquals("2", grouped[1].id)
    }

    @Test
    fun cityAffiliatesDoNotGroup() {
        val grouped = groupLiveTvDuplicates(
            listOf(
                channel("1", "Globo RJ", "http://a/1"),
                channel("2", "Globo SP", "http://a/2"),
            ),
        )
        assertEquals(2, grouped.size)
        assertTrue(grouped.all { it.alternates.isEmpty() })
    }

    @Test
    fun sameStreamUrlIsNotAnAlternate() {
        val grouped = groupLiveTvDuplicates(
            listOf(
                channel("1", "SBT", "http://a/sbt"),
                channel("2", "SBT HD", "http://a/sbt"),
            ),
        )
        assertEquals(1, grouped.size)
        assertTrue(grouped[0].alternates.isEmpty())
    }

    @Test
    fun blankNormalizedNameNeverGroups() {
        val grouped = groupLiveTvDuplicates(
            listOf(
                channel("1", "[HD]", "http://a/1"),
                channel("2", "(FHD)", "http://a/2"),
            ),
        )
        assertEquals(2, grouped.size)
    }
}
