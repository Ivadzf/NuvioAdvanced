package com.nuvio.app.features.player

internal val PlayerScreenRuntime.contentLanguage: String?
    get() {
        val metadata = listOfNotNull(metaUiState.meta, playerMeta).filter {
            it.id == parentMetaId && it.type == parentMetaType
        }
        return metadata.firstNotNullOfOrNull { normalizeLanguageCode(it.language) }
            ?: normalizeLanguageCode(args.contentLanguage)
            ?: metadata.firstNotNullOfOrNull { countryToLanguageCode(it.country) }
    }

internal val PlayerScreenRuntime.preferredAudioLanguageTargets: List<String>
    get() = resolvePreferredAudioLanguageTargets(
        preferredAudioLanguage = playerSettingsUiState.preferredAudioLanguage,
        secondaryPreferredAudioLanguage = playerSettingsUiState.secondaryPreferredAudioLanguage,
        deviceLanguages = DeviceLanguagePreferences.preferredLanguageCodes(),
        contentOriginalLanguage = contentLanguage,
    )

internal data class AppliedAudioPreferences(
    val controller: PlayerEngineController,
    val languages: List<String>,
    val tracks: List<AudioTrack>,
)

internal fun PlayerScreenRuntime.applyPreferredAudioTrack(targets: List<String>) {
    if (isUserExplicitAudioSelection) return
    val controller = playerController ?: return
    // Som por canal: faixa guardada p/ este canal vence o idioma geral.
    val channelAudioIndex = preferredLiveChannelAudioIndex(audioTracks)
    if (channelAudioIndex != null) {
        controller.selectAudioTrack(channelAudioIndex)
        selectedAudioIndex = channelAudioIndex
        isUserExplicitAudioSelection = true
        preferredAudioSelectionApplied = true
        return
    }
    val preferences = AppliedAudioPreferences(
        controller = controller,
        languages = targets,
        tracks = audioTracks.map { it.copy(isSelected = false) },
    )
    // Origin PR#647: comentario/descricao nao e o audio padrao. Se o motor
    // cairia numa faixa dessas havendo alternativa comum, escolhe a comum
    // direto (a preferencia de idioma do motor nao distingue comentario).
    // Escolha manual/salva ja saiu acima (isUserExplicitAudioSelection).
    val avoidingCommentaryIndex = findPreferredAudioTrackIndexAvoidingCommentary(
        tracks = audioTracks,
        targets = targets,
    )
    if (avoidingCommentaryIndex >= 0) {
        if (selectedAudioIndex != avoidingCommentaryIndex) {
            controller.selectAudioTrack(avoidingCommentaryIndex)
            selectedAudioIndex = avoidingCommentaryIndex
        }
        appliedAudioPreferences = preferences
        preferredAudioSelectionApplied = true
        return
    }
    if (appliedAudioPreferences != preferences) {
        controller.applyAudioLanguagePreferences(targets)
        appliedAudioPreferences = preferences
        preferredAudioSelectionApplied = false
    } else {
        preferredAudioSelectionApplied = true
    }
}

internal fun PlayerScreenRuntime.restorePersistedAudioPreference(preference: PersistedPlayerTrackPreference) {
    if (audioTracks.isEmpty()) return
    val restoredIndex = findPersistedAudioTrackIndex(audioTracks, preference)
    if (restoredIndex < 0) return
    playerController?.selectAudioTrack(restoredIndex)
    selectedAudioIndex = restoredIndex
    isUserExplicitAudioSelection = true
    preferredAudioSelectionApplied = true
}

internal fun PlayerScreenRuntime.refreshAudioTracksIfChanged() {
    if (playbackSnapshot.isLoading) return
    val controller = playerController ?: return
    if (!preferredAudioSelectionApplied) {
        refreshTracks()
        return
    }
    val tracks = controller.getAudioTracks()
    // The engine caches its track list, so the same instance means nothing changed.
    if (tracks !== audioTracks && tracks != audioTracks) {
        refreshTracks()
    }
}
