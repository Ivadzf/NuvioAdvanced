package com.nuvio.app.features.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.nuvio.app.features.autosync.AutoSyncStatusIndicator
import com.nuvio.app.features.autosync.AutoSyncedChip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.isIos
import com.nuvio.app.core.ui.withDuplicateSafeLazyKeys
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.addon_title
import nuvio.composeapp.generated.resources.compose_player_built_in
import nuvio.composeapp.generated.resources.compose_player_no_subtitles_found
import nuvio.composeapp.generated.resources.compose_player_languages
import nuvio.composeapp.generated.resources.compose_player_none
import nuvio.composeapp.generated.resources.compose_player_style
import nuvio.composeapp.generated.resources.compose_player_subtitles
import nuvio.composeapp.generated.resources.settings_playback_option_forced
import nuvio.composeapp.generated.resources.subtitle_language_unknown
import nuvio.composeapp.generated.resources.subtitle_tts_unsupported
import nuvio.composeapp.generated.resources.subtitle_tts_engine_unavailable
import nuvio.composeapp.generated.resources.subtitle_tts_speak_failed
import nuvio.composeapp.generated.resources.subtitle_tts_language_missing
import nuvio.composeapp.generated.resources.subtitle_tts_no_subtitle
import nuvio.composeapp.generated.resources.subtitle_tts_duck
import nuvio.composeapp.generated.resources.subtitle_tts_rate
import nuvio.composeapp.generated.resources.subtitle_tts_hint
import nuvio.composeapp.generated.resources.subtitle_tts_toggle
import nuvio.composeapp.generated.resources.subtitle_tts_title
import nuvio.composeapp.generated.resources.second_subtitle_title
import nuvio.composeapp.generated.resources.second_subtitle_toggle
import nuvio.composeapp.generated.resources.second_subtitle_hint
import nuvio.composeapp.generated.resources.second_subtitle_unsupported
import nuvio.composeapp.generated.resources.second_subtitle_embedded_needs_external
import nuvio.composeapp.generated.resources.second_subtitle_same_as_main
import nuvio.composeapp.generated.resources.second_subtitle_bitmap_unsupported
import nuvio.composeapp.generated.resources.subtitle_translate_title
import nuvio.composeapp.generated.resources.subtitle_translate_toggle
import nuvio.composeapp.generated.resources.subtitle_translate_hint
import nuvio.composeapp.generated.resources.subtitle_translate_consent
import nuvio.composeapp.generated.resources.subtitle_translate_download
import nuvio.composeapp.generated.resources.subtitle_translate_downloading
import nuvio.composeapp.generated.resources.subtitle_translate_ready
import nuvio.composeapp.generated.resources.subtitle_translate_failed
import nuvio.composeapp.generated.resources.subtitle_translate_no_subtitle
import nuvio.composeapp.generated.resources.subtitle_translate_unsupported
import nuvio.composeapp.generated.resources.subtitle_translate_target
import nuvio.composeapp.generated.resources.subtitle_translate_pt_note
import nuvio.composeapp.generated.resources.subtitle_translate_models_title
import nuvio.composeapp.generated.resources.subtitle_translate_models_empty
import nuvio.composeapp.generated.resources.subtitle_translate_uninstall
import nuvio.composeapp.generated.resources.subtitle_translate_delete_confirm
import nuvio.composeapp.generated.resources.subtitle_translate_delete_confirm_button
import nuvio.composeapp.generated.resources.subtitle_translate_delete_cancel
import nuvio.composeapp.generated.resources.subtitle_translate_search_hint
import nuvio.composeapp.generated.resources.subtitle_translate_search_empty
import nuvio.composeapp.generated.resources.subtitle_translate_model_downloaded
import nuvio.composeapp.generated.resources.subtitle_translate_target_consent
import nuvio.composeapp.generated.resources.subtitle_translate_target_download
import nuvio.composeapp.generated.resources.subtitle_translate_lang_pt
import nuvio.composeapp.generated.resources.subtitle_translate_lang_eo
import nuvio.composeapp.generated.resources.subtitle_translate_lang_ht
import nuvio.composeapp.generated.resources.subtitle_translate_engine_title
import nuvio.composeapp.generated.resources.subtitle_translate_engine_mlkit
import nuvio.composeapp.generated.resources.subtitle_translate_engine_online
import nuvio.composeapp.generated.resources.subtitle_translate_toggle_online
import nuvio.composeapp.generated.resources.subtitle_translate_online_hint
import nuvio.composeapp.generated.resources.subtitle_translate_online_consent
import nuvio.composeapp.generated.resources.subtitle_translate_online_confirm
import nuvio.composeapp.generated.resources.subtitle_translate_online_ready
import nuvio.composeapp.generated.resources.subtitle_translate_online_failed
import nuvio.composeapp.generated.resources.subtitle_translate_failed_detail
import nuvio.composeapp.generated.resources.subtitle_translate_retry_download
import nuvio.composeapp.generated.resources.subtitle_translate_models_hint
import nuvio.composeapp.generated.resources.subtitle_translate_pt_note_online
import org.jetbrains.compose.resources.stringResource

