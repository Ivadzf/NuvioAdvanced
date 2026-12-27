package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue

/**
 * Segunda legenda simultânea: ações e auto-pick. Nada aqui toca a
 * legenda principal, TTS, autosync ou delay — só o canal secundário do
 * motor ([PlayerEngineController.selectSecondarySubtitleTrack] e afins).
 */

internal val PlayerScreenRuntime.secondSubtitleCurrentSourceKey: String
    get() = listOf(
        activePlaybackIdentity,
        activeVideoId.orEmpty(),
        activeSeasonNumber?.toString().orEmpty(),
        activeEpisodeNumber?.toString().orEmpty(),
    ).joinToString(separator = "|")

internal val PlayerScreenRuntime.hasSecondSubtitleSelection: Boolean
    get() = secondSubtitleTrackIndex >= 0 || secondAddonSubtitleId != null

private fun PlayerScreenRuntime.clearSecondSubtitleSelection(callController: Boolean) {
    secondSubtitleTrackIndex = -1
    secondAddonSubtitleId = null
    selectedSecondAddonSubtitle = null
    if (callController) playerController?.clearSecondarySubtitle()
}

/** Liga/desliga no painel; desligar limpa a seleção, ligar rearma o auto-pick. */
internal fun PlayerScreenRuntime.setSecondSubtitleEnabled(enabled: Boolean) {
    val settings = SecondSubtitleRepository.current()
    SecondSubtitleRepository.update(settings.copy(enabled = enabled))
    if (enabled) {
        secondSubtitleUserExplicit = false
        secondSubtitleAutoPickBlockedKey = null
    } else {
        clearSecondSubtitleSelection(callController = true)
    }
}

/**
 * Troca o idioma preferido da segunda legenda: salva por perfil, limpa a
 * seleção atual e deixa o auto-pick escolher a melhor opção do idioma.
 */
internal fun PlayerScreenRuntime.selectSecondSubtitleLanguage(languageKey: String) {
    val settings = SecondSubtitleRepository.current()
    SecondSubtitleRepository.update(settings.copy(language = languageKey))
    clearSecondSubtitleSelection(callController = true)
    secondSubtitleUserExplicit = false
    secondSubtitleAutoPickBlockedKey = null
}

internal fun PlayerScreenRuntime.selectSecondBuiltInByUser(index: Int) {
    if (index < 0) {
        clearSecondSubtitleByUser()
        return
    }
    val track = subtitleTracks.firstOrNull { it.index == index } ?: return
    // Mesma faixa da principal ou legenda de imagem: ignora (o painel marca).
    if (!secondSubtitleBuiltInAllowed(track, selectedSubtitleIndex, useCustomSubtitles)) return
    val controller = playerController ?: return
    if (!controller.supportsSecondarySubtitle) return
    if (controller.secondaryEmbeddedNeedsExternalPrimary && !useCustomSubtitles &&
        selectedSubtitleIndex >= 0
    ) {
        return
    }
    secondSubtitleUserExplicit = true
    secondSubtitleTrackIndex = index
    secondAddonSubtitleId = null
    selectedSecondAddonSubtitle = null
    controller.selectSecondarySubtitleTrack(index)
    saveSecondSubtitleLanguage(track.subtitleLanguageKey())
}

internal fun PlayerScreenRuntime.selectSecondAddonByUser(addon: AddonSubtitle) {
    if (!secondSubtitleAddonAllowed(addon, selectedAddonSubtitle, useCustomSubtitles)) return
    val controller = playerController ?: return
    if (!controller.supportsSecondarySubtitle) return
    secondSubtitleUserExplicit = true
    secondSubtitleTrackIndex = -1
    secondAddonSubtitleId = addon.selectionKey
    selectedSecondAddonSubtitle = addon
    controller.setSecondarySubtitleUri(
        url = addon.url,
        title = addon.title ?: addon.display,
        language = addon.language,
    )
    saveSecondSubtitleLanguage(subtitleLanguageKey(addon.language))
}

