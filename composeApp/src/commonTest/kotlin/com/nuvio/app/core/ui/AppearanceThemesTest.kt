package com.nuvio.app.core.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppearanceThemesTest {
    @Test
    fun presetThemesMatchTheReferenceSamples() {
        val default = ThemeColors.getColorPalette(AppTheme.DEFAULT)
        assertEquals(Color(0xFF00C2B8), default.secondary)
        assertEquals(Color(0xFF9E1B1B), default.secondaryVariant)
        assertEquals(Color(0xFF0D0D0D), default.background)
        assertEquals(Color(0xFF191919), default.backgroundElevated)
        assertEquals(Color(0xFF222222), default.backgroundCard)
        assertFalse(default.isLight)

        val amoled = ThemeColors.getColorPalette(AppTheme.AMOLED_PURE)
        assertEquals(Color.Black, amoled.background)
        assertTrue(amoled.backgroundCard.luminance() < 0.01f)

        // Amostras (destaque + secundario) dos prints.
        assertEquals(Color(0xFFE50914), ThemeColors.getColorPalette(AppTheme.NETFLIXY).secondary)
        assertEquals(Color(0xFFFCEE0A), ThemeColors.getColorPalette(AppTheme.CYBERPUNK).secondary)
        assertEquals(Color(0xFFFF2E63), ThemeColors.getColorPalette(AppTheme.CYBERPUNK).secondaryVariant)
        assertEquals(Color(0xFF00A8E1), ThemeColors.getColorPalette(AppTheme.PRIMEFLY).secondary)
        assertEquals(Color(0xFF00C2B8), ThemeColors.getColorPalette(AppTheme.CRIMSON).secondaryVariant)
        assertEquals(Color(0xFF9E1B1B), ThemeColors.getColorPalette(AppTheme.OCEAN).secondaryVariant)
        assertEquals(Color(0xFF1E88E5), ThemeColors.getColorPalette(AppTheme.AMBER).secondaryVariant)
        assertEquals(Color(0xFF7FD4FF), ThemeColors.getColorPalette(AppTheme.GLASS).secondary)
    }

    @Test
    fun whiteLightIsActuallyLightAndWhiteStaysDark() {
        val light = ThemeColors.getColorPalette(AppTheme.WHITE_LIGHT)
        assertTrue(light.isLight)
        assertTrue(light.background.luminance() > 0.8f)
        assertTrue(light.textPrimary.luminance() < 0.05f)
        assertTrue(light.textSecondary.luminance() < 0.2f)

        val whiteOnDark = ThemeColors.getColorPalette(AppTheme.WHITE)
        assertFalse(whiteOnDark.isLight)
        assertTrue(whiteOnDark.background.luminance() < 0.02f)
    }

    @Test
    fun pureBlackOverDarkThemeBlackensBackgroundAndCards() {
        val tokens = defaultNuvioThemeTokens(
            ThemeColors.getColorPalette(AppTheme.DEFAULT),
            amoled = true,
            colorScheme = null,
        )
        assertEquals(Color.Black, tokens.colors.background)
        assertEquals(Color(0xFF0A0A0A), tokens.colors.surface)
        assertEquals(Color(0xFF101010), tokens.colors.surfaceCard)
    }

    @Test
    fun pureBlackIsIgnoredOnLightTheme() {
        val light = ThemeColors.getColorPalette(AppTheme.WHITE_LIGHT)
        val tokens = defaultNuvioThemeTokens(light, amoled = true, colorScheme = null)
        assertEquals(light.background, tokens.colors.background)
        assertEquals(light.backgroundCard, tokens.colors.surfaceCard)
        assertEquals(light.textPrimary, tokens.colors.textPrimary)
    }

    @Test
    fun customPaletteColorsRoundTripAndEditOneRole() {
        val colors = CustomThemePaletteColors.Default
        assertEquals(
            "#00C2B8,#9E1B1B,#0D0D0D,#191919,#222222,#F5F7F8,#B8BEC5",
            colors.encode(),
        )
        assertEquals(colors, CustomThemePaletteColors.decode(colors.encode()))
        assertEquals(0x123456, colors.withColor(4, 0x123456).card)
        assertEquals(colors, colors.withColor(7, 0x123456))
        listOf(null, "", "#00C2B8", "#00C2B8,#9E1B1B", "x,x,x,x,x,x,x")
            .forEach { assertNull(CustomThemePaletteColors.decode(it)) }
    }

    @Test
    fun customPaletteRolesDriveThePaletteAndLegacySeedsAccent() {
        val custom = CustomThemePaletteColors(
            accent = 0xFF0000,
            accentSecondary = 0x00FF00,
            background = 0xFFFFFF,
            backgroundElevated = 0xEEEEEE,
            card = 0xDDDDDD,
            textPrimary = 0x111111,
            textSecondary = 0x444444,
        )
        val palette = ThemeColors.getColorPalette(
            AppTheme.CUSTOM,
            CustomThemeColors.Default,
            custom,
        )
        assertEquals(Color.Red, palette.secondary)
        assertEquals(Color(0xFF00FF00), palette.secondaryVariant)
        assertEquals(Color.White, palette.background)
        assertEquals(Color(0xFF111111), palette.textPrimary)
        assertTrue(palette.isLight)

        val seeded = CustomThemePaletteColors.fromLegacy(
            CustomThemeColors(0x112233, 0x445566, 0x778899),
        )
        assertEquals(0x445566, seeded.accent)
        assertEquals(0x778899, seeded.accentSecondary)
        assertEquals(CustomThemePaletteColors.Default.background, seeded.background)
    }

    @Test
    fun interfaceScaleFactorsAndKeys() {
        assertEquals(0.85f, InterfaceScale.SMALL.factor)
        assertEquals(1f, InterfaceScale.DEFAULT.factor)
        assertEquals(1.15f, InterfaceScale.LARGE.factor)
        assertEquals(InterfaceScale.SMALL, InterfaceScale.fromKey("small"))
        assertEquals(InterfaceScale.LARGE, InterfaceScale.fromKey("large"))
        assertEquals(InterfaceScale.DEFAULT, InterfaceScale.fromKey(null))
        assertEquals(InterfaceScale.DEFAULT, InterfaceScale.fromKey("huge"))
    }
}