@Composable
fun SubtitleModal(
    visible: Boolean,
    subtitleTracks: List<SubtitleTrack>,
    selectedSubtitleIndex: Int,
    addonSubtitles: List<AddonSubtitle>,
    selectedAddonSubtitleId: String?,
    isLoadingAddonSubtitles: Boolean,
    preferredSubtitleLanguage: String,
    secondaryPreferredSubtitleLanguage: String?,
    subtitleStyle: SubtitleStyleState,
    subtitleDelayMs: Int,
    selectedAddonSubtitle: AddonSubtitle?,
    subtitleAutoSyncState: SubtitleAutoSyncUiState,
    onBuiltInTrackSelected: (Int) -> Unit,
    onAddonSubtitleSelected: (AddonSubtitle) -> Unit,
    onAddonSubtitleLongPress: (AddonSubtitle) -> Unit,
    onStyleChanged: (SubtitleStyleState) -> Unit,
    onSubtitleDelayChanged: (Int) -> Unit,
    onSubtitleDelayReset: () -> Unit,
    onSyncByEarClick: () -> Unit,
    onAutoSyncCapture: () -> Unit,
    onAutoSyncCueSelected: (SubtitleSyncCue) -> Unit,
    onAutoSyncReload: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    supportsAssStyleCustomization: Boolean = false,
    // Segunda legenda simultânea (rail próprio, entre Legendas e TTS).
    secondSubtitleTracks: List<SubtitleTrack> = subtitleTracks,
    secondSubtitleTrackIndex: Int = -1,
    secondAddonSubtitleId: String? = null,
    selectedSecondAddonSubtitle: AddonSubtitle? = null,
    primarySubtitleIndexForSecond: Int = selectedSubtitleIndex,
    primaryIsCustomSubtitle: Boolean = false,
    supportsSecondarySubtitle: Boolean = false,
    secondaryEmbeddedNeedsExternalPrimary: Boolean = false,
    onSecondSubtitleEnabledChanged: (Boolean) -> Unit = {},
    onSecondSubtitleLanguageSelected: (String) -> Unit = {},
    onSecondBuiltInTrackSelected: (Int) -> Unit = {},
    onSecondAddonSubtitleSelected: (AddonSubtitle) -> Unit = {},
    onSecondSubtitleCleared: () -> Unit = {},
) {
    val effectiveSelectedAddonSubtitle = selectedAddonSubtitle
        ?: addonSubtitles.findSelectedAddon(selectedAddonSubtitleId)
    val playbackLanguageKey = selectedSubtitleLanguageKey(
        subtitleTracks = subtitleTracks,
        selectedSubtitleIndex = selectedSubtitleIndex,
        selectedAddonSubtitle = effectiveSelectedAddonSubtitle,
    )
    val playbackOptionId = selectedSubtitleOptionId(
        subtitleTracks = subtitleTracks,
        selectedSubtitleIndex = selectedSubtitleIndex,
        selectedAddonSubtitle = effectiveSelectedAddonSubtitle,
    )
    val preferredLanguages = remember(preferredSubtitleLanguage, secondaryPreferredSubtitleLanguage) {
        preferredSubtitleTargets(preferredSubtitleLanguage, secondaryPreferredSubtitleLanguage)
    }
    val filtersToPreferredLanguages = subtitleStyle.showOnlyPreferredLanguages && preferredLanguages.isNotEmpty()
    val subtitleStructureKey = subtitleTracksStructureKey(subtitleTracks)
    val addonStructureKey = addonSubtitlesStructureKey(addonSubtitles)
    val languageItems = remember(
        subtitleStructureKey,
        addonStructureKey,
        preferredLanguages,
        filtersToPreferredLanguages,
        playbackLanguageKey,
    ) {
        buildSubtitleLanguageItems(
            subtitleTracks = subtitleTracks,
            addonSubtitles = addonSubtitles,
            preferredLanguages = preferredLanguages,
            showOnlyPreferredLanguages = filtersToPreferredLanguages,
            selectedLanguageKey = playbackLanguageKey,
        )
    }
    var activeLanguageKey by remember(visible) {
        mutableStateOf(
            playbackLanguageKey.takeIf { key -> languageItems.any { it.key == key } }
                ?: languageItems.firstOrNull { it.key != SubtitleOffLanguageKey }?.key
                ?: SubtitleOffLanguageKey,
        )
    }
    var pendingOptionId by remember(visible) { mutableStateOf<String?>(playbackOptionId) }
    val options = remember(activeLanguageKey, subtitleStructureKey, addonStructureKey) {
        buildSubtitleSelectionOptions(activeLanguageKey, subtitleTracks, addonSubtitles)
    }
    val keyedOptions = remember(options) { options.withDuplicateSafeLazyKeys { it.id } }
    val selectedOptionId = pendingOptionId ?: playbackOptionId
    val languageListState = rememberLazyListState()
    val optionsListState = rememberLazyListState()
    val styleVisible = activeLanguageKey != SubtitleOffLanguageKey &&
        selectedOptionId != null && options.any { it.id == selectedOptionId }

    LaunchedEffect(visible) {
        if (!visible) return@LaunchedEffect
        val languageIndex = languageItems.indexOfFirst { it.key == activeLanguageKey }
        if (languageIndex >= 0) {
            languageListState.scrollItemIntoViewIfNeeded(languageIndex)
        }
        val optionId = selectedOptionId ?: return@LaunchedEffect
        val optionIndex = options.indexOfFirst { it.id == optionId }
        if (optionIndex >= 0) {
            optionsListState.scrollItemIntoViewIfNeeded(optionIndex)
        }
    }

    LaunchedEffect(languageItems) {
        if (languageItems.none { it.key == activeLanguageKey }) {
            activeLanguageKey = playbackLanguageKey.takeIf { key -> languageItems.any { it.key == key } }
                ?: languageItems.firstOrNull { it.key != SubtitleOffLanguageKey }?.key
                ?: SubtitleOffLanguageKey
        }
    }

    LaunchedEffect(playbackLanguageKey) {
        val hint = playbackLanguageKey.takeIf {
            it != SubtitleOffLanguageKey && it != SubtitleUnknownLanguageKey
        }
        SubtitleTtsRepository.setLanguageHint(hint)
        SubtitleTranslateRepository.setSourceLanguageHint(hint)
    }

    LaunchedEffect(playbackLanguageKey, playbackOptionId) {
        if (playbackOptionId != null || playbackLanguageKey == SubtitleOffLanguageKey) {
            activeLanguageKey = playbackLanguageKey
            pendingOptionId = playbackOptionId
        }
    }

    PlayerOverlayScaffold(
        visible = visible,
        onDismiss = onDismiss,
        modifier = modifier,
        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 28.dp, bottom = 64.dp),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val railMaxHeight = (maxHeight - 72.dp).coerceAtLeast(120.dp)
            // Quatro colunas proporcionais à largura real: com a segunda
            // legenda e a narração, as cinco colunas fixas somavam
            // ~1.400dp e Estilo/Atraso nascia fora da tela no celular.
            // Narração mora embaixo do Estilo; em tela estreita a rolagem
            // horizontal continua, sem cortar o fim da última coluna.
            val railGap = 12.dp
            val railsWidth = (maxWidth - railGap * 3).coerceAtLeast(560.dp)
            val languageRailWidth = railsWidth * 0.17f
            val subtitleRailWidth = railsWidth * 0.27f
            val secondRailWidth = railsWidth * 0.27f
            val styleRailWidth = railsWidth * 0.29f

            Column(
                modifier = Modifier.align(Alignment.TopStart),
                verticalArrangement = Arrangement.Top,
            ) {
                Text(
                    text = stringResource(Res.string.compose_player_subtitles),
                    color = Color.White,
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.padding(bottom = 12.dp),
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(railGap),
                    verticalAlignment = Alignment.Top,
                ) {
                    SubtitleRail(
                        title = stringResource(Res.string.compose_player_languages),
                        width = languageRailWidth,
                    ) {
                        LazyColumn(
                            state = languageListState,
                            modifier = Modifier.heightIn(max = railMaxHeight),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            contentPadding = PaddingValues(vertical = 8.dp),
                        ) {
                            items(languageItems, key = { it.key }) { item ->
                                SubtitleLanguageRow(
                                    item = item,
                                    selected = item.key == activeLanguageKey,
                                    onClick = {
                                        activeLanguageKey = item.key
                                        val availableOptions = buildSubtitleSelectionOptions(
                                            item.key,
                                            subtitleTracks,
                                            addonSubtitles,
                                        )
                                        pendingOptionId = playbackOptionId?.takeIf { id ->
                                            availableOptions.any { it.id == id }
                                        }
                                        if (item.key == SubtitleOffLanguageKey) {
                                            onBuiltInTrackSelected(-1)
                                        }
                                    },
                                )
                            }
                        }
                    }

                    SubtitleRail(
                        title = stringResource(Res.string.compose_player_subtitles),
                        width = subtitleRailWidth,
                    ) {
                        when {
                            options.isEmpty() -> {
                                when (
                                    subtitleOptionsRailEmptyContent(
                                        selectedLanguageKey = activeLanguageKey,
                                        hasAvailableLanguages = languageItems.size > 1,
                                        isLoadingAddonSubtitles = isLoadingAddonSubtitles,
                                    )
                                ) {
                                    SubtitleOptionsRailEmptyContent.NONE -> {
                                        SubtitleRailEmptyState(
                                            text = stringResource(Res.string.compose_player_none),
                                        )
                                    }

                                    SubtitleOptionsRailEmptyContent.LOADING -> {
                                        PlayerModalLoading(modifier = Modifier.padding(vertical = 24.dp))
                                    }

                                    SubtitleOptionsRailEmptyContent.NO_SUBTITLES -> {
                                        SubtitleRailEmptyState(
                                            text = stringResource(Res.string.compose_player_no_subtitles_found),
                                        )
                                    }
                                }
                            }

                            else -> {
                                LazyColumn(
                                    state = optionsListState,
                                    modifier = Modifier.heightIn(max = railMaxHeight),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    contentPadding = PaddingValues(vertical = 8.dp),
                                ) {
                                    items(keyedOptions, key = { it.lazyKey }) { keyedOption ->
                                        val option = keyedOption.value
                                        SubtitleOptionRow(
                                            option = option,
                                            selected = option.id == selectedOptionId,
                                            onLongClick = (option as? SubtitleSelectionOption.Addon)
                                                ?.takeIf { option.id == selectedOptionId }
                                                ?.let { addon -> { onAddonSubtitleLongPress(addon.subtitle) } },
                                            onClick = {
                                                pendingOptionId = option.id
                                                when (option) {
                                                    is SubtitleSelectionOption.BuiltIn -> {
                                                        onBuiltInTrackSelected(option.track.index)
                                                    }

                                                    is SubtitleSelectionOption.Addon -> {
                                                        onAddonSubtitleSelected(option.subtitle)
                                                    }
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    SecondSubtitleRail(
                        subtitleTracks = secondSubtitleTracks,
                        addonSubtitles = addonSubtitles,
                        isLoadingAddonSubtitles = isLoadingAddonSubtitles,
                        secondSubtitleTrackIndex = secondSubtitleTrackIndex,
                        secondAddonSubtitleId = secondAddonSubtitleId,
                        selectedSecondAddonSubtitle = selectedSecondAddonSubtitle,
                        primarySubtitleIndex = primarySubtitleIndexForSecond,
                        primaryAddonSubtitle = effectiveSelectedAddonSubtitle,
                        primaryIsCustomSubtitle = primaryIsCustomSubtitle,
                        supportsSecondarySubtitle = supportsSecondarySubtitle,
                        secondaryEmbeddedNeedsExternalPrimary =
                            secondaryEmbeddedNeedsExternalPrimary,
                        railMaxHeight = railMaxHeight,
                        width = secondRailWidth,
                        onEnabledChanged = onSecondSubtitleEnabledChanged,
                        onLanguageSelected = onSecondSubtitleLanguageSelected,
                        onBuiltInTrackSelected = onSecondBuiltInTrackSelected,
                        onAddonSubtitleSelected = onSecondAddonSubtitleSelected,
                        onCleared = onSecondSubtitleCleared,
                    )

                    SubtitleRail(
                        title = stringResource(
                            if (styleVisible) {
                                Res.string.compose_player_style
                            } else {
                                Res.string.subtitle_tts_title
                            },
                        ),
                        width = styleRailWidth,
                    ) {
                        Column(
                            modifier = Modifier
                                .heightIn(max = railMaxHeight)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            AnimatedVisibility(
                                visible = styleVisible,
                                enter = fadeIn(),
                                exit = fadeOut(),
                            ) {
                                SubtitleStylePanel(
                                    style = subtitleStyle,
                                    subtitleDelayMs = subtitleDelayMs,
                                    selectedAddonSubtitle = effectiveSelectedAddonSubtitle,
                                    subtitleAutoSyncState = subtitleAutoSyncState,
                                    isCompact = railMaxHeight < 420.dp,
                                    showHeader = false,
                                    supportsAssStyleCustomization = supportsAssStyleCustomization,
                                    onStyleChanged = onStyleChanged,
                                    onSubtitleDelayChanged = onSubtitleDelayChanged,
                                    onSubtitleDelayReset = onSubtitleDelayReset,
                                    onSyncByEarClick = onSyncByEarClick,
                                    onAutoSyncCapture = onAutoSyncCapture,
                                    onAutoSyncCueSelected = onAutoSyncCueSelected,
                                    onAutoSyncReload = onAutoSyncReload,
                                )
                            }
                            SubtitleTtsSection(
                                hasActiveSubtitle =
                                    playbackLanguageKey != SubtitleOffLanguageKey,
                                showHeading = styleVisible,
                            )
                            SubtitleTranslateSection(
                                hasActiveSubtitle =
                                    playbackLanguageKey != SubtitleOffLanguageKey,
                            )
                        }
                    }
                }
            }

            AutoSyncStatusIndicator(
                subtitleUrl = effectiveSelectedAddonSubtitle?.url,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .offset(y = 40.dp),
            )
        }
    }
}

@Composable
private fun SubtitleRail(
    title: String,
    width: Dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = MaterialTheme.nuvio

    Column(
        modifier = Modifier.width(width),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            color = tokens.colors.textMuted,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        content()
    }
}

@Composable
private fun SubtitleLanguageRow(
    item: SubtitleLanguageItem,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val label = when (item.key) {
        SubtitleOffLanguageKey -> stringResource(Res.string.compose_player_none)
        SubtitleUnknownLanguageKey -> stringResource(Res.string.subtitle_language_unknown)
        else -> languageLabelForCode(item.key)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) tokens.colors.accent else Color.Transparent)
            .clickableIncludingFlingStop(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f, fill = false),
            color = if (selected) tokens.colors.onAccent else Color.White,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (item.count > 0) {
            Text(
                text = item.count.toString(),
                modifier = Modifier
                    .padding(start = 6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        if (selected) Color.White.copy(alpha = 0.18f)
                        else tokens.colors.accent.copy(alpha = 0.85f),
                    )
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                color = tokens.colors.onAccent,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun SubtitleOptionRow(
    option: SubtitleSelectionOption,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    disabledReason: String? = null,
) {
    val tokens = MaterialTheme.nuvio
    val sourceLabel: String
    val title: String
    val metadata: String?
    val formatBadge: SubtitleFormatBadge?

    when (option) {
        is SubtitleSelectionOption.BuiltIn -> {
            formatBadge = option.track.formatBadge
            sourceLabel = stringResource(Res.string.compose_player_built_in)
            title = localizedTrackDisplayName(
                option.track.label,
                option.track.language,
                option.track.index,
            )
            metadata = if (option.track.isForced) {
                stringResource(Res.string.settings_playback_option_forced)
            } else {
                null
            }
        }

        is SubtitleSelectionOption.Addon -> {
            formatBadge = option.subtitle.formatBadge
            sourceLabel = option.subtitle.addonName ?: stringResource(Res.string.addon_title)
            title = option.subtitle.title ?: languageLabelForCode(option.subtitle.language)
            metadata = (option.subtitle.label ?: option.subtitle.display).takeIf { it.isNotBlank() && it != title }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) tokens.colors.accent else Color.Transparent)
            .then(
                if (enabled) {
                    Modifier.clickableIncludingFlingStop(
                        onClick = onClick,
                        onLongClick = onLongClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SubtitleSourceChip(
                    label = sourceLabel,
                    selected = selected,
                    modifier = Modifier.weight(1f, fill = false),
                )
                (option as? SubtitleSelectionOption.Addon)?.let {
                    AutoSyncedChip(it.subtitle.url, selected) // AutoSync hook
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    modifier = Modifier.weight(1f, fill = false),
                    color = if (selected) tokens.colors.onAccent else Color.White,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                formatBadge?.let {
                    SubtitleFormatChip(label = it.label, selected = selected)
                }
            }
            (disabledReason ?: metadata)?.let {
                Text(
                    text = it,
                    color = if (selected) tokens.colors.onAccent.copy(alpha = 0.72f) else tokens.colors.textMuted,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = tokens.colors.onAccent,
                modifier = Modifier
                    .padding(start = 8.dp)
                    .size(20.dp),
            )
        }
    }
}

@Composable
private fun SubtitleSourceChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
) {
    val tokens = MaterialTheme.nuvio
    val shape = RoundedCornerShape(999.dp)

    Box(
        modifier = modifier
            .clip(shape)
            .background(
                if (selected) tokens.colors.onAccent.copy(alpha = 0.14f)
                else Color.White.copy(alpha = 0.08f),
            )
            .then(
                if (selected) {
                    Modifier.border(1.dp, tokens.colors.onAccent.copy(alpha = 0.22f), shape)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = label,
            color = if (selected) tokens.colors.onAccent.copy(alpha = 0.9f) else Color.White.copy(alpha = 0.78f),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SubtitleFormatChip(
    label: String,
    selected: Boolean,
) {
    val tokens = MaterialTheme.nuvio

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (selected) tokens.colors.onAccent.copy(alpha = 0.14f)
                else Color.White.copy(alpha = 0.08f),
            )
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = label,
            color = if (selected) tokens.colors.onAccent.copy(alpha = 0.9f) else Color.White.copy(alpha = 0.78f),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
        )
    }
}

@Composable
private fun SubtitleRailEmptyState(text: String) {
    Text(
        text = text,
        color = MaterialTheme.nuvio.colors.textMuted,
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 10.dp),
    )
}

private suspend fun LazyListState.scrollItemIntoViewIfNeeded(targetIndex: Int) {
    if (targetIndex < 0) return
    if (layoutInfo.visibleItemsInfo.any { it.index == targetIndex }) return
    scrollToItem(targetIndex)
}


@Composable
private fun SubtitleTtsSection(
    hasActiveSubtitle: Boolean,
    showHeading: Boolean,
) {
    val tokens = MaterialTheme.nuvio
    LaunchedEffect(Unit) { SubtitleTtsRepository.ensureLoaded() }
    val settings by SubtitleTtsRepository.settings.collectAsState()
    val failure by SubtitleTtsRepository.failure.collectAsState()

    Column(
        modifier = Modifier.padding(top = if (showHeading) 18.dp else 0.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (showHeading) {
            Text(
                text = stringResource(Res.string.subtitle_tts_title),
                color = tokens.colors.textMuted,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(Res.string.subtitle_tts_toggle),
                    color = Color.White,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = stringResource(Res.string.subtitle_tts_hint),
                    color = tokens.colors.textMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(
                checked = settings.enabled,
                onCheckedChange = { enabled ->
                    SubtitleTtsRepository.update(settings.copy(enabled = enabled))
                },
            )
        }
        when {
            isIos -> Text(
                text = stringResource(Res.string.subtitle_tts_unsupported),
                color = tokens.colors.textMuted,
                style = MaterialTheme.typography.bodySmall,
            )

            settings.enabled && !hasActiveSubtitle -> Text(
                text = stringResource(Res.string.subtitle_tts_no_subtitle),
                color = tokens.colors.textMuted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        // Falha de voz aparece aqui com o motivo: narração muda
        // sem explicação foi o bug do teste no aparelho.
        if (settings.enabled && !isIos) {
            val failureText = when (failure) {
                SubtitleTtsFailure.ENGINE_UNAVAILABLE ->
                    stringResource(Res.string.subtitle_tts_engine_unavailable)

                SubtitleTtsFailure.SPEAK_FAILED ->
                    stringResource(Res.string.subtitle_tts_speak_failed)

                SubtitleTtsFailure.LANGUAGE_MISSING ->
                    stringResource(Res.string.subtitle_tts_language_missing)

                null -> null
            }
            if (failureText != null) {
                Text(
                    text = failureText,
                    color = tokens.colors.textMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (settings.enabled && !isIos) {
            Text(
                text = stringResource(Res.string.subtitle_tts_rate),
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
            )
            Slider(
                value = settings.speechRate,
                onValueChange = { rate ->
                    SubtitleTtsRepository.update(settings.copy(speechRate = rate))
                },
                valueRange = SubtitleTtsSettings.MIN_SPEECH_RATE..
                    SubtitleTtsSettings.MAX_SPEECH_RATE,
            )
            Text(
                text = stringResource(Res.string.subtitle_tts_duck),
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
            )
            Slider(
                value = settings.duckFraction,
                onValueChange = { duck ->
                    SubtitleTtsRepository.update(settings.copy(duckFraction = duck))
                },
                valueRange = 0f..1f,
            )
        }
    }
}

/**
 * Nome localizado do idioma destino/modelo do ML Kit. Reusa os nomes
 * de idioma do app; "pt" é o português genérico do modelo (não o de
 * Portugal nem pt-BR) e eo/ht, que o app não listava, têm nome próprio.
 */
@Composable
private fun subtitleTranslateLanguageLabel(code: String): String = when (code) {
    "pt" -> stringResource(Res.string.subtitle_translate_lang_pt)
    "eo" -> stringResource(Res.string.subtitle_translate_lang_eo)
    "ht" -> stringResource(Res.string.subtitle_translate_lang_ht)
    else -> languageLabelForCode(code)
}

/** Busca de idioma sem caixa nem acento ("japones" acha "Japonês"). */
private fun foldLanguageSearch(value: String): String =
    value.lowercase()
        .replace('á', 'a').replace('à', 'a').replace('â', 'a')
        .replace('ã', 'a').replace('ä', 'a')
        .replace('é', 'e').replace('è', 'e').replace('ê', 'e')
        .replace('ë', 'e')
        .replace('í', 'i').replace('ì', 'i').replace('î', 'i')
        .replace('ï', 'i')
        .replace('ó', 'o').replace('ò', 'o').replace('ô', 'o')
        .replace('õ', 'o').replace('ö', 'o')
        .replace('ú', 'u').replace('ù', 'u').replace('û', 'u')
        .replace('ü', 'u')
        .replace('ç', 'c').replace('ñ', 'n')

/**
 * Tradução da legenda principal, com dois motores opt-in: no aparelho
 * (ML Kit, offline, modelo ~30 MB por idioma com consentimento) ou
 * online (Google, sem download, texto da legenda enviado ao Google com
 * consentimento próprio). Interruptor e destino (mesma lista de
 * idiomas, com busca) por perfil. Desligado por padrão; sem consentir,
 * nada baixa nem sai do aparelho.
 */
@Composable
private fun SubtitleTranslateSection(hasActiveSubtitle: Boolean) {
    val tokens = MaterialTheme.nuvio
    LaunchedEffect(Unit) {
        SubtitleTranslateRepository.ensureLoaded()
        refreshDownloadedSubtitleTranslateModels()
    }
    val settings by SubtitleTranslateRepository.settings.collectAsState()
    val status by SubtitleTranslateRepository.status.collectAsState()
    val failureDetail by SubtitleTranslateRepository.failureDetail.collectAsState()
    val downloadedModels by SubtitleTranslateRepository.downloadedModels.collectAsState()
    val isOnlineEngine = settings.engine == SubtitleTranslateEngine.ONLINE
    var showConsent by remember { mutableStateOf(false) }
    var showOnlineConsent by remember { mutableStateOf(false) }
    var pendingDeleteLanguage by remember { mutableStateOf<String?>(null) }
    var showTargetLanguages by remember { mutableStateOf(false) }
    var targetLanguageSearch by remember { mutableStateOf("") }
    // Destino escolhido cujo modelo ainda não está no aparelho: só
    // baixa (e só vira destino) depois do consentimento nomeando o
    // idioma e os ~30 MB. Cancelar mantém o destino atual.
    var pendingTargetLanguage by remember { mutableStateOf<String?>(null) }

    // Trocar pro motor no aparelho: sem consentimento de download e com
    // a tradução ligada, desliga até consentir (nada baixa sem o aceite
    // nomeando os ~30 MB); já consentido, busca o modelo na hora.
    val onSelectMlKitEngine: () -> Unit = {
        showOnlineConsent = false
        if (settings.engine != SubtitleTranslateEngine.ML_KIT) {
            if (settings.enabled && !settings.downloadConsented) {
                SubtitleTranslateRepository.update(
                    settings.copy(
                        engine = SubtitleTranslateEngine.ML_KIT,
                        enabled = false,
                    ),
                )
                showConsent = true
            } else {
                showConsent = false
                SubtitleTranslateRepository.update(
                    settings.copy(engine = SubtitleTranslateEngine.ML_KIT),
                )
                if (settings.enabled) prefetchSubtitleTranslateModel()
            }
        }
    }
    // Trocar pro online sem consentimento não troca nada ainda: abre o
    // consentimento nomeando o envio ao Google; cancelar mantém o
    // ML Kit. Já consentido, troca direto (sem baixar modelo nenhum).
    val onSelectOnlineEngine: () -> Unit = {
        if (settings.engine != SubtitleTranslateEngine.ONLINE) {
            if (settings.onlineConsented) {
                showConsent = false
                showOnlineConsent = false
                pendingTargetLanguage = null
                SubtitleTranslateRepository.update(
                    settings.copy(engine = SubtitleTranslateEngine.ONLINE),
                )
            } else {
                showConsent = false
                showOnlineConsent = true
            }
        }
    }

    Column(
        modifier = Modifier.padding(top = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(Res.string.subtitle_translate_title),
            color = tokens.colors.textMuted,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(
                        if (isOnlineEngine) {
                            Res.string.subtitle_translate_toggle_online
                        } else {
                            Res.string.subtitle_translate_toggle
                        },
                    ),
                    color = Color.White,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = stringResource(
                        if (isOnlineEngine) {
                            Res.string.subtitle_translate_online_hint
                        } else {
                            Res.string.subtitle_translate_hint
                        },
                    ),
                    color = tokens.colors.textMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(
                checked = settings.enabled,
                enabled = !isIos,
                onCheckedChange = { enabled ->
                    when {
                        // Online não baixa modelo: ligar só pede o
                        // consentimento do envio ao Google, se faltar.
                        enabled && isOnlineEngine && !settings.onlineConsented -> {
                            showConsent = false
                            showOnlineConsent = true
                        }

                        enabled && !isOnlineEngine &&
                            !settings.downloadConsented -> {
                            showOnlineConsent = false
                            showConsent = true
                        }

                        else -> {
                            showConsent = false
                            showOnlineConsent = false
                            SubtitleTranslateRepository.update(
                                settings.copy(enabled = enabled),
                            )
                            if (enabled && !isOnlineEngine) {
                                prefetchSubtitleTranslateModel()
                            }
                        }
                    }
                },
            )
        }
        // Seletor de motor sempre visível (menos iOS, onde a tradução
        // segue indisponível nesta entrega): dá pra escolher antes de
        // ligar, e trocar com a tradução ligada.
        if (!isIos) {
            Text(
                text = stringResource(Res.string.subtitle_translate_engine_title),
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val engineOptions = listOf(
                    SubtitleTranslateEngine.ML_KIT to
                        Res.string.subtitle_translate_engine_mlkit,
                    SubtitleTranslateEngine.ONLINE to
                        Res.string.subtitle_translate_engine_online,
                )
                engineOptions.forEach { (engine, labelRes) ->
                    val selected = settings.engine == engine
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                if (selected) {
                                    tokens.colors.accent
                                } else {
                                    Color.White.copy(alpha = 0.08f)
                                },
                            )
                            .clickableIncludingFlingStop(
                                onClick = {
                                    when (engine) {
                                        SubtitleTranslateEngine.ML_KIT ->
                                            onSelectMlKitEngine()

                                        SubtitleTranslateEngine.ONLINE ->
                                            onSelectOnlineEngine()
                                    }
                                },
                            )
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(labelRes),
                            color = if (selected) {
                                tokens.colors.onAccent
                            } else {
                                Color.White
                            },
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (selected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = tokens.colors.onAccent,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
        when {
            isIos -> Text(
                text = stringResource(Res.string.subtitle_translate_unsupported),
                color = tokens.colors.textMuted,
                style = MaterialTheme.typography.bodySmall,
            )

            showOnlineConsent && !settings.onlineConsented -> {
                Text(
                    text = stringResource(
                        Res.string.subtitle_translate_online_consent,
                    ),
                    color = tokens.colors.textMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(
                            Res.string.subtitle_translate_online_confirm,
                        ),
                        color = tokens.colors.onAccent,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(tokens.colors.accent)
                            .clickableIncludingFlingStop(
                                onClick = {
                                    showOnlineConsent = false
                                    pendingTargetLanguage = null
                                    SubtitleTranslateRepository.update(
                                        settings.copy(
                                            engine =
                                                SubtitleTranslateEngine.ONLINE,
                                            onlineConsented = true,
                                            enabled = true,
                                        ),
                                    )
                                },
                            )
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                    Text(
                        text = stringResource(
                            Res.string.subtitle_translate_delete_cancel,
                        ),
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .clickableIncludingFlingStop(
                                onClick = { showOnlineConsent = false },
                            )
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }

            showConsent && !settings.downloadConsented -> {
                Text(
                    text = stringResource(Res.string.subtitle_translate_consent),
                    color = tokens.colors.textMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(Res.string.subtitle_translate_download),
                        color = tokens.colors.onAccent,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(tokens.colors.accent)
                            .clickableIncludingFlingStop(
                                onClick = {
                                    showConsent = false
                                    SubtitleTranslateRepository.update(
                                        settings.copy(
                                            enabled = true,
                                            downloadConsented = true,
                                        ),
                                    )
                                    prefetchSubtitleTranslateModel()
                                },
                            )
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                    Text(
                        text = stringResource(
                            Res.string.subtitle_translate_delete_cancel,
                        ),
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .clickableIncludingFlingStop(
                                onClick = { showConsent = false },
                            )
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }

            settings.enabled && !hasActiveSubtitle -> Text(
                text = stringResource(Res.string.subtitle_translate_no_subtitle),
                color = tokens.colors.textMuted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (settings.enabled && !isIos) {
            Text(
                text = stringResource(Res.string.subtitle_translate_target),
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
            )
            // Mesma lista de idiomas nos dois motores, com busca: o
            // chip mostra o destino atual e abre a lista. No ML Kit,
            // modelo que ainda não está no aparelho só baixa com
            // consentimento nomeando o idioma; no online, trocar o
            // destino é direto, sem download nenhum.
            val targetLabels = mutableListOf<Pair<String, String>>()
            for (target in SubtitleTranslateSettings.SUPPORTED_TARGETS) {
                targetLabels += target to subtitleTranslateLanguageLabel(target)
            }
            targetLabels.sortBy { (_, label) -> label.lowercase() }
            Text(
                text = "${subtitleTranslateLanguageLabel(settings.targetLanguage)} " +
                    "(${settings.targetLanguage.uppercase()})",
                color = tokens.colors.onAccent,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(tokens.colors.accent)
                    .clickableIncludingFlingStop(
                        onClick = {
                            showTargetLanguages = !showTargetLanguages
                            if (showTargetLanguages) {
                                refreshDownloadedSubtitleTranslateModels()
                            }
                        },
                    )
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            )
            if (showTargetLanguages) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    if (targetLanguageSearch.isEmpty()) {
                        Text(
                            text = stringResource(
                                Res.string.subtitle_translate_search_hint,
                            ),
                            color = tokens.colors.textMuted,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                        )
                    }
                    BasicTextField(
                        value = targetLanguageSearch,
                        onValueChange = { targetLanguageSearch = it },
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = Color.White,
                        ),
                        cursorBrush = SolidColor(tokens.colors.accent),
                        singleLine = true,
                    )
                }
                val search = foldLanguageSearch(targetLanguageSearch.trim())
                val visibleTargets = targetLabels.filter { (target, label) ->
                    search.isEmpty() ||
                        foldLanguageSearch(label).contains(search) ||
                        target.contains(search)
                }
                if (visibleTargets.isEmpty()) {
                    Text(
                        text = stringResource(
                            Res.string.subtitle_translate_search_empty,
                            targetLanguageSearch.trim(),
                        ),
                        color = tokens.colors.textMuted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 264.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    visibleTargets.forEach { (target, label) ->
                        val selected = target == settings.targetLanguage
                        val downloaded = target in downloadedModels
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (selected) {
                                        tokens.colors.accent.copy(alpha = 0.22f)
                                    } else {
                                        Color.Transparent
                                    },
                                )
                                .clickableIncludingFlingStop(
                                    onClick = {
                                        if (selected) {
                                            showTargetLanguages = false
                                        } else if (isOnlineEngine) {
                                            SubtitleTranslateRepository.update(
                                                settings.copy(
                                                    targetLanguage = target,
                                                ),
                                            )
                                            showTargetLanguages = false
                                        } else {
                                            val source = normalizeTranslateLanguageCode(
                                                SubtitleTranslateRepository
                                                    .sourceLanguageHint,
                                            )
                                            val sourceModelMissing =
                                                source != null &&
                                                    source != target &&
                                                    source in SubtitleTranslateSettings
                                                        .SUPPORTED_TARGETS &&
                                                    source !in downloadedModels
                                            if (downloaded && !sourceModelMissing) {
                                                SubtitleTranslateRepository.update(
                                                    settings.copy(
                                                        targetLanguage = target,
                                                    ),
                                                )
                                                prefetchSubtitleTranslateModel()
                                                showTargetLanguages = false
                                            } else {
                                                // Sem o modelo no aparelho,
                                                // nada baixa sem o
                                                // consentimento abaixo.
                                                pendingTargetLanguage = target
                                                showTargetLanguages = false
                                            }
                                        }
                                    },
                                )
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "$label (${target.uppercase()})",
                                color = Color.White,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = tokens.colors.accent,
                                    modifier = Modifier.size(18.dp),
                                )
                            } else if (downloaded && !isOnlineEngine) {
                                Text(
                                    text = stringResource(
                                        Res.string
                                            .subtitle_translate_model_downloaded,
                                    ),
                                    color = tokens.colors.textMuted,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
            val pendingTarget = pendingTargetLanguage
            if (pendingTarget != null && !isOnlineEngine) {
                val pendingLabel = subtitleTranslateLanguageLabel(pendingTarget)
                Text(
                    text = if (pendingTarget in downloadedModels) {
                        // Destino já baixado; falta o modelo da origem.
                        stringResource(Res.string.subtitle_translate_consent)
                    } else {
                        stringResource(
                            Res.string.subtitle_translate_target_consent,
                            pendingLabel,
                        )
                    },
                    color = tokens.colors.textMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(
                            Res.string.subtitle_translate_target_download,
                            pendingLabel,
                        ),
                        color = tokens.colors.onAccent,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(tokens.colors.accent)
                            .clickableIncludingFlingStop(
                                onClick = {
                                    pendingTargetLanguage = null
                                    SubtitleTranslateRepository.update(
                                        settings.copy(
                                            targetLanguage = pendingTarget,
                                            downloadConsented = true,
                                        ),
                                    )
                                    prefetchSubtitleTranslateModel()
                                },
                            )
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                    Text(
                        text = stringResource(
                            Res.string.subtitle_translate_delete_cancel,
                        ),
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .clickableIncludingFlingStop(
                                onClick = { pendingTargetLanguage = null },
                            )
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
            if (settings.targetLanguage == "pt") {
                // Português genérico nos dois motores — nunca prometer
                // pt-BR sem prova do que cada motor entrega.
                Text(
                    text = stringResource(
                        if (isOnlineEngine) {
                            Res.string.subtitle_translate_pt_note_online
                        } else {
                            Res.string.subtitle_translate_pt_note
                        },
                    ),
                    color = tokens.colors.textMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        // Status fora do bloco do destino: FAILED (com detalhe e
        // retry no ML Kit) aparece mesmo se a tradução tiver sido
        // desligada no caminho da falha.
        if (!isIos && (settings.enabled ||
                status == SubtitleTranslateStatus.FAILED)
        ) {
            // Download de modelo só existe no ML Kit; no online o
            // status é pronto/falhou, sem etapa de download.
            val statusText = when (status) {
                SubtitleTranslateStatus.DOWNLOADING_MODEL ->
                    if (isOnlineEngine) {
                        null
                    } else {
                        stringResource(Res.string.subtitle_translate_downloading)
                    }

                SubtitleTranslateStatus.READY ->
                    stringResource(
                        if (isOnlineEngine) {
                            Res.string.subtitle_translate_online_ready
                        } else {
                            Res.string.subtitle_translate_ready
                        },
                    )

                SubtitleTranslateStatus.FAILED ->
                    stringResource(
                        if (isOnlineEngine) {
                            Res.string.subtitle_translate_online_failed
                        } else {
                            Res.string.subtitle_translate_failed
                        },
                    )

                SubtitleTranslateStatus.IDLE -> null
            }
            if (statusText != null) {
                Text(
                    text = statusText,
                    color = tokens.colors.textMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (status == SubtitleTranslateStatus.FAILED) {
                // Erro visível, com o detalhe que o backend guardou —
                // nada de download girando pra sempre sem explicação.
                val detail = failureDetail?.takeIf { it.isNotBlank() }
                if (detail != null) {
                    Text(
                        text = stringResource(
                            Res.string.subtitle_translate_failed_detail,
                            detail,
                        ),
                        color = tokens.colors.textMuted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (!isOnlineEngine) {
                    Text(
                        text = stringResource(
                            Res.string.subtitle_translate_retry_download,
                        ),
                        color = tokens.colors.onAccent,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(tokens.colors.accent)
                            .clickableIncludingFlingStop(
                                onClick = {
                                    retrySubtitleTranslateModelDownload()
                                },
                            )
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                } else {
                    // Fallback do online: voltar pro motor no aparelho
                    // sem sair da seção (consentimento de download é
                    // pedido ali se ainda faltar).
                    Text(
                        text = stringResource(
                            Res.string.subtitle_translate_engine_mlkit,
                        ),
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .clickableIncludingFlingStop(
                                onClick = { onSelectMlKitEngine() },
                            )
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }
        // Modelos baixados ficam visíveis mesmo com a tradução
        // desligada e em qualquer motor: são só do ML Kit (o online
        // não baixa modelo) e desinstalar libera ~30 MB por idioma.
        if (!isIos) {
            Text(
                text = stringResource(Res.string.subtitle_translate_models_title),
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = stringResource(Res.string.subtitle_translate_models_hint),
                color = tokens.colors.textMuted,
                style = MaterialTheme.typography.bodySmall,
            )
            if (downloadedModels.isEmpty()) {
                Text(
                    text = stringResource(Res.string.subtitle_translate_models_empty),
                    color = tokens.colors.textMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            downloadedModels.forEach { language ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${subtitleTranslateLanguageLabel(language)} " +
                            "(${language.uppercase()})",
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(Res.string.subtitle_translate_uninstall),
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .clickableIncludingFlingStop(
                                onClick = { pendingDeleteLanguage = language },
                            )
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
            val pendingDelete = pendingDeleteLanguage
            if (pendingDelete != null) {
                Text(
                    text = stringResource(
                        Res.string.subtitle_translate_delete_confirm,
                        subtitleTranslateLanguageLabel(pendingDelete),
                    ),
                    color = tokens.colors.textMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(
                            Res.string.subtitle_translate_delete_confirm_button,
                        ),
                        color = tokens.colors.onAccent,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(tokens.colors.accent)
                            .clickableIncludingFlingStop(
                                onClick = {
                                    pendingDeleteLanguage = null
                                    deleteDownloadedSubtitleTranslateModel(
                                        pendingDelete,
                                    )
                                },
                            )
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                    Text(
                        text = stringResource(
                            Res.string.subtitle_translate_delete_cancel,
                        ),
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .clickableIncludingFlingStop(
                                onClick = { pendingDeleteLanguage = null },
                            )
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }
    }
}

/**
 * Rail da segunda legenda: liga/desliga (por perfil), idioma preferido e
 * opções embutidas/addon reusando o modelo e as linhas da principal.
 * Mesma opção da principal e legenda de imagem ficam desabilitadas com o
 * motivo na linha; no Exo, embutida com principal embutida também.
 */
@Composable
private fun SecondSubtitleRail(
    subtitleTracks: List<SubtitleTrack>,
    addonSubtitles: List<AddonSubtitle>,
    isLoadingAddonSubtitles: Boolean,
    secondSubtitleTrackIndex: Int,
    secondAddonSubtitleId: String?,
    selectedSecondAddonSubtitle: AddonSubtitle?,
    primarySubtitleIndex: Int,
    primaryAddonSubtitle: AddonSubtitle?,
    primaryIsCustomSubtitle: Boolean,
    supportsSecondarySubtitle: Boolean,
    secondaryEmbeddedNeedsExternalPrimary: Boolean,
    railMaxHeight: Dp,
    width: Dp,
    onEnabledChanged: (Boolean) -> Unit,
    onLanguageSelected: (String) -> Unit,
    onBuiltInTrackSelected: (Int) -> Unit,
    onAddonSubtitleSelected: (AddonSubtitle) -> Unit,
    onCleared: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    LaunchedEffect(Unit) { SecondSubtitleRepository.ensureLoaded() }
    val settings by SecondSubtitleRepository.settings.collectAsState()

    val effectiveSecondAddon = selectedSecondAddonSubtitle
        ?: addonSubtitles.findSelectedAddon(secondAddonSubtitleId)
    val secondLanguageKey = selectedSubtitleLanguageKey(
        subtitleTracks = subtitleTracks,
        selectedSubtitleIndex = secondSubtitleTrackIndex,
        selectedAddonSubtitle = effectiveSecondAddon,
    )
    val secondOptionId = selectedSubtitleOptionId(
        subtitleTracks = subtitleTracks,
        selectedSubtitleIndex = secondSubtitleTrackIndex,
        selectedAddonSubtitle = effectiveSecondAddon,
    )
    val subtitleStructureKey = subtitleTracksStructureKey(subtitleTracks)
    val addonStructureKey = addonSubtitlesStructureKey(addonSubtitles)
    val languageItems = remember(subtitleStructureKey, addonStructureKey) {
        buildSubtitleLanguageItems(
            subtitleTracks = subtitleTracks,
            addonSubtitles = addonSubtitles,
            preferredLanguages = emptyList(),
            showOnlyPreferredLanguages = false,
            selectedLanguageKey = SubtitleOffLanguageKey,
        ).filter { item -> item.key != SubtitleOffLanguageKey }
    }
    var activeLanguageKey by remember {
        mutableStateOf(
            secondLanguageKey.takeIf { key -> key != SubtitleOffLanguageKey }
                ?: settings.language
                ?: languageItems.firstOrNull()?.key
                ?: SubtitleOffLanguageKey,
        )
    }
    LaunchedEffect(languageItems, settings.language, secondLanguageKey) {
        val savedKey = settings.language?.takeIf { key ->
            languageItems.any { it.key == key }
        }
        if (secondLanguageKey == SubtitleOffLanguageKey && savedKey != null &&
            activeLanguageKey != savedKey
        ) {
            activeLanguageKey = savedKey
        } else if (languageItems.none { it.key == activeLanguageKey }) {
            activeLanguageKey = secondLanguageKey.takeIf { key ->
                languageItems.any { it.key == key }
            } ?: settings.language?.takeIf { key ->
                languageItems.any { it.key == key }
            } ?: languageItems.firstOrNull()?.key ?: SubtitleOffLanguageKey
        }
    }
    val options = remember(activeLanguageKey, subtitleStructureKey, addonStructureKey) {
        buildSubtitleSelectionOptions(activeLanguageKey, subtitleTracks, addonSubtitles)
    }
    val keyedOptions = remember(options) { options.withDuplicateSafeLazyKeys { it.id } }
    val embeddedBlocked = secondaryEmbeddedNeedsExternalPrimary &&
        !primaryIsCustomSubtitle && primarySubtitleIndex >= 0
    val hasSelection = secondSubtitleTrackIndex >= 0 || secondAddonSubtitleId != null

    SubtitleRail(
        title = stringResource(Res.string.second_subtitle_title),
        width = width,
    ) {
        LazyColumn(
            modifier = Modifier.heightIn(max = railMaxHeight),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            contentPadding = PaddingValues(vertical = 8.dp),
        ) {
            item(key = "second-toggle") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(Res.string.second_subtitle_toggle),
                            color = Color.White,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            text = stringResource(Res.string.second_subtitle_hint),
                            color = tokens.colors.textMuted,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Switch(
                        checked = settings.enabled && supportsSecondarySubtitle,
                        onCheckedChange = { enabled -> onEnabledChanged(enabled) },
                        enabled = supportsSecondarySubtitle,
                    )
                }
            }
            if (!supportsSecondarySubtitle) {
                item(key = "second-unsupported") {
                    SubtitleRailEmptyState(
                        text = stringResource(Res.string.second_subtitle_unsupported),
                    )
                }
            } else if (settings.enabled) {
                if (embeddedBlocked) {
                    item(key = "second-embedded-blocked") {
                        Text(
                            text = stringResource(
                                Res.string.second_subtitle_embedded_needs_external,
                            ),
                            color = tokens.colors.textMuted,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                }
                item(key = "second-languages") {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        languageItems.forEach { item ->
                            SecondSubtitleLanguageChip(
                                item = item,
                                selected = item.key == activeLanguageKey,
                                onClick = {
                                    val alreadyActive = item.key == activeLanguageKey &&
                                        item.key == settings.language && hasSelection
                                    activeLanguageKey = item.key
                                    if (!alreadyActive) onLanguageSelected(item.key)
                                },
                            )
                        }
                    }
                }
                item(key = "second-none") {
                    SubtitleLanguageRow(
                        item = SubtitleLanguageItem(SubtitleOffLanguageKey, 0),
                        selected = !hasSelection,
                        onClick = onCleared,
                    )
                }
                if (options.isEmpty()) {
                    item(key = "second-empty") {
                        if (isLoadingAddonSubtitles) {
                            PlayerModalLoading(modifier = Modifier.padding(vertical = 24.dp))
                        } else {
                            SubtitleRailEmptyState(
                                text = stringResource(
                                    Res.string.compose_player_no_subtitles_found,
                                ),
                            )
                        }
                    }
                } else {
                    items(keyedOptions, key = { it.lazyKey }) { keyedOption ->
                        val option = keyedOption.value
                        val disabledReason = when (option) {
                            is SubtitleSelectionOption.BuiltIn -> when {
                                option.track.isBitmapSubtitle() -> stringResource(
                                    Res.string.second_subtitle_bitmap_unsupported,
                                )

                                !primaryIsCustomSubtitle &&
                                    option.track.index == primarySubtitleIndex ->
                                    stringResource(Res.string.second_subtitle_same_as_main)

                                embeddedBlocked -> stringResource(
                                    Res.string.second_subtitle_embedded_needs_external,
                                )

                                else -> null
                            }

                            is SubtitleSelectionOption.Addon ->
                                if (
                                    secondSubtitleAddonAllowed(
                                        addon = option.subtitle,
                                        primaryAddonSubtitle = primaryAddonSubtitle,
                                        primaryIsCustom = primaryIsCustomSubtitle,
                                    )
                                ) {
                                    null
                                } else {
                                    stringResource(Res.string.second_subtitle_same_as_main)
                                }
                        }
                        SubtitleOptionRow(
                            option = option,
                            selected = option.id == secondOptionId,
                            enabled = disabledReason == null,
                            disabledReason = disabledReason,
                            onClick = {
                                when (option) {
                                    is SubtitleSelectionOption.BuiltIn ->
                                        onBuiltInTrackSelected(option.track.index)

                                    is SubtitleSelectionOption.Addon ->
                                        onAddonSubtitleSelected(option.subtitle)
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SecondSubtitleLanguageChip(
    item: SubtitleLanguageItem,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val label = when (item.key) {
        SubtitleUnknownLanguageKey -> stringResource(Res.string.subtitle_language_unknown)
        else -> languageLabelForCode(item.key)
    }
    Text(
        text = if (item.count > 0) "$label · ${item.count}" else label,
        color = if (selected) tokens.colors.onAccent else Color.White,
        style = MaterialTheme.typography.labelLarge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) tokens.colors.accent else Color.White.copy(alpha = 0.08f))
            .clickableIncludingFlingStop(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}