/** "Nenhuma" no painel: limpa sem desligar nem apagar o idioma salvo. */
internal fun PlayerScreenRuntime.clearSecondSubtitleByUser() {
    secondSubtitleUserExplicit = true
    clearSecondSubtitleSelection(callController = true)
}

private fun PlayerScreenRuntime.saveSecondSubtitleLanguage(languageKey: String) {
    if (languageKey == SubtitleOffLanguageKey || languageKey == SubtitleUnknownLanguageKey) return
    val settings = SecondSubtitleRepository.current()
    if (settings.language != languageKey) {
        SecondSubtitleRepository.update(settings.copy(language = languageKey))
    }
}

/**
 * Melhor opção automática p/ [languageKey]: embutida primeiro (não-forçada
 * antes da forçada), addon depois. Exclui a opção da principal, legenda de
 * imagem e, quando o motor exige, embutida com principal embutida.
 */
internal fun pickSecondSubtitleOption(
    languageKey: String,
    subtitleTracks: List<SubtitleTrack>,
    addonSubtitles: List<AddonSubtitle>,
    primarySubtitleIndex: Int,
    primaryAddonSubtitle: AddonSubtitle?,
    primaryIsCustom: Boolean,
    embeddedNeedsExternalPrimary: Boolean,
): SubtitleSelectionOption? {
    val embeddedAllowed = !(embeddedNeedsExternalPrimary && !primaryIsCustom &&
        primarySubtitleIndex >= 0)
    if (embeddedAllowed) {
        val embedded = subtitleTracks
            .filter { track -> track.subtitleLanguageKey() == languageKey }
            .filter { track ->
                secondSubtitleBuiltInAllowed(track, primarySubtitleIndex, primaryIsCustom)
            }
            .sortedBy { track -> if (track.isForced) 1 else 0 }
            .firstOrNull()
        if (embedded != null) return SubtitleSelectionOption.BuiltIn(embedded)
    }
    val addon = addonSubtitles
        .filter { subtitle -> subtitleLanguageKey(subtitle.language) == languageKey }
        .firstOrNull { subtitle ->
            secondSubtitleAddonAllowed(subtitle, primaryAddonSubtitle, primaryIsCustom)
        }
    return addon?.let { subtitle -> SubtitleSelectionOption.Addon(subtitle) }
}

private fun PlayerScreenRuntime.applySecondSubtitleOption(option: SubtitleSelectionOption) {
    val controller = playerController ?: return
    when (option) {
        is SubtitleSelectionOption.BuiltIn -> {
            secondSubtitleTrackIndex = option.track.index
            secondAddonSubtitleId = null
            selectedSecondAddonSubtitle = null
            controller.selectSecondarySubtitleTrack(option.track.index)
        }

        is SubtitleSelectionOption.Addon -> {
            secondSubtitleTrackIndex = -1
            secondAddonSubtitleId = option.subtitle.selectionKey
            selectedSecondAddonSubtitle = option.subtitle
            controller.setSecondarySubtitleUri(
                url = option.subtitle.url,
                title = option.subtitle.title ?: option.subtitle.display,
                language = option.subtitle.language,
            )
        }
    }
}

/** Reaplica a seleção atual num motor novo (troca de motor/fonte recria o controller). */
private fun PlayerScreenRuntime.reapplySecondSubtitleSelection() {
    val controller = playerController ?: return
    if (!controller.supportsSecondarySubtitle) return
    val addon = selectedSecondAddonSubtitle
    when {
        addon != null -> controller.setSecondarySubtitleUri(
            url = addon.url,
            title = addon.title ?: addon.display,
            language = addon.language,
        )

        secondSubtitleTrackIndex >= 0 ->
            controller.selectSecondarySubtitleTrack(secondSubtitleTrackIndex)
    }
}

