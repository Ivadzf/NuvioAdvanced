package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Frente 4: autoplay ciente da conexão. Teto/regras são preferência na
 * ordenação, nunca exclusão — sem fonte que caiba, a menor que serve
 * toca e o ranking marca capExceeded pra quem chama avisar.
 */
class ConnectionAwareAutoPlayTest {

    private val device = SmartDeviceProfile(
        screen = SmartScreenInfo(
            longSidePx = 2400,
            shortSidePx = 1080,
            hdrFormats = emptySet(),
            hevcHardware = true,
            av1Hardware = false,
            decodes4k = true,
            externalDisplay = false,
            isTablet = false,
        ),
        onWifi = true,
        memoryMb = 8192,
    )

    // Episódio: runtime típico 45 min. bytes = Mbps * 337_500_000.
    private fun stream(
        name: String,
        mbps: Double?,
        addonName: String = "King Cine",
        url: String = "https://example.com/${name.hashCode()}.mkv",
    ) = StreamItem(
        name = name,
        url = url,
        addonName = addonName,
        addonId = addonName.lowercase().replace(' ', '-'),
        behaviorHints = StreamBehaviorHints(
            videoSize = mbps?.let { (it * 337_500_000.0).toLong() },
        ),
    )

    private fun rank(
        streams: List<StreamItem>,
        settings: SmartStreamSettings,
        measuredMbps: Double? = null,
    ) = SmartStreamRanking.rankForAutoPlay(
        streams = streams,
        settings = settings,
        device = device,
        debridEnabled = false,
        runtimeSeconds = 45 * 60,
        measuredMbps = measuredMbps,
        preferredLanguages = listOf("pt"),
    )

    @Test
    fun capPrefersSourceThatFitsWithinSameAudioGroup() {
        val heavy = stream("Filme 2160p Dublado", mbps = 40.0, url = "https://example.com/heavy.mkv")
        val fits = stream("Filme 1080p Dublado", mbps = 8.0, url = "https://example.com/fits.mkv")
        val ranking = rank(listOf(heavy, fits), SmartStreamSettings(autoPlayMaxMbps = 10))
        assertEquals(fits, ranking.ranked.first().stream)
        assertFalse(ranking.capExceeded)
        assertEquals(10.0, ranking.capMbps)
    }

    @Test
    fun audioGroupStillBeatsCap() {
        // Áudio primeiro é regra vigente: dublado que estoura o teto segue
        // na frente de legendado que cabe, e o aviso marca o estouro.
        val dubbedHeavy = stream("Filme 2160p Dublado", mbps = 40.0, url = "https://example.com/dub.mkv")
        val subtitledFits = stream("Filme 720p Legendado", mbps = 4.0, url = "https://example.com/sub.mkv")
        val ranking = rank(listOf(subtitledFits, dubbedHeavy), SmartStreamSettings(autoPlayMaxMbps = 10))
        assertEquals(dubbedHeavy, ranking.ranked.first().stream)
        assertTrue(ranking.capExceeded)
    }

    @Test
    fun noneFitsPicksSmallestThatServesAndFlags() {
        val biggest = stream("Filme 2160p Dublado", mbps = 40.0, url = "https://example.com/a.mkv")
        val smallest = stream("Filme 1080p Dublado", mbps = 20.0, url = "https://example.com/b.mkv")
        val unknown = stream("Filme 720p Dublado", mbps = null, url = "https://example.com/c.mkv")
        val ranking = rank(
            listOf(biggest, unknown, smallest),
            SmartStreamSettings(autoPlayMaxMbps = 10),
        )
        // Menor conhecida que serve primeiro; desconhecido não vira número.
        assertEquals(smallest, ranking.ranked.first().stream)
        assertTrue(ranking.capExceeded)
        assertEquals(3, ranking.ranked.size)
    }

    @Test
    fun unknownSizeSitsBetweenFitsAndExceeds() {
        val exceeds = stream("Filme 2160p Dublado", mbps = 40.0, url = "https://example.com/x.mkv")
        val unknown = stream("Filme 1080p Dublado", mbps = null, url = "https://example.com/y.mkv")
        val ranking = rank(listOf(exceeds, unknown), SmartStreamSettings(autoPlayMaxMbps = 10))
        assertEquals(unknown, ranking.ranked.first().stream)
        assertFalse(ranking.capExceeded)
    }

