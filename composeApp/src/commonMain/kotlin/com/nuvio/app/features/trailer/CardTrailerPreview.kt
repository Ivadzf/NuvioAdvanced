package com.nuvio.app.features.trailer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.build.TrailerPlaybackMode
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.details.components.HeroTrailerPlayerSurface
import com.nuvio.app.features.details.selectHeroTrailer
import com.nuvio.app.features.details.youtubePlaybackUrl
import com.nuvio.app.features.downloads.DownloadNetworkGuard
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.player.MiniPlayerController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.card_preview_actions
import nuvio.composeapp.generated.resources.card_preview_close
import nuvio.composeapp.generated.resources.card_preview_label
import nuvio.composeapp.generated.resources.card_preview_loading
import org.jetbrains.compose.resources.stringResource

/**
 * Hold-to-preview trailer inside a poster card (Lote 3, frente 4).
 *
 * A long press starts a muted trailer preview in the card itself, reusing
 * the detail hero's trailer selection and player surface. It only ever
 * starts on an unmetered connection (the same Wi-Fi rule as downloads):
 * on mobile data the long press keeps doing exactly what it did before,
 * opening the poster's action menu. The preview is cancelable at any
 * point (close button, long press again, scrolling the card away, losing
 * Wi-Fi, turning the setting off, opening another preview) and never
 * blocks navigation: tapping the card still opens the title, and the
 * action menu stays reachable from the preview's own "Actions" pill.
 * If no trailer can be resolved, the long press falls back to that menu.
 */

internal const val CARD_PREVIEW_RESOLVE_TIMEOUT_MS = 15_000L
internal const val CARD_PREVIEW_MAX_PLAY_MS = 45_000L

internal enum class CardPreviewPhase {
    Idle,
    Loading,
    Playing,
}

internal fun cardPreviewCanStart(
    enabled: Boolean,
    onWifi: Boolean,
    trailerModeInApp: Boolean,
    heroTrailerSupported: Boolean,
    miniPlayerActive: Boolean,
): Boolean = enabled && onWifi && trailerModeInApp && heroTrailerSupported && !miniPlayerActive

/** Only one card preview at a time, across every row and grid. */
internal object CardPreviewCoordinator {
    private val _activeKey = MutableStateFlow<String?>(null)
    val activeKey: StateFlow<String?> = _activeKey.asStateFlow()

    fun claim(key: String) {
        _activeKey.value = key
    }

    fun release(key: String) {
        if (_activeKey.value == key) _activeKey.value = null
    }
}

internal class CardTrailerPreviewController(
    val itemKey: String,
) {
    var phase by mutableStateOf(CardPreviewPhase.Idle)
        private set
    var source by mutableStateOf<TrailerPlaybackSource?>(null)
        private set
    var requestId by mutableIntStateOf(0)
        private set

    fun startOrFallback(fallback: (() -> Unit)?) {
        if (phase != CardPreviewPhase.Idle) {
            cancel()
            return
        }
        val canStart = cardPreviewCanStart(
            enabled = CardPreviewSettingsRepository.isEnabled(),
            onWifi = DownloadNetworkGuard.isOnWifi(),
            trailerModeInApp = AppFeaturePolicy.trailerPlaybackMode == TrailerPlaybackMode.IN_APP,
            heroTrailerSupported = AppFeaturePolicy.heroTrailerPlaybackSupported,
            miniPlayerActive = MiniPlayerController.isActive,
        )
        if (!canStart) {
            fallback?.invoke()
            return
        }
        CardPreviewCoordinator.claim(itemKey)
        source = null
        phase = CardPreviewPhase.Loading
        requestId += 1
    }

    fun onResolved(resolved: TrailerPlaybackSource) {
        source = resolved
        phase = CardPreviewPhase.Playing
    }

    fun cancel() {
        if (phase == CardPreviewPhase.Idle && source == null) {
            CardPreviewCoordinator.release(itemKey)
            return
        }
        phase = CardPreviewPhase.Idle
        source = null
        CardPreviewCoordinator.release(itemKey)
    }
}

