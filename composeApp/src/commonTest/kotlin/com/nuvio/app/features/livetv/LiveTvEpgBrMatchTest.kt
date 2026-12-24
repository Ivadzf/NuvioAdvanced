package com.nuvio.app.features.livetv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LiveTvEpgBrMatchTest {

    private fun guide(): LiveTvEpgGuide {
        val now = 1_699_975_800_000L // 2023-11-14 12:30 -0300
        val xml = """
            <tv>
              <channel id="São.Paulo/SP..GNT.br"><display-name lang="pt">São Paulo/SP  GNT</display-name></channel>
              <channel id="São.Paulo/SP..Globo.br"><display-name lang="pt">São Paulo/SP  Globo</display-name></channel>
              <channel id="SBT.br"><display-name lang="pt">SBT</display-name></channel>
              <programme start="20231114120000 -0300" stop="20231114130000 -0300" channel="São.Paulo/SP..GNT.br">
                <title>Programa GNT</title>
              </programme>
              <programme start="20231114120000 -0300" stop="20231114130000 -0300" channel="São.Paulo/SP..Globo.br">
                <title>Jornal</title>
              </programme>
              <programme start="20231114120000 -0300" stop="20231114130000 -0300" channel="SBT.br">
                <title>Programa SBT</title>
              </programme>
            </tv>
        """.trimIndent()
        return parseXmltvGuide(xml, now - 3_600_000L, now + 86_400_000L)
    }

    private fun channel(id: String, name: String) =
        LiveTvChannel(id = id, name = name, streamUrl = "http://example.com/$id")

    @Test
    fun matchesCityPrefixedGuideNamesAndAffiliates() {
        val channels = listOf(
            channel("1", "GNT HD"),
            channel("2", "Globo RJ"),
            channel("3", "SBT SP FHD"),
            channel("4", "Canal Sem Grade"),
        )
        val matched = matchEpgToChannels(channels, listOf(guide()))
        assertEquals("Programa GNT", matched["1"]?.single()?.title)
        assertEquals("Jornal", matched["2"]?.single()?.title)
        assertEquals("Programa SBT", matched["3"]?.single()?.title)
        assertTrue(matched["4"].isNullOrEmpty())
    }

    @Test
    fun manualOverrideWinsOverNameMatch() {
        val channels = listOf(channel("1", "GNT HD"))
        val guide = guide()
        val sbtKey = guide.epgKeysByName.getValue("sbt")
        val matched = matchEpgToChannels(channels, listOf(guide), overrides = mapOf("1" to sbtKey))
        assertEquals("Programa SBT", matched["1"]?.single()?.title)
    }

    @Test
    fun candidatesStripAccentsAndCityPrefix() {
        assertTrue("gnt" in epgNameCandidates("São Paulo/SP  GNT"))
        assertTrue("sbt" in epgNameCandidates("SBT RJ"))
        assertEquals("GNT", cleanEpgDisplayName("São Paulo/SP  GNT"))
    }
}