@Composable
internal fun PlayerScreenRuntime.BindSecondSubtitleEffects() {
    LaunchedEffect(Unit) { SecondSubtitleRepository.ensureLoaded() }
    val settings by SecondSubtitleRepository.settings.collectAsState()
    val sourceKey = secondSubtitleCurrentSourceKey

    // Fonte/episódio novo: seleção antiga não vale; o auto-pick abaixo
    // escolhe de novo quando faixas/addons chegarem.
    LaunchedEffect(sourceKey) {
        if (secondSubtitleSourceKey == sourceKey) return@LaunchedEffect
        val isFirstSource = secondSubtitleSourceKey == null
        secondSubtitleSourceKey = sourceKey
        if (!isFirstSource) {
            clearSecondSubtitleSelection(callController = true)
            secondSubtitleUserExplicit = false
            secondSubtitleAutoPickBlockedKey = null
        }
    }

    // Desligado (inclusive troca de perfil): nada de segunda legenda.
    LaunchedEffect(settings.enabled) {
        if (!settings.enabled && hasSecondSubtitleSelection) {
            clearSecondSubtitleSelection(callController = true)
        }
    }

    // Principal mudou pra mesma opção da segunda: a segunda sai (e o
    // auto-pick não a recoloca nesta fonte, senão brigaria com a principal).
    LaunchedEffect(selectedSubtitleIndex, selectedAddonSubtitleId, useCustomSubtitles, playerController) {
        // Motor que só aceita segunda embutida com principal externa/nenhuma
        // (Exo): principal virou embutida, a segunda embutida sai do estado
        // (o motor já limpou o desejado) e o auto-pick pode pôr uma addon.
        if (playerController?.secondaryEmbeddedNeedsExternalPrimary == true &&
            secondSubtitleTrackIndex >= 0 && !useCustomSubtitles && selectedSubtitleIndex >= 0
        ) {
            clearSecondSubtitleSelection(callController = true)
            return@LaunchedEffect
        }
        val conflict = when {
            !useCustomSubtitles && secondSubtitleTrackIndex >= 0 ->
                secondSubtitleTrackIndex == selectedSubtitleIndex

            useCustomSubtitles && secondAddonSubtitleId != null -> {
                val primary = selectedAddonSubtitle
                primary != null && !secondSubtitleAddonAllowed(
                    addon = selectedSecondAddonSubtitle ?: primary,
                    primaryAddonSubtitle = primary,
                    primaryIsCustom = true,
                )
            }

            else -> false
        }
        if (conflict) {
            clearSecondSubtitleSelection(callController = true)
            secondSubtitleAutoPickBlockedKey = sourceKey
        }
    }

    // Motor novo com seleção viva (troca de motor): reaplica no canal dele.
    LaunchedEffect(playerController) {
        if (playerController != null && hasSecondSubtitleSelection) {
            reapplySecondSubtitleSelection()
        }
    }

    // Auto-pick: ligado + idioma salvo + sem seleção manual nesta fonte.
    // Roda de novo quando faixas/addons/principal mudam; sem match ainda
    // (addon carregando) simplesmente espera a próxima mudança.
    LaunchedEffect(
        settings.enabled,
        settings.language,
        subtitleTracks,
        addonSubtitles,
        selectedSubtitleIndex,
        selectedAddonSubtitleId,
        useCustomSubtitles,
        playerController,
        secondSubtitleUserExplicit,
        hasSecondSubtitleSelection,
        sourceKey,
    ) {
        if (!settings.enabled || secondSubtitleUserExplicit) return@LaunchedEffect
        if (hasSecondSubtitleSelection) return@LaunchedEffect
        if (secondSubtitleAutoPickBlockedKey == sourceKey) return@LaunchedEffect
        val languageKey = settings.language ?: return@LaunchedEffect
        val controller = playerController ?: return@LaunchedEffect
        if (!controller.supportsSecondarySubtitle) return@LaunchedEffect
        val option = pickSecondSubtitleOption(
            languageKey = languageKey,
            subtitleTracks = subtitleTracks,
            addonSubtitles = addonSubtitles,
            primarySubtitleIndex = selectedSubtitleIndex,
            primaryAddonSubtitle = selectedAddonSubtitle,
            primaryIsCustom = useCustomSubtitles,
            embeddedNeedsExternalPrimary = controller.secondaryEmbeddedNeedsExternalPrimary,
        ) ?: return@LaunchedEffect
        applySecondSubtitleOption(option)
    }
}
