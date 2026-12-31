package com.nuvio.app.features.streams

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Perfis de qualidade (Enhanced f97ee7f/cde1036 adaptado): compressao so
 * dentro do score — grupo de audio, compatibilidade, prova, teto de Mbps
 * e Maior qualidade continuam mandando por fora dele.
 */
class SmartStreamRankingTest {
    private val movieSeconds = 145 * 60

    private fun device(memoryMb: Int = 7_680, onWifi: Boolean = true) = SmartDeviceProfile(
        screen = SmartScreenInfo(
            longSidePx = 2_622,
            shortSidePx = 1_206,
            hdrFormats = SmartHdr.entries.toSet(),
            hevcHardware = true,
            av1Hardware = true,
            decodes4k = true,
            externalDisplay = false,
            isTablet = false,
        ),
        onWifi = onWifi,
        memoryMb = memoryMb,
    )

    private fun stream(
        gb: Double?,
        resolution: SmartResolution? = SmartResolution.UHD4K,
        hdr: SmartHdr? = null,
        codec: SmartCodec? = SmartCodec.HEVC,
        audio: Set<SmartAudio> = emptySet(),
        source: SmartSource? = null,
        instant: SmartInstant = SmartInstant.YES,
        languages: Set<String> = emptySet(),
    ) = SmartStreamInfo(
        resolution = resolution,
        hdr = hdr,
        codec = codec,
        audio = audio,
        source = source,
        sizeBytes = gb?.let { (it * 1_000_000_000).toLong() },
        instant = instant,
        isLowQuality = false,
        languages = SmartStreamLanguages(languages, multiAudio = false),
    )

    private val lossless = setOf(SmartAudio.DTS_TRUEHD)
    private val remuxAtmos = stream(95.1, hdr = SmartHdr.DOLBY_VISION, audio = lossless + SmartAudio.ATMOS, source = SmartSource.REMUX)
    private val remux = stream(95.1, hdr = SmartHdr.DOLBY_VISION, audio = lossless, source = SmartSource.REMUX)
    private val hdr10 = stream(34.4, hdr = SmartHdr.HDR10, audio = lossless, source = SmartSource.BLURAY)
    private val unknown = stream(28.6)
    private val compressed = stream(5.54, hdr = SmartHdr.DOLBY_VISION, audio = setOf(SmartAudio.DOLBY_DIGITAL), source = SmartSource.WEBDL)
    private val reported = listOf(remuxAtmos, remux, hdr10, unknown, unknown, compressed)

    private fun best(
        streams: List<SmartStreamInfo>,
        profile: SmartQualityProfile,
        device: SmartDeviceProfile = device(),
        limit: SmartResolutionLimit = SmartResolutionLimit.AUTO,
        languages: List<String> = emptyList(),
        runtimeSeconds: Int = movieSeconds,
    ): SmartStreamInfo {
        val target = SmartStreamRanking
            .target(device, SmartStreamSettings(qualityProfile = profile, resolutionLimit = limit))
            .copy(languages = languages)
        return streams.maxBy { SmartStreamRanking.score(it, device, target, runtimeSeconds) }
    }

    @Test
    fun everyProfilePicksItsOwnStreamFromTheReportedList() {
        assertEquals(compressed, best(reported, SmartQualityProfile.EFFICIENCY))
        assertEquals(hdr10, best(reported, SmartQualityProfile.BALANCED))
        assertEquals(remuxAtmos, best(reported, SmartQualityProfile.MAXIMUM))
        assertEquals(hdr10, best(reported, SmartQualityProfile.BALANCED, runtimeSeconds = 120 * 60))
    }

    @Test
    fun balancedPrefersAGoodWebReleaseOverBothExtremes() {
        val web = stream(16.0, hdr = SmartHdr.DOLBY_VISION, audio = setOf(SmartAudio.DOLBY_DIGITAL), source = SmartSource.WEBDL)
        assertEquals(web, best(reported + web, SmartQualityProfile.BALANCED))
    }

    @Test
    fun savingMobileDataIgnoresTheProfile() {
        val mobile = device(onWifi = false)
        assertEquals(compressed, best(reported, SmartQualityProfile.MAXIMUM, device = mobile))
        val target = SmartStreamRanking.target(
            mobile,
            SmartStreamSettings(qualityProfile = SmartQualityProfile.MAXIMUM),
        )
        assertEquals(SmartQualityProfile.EFFICIENCY, target.profile)
    }

