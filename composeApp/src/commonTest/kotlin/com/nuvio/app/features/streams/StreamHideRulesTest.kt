package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Filtros de fontes (Lote 1 frente 3): so-PT e ocultar manual nunca
 * escondem sem prova — sem rotulo de idioma, MULTI/dual e qualidade ou
 * transporte nao declarados sempre ficam.
 */
class StreamHideRulesTest {

    private fun info(
        codes: Set<String> = emptySet(),
        multiAudio: Boolean = false,
        audioKind: SmartAudioKind = SmartAudioKind.UNKNOWN,
        resolution: SmartResolution? = null,
    ) = SmartStreamInfo(
        resolution = resolution,
        hdr = null,
        codec = null,
        audio = emptySet(),
        source = null,
        sizeBytes = null,
        instant = SmartInstant.YES,
        isLowQuality = false,
        languages = SmartStreamLanguages(codes = codes, multiAudio = multiAudio),
        audioKind = audioKind,
    )

    private fun stream(
        addonName: String = "King Cine",
        name: String? = "Dublado 1080p",
        url: String? = "https://example.com/video.m3u8",
    ) = StreamItem(
        name = name,
        url = url,
        addonName = addonName,
        addonId = "addon:test",
    )

    @Test
    fun onlyPortugueseHidesDeclaredNonPortuguese() {
        assertTrue(StreamVisibility.hiddenByOnlyPortuguese(info(codes = setOf("en"))))
        assertTrue(
            StreamVisibility.hiddenByOnlyPortuguese(
                info(codes = setOf("en", "hi"), audioKind = SmartAudioKind.ORIGINAL),
            ),
        )
    }

    @Test
    fun onlyPortugueseKeepsUnlabelledMultiAndPortugueseCards() {
        // Sem rotulo: nunca esconder sem prova.
        assertFalse(StreamVisibility.hiddenByOnlyPortuguese(info()))
        // MULTI/dual fica mesmo sem PT declarado.
        assertFalse(
            StreamVisibility.hiddenByOnlyPortuguese(info(codes = setOf("en", "hi"), multiAudio = true)),
        )
        assertFalse(StreamVisibility.hiddenByOnlyPortuguese(info(codes = setOf("pt", "en"))))
        // Cartao PT: Legendado com audio original EN continua acessivel em PT.
        assertFalse(
            StreamVisibility.hiddenByOnlyPortuguese(
                info(codes = setOf("en"), audioKind = SmartAudioKind.SUBTITLED),
            ),
        )
        assertFalse(
            StreamVisibility.hiddenByOnlyPortuguese(
                info(codes = setOf("en"), audioKind = SmartAudioKind.DUAL),
            ),
        )
        assertFalse(
            StreamVisibility.hiddenByOnlyPortuguese(
                info(codes = setOf("en"), audioKind = SmartAudioKind.DUBBED),
            ),
        )
    }

    @Test
    fun manualRulesHideByAddonQualityTransportAndText() {
        val target = stream()
        assertTrue(
            StreamVisibility.hiddenByRules(
                target,
                info(resolution = SmartResolution.FHD1080),
                StreamHideRules(addonNames = setOf("king cine")),
            ),
        )
        assertTrue(
            StreamVisibility.hiddenByRules(
                target,
                info(resolution = SmartResolution.FHD1080),
                StreamHideRules(qualities = setOf(SmartResolution.FHD1080)),
            ),
        )
        assertTrue(
            StreamVisibility.hiddenByRules(
                target,
                info(),
                StreamHideRules(transports = setOf(StreamTransportKind.HTTPS)),
            ),
        )
        assertTrue(
            StreamVisibility.hiddenByRules(
                stream(name = "Filme CAM 720p"),
                info(),
                StreamHideRules(nameContains = "cam"),
            ),
        )
    }

    @Test
    fun manualRulesKeepUndeclaredQualityAndTransport() {
        // Qualidade nao declarada nao esconde, mesmo com regra de qualidade.
        assertFalse(
            StreamVisibility.hiddenByRules(
                stream(),
                info(resolution = null),
                StreamHideRules(qualities = setOf(SmartResolution.SD)),
            ),
        )
        // Sem transporte classificavel (sem URL/torrent/debrid) nao esconde.
        assertFalse(
            StreamVisibility.hiddenByRules(
                stream(url = null),
                info(),
                StreamHideRules(transports = setOf(StreamTransportKind.HTTPS, StreamTransportKind.P2P)),
            ),
        )
        assertFalse(
            StreamVisibility.hiddenByRules(stream(), info(), StreamHideRules()),
        )
    }

    @Test
    fun partitionSeparatesVisibleFromHidden() {
        val settings = SmartStreamSettings(onlyPortuguese = true)
        val portuguese = stream(name = "Dublado")
        val english = stream(name = "English")
        val unlabelled = stream(name = "1080p")
        val infos = mapOf(
            portuguese to info(codes = setOf("pt")),
            english to info(codes = setOf("en")),
            unlabelled to info(),
        )
        val (visible, hidden) = StreamVisibility.partition(
            listOf(portuguese, english, unlabelled),
            settings,
        ) { infos.getValue(it) }
        assertEquals(listOf(portuguese, unlabelled), visible)
        assertEquals(listOf(english), hidden)
    }

