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
        val online = settings.copy(
            engine = SubtitleTranslateEngine.ONLINE,
            onlineConsented = true,
        )
        assertEquals("1;es;1;ONLINE;1", encodeSubtitleTranslatePayload(online))
        assertEquals(
            online,
            parseSubtitleTranslatePayload(encodeSubtitleTranslatePayload(online)),
        )
    }

    @Test
    fun legacyPayloadParsesAsMlKitWithoutOnlineConsent() {
        val parsed = parseSubtitleTranslatePayload("1;pt;1")
        assertEquals(SubtitleTranslateEngine.ML_KIT, parsed.engine)
        assertFalse(parsed.onlineConsented)
        assertTrue(parsed.enabled)
        assertTrue(parsed.downloadConsented)
        // Motor desconhecido no payload novo cai no ML Kit, sem online.
        val unknownEngine = parseSubtitleTranslatePayload("1;pt;0;TURBO;0")
        assertEquals(SubtitleTranslateEngine.ML_KIT, unknownEngine.engine)
        assertFalse(unknownEngine.onlineConsented)
        // normalized preserva motor e consentimento online.
        val normalized = SubtitleTranslateSettings(
            targetLanguage = "PT",
            engine = SubtitleTranslateEngine.ONLINE,
            onlineConsented = true,
        ).normalized()
        assertEquals("pt", normalized.targetLanguage)
        assertEquals(SubtitleTranslateEngine.ONLINE, normalized.engine)
        assertTrue(normalized.onlineConsented)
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
        // Motor online não usa modelo: desinstalar não desliga.
        assertFalse(
            subtitleTranslateModelInUse(
                enabled.copy(
                    engine = SubtitleTranslateEngine.ONLINE,
                    onlineConsented = true,
                ),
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