@Composable
internal fun rememberCardTrailerPreview(item: MetaPreview): CardTrailerPreviewController =
    remember(item.stableKey()) {
        CardPreviewSettingsRepository.ensureLoaded()
        CardTrailerPreviewController(item.stableKey())
    }

/**
 * Drives one card's preview: resolves the trailer while loading, stops on
 * Wi-Fi loss / setting off / another preview / leaving composition, and
 * caps playback so a forgotten preview never keeps downloading.
 */
@Composable
internal fun CardTrailerPreviewEffect(
    controller: CardTrailerPreviewController,
    item: MetaPreview,
    fallbackOnLongClick: (() -> Unit)?,
) {
    val latestFallback by rememberUpdatedState(fallbackOnLongClick)
    val onWifi by DownloadNetworkGuard.transportState.collectAsStateWithLifecycle()
    val enabled by CardPreviewSettingsRepository.enabled.collectAsStateWithLifecycle()
    val activeKey by CardPreviewCoordinator.activeKey.collectAsStateWithLifecycle()

    DisposableEffect(controller) {
        onDispose { controller.cancel() }
    }

    LaunchedEffect(onWifi, enabled, activeKey, controller.phase) {
        if (controller.phase != CardPreviewPhase.Idle &&
            (!onWifi || !enabled || activeKey != controller.itemKey)
        ) {
            controller.cancel()
        }
    }

    LaunchedEffect(controller.requestId, controller.phase) {
        if (controller.phase != CardPreviewPhase.Loading) return@LaunchedEffect
        val resolved = try {
            withTimeoutOrNull(CARD_PREVIEW_RESOLVE_TIMEOUT_MS) {
                val meta = MetaDetailsRepository.fetch(type = item.type, id = item.id)
                    ?: return@withTimeoutOrNull null
                val candidate = selectHeroTrailer(
                    meta.trailers.filter {
                        AppFeaturePolicy.youTubeTrailerPlaybackEnabled || it.url != null
                    },
                ) ?: return@withTimeoutOrNull null
                candidate.url?.let { url ->
                    TrailerPlaybackSource(videoUrl = url)
                } ?: TrailerPlaybackResolver.resolveFromYouTubeUrl(candidate.youtubePlaybackUrl())
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            null
        }
        // Re-check the Wi-Fi rule right before any video bytes flow: the
        // network may have switched to mobile data while resolving.
        if (resolved == null || !DownloadNetworkGuard.isOnWifi() ||
            !CardPreviewSettingsRepository.isEnabled()
        ) {
            controller.cancel()
            latestFallback?.invoke()
        } else {
            controller.onResolved(resolved)
        }
    }

    LaunchedEffect(controller.phase) {
        if (controller.phase != CardPreviewPhase.Playing) return@LaunchedEffect
        delay(CARD_PREVIEW_MAX_PLAY_MS)
        controller.cancel()
    }
}

/** Preview surface + controls, rendered inside the card's image box. */
@Composable
internal fun BoxScope.CardTrailerPreviewOverlay(
    controller: CardTrailerPreviewController,
    onOpenActions: (() -> Unit)?,
) {
    val phase = controller.phase
    if (phase == CardPreviewPhase.Idle) return
    val source = controller.source

    Box(
        modifier = Modifier
            .matchParentSize()
            .background(Color.Black),
    ) {
        if (phase == CardPreviewPhase.Playing && source != null) {
            HeroTrailerPlayerSurface(
                sourceUrl = source.videoUrl,
                sourceAudioUrl = source.audioUrl,
                playWhenReady = true,
                muted = true,
                modifier = Modifier.fillMaxSize(),
                onReady = {},
                onEnded = { controller.cancel() },
                onError = { controller.cancel() },
            )
        } else {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                NuvioLoadingIndicator()
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(
                    if (phase == CardPreviewPhase.Loading) {
                        Res.string.card_preview_loading
                    } else {
                        Res.string.card_preview_label
                    },
                ),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
            Box(modifier = Modifier.weight(1f))
            if (onOpenActions != null) {
                Text(
                    text = stringResource(Res.string.card_preview_actions),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .clickable {
                            controller.cancel()
                            onOpenActions()
                        }
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            IconButton(
                onClick = { controller.cancel() },
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f)),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(Res.string.card_preview_close),
                    tint = Color.White,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
