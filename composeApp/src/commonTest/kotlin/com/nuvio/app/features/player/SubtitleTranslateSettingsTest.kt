package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
    fun deletedModelInUseOnlyWhenEnabledAndSourceOrTarget() {
        val enabled = SubtitleTranslateSettings(
            enabled = true,
            targetLanguage = "pt",
            downloadConsented = true,
        )
        // Destino e origem da faixa estão em uso; outro idioma, não.
        assertTrue(subtitleTranslateModelInUse(enabled, "en", "pt"))
        assertTrue(subtitleTranslateModelInUse(enabled, "ja", "ja"))
        assertFalse(subtitleTranslateModelInUse(enabled, "en", "es"))
        // Sem dica de origem o motor assume inglês.
        assertTrue(subtitleTranslateModelInUse(enabled, null, "en"))
        // Desligada, nenhum modelo está em uso.
        assertFalse(
            subtitleTranslateModelInUse(
                enabled.copy(enabled = false),
                "en",
                "pt",
            ),
        )
    }

    @Test
    fun allMlKitTargetsAcceptedAndDefaultStaysPortuguese() {
        // Os 59 idiomas do TranslateLanguage, sem duplicado, e destino
        // fora da lista continua caindo no padrão pt.
        assertEquals(59, SubtitleTranslateSettings.SUPPORTED_TARGETS.size)
        assertEquals(
            SubtitleTranslateSettings.SUPPORTED_TARGETS.size,
            SubtitleTranslateSettings.SUPPORTED_TARGETS.distinct().size,
        )
        assertEquals("pt", SubtitleTranslateSettings().targetLanguage)
        listOf("ja", "eo", "ht", "zh", "tl", "cy").forEach { target ->
            assertEquals(
                target,
                SubtitleTranslateSettings(targetLanguage = target)
                    .normalized().targetLanguage,
            )
            assertEquals(
                target,
                parseSubtitleTranslatePayload("1;$target;1").targetLanguage,
            )
        }
        assertEquals(
            "pt",
            SubtitleTranslateSettings(targetLanguage = "am")
                .normalized().targetLanguage,
        )
    }

    @Test
    fun sourceAliasesNormalizeToMlKitCodes() {
        assertEquals("tl", normalizeTranslateLanguageCode("fil"))
        assertEquals("he", normalizeTranslateLanguageCode("iw"))
        assertEquals("id", normalizeTranslateLanguageCode("in"))
        assertEquals("ka", normalizeTranslateLanguageCode("kat"))
        assertEquals("ht", normalizeTranslateLanguageCode("hat"))
        assertEquals("eo", normalizeTranslateLanguageCode("epo"))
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
