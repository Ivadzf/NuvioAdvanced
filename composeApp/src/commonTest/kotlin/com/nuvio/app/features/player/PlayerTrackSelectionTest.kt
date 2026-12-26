package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PlayerTrackSelectionTest {

    @Test
    fun forcedSelectionUsesPrimaryPreferredLanguageInsteadOfTrackOrder() {
        val tracks = listOf(
            subtitleTrack(index = 0, language = "ja", isForced = true),
            subtitleTrack(index = 1, language = "en", isForced = false),
            subtitleTrack(index = 2, language = "en", isForced = true),
        )

        val selectedIndex = findPreferredSubtitleTrackIndex(
            tracks = tracks,
            targets = listOf("en"),
            mode = SubtitleAutoSelectionMode.FORCED_ONLY,
            selectedAudioTrack = audioTrack(language = "en"),
        )

        assertEquals(2, selectedIndex)
    }

    @Test
    fun matchingAudioUsesForcedOnlyPrimarySubtitleTarget() {
        val plan = assertNotNull(
            resolveSubtitleAutoSelectionPlan(
                selectedAudioTrack = audioTrack(language = "en"),
                preferredAudioTargets = listOf("en"),
                preferredSubtitleTargets = listOf("en", "fr"),
                useForcedSubtitles = true,
            ),
        )

        assertEquals(listOf("en"), plan.targets)
        assertEquals(SubtitleAutoSelectionMode.FORCED_ONLY, plan.mode)
    }

    @Test
    fun forcedSelectionRejectsTracksOutsidePreferredLanguages() {
        val tracks = listOf(
            subtitleTrack(index = 0, language = "ja", isForced = true),
            subtitleTrack(index = 1, language = "en", isForced = false),
        )

        val selectedIndex = findPreferredSubtitleTrackIndex(
            tracks = tracks,
            targets = listOf("en"),
            mode = SubtitleAutoSelectionMode.FORCED_ONLY,
            selectedAudioTrack = audioTrack(language = "en"),
        )

        assertEquals(-1, selectedIndex)
    }

    @Test
    fun differentAudioUsesNormalPreferredSubtitles() {
        val tracks = listOf(
            subtitleTrack(index = 0, language = "en", isForced = true),
            subtitleTrack(index = 1, language = "en", isForced = false),
        )
        val plan = assertNotNull(
            resolveSubtitleAutoSelectionPlan(
                selectedAudioTrack = audioTrack(language = "ja"),
                preferredAudioTargets = listOf("ja"),
                preferredSubtitleTargets = listOf("en", "fr"),
                useForcedSubtitles = true,
            ),
        )

        val selectedIndex = findPreferredSubtitleTrackIndex(
            tracks = tracks,
            targets = plan.targets,
            mode = plan.mode,
            selectedAudioTrack = audioTrack(language = "ja"),
        )

        assertEquals(SubtitleAutoSelectionMode.NORMAL_ONLY, plan.mode)
        assertEquals(1, selectedIndex)
    }

    @Test
    fun audioMatchingOnlySecondarySubtitleTargetUsesNormalSubtitles() {
        val plan = assertNotNull(
            resolveSubtitleAutoSelectionPlan(
                selectedAudioTrack = audioTrack(language = "fr"),
                preferredAudioTargets = listOf("fr"),
                preferredSubtitleTargets = listOf("en", "fr"),
                useForcedSubtitles = true,
            ),
        )

        assertEquals(listOf("en", "fr"), plan.targets)
        assertEquals(SubtitleAutoSelectionMode.NORMAL_ONLY, plan.mode)
    }

    @Test
    fun forcedToggleOffExcludesForcedTracks() {
        val tracks = listOf(
            subtitleTrack(index = 0, language = "en", isForced = true),
            subtitleTrack(index = 1, language = "en", isForced = false),
        )
        val plan = assertNotNull(
            resolveSubtitleAutoSelectionPlan(
                selectedAudioTrack = audioTrack(language = "en"),
                preferredAudioTargets = listOf("en"),
                preferredSubtitleTargets = listOf("en"),
                useForcedSubtitles = false,
            ),
        )

        val selectedIndex = findPreferredSubtitleTrackIndex(
            tracks = tracks,
            targets = plan.targets,
            mode = plan.mode,
        )

        assertEquals(SubtitleAutoSelectionMode.NORMAL_ONLY, plan.mode)
        assertEquals(1, selectedIndex)
    }

    @Test
    fun forcedToggleOffRejectsForcedOnlyTrackList() {
        val selectedIndex = findPreferredSubtitleTrackIndex(
            tracks = listOf(subtitleTrack(index = 0, language = "en", isForced = true)),
            targets = listOf("en"),
            mode = SubtitleAutoSelectionMode.NORMAL_ONLY,
        )

        assertEquals(-1, selectedIndex)
    }

    @Test
    fun forcedModeWithoutSubtitleTargetUsesMatchingSelectedAudioLanguage() {
        val plan = assertNotNull(
            resolveSubtitleAutoSelectionPlan(
                selectedAudioTrack = audioTrack(language = "ja"),
                preferredAudioTargets = listOf("ja"),
                preferredSubtitleTargets = emptyList(),
                useForcedSubtitles = true,
            ),
        )

        assertEquals(listOf("ja"), plan.targets)
        assertEquals(SubtitleAutoSelectionMode.FORCED_ONLY, plan.mode)
    }

    @Test
    fun forcedModeWaitsUntilSelectedAudioIsKnown() {
        val plan = resolveSubtitleAutoSelectionPlan(
            selectedAudioTrack = null,
            preferredAudioTargets = listOf("en"),
            preferredSubtitleTargets = listOf("en"),
            useForcedSubtitles = true,
        )

        assertNull(plan)
    }

    @Test
    fun resolvesSelectedAudioLanguageFromTrackLabel() {
        val target = resolveAudioTrackLanguageTarget(
            AudioTrack(
                index = 0,
                id = "audio-0",
                label = "English Original",
                language = null,
                isSelected = true,
            ),
        )

        assertEquals("en", target)
    }

    @Test
    fun forcedSelectionMatchesSubtitleLanguageFromTrackLabel() {
        val selectedIndex = findPreferredSubtitleTrackIndex(
            tracks = listOf(
                subtitleTrack(
                    index = 0,
                    language = null,
                    label = "English Forced",
                    isForced = true,
                ),
            ),
            targets = listOf("en"),
            mode = SubtitleAutoSelectionMode.FORCED_ONLY,
            selectedAudioTrack = audioTrack(language = "en"),
        )

        assertEquals(0, selectedIndex)
    }

    @Test
    fun forcedSelectionRequiresMatchingSelectedAudioLanguage() {
        val tracks = listOf(
            subtitleTrack(index = 0, language = "en", isForced = true),
        )

        assertEquals(
            -1,
            findPreferredSubtitleTrackIndex(
                tracks = tracks,
                targets = listOf("en"),
                mode = SubtitleAutoSelectionMode.FORCED_ONLY,
                selectedAudioTrack = null,
            ),
        )
        assertEquals(
            -1,
            findPreferredSubtitleTrackIndex(
                tracks = tracks,
                targets = listOf("en"),
                mode = SubtitleAutoSelectionMode.FORCED_ONLY,
                selectedAudioTrack = audioTrack(language = "ja"),
            ),
        )
        assertEquals(
            0,
            findPreferredSubtitleTrackIndex(
                tracks = tracks,
                targets = listOf("en"),
                mode = SubtitleAutoSelectionMode.FORCED_ONLY,
                selectedAudioTrack = audioTrack(language = "en"),
            ),
        )
    }

    @Test
    fun genericPortugueseAudioActivatesForcedForBrazilianTarget() {
        val plan = assertNotNull(
            resolveSubtitleAutoSelectionPlan(
                selectedAudioTrack = audioTrack(language = "pt"),
                preferredAudioTargets = listOf("pt"),
                preferredSubtitleTargets = listOf("pt-br"),
                useForcedSubtitles = true,
            ),
        )

        assertEquals(listOf("pt-br"), plan.targets)
        assertEquals(SubtitleAutoSelectionMode.FORCED_ONLY, plan.mode)
    }

    @Test
    fun europeanPortugueseTargetDoesNotSelectBrazilianTrack() {
        val selectedIndex = findPreferredSubtitleTrackIndex(
            tracks = listOf(
                subtitleTrack(
                    index = 0,
                    language = "pt",
                    label = "Portuguese (Brazil)",
                    isForced = false,
                ),
            ),
            targets = listOf("pt"),
            mode = SubtitleAutoSelectionMode.NORMAL_ONLY,
        )

        assertEquals(-1, selectedIndex)
    }

    @Test
    fun forcedRestoreSkipsNonForcedLanguageFallback() {
        val selectedIndex = findPersistedSubtitleTrackIndex(
            tracks = listOf(
                subtitleTrack(index = 0, language = "en", isForced = false),
                subtitleTrack(index = 1, language = "en", isForced = true),
            ),
            preference = PersistedPlayerTrackPreference(
                subtitleType = PersistedSubtitleSelectionType.INTERNAL,
                subtitleLanguage = "en",
                subtitleIsForced = true,
            ),
        )

        assertEquals(1, selectedIndex)
    }

    @Test
    fun forcedAddonMatchIgnoresRegularTranslationAddons() {
        val regular = addonSubtitle(id = "english", language = "en")
        val forced = addonSubtitle(
            id = "english-forced",
            language = "en",
            url = "https://example.com/en.forced.srt",
        )

        assertEquals(false, addonSubtitleIsForced(regular))
        assertEquals(true, addonSubtitleIsForced(forced))
        assertEquals(true, addonSubtitleMatchesLanguage(forced, "en"))
        assertEquals(true, addonSubtitleMatchesSelectedAudioLanguage(forced, audioTrack(language = "en")))
        assertEquals(false, addonSubtitleMatchesSelectedAudioLanguage(forced, audioTrack(language = "ja")))
    }

    @Test
    fun preferredOnlyFilteringRemovesNonPreferredAddons() {
        val subtitles = listOf(
            addonSubtitle(id = "english", language = "en"),
            addonSubtitle(id = "japanese", language = "ja"),
        )
        val settings = PlayerSettingsUiState(
            preferredSubtitleLanguage = "en",
            subtitleStyle = SubtitleStyleState.DEFAULT.copy(showOnlyPreferredLanguages = true),
        )

        val visibleSubtitles = filterAddonSubtitlesForSettings(
            subtitles = subtitles,
            settings = settings,
        )

        assertEquals(listOf("english"), visibleSubtitles.map { it.id })
    }

    @Test
    fun preferredOnlyFilteringKeepsSubtitlesWithoutALanguage() {
        val subtitles = listOf(
            addonSubtitle(id = "english", language = "en"),
            addonSubtitle(id = "japanese", language = "ja"),
            addonSubtitle(id = "untagged", language = ""),
            addonSubtitle(id = "undetermined", language = "und"),
        )
        val settings = PlayerSettingsUiState(
            preferredSubtitleLanguage = "en",
            subtitleStyle = SubtitleStyleState.DEFAULT.copy(showOnlyPreferredLanguages = true),
        )

        val visibleSubtitles = filterAddonSubtitlesForSettings(subtitles = subtitles, settings = settings)

        assertEquals(listOf("english", "untagged", "undetermined"), visibleSubtitles.map { it.id })
    }

    @Test
    fun preferredOnlyFilteringIsOffWithoutAPreferredLanguage() {
        val subtitles = listOf(
            addonSubtitle(id = "english", language = "en"),
            addonSubtitle(id = "japanese", language = "ja"),
        )
        val settings = PlayerSettingsUiState(
            preferredSubtitleLanguage = SubtitleLanguageOption.NONE,
            secondaryPreferredSubtitleLanguage = null,
            subtitleStyle = SubtitleStyleState.DEFAULT.copy(showOnlyPreferredLanguages = true),
        )

        val visibleSubtitles = filterAddonSubtitlesForSettings(subtitles = subtitles, settings = settings)

        assertEquals(listOf("english", "japanese"), visibleSubtitles.map { it.id })
        assertEquals(false, hasPreferredSubtitleLanguage(SubtitleLanguageOption.NONE, null))
        assertEquals(true, hasPreferredSubtitleLanguage(SubtitleLanguageOption.NONE, "fr"))
    }

    @Test
    fun forcedToggleKeepsPreferredLanguagesForAddonFiltering() {
        val subtitles = listOf(
            addonSubtitle(id = "japanese", language = "ja"),
            addonSubtitle(id = "french", language = "fr"),
            addonSubtitle(id = "english", language = "en"),
        )
        val settings = PlayerSettingsUiState(
            preferredSubtitleLanguage = "en",
            secondaryPreferredSubtitleLanguage = "fr",
            subtitleStyle = SubtitleStyleState.DEFAULT.copy(
                useForcedSubtitles = true,
                showOnlyPreferredLanguages = true,
            ),
        )

        val visibleSubtitles = filterAddonSubtitlesForSettings(
            subtitles = subtitles,
            settings = settings,
        )

        assertEquals(listOf("french", "english"), visibleSubtitles.map { it.id })
    }

    private fun audioTrack(language: String?) = AudioTrack(
        index = 0,
        id = "audio-0",
        label = language ?: "Audio",
        language = language,
        isSelected = true,
    )

    private fun subtitleTrack(
        index: Int,
        language: String?,
        label: String = "Track $index",
        isForced: Boolean,
    ) = SubtitleTrack(
        index = index,
        id = "track-$index",
        label = label,
        language = language,
        isForced = isForced,
    )

    @Test
    fun persistedAddonSubtitleMatchesStableIdWhenUrlChanges() {
        val subtitles = listOf(
            addonSubtitle(id = "pl-first", language = "pol", url = "https://example.com/e2/a.srt"),
            addonSubtitle(id = "pl-second", language = "pol", url = "https://example.com/e2/b.srt"),
        )
        val preference = PersistedPlayerTrackPreference(
            subtitleType = PersistedSubtitleSelectionType.ADDON,
            subtitleLanguage = "pol",
            subtitleName = "Polish",
            addonSubtitleId = "pl-second",
            addonSubtitleUrl = "https://example.com/e1/b.srt",
            addonSubtitleAddonName = "Addon",
        )

        assertEquals("pl-second", findPersistedAddonSubtitle(subtitles, preference)?.id)
    }

    @Test
    fun audioAutoSelectionSkipsCommentaryInPreferredLanguage() {
        val tracks = listOf(
            AudioTrack(index = 0, id = "a0", label = "English (Director's Commentary)", language = "en", isSelected = true),
            AudioTrack(index = 1, id = "a1", label = "English 5.1", language = "en"),
        )
        assertEquals(1, findPreferredAudioTrackIndexAvoidingCommentary(tracks, listOf("en")))
    }

    @Test
    fun audioAutoSelectionSkipsSelectedDescriptiveTrack() {
        val tracks = listOf(
            AudioTrack(index = 0, id = "a0", label = "Audio Description", language = "en", isSelected = true),
            AudioTrack(index = 1, id = "a1", label = "English", language = "en"),
        )
        assertEquals(1, findPreferredAudioTrackIndexAvoidingCommentary(tracks, emptyList()))
    }

    @Test
    fun audioAutoSelectionKeepsCommentaryWhenItIsTheOnlyOption() {
        val tracks = listOf(
            AudioTrack(index = 0, id = "a0", label = "Commentary", language = "en", isSelected = true),
            AudioTrack(index = 1, id = "a1", label = "Comentário do diretor", language = "pt"),
        )
        assertEquals(-1, findPreferredAudioTrackIndexAvoidingCommentary(tracks, listOf("en")))
    }

    @Test
    fun audioAutoSelectionDoesNotInterveneWithoutCommentary() {
        val tracks = listOf(
            AudioTrack(index = 0, id = "a0", label = "Director's Cut 5.1", language = "en", isSelected = true),
            AudioTrack(index = 1, id = "a1", label = "English 2.0", language = "en"),
        )
        assertEquals(-1, findPreferredAudioTrackIndexAvoidingCommentary(tracks, listOf("en")))
    }

    @Test
    fun subtitleAutoSelectionSkipsSignsAndForcedWhenNormalExists() {
        val tracks = listOf(
            subtitleTrack(index = 0, language = "en", label = "Signs & Songs", isForced = false),
            subtitleTrack(index = 1, language = "en", label = "English Forced", isForced = true),
            subtitleTrack(index = 2, language = "en", label = "English", isForced = false),
        )
        assertEquals(
            2,
            findPreferredSubtitleTrackIndex(tracks, listOf("en"), SubtitleAutoSelectionMode.NORMAL_ONLY),
        )
    }

    @Test
    fun subtitleAutoSelectionUsesForcedOnlyWhenItIsTheOnlyOption() {
        val tracks = listOf(
            subtitleTrack(index = 0, language = "en", label = "English (Only Foreign Parts)", isForced = false),
        )
        assertEquals(
            0,
            findPreferredSubtitleTrackIndex(
                tracks,
                listOf("en"),
                SubtitleAutoSelectionMode.NORMAL_ONLY,
                allowForcedAsOnlyOption = true,
            ),
        )
        assertEquals(
            -1,
            findPreferredSubtitleTrackIndex(
                tracks,
                listOf("en"),
                SubtitleAutoSelectionMode.NORMAL_ONLY,
                allowForcedAsOnlyOption = false,
            ),
        )
    }

    @Test
    fun subtitleAutoSelectionPrefersNormalSecondaryOverSignsPrimary() {
        val tracks = listOf(
            subtitleTrack(index = 0, language = "pt", label = "Português (Signs)", isForced = false),
            subtitleTrack(index = 1, language = "en", label = "English", isForced = false),
        )
        assertEquals(
            1,
            findPreferredSubtitleTrackIndex(tracks, listOf("pt", "en"), SubtitleAutoSelectionMode.NORMAL_ONLY),
        )
    }

    @Test
    fun addonSubtitleNonDefaultClassification() {
        val signs = AddonSubtitle(
            id = "s1", url = "https://example.com/s1.srt", language = "en",
            display = "English Signs & Songs", addonName = "Addon",
        )
        val normal = AddonSubtitle(
            id = "s2", url = "https://example.com/s2.srt", language = "en",
            display = "English", addonName = "Addon",
        )
        assertEquals(true, addonSubtitleIsNonDefault(signs))
        assertEquals(true, addonSubtitleIsForced(signs))
        assertEquals(false, addonSubtitleIsNonDefault(normal))
    }

    @Test
    fun startupTimeoutNormalizationKeepsOffAndClamps() {
        assertEquals(0, normalizeSourceStartupTimeoutSeconds(0))
        assertEquals(0, normalizeSourceStartupTimeoutSeconds(-5))
        assertEquals(5, normalizeSourceStartupTimeoutSeconds(3))
        assertEquals(20, normalizeSourceStartupTimeoutSeconds(20))
        assertEquals(45, normalizeSourceStartupTimeoutSeconds(60))
        assertEquals(20, DEFAULT_SOURCE_STARTUP_TIMEOUT_SECONDS)
    }

    private fun addonSubtitle(
        id: String,
        language: String,
        url: String = "https://example.com/$id.srt",
    ) = AddonSubtitle(
        id = id,
        url = url,
        language = language,
        display = id,
        addonName = "Addon",
    )
}
