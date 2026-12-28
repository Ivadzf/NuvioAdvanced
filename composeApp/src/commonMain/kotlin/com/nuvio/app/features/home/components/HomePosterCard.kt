package com.nuvio.app.features.home.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.nuvio.app.core.format.formatReleaseDateForDisplay
import com.nuvio.app.core.ui.NuvioPosterCard
import com.nuvio.app.core.ui.NuvioPosterShape
import com.nuvio.app.core.ui.PosterCardStyleUiState
import com.nuvio.app.core.ui.PosterPrefetchTarget
import com.nuvio.app.core.ui.rememberPosterCardStyleUiState
import com.nuvio.app.features.calendar.CalendarRepository
import com.nuvio.app.features.home.MetaPreview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.episode_card_badge_new_remaining
import nuvio.composeapp.generated.resources.episode_card_badge_remaining
import org.jetbrains.compose.resources.stringResource
import com.nuvio.app.features.library.LocalLibraryMembershipLookup
import com.nuvio.app.features.home.PosterShape
import com.nuvio.app.features.trailer.CardTrailerPreviewEffect
import com.nuvio.app.features.trailer.CardTrailerPreviewOverlay
import com.nuvio.app.features.trailer.rememberCardTrailerPreview

@Composable
fun HomePosterCard(
    item: MetaPreview,
    modifier: Modifier = Modifier,
    useLandscapeBackdropMode: Boolean = false,
    isWatched: Boolean = false,
    isInLibrary: Boolean? = null,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onFocused: (() -> Unit)? = null,
    tvInitialFocusEnabled: Boolean = false,
    tvFocusModifier: Modifier = Modifier,
    showLandscapeOverlay: Boolean = true,
) {
    val posterCardStyle = rememberPosterCardStyleUiState()
    val isLandscapeMode = useLandscapeBackdropMode || posterCardStyle.catalogLandscapeModeEnabled
    val effectiveLandscapePoster = if (posterCardStyle.alwaysShowLandscapeClearlogo) null else item.landscapePoster
    val images = item.homePosterImages(posterCardStyle, useLandscapeBackdropMode)
    val cardPreview = rememberCardTrailerPreview(item)
    // Badge so p/ serie seguida (snapshot do calendario); catalogo comum nao tem entrada.
    val episodeBadges by remember {
        CalendarRepository.ensureSourcesLoaded()
        CalendarRepository.episodeCardBadges
    }.collectAsStateWithLifecycle()
    val episodeBadge = episodeBadges[item.id]
    val episodeBadgeText = when {
        episodeBadge == null -> null
        episodeBadge.hasNewEpisode -> stringResource(
            Res.string.episode_card_badge_new_remaining,
            episodeBadge.remainingAired,
        )
        else -> stringResource(
            Res.string.episode_card_badge_remaining,
            episodeBadge.remainingAired,
        )
    }
    CardTrailerPreviewEffect(
        controller = cardPreview,
        item = item,
    )

    NuvioPosterCard(
        title = item.name,
        imageUrl = images.imageUrl,
        modifier = modifier,
        fallbackImageUrl = images.fallbackImageUrl,
        shape = images.shape,
        detailLine = if (isLandscapeMode || posterCardStyle.hideLabelsEnabled) null else item.releaseInfo?.let { formatReleaseDateForDisplay(it) },
        showTitleBelow = !posterCardStyle.hideLabelsEnabled,
        bottomLeftLogoUrl = if (isLandscapeMode && showLandscapeOverlay && effectiveLandscapePoster.isNullOrBlank()) item.logo else null,
        bottomLeftText = if (isLandscapeMode && showLandscapeOverlay && effectiveLandscapePoster.isNullOrBlank() && item.logo.isNullOrBlank() && !posterCardStyle.hideLabelsEnabled) item.name else null,
        isWatched = isWatched,
        episodeBadgeText = episodeBadgeText,
        isInLibrary = isInLibrary ?: LocalLibraryMembershipLookup.current.contains(item.id, item.type),
        onClick = onClick,
        onLongClick = onLongClick,
        onFocused = onFocused,
        tvInitialFocusEnabled = tvInitialFocusEnabled,
        tvFocusModifier = tvFocusModifier,
        previewOverlay = {
            CardTrailerPreviewOverlay(
                controller = cardPreview,
                onOpenActions = onLongClick,
            )
        },
    )
}

internal data class HomePosterImages(
    val imageUrl: String?,
    val fallbackImageUrl: String?,
    val shape: NuvioPosterShape,
)

internal fun MetaPreview.homePosterImages(
    posterCardStyle: PosterCardStyleUiState,
    useLandscapeBackdropMode: Boolean,
): HomePosterImages {
    val isLandscapeMode = useLandscapeBackdropMode || posterCardStyle.catalogLandscapeModeEnabled
    val effectiveLandscapePoster = if (posterCardStyle.alwaysShowLandscapeClearlogo) null else landscapePoster
    val imageUrl = if (isLandscapeMode) {
        effectiveLandscapePoster ?: banner ?: poster
    } else poster
    val fallbackImageUrl = if (isLandscapeMode && !effectiveLandscapePoster.isNullOrBlank()) {
        // Landscape custom poster -> fall back to original backdrop, then portrait
        banner ?: rawPosterUrl
    } else {
        rawPosterUrl
    }
    return HomePosterImages(
        imageUrl = imageUrl,
        fallbackImageUrl = fallbackImageUrl,
        shape = if (isLandscapeMode) NuvioPosterShape.Landscape else posterShape.toNuvioPosterShape(),
    )
}

internal fun HomePosterImages.toPrefetchTarget(): PosterPrefetchTarget? {
    val url = imageUrl?.takeIf { it.isNotBlank() } ?: return null
    val fallback = fallbackImageUrl?.takeIf { it.isNotBlank() && it != url }
    return PosterPrefetchTarget(imageUrl = url, fallbackImageUrl = fallback, shape = shape)
}

private fun PosterShape.toNuvioPosterShape(): NuvioPosterShape =
    when (this) {
        PosterShape.Poster -> NuvioPosterShape.Poster
        PosterShape.Square -> NuvioPosterShape.Square
        PosterShape.Landscape -> NuvioPosterShape.Landscape
    }