    @Test
    fun maximumStaysAwayFromHeavyFilesOnLimitedMemory() {
        val web = stream(16.0, hdr = SmartHdr.DOLBY_VISION, audio = setOf(SmartAudio.DOLBY_DIGITAL), source = SmartSource.WEBDL)
        assertEquals(web, best(reported + web, SmartQualityProfile.MAXIMUM, device = device(memoryMb = 4_096)))
    }

    @Test
    fun instantLanguageAndResolutionLimitStayAheadOfTheProfile() {
        SmartQualityProfile.entries.forEach { profile ->
            val instant = compressed.copy(sizeBytes = 16_000_000_000)
            assertEquals(instant, best(listOf(remuxAtmos.copy(instant = SmartInstant.NO), instant), profile))

            val spoken = instant.copy(languages = SmartStreamLanguages(setOf("id"), multiAudio = false))
            val foreign = remuxAtmos.copy(languages = SmartStreamLanguages(setOf("en"), multiAudio = false))
            assertEquals(spoken, best(listOf(foreign, spoken), profile, languages = listOf("id")))

            val fullHd = stream(8.0, resolution = SmartResolution.FHD1080, codec = SmartCodec.H264, source = SmartSource.WEBDL)
            assertEquals(fullHd, best(listOf(remuxAtmos, fullHd), profile, limit = SmartResolutionLimit.P1080))
        }
    }

    @Test
    fun theProfileIsSavedAndOlderSettingsStayBalanced() {
        val saved = SmartStreamSettingsRepository.encode(SmartStreamSettings(qualityProfile = SmartQualityProfile.MAXIMUM))
        assertTrue("quality=MAXIMUM" in saved)
        assertEquals(SmartQualityProfile.MAXIMUM, SmartStreamSettingsRepository.decode(saved).qualityProfile)
        assertEquals(SmartQualityProfile.BALANCED, SmartStreamSettingsRepository.decode("sort=BEST_MATCH;mobile=SAVE_DATA").qualityProfile)
        assertTrue(SmartStreamSettingsRepository.decode(null).qualityProfile == SmartQualityProfile.BALANCED)
        // Preferencia fixa igual limit/mobile: nao reseta com lembrar desligado.
        val notRemembered = SmartStreamSettingsRepository.encode(
            SmartStreamSettings(rememberChoices = false, qualityProfile = SmartQualityProfile.EFFICIENCY),
        )
        assertEquals(
            SmartQualityProfile.EFFICIENCY,
            SmartStreamSettingsRepository.decode(notRemembered).qualityProfile,
        )
    }

    @Test
    fun downloadCountsAreNotReadAsResolution() {
        assertEquals(SmartResolution.FHD1080, SmartStreamQuality.resolutionOf("1080p BluRay · ⇩ 3.4K"))
        assertEquals(SmartResolution.HD720, SmartStreamQuality.resolutionOf("720p · 👤 4K"))
        assertEquals(null, SmartStreamQuality.resolutionOf("70% match · ⇩ 14,4K"))
        listOf("Movie.1942.4K.x265", "Show.S01E05.4K.WEB-DL", "4K HDR", "⚡ 4K", "Film 2160p ⇩ 3.4K").forEach {
            assertEquals(SmartResolution.UHD4K, SmartStreamQuality.resolutionOf(it), it)
        }
    }

