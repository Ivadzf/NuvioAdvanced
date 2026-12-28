package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SubtitleTranslateSettingsTest {
    @Test
    fun payloadRoundTrip() {
        val settings = SubtitleTranslateSettings(
            enabled = true,
            targetLanguage = "es",
            downloadConsented = true,
        )
        assertEquals(
            settings,
            parseSubtitleTranslatePayload(encodeSubtitleTranslatePayload(settings)),
        )
    }

    @Test
    fun invalidPayloadFallsBackToDefaultOff() {
        assertEquals(SubtitleTranslateSettings(), parseSubtitleTranslatePayload(null))
        assertEquals(SubtitleTranslateSettings(), parseSubtitleTranslatePayload("1;pt"))
        assertEquals(
            "pt",
            parseSubtitleTranslatePayload("1;xx;1").targetLanguage,
        )
    }

    @Test
    fun languageCodesNormalize() {
        assertEquals("pt", normalizeTranslateLanguageCode("pt-BR"))
        assertEquals("pt", normalizeTranslateLanguageCode("pob"))
        assertEquals("en", normalizeTranslateLanguageCode("eng"))
        assertEquals("ja", normalizeTranslateLanguageCode("jpn"))
        assertNull(normalizeTranslateLanguageCode("und"))
        assertNull(normalizeTranslateLanguageCode(null))
    }

    @Test
    fun cleanTextKeepsLinesAndDropsTags() {
        assertEquals(
            "Hello there.\nGeneral Kenobi!",
            cleanSubtitleTranslateText("{\\an8}<i>Hello</i> there.\\NGeneral Kenobi!"),
        )
        assertEquals("", cleanSubtitleTranslateText("♪♪"))
    }
}
