package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Ordenacao configuravel (Frente 2): o padrao nao personaliza nada (o
 * ranking usa o comparador legado), a prioridade de addon poe o addon do
 * usuario no topo dentro do grupo de audio, e payload antigo sem as
 * chaves novas le com os padroes.
 */
class SmartStreamCustomOrderTest {

    private val target = SmartTarget(
        lines = 1080,
        explicitLimit = null,
        sweetLowMbps = 4.0,
        sweetHighMbps = 12.0,
        saveData = false,
        languages = listOf("pt"),
    )

    private fun ranked(
        addonId: String,
        addonName: String,
        audioKind: SmartAudioKind,
        resolution: SmartResolution?,
        score: Double,
        index: Int,
    ) = SmartRankedStream(
        stream = StreamItem(addonName = addonName, addonId = addonId),
        info = SmartStreamInfo(
            resolution = resolution,
            hdr = null,
            codec = null,
            audio = emptySet(),
            source = null,
            sizeBytes = null,
            instant = SmartInstant.YES,
            isLowQuality = false,
            audioKind = audioKind,
        ),
        score = score,
        index = index,
    )

    @Test
    fun defaultSettingsAreNotCustomized() {
        assertFalse(SmartStreamSettings().hasCustomOrder)
        assertEquals(SmartWaitMode.CURRENT, SmartStreamSettings().waitMode)
    }

    @Test
    fun oldPayloadDecodesWithDefaults() {
        val decoded = SmartStreamSettingsRepository.decode("sort=BEST_MATCH;remember=1;auto=1")
        assertEquals(DEFAULT_SMART_CRITERIA_ORDER, decoded.criteriaOrder)
        assertEquals(emptyList(), decoded.addonPriority)
        assertEquals(SmartWaitMode.CURRENT, decoded.waitMode)
        assertFalse(decoded.hasCustomOrder)
    }

    @Test
    fun customOrderRoundTrips() {
        val settings = SmartStreamSettings(
            criteriaOrder = listOf(
                SmartSortCriterion.QUALITY,
                SmartSortCriterion.AUDIO_GROUP,
            ).normalizedCriteriaOrder(),
            addonPriority = listOf("org.ivadz.kingcine", "com.example.other"),
            waitMode = SmartWaitMode.WAIT_ALL,
        )
        val decoded = SmartStreamSettingsRepository.decode(
            SmartStreamSettingsRepository.encode(settings),
        )
        assertEquals(settings.criteriaOrder, decoded.criteriaOrder)
        assertEquals(settings.addonPriority, decoded.addonPriority)
        assertEquals(SmartWaitMode.WAIT_ALL, decoded.waitMode)
        assertTrue(decoded.hasCustomOrder)
    }

    @Test
    fun partialCriteriaAreCompletedWithoutDuplicates() {
        val decoded = SmartStreamSettingsRepository.decode("criteria=QUALITY,AUDIO_GROUP,QUALITY")
        assertEquals(SmartSortCriterion.QUALITY, decoded.criteriaOrder.first())
        assertEquals(SmartSortCriterion.entries.size, decoded.criteriaOrder.size)
        assertEquals(decoded.criteriaOrder.distinct(), decoded.criteriaOrder)
    }

    @Test
    fun addonPriorityPutsKingCineFirstWithinAudioGroup() {
        val settings = SmartStreamSettings(addonPriority = listOf("org.ivadz.kingcine"))
        val kingCine = ranked(
            addonId = "addon:org.ivadz.kingcine:https://example.com/manifest.json",
            addonName = "King Cine",
            audioKind = SmartAudioKind.DUBBED,
            resolution = SmartResolution.HD720,
            score = 10.0,
            index = 1,
        )
        val other = ranked(
            addonId = "addon:com.example.other:https://example.org/manifest.json",
            addonName = "Other",
            audioKind = SmartAudioKind.DUBBED,
            resolution = SmartResolution.UHD4K,
            score = 99.0,
            index = 0,
        )
        val sorted = listOf(other, kingCine).sortedWith(
            SmartStreamRanking.comparator(settings, target, SmartSortMode.BEST_MATCH),
        )
        assertEquals("King Cine", sorted.first().stream.addonName)
    }

    @Test
    fun audioGroupStillBeatsAddonPriorityByDefault() {
        val settings = SmartStreamSettings(addonPriority = listOf("org.ivadz.kingcine"))
        val kingCineOriginal = ranked(
            addonId = "addon:org.ivadz.kingcine:https://example.com/manifest.json",
            addonName = "King Cine",
            audioKind = SmartAudioKind.ORIGINAL,
            resolution = SmartResolution.UHD4K,
            score = 99.0,
            index = 0,
        )
        val otherDubbed = ranked(
            addonId = "addon:com.example.other:https://example.org/manifest.json",
            addonName = "Other",
            audioKind = SmartAudioKind.DUBBED,
            resolution = SmartResolution.HD720,
            score = 10.0,
            index = 1,
        )
        val sorted = listOf(kingCineOriginal, otherDubbed).sortedWith(
            SmartStreamRanking.comparator(settings, target, SmartSortMode.BEST_MATCH),
        )
        assertEquals("Other", sorted.first().stream.addonName)
    }

    @Test
    fun draggingQualityAboveAudioChangesWinner() {
        val settings = SmartStreamSettings(
            criteriaOrder = listOf(
                SmartSortCriterion.QUALITY,
                SmartSortCriterion.AUDIO_GROUP,
            ).normalizedCriteriaOrder(),
        )
        val dubbed720 = ranked(
            addonId = "addon:a:https://example.com/manifest.json",
            addonName = "A",
            audioKind = SmartAudioKind.DUBBED,
            resolution = SmartResolution.HD720,
            score = 99.0,
            index = 0,
        )
        val original4k = ranked(
            addonId = "addon:b:https://example.org/manifest.json",
            addonName = "B",
            audioKind = SmartAudioKind.ORIGINAL,
            resolution = SmartResolution.UHD4K,
            score = 10.0,
            index = 1,
        )
        val sorted = listOf(dubbed720, original4k).sortedWith(
            SmartStreamRanking.comparator(settings, target, SmartSortMode.BEST_MATCH),
        )
        assertEquals("B", sorted.first().stream.addonName)
    }
}
