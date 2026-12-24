package com.nuvio.app.features.details.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.graphics.Brush
import com.nuvio.app.core.ui.ArtworkBackdrop
import com.nuvio.app.core.ui.NuvioBackButton
import com.nuvio.app.core.ui.platformPhysicalTopInset
import com.nuvio.app.navigation.LocalLibraryToolbarItem
import com.nuvio.app.navigation.LocalUseNativeNavigation
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun detailFloatingHeaderHeight(): Dp {
    val safeAreaTop = if (LocalUseNativeNavigation.current) {
        platformPhysicalTopInset()
    } else {
        WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    }
    return (safeAreaTop - 6.dp).coerceAtLeast(safeAreaTop * 0.8f) + 56.dp
}

@Composable
fun DetailFloatingHeader(
    isSaved: Boolean,
    progress: Float,
    onBack: () -> Unit,
    onToggleSaved: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val useNativeNavigation = LocalUseNativeNavigation.current
    val safeAreaTop = if (useNativeNavigation) {
        platformPhysicalTopInset()
    } else {
        WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    }
    val headerTopPadding = (safeAreaTop - 6.dp).coerceAtLeast(safeAreaTop * 0.8f)
    val interactive = progress > 0.05f
    val libraryToolbarItem = LocalLibraryToolbarItem.current
    if (libraryToolbarItem != null) {
        val libraryLabel = stringResource(
            if (isSaved) Res.string.hero_remove_from_library else Res.string.hero_add_to_library,
        )
        SideEffect {
            libraryToolbarItem.update(interactive, isSaved, libraryLabel, onToggleSaved)
        }
        DisposableEffect(libraryToolbarItem) {
            onDispose { libraryToolbarItem.hide() }
        }
    }

    // Sem barra/titulo fixo ao rolar (pedido do Davi, 2026-12-24): so os
    // botoes de voltar e adicionar flutuando sobre o conteudo, como no topo.
    Row(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = progress
                translationY = lerp((-20).dp, 0.dp, progress).toPx()
            }
            .padding(top = headerTopPadding, start = 16.dp, end = 16.dp)
            .height(56.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (interactive && !useNativeNavigation) {
            NuvioBackButton(
                onClick = onBack,
                modifier = Modifier.size(40.dp),
                containerColor = Color.Transparent,
                contentColor = MaterialTheme.colorScheme.onBackground,
                buttonSize = 40.dp,
                iconSize = 24.dp,
            )
        } else {
            Box(modifier = Modifier.size(40.dp))
        }

        if (libraryToolbarItem != null) {
            Box(modifier = Modifier.size(40.dp))
        } else {
            DetailFloatingHeaderAction(
                isSaved = isSaved,
                enabled = interactive,
                onClick = onToggleSaved,
            )
        }
    }
}

@Composable
internal fun CinematicHeaderBackdrop(
    image: ImageBitmap?,
    screenHeight: Dp,
    alignment: Alignment = Alignment.Center,
    scrim: Brush? = null,
) {
    val modifier = Modifier
        .wrapContentHeight(align = Alignment.Top, unbounded = true)
        .height(screenHeight)
    if (scrim != null) {
        ArtworkBackdrop(image = image, alignment = alignment, scrim = scrim, modifier = modifier)
    } else {
        ArtworkBackdrop(image = image, alignment = alignment, modifier = modifier)
    }
}

@Composable
private fun DetailFloatingHeaderAction(
    isSaved: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val contentDescription = if (isSaved) {
            stringResource(Res.string.hero_remove_from_library)
        } else {
            stringResource(Res.string.hero_add_to_library)
        }
        if (isSaved) {
            Icon(
                painter = painterResource(Res.drawable.sidebar_library),
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onBackground,
            )
        } else {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }
    }
}
