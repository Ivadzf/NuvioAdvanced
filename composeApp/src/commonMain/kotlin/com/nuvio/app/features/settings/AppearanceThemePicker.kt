package com.nuvio.app.features.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.AppTheme
import com.nuvio.app.core.ui.InterfaceScale
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.ThemeColorPalette
import com.nuvio.app.core.ui.ThemeColors
import com.nuvio.app.core.ui.labelRes
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.membership.MemberAccessRepository
import com.nuvio.app.features.membership.availableAppThemes
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.cd_selected
import nuvio.composeapp.generated.resources.theme_dark_subtitle
import nuvio.composeapp.generated.resources.theme_light_subtitle
import org.jetbrains.compose.resources.stringResource

/** Ordem da lista de temas (prints do AOTV); o resto disponivel vem depois. */
private val ThemeDisplayOrder = listOf(
    AppTheme.DEFAULT,
    AppTheme.NETFLIXY,
    AppTheme.CYBERPUNK,
    AppTheme.PRIMEFLY,
    AppTheme.AMOLED_PURE,
    AppTheme.WHITE_LIGHT,
    AppTheme.CRIMSON,
    AppTheme.OCEAN,
    AppTheme.VIOLET,
    AppTheme.EMERALD,
    AppTheme.AMBER,
    AppTheme.ROSE,
    AppTheme.GLASS,
    AppTheme.CUSTOM,
)

@Composable
internal fun AppearanceThemeList(
    isTablet: Boolean,
    selectedTheme: AppTheme,
    onThemeSelected: (AppTheme) -> Unit,
) {
    val memberAccess by remember {
        MemberAccessRepository.ensureStarted()
        MemberAccessRepository.access
    }.collectAsStateWithLifecycle()
    val customColors by ThemeSettingsRepository.customThemeColors.collectAsStateWithLifecycle()
    val customPaletteColors by ThemeSettingsRepository.customPaletteColors.collectAsStateWithLifecycle()
    val available = availableAppThemes(memberAccess.entitlements)
    val themes = ThemeDisplayOrder.filter { it in available } +
        available.filter { it !in ThemeDisplayOrder }
    Column(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
    ) {
        themes.forEach { theme ->
            val palette = remember(theme, customColors, customPaletteColors) {
                ThemeColors.getColorPalette(theme, customColors, customPaletteColors)
            }
            ThemeCard(
                theme = theme,
                palette = palette,
                isSelected = theme == selectedTheme,
                isTablet = isTablet,
                onClick = { onThemeSelected(theme) },
            )
        }
    }
}

@Composable
private fun ThemeCard(
    theme: AppTheme,
    palette: ThemeColorPalette,
    isSelected: Boolean,
    isTablet: Boolean,
    onClick: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val shape = RoundedCornerShape(NuvioTokens.Radius.xl)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(tokens.colors.surfaceCard)
            .border(
                width = if (isSelected) tokens.borders.medium else tokens.borders.hairline,
                color = if (isSelected) tokens.colors.accent else tokens.colors.borderSubtle,
                shape = shape,
            )
            .selectable(selected = isSelected, role = Role.RadioButton, onClick = onClick)
            .padding(
                horizontal = if (isTablet) NuvioTokens.Space.s20 else NuvioTokens.Space.s16,
                vertical = if (isTablet) NuvioTokens.Space.s18 else NuvioTokens.Space.s16,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6)) {
            ThemeDot(palette.secondary)
            ThemeDot(palette.secondaryVariant)
            ThemeDot(palette.background)
        }
        Spacer(Modifier.width(NuvioTokens.Space.s16))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(theme.labelRes),
                style = MaterialTheme.typography.bodyLarge,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(
                    if (palette.isLight) Res.string.theme_light_subtitle else Res.string.theme_dark_subtitle,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.textMuted,
            )
        }
        if (isSelected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = stringResource(Res.string.cd_selected),
                tint = tokens.colors.accent,
                modifier = Modifier.size(NuvioTokens.Space.s24),
            )
        }
    }
}

@Composable
private fun ThemeDot(color: Color) {
    val tokens = MaterialTheme.nuvio
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(color)
            .border(tokens.borders.hairline, tokens.colors.borderDefault, CircleShape),
    )
}

@Composable
internal fun InterfaceScaleSelector(isTablet: Boolean) {
    val tokens = MaterialTheme.nuvio
    val selected by ThemeSettingsRepository.interfaceScale.collectAsStateWithLifecycle()
    Row(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
    ) {
        InterfaceScale.entries.forEach { scale ->
            val isSelected = scale == selected
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(NuvioTokens.Radius.full))
                    .background(if (isSelected) tokens.colors.accent else tokens.colors.surfaceCard)
                    .selectable(
                        selected = isSelected,
                        role = Role.RadioButton,
                        onClick = { ThemeSettingsRepository.setInterfaceScale(scale) },
                    )
                    .padding(
                        horizontal = if (isTablet) NuvioTokens.Space.s24 else NuvioTokens.Space.s20,
                        vertical = NuvioTokens.Space.s12,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(scale.labelRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isSelected) tokens.colors.onAccent else tokens.colors.textSecondary,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                )
            }
        }
    }
}
