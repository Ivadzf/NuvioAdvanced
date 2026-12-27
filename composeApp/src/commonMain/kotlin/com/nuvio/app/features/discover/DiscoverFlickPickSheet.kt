package com.nuvio.app.features.discover

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.NuvioDropdownChip
import com.nuvio.app.core.ui.NuvioDropdownOption
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.dismissNuvioBottomSheet
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.privatehome.PrivateHomeRepository
import com.nuvio.app.features.privatehome.metaPreviewsFilteredForPrivate
import com.nuvio.app.features.home.components.HomeEmptyStateCard
import com.nuvio.app.features.home.components.PosterGridRow
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_retry
import nuvio.composeapp.generated.resources.discover_flickpick_agenda_empty_message
import nuvio.composeapp.generated.resources.discover_flickpick_agenda_empty_title
import nuvio.composeapp.generated.resources.discover_flickpick_agenda_note
import nuvio.composeapp.generated.resources.discover_flickpick_any_decade
import nuvio.composeapp.generated.resources.discover_flickpick_any_genre
import nuvio.composeapp.generated.resources.discover_flickpick_any_language
import nuvio.composeapp.generated.resources.discover_flickpick_any_rating
import nuvio.composeapp.generated.resources.discover_flickpick_any_runtime
import nuvio.composeapp.generated.resources.discover_flickpick_decade
import nuvio.composeapp.generated.resources.discover_flickpick_empty_message
import nuvio.composeapp.generated.resources.discover_flickpick_empty_title
import nuvio.composeapp.generated.resources.discover_flickpick_failed_message
import nuvio.composeapp.generated.resources.discover_flickpick_failed_title
import nuvio.composeapp.generated.resources.discover_flickpick_genre
import nuvio.composeapp.generated.resources.discover_flickpick_language
import nuvio.composeapp.generated.resources.discover_flickpick_language_en
import nuvio.composeapp.generated.resources.discover_flickpick_language_pt
import nuvio.composeapp.generated.resources.discover_flickpick_load_more
import nuvio.composeapp.generated.resources.discover_flickpick_min_rating
import nuvio.composeapp.generated.resources.discover_flickpick_mood_any
import nuvio.composeapp.generated.resources.discover_flickpick_mood_brazilian
import nuvio.composeapp.generated.resources.discover_flickpick_mood_classic
import nuvio.composeapp.generated.resources.discover_flickpick_mood_highly_rated
import nuvio.composeapp.generated.resources.discover_flickpick_mood_recent
import nuvio.composeapp.generated.resources.discover_flickpick_mood_short
import nuvio.composeapp.generated.resources.discover_flickpick_movies
import nuvio.composeapp.generated.resources.discover_flickpick_needs_key_message
import nuvio.composeapp.generated.resources.discover_flickpick_needs_key_title
import nuvio.composeapp.generated.resources.discover_flickpick_open
import nuvio.composeapp.generated.resources.discover_flickpick_pick
import nuvio.composeapp.generated.resources.discover_flickpick_rating_value
import nuvio.composeapp.generated.resources.discover_flickpick_reroll
import nuvio.composeapp.generated.resources.discover_flickpick_runtime
import nuvio.composeapp.generated.resources.discover_flickpick_runtime_value
import nuvio.composeapp.generated.resources.discover_flickpick_series
import nuvio.composeapp.generated.resources.discover_flickpick_sort
import nuvio.composeapp.generated.resources.discover_flickpick_sort_popularity
import nuvio.composeapp.generated.resources.discover_flickpick_sort_rating
import nuvio.composeapp.generated.resources.discover_flickpick_sort_recent
import nuvio.composeapp.generated.resources.discover_flickpick_tab_agenda
import nuvio.composeapp.generated.resources.discover_flickpick_tab_discover
import nuvio.composeapp.generated.resources.discover_flickpick_tab_flickpick
import nuvio.composeapp.generated.resources.discover_flickpick_title
import nuvio.composeapp.generated.resources.discover_flickpick_type
import org.jetbrains.compose.resources.stringResource

private enum class DiscoverTab { DISCOVER, FLICKPICK, AGENDA }

private sealed interface DiscoverUiResult {
    data object Loading : DiscoverUiResult
    data object NeedsKey : DiscoverUiResult
    data object Failed : DiscoverUiResult
    data class Loaded(val items: List<MetaPreview>, val totalPages: Int, val page: Int) : DiscoverUiResult
}