    @Test
    fun filterHiddenGroupsShowsHiddenOnlyWithFlag() {
        val settings = SmartStreamSettings(
            hideRules = StreamHideRules(addonNames = setOf("King Cine")),
        )
        val group = AddonStreamGroup(
            addonName = "King Cine",
            addonId = "addon:test",
            streams = listOf(stream()),
        )
        val result = filterHiddenGroups(listOf(group), settings) { info() }
        assertEquals(1, result.hiddenCount)
        assertTrue(result.showingHiddenOnly)
        // Nao trava em lista vazia: mostra as escondidas com aviso.
        assertEquals(1, result.groups.single().streams.size)
    }

    @Test
    fun settingsRoundTripKeepsHideRulesWithSeparatorsInNames() {
        val settings = SmartStreamSettings(
            onlyPortuguese = true,
            hideRules = StreamHideRules(
                addonNames = setOf("Addon; Um=Teste, 100%"),
                qualities = setOf(SmartResolution.SD),
                transports = setOf(StreamTransportKind.P2P, StreamTransportKind.HTTP),
                nameContains = "hardsub;v2",
            ),
        )
        val decoded = SmartStreamSettingsRepository.decode(
            SmartStreamSettingsRepository.encode(settings),
        )
        assertTrue(decoded.onlyPortuguese)
        assertEquals(settings.hideRules, decoded.hideRules)
    }

    @Test
    fun audioKindFilterKeepsOnlyDubbedOrSubtitled() {
        val dubbed = StreamAudioKindFilter.DUBBED_ONLY
        assertFalse(StreamVisibility.hiddenByAudioKindFilter(info(audioKind = SmartAudioKind.DUBBED), dubbed))
        assertFalse(StreamVisibility.hiddenByAudioKindFilter(info(audioKind = SmartAudioKind.DUAL), dubbed))
        assertTrue(StreamVisibility.hiddenByAudioKindFilter(info(audioKind = SmartAudioKind.SUBTITLED), dubbed))
        assertTrue(StreamVisibility.hiddenByAudioKindFilter(info(audioKind = SmartAudioKind.UNKNOWN), dubbed))
        val subtitled = StreamAudioKindFilter.SUBTITLED_ONLY
        assertFalse(StreamVisibility.hiddenByAudioKindFilter(info(audioKind = SmartAudioKind.SUBTITLED), subtitled))
        assertTrue(StreamVisibility.hiddenByAudioKindFilter(info(audioKind = SmartAudioKind.DUAL), subtitled))
        assertFalse(StreamVisibility.hiddenByAudioKindFilter(info(), StreamAudioKindFilter.ANY))
    }

    @Test
    fun transportFilterKeepsOnlyDirectOrP2p() {
        val direct = StreamTransportFilter.DIRECT_ONLY
        assertFalse(StreamVisibility.hiddenByTransportFilter(stream(url = "https://example.com/v.m3u8"), direct))
        assertFalse(StreamVisibility.hiddenByTransportFilter(stream(url = "http://example.com/v.mp4"), direct))
        assertTrue(StreamVisibility.hiddenByTransportFilter(stream(url = null), direct))
        val p2p = StreamTransportFilter.P2P_ONLY
        assertTrue(StreamVisibility.hiddenByTransportFilter(stream(url = "https://example.com/v.m3u8"), p2p))
        assertFalse(StreamVisibility.hiddenByTransportFilter(stream(url = "https://example.com/v.m3u8"), StreamTransportFilter.ANY))
    }

    @Test
    fun settingsRoundTripKeepsAudioKindAndTransportFilters() {
        val settings = SmartStreamSettings(
            audioKindFilter = StreamAudioKindFilter.SUBTITLED_ONLY,
            transportFilter = StreamTransportFilter.P2P_ONLY,
        )
        val decoded = SmartStreamSettingsRepository.decode(
            SmartStreamSettingsRepository.encode(settings),
        )
        assertEquals(StreamAudioKindFilter.SUBTITLED_ONLY, decoded.audioKindFilter)
        assertEquals(StreamTransportFilter.P2P_ONLY, decoded.transportFilter)
        assertEquals(2, decoded.activeFilterCount)
        assertTrue(StreamVisibility.isActive(decoded))
    }

    @Test
    fun defaultsKeepCurrentBehaviour() {
        val settings = SmartStreamSettings()
        assertFalse(settings.onlyPortuguese)
        assertFalse(settings.hideRules.isActive)
        assertEquals(0, settings.activeFilterCount)
        val decoded = SmartStreamSettingsRepository.decode(null)
        assertFalse(StreamVisibility.isActive(decoded))
    }
}
