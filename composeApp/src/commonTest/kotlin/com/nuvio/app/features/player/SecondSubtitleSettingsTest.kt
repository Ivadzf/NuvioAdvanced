package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SecondSubtitleSettingsTest {

    @Test
    fun payloadRoundTripsEnabledAndLanguage() {
        val settings = SecondSubtitleSettings(enabled = true, language = "pt-br")
        assertEquals(settings, parseSecondSubtitlePayload(encodeSecondSubtitlePayload(settings)))
    }

    @Test
    fun payloadDefaultsWhenMissingOrMalformed() {
        assertEquals(SecondSubtitleSettings(), parseSecondSubtitlePayload(null))
        assertEquals(SecondSubtitleSettings(), parseSecondSubtitlePayload("lixo"))
        assertEquals(
            SecondSubtitleSettings(enabled = false, language = null),
            parseSecondSubtitlePayload("0;"),
        )
    }

    @Test
    fun languageIsNormalized() {
        assertEquals(
            "en",
            SecondSubtitleSettings(enabled = true, language = " EN ").normalized().language,
        )
        assertNull(SecondSubtitleSettings(language = "  ").normalized().language)
    }

    @Test
    fun builtInGuardRejectsSameAsPrimaryAndBitmap() {
        val text = SubtitleTrack(index = 1, id = "1", label = "English", language = "en")
        val bitmap = SubtitleTrack(
            index = 2,
            id = "2",
            label = "English PGS",
            language = "en",
            formatBadge = SubtitleFormatBadge.PGS,
        )
        assertFalse(secondSubtitleBuiltInAllowed(text, primarySubtitleIndex = 1, primaryIsCustom = false))
        assertTrue(secondSubtitleBuiltInAllowed(text, primarySubtitleIndex = 0, primaryIsCustom = false))
        // Principal externa: a faixa embutida pode ser a segunda.
        assertTrue(secondSubtitleBuiltInAllowed(text, primarySubtitleIndex = 1, primaryIsCustom = true))
        assertFalse(secondSubtitleBuiltInAllowed(bitmap, primarySubtitleIndex = 0, primaryIsCustom = true))
    }

    @Test
    fun addonGuardRejectsSameAsPrimary() {
        val primary = addon(id = "a", url = "https://example.com/a.srt")
        val other = addon(id = "b", url = "https://example.com/b.srt")
        assertFalse(secondSubtitleAddonAllowed(primary, primary, primaryIsCustom = true))
        assertTrue(secondSubtitleAddonAllowed(other, primary, primaryIsCustom = true))
        assertTrue(secondSubtitleAddonAllowed(primary, primary, primaryIsCustom = false))
    }

    @Test
    fun autoPickPrefersEmbeddedNonForcedThenAddon() {
        val forced = SubtitleTrack(
            index = 0,
            id = "0",
            label = "English forced",
            language = "en",
            isForced = true,
        )
        val full = SubtitleTrack(index = 1, id = "1", label = "English", language = "en")
        val picked = pickSecondSubtitleOption(
            languageKey = "en",
            subtitleTracks = listOf(forced, full),
            addonSubtitles = listOf(addon(id = "x", url = "https://example.com/x.srt")),
            primarySubtitleIndex = 5,
            primaryAddonSubtitle = null,
            primaryIsCustom = false,
            embeddedNeedsExternalPrimary = false,
        )
        assertEquals(1, assertIs<SubtitleSelectionOption.BuiltIn>(picked).track.index)
    }

    @Test
    fun autoPickSkipsEmbeddedWhenEngineNeedsExternalPrimary() {
        val embedded = SubtitleTrack(index = 1, id = "1", label = "English", language = "en")
        val picked = pickSecondSubtitleOption(
            languageKey = "en",
            subtitleTracks = listOf(embedded),
            addonSubtitles = listOf(addon(id = "x", url = "https://example.com/x.srt")),
            primarySubtitleIndex = 0,
            primaryAddonSubtitle = null,
            primaryIsCustom = false,
            embeddedNeedsExternalPrimary = true,
        )
        assertIs<SubtitleSelectionOption.Addon>(picked)
    }

    @Test
    fun autoPickReturnsNullWithoutLanguageMatch() {
        val picked = pickSecondSubtitleOption(
            languageKey = "ja",
            subtitleTracks = listOf(
                SubtitleTrack(index = 0, id = "0", label = "English", language = "en"),
            ),
            addonSubtitles = emptyList(),
            primarySubtitleIndex = -1,
            primaryAddonSubtitle = null,
            primaryIsCustom = false,
            embeddedNeedsExternalPrimary = false,
        )
        assertNull(picked)
    }

    private fun addon(id: String, url: String): AddonSubtitle = AddonSubtitle(
        id = id,
        url = url,
        language = "en",
        display = "English",
        addonName = "Addon",
    )
}