/**
 * Descoberta por filtros TMDB, FlickPick (sorteio guiado) e agenda de
 * lançamentos de filmes favoritos, aberta da tela de busca/descobrir.
 * Tocar num título abre os detalhes pelo mesmo caminho dos pôsteres.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DiscoverFlickPickSheet(
    onDismiss: () -> Unit,
    onPosterClick: ((MetaPreview) -> Unit)?,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(DiscoverTab.DISCOVER) }
    var filters by remember { mutableStateOf(DiscoverFilters()) }
    var genres by remember { mutableStateOf<List<TmdbGenre>>(emptyList()) }
    var discoverResult by remember { mutableStateOf<DiscoverUiResult>(DiscoverUiResult.Loading) }
    var pickResult by remember { mutableStateOf<DiscoverUiResult?>(null) }
    var pickSeen by remember { mutableStateOf<Set<String>>(emptySet()) }
    var agendaResult by remember { mutableStateOf<FavoriteReleasesResult?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }

    fun dismiss(after: () -> Unit = {}) {
        scope.launch { dismissNuvioBottomSheet(sheetState) { onDismiss(); after() } }
    }

    fun openPreview(preview: MetaPreview) {
        val click = onPosterClick ?: return
        dismiss { click(preview) }
    }

    LaunchedEffect(filters.mediaType) {
        genres = TmdbDiscoverRepository.genres(filters.mediaType)
    }

    LaunchedEffect(filters, tab, reloadTick) {
        if (tab == DiscoverTab.DISCOVER) {
            discoverResult = DiscoverUiResult.Loading
            discoverResult = when (val result = TmdbDiscoverRepository.discover(filters, page = 1)) {
                is DiscoverResult.Page -> DiscoverUiResult.Loaded(
                    // Titulo do cofre nao aparece em recomendacao fora dele.
                    result.items.metaPreviewsFilteredForPrivate(
                        PrivateHomeRepository.state.value,
                    ),
                    result.totalPages,
                    page = 1,
                )
                DiscoverResult.NeedsKey -> DiscoverUiResult.NeedsKey
                DiscoverResult.Failed -> DiscoverUiResult.Failed
            }
        }
    }

    LaunchedEffect(tab, reloadTick) {
        if (tab == DiscoverTab.AGENDA && agendaResult == null) {
            agendaResult = TmdbDiscoverRepository.favoriteMovieReleases()
        }
    }

    fun reroll() {
        scope.launch {
            pickResult = DiscoverUiResult.Loading
            pickResult = when (val result = TmdbDiscoverRepository.flickPick(filters, pickSeen)) {
                is DiscoverResult.Page -> {
                    result.items.firstOrNull()?.let { picked ->
                        pickSeen = pickSeen + "${picked.type}:${picked.id}"
                    }
                    DiscoverUiResult.Loaded(
                        result.items.metaPreviewsFilteredForPrivate(
                            PrivateHomeRepository.state.value,
                        ),
                        result.totalPages,
                        page = 1,
                    )
                }
                DiscoverResult.NeedsKey -> DiscoverUiResult.NeedsKey
                DiscoverResult.Failed -> DiscoverUiResult.Failed
            }
        }
    }

    NuvioModalBottomSheet(
        scrollContent = false,
        onDismissRequest = { dismiss() },
        sheetState = sheetState,
        fullHeight = true,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = nuvioSafeBottomPadding(20.dp)),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(Res.string.discover_flickpick_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TabChip(
                    label = stringResource(Res.string.discover_flickpick_tab_discover),
                    selected = tab == DiscoverTab.DISCOVER,
                    onClick = { tab = DiscoverTab.DISCOVER },
                )
                TabChip(
                    label = stringResource(Res.string.discover_flickpick_tab_flickpick),
                    selected = tab == DiscoverTab.FLICKPICK,
                    onClick = { tab = DiscoverTab.FLICKPICK },
                )
                TabChip(
                    label = stringResource(Res.string.discover_flickpick_tab_agenda),
                    selected = tab == DiscoverTab.AGENDA,
                    onClick = { tab = DiscoverTab.AGENDA },
                )
            }

            when (tab) {
                DiscoverTab.DISCOVER, DiscoverTab.FLICKPICK -> {
                    if (tab == DiscoverTab.FLICKPICK) {
                        MoodRow(onMood = { mood -> filters = mood.applyTo(filters) })
                    }
                    DiscoverFilterChips(
                        filters = filters,
                        genres = genres,
                        onFiltersChange = { filters = it },
                    )
                    when (tab) {
                        DiscoverTab.DISCOVER -> DiscoverResults(
                            result = discoverResult,
                            onRetry = { reloadTick++ },
                            onLoadMore = { current ->
                                scope.launch {
                                    val nextPage = current.page + 1
                                    val result = TmdbDiscoverRepository.discover(filters, nextPage)
                                    if (result is DiscoverResult.Page) {
                                        discoverResult = DiscoverUiResult.Loaded(
                                            items = current.items + result.items,
                                            totalPages = result.totalPages,
                                            page = nextPage,
                                        )
                                    }
                                }
                            },
                            onPosterClick = ::openPreview,
                        )
                        DiscoverTab.FLICKPICK -> FlickPickResult(
                            result = pickResult,
                            onPick = ::reroll,
                            onOpen = ::openPreview,
                        )
                        DiscoverTab.AGENDA -> Unit
                    }
                }
                DiscoverTab.AGENDA -> AgendaResults(
                    result = agendaResult,
                    onRetry = {
                        agendaResult = null
                        reloadTick++
                    },
                    onOpen = { release ->
                        openPreview(
                            MetaPreview(
                                id = release.item.id,
                                type = release.item.type,
                                name = release.item.name,
                                poster = release.item.poster,
                                banner = release.item.banner,
                                logo = release.item.logo,
                                description = release.item.description,
                                releaseInfo = release.item.releaseInfo,
                                rawReleaseDate = release.releaseDateIso,
                            ),
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun TabChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val container = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val content = if (selected) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(container)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(text = label, color = content, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun MoodRow(onMood: (FlickPickMood) -> Unit) {
    val labels = mapOf(
        FlickPickMood.ANY to stringResource(Res.string.discover_flickpick_mood_any),
        FlickPickMood.HIGHLY_RATED to stringResource(Res.string.discover_flickpick_mood_highly_rated),
        FlickPickMood.SHORT to stringResource(Res.string.discover_flickpick_mood_short),
        FlickPickMood.CLASSIC to stringResource(Res.string.discover_flickpick_mood_classic),
        FlickPickMood.RECENT to stringResource(Res.string.discover_flickpick_mood_recent),
        FlickPickMood.BRAZILIAN to stringResource(Res.string.discover_flickpick_mood_brazilian),
    )
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FlickPickMood.entries.forEach { mood ->
            TabChip(
                label = labels.getValue(mood),
                selected = false,
                onClick = { onMood(mood) },
            )
        }
    }
}

@Composable
private fun DiscoverFilterChips(
    filters: DiscoverFilters,
    genres: List<TmdbGenre>,
    onFiltersChange: (DiscoverFilters) -> Unit,
) {
    val moviesLabel = stringResource(Res.string.discover_flickpick_movies)
    val seriesLabel = stringResource(Res.string.discover_flickpick_series)
    val anyGenreLabel = stringResource(Res.string.discover_flickpick_any_genre)
    val anyDecadeLabel = stringResource(Res.string.discover_flickpick_any_decade)
    val anyRatingLabel = stringResource(Res.string.discover_flickpick_any_rating)
    val anyRuntimeLabel = stringResource(Res.string.discover_flickpick_any_runtime)
    val anyLanguageLabel = stringResource(Res.string.discover_flickpick_any_language)
    val ptLabel = stringResource(Res.string.discover_flickpick_language_pt)
    val enLabel = stringResource(Res.string.discover_flickpick_language_en)
    val ratingOptions = listOf(
        6.0 to stringResource(Res.string.discover_flickpick_rating_value, "6.0"),
        7.0 to stringResource(Res.string.discover_flickpick_rating_value, "7.0"),
        7.5 to stringResource(Res.string.discover_flickpick_rating_value, "7.5"),
        8.0 to stringResource(Res.string.discover_flickpick_rating_value, "8.0"),
    )
    val runtimeOptions = listOf(
        90 to stringResource(Res.string.discover_flickpick_runtime_value, 90),
        100 to stringResource(Res.string.discover_flickpick_runtime_value, 100),
        120 to stringResource(Res.string.discover_flickpick_runtime_value, 120),
        150 to stringResource(Res.string.discover_flickpick_runtime_value, 150),
    )
    val sortLabels = mapOf(
        DiscoverSort.POPULARITY to stringResource(Res.string.discover_flickpick_sort_popularity),
        DiscoverSort.RATING to stringResource(Res.string.discover_flickpick_sort_rating),
        DiscoverSort.RECENT to stringResource(Res.string.discover_flickpick_sort_recent),
    )
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        NuvioDropdownChip(
            title = stringResource(Res.string.discover_flickpick_type),
            label = if (filters.mediaType == DiscoverMediaType.MOVIE) moviesLabel else seriesLabel,
            selectedKey = filters.mediaType.name,
            options = listOf(
                NuvioDropdownOption(DiscoverMediaType.MOVIE.name, moviesLabel),
                NuvioDropdownOption(DiscoverMediaType.TV.name, seriesLabel),
            ),
            onSelected = { option ->
                val type = DiscoverMediaType.valueOf(option.key)
                if (type != filters.mediaType) {
                    onFiltersChange(filters.copy(mediaType = type, genreId = null))
                }
            },
        )
        NuvioDropdownChip(
            title = stringResource(Res.string.discover_flickpick_genre),
            label = genres.firstOrNull { it.id == filters.genreId }?.name ?: anyGenreLabel,
            selectedKey = filters.genreId?.toString() ?: "",
            options = listOf(NuvioDropdownOption("", anyGenreLabel)) +
                genres.map { NuvioDropdownOption(it.id.toString(), it.name) },
            enabled = genres.isNotEmpty(),
            onSelected = { option ->
                onFiltersChange(filters.copy(genreId = option.key.toIntOrNull()))
            },
        )
        NuvioDropdownChip(
            title = stringResource(Res.string.discover_flickpick_decade),
            label = filters.decadeStart?.let { "${it}s" } ?: anyDecadeLabel,
            selectedKey = filters.decadeStart?.toString() ?: "",
            options = listOf(NuvioDropdownOption("", anyDecadeLabel)) +
                listOf(2020, 2010, 2000, 1990, 1980, 1970).map {
                    NuvioDropdownOption(it.toString(), "${it}s")
                },
            onSelected = { option ->
                onFiltersChange(filters.copy(decadeStart = option.key.toIntOrNull()))
            },
        )
        NuvioDropdownChip(
            title = stringResource(Res.string.discover_flickpick_min_rating),
            label = if (filters.minRating > 0.0) {
                stringResource(Res.string.discover_flickpick_rating_value, filters.minRating.toString())
            } else {
                anyRatingLabel
            },
            selectedKey = filters.minRating.toString(),
            options = listOf(NuvioDropdownOption("0.0", anyRatingLabel)) +
                ratingOptions.map { (rating, label) ->
                    NuvioDropdownOption(rating.toString(), label)
                },
            onSelected = { option ->
                onFiltersChange(filters.copy(minRating = option.key.toDoubleOrNull() ?: 0.0))
            },
        )
        if (filters.mediaType == DiscoverMediaType.MOVIE) {
            NuvioDropdownChip(
                title = stringResource(Res.string.discover_flickpick_runtime),
                label = filters.maxRuntimeMinutes?.let {
                    stringResource(Res.string.discover_flickpick_runtime_value, it)
                } ?: anyRuntimeLabel,
                selectedKey = filters.maxRuntimeMinutes?.toString() ?: "",
                options = listOf(NuvioDropdownOption("", anyRuntimeLabel)) +
                    runtimeOptions.map { (minutes, label) ->
                        NuvioDropdownOption(minutes.toString(), label)
                    },
                onSelected = { option ->
                    onFiltersChange(filters.copy(maxRuntimeMinutes = option.key.toIntOrNull()))
                },
            )
        }
        NuvioDropdownChip(
            title = stringResource(Res.string.discover_flickpick_language),
            label = when (filters.originalLanguage) {
                "pt" -> ptLabel
                "en" -> enLabel
                else -> anyLanguageLabel
            },
            selectedKey = filters.originalLanguage ?: "",
            options = listOf(
                NuvioDropdownOption("", anyLanguageLabel),
                NuvioDropdownOption("pt", ptLabel),
                NuvioDropdownOption("en", enLabel),
            ),
            onSelected = { option ->
                onFiltersChange(filters.copy(originalLanguage = option.key.ifBlank { null }))
            },
        )
        NuvioDropdownChip(
            title = stringResource(Res.string.discover_flickpick_sort),
            label = sortLabels.getValue(filters.sort),
            selectedKey = filters.sort.name,
            options = DiscoverSort.entries.map { sort ->
                NuvioDropdownOption(sort.name, sortLabels.getValue(sort))
            },
            onSelected = { option ->
                onFiltersChange(filters.copy(sort = DiscoverSort.valueOf(option.key)))
            },
        )
    }
}

@Composable
private fun DiscoverResults(
    result: DiscoverUiResult,
    onRetry: () -> Unit,
    onLoadMore: (DiscoverUiResult.Loaded) -> Unit,
    onPosterClick: (MetaPreview) -> Unit,
) {
    when (result) {
        DiscoverUiResult.Loading -> LoadingBox()
        DiscoverUiResult.NeedsKey -> NeedsKeyCard()
        DiscoverUiResult.Failed -> HomeEmptyStateCard(
            title = stringResource(Res.string.discover_flickpick_failed_title),
            message = stringResource(Res.string.discover_flickpick_failed_message),
            actionLabel = stringResource(Res.string.action_retry),
            onActionClick = onRetry,
        )
        is DiscoverUiResult.Loaded -> {
            if (result.items.isEmpty()) {
                HomeEmptyStateCard(
                    title = stringResource(Res.string.discover_flickpick_empty_title),
                    message = stringResource(Res.string.discover_flickpick_empty_message),
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    result.items.chunked(3).forEach { rowItems ->
                        PosterGridRow(
                            items = rowItems,
                            columns = 3,
                            onPosterClick = onPosterClick,
                        )
                    }
                    if (result.page < result.totalPages) {
                        TextButton(
                            onClick = { onLoadMore(result) },
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        ) {
                            Text(stringResource(Res.string.discover_flickpick_load_more))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FlickPickResult(
    result: DiscoverUiResult?,
    onPick: () -> Unit,
    onOpen: (MetaPreview) -> Unit,
) {
    when (result) {
        null -> NuvioPrimaryButton(
            text = stringResource(Res.string.discover_flickpick_pick),
            modifier = Modifier.fillMaxWidth(),
            onClick = onPick,
        )
        DiscoverUiResult.Loading -> LoadingBox()
        DiscoverUiResult.NeedsKey -> NeedsKeyCard()
        DiscoverUiResult.Failed -> HomeEmptyStateCard(
            title = stringResource(Res.string.discover_flickpick_failed_title),
            message = stringResource(Res.string.discover_flickpick_failed_message),
            actionLabel = stringResource(Res.string.action_retry),
            onActionClick = onPick,
        )
        is DiscoverUiResult.Loaded -> {
            val picked = result.items.firstOrNull()
            if (picked == null) {
                HomeEmptyStateCard(
                    title = stringResource(Res.string.discover_flickpick_empty_title),
                    message = stringResource(Res.string.discover_flickpick_empty_message),
                    actionLabel = stringResource(Res.string.discover_flickpick_reroll),
                    onActionClick = onPick,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Box(
                            modifier = Modifier
                                .width(120.dp)
                                .aspectRatio(2f / 3f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { onOpen(picked) },
                        ) {
                            picked.poster?.let { poster ->
                                AsyncImage(
                                    model = poster,
                                    contentDescription = picked.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = picked.name,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val metaLine = listOfNotNull(
                                picked.releaseInfo,
                                picked.imdbRating?.let { "★ $it" },
                            ).joinToString(" • ")
                            if (metaLine.isNotBlank()) {
                                Text(
                                    text = metaLine,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            picked.description?.let { description ->
                                Text(
                                    text = description,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 6,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        NuvioPrimaryButton(
                            text = stringResource(Res.string.discover_flickpick_open),
                            modifier = Modifier.weight(1f),
                            onClick = { onOpen(picked) },
                        )
                        TextButton(onClick = onPick) {
                            Text(stringResource(Res.string.discover_flickpick_reroll))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AgendaResults(
    result: FavoriteReleasesResult?,
    onRetry: () -> Unit,
    onOpen: (FavoriteMovieRelease) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = stringResource(Res.string.discover_flickpick_agenda_note),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        when (result) {
            null -> LoadingBox()
            FavoriteReleasesResult.NeedsKey -> NeedsKeyCard()
            FavoriteReleasesResult.Failed -> HomeEmptyStateCard(
                title = stringResource(Res.string.discover_flickpick_failed_title),
                message = stringResource(Res.string.discover_flickpick_failed_message),
                actionLabel = stringResource(Res.string.action_retry),
                onActionClick = onRetry,
            )
            is FavoriteReleasesResult.Loaded -> {
                if (result.releases.isEmpty()) {
                    HomeEmptyStateCard(
                        title = stringResource(Res.string.discover_flickpick_agenda_empty_title),
                        message = stringResource(Res.string.discover_flickpick_agenda_empty_message),
                    )
                } else {
                    result.releases.forEach { release ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onOpen(release) }
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(52.dp)
                                    .aspectRatio(2f / 3f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                            ) {
                                release.item.poster?.let { poster ->
                                    AsyncImage(
                                        model = poster,
                                        contentDescription = release.item.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = release.item.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = release.releaseDateIso,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LoadingBox() {
    Box(
        modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        NuvioLoadingIndicator(modifier = Modifier.width(32.dp))
    }
}

@Composable
private fun NeedsKeyCard() {
    HomeEmptyStateCard(
        title = stringResource(Res.string.discover_flickpick_needs_key_title),
        message = stringResource(Res.string.discover_flickpick_needs_key_message),
    )
}
