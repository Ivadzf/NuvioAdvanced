package com.nuvio.app.features.livetv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LiveTvChannelOrganizerTest {

    private fun addonChannel(metaId: String = "band", name: String = "Band") = LiveTvChannel(
        id = "addon:https://example.com/manifest.json|tv|$metaId",
        name = name,
        streamUrl = "addon://123/tv/$metaId",
        group = "King Cine · Abertos",
        addonManifestUrl = "https://example.com/config-secreta/manifest.json",
        addonType = "tv",
        addonMetaId = metaId,
    )

    private fun m3uChannel(url: String, name: String = "Globo") = LiveTvChannel(
        id = "live:abc:0",
        name = name,
        streamUrl = url,
        group = "Abertos",
    )

    @Test
    fun addonKeyHidesManifestAndSurvivesConfigChange() {
        val key = liveTvChannelOrganizerKey(addonChannel())
        assertFalse(key.contains("secreta"))
        assertFalse(key.contains("example.com"))
        val moved = addonChannel().copy(
            addonManifestUrl = "https://other.example/manifest.json",
        )
        // Manifest diferente = addon diferente: chave muda de proposito.
        assertTrue(key != liveTvChannelOrganizerKey(moved))
        assertEquals(key, liveTvChannelOrganizerKey(addonChannel()))
    }

    @Test
    fun m3uKeyIgnoresTokenAndCredentialsButKeepsChannel() {
        val a = m3uChannel("https://user:pass@cdn.example/live/joao/segredo/globo.ts?token=aaa")
        val b = m3uChannel("https://cdn.example/live/maria/outra/globo.ts?token=bbb")
        assertEquals(liveTvChannelOrganizerKey(a), liveTvChannelOrganizerKey(b))
        val other = m3uChannel("https://cdn.example/live/joao/segredo/band.ts")
        assertTrue(liveTvChannelOrganizerKey(a) != liveTvChannelOrganizerKey(other))
        val normalized = normalizeLiveTvChannelUrlForKey(a.streamUrl)
        assertFalse(normalized.contains("segredo"))
        assertFalse(normalized.contains("joao"))
        assertFalse(normalized.contains("token"))
    }

    @Test
    fun xtreamAndStalkerUseProviderId() {
        val xtream = LiveTvChannel(
            id = "xtream:42",
            name = "SBT",
            streamUrl = "https://panel.example/live/u/p/42.ts",
        )
        assertEquals("xtream:42", liveTvChannelOrganizerKey(xtream))
        val stalker = xtream.copy(id = "stalker:7")
        assertEquals("stalker:7", liveTvChannelOrganizerKey(stalker))
    }

    @Test
    fun noOrganizationReturnsSameList() {
        val channels = listOf(addonChannel(), m3uChannel("https://cdn.example/a.ts"))
        assertSame(
            channels,
            applyLiveTvChannelOrganization(channels, LiveTvChannelOrganizerState(), false),
        )
    }

    @Test
    fun hiddenLeavesListAndCustomCategoryBecomesGroup() {
        val band = addonChannel()
        val globo = m3uChannel("https://cdn.example/globo.ts")
        var state = LiveTvChannelOrganizerState()
            .withCategory("Meus", nowMillis = 1_000L)
        val categoryId = state.categories.single().id
        state = state
            .withEntry(band) { it.copy(isHidden = true) }
            .withEntry(globo) { it.copy(categoryId = categoryId, number = 5) }
        val visible = applyLiveTvChannelOrganization(listOf(band, globo), state, false)
        assertEquals(listOf("Globo"), visible.map { it.name })
        assertEquals("Meus", visible.single().group)
        val showingHidden = applyLiveTvChannelOrganization(listOf(band, globo), state, true)
        assertEquals(2, showingHidden.size)
        // Apagar a categoria devolve o grupo original e limpa a entrada
        // que so tinha categoria (numero fica).
        val without = state.withoutCategory(categoryId)
        assertTrue(without.categories.isEmpty())
        assertEquals(5, without.entryFor(globo)?.number)
        assertNull(without.entryFor(globo)?.categoryId)
    }

    @Test
    fun groupedCopiesShareOrganization() {
        val copyA = m3uChannel("https://a.example/band.ts", name = "Band")
        val copyB = m3uChannel("https://b.example/band.ts", name = "Band HD")
            .copy(id = "live:def:1")
        val grouped = copyA.copy(alternates = listOf(copyB))
        val state = LiveTvChannelOrganizerState()
            .withEntry(grouped) { it.copy(number = 13) }
        // Agrupado e cada copia solta enxergam a mesma organizacao.
        assertEquals(13, state.entryFor(grouped)?.number)
        assertEquals(13, state.entryFor(copyA)?.number)
        assertEquals(13, state.entryFor(copyB)?.number)
    }

    @Test
    fun numberOrderFirstThenFallback() {
        val a = addonChannel("a", "Alpha")
        val b = addonChannel("b", "Beta")
        val c = addonChannel("c", "Gamma")
        val state = LiveTvChannelOrganizerState()
            .withEntry(c) { it.copy(number = 2) }
            .withEntry(a) { it.copy(number = 10) }
        val sorted = sortLiveTvChannelsByNumber(
            channels = listOf(a, b, c),
            organizer = state,
            fallback = compareBy { it.name.lowercase() },
        )
        assertEquals(listOf("Gamma", "Alpha", "Beta"), sorted.map { it.name })
        // Sem numero nenhum, ordem atual intacta.
        val plain = sortLiveTvChannelsByNumber(
            channels = listOf(b, a),
            organizer = LiveTvChannelOrganizerState(),
            fallback = compareBy { it.name.lowercase() },
        )
        assertEquals(listOf("Alpha", "Beta"), plain.map { it.name })
    }

    @Test
    fun organizerBlobRoundTrip() {
        val band = addonChannel()
        var state = LiveTvChannelOrganizerState().withCategory("Filmes | Ação", 2_000L)
        val categoryId = state.categories.single().id
        state = state.withEntry(band) {
            it.copy(isHidden = true, number = 7, categoryId = categoryId)
        }
        val decoded = decodeLiveTvChannelOrganizer(encodeLiveTvChannelOrganizer(state))
        assertEquals(state.categories, decoded.categories)
        assertEquals(state.entries, decoded.entries)
        assertEquals(
            LiveTvChannelOrganizerState(),
            decodeLiveTvChannelOrganizer("lixo\nch\tquebrado"),
        )
    }

    @Test
    fun soundBlobRoundTripAndTrackPreference() {
        val band = addonChannel()
        val state = LiveTvChannelSoundState().withEntry(band) {
            it.copy(
                volumePercent = 250,
                audioLanguage = "por",
                audioLabel = "Português",
                audioTrackId = "audio-2",
            )
        }
        // Volume clampa em 200.
        assertEquals(200, state.entryFor(band)?.volumePercent)
        val decoded = decodeLiveTvChannelSound(encodeLiveTvChannelSound(state))
        assertEquals(state.entries, decoded.entries)

        val tracks = listOf(
            LiveTvAudioTrackOption(0, "audio-1", "English", "eng"),
            LiveTvAudioTrackOption(1, "audio-2", "Português", "por"),
            LiveTvAudioTrackOption(2, "audio-3", "Português", "por"),
        )
        assertEquals(1, preferredLiveTvAudioTrackIndex(state.entryFor(band), tracks))
        val byLanguage = state.entryFor(band)?.copy(audioTrackId = null, audioLabel = null)
        assertEquals(1, preferredLiveTvAudioTrackIndex(byLanguage, tracks))
        val noMatch = state.entryFor(band)?.copy(
            audioTrackId = "x",
            audioLabel = "Alemão",
            audioLanguage = "deu",
        )
        assertNull(preferredLiveTvAudioTrackIndex(noMatch, tracks))
        assertNull(preferredLiveTvAudioTrackIndex(null, tracks))
    }
}
