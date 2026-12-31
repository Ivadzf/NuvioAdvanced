package com.nuvio.app.features.livetv

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import com.nuvio.app.features.kids.KidsModeRepository
import com.nuvio.app.features.kids.channelsFilteredForKids
import com.nuvio.app.features.kids.kidsAllows
import com.nuvio.app.features.kids.kidsContent
import com.nuvio.app.features.home.PosterShape
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.core.ui.NuvioToastController
import nuvio.composeapp.generated.resources.live_tv_catchup_unavailable
import nuvio.composeapp.generated.resources.live_tv_refresh_channels_done
import nuvio.composeapp.generated.resources.live_tv_refresh_done
import nuvio.composeapp.generated.resources.live_tv_refresh_failed
import org.jetbrains.compose.resources.getString
import com.nuvio.app.core.ui.nuvioScreenSideBleed
import androidx.compose.ui.input.pointer.pointerInput
import com.nuvio.app.core.ui.background.appBackgroundCover
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.LocalDynamicArtworkBackgroundActive
import com.nuvio.app.core.ui.ScreenActivityEffect
import com.nuvio.app.core.ui.NuvioIconActionButton
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioScreen
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.tvFocusRing
import com.nuvio.app.core.ui.nuvioPlatformExtraTopPadding
import com.nuvio.app.features.home.components.HomeEmptyStateCard
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_retry
import nuvio.composeapp.generated.resources.live_tv_button_continue
import nuvio.composeapp.generated.resources.live_tv_categories
import nuvio.composeapp.generated.resources.live_tv_category_channel_count
import nuvio.composeapp.generated.resources.live_tv_empty_message
import nuvio.composeapp.generated.resources.live_tv_empty_title
import nuvio.composeapp.generated.resources.live_tv_filter_choose_category
import nuvio.composeapp.generated.resources.live_tv_filter_favorites
import nuvio.composeapp.generated.resources.live_tv_group_all_channels
import nuvio.composeapp.generated.resources.live_tv_group_uncategorized
import nuvio.composeapp.generated.resources.live_tv_on_demand_recently_added
import nuvio.composeapp.generated.resources.live_tv_sports_choose_teams
import nuvio.composeapp.generated.resources.live_tv_sports_hide_scores
import nuvio.composeapp.generated.resources.live_tv_sports_my_teams_empty_message
import nuvio.composeapp.generated.resources.live_tv_sports_my_teams_empty_title
import nuvio.composeapp.generated.resources.live_tv_sports_show_scores
import nuvio.composeapp.generated.resources.live_tv_vod_show_more
import nuvio.composeapp.generated.resources.live_tv_last_watched_title
import nuvio.composeapp.generated.resources.live_tv_load_failed
import nuvio.composeapp.generated.resources.live_tv_no_matching_channels_message
import nuvio.composeapp.generated.resources.live_tv_no_matching_channels_title
import nuvio.composeapp.generated.resources.live_tv_empty_setup_action
import nuvio.composeapp.generated.resources.live_tv_empty_setup_message
import nuvio.composeapp.generated.resources.live_tv_empty_setup_title
import nuvio.composeapp.generated.resources.live_tv_search_placeholder
import nuvio.composeapp.generated.resources.live_tv_source_unknown
import nuvio.composeapp.generated.resources.live_tv_title
import nuvio.composeapp.generated.resources.live_tv_action_clear_recents
import nuvio.composeapp.generated.resources.live_tv_action_search
import nuvio.composeapp.generated.resources.live_tv_organize_action
import nuvio.composeapp.generated.resources.live_tv_organize_categories
import nuvio.composeapp.generated.resources.live_tv_organize_done
import nuvio.composeapp.generated.resources.live_tv_organize_hidden_badge
import nuvio.composeapp.generated.resources.live_tv_organize_hidden_count
import nuvio.composeapp.generated.resources.live_tv_organize_hint
import nuvio.composeapp.generated.resources.live_tv_organize_show_hidden
import nuvio.composeapp.generated.resources.live_tv_record_rules_action
import nuvio.composeapp.generated.resources.live_tv_action_grid_view
import nuvio.composeapp.generated.resources.live_tv_action_list_view
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import nuvio.composeapp.generated.resources.live_tv_filter_recents
import nuvio.composeapp.generated.resources.live_tv_section_channels
import nuvio.composeapp.generated.resources.live_tv_guide_empty_message
import nuvio.composeapp.generated.resources.live_tv_guide_empty_title
import nuvio.composeapp.generated.resources.live_tv_on_demand_empty_message
import nuvio.composeapp.generated.resources.live_tv_on_demand_empty_title
import nuvio.composeapp.generated.resources.live_tv_on_demand_load_failed
import nuvio.composeapp.generated.resources.live_tv_on_demand_movies
import nuvio.composeapp.generated.resources.live_tv_on_demand_search_placeholder
import nuvio.composeapp.generated.resources.live_tv_on_demand_series
import nuvio.composeapp.generated.resources.live_tv_on_demand_unavailable_message
import nuvio.composeapp.generated.resources.live_tv_on_demand_unavailable_title
import nuvio.composeapp.generated.resources.live_tv_sports_empty_message
import nuvio.composeapp.generated.resources.live_tv_sports_empty_title
import nuvio.composeapp.generated.resources.live_tv_sports_filter_live
import nuvio.composeapp.generated.resources.live_tv_sports_team_followed
import nuvio.composeapp.generated.resources.live_tv_sports_team_unfollowed
import nuvio.composeapp.generated.resources.live_tv_sports_cached
import nuvio.composeapp.generated.resources.live_tv_sports_load_failed
import nuvio.composeapp.generated.resources.live_tv_sports_rate_limited
import androidx.compose.runtime.produceState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.live_tv_section_guide
import nuvio.composeapp.generated.resources.live_tv_section_programs
import nuvio.composeapp.generated.resources.live_tv_program_on_now
import nuvio.composeapp.generated.resources.live_tv_program_next
import nuvio.composeapp.generated.resources.live_tv_reminder_action
import nuvio.composeapp.generated.resources.live_tv_reminder_action_remove
import nuvio.composeapp.generated.resources.live_tv_reminder_added
import nuvio.composeapp.generated.resources.live_tv_reminder_removed
import nuvio.composeapp.generated.resources.live_tv_reminder_already_started
import nuvio.composeapp.generated.resources.live_tv_reminder_permission_denied
import nuvio.composeapp.generated.resources.live_tv_section_on_demand
import nuvio.composeapp.generated.resources.live_tv_vod_error_no_stream
import nuvio.composeapp.generated.resources.live_tv_vod_showing_some
import nuvio.composeapp.generated.resources.live_tv_section_sports
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LiveTvScreen(
    modifier: Modifier = Modifier,
    scrollToTopRequests: Flow<Unit> = emptyFlow(),
    onChannelClick: (LiveTvChannel, List<String>) -> Unit,
    onOpenSettings: () -> Unit = {},
    onVodClick: (LiveTvVodPlayback) -> Unit = {},
    onSportsEventClick: (MetaPreview) -> Unit = {},
) {
    val uiState by remember {
        LiveTvRepository.ensureChannelsLoaded()
        LiveTvRepository.uiState
    }.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var isSearchVisible by rememberSaveable { mutableStateOf(false) }
    var section by rememberSaveable { mutableStateOf(LiveTvSection.Channels) }
    var filterMode by rememberSaveable { mutableStateOf(LiveTvChannelFilterMode.All) }
    var selectedCategoryName by rememberSaveable { mutableStateOf<String?>(null) }
    var guideChannelId by rememberSaveable { mutableStateOf<String?>(null) }
    var organizeMode by rememberSaveable { mutableStateOf(false) }
    var showHiddenChannels by rememberSaveable { mutableStateOf(false) }
    var organizerChannelId by rememberSaveable { mutableStateOf<String?>(null) }
    var showCustomCategories by rememberSaveable { mutableStateOf(false) }
    var showRecordingRules by rememberSaveable { mutableStateOf(false) }
    var ruleInitialProgramTitle by rememberSaveable { mutableStateOf<String?>(null) }
    var ruleInitialChannelId by rememberSaveable { mutableStateOf<String?>(null) }
    val epgNowMillis = rememberLiveTvEpgNowMillis()
    val guideScrollState = rememberScrollState()
    val guideDensity = LocalDensity.current
    val guideWindowStart = remember(epgNowMillis / LIVE_TV_GUIDE_SLOT_MILLIS) { liveTvGuideWindowStart(epgNowMillis) }
    var sportsFilter by rememberSaveable { mutableStateOf(LIVE_TV_SPORTS_FILTER_ALL) }
    var sportsDayOffset by rememberSaveable { mutableStateOf(0) }
    var sportsGameSheetKey by rememberSaveable { mutableStateOf<String?>(null) }
    var showSportsTeamPicker by rememberSaveable { mutableStateOf(false) }
    var vodKind by rememberSaveable { mutableStateOf(LiveTvVodKind.Movies) }
    var vodCategoryId by rememberSaveable { mutableStateOf<String?>(null) }
    var seriesSheetItemId by rememberSaveable { mutableStateOf<String?>(null) }
    var movieSheetItemId by rememberSaveable { mutableStateOf<String?>(null) }
    var vodMatchItemId by rememberSaveable { mutableStateOf<String?>(null) }
    var vodGridLimit by rememberSaveable { mutableStateOf(LIVE_TV_VOD_GRID_MAX_ITEMS) }
    LaunchedEffect(Unit) { LiveTvRepository.refreshAddonChannelsIfStale() }
    val sportsState by LiveTvSportsRepository.uiState.collectAsStateWithLifecycle()
    val sportsAddonState by LiveTvSportsAddonRepository.uiState.collectAsStateWithLifecycle()
    val onDemandState by LiveTvOnDemandRepository.uiState.collectAsStateWithLifecycle()
    val kidsState by remember {
        KidsModeRepository.ensureLoaded()
        KidsModeRepository.state
    }.collectAsStateWithLifecycle()

    val allChannelsLabel = stringResource(Res.string.live_tv_group_all_channels)
    val favoritesLabel = stringResource(Res.string.live_tv_filter_favorites)
    val recentsLabel = stringResource(Res.string.live_tv_filter_recents)
    val uncategorizedLabel = stringResource(Res.string.live_tv_group_uncategorized)
    val chooseCategoryLabel = stringResource(Res.string.live_tv_filter_choose_category)

    // Organizador (Frente 4): categoria propria vira grupo, oculto
    // sai do guia/lista/busca (favorito/recente/lembrete ficam).
    // Sem organizacao, apply devolve a lista atual identica. No modo
    // organizar com "mostrar ocultos", oculto aparece marcado.
    val organizedChannels = remember(
        uiState.channels,
        uiState.channelOrganizer,
        organizeMode,
        showHiddenChannels,
        kidsState.config,
        kidsState.isLocked,
    ) {
        // Modo infantil: canal sem classificacao quem decide sao os
        // packs; organizar (mostrar oculto) some travado.
        applyLiveTvChannelOrganization(
            channels = uiState.channels,
            organizer = uiState.channelOrganizer,
            showHidden = organizeMode && showHiddenChannels && !kidsState.isLocked,
        ).channelsFilteredForKids(kidsState.config)
    }
    val hiddenChannelCount = remember(uiState.channels, uiState.channelOrganizer) {
        uiState.channels.count { channel ->
            liveTvChannelIsHidden(channel, uiState.channelOrganizer)
        }
    }
    val channelNumbers = remember(uiState.channels, uiState.channelOrganizer) {
        uiState.channels.mapNotNull { channel ->
            liveTvChannelNumber(channel, uiState.channelOrganizer)
                ?.let { number -> channel.id to number }
        }.toMap()
    }
    val hiddenChannelIds = remember(uiState.channels, uiState.channelOrganizer) {
        uiState.channels
            .filter { channel -> liveTvChannelIsHidden(channel, uiState.channelOrganizer) }
            .map { it.id }
            .toSet()
    }

    // Seletor de fonte (hamburguer): addons/listas com canais na
    // folha; com fonte escolhida, chips de categoria, guia, lista,
    // busca (canal e programa) e zap ficam so nela. Esportes e o
    // ultimo assistido seguem em todas as fontes. A escolha e do
    // perfil (LiveTvRepository); fonte que some de vez (addon
    // removido, lista desligada) volta p/ todas, igual categoria
    // que some -- mas so depois de carregar, p/ nao apagar a
    // escolha durante a abertura.
    val unknownSourceLabel = stringResource(Res.string.live_tv_source_unknown)
    val channelSources = remember(organizedChannels, unknownSourceLabel) {
        buildLiveTvChannelSources(organizedChannels, unknownSourceLabel)
    }
    val rawChannelSources = remember(uiState.channels, unknownSourceLabel) {
        buildLiveTvChannelSources(uiState.channels, unknownSourceLabel)
    }
    val selectedSourceKey = uiState.selectedChannelSourceKey
    // Fonte escolhida com todos os canais ocultos/infantil: continua
    // na folha (nome/contagem brutos) p/ dar p/ voltar p/ todas.
    val displayChannelSources = remember(channelSources, rawChannelSources, selectedSourceKey) {
        if (selectedSourceKey == null || channelSources.any { it.key == selectedSourceKey }) {
            channelSources
        } else {
            channelSources + rawChannelSources.filter { it.key == selectedSourceKey }
        }
    }
    val sourceChannels = remember(organizedChannels, selectedSourceKey) {
        liveTvChannelsForSource(organizedChannels, selectedSourceKey)
    }
    val groupForSelectedSource: (LiveTvChannel) -> String? = { channel ->
        liveTvChannelGroupForSource(
            channel = channel,
            sourceKey = selectedSourceKey,
            customCategoryName = uiState.channelOrganizer.categoryName(
                uiState.channelOrganizer.entryFor(channel)?.categoryId,
            ),
        )
    }
    LaunchedEffect(
        selectedSourceKey,
        rawChannelSources,
        uiState.isLoading,
        uiState.isAddonChannelsLoading,
        uiState.channels.isEmpty(),
    ) {
        if (selectedSourceKey != null &&
            uiState.channels.isNotEmpty() &&
            !uiState.isLoading &&
            !uiState.isAddonChannelsLoading &&
            rawChannelSources.none { it.key == selectedSourceKey }
        ) {
            LiveTvRepository.setSelectedChannelSourceKey(null)
            filterMode = LiveTvChannelFilterMode.All
            selectedCategoryName = null
        }
    }

    val categoryOptions = remember(
        sourceChannels,
        selectedSourceKey,
        uiState.channelOrganizer,
        allChannelsLabel,
        favoritesLabel,
        uncategorizedLabel,
    ) {
        buildLiveTvCategoryFilterOptions(
            channels = sourceChannels,
            allChannelsLabel = allChannelsLabel,
            favoritesLabel = favoritesLabel,
            uncategorizedLabel = uncategorizedLabel,
            groupForChannel = groupForSelectedSource,
        )
    }

    val channelSearchHaystacks = remember(
        sourceChannels,
        selectedSourceKey,
        uiState.channelOrganizer,
        uncategorizedLabel,
    ) {
        sourceChannels.map { channel ->
            normalizeLiveTvSearchText(
                channel.name + " " +
                    (groupForSelectedSource(channel) ?: uncategorizedLabel) + " " +
                    (listOf(channel) + channel.alternates)
                        .mapNotNull { it.playlistName }
                        .joinToString(separator = " "),
            )
        }
    }
    val visibleChannels = remember(
        sourceChannels,
        selectedSourceKey,
        uiState.channelOrganizer,
        uiState.favoriteChannelIds,
        uiState.recentChannelIds,
        filterMode,
        selectedCategoryName,
        searchQuery,
        uncategorizedLabel,
        channelSearchHaystacks,
    ) {
        filterLiveTvChannels(
            channels = sourceChannels,
            favoriteChannelIds = uiState.favoriteChannelIds,
            recentChannelIds = uiState.recentChannelIds,
            filterMode = filterMode,
            organizer = uiState.channelOrganizer,
            selectedCategoryName = selectedCategoryName,
            searchQuery = searchQuery,
            uncategorizedGroupName = uncategorizedLabel,
            searchHaystacks = channelSearchHaystacks,
            groupForChannel = groupForSelectedSource,
        )
    }

    // Grupos recolhiveis (10129): so na visao Todos sem busca e fora
    // do modo organizar; busca/filtro/organizar seguem planos, sem
    // canal escondido atras de grupo recolhido. Grupo unico sem
    // recentes/favoritos nao ganha cabecalho redundante.
    val collapsedChannelGroups by remember {
        LiveTvChannelGroupsRepository.ensureLoaded()
        LiveTvChannelGroupsRepository.collapsedKeys
    }.collectAsStateWithLifecycle()
    val channelGroupSections = remember(
        visibleChannels,
        selectedSourceKey,
        uiState.favoriteChannelIds,
        uiState.recentChannelIds,
        filterMode,
        searchQuery,
        organizeMode,
        section,
        recentsLabel,
        favoritesLabel,
        uncategorizedLabel,
        uiState.channelOrganizer,
    ) {
        if (section != LiveTvSection.Channels ||
            filterMode != LiveTvChannelFilterMode.All ||
            searchQuery.isNotBlank() ||
            organizeMode
        ) {
            null
        } else {
            buildLiveTvChannelGroupSections(
                channels = visibleChannels,
                sourceKey = selectedSourceKey,
                favoriteChannelIds = uiState.favoriteChannelIds,
                recentChannelIds = uiState.recentChannelIds,
                recentsLabel = recentsLabel,
                favoritesLabel = favoritesLabel,
                uncategorizedLabel = uncategorizedLabel,
                groupForChannel = groupForSelectedSource,
            ).takeIf { it.size > 1 }
        }
    }

    val lastWatchedChannel = remember(organizedChannels, uiState.lastWatchedChannelId) {
        uiState.lastWatchedChannelId?.let { channelId ->
            organizedChannels.firstOrNull { it.id == channelId }
        }
    }

    val hasRecents = remember(sourceChannels, uiState.recentChannelIds) {
        val ids = uiState.recentChannelIds.toSet()
        ids.isNotEmpty() && sourceChannels.any { it.id in ids }
    }
    val hasFavorites = remember(sourceChannels, uiState.favoriteChannelIds) {
        uiState.favoriteChannelIds.isNotEmpty() &&
            sourceChannels.any { it.id in uiState.favoriteChannelIds }
    }
    val categoryChips = remember(
        categoryOptions,
        sourceChannels,
        selectedSourceKey,
        uiState.channelOrganizer,
        uncategorizedLabel,
    ) {
        val hasUncategorized = sourceChannels.any { groupForSelectedSource(it).isNullOrBlank() }
        categoryOptions
            .filter { it.mode == LiveTvChannelFilterMode.Category }
            .filter { hasUncategorized || it.categoryName != uncategorizedLabel }
            .mapNotNull { it.categoryName }
    }

    LaunchedEffect(hasRecents, hasFavorites, filterMode) {
        if ((filterMode == LiveTvChannelFilterMode.Recents && !hasRecents) ||
            (filterMode == LiveTvChannelFilterMode.Favorites && !hasFavorites)
        ) {
            filterMode = LiveTvChannelFilterMode.All
            selectedCategoryName = null
        }
    }

    val channelChipCounts = remember(
        sourceChannels,
        selectedSourceKey,
        uiState.channelOrganizer,
        uiState.favoriteChannelIds,
        uiState.recentChannelIds,
        searchQuery,
        uncategorizedLabel,
        channelSearchHaystacks,
    ) {
        val searched = filterLiveTvChannels(
            channels = sourceChannels,
            favoriteChannelIds = uiState.favoriteChannelIds,
            recentChannelIds = uiState.recentChannelIds,
            filterMode = LiveTvChannelFilterMode.All,
            selectedCategoryName = null,
            searchQuery = searchQuery,
            uncategorizedGroupName = uncategorizedLabel,
            searchHaystacks = channelSearchHaystacks,
            groupForChannel = groupForSelectedSource,
        )
        val recentIds = uiState.recentChannelIds.toSet()
        LiveTvChannelChipCounts(
            all = searched.size,
            recents = searched.count { it.id in recentIds },
            favorites = searched.count { it.id in uiState.favoriteChannelIds },
            categories = searched
                .groupingBy { (groupForSelectedSource(it) ?: uncategorizedLabel).lowercase() }
                .eachCount(),
        )
    }

    val matchingCategories = remember(categoryChips, searchQuery, channelChipCounts) {
        val normalizedQuery = searchQuery.trim().lowercase()
        if (normalizedQuery.isBlank()) {
            emptyList()
        } else {
            categoryChips
                .filter { it.lowercase().contains(normalizedQuery) }
                .map { it to (channelChipCounts.categories[it.lowercase()] ?: 0) }
                .filter { (_, count) -> count > 0 }
        }
    }

    val playChannel: (LiveTvChannel, List<LiveTvChannel>) -> Unit = { channel, zapOrder ->
        LiveTvRepository.markChannelWatched(channel)
        onChannelClick(channel, zapOrder.map { it.id })
    }
    val playFromVisibleList: (LiveTvChannel) -> Unit = { channel ->
        playChannel(channel, visibleChannels)
    }
    val playFromAllChannels: (LiveTvChannel) -> Unit = { channel ->
        playChannel(channel, organizedChannels)
    }
    // No modo organizar, tocar abre a folha do canal em vez de tocar;
    // fora dele, segurar o canal abre a mesma folha.
    val onChannelTap: (LiveTvChannel) -> Unit = { channel ->
        if (organizeMode) {
            organizerChannelId = channel.id
        } else {
            playFromVisibleList(channel)
        }
    }
    val onChannelLongTap: (LiveTvChannel) -> Unit = { channel ->
        organizerChannelId = channel.id
    }

    // Reprise (catch-up): programa passado/do início pelo caminho VOD.
    val catchupScope = rememberCoroutineScope()
    val vodScope = rememberCoroutineScope()
    val playCatchup: (LiveTvChannel, LiveTvEpgProgram) -> Unit = { channel, program ->
        catchupScope.launch {
            val playback = LiveTvRepository.catchupPlayback(channel, program)
            if (playback != null) {
                onVodClick(playback)
            } else {
                NuvioToastController.show(getString(Res.string.live_tv_catchup_unavailable))
            }
        }
    }

    // Lembretes de programa -------------------------------------------------
    val reminders by remember {
        LiveTvRemindersRepository.ensureLoaded()
        LiveTvRemindersRepository.reminders
    }.collectAsStateWithLifecycle()
    val reminderScope = rememberCoroutineScope()
    val toggleReminder: (LiveTvChannel, LiveTvEpgProgram) -> Unit = { channel, program ->
        reminderScope.launch {
            val message = when (LiveTvRemindersRepository.toggle(channel, program)) {
                LiveTvReminderToggleResult.Added -> getString(Res.string.live_tv_reminder_added)
                LiveTvReminderToggleResult.Removed -> getString(Res.string.live_tv_reminder_removed)
                LiveTvReminderToggleResult.AlreadyStarted ->
                    getString(Res.string.live_tv_reminder_already_started)
                LiveTvReminderToggleResult.PermissionDenied ->
                    getString(Res.string.live_tv_reminder_permission_denied)
            }
            NuvioToastController.show(message)
        }
    }
    val hasReminder: (LiveTvChannel, LiveTvEpgProgram) -> Boolean = { channel, program ->
        reminders.any { it.id == liveTvReminderId(channel.id, program.startMillis, program.title) }
    }

    // Busca por programa ----------------------------------------------------
    // Indice montado fora da thread principal so quando a busca esta em uso
    // e canais/grade mudam; a consulta tem debounce e limite de resultados.
    val programSearchActive = searchQuery.trim().length >= 2 &&
        (section == LiveTvSection.Channels || section == LiveTvSection.Guide)
    val programSearchIndex by produceState<LiveTvProgramSearchIndex?>(
        initialValue = null,
        sourceChannels,
        uiState.epgPrograms,
        guideWindowStart,
        programSearchActive,
    ) {
        if (!programSearchActive) {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.Default) {
            LiveTvProgramSearchIndex.build(sourceChannels, uiState.epgPrograms, epgNowMillis)
        }
    }
    val programSearchResults by produceState<List<LiveTvProgramSearchResult>>(
        initialValue = emptyList(),
        searchQuery,
        programSearchIndex,
        epgNowMillis / 60_000L,
        programSearchActive,
    ) {
        val index = programSearchIndex
        if (!programSearchActive || index == null || index.isEmpty) {
            value = emptyList()
            return@produceState
        }
        delay(250L)
        value = withContext(Dispatchers.Default) {
            index.search(searchQuery, epgNowMillis)
        }
    }
    val onProgramResultClick: (LiveTvProgramSearchResult) -> Unit = { result ->
        if (result.program.isAiringAt(epgNowMillis)) {
            playChannel(
                result.channel,
                programSearchResults.map { it.channel }.distinctBy { it.id },
            )
        } else {
            toggleReminder(result.channel, result.program)
        }
    }

    // Guide ------------------------------------------------------------------------------------
    val guideChannels = remember(
        visibleChannels,
        uiState.epgPrograms,
        guideWindowStart,
        uiState.favoriteChannelIds,
        uiState.channelOrganizer,
    ) {
        val withPrograms = visibleChannels
            .filter { liveTvGuideHasPrograms(uiState.epgPrograms[it.id], guideWindowStart) }
        sortLiveTvChannelsByNumber(
            channels = withPrograms,
            organizer = uiState.channelOrganizer,
            fallback = compareByDescending<LiveTvChannel> {
                it.id in uiState.favoriteChannelIds
            },
        )
    }
    LaunchedEffect(section, guideWindowStart, guideChannels.isNotEmpty()) {
        if (section != LiveTvSection.Guide || guideChannels.isEmpty()) return@LaunchedEffect
        withTimeoutOrNull(3_000L) {
            snapshotFlow { guideScrollState.maxValue }.first { it in 1 until Int.MAX_VALUE }
        }
        val minutesBeforeNow = ((epgNowMillis - guideWindowStart) / 60_000L - 15L).coerceAtLeast(0L)
        val target = with(guideDensity) { (LiveTvGuideDpPerMinute * minutesBeforeNow.toFloat()).roundToPx() }
        guideScrollState.scrollTo(target)
    }

    // Sports -----------------------------------------------------------------------------------
    ScreenActivityEffect(section) { active ->
        if (!active || section != LiveTvSection.Sports) return@ScreenActivityEffect
        while (true) {
            LiveTvSportsRepository.refreshIfStale()
            LiveTvSportsAddonRepository.refreshIfStale()
            delay(30_000L)
        }
    }
    // Indice de canais montado fora da thread principal (lista pode ter
    // dezenas de milhares de canais); so remonta quando a lista muda.
    val sportsChannelIndex by produceState<LiveTvSportsChannelIndex?>(
        initialValue = null,
        organizedChannels,
        section == LiveTvSection.Sports,
    ) {
        if (section != LiveTvSection.Sports) return@produceState
        value = withContext(Dispatchers.Default) {
            runCatching { LiveTvSportsChannelIndex(organizedChannels) }.getOrNull()
        }
    }
    val sportsMatches by produceState(
        initialValue = emptyMap<String, List<LiveTvSportsChannelMatch>>(),
        sportsState.events,
        sportsChannelIndex,
        uiState.epgPrograms,
        section == LiveTvSection.Sports,
    ) {
        val index = sportsChannelIndex
        if (section != LiveTvSection.Sports || index == null) return@produceState
        value = withContext(Dispatchers.Default) {
            runCatching {
                val channelsById = organizedChannels.associateBy { it.id }
                // Encerrado nao casa canal: nao ha o que reproduzir.
                val byName = sportsState.events
                    .filter { it.state != LiveTvSportsState.Finished }
                    .associate { event ->
                    liveTvSportsEventKey(event) to index.match(event)
                }
                // Apoio pela grade numa passada so, e so p/ jogo ao vivo
                // ou nas proximas 48h (grade nao alcanca a semana toda).
                val nowMillis = epgNowMillis
                val unmatched = sportsState.events.filter { event ->
                    byName[liveTvSportsEventKey(event)].isNullOrEmpty() &&
                        event.state != LiveTvSportsState.Finished &&
                        event.startMillis - nowMillis <= 48L * 60L * 60L * 1000L
                }
                if (unmatched.isEmpty()) {
                    byName
                } else {
                    val byEpg = matchSportsEpgChannelsBatch(unmatched, channelsById, uiState.epgPrograms)
                    byName + byEpg
                }
            }.getOrDefault(emptyMap())
        }
    }
    val followedTeams by remember {
        LiveTvSportsTeamsRepository.ensureLoaded()
        LiveTvSportsTeamsRepository.teams
    }.collectAsStateWithLifecycle()
    val followedTeamKeys = remember(followedTeams) { followedTeams.map { it.key }.toSet() }
    val sportsHubPrefs by remember {
        LiveTvSportsHubPrefsRepository.ensureLoaded()
        LiveTvSportsHubPrefsRepository.prefs
    }.collectAsStateWithLifecycle()
    val toggleFollowTeam: (LiveTvSportsCompetitor, String?) -> Unit = { competitor, leagueId ->
        val nowFollowing = LiveTvSportsTeamsRepository.toggle(competitor, leagueId)
        reminderScope.launch {
            NuvioToastController.show(
                getString(
                    if (nowFollowing) {
                        Res.string.live_tv_sports_team_followed
                    } else {
                        Res.string.live_tv_sports_team_unfollowed
                    },
                    competitor.name,
                ),
            )
        }
    }
    val toggleGameReminder: (LiveTvSportsEvent, LiveTvChannel?) -> Unit = { event, channel ->
        reminderScope.launch {
            val message = when (LiveTvRemindersRepository.toggleGame(event, channel)) {
                LiveTvReminderToggleResult.Added -> getString(Res.string.live_tv_reminder_added)
                LiveTvReminderToggleResult.Removed -> getString(Res.string.live_tv_reminder_removed)
                LiveTvReminderToggleResult.AlreadyStarted ->
                    getString(Res.string.live_tv_reminder_already_started)
                LiveTvReminderToggleResult.PermissionDenied ->
                    getString(Res.string.live_tv_reminder_permission_denied)
            }
            NuvioToastController.show(message)
        }
    }
    val reminderEventKeys = remember(reminders, sportsState.events) {
        sportsState.events
            .filter { event -> reminders.any { it.id == liveTvReminderId("sports:${liveTvSportsEventKey(event)}", event.startMillis, liveTvSportsGameTitle(event)) } }
            .map { liveTvSportsEventKey(it) }
            .toSet()
    }
    // Lembrete de jogo sem canal casado pede a aba de esportes.
    val sportsSectionPending by LiveTvSportsSectionRequest.pending.collectAsStateWithLifecycle()
    LaunchedEffect(sportsSectionPending) {
        if (sportsSectionPending) {
            section = LiveTvSection.Sports
            LiveTvSportsSectionRequest.consume()
        }
    }
    val sportsAddonMatches by produceState(
        initialValue = emptyMap<String, List<LiveTvSportsAddonEvent>>(),
        sportsState.events,
        sportsAddonState.events,
        section == LiveTvSection.Sports,
    ) {
        if (section != LiveTvSection.Sports || sportsAddonState.events.isEmpty()) {
            value = emptyMap()
            return@produceState
        }
        value = withContext(Dispatchers.Default) {
            runCatching {
                sportsState.events
                    .filter { it.state != LiveTvSportsState.Finished }
                    .associate { event ->
                        liveTvSportsEventKey(event) to
                            matchSportsAddonEvents(event, sportsAddonState.events)
                }
            }.getOrDefault(emptyMap())
        }
    }
    val openSportsAddonEvent: (LiveTvSportsAddonEvent) -> Unit = { addonEvent ->
        onSportsEventClick(
            MetaPreview(
                id = addonEvent.id,
                type = addonEvent.type,
                name = addonEvent.name,
                poster = addonEvent.poster,
                posterShape = if (addonEvent.landscape) PosterShape.Landscape else PosterShape.Poster,
            ),
        )
    }
    // SportsHub 10134: tocar canal/evento casado registra a sessao do
    // jogo sob o id que o player conhece -- e ela que alimenta painel
    // trocar fonte, troca automatica e detalhes da partida no player.
    val rememberSportsSession: (LiveTvSportsEvent, String) -> Unit = { event, playbackId ->
        LiveTvSportsSessions.remember(
            playbackId,
            LiveTvSportsSession(
                event = event,
                items = sportsAddonMatches[liveTvSportsEventKey(event)].orEmpty(),
                matches = sportsMatches[liveTvSportsEventKey(event)].orEmpty(),
            ),
        )
    }
    val sportsCanWatchKeys = remember(sportsState.events, sportsMatches, sportsAddonMatches) {
        liveTvSportsCanWatchKeys(sportsState.events, sportsMatches, sportsAddonMatches)
    }
    val sportsDayEvents = remember(sportsState.events, sportsDayOffset, epgNowMillis / 3_600_000L) {
        liveTvSportsEventsOnDay(sportsState.events, sportsDayOffset, epgNowMillis)
    }
    val sportsPresent = remember(sportsDayEvents) {
        sportsDayEvents.map { liveTvSportsSportOf(it.league) }.distinct()
    }
    val liveSportsCount = sportsState.events.count { it.state == LiveTvSportsState.Live }
    val hasLiveSports = liveSportsCount > 0
    val visibleSports = remember(
        sportsDayEvents,
        sportsFilter,
        followedTeamKeys,
        sportsCanWatchKeys,
    ) {
        sportsDayEvents.filter { event ->
            when {
                sportsFilter == LIVE_TV_SPORTS_FILTER_ALL -> true
                sportsFilter == LIVE_TV_SPORTS_FILTER_LIVE ->
                    event.state == LiveTvSportsState.Live
                sportsFilter == LIVE_TV_SPORTS_FILTER_MY_TEAMS ->
                    event.hasFollowedTeam(followedTeamKeys)
                sportsFilter == LIVE_TV_SPORTS_FILTER_CAN_WATCH ->
                    liveTvSportsEventKey(event) in sportsCanWatchKeys
                sportsFilter.startsWith("sport:") ->
                    liveTvSportsSportOf(event.league) == sportsFilter.removePrefix("sport:")
                else -> event.league.id == sportsFilter
            }
        }
    }
    val sportsLeagueGroups = remember(
        visibleSports,
        sportsHubPrefs.favoriteLeagueIds,
        followedTeamKeys,
    ) {
        liveTvSportsGroupByLeague(
            events = visibleSports,
            favoriteLeagueIds = sportsHubPrefs.favoriteLeagueIds,
            followedTeamKeys = followedTeamKeys,
        )
    }
    val liveNowSports = remember(sportsState.events, followedTeamKeys) {
        sportsState.events
            .filter { it.state == LiveTvSportsState.Live }
            .sortedWith(
                compareByDescending<LiveTvSportsEvent> { it.hasFollowedTeam(followedTeamKeys) }
                    .thenBy { it.startMillis },
            )
    }
    LaunchedEffect(sportsPresent, hasLiveSports, sportsFilter, sportsDayOffset) {
        val valid = sportsFilter == LIVE_TV_SPORTS_FILTER_ALL ||
            sportsFilter == LIVE_TV_SPORTS_FILTER_MY_TEAMS ||
            sportsFilter == LIVE_TV_SPORTS_FILTER_CAN_WATCH ||
            (sportsFilter == LIVE_TV_SPORTS_FILTER_LIVE && hasLiveSports && sportsDayOffset == 0) ||
            (sportsFilter.startsWith("sport:") &&
                sportsFilter.removePrefix("sport:") in sportsPresent)
        if (!valid && sportsState.hasLoaded) sportsFilter = LIVE_TV_SPORTS_FILTER_ALL
    }

    // On Demand --------------------------------------------------------------------------------
    val hasVodProvider = uiState.hasVodSource
    LaunchedEffect(section, vodKind, hasVodProvider) {
        if (section == LiveTvSection.OnDemand && hasVodProvider) LiveTvOnDemandRepository.ensureLoaded(vodKind)
    }
    val vodCatalog = onDemandState.catalog(vodKind)
    val isSectionRefreshing = when (section) {
        LiveTvSection.Channels -> uiState.isLoading
        LiveTvSection.Guide -> uiState.isEpgLoading
        LiveTvSection.Sports -> sportsState.isLoading
        LiveTvSection.OnDemand -> vodCatalog.isLoading
    }
    val sectionRefreshError = when (section) {
        LiveTvSection.Channels -> uiState.errorMessage
        LiveTvSection.Guide -> uiState.epgErrorMessage
        LiveTvSection.Sports -> sportsState.errorMessage
        LiveTvSection.OnDemand -> vodCatalog.errorMessage
    }
    var pendingRefreshSection by remember { mutableStateOf<LiveTvSection?>(null) }
    var sawRefreshLoading by remember { mutableStateOf(false) }
    LaunchedEffect(section) {
        if (pendingRefreshSection != section) pendingRefreshSection = null
    }
    LaunchedEffect(pendingRefreshSection, isSectionRefreshing) {
        if (pendingRefreshSection == null) return@LaunchedEffect
        if (isSectionRefreshing) {
            sawRefreshLoading = true
            return@LaunchedEffect
        }
        if (!sawRefreshLoading) return@LaunchedEffect
        pendingRefreshSection = null
        sawRefreshLoading = false
        val message = when {
            !sectionRefreshError.isNullOrBlank() -> getString(Res.string.live_tv_refresh_failed, sectionRefreshError)
            section == LiveTvSection.Channels -> getString(Res.string.live_tv_refresh_channels_done, uiState.channels.size)
            else -> getString(Res.string.live_tv_refresh_done)
        }
        NuvioToastController.show(message)
    }
    val refreshSpin = remember { Animatable(0f) }
    LaunchedEffect(isSectionRefreshing) {
        if (isSectionRefreshing) {
            refreshSpin.snapTo(0f)
            refreshSpin.animateTo(
                targetValue = 360f,
                animationSpec = infiniteRepeatable(tween(durationMillis = 900, easing = LinearEasing)),
            )
        } else {
            refreshSpin.snapTo(0f)
        }
    }
    val refreshRotation: () -> Float = { refreshSpin.value }
    // VOD do usuario no modo infantil: sem classificacao/genero no
    // item, vale a regra do desconhecido + packs por nome/categoria.
    val kidsVodItems = remember(
        vodCatalog.catalog.items,
        vodCatalog.catalog.categories,
        kidsState.config,
    ) {
        if (!kidsState.isActive) {
            vodCatalog.catalog.items
        } else {
            val categoryNames = vodCatalog.catalog.categories
                .associate { it.id to it.name }
            vodCatalog.catalog.items.filter { item ->
                kidsAllows(
                    kidsState.config,
                    item.kidsContent(categoryNames[item.categoryId.orEmpty()]),
                )
            }
        }
    }
    val vodChipCounts = remember(kidsVodItems, searchQuery) {
        val searched = filterLiveTvVodItems(kidsVodItems, null, searchQuery)
        searched.groupingBy { it.categoryId.orEmpty() }.eachCount() + (LIVE_TV_VOD_COUNT_ALL to searched.size)
    }
    val visibleVod = remember(kidsVodItems, vodCategoryId, searchQuery) {
        filterLiveTvVodItems(kidsVodItems, vodCategoryId, searchQuery)
    }
    // Visao "Todas" sem busca: fileiras por categoria (recentes
    // primeiro), igual a aba inicial; categoria/busca volta p/ grade.
    val recentlyAddedLabel = stringResource(Res.string.live_tv_on_demand_recently_added)
    val vodSections = remember(kidsVodItems, vodCatalog.catalog.categories, recentlyAddedLabel, uncategorizedLabel) {
        buildLiveTvVodSections(
            categories = vodCatalog.catalog.categories,
            items = kidsVodItems,
            recentlyAddedTitle = recentlyAddedLabel,
            uncategorizedTitle = uncategorizedLabel,
        )
    }
    LaunchedEffect(vodKind, vodCategoryId, searchQuery) {
        vodGridLimit = LIVE_TV_VOD_GRID_MAX_ITEMS
    }

    LaunchedEffect(scrollToTopRequests) {
        scrollToTopRequests.collect {
            listState.animateScrollToItem(0)
        }
    }

    LaunchedEffect(searchQuery, filterMode, selectedCategoryName, selectedSourceKey, section, vodKind, vodCategoryId, sportsFilter) {
        listState.scrollToItem(0)
    }

    LaunchedEffect(categoryOptions, filterMode, selectedCategoryName) {
        if (filterMode == LiveTvChannelFilterMode.Category && selectedCategoryName != null) {
            val selectedStillExists = categoryOptions.any { option ->
                option.mode == LiveTvChannelFilterMode.Category && option.categoryName == selectedCategoryName
            }
            if (!selectedStillExists) {
                filterMode = LiveTvChannelFilterMode.All
                selectedCategoryName = null
            }
        }
    }

    val tokens = MaterialTheme.nuvio
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val screenBackground = if (LocalDynamicArtworkBackgroundActive.current) {
        Color.Transparent
    } else {
        tokens.colors.background
    }
    val listTopPadding = statusBarTop + nuvioPlatformExtraTopPadding

    val density = LocalDensity.current
    val controlsTopPadding by remember(listTopPadding) {
        derivedStateOf {
            val offset = listState.layoutInfo.visibleItemsInfo
                .firstOrNull { it.key == ChannelControlsKey }
                ?.offset
                ?: return@derivedStateOf listTopPadding
            (listTopPadding - with(density) { offset.toDp() }).coerceIn(0.dp, listTopPadding)
        }
    }

    val hasLiveTvContent = uiState.hasPlaylist || uiState.hasAddonChannels ||
        uiState.isAddonChannelsLoading || uiState.hasVodSource
    val showChannelControls = !(uiState.isLoading && uiState.channels.isEmpty()) &&
        hasLiveTvContent &&
        !(!uiState.errorMessage.isNullOrBlank() && uiState.channels.isEmpty()) &&
        uiState.channels.isNotEmpty()

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    val gridColumns = ((maxWidth - LiveTvScreenHorizontalPadding * 2) / LiveTvGridMinCellWidth)
        .toInt()
        .coerceIn(3, 8)
    val vodColumns = ((maxWidth - LiveTvScreenHorizontalPadding * 2) / LiveTvVodMinCellWidth)
        .toInt()
        .coerceIn(3, 8)
    val searchAvailable = when (section) {
        LiveTvSection.Channels, LiveTvSection.Guide -> showChannelControls
        LiveTvSection.OnDemand -> hasVodProvider
        LiveTvSection.Sports -> false
    }
        NuvioScreen(
            modifier = Modifier.fillMaxSize(),
            horizontalPadding = LiveTvScreenHorizontalPadding,
            topPadding = 0.dp,
            listState = listState,
            autoHidesNativeTabBar = true,
        ) {
            stickyHeader(key = ChannelControlsKey) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .nuvioScreenSideBleed()
                        .appBackgroundCover(screenBackground)
                        .liveTvBlockPointerPassThrough()
                        .padding(horizontal = LiveTvScreenHorizontalPadding)
                        .padding(top = listTopPadding),
                ) {
                    NuvioScreenHeader(
                        title = stringResource(Res.string.live_tv_title),
                        includeStatusBarPadding = false,
                        actions = {
                            if (searchAvailable) {
                                NuvioIconActionButton(
                                    icon = if (isSearchVisible) Icons.Rounded.Close else Icons.Rounded.Search,
                                    contentDescription = stringResource(Res.string.live_tv_action_search),
                                    onClick = {
                                        if (isSearchVisible) searchQuery = ""
                                        isSearchVisible = !isSearchVisible
                                    },
                                )
                            }
                            if (showChannelControls && section == LiveTvSection.Channels) {
                                NuvioIconActionButton(
                                    icon = if (uiState.isChannelGridEnabled) {
                                        Icons.AutoMirrored.Rounded.ViewList
                                    } else {
                                        Icons.Rounded.GridView
                                    },
                                    contentDescription = stringResource(
                                        if (uiState.isChannelGridEnabled) {
                                            Res.string.live_tv_action_list_view
                                        } else {
                                            Res.string.live_tv_action_grid_view
                                        },
                                    ),
                                    onClick = {
                                        LiveTvRepository.setChannelGridEnabled(!uiState.isChannelGridEnabled)
                                    },
                                )
                            }
                            if (showChannelControls && !kidsState.isLocked &&
                                (section == LiveTvSection.Channels ||
                                    section == LiveTvSection.Guide)
                            ) {
                                NuvioIconActionButton(
                                    icon = Icons.Rounded.Tune,
                                    contentDescription = stringResource(
                                        if (organizeMode) {
                                            Res.string.live_tv_organize_done
                                        } else {
                                            Res.string.live_tv_organize_action
                                        },
                                    ),
                                    onClick = { organizeMode = !organizeMode },
                                )
                                NuvioIconActionButton(
                                    icon = Icons.Rounded.Schedule,
                                    contentDescription = stringResource(
                                        Res.string.live_tv_record_rules_action,
                                    ),
                                    onClick = {
                                        ruleInitialProgramTitle = null
                                        ruleInitialChannelId = null
                                        showRecordingRules = true
                                    },
                                )
                            }
                            if (section == LiveTvSection.Sports) {
                                NuvioIconActionButton(
                                    icon = if (sportsHubPrefs.hideScores) {
                                        Icons.Rounded.VisibilityOff
                                    } else {
                                        Icons.Rounded.Visibility
                                    },
                                    contentDescription = stringResource(
                                        if (sportsHubPrefs.hideScores) {
                                            Res.string.live_tv_sports_show_scores
                                        } else {
                                            Res.string.live_tv_sports_hide_scores
                                        },
                                    ),
                                    onClick = {
                                        LiveTvSportsHubPrefsRepository
                                            .setHideScores(!sportsHubPrefs.hideScores)
                                    },
                                )
                                NuvioIconActionButton(
                                    icon = if (followedTeamKeys.isNotEmpty()) {
                                        Icons.Rounded.Star
                                    } else {
                                        Icons.Rounded.StarBorder
                                    },
                                    contentDescription = stringResource(
                                        Res.string.live_tv_sports_choose_teams,
                                    ),
                                    onClick = { showSportsTeamPicker = true },
                                )
                            }
                            if (hasLiveTvContent || section == LiveTvSection.Sports) {
                                NuvioIconActionButton(
                                    icon = Icons.Rounded.Refresh,
                                    contentDescription = stringResource(Res.string.action_retry),
                                    modifier = Modifier.graphicsLayer { rotationZ = refreshRotation() },
                                    onClick = {
                                        if (isSectionRefreshing) return@NuvioIconActionButton
                                        pendingRefreshSection = section
                                        sawRefreshLoading = false
                                        when (section) {
                                            LiveTvSection.Channels -> LiveTvRepository.reloadChannels()
                                            LiveTvSection.Guide -> LiveTvRepository.reloadEpg()
                                            LiveTvSection.Sports -> {
                                                LiveTvSportsRepository.refresh()
                                                LiveTvSportsAddonRepository.refresh()
                                            }
                                            LiveTvSection.OnDemand -> LiveTvOnDemandRepository.refresh(vodKind)
                                        }
                                    },
                                )
                            }
                        },
                    )
                    // Abas sempre: o SportsHub abre sem playlist e a
                    // TV ao vivo continua no lugar (decisao do Davi).
                    run {
                        LiveTvSectionTabs(
                            selected = section,
                            onSelected = { selected ->
                                if (selected != section) {
                                    searchQuery = ""
                                    isSearchVisible = false
                                    section = selected
                                }
                            },
                        )
                    }
                    if (showChannelControls &&
                        (section == LiveTvSection.Channels || section == LiveTvSection.Guide)
                    ) {
                        LiveTvChannelControls(
                            searchVisible = isSearchVisible,
                            searchQuery = searchQuery,
                            onSearchQueryChange = { searchQuery = it },
                            filterMode = filterMode,
                            selectedCategoryName = selectedCategoryName,
                            allLabel = allChannelsLabel,
                            favoritesLabel = favoritesLabel,
                            showRecents = hasRecents,
                            showFavorites = hasFavorites,
                            categories = categoryChips,
                            counts = channelChipCounts,
                            onAllSelected = {
                                filterMode = LiveTvChannelFilterMode.All
                                selectedCategoryName = null
                            },
                            onRecentsSelected = {
                                filterMode = LiveTvChannelFilterMode.Recents
                                selectedCategoryName = null
                            },
                            onClearRecents = LiveTvRepository::clearRecentChannels,
                            onFavoritesSelected = {
                                filterMode = LiveTvChannelFilterMode.Favorites
                                selectedCategoryName = null
                            },
                            onGroupSelected = { category ->
                                filterMode = LiveTvChannelFilterMode.Category
                                selectedCategoryName = category
                            },
                            sources = displayChannelSources,
                            selectedSourceKey = selectedSourceKey,
                            totalChannelCount = organizedChannels.size,
                            onSourceSelected = { sourceKey ->
                                LiveTvRepository.setSelectedChannelSourceKey(sourceKey)
                                filterMode = LiveTvChannelFilterMode.All
                                selectedCategoryName = null
                            },
                        )
                    }
                    if (organizeMode && showChannelControls &&
                        (section == LiveTvSection.Channels || section == LiveTvSection.Guide)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = stringResource(Res.string.live_tv_organize_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.nuvio.colors.textMuted,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                LiveTvPanelFilterChip(
                                    label = stringResource(
                                        Res.string.live_tv_organize_show_hidden,
                                    ) + " · " + stringResource(
                                        Res.string.live_tv_organize_hidden_count,
                                        hiddenChannelCount.toString(),
                                    ),
                                    selected = showHiddenChannels,
                                    onClick = {
                                        showHiddenChannels = !showHiddenChannels
                                    },
                                )
                                LiveTvPanelFilterChip(
                                    label = stringResource(
                                        Res.string.live_tv_organize_categories,
                                    ),
                                    selected = false,
                                    onClick = { showCustomCategories = true },
                                )
                                LiveTvPanelFilterChip(
                                    label = stringResource(Res.string.live_tv_organize_done),
                                    selected = false,
                                    onClick = { organizeMode = false },
                                )
                            }
                        }
                    }
                    if (section == LiveTvSection.Guide && guideChannels.isNotEmpty()) {
                        LiveTvGuideTimeRuler(
                            scrollState = guideScrollState,
                            windowStart = guideWindowStart,
                            nowMillis = epgNowMillis,
                        )
                    }
                    if (section == LiveTvSection.Sports) {
                        LiveTvSportsDayStrip(
                            selectedOffset = sportsDayOffset,
                            nowMillis = epgNowMillis,
                            onOffsetSelected = { sportsDayOffset = it },
                        )
                        LiveTvSportsHubChips(
                            allLabel = allChannelsLabel,
                            sportsPresent = sportsPresent,
                            liveCount = liveSportsCount,
                            showLiveChip = sportsDayOffset == 0,
                            followedCount = sportsDayEvents.count {
                                it.hasFollowedTeam(followedTeamKeys)
                            },
                            canWatchCount = sportsDayEvents.count {
                                liveTvSportsEventKey(it) in sportsCanWatchKeys
                            },
                            selectedFilter = sportsFilter,
                            onFilterSelected = { sportsFilter = it },
                        )
                    }
                    if (section == LiveTvSection.OnDemand && hasVodProvider) {
                        AnimatedVisibility(visible = isSearchVisible) {
                            LiveTvSearchField(
                                query = searchQuery,
                                onQueryChange = { searchQuery = it },
                                placeholder = stringResource(Res.string.live_tv_on_demand_search_placeholder),
                                modifier = Modifier.padding(bottom = 8.dp),
                            )
                        }
                        LiveTvOnDemandControls(
                            kind = vodKind,
                            moviesLabel = stringResource(Res.string.live_tv_on_demand_movies),
                            seriesLabel = stringResource(Res.string.live_tv_on_demand_series),
                            allLabel = allChannelsLabel,
                            categories = vodCatalog.catalog.categories,
                            selectedCategoryId = vodCategoryId,
                            counts = vodChipCounts,
                            onKindSelected = { kind ->
                                if (kind != vodKind) {
                                    vodKind = kind
                                    vodCategoryId = null
                                }
                            },
                            onCategorySelected = { vodCategoryId = it },
                        )
                    }
                }
            }

            if (hasLiveTvContent && section == LiveTvSection.Guide && uiState.channels.isNotEmpty()) {
                when {
                    programSearchResults.isNotEmpty() -> liveTvProgramSearchResults(
                        results = programSearchResults,
                        nowMillis = epgNowMillis,
                        hasReminder = hasReminder,
                        onResultClick = onProgramResultClick,
                        onReminderClick = toggleReminder,
                    )

                    guideChannels.isNotEmpty() -> liveTvGuideRows(
                        channels = guideChannels,
                        epgPrograms = uiState.epgPrograms,
                        scrollState = guideScrollState,
                        windowStart = guideWindowStart,
                        nowMillis = epgNowMillis,
                        channelNumbers = channelNumbers,
                        hiddenChannelIds = hiddenChannelIds,
                        onChannelLongClick = onChannelLongTap,
                        onChannelClick = { channel ->
                            if (organizeMode) {
                                organizerChannelId = channel.id
                            } else {
                                playChannel(channel, guideChannels)
                            }
                        },
                        onProgramClick = { channel, program ->
                            when {
                                program.isAiringAt(epgNowMillis) ->
                                    playChannel(channel, guideChannels)
                                channel.isCatchupAvailable(program, epgNowMillis) ->
                                    playCatchup(channel, program)
                                else -> guideChannelId = channel.id
                            }
                        },
                    )

                    uiState.isEpgLoading -> liveTvLoadingItem()

                    else -> item {
                        HomeEmptyStateCard(
                            title = stringResource(
                                if (visibleChannels.isEmpty()) Res.string.live_tv_no_matching_channels_title else Res.string.live_tv_guide_empty_title,
                            ),
                            message = stringResource(
                                if (visibleChannels.isEmpty()) Res.string.live_tv_no_matching_channels_message else Res.string.live_tv_guide_empty_message,
                            ),
                        )
                    }
                }
            } else if (section == LiveTvSection.Sports) {
                // SportsHub sem playlist: placar/folha nao dependem de
                // lista; canal casado so aparece se houver lista/addon.
                when {
                    sportsState.events.isEmpty() && (sportsState.isLoading || !sportsState.hasLoaded) -> liveTvLoadingItem()

                    sportsState.events.isEmpty() && sportsState.errorMessage != null -> item {
                        HomeEmptyStateCard(
                            title = stringResource(Res.string.live_tv_sports_load_failed),
                            message = sportsState.errorMessage.orEmpty(),
                            actionLabel = stringResource(Res.string.action_retry),
                            onActionClick = LiveTvSportsRepository::refresh,
                        )
                    }

                    sportsFilter == LIVE_TV_SPORTS_FILTER_MY_TEAMS &&
                        followedTeamKeys.isEmpty() -> item {
                        HomeEmptyStateCard(
                            title = stringResource(Res.string.live_tv_sports_my_teams_empty_title),
                            message = stringResource(Res.string.live_tv_sports_my_teams_empty_message),
                            actionLabel = stringResource(Res.string.live_tv_sports_choose_teams),
                            onActionClick = { showSportsTeamPicker = true },
                        )
                    }

                    visibleSports.isEmpty() -> item {
                        HomeEmptyStateCard(
                            title = stringResource(Res.string.live_tv_sports_empty_title),
                            message = stringResource(Res.string.live_tv_sports_empty_message),
                        )
                    }

                    else -> {
                        // Placar salvo/pausa ESPN nomeados, nunca disfarcados de ao vivo.
                        if (sportsState.rateLimitedUntilMillis > epgNowMillis ||
                            (sportsState.isStaleCache && sportsState.isLoading)
                        ) {
                            item(key = "sports-cache-notice") {
                                Text(
                                    text = stringResource(
                                        if (sportsState.rateLimitedUntilMillis > epgNowMillis) {
                                            Res.string.live_tv_sports_rate_limited
                                        } else {
                                            Res.string.live_tv_sports_cached
                                        },
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.nuvio.colors.textMuted,
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                                )
                            }
                        }
                        // Live now e sempre de agora: so em hoje e sem
                        // filtro estreitando a lista.
                        if (sportsDayOffset == 0 &&
                            sportsFilter == LIVE_TV_SPORTS_FILTER_ALL &&
                            liveNowSports.isNotEmpty()
                        ) {
                            item(key = "sports-live-now") {
                                LiveTvSportsLiveNow(
                                    events = liveNowSports,
                                    hideScores = sportsHubPrefs.hideScores,
                                    nowMillis = epgNowMillis,
                                    onEventClick = { event ->
                                        sportsGameSheetKey = liveTvSportsEventKey(event)
                                    },
                                    onSeeAll = { sportsFilter = LIVE_TV_SPORTS_FILTER_LIVE },
                                )
                            }
                        }
                        sportsLeagueGroups.forEach { group ->
                            item(key = "sports-league:${group.league.id}") {
                                LiveTvSportsLeagueHeader(
                                    group = group,
                                    isFavorite = group.league.id in sportsHubPrefs.favoriteLeagueIds,
                                    isCollapsed = group.league.id in sportsHubPrefs.collapsedLeagueIds,
                                    onToggleCollapsed = {
                                        LiveTvSportsHubPrefsRepository
                                            .toggleCollapsedLeague(group.league.id)
                                    },
                                    onToggleFavorite = {
                                        LiveTvSportsHubPrefsRepository
                                            .toggleFavoriteLeague(group.league.id)
                                    },
                                )
                            }
                            if (group.league.id !in sportsHubPrefs.collapsedLeagueIds) {
                                liveTvSportsList(
                                    events = group.events,
                                    matchedChannels = sportsMatches,
                                    matchedAddonEvents = sportsAddonMatches,
                                    nowMillis = epgNowMillis,
                                    followedTeamKeys = followedTeamKeys,
                                    reminderEventKeys = reminderEventKeys,
                                    hideScores = sportsHubPrefs.hideScores,
                                    onEventClick = { event ->
                                        sportsGameSheetKey = liveTvSportsEventKey(event)
                                    },
                                    onChannelClick = { event, channel ->
                                        rememberSportsSession(event, channel.id)
                                        playFromAllChannels(channel)
                                    },
                                    onAddonEventClick = { event, addonEvent ->
                                        rememberSportsSession(event, addonEvent.id)
                                        openSportsAddonEvent(addonEvent)
                                    },
                                    onToggleFollowTeam = toggleFollowTeam,
                                    onToggleReminder = toggleGameReminder,
                                )
                            }
                        }
                    }
                }
            } else if ((uiState.hasPlaylist || uiState.hasVodSource) && section == LiveTvSection.OnDemand) {
                when {
                    !hasVodProvider -> item {
                        HomeEmptyStateCard(
                            title = stringResource(Res.string.live_tv_on_demand_unavailable_title),
                            message = stringResource(Res.string.live_tv_on_demand_unavailable_message),
                        )
                    }

                    vodCatalog.catalog.items.isEmpty() && (vodCatalog.isLoading || !vodCatalog.hasLoaded) -> liveTvVodSkeletonRows()

                    vodCatalog.catalog.items.isEmpty() && vodCatalog.errorMessage != null -> item {
                        HomeEmptyStateCard(
                            title = stringResource(Res.string.live_tv_on_demand_load_failed),
                            message = vodCatalog.errorMessage.orEmpty(),
                            actionLabel = stringResource(Res.string.action_retry),
                            onActionClick = { LiveTvOnDemandRepository.refresh(vodKind) },
                        )
                    }

                    visibleVod.isEmpty() -> item {
                        HomeEmptyStateCard(
                            title = stringResource(Res.string.live_tv_on_demand_empty_title),
                            message = stringResource(Res.string.live_tv_on_demand_empty_message),
                        )
                    }

                    else -> {
                        // Falha de uma fonte nao esconde o catalogo das
                        // outras: o motivo aparece acima da grade.
                        vodCatalog.errorMessage?.takeIf(String::isNotBlank)?.let { problem ->
                            item(key = "vod-partial-error") {
                                Text(
                                    text = problem,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.nuvio.colors.textMuted,
                                    modifier = Modifier.padding(vertical = 4.dp),
                                )
                            }
                        }
                        if (vodCategoryId == null && searchQuery.isBlank()) {
                            liveTvVodCategoryRows(
                                sections = vodSections,
                                onItemClick = { item ->
                                    when (item.kind) {
                                        LiveTvVodKind.Movies -> movieSheetItemId = item.id
                                        LiveTvVodKind.Series -> seriesSheetItemId = item.id
                                    }
                                },
                                onCategoryClick = { categoryId -> vodCategoryId = categoryId },
                            )
                            if (vodCatalog.isLoading) {
                                item(key = "vod-loading-more") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 16.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        CircularProgressIndicator(
                                            color = MaterialTheme.nuvio.colors.accent,
                                            strokeWidth = 2.dp,
                                        )
                                    }
                                }
                            }
                        } else {
                            // Grade paginada: renderiza um bloco por
                            // vez; "mostrar mais" cresce o bloco sem
                            // compor a lista gigante inteira.
                            val cappedVod = visibleVod.take(vodGridLimit)
                            liveTvVodGrid(
                                items = cappedVod,
                                columns = vodColumns,
                                gap = LiveTvGridGap,
                                onItemClick = { item ->
                                    when (item.kind) {
                                        LiveTvVodKind.Movies -> movieSheetItemId = item.id
                                        LiveTvVodKind.Series -> seriesSheetItemId = item.id
                                    }
                                },
                            )
                            if (visibleVod.size > cappedVod.size) {
                                item(key = "vod-grid-capped") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = stringResource(
                                                Res.string.live_tv_vod_showing_some,
                                                cappedVod.size,
                                                visibleVod.size,
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.nuvio.colors.textMuted,
                                        )
                                        Button(onClick = { vodGridLimit += LIVE_TV_VOD_GRID_MAX_ITEMS }) {
                                            Text(text = stringResource(Res.string.live_tv_vod_show_more))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else when {
                (uiState.isLoading || uiState.isAddonChannelsLoading) &&
                    uiState.channels.isEmpty() -> {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 64.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                color = MaterialTheme.nuvio.colors.accent,
                                strokeWidth = 2.dp,
                            )
                        }
                    }
                }

                !hasLiveTvContent -> {
                    item {
                        HomeEmptyStateCard(
                            title = stringResource(Res.string.live_tv_empty_setup_title),
                            message = stringResource(Res.string.live_tv_empty_setup_message),
                            actionLabel = stringResource(Res.string.live_tv_empty_setup_action),
                            onActionClick = onOpenSettings,
                        )
                    }
                }

                !uiState.errorMessage.isNullOrBlank() && uiState.channels.isEmpty() -> {
                    item {
                        HomeEmptyStateCard(
                            title = stringResource(Res.string.live_tv_load_failed),
                            message = uiState.errorMessage.orEmpty(),
                            actionLabel = stringResource(Res.string.action_retry),
                            onActionClick = LiveTvRepository::reloadChannels,
                        )
                    }
                }

                uiState.channels.isEmpty() -> {
                    item {
                        HomeEmptyStateCard(
                            title = stringResource(Res.string.live_tv_empty_title),
                            message = stringResource(Res.string.live_tv_empty_message),
                            actionLabel = stringResource(Res.string.action_retry),
                            onActionClick = LiveTvRepository::reloadChannels,
                        )
                    }
                }

                else -> {
                    if (matchingCategories.isNotEmpty()) {
                        liveTvCategorySearchResults(
                            categories = matchingCategories,
                            showChannelsHeader = visibleChannels.isNotEmpty() &&
                                programSearchResults.isEmpty(),
                            onCategoryClick = { category ->
                                filterMode = LiveTvChannelFilterMode.Category
                                selectedCategoryName = category
                                searchQuery = ""
                                isSearchVisible = false
                            },
                        )
                    }
                    if (programSearchResults.isNotEmpty()) {
                        liveTvProgramSearchResults(
                            results = programSearchResults,
                            nowMillis = epgNowMillis,
                            hasReminder = hasReminder,
                            onResultClick = onProgramResultClick,
                            onReminderClick = toggleReminder,
                            showChannelsHeader = visibleChannels.isNotEmpty(),
                        )
                    }
                    if (visibleChannels.isEmpty()) {
                        if (matchingCategories.isEmpty() && programSearchResults.isEmpty()) {
                            item {
                                HomeEmptyStateCard(
                                    title = stringResource(Res.string.live_tv_no_matching_channels_title),
                                    message = stringResource(Res.string.live_tv_no_matching_channels_message),
                                )
                            }
                        }
                    } else if (channelGroupSections != null) {
                        channelGroupSections.forEach { groupSection ->
                            val isGroupCollapsed =
                                groupSection.key in collapsedChannelGroups
                            item(key = "channel-group-header:${groupSection.key}") {
                                LiveTvChannelGroupHeader(
                                    section = groupSection,
                                    isCollapsed = isGroupCollapsed,
                                    onToggleCollapsed = {
                                        LiveTvChannelGroupsRepository
                                            .toggleCollapsed(groupSection.key)
                                    },
                                )
                            }
                            if (!isGroupCollapsed) {
                                if (groupSection.kind ==
                                    LiveTvChannelGroupKind.Recents
                                ) {
                                    item(key = "channel-group-recents:${groupSection.key}") {
                                        LazyRow(
                                            horizontalArrangement =
                                                Arrangement.spacedBy(LiveTvGridGap),
                                        ) {
                                            items(
                                                items = groupSection.channels,
                                                key = { channel ->
                                                    "recent:${channel.id}"
                                                },
                                            ) { channel ->
                                                LiveTvChannelGridCell(
                                                    channel = channel,
                                                    channelNumber =
                                                        channelNumbers[channel.id],
                                                    isHidden =
                                                        channel.id in hiddenChannelIds,
                                                    isFavorite = channel.id in
                                                        uiState.favoriteChannelIds,
                                                    currentProgramTitle =
                                                        uiState.epgPrograms[channel.id]
                                                            ?.firstOrNull {
                                                                it.isAiringAt(epgNowMillis)
                                                            }
                                                            ?.title,
                                                    onFavoriteClick = {
                                                        LiveTvRepository
                                                            .toggleFavoriteChannel(channel.id)
                                                    },
                                                    onPlayClick = { onChannelTap(channel) },
                                                    onLongClick = {
                                                        onChannelLongTap(channel)
                                                    },
                                                    modifier = Modifier.width(132.dp),
                                                )
                                            }
                                        }
                                    }
                                } else if (uiState.isChannelGridEnabled) {
                                    liveTvChannelGrid(
                                        channels = groupSection.channels,
                                        columns = gridColumns,
                                        favoriteChannelIds = uiState.favoriteChannelIds,
                                        onFavoriteClick = { channel ->
                                            LiveTvRepository.toggleFavoriteChannel(channel.id)
                                        },
                                        onPlayClick = onChannelTap,
                                        onLongClick = onChannelLongTap,
                                        channelNumbers = channelNumbers,
                                        hiddenChannelIds = hiddenChannelIds,
                                        epgPrograms = uiState.epgPrograms,
                                        nowMillis = epgNowMillis,
                                        keyPrefix = groupSection.key,
                                    )
                                } else {
                                    liveTvChannelList(
                                        channels = groupSection.channels,
                                        favoriteChannelIds = uiState.favoriteChannelIds,
                                        uncategorizedGroupName = uncategorizedLabel,
                                        groupForChannel = groupForSelectedSource,
                                        onFavoriteClick = { channel ->
                                            LiveTvRepository.toggleFavoriteChannel(channel.id)
                                        },
                                        onPlayClick = onChannelTap,
                                        onLongClick = onChannelLongTap,
                                        channelNumbers = channelNumbers,
                                        hiddenChannelIds = hiddenChannelIds,
                                        epgPrograms = uiState.epgPrograms,
                                        nowMillis = epgNowMillis,
                                        onGuideClick = { channel ->
                                            guideChannelId = channel.id
                                        },
                                        keyPrefix = groupSection.key,
                                    )
                                }
                            }
                        }
                    } else if (uiState.isChannelGridEnabled) {
                        liveTvChannelGrid(
                            channels = visibleChannels,
                            columns = gridColumns,
                            favoriteChannelIds = uiState.favoriteChannelIds,
                            onFavoriteClick = { channel -> LiveTvRepository.toggleFavoriteChannel(channel.id) },
                            onPlayClick = onChannelTap,
                            onLongClick = onChannelLongTap,
                            channelNumbers = channelNumbers,
                            hiddenChannelIds = hiddenChannelIds,
                            epgPrograms = uiState.epgPrograms,
                            nowMillis = epgNowMillis,
                        )
                    } else {
                        liveTvChannelList(
                            channels = visibleChannels,
                            favoriteChannelIds = uiState.favoriteChannelIds,
                            uncategorizedGroupName = uncategorizedLabel,
                            groupForChannel = groupForSelectedSource,
                            onFavoriteClick = { channel -> LiveTvRepository.toggleFavoriteChannel(channel.id) },
                            onPlayClick = onChannelTap,
                            onLongClick = onChannelLongTap,
                            channelNumbers = channelNumbers,
                            hiddenChannelIds = hiddenChannelIds,
                            epgPrograms = uiState.epgPrograms,
                            nowMillis = epgNowMillis,
                            onGuideClick = { channel -> guideChannelId = channel.id },
                        )
                    }
                }
            }
        }

        val sportsSheetEvent = sportsGameSheetKey?.let { key ->
            sportsState.events.firstOrNull { liveTvSportsEventKey(it) == key }
        }
        if (sportsSheetEvent != null) {
            LiveTvSportsGameSheet(
                event = sportsSheetEvent,
                channels = sportsMatches[liveTvSportsEventKey(sportsSheetEvent)].orEmpty(),
                addonEvents = sportsAddonMatches[liveTvSportsEventKey(sportsSheetEvent)].orEmpty(),
                nowMillis = epgNowMillis,
                hideScores = sportsHubPrefs.hideScores,
                followedTeamKeys = followedTeamKeys,
                hasReminder = liveTvSportsEventKey(sportsSheetEvent) in reminderEventKeys,
                onDismiss = { sportsGameSheetKey = null },
                onChannelClick = { channel ->
                    rememberSportsSession(sportsSheetEvent, channel.id)
                    sportsGameSheetKey = null
                    playFromAllChannels(channel)
                },
                onAddonEventClick = { addonEvent ->
                    rememberSportsSession(sportsSheetEvent, addonEvent.id)
                    sportsGameSheetKey = null
                    openSportsAddonEvent(addonEvent)
                },
                onToggleFollowTeam = toggleFollowTeam,
                onToggleReminder = toggleGameReminder,
            )
        }
        if (showSportsTeamPicker) {
            LiveTvSportsTeamPickerSheet(
                options = remember(sportsState.events) {
                    liveTvSportsTeamOptions(sportsState.events)
                },
                followedTeamKeys = followedTeamKeys,
                onDismiss = { showSportsTeamPicker = false },
                onToggleFollowTeam = toggleFollowTeam,
            )
        }

        val guideChannel = guideChannelId?.let { channelId -> uiState.channels.firstOrNull { it.id == channelId } }
        if (guideChannel != null) {
            LiveTvEpgGuideSheet(
                channel = guideChannel,
                programs = uiState.epgPrograms[guideChannel.id].orEmpty(),
                nowMillis = epgNowMillis,
                onPlayClick = {
                    guideChannelId = null
                    playFromVisibleList(guideChannel)
                },
                hasReminder = { program -> hasReminder(guideChannel, program) },
                onReminderClick = { program -> toggleReminder(guideChannel, program) },
                onCatchupClick = { program ->
                    guideChannelId = null
                    playCatchup(guideChannel, program)
                },
                onRecordRuleClick = { program ->
                    guideChannelId = null
                    ruleInitialProgramTitle = program.title
                    ruleInitialChannelId = guideChannel.id
                    showRecordingRules = true
                },
                onDismiss = { guideChannelId = null },
            )
        }

        val organizerChannel = organizerChannelId?.let { channelId ->
            uiState.channels.firstOrNull { it.id == channelId }
        }
        if (organizerChannel != null) {
            LiveTvChannelOrganizerSheet(
                channel = organizerChannel,
                organizer = uiState.channelOrganizer,
                soundState = uiState.channelSound,
                onDismiss = { organizerChannelId = null },
            )
        }
        if (showCustomCategories) {
            LiveTvCustomCategoriesSheet(
                organizer = uiState.channelOrganizer,
                onDismiss = { showCustomCategories = false },
            )
        }
        if (showRecordingRules) {
            LiveTvRecordingRulesSheet(
                channels = uiState.channels,
                nowMillis = epgNowMillis,
                initialProgramTitle = ruleInitialProgramTitle,
                initialChannel = ruleInitialChannelId?.let { channelId ->
                    uiState.channels.firstOrNull { it.id == channelId }
                },
                onDismiss = { showRecordingRules = false },
            )
        }

        val seriesSheetItem = seriesSheetItemId?.let { id ->
            onDemandState.series.catalog.items.firstOrNull { it.id == id }
        }
        if (seriesSheetItem != null) {
            LiveTvSeriesSheet(
                series = seriesSheetItem,
                onEpisodeClick = { episode ->
                    onVodClick(LiveTvOnDemandRepository.episodePlayback(seriesSheetItem, episode))
                },
                onEpisodeDownload = { episode ->
                    val result = LiveTvOnDemandRepository.downloadEpisode(seriesSheetItem, episode)
                    NuvioToastController.show(result.toastMessage())
                },
                onDismiss = { seriesSheetItemId = null },
                onCorrectMatchClick = { vodMatchItemId = seriesSheetItem.id },
            )
        }

        val movieSheetItem = movieSheetItemId?.let { id ->
            onDemandState.movies.catalog.items.firstOrNull { it.id == id }
        }
        if (movieSheetItem != null) {
            LiveTvMovieSheet(
                movie = movieSheetItem,
                onPlayClick = {
                    val playback = LiveTvOnDemandRepository.moviePlayback(movieSheetItem)
                    if (playback != null) {
                        onVodClick(playback)
                    } else {
                        vodScope.launch {
                            NuvioToastController.show(
                                getString(
                                    Res.string.live_tv_vod_error_no_stream,
                                    movieSheetItem.sourceName,
                                ),
                            )
                        }
                    }
                },
                onDownloadClick = {
                    val result = LiveTvOnDemandRepository.downloadMovie(movieSheetItem)
                    NuvioToastController.show(result.toastMessage())
                },
                onDismiss = { movieSheetItemId = null },
                onCorrectMatchClick = { vodMatchItemId = movieSheetItem.id },
            )
        }

        val vodMatchItem = vodMatchItemId?.let { id ->
            onDemandState.movies.catalog.items.firstOrNull { it.id == id }
                ?: onDemandState.series.catalog.items.firstOrNull { it.id == id }
        }
        if (vodMatchItem != null) {
            LiveTvVodMatchSheet(
                item = vodMatchItem,
                onDismiss = { vodMatchItemId = null },
            )
        }
    }
}

