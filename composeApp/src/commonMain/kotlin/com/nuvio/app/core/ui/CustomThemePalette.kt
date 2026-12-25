package com.nuvio.app.core.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb

fun CustomThemeColors.toColorPalette(): ThemeColorPalette {
    val gradient = colors.map { Color(it or 0xFF000000.toInt()) }
    val accent = gradient[1]
    val focusRing = gradient.maxBy { it.luminance() }
    fun surface(base: Long, tint: Float) = lerp(Color(base), accent, tint)
    fun foreground(color: Color) = if (color.luminance() > 0.179f) Color.Black else Color.White

    return ThemeColorPalette(
        secondary = accent,
        secondaryVariant = gradient[2],
        onSecondary = foreground(accent),
        onSecondaryVariant = foreground(gradient[2]),
        accentGradient = if (isSolid) listOf(accent) else gradient,
        nativeAccentHex = formatHexColor(focusRing.toArgb() and 0xFFFFFF),
        focusRing = focusRing,
        focusBackground = surface(0xFF242424, 0.18f),
        background = surface(0xFF0C0D0F, 0.025f),
        backgroundElevated = surface(0xFF17191D, 0.045f),
        backgroundCard = surface(0xFF20242A, 0.06f),
    )
}

/** Tema Personalizado por papel: cada cor editada vira o seu papel na paleta. */
fun CustomThemePaletteColors.toColorPalette(): ThemeColorPalette {
    fun color(value: Int) = Color(value or 0xFF000000.toInt())
    val accent = color(accent)
    val secondary = color(accentSecondary)
    val background = color(background)
    val textPrimary = color(textPrimary)
    val textSecondary = color(textSecondary)
    fun foreground(on: Color) = if (on.luminance() > 0.179f) Color.Black else Color.White
    return ThemeColorPalette(
        secondary = accent,
        secondaryVariant = secondary,
        onSecondary = foreground(accent),
        onSecondaryVariant = foreground(secondary),
        accentGradient = listOf(accent),
        nativeAccentHex = formatHexColor(accent.toArgb() and 0xFFFFFF),
        focusRing = accent,
        focusBackground = lerp(background, accent, 0.18f),
        background = background,
        backgroundElevated = color(backgroundElevated),
        backgroundCard = color(card),
        textPrimary = textPrimary,
        textSecondary = textSecondary,
        textMuted = lerp(textSecondary, background, 0.3f),
        borderColor = lerp(color(card), textPrimary, 0.14f),
        borderStrongColor = lerp(color(card), textPrimary, 0.28f),
        isLight = background.luminance() > 0.5f,
    )
}