    @Test
    fun playBestComesFromTheListShownWithoutSinkingUnplayable() {
        fun item(name: String, addon: String, url: String? = "https://example.com/$name") =
            StreamItem(name = name, url = url, addonName = addon, addonId = addon)
        val big = item("Film 2160p HEVC Remux instant 90 GB", "a")
        val web = item("Film 1080p WEB-DL H264 instant 6 GB", "a")
        val cam = item("Film 1080p HDCAM instant 2 GB", "b")
        val small = item("Film 720p WEB-DL H264 instant 2 GB", "b")
        val broken = item("Film 2160p HEVC WEB-DL instant 16 GB", "b", url = null)
        val state = StreamsUiState(
            groups = listOf(
                AddonStreamGroup(addonName = "a", addonId = "a", streams = listOf(big, web)),
                AddonStreamGroup(addonName = "b", addonId = "b", streams = listOf(broken, cam, small)),
            ),
        )
        fun result(
            shown: StreamsUiState,
            settings: SmartStreamSettings,
        ) = SmartStreamRanking.compute(
            listState = shown,
            settings = settings,
            device = device(),
            debridEnabled = false,
            runtimeSeconds = movieSeconds,
        )
        val everything = SmartStreamSettings(filters = SmartStreamFilters(hideLowQuality = false))
        // Melhor = primeiro playable nao-lowQuality pelo BEST_MATCH da lista
        // exibida; a lista em si nao afunda quem nao toca.
        assertEquals(big, result(state, everything).best?.stream)
        assertEquals(broken, result(state, everything).sortedStreams?.first())
        assertEquals(web, result(state, SmartStreamSettings(filters = SmartStreamFilters(maxSizeGb = 10))).best?.stream)
        assertEquals(small, result(state.copy(selectedFilter = "b"), everything).best?.stream)
        // Modo Menor arquivo reordena a lista, nao a melhor.
        val smallest = result(state, everything.copy(sortMode = SmartSortMode.SMALLEST_FILE))
        assertEquals(small, smallest.sortedStreams?.first())
        assertEquals(big, smallest.best?.stream)
        // Empate total: fica quem chegou primeiro na lista exibida.
        val first = item("Film 1080p WEB-DL H264 instant 6 GB", "a", url = "https://example.com/first")
        val second = item("Film 1080p WEB-DL H264 instant 6 GB", "b", url = "https://example.com/second")
        val tied = StreamsUiState(
            groups = listOf(
                AddonStreamGroup(addonName = "a", addonId = "a", streams = listOf(first)),
                AddonStreamGroup(addonName = "b", addonId = "b", streams = listOf(second)),
            ),
        )
        assertEquals(first, result(tied, everything).best?.stream)
        // So lowQuality playable: ela mesma, sem travar sem melhor.
        val onlyCam = StreamsUiState(
            groups = listOf(AddonStreamGroup(addonName = "b", addonId = "b", streams = listOf(cam))),
        )
        assertEquals(cam, result(onlyCam, everything).best?.stream)
        // So escondida: lista mostra com aviso e a melhor e a escondida.
        val hiddenOnly = result(
            onlyCam.copy(groups = listOf(AddonStreamGroup(addonName = "a", addonId = "a", streams = listOf(web)))),
            everything.copy(hideRules = StreamHideRules(addonNames = setOf("a"))),
        )
        assertEquals(web, hiddenOnly.best?.stream)
        assertTrue(hiddenOnly.showingHiddenOnly)
        assertTrue(hiddenOnly.bestIsHidden)
    }

    @Test
    fun audioGroupStillBeatsMaximumProfile() {
        val dubbed = StreamItem(
            name = "Filme 720p WEB-DL H264 Dublado 2 GB",
            url = "https://example.com/dub.mkv",
            addonName = "a",
            addonId = "a",
        )
        val original = StreamItem(
            name = "Filme 2160p HEVC Remux Original 90 GB",
            url = "https://example.com/orig.mkv",
            addonName = "b",
            addonId = "b",
        )
        SmartQualityProfile.entries.forEach { profile ->
            val ranking = SmartStreamRanking.rankForAutoPlay(
                streams = listOf(original, dubbed),
                settings = SmartStreamSettings(qualityProfile = profile),
                device = device(),
                debridEnabled = false,
                runtimeSeconds = 120 * 60,
                measuredMbps = null,
                preferredLanguages = listOf("pt"),
            )
            assertEquals(dubbed, ranking.ranked.first().stream, profile.name)
        }
    }

    @Test
    fun provenBeatsDeclaredWithinSameQualityInEveryProfile() {
        val proven = stream(4.0, resolution = SmartResolution.FHD1080, codec = SmartCodec.H264)
            .copy(verifiedLines = 1080)
        val declared = stream(30.0, resolution = SmartResolution.FHD1080, codec = SmartCodec.HEVC)
        SmartQualityProfile.entries.forEach { profile ->
            val settings = SmartStreamSettings(qualityProfile = profile)
            val target = SmartStreamRanking.target(device(), settings).copy(languages = listOf("pt"))
            fun ranked(info: SmartStreamInfo, index: Int) = SmartRankedStream(
                stream = StreamItem(name = "x$index", url = "https://example.com/$index", addonName = "a", addonId = "a"),
                info = info,
                score = SmartStreamRanking.score(info, device(), target, movieSeconds),
                index = index,
            )
            val sorted = listOf(ranked(declared, 0), ranked(proven, 1))
                .sortedWith(SmartStreamRanking.comparator(settings, target, SmartSortMode.BEST_MATCH))
            assertEquals(proven, sorted.first().info, profile.name)
        }
    }