    @Test
    fun measuredSpeedCapsAtEightyFivePercentOnlyWhenEnabled() {
        val settings = SmartStreamSettings(autoPlayUseMeasuredSpeed = true)
        assertEquals(17.0, effectiveAutoPlayCapMbps(settings, measuredMbps = 20.0))
        assertNull(effectiveAutoPlayCapMbps(settings, measuredMbps = null))
        assertNull(
            effectiveAutoPlayCapMbps(
                SmartStreamSettings(autoPlayUseMeasuredSpeed = false),
                measuredMbps = 20.0,
            ),
        )
        // Teto configurado menor ganha da medição; maior perde pra ela.
        assertEquals(
            10.0,
            effectiveAutoPlayCapMbps(settings.copy(autoPlayMaxMbps = 10), measuredMbps = 20.0),
        )
        assertEquals(
            17.0,
            effectiveAutoPlayCapMbps(settings.copy(autoPlayMaxMbps = 40), measuredMbps = 20.0),
        )
    }

    @Test
    fun dubbedOnlyPutsDubbedFirstButNeverExcludes() {
        val subtitled = stream("Filme 2160p Legendado", mbps = 8.0, url = "https://example.com/s.mkv")
        val dubbed = stream("Filme 720p Dublado", mbps = 4.0, url = "https://example.com/d.mkv")
        val ranking = rank(listOf(subtitled, dubbed), SmartStreamSettings(autoPlayDubbedOnly = true))
        assertEquals(dubbed, ranking.ranked.first().stream)
        assertEquals(2, ranking.ranked.size)
    }

    @Test
    fun qualityRangeAndPreferredAddonArePreferences() {
        val uhd = stream("Filme 2160p Dublado", mbps = 8.0, addonName = "Outro", url = "https://example.com/u.mkv")
        val fullHd = stream("Filme 1080p Dublado", mbps = 8.0, addonName = "King Cine", url = "https://example.com/f.mkv")
        val byRange = rank(listOf(uhd, fullHd), SmartStreamSettings(autoPlayMaxLines = 1080))
        assertEquals(fullHd, byRange.ranked.first().stream)
        val byAddon = rank(listOf(uhd, fullHd), SmartStreamSettings(addonPriority = listOf("King Cine")))
        assertEquals(fullHd, byAddon.ranked.first().stream)
        assertEquals(2, byAddon.ranked.size)
    }

    @Test
    fun defaultsKeepCurrentBehaviour() {
        val settings = SmartStreamSettings()
        assertFalse(settings.autoPlayRulesActive(measuredMbps = 50.0))
        val heavy = stream("Filme 2160p Dublado", mbps = 40.0, url = "https://example.com/h.mkv")
        val light = stream("Filme 720p Dublado", mbps = 4.0, url = "https://example.com/l.mkv")
        val ranking = rank(listOf(light, heavy), settings, measuredMbps = 50.0)
        assertEquals(heavy, ranking.ranked.first().stream)
        assertNull(ranking.capMbps)
        assertFalse(ranking.capExceeded)
    }

    @Test
    fun settingsRoundTripConnectionRules() {
        val settings = SmartStreamSettings(
            autoPlayMaxMbps = 15,
            autoPlayUseMeasuredSpeed = true,
            autoPlayDubbedOnly = true,
            autoPlayMinLines = 720,
            autoPlayMaxLines = 1080,
        )
        val decoded = SmartStreamSettingsRepository.decode(
            SmartStreamSettingsRepository.encode(settings),
        )
        assertEquals(15, decoded.autoPlayMaxMbps)
        assertTrue(decoded.autoPlayUseMeasuredSpeed)
        assertTrue(decoded.autoPlayDubbedOnly)
        assertEquals(720, decoded.autoPlayMinLines)
        assertEquals(1080, decoded.autoPlayMaxLines)
    }

    @Test
    fun storeKeepsFreshPeakAndIgnoresGarbage() {
        ConnectionSpeedStore.resetForTest()
        assertNull(ConnectionSpeedStore.measuredMbps())
        ConnectionSpeedStore.recordPlaybackBytesPerSecond(1_000_000L) // 8 Mbps
        ConnectionSpeedStore.recordPlaybackBytesPerSecond(500_000L) // pico fica
        ConnectionSpeedStore.recordSpeedTestMbps(-3.0)
        assertEquals(8.0, ConnectionSpeedStore.measuredMbps())
        ConnectionSpeedStore.recordSpeedTestMbps(25.0)
        assertEquals(25.0, ConnectionSpeedStore.measuredMbps())
        ConnectionSpeedStore.resetForTest()
    }
}