private fun LazyListScope.liveTvLoadingItem() {
    item(key = "live-tv-loading") {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 64.dp),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                color = MaterialTheme.nuvio.colors.accent,
                strokeWidth = 2.dp,
            )
        }
    }
}

private const val ChannelControlsKey = "channel-controls"

private const val LIVE_TV_VOD_GRID_MAX_ITEMS = 900

private fun Modifier.liveTvBlockPointerPassThrough(): Modifier =
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent()
            }
        }
    }

private val LiveTvScreenHorizontalPadding = 16.dp
private val LiveTvGridMinCellWidth = 108.dp
private val LiveTvGridGap = 10.dp

private fun LazyListScope.liveTvChannelGrid(
    channels: List<LiveTvChannel>,
    columns: Int,
    favoriteChannelIds: Set<String>,
    onFavoriteClick: (LiveTvChannel) -> Unit,
    onPlayClick: (LiveTvChannel) -> Unit,
    epgPrograms: Map<String, List<LiveTvEpgProgram>>,
    nowMillis: Long,
    onLongClick: (LiveTvChannel) -> Unit = {},
    channelNumbers: Map<String, Int> = emptyMap(),
    hiddenChannelIds: Set<String> = emptySet(),
    keyPrefix: String = "channel",
) {
    val rows = channels.chunked(columns)
    items(
        count = rows.size,
        key = { index -> "$keyPrefix-grid:$columns:${rows[index].first().id}" },
    ) { index ->
        val row = rows[index]
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LiveTvGridGap),
        ) {
            row.forEach { channel ->
                LiveTvChannelGridCell(
                    channel = channel,
                    channelNumber = channelNumbers[channel.id],
                    isHidden = channel.id in hiddenChannelIds,
                    isFavorite = channel.id in favoriteChannelIds,
                    currentProgramTitle = epgPrograms[channel.id]
                        ?.firstOrNull { it.isAiringAt(nowMillis) }
                        ?.title,
                    onFavoriteClick = { onFavoriteClick(channel) },
                    onPlayClick = { onPlayClick(channel) },
                    onLongClick = { onLongClick(channel) },
                    modifier = Modifier.weight(1f),
                )
            }
            repeat(columns - row.size) {
                Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LiveTvChannelGridCell(
    channel: LiveTvChannel,
    isFavorite: Boolean,
    currentProgramTitle: String?,
    onFavoriteClick: () -> Unit,
    onPlayClick: () -> Unit,
    modifier: Modifier = Modifier,
    channelNumber: Int? = null,
    isHidden: Boolean = false,
    onLongClick: () -> Unit = {},
) {
    val tokens = MaterialTheme.nuvio
    Surface(
        modifier = modifier.combinedClickable(
            onClick = onPlayClick,
            onLongClick = onLongClick,
        ),
        color = tokens.colors.surface,
        shape = tokens.shapes.compactCard,
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box {
                ChannelLogo(
                    channel = channel,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(28.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(Color.Black.copy(alpha = 0.45f))
                        .clickable(onClick = onFavoriteClick),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = if (isFavorite) tokens.colors.warning else Color.White,
                    )
                }
            }
            Text(
                text = listOfNotNull(
                    channelNumber?.toString(),
                    channel.name,
                ).joinToString(separator = " · "),
                style = MaterialTheme.typography.labelLarge,
                color = if (isHidden) tokens.colors.textMuted else tokens.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (isHidden) {
                    stringResource(Res.string.live_tv_organize_hidden_badge)
                } else {
                    currentProgramTitle.orEmpty()
                },
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LiveTvSectionTabs(
    selected: LiveTvSection,
    onSelected: (LiveTvSection) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LiveTvSection.entries.forEach { item ->
            val isSelected = item == selected
            Column(
                modifier = Modifier
                    .tvFocusRing(shape = RoundedCornerShape(8.dp))
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onSelected(item) }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(item.label),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isSelected) tokens.colors.textPrimary else tokens.colors.textMuted,
                    maxLines = 1,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .width(24.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (isSelected) tokens.colors.accent else Color.Transparent),
                )
            }
        }
    }
}

@Composable
private fun LiveTvChannelControls(
    searchVisible: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    filterMode: LiveTvChannelFilterMode,
    selectedCategoryName: String?,
    allLabel: String,
    favoritesLabel: String,
    showRecents: Boolean,
    showFavorites: Boolean,
    categories: List<String>,
    counts: LiveTvChannelChipCounts,
    onAllSelected: () -> Unit,
    onRecentsSelected: () -> Unit,
    onClearRecents: () -> Unit,
    onFavoritesSelected: () -> Unit,
    onGroupSelected: (String) -> Unit,
    sources: List<LiveTvChannelSource> = emptyList(),
    selectedSourceKey: String? = null,
    totalChannelCount: Int = 0,
    onSourceSelected: (String?) -> Unit = {},
) {
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(tokens.spacing.listGap),
    ) {
        AnimatedVisibility(visible = searchVisible) {
            LiveTvSearchField(
                query = searchQuery,
                onQueryChange = onSearchQueryChange,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
        ) {
            // Hamburguer fixo: escolher addon/lista; os chips ao
            // lado sao as categorias da fonte escolhida. Com uma
            // fonte so (e nenhuma escolhida) nao aparece.
            if (sources.size > 1 || selectedSourceKey != null) {
                LiveTvSourceSelectorButton(
                    sources = sources,
                    selectedSourceKey = selectedSourceKey,
                    totalChannelCount = totalChannelCount,
                    onSourceSelected = onSourceSelected,
                )
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LiveTvPanelFilterChip(
                    label = allLabel,
                    selected = filterMode == LiveTvChannelFilterMode.All,
                    onClick = onAllSelected,
                    count = counts.all,
                )
                if (showRecents) {
                    LiveTvPanelFilterChip(
                        label = stringResource(Res.string.live_tv_filter_recents),
                        selected = filterMode == LiveTvChannelFilterMode.Recents,
                        onClick = onRecentsSelected,
                        count = counts.recents,
                    )
                    if (filterMode == LiveTvChannelFilterMode.Recents) {
                        LiveTvPanelFilterChip(
                            label = stringResource(Res.string.live_tv_action_clear_recents),
                            selected = false,
                            onClick = onClearRecents,
                        )
                    }
                }
                if (showFavorites) {
                    LiveTvPanelFilterChip(
                        label = favoritesLabel,
                        selected = filterMode == LiveTvChannelFilterMode.Favorites,
                        onClick = onFavoritesSelected,
                        count = counts.favorites,
                    )
                }
                categories.forEach { category ->
                    LiveTvPanelFilterChip(
                        label = category,
                        selected = filterMode == LiveTvChannelFilterMode.Category &&
                            selectedCategoryName.equals(category, ignoreCase = true),
                        onClick = { onGroupSelected(category) },
                        count = counts.categories[category.lowercase()] ?: 0,
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveTvSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = stringResource(Res.string.live_tv_search_placeholder),
) {
    Box(modifier = modifier.fillMaxWidth()) {
        NuvioInputField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = placeholder,
            trailingContent = {
                if (query.isBlank()) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = MaterialTheme.nuvio.colors.textMuted,
                    )
                } else {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = null,
                            tint = MaterialTheme.nuvio.colors.textMuted,
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun LiveTvFilterRow(
    filterMode: LiveTvChannelFilterMode,
    selectedCategoryName: String?,
    allChannelsLabel: String,
    favoritesLabel: String,
    chooseCategoryLabel: String,
    categoryOptions: List<LiveTvCategoryFilterOption>,
    onAllChannelsClick: () -> Unit,
    onFavoritesClick: () -> Unit,
    onCategoryOptionClick: (LiveTvCategoryFilterOption) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LiveTvFilterChip(
            label = allChannelsLabel,
            selected = filterMode == LiveTvChannelFilterMode.All,
            onClick = onAllChannelsClick,
        )
        LiveTvFilterChip(
            label = favoritesLabel,
            selected = filterMode == LiveTvChannelFilterMode.Favorites,
            onClick = onFavoritesClick,
        )
        LiveTvCategoryFilterChip(
            selected = filterMode == LiveTvChannelFilterMode.Category,
            label = selectedCategoryName ?: chooseCategoryLabel,
            options = categoryOptions,
            onOptionClick = onCategoryOptionClick,
        )
    }
}

@Composable
private fun LiveTvFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = Modifier
            .clip(tokens.shapes.chip)
            .background(if (selected) tokens.colors.overlaySelected else tokens.colors.surface)
            .then(
                if (selected) Modifier else Modifier.border(
                    width = NuvioTokens.Border.thin,
                    color = tokens.colors.borderSubtle,
                    shape = tokens.shapes.chip,
                ),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) tokens.colors.accent else tokens.colors.textSecondary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LiveTvCategoryFilterChip(
    selected: Boolean,
    label: String,
    options: List<LiveTvCategoryFilterOption>,
    onOptionClick: (LiveTvCategoryFilterOption) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    var expanded by remember { mutableStateOf(false) }
    val shape = tokens.shapes.chip

    Box(modifier = Modifier.wrapContentSize(Alignment.TopStart)) {
        Row(
            modifier = Modifier
                .clip(shape)
                .background(if (selected) tokens.colors.overlaySelected else tokens.colors.surface)
                .border(
                    width = if (selected) 0.dp else NuvioTokens.Border.thin,
                    color = if (selected) Color.Transparent else tokens.colors.borderSubtle,
                    shape = shape,
                )
                .clickable { expanded = true }
                .padding(horizontal = 16.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) tokens.colors.accent else tokens.colors.textSecondary,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                modifier = Modifier.size(NuvioTokens.Icon.sm + NuvioTokens.Space.s2),
                tint = if (selected) tokens.colors.accent else tokens.colors.textMuted,
            )
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.widthIn(min = 220.dp),
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = option.label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    onClick = {
                        expanded = false
                        onOptionClick(option)
                    },
                )
            }
        }
    }
}

@Composable
private fun LiveTvRecentChannelCard(
    channel: LiveTvChannel,
    categoryName: String,
    onContinueClick: () -> Unit,
    programs: List<LiveTvEpgProgram> = emptyList(),
    nowMillis: Long = 0L,
    onGuideClick: () -> Unit = {},
) {
    val tokens = MaterialTheme.nuvio
    Surface(
        modifier = Modifier.fillMaxWidth(),
        onClick = onContinueClick,
        color = tokens.colors.surface,
        shape = tokens.shapes.card,
        border = BorderStroke(NuvioTokens.Border.thin, tokens.colors.borderSubtle),
    ) {
        Row(
            modifier = Modifier.padding(tokens.spacing.cardPadding),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChannelLogo(
                channel = channel,
                modifier = Modifier.size(58.dp),
                shape = RoundedCornerShape(16.dp),
                iconTint = tokens.colors.accent,
                borderColor = tokens.colors.borderSubtle,
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = stringResource(Res.string.live_tv_last_watched_title),
                    style = MaterialTheme.typography.labelMedium,
                    color = tokens.colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = channel.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                LiveTvCategoryLine(categoryName = categoryName)
                if (programs.isNotEmpty()) {
                    LiveTvEpgNowNext(
                        programs = programs,
                        nowMillis = nowMillis,
                        onClick = onGuideClick,
                    )
                }
            }

            Surface(
                color = tokens.colors.overlaySelected,
                shape = tokens.shapes.chip,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = tokens.colors.accent,
                    )
                    Text(
                        text = stringResource(Res.string.live_tv_button_continue),
                        style = MaterialTheme.typography.labelLarge,
                        color = tokens.colors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

private fun LazyListScope.liveTvCategorySearchResults(
    categories: List<Pair<String, Int>>,
    showChannelsHeader: Boolean,
    onCategoryClick: (String) -> Unit,
) {
    item(key = "category_results_header") {
        LiveTvSearchResultsHeader(text = stringResource(Res.string.live_tv_categories))
    }
    items(
        items = categories,
        key = { (category, _) -> "category_result:${category.lowercase()}" },
    ) { (category, count) ->
        LiveTvCategoryResultCard(
            categoryName = category,
            channelCount = count,
            onClick = { onCategoryClick(category) },
        )
    }
    if (showChannelsHeader) {
        item(key = "channel_results_header") {
            LiveTvSearchResultsHeader(text = stringResource(Res.string.live_tv_section_channels))
        }
    }
}

@Composable
private fun LiveTvSearchResultsHeader(text: String) {
    val tokens = MaterialTheme.nuvio
    Text(
        text = text,
        modifier = Modifier.padding(top = NuvioTokens.Space.s8, bottom = 2.dp),
        style = MaterialTheme.typography.labelLarge,
        color = tokens.colors.textMuted,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun LiveTvCategoryResultCard(
    categoryName: String,
    channelCount: Int,
    onClick: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Surface(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        color = tokens.colors.surface,
        shape = tokens.shapes.compactCard,
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(tokens.shapes.avatar)
                    .background(tokens.colors.overlaySelected),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Folder,
                    contentDescription = null,
                    tint = tokens.colors.accent,
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = categoryName,
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = pluralStringResource(Res.plurals.live_tv_category_channel_count, channelCount, channelCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.textMuted,
                    maxLines = 1,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = tokens.colors.textMuted,
            )
        }
    }
}

private fun LazyListScope.liveTvChannelList(
    channels: List<LiveTvChannel>,
    favoriteChannelIds: Set<String>,
    uncategorizedGroupName: String,
    groupForChannel: (LiveTvChannel) -> String? = { it.group },
    onFavoriteClick: (LiveTvChannel) -> Unit,
    onPlayClick: (LiveTvChannel) -> Unit,
    epgPrograms: Map<String, List<LiveTvEpgProgram>> = emptyMap(),
    nowMillis: Long = 0L,
    onGuideClick: (LiveTvChannel) -> Unit = {},
    onLongClick: (LiveTvChannel) -> Unit = {},
    channelNumbers: Map<String, Int> = emptyMap(),
    hiddenChannelIds: Set<String> = emptySet(),
    keyPrefix: String = "channel",
) {
    items(
        items = channels,
        key = { channel -> "$keyPrefix:${channel.id}" },
    ) { channel ->
        LiveTvChannelCard(
            channel = channel,
            channelNumber = channelNumbers[channel.id],
            isHidden = channel.id in hiddenChannelIds,
            categoryName = groupForChannel(channel)?.takeIf(String::isNotBlank) ?: uncategorizedGroupName,
            isFavorite = channel.id in favoriteChannelIds,
            onFavoriteClick = { onFavoriteClick(channel) },
            onPlayClick = { onPlayClick(channel) },
            onLongClick = { onLongClick(channel) },
            programs = epgPrograms[channel.id].orEmpty(),
            nowMillis = nowMillis,
            onGuideClick = { onGuideClick(channel) },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LiveTvChannelCard(
    channel: LiveTvChannel,
    categoryName: String,
    isFavorite: Boolean,
    onFavoriteClick: () -> Unit,
    onPlayClick: () -> Unit,
    modifier: Modifier = Modifier,
    programs: List<LiveTvEpgProgram> = emptyList(),
    nowMillis: Long = 0L,
    onGuideClick: () -> Unit = {},
    channelNumber: Int? = null,
    isHidden: Boolean = false,
    onLongClick: () -> Unit = {},
) {
    val tokens = MaterialTheme.nuvio
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onPlayClick,
                onLongClick = onLongClick,
            ),
        color = tokens.colors.surface,
        shape = tokens.shapes.compactCard,
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ChannelLogo(channel = channel)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = listOfNotNull(
                        channelNumber?.toString(),
                        channel.name,
                    ).joinToString(separator = " · "),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (isHidden) {
                        tokens.colors.textMuted
                    } else {
                        tokens.colors.textPrimary
                    },
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                LiveTvCategoryLine(
                    categoryName = if (isHidden) {
                        categoryName + " · " +
                            stringResource(Res.string.live_tv_organize_hidden_badge)
                    } else {
                        categoryName
                    },
                )
                if (programs.isNotEmpty()) {
                    LiveTvEpgNowNext(
                        programs = programs,
                        nowMillis = nowMillis,
                        onClick = onGuideClick,
                    )
                }
            }
            IconButton(onClick = onFavoriteClick) {
                Icon(
                    imageVector = if (isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    contentDescription = null,
                    tint = if (isFavorite) tokens.colors.warning else tokens.colors.textMuted,
                )
            }
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(tokens.shapes.avatar)
                    .background(tokens.colors.overlaySelected)
                    .clickable(onClick = onPlayClick),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = tokens.colors.accent,
                )
            }
        }
    }
}

@Composable
private fun LiveTvCategoryLine(categoryName: String) {
    val tokens = MaterialTheme.nuvio
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(RoundedCornerShape(99.dp))
                .background(tokens.colors.accent),
        )
        Text(
            text = categoryName,
            style = MaterialTheme.typography.bodySmall,
            color = tokens.colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ChannelLogo(
    channel: LiveTvChannel,
    modifier: Modifier = Modifier.size(64.dp),
    shape: RoundedCornerShape = RoundedCornerShape(14.dp),
    iconTint: Color = MaterialTheme.nuvio.colors.textMuted,
    borderColor: Color? = null,
) {
    val tokens = MaterialTheme.nuvio
    val boxModifier = modifier
        .clip(shape)
        .background(tokens.colors.surfaceCard)
        .then(
            if (borderColor != null) {
                Modifier.border(
                    width = NuvioTokens.Border.thin,
                    color = borderColor,
                    shape = shape,
                )
            } else {
                Modifier
            },
        )

    Box(
        modifier = boxModifier,
        contentAlignment = Alignment.Center,
    ) {
        if (!channel.logoUrl.isNullOrBlank()) {
            AsyncImage(
                model = channel.logoUrl,
                contentDescription = channel.name,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(8.dp),
                contentScale = ContentScale.Fit,
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.Tv,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

private enum class LiveTvSection(val label: StringResource) {
    Channels(Res.string.live_tv_section_channels),
    Guide(Res.string.live_tv_section_guide),
    Sports(Res.string.live_tv_section_sports),
    OnDemand(Res.string.live_tv_section_on_demand),
}

private data class LiveTvChannelChipCounts(
    val all: Int,
    val recents: Int,
    val favorites: Int,
    val categories: Map<String, Int>,
)

private enum class LiveTvChannelFilterMode {
    All,
    Recents,
    Favorites,
    Category,
}

private data class LiveTvCategoryFilterOption(
    val label: String,
    val mode: LiveTvChannelFilterMode,
    val categoryName: String? = null,
)

private fun buildLiveTvCategoryFilterOptions(
    channels: List<LiveTvChannel>,
    allChannelsLabel: String,
    favoritesLabel: String,
    uncategorizedLabel: String,
    groupForChannel: (LiveTvChannel) -> String? = { it.group },
): List<LiveTvCategoryFilterOption> {
    val categories = channels
        .mapNotNull { channel -> groupForChannel(channel)?.trim()?.takeIf(String::isNotBlank) }
        .distinctBy { it.lowercase() }
        .filterNot { category ->
            category.equals(allChannelsLabel, ignoreCase = true) ||
                category.equals(favoritesLabel, ignoreCase = true) ||
                category.equals(uncategorizedLabel, ignoreCase = true)
        }
        .sortedBy { it.lowercase() }

    return buildList {
        add(LiveTvCategoryFilterOption(allChannelsLabel, LiveTvChannelFilterMode.All))
        add(LiveTvCategoryFilterOption(favoritesLabel, LiveTvChannelFilterMode.Favorites))
        add(LiveTvCategoryFilterOption(uncategorizedLabel, LiveTvChannelFilterMode.Category, uncategorizedLabel))
        categories.forEach { category ->
            add(LiveTvCategoryFilterOption(category, LiveTvChannelFilterMode.Category, category))
        }
    }
}

private fun filterLiveTvChannels(
    channels: List<LiveTvChannel>,
    favoriteChannelIds: Set<String>,
    recentChannelIds: List<String>,
    filterMode: LiveTvChannelFilterMode,
    selectedCategoryName: String?,
    searchQuery: String,
    uncategorizedGroupName: String,
    searchHaystacks: List<String> = emptyList(),
    organizer: LiveTvChannelOrganizerState = LiveTvChannelOrganizerState(),
    groupForChannel: (LiveTvChannel) -> String? = { it.group },
): List<LiveTvChannel> {
    val normalizedQuery = normalizeLiveTvSearchText(searchQuery)
    val recentOrder = recentChannelIds.withIndex().associate { (index, id) -> id to index }
    val haystackByChannelId = if (searchHaystacks.size == channels.size) {
        channels.mapIndexed { index, channel -> channel.id to searchHaystacks[index] }.toMap()
    } else {
        emptyMap()
    }
    val filtered = channels
        .asSequence()
        .filter { channel ->
            when (filterMode) {
                LiveTvChannelFilterMode.All -> true
                LiveTvChannelFilterMode.Recents -> channel.id in recentOrder
                LiveTvChannelFilterMode.Favorites -> channel.id in favoriteChannelIds
                LiveTvChannelFilterMode.Category -> selectedCategoryName == null ||
                    (groupForChannel(channel)?.takeIf(String::isNotBlank) ?: uncategorizedGroupName)
                        .equals(selectedCategoryName, ignoreCase = true)
            }
        }
        .filter { channel ->
            normalizedQuery.isBlank() ||
                (haystackByChannelId[channel.id] ?: normalizeLiveTvSearchText(
                    channel.name + " " +
                        (groupForChannel(channel)?.takeIf(String::isNotBlank)
                            ?: uncategorizedGroupName) + " " +
                        channel.playlistName.orEmpty(),
                )).contains(normalizedQuery)
        }
    // Recentes mantem a ordem de uso; nas demais, numero proprio
    // manda quando existe (sem numero, ordem atual por nome).
    return if (filterMode == LiveTvChannelFilterMode.Recents) {
        filtered.sortedBy { recentOrder[it.id] ?: Int.MAX_VALUE }.toList()
    } else {
        sortLiveTvChannelsByNumber(
            channels = filtered.toList(),
            organizer = organizer,
            fallback = compareBy<LiveTvChannel> { it.name.lowercase() },
        )
    }
}

private fun LazyListScope.liveTvProgramSearchResults(
    results: List<LiveTvProgramSearchResult>,
    nowMillis: Long,
    hasReminder: (LiveTvChannel, LiveTvEpgProgram) -> Boolean,
    onResultClick: (LiveTvProgramSearchResult) -> Unit,
    onReminderClick: (LiveTvChannel, LiveTvEpgProgram) -> Unit,
    showChannelsHeader: Boolean = false,
) {
    item(key = "program_results_header") {
        LiveTvSearchResultsHeader(text = stringResource(Res.string.live_tv_section_programs))
    }
    items(
        items = results,
        key = { result ->
            "program_result:${result.channel.id}:${result.program.startMillis}:${result.program.title}"
        },
    ) { result ->
        LiveTvProgramResultCard(
            result = result,
            nowMillis = nowMillis,
            hasReminder = hasReminder(result.channel, result.program),
            onClick = { onResultClick(result) },
            onReminderClick = { onReminderClick(result.channel, result.program) },
        )
    }
    if (showChannelsHeader) {
        item(key = "channel_results_header") {
            LiveTvSearchResultsHeader(text = stringResource(Res.string.live_tv_section_channels))
        }
    }
}

@Composable
private fun LiveTvProgramResultCard(
    result: LiveTvProgramSearchResult,
    nowMillis: Long,
    hasReminder: Boolean,
    onClick: () -> Unit,
    onReminderClick: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val program = result.program
    val isLive = program.isAiringAt(nowMillis)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        color = if (isLive) tokens.colors.overlaySelected else tokens.colors.surface,
        shape = tokens.shapes.compactCard,
        border = if (isLive) {
            null
        } else {
            BorderStroke(NuvioTokens.Border.thin, tokens.colors.borderSubtle)
        },
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ChannelLogo(channel = result.channel)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = program.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = result.channel.name,
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isLive || result.isNextOnChannel) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(99.dp))
                                .background(tokens.colors.accent.copy(alpha = 0.18f))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = stringResource(
                                    if (isLive) {
                                        Res.string.live_tv_program_on_now
                                    } else {
                                        Res.string.live_tv_program_next
                                    },
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.colors.accent,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                    Text(
                        text = "${formatLiveTvEpgDayTime(program.startMillis, nowMillis)} – " +
                            formatLiveTvEpgTime(program.endMillis),
                        style = MaterialTheme.typography.labelMedium,
                        color = tokens.colors.textMuted,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
                if (isLive) {
                    LiveTvEpgProgressBar(
                        progress = program.progressAt(nowMillis),
                        trackColor = tokens.colors.borderSubtle,
                        progressColor = tokens.colors.accent,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (isLive) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(tokens.shapes.avatar)
                        .background(tokens.colors.overlaySelected),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = tokens.colors.accent,
                    )
                }
            } else {
                IconButton(onClick = onReminderClick) {
                    Icon(
                        imageVector = if (hasReminder) {
                            Icons.Rounded.NotificationsActive
                        } else {
                            Icons.Rounded.NotificationsNone
                        },
                        contentDescription = stringResource(
                            if (hasReminder) {
                                Res.string.live_tv_reminder_action_remove
                            } else {
                                Res.string.live_tv_reminder_action
                            },
                        ),
                        tint = if (hasReminder) tokens.colors.accent else tokens.colors.textMuted,
                    )
                }
            }
        }
    }
}
