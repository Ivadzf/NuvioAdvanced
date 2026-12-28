package com.nuvio.app.features.discovery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.TvHomeFocusRequesters
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.tvFocusTarget
import com.nuvio.app.core.ui.tvInitialFocus
import com.nuvio.app.core.ui.rememberPosterCardStyleUiState
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.components.HomePosterCard
import com.nuvio.app.features.home.stableKey
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.picked_for_you_like
import nuvio.composeapp.generated.resources.picked_for_you_not_for_me
import nuvio.composeapp.generated.resources.picked_for_you_subtitle
import nuvio.composeapp.generated.resources.picked_for_you_title
import nuvio.composeapp.generated.resources.picked_for_you_why_genres
import nuvio.composeapp.generated.resources.picked_for_you_why_liked
import nuvio.composeapp.generated.resources.picked_for_you_why_popular
import org.jetbrains.compose.resources.stringResource

/**
 * Fileira "Picked for you" da home: card comum + o porque da escolha
 * + Like/Not for me. O feedback alimenta o gosto local do perfil e
 * tira o titulo da fileira (Not for me nao volta).
 */
@Composable
internal fun PickedForYouRowSection(
    picks: List<PickedForYouItem>,
    sectionPadding: Dp,
    modifier: Modifier = Modifier,
    onPosterClick: ((MetaPreview) -> Unit)? = null,
    onPosterLongClick: ((MetaPreview) -> Unit)? = null,
    onPosterFocused: ((MetaPreview) -> Unit)? = null,
    onFeedback: (MetaPreview, Boolean) -> Unit,
    tvInitialFocusFirstItem: Boolean = false,
) {
    if (picks.isEmpty()) return
    val tokens = MaterialTheme.nuvio
    Column(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(horizontal = sectionPadding),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = stringResource(Res.string.picked_for_you_title),
                style = MaterialTheme.typography.titleLarge,
                color = tokens.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(Res.string.picked_for_you_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp),
            contentPadding = PaddingValues(horizontal = sectionPadding),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(picks, key = { pick -> pick.item.stableKey() }) { pick ->
                val isFirstItem = pick === picks.firstOrNull()
                PickedForYouCard(
                    pick = pick,
                    onPosterClick = onPosterClick,
                    onPosterLongClick = onPosterLongClick,
                    onPosterFocused = onPosterFocused,
                    onFeedback = onFeedback,
                    tvFocusModifier = if (isFirstItem) {
                        Modifier
                            .tvFocusTarget(
                                requester = if (tvInitialFocusFirstItem) {
                                    TvHomeFocusRequesters.firstRowItem
                                } else {
                                    null
                                },
                                left = TvHomeFocusRequesters.sidebarHome,
                                up = if (tvInitialFocusFirstItem) {
                                    TvHomeFocusRequesters.hero
                                } else {
                                    null
                                },
                            )
                            .tvInitialFocus(
                                requester = TvHomeFocusRequesters.firstRowItem,
                                enabled = tvInitialFocusFirstItem,
                            )
                    } else {
                        Modifier
                    },
                )
            }
        }
    }
}

@Composable
private fun PickedForYouCard(
    pick: PickedForYouItem,
    onPosterClick: ((MetaPreview) -> Unit)?,
    onPosterLongClick: ((MetaPreview) -> Unit)?,
    onPosterFocused: ((MetaPreview) -> Unit)? = null,
    onFeedback: (MetaPreview, Boolean) -> Unit,
    tvFocusModifier: Modifier = Modifier,
) {
    val tokens = MaterialTheme.nuvio
    val posterCardStyle = rememberPosterCardStyleUiState()
    val item = pick.item
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HomePosterCard(
            item = item,
            onClick = onPosterClick?.let { click -> { click(item) } },
            onLongClick = onPosterLongClick?.let { click -> { click(item) } },
            onFocused = onPosterFocused?.let { focused -> { focused(item) } },
            tvFocusModifier = tvFocusModifier,
        )
        Text(
            text = when (val reason = pick.reason) {
                is PickedReason.BecauseYouLiked -> stringResource(
                    Res.string.picked_for_you_why_liked,
                    reason.likedTitle,
                )
                is PickedReason.MatchesYourTaste -> stringResource(
                    Res.string.picked_for_you_why_genres,
                    reason.genreNames.joinToString(", "),
                )
                PickedReason.PopularInYourCatalogs -> stringResource(
                    Res.string.picked_for_you_why_popular,
                )
            },
            modifier = Modifier.width(posterCardStyle.widthDp.dp),
            style = MaterialTheme.typography.bodySmall,
            color = tokens.colors.textMuted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier = Modifier.width(posterCardStyle.widthDp.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = { onFeedback(item, true) },
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ThumbUp,
                    contentDescription = stringResource(Res.string.picked_for_you_like),
                    tint = tokens.colors.textMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(
                onClick = { onFeedback(item, false) },
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ThumbDown,
                    contentDescription = stringResource(Res.string.picked_for_you_not_for_me),
                    tint = tokens.colors.textMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