    @Test
    fun highestQualityOrderIsTheSameInEveryProfile() {
        val infos = listOf(
            stream(2.0, resolution = SmartResolution.HD720, codec = SmartCodec.H264),
            stream(90.0, resolution = SmartResolution.UHD4K, source = SmartSource.REMUX),
            stream(6.0, resolution = SmartResolution.FHD1080, codec = SmartCodec.H264)
                .copy(verifiedLines = 1080),
        )
        val orders = SmartQualityProfile.entries.map { profile ->
            val settings = SmartStreamSettings(qualityProfile = profile)
            val target = SmartStreamRanking.target(device(), settings)
            infos.mapIndexed { index, info ->
                SmartRankedStream(
                    stream = StreamItem(name = "x$index", url = "https://example.com/$index", addonName = "a", addonId = "a"),
                    info = info,
                    score = SmartStreamRanking.score(info, device(), target, movieSeconds),
                    index = index,
                )
            }.sortedWith(SmartStreamRanking.comparator(settings, target, SmartSortMode.HIGHEST_QUALITY))
                .map { it.info.effectiveLines }
        }
        assertEquals(listOf(2160, 1080, 720), orders.first())
        assertTrue(orders.all { it == orders.first() })
    }

    @Test
    fun mbpsCapStillBeatsMaximumProfile() {
        fun item(name: String, mbps: Double, url: String) = StreamItem(
            name = name,
            url = url,
            addonName = "a",
            addonId = "a",
            behaviorHints = StreamBehaviorHints(videoSize = (mbps * 337_500_000.0).toLong()),
        )
        val heavy = item("Filme 2160p Dublado", mbps = 40.0, url = "https://example.com/heavy.mkv")
        val fits = item("Filme 1080p Dublado", mbps = 8.0, url = "https://example.com/fits.mkv")
        val ranking = SmartStreamRanking.rankForAutoPlay(
            streams = listOf(heavy, fits),
            settings = SmartStreamSettings(
                qualityProfile = SmartQualityProfile.MAXIMUM,
                autoPlayMaxMbps = 10,
            ),
            device = device(),
            debridEnabled = false,
            runtimeSeconds = 45 * 60,
            measuredMbps = null,
            preferredLanguages = listOf("pt"),
        )
        assertEquals(fits, ranking.ranked.first().stream)
        assertFalse(ranking.capExceeded)
    }

    @Test
    fun runtimePrefersPlausibleEpisodeThenTitle() {
        val meta = MetaDetails(
            id = "tt1",
            type = "series",
            name = "Show",
            runtime = "50 min",
            videos = listOf(
                MetaVideo(id = "tt1:1:1", title = "E1", season = 1, episode = 1, runtime = 42),
                MetaVideo(id = "tt1:1:2", title = "E2", season = 1, episode = 2, runtime = 5_000),
                MetaVideo(id = "tt1:1:3", title = "E3", season = 1, episode = 3, runtime = 1),
            ),
        )
        assertEquals(42, meta.knownRuntimeMinutes("tt1:1:1", 1, 1))
        assertEquals(42, meta.knownRuntimeMinutes(null, 1, 1))
        // Fora da faixa plausivel 2-600: cai pro runtime do titulo.
        assertEquals(50, meta.knownRuntimeMinutes("tt1:1:2", 1, 2))
        assertEquals(50, meta.knownRuntimeMinutes("tt1:1:3", 1, 3))
        val noRuntime = meta.copy(runtime = null, videos = emptyList())
        assertEquals(null, noRuntime.knownRuntimeMinutes(null, null, null))
        // Sem meta em cache: tipico 45 episodio / 120 filme.
        assertEquals(45 * 60, smartRuntimeSeconds("series", null, null, 1, 1))
        assertEquals(120 * 60, smartRuntimeSeconds("movie", null, null, null, null))
    }
}
