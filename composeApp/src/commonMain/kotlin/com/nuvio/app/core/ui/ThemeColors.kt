package com.nuvio.app.core.ui

import androidx.compose.ui.graphics.Color

data class ThemeColorPalette(
    val secondary: Color,
    val secondaryVariant: Color,
    val accentGradient: List<Color> = listOf(secondary),
    val nativeAccentHex: String,
    val onSecondary: Color = Color.White,
    val onSecondaryVariant: Color = Color.White,
    val focusRing: Color,
    val focusBackground: Color,
    val background: Color = Color(0xFF0D0D0D),
    val backgroundElevated: Color = Color(0xFF1A1A1A),
    val backgroundCard: Color = Color(0xFF242424),
    // Texto/borda por tema (Frente 1): os padroes sao os valores historicos
    // escuros; tema claro e personalizado sobrescrevem.
    val textPrimary: Color = Color(0xFFF5F7F8),
    val textSecondary: Color = Color(0xFFB8BEC5),
    val textMuted: Color = Color(0xFF969CA3),
    val borderColor: Color = Color(0xFF252A2A),
    val borderStrongColor: Color = Color(0xFF3A4040),
    val isLight: Boolean = false,
)

object ThemeColors {

    val Gold = ThemeColorPalette(
        secondary = Color(0xFFE8A91C),
        secondaryVariant = Color(0xFF9A6200),
        accentGradient = listOf(
            Color(0xFF8A5700),
            Color(0xFFE8A91C),
            Color(0xFFFFF1A8),
            Color(0xFFFFD45C),
            Color(0xFF9A6200),
        ),
        nativeAccentHex = "#FFD45C",
        onSecondary = Color(0xFF111111),
        onSecondaryVariant = Color.White,
        focusRing = Color(0xFFFFD45C),
        focusBackground = Color(0xFF3D2D1A),
        background = Color(0xFF0F0E0B),
        backgroundElevated = Color(0xFF1D1A14),
        backgroundCard = Color(0xFF262116),
    )

    val Jade = ThemeColorPalette(
        secondary = Color(0xFF22D37C),
        secondaryVariant = Color(0xFF0BBF9A),
        accentGradient = listOf(Color(0xFF7BF08D), Color(0xFF22D37C), Color(0xFF0BBF9A)),
        nativeAccentHex = "#7BF08D",
        onSecondary = Color(0xFF111111),
        onSecondaryVariant = Color(0xFF111111),
        focusRing = Color(0xFF7BF08D),
        focusBackground = Color(0xFF153A2C),
        background = Color(0xFF0B0F0D),
        backgroundElevated = Color(0xFF141D18),
        backgroundCard = Color(0xFF16251D),
    )

    val RoseGold = ThemeColorPalette(
        secondary = Color(0xFFEC70A9),
        secondaryVariant = Color(0xFFB75AFF),
        accentGradient = listOf(Color(0xFFB75AFF), Color(0xFFEC70A9), Color(0xFFFFB37A)),
        nativeAccentHex = "#FFB37A",
        onSecondary = Color(0xFF111111),
        onSecondaryVariant = Color.White,
        focusRing = Color(0xFFFFB37A),
        focusBackground = Color(0xFF442037),
        background = Color(0xFF100C0F),
        backgroundElevated = Color(0xFF1F161D),
        backgroundCard = Color(0xFF281A24),
    )

    val ArcticBlue = ThemeColorPalette(
        secondary = Color(0xFF3185F5),
        secondaryVariant = Color(0xFF4D55E8),
        accentGradient = listOf(Color(0xFF4DE3FF), Color(0xFF3185F5), Color(0xFF4D55E8)),
        nativeAccentHex = "#4DE3FF",
        onSecondary = Color.White,
        onSecondaryVariant = Color.White,
        focusRing = Color(0xFF4DE3FF),
        focusBackground = Color(0xFF172844),
        background = Color(0xFF0B0E14),
        backgroundElevated = Color(0xFF141A24),
        backgroundCard = Color(0xFF161E2A),
    )

    val Graphite = ThemeColorPalette(
        secondary = Color(0xFFAAB2BE),
        secondaryVariant = Color(0xFF687381),
        accentGradient = listOf(Color(0xFFF3F5F7), Color(0xFFAAB2BE), Color(0xFF687381)),
        nativeAccentHex = "#F3F5F7",
        onSecondary = Color(0xFF111111),
        onSecondaryVariant = Color(0xFFFFFFFF),
        focusRing = Color(0xFFF3F5F7),
        focusBackground = Color(0xFF30343A),
        background = Color(0xFF0C0D0F),
        backgroundElevated = Color(0xFF17191D),
        backgroundCard = Color(0xFF20242A),
    )

    val Crimson = ThemeColorPalette(
        secondary = Color(0xFFE53935),
        secondaryVariant = Color(0xFF00C2B8),
        onSecondaryVariant = Color(0xFF111111),
        nativeAccentHex = "#E53935",
        focusRing = Color(0xFFFF5252),
        focusBackground = Color(0xFF3D1A1A),
        background = Color(0xFF0D0D0D),
        backgroundElevated = Color(0xFF1A1A1A),
        backgroundCard = Color(0xFF241A1A),
    )

    val Ocean = ThemeColorPalette(
        secondary = Color(0xFF1E88E5),
        secondaryVariant = Color(0xFF9E1B1B),
        nativeAccentHex = "#1E88E5",
        focusRing = Color(0xFF42A5F5),
        focusBackground = Color(0xFF1A2D3D),
        background = Color(0xFF0D0D0F),
        backgroundElevated = Color(0xFF1A1A1E),
        backgroundCard = Color(0xFF1A1F24),
    )

    val Violet = ThemeColorPalette(
        secondary = Color(0xFF9B5DE5),
        secondaryVariant = Color(0xFF00C2B8),
        onSecondary = Color(0xFF111111),
        onSecondaryVariant = Color(0xFF111111),
        nativeAccentHex = "#9B5DE5",
        focusRing = Color(0xFFAB47BC),
        focusBackground = Color(0xFF2D1A3D),
        background = Color(0xFF0D0D0F),
        backgroundElevated = Color(0xFF1A1A1E),
        backgroundCard = Color(0xFF1F1A24),
    )

    val Emerald = ThemeColorPalette(
        secondary = Color(0xFF2FA36B),
        secondaryVariant = Color(0xFF9E1B1B),
        onSecondary = Color(0xFF111111),
        nativeAccentHex = "#2FA36B",
        focusRing = Color(0xFF66BB6A),
        focusBackground = Color(0xFF1A3D1E),
        background = Color(0xFF0D0D0D),
        backgroundElevated = Color(0xFF1A1A1A),
        backgroundCard = Color(0xFF1A241A),
    )

    val Amber = ThemeColorPalette(
        secondary = Color(0xFFFB8C00),
        secondaryVariant = Color(0xFF1E88E5),
        onSecondary = Color(0xFF111111),
        nativeAccentHex = "#FB8C00",
        focusRing = Color(0xFFFFA726),
        focusBackground = Color(0xFF3D2D1A),
        background = Color(0xFF0F0D0D),
        backgroundElevated = Color(0xFF1E1A1A),
        backgroundCard = Color(0xFF24201A),
    )

    val Rose = ThemeColorPalette(
        secondary = Color(0xFFEC407A),
        secondaryVariant = Color(0xFF9B5DE5),
        onSecondary = Color(0xFF111111),
        nativeAccentHex = "#EC407A",
        focusRing = Color(0xFFEC407A),
        focusBackground = Color(0xFF3D1A2D),
        background = Color(0xFF0D0D0D),
        backgroundElevated = Color(0xFF1A1A1A),
        backgroundCard = Color(0xFF241A1F),
    )

    val White = ThemeColorPalette(
        secondary = Color(0xFFF5F5F5),
        secondaryVariant = Color(0xFFE0E0E0),
        nativeAccentHex = "#F5F5F5",
        onSecondary = Color(0xFF111111),
        onSecondaryVariant = Color(0xFF111111),
        focusRing = Color(0xFFFFFFFF),
        focusBackground = Color(0xFF303030),
        background = Color(0xFF0D0D0D),
        backgroundElevated = Color(0xFF1A1A1A),
        backgroundCard = Color(0xFF222222),
    )


    // --- Lote de personalizacao (Frente 1): amostras dos prints do AOTV ---

    val Default = ThemeColorPalette(
        secondary = Color(0xFF00C2B8),
        secondaryVariant = Color(0xFF9E1B1B),
        nativeAccentHex = "#00C2B8",
        onSecondary = Color(0xFF111111),
        focusRing = Color(0xFF00E0D4),
        focusBackground = Color(0xFF0E2E2C),
        background = Color(0xFF0D0D0D),
        backgroundElevated = Color(0xFF191919),
        backgroundCard = Color(0xFF222222),
    )

    val Netflixy = ThemeColorPalette(
        secondary = Color(0xFFE50914),
        secondaryVariant = Color(0xFF00C2B8),
        nativeAccentHex = "#E50914",
        onSecondaryVariant = Color(0xFF111111),
        focusRing = Color(0xFFFF3D47),
        focusBackground = Color(0xFF3D1216),
        background = Color(0xFF0D0D0D),
        backgroundElevated = Color(0xFF1A1A1A),
        backgroundCard = Color(0xFF26181A),
    )

    val Cyberpunk = ThemeColorPalette(
        secondary = Color(0xFFFCEE0A),
        secondaryVariant = Color(0xFFFF2E63),
        nativeAccentHex = "#FCEE0A",
        onSecondary = Color(0xFF111111),
        focusRing = Color(0xFFFCEE0A),
        focusBackground = Color(0xFF33300E),
        background = Color(0xFF0A0A12),
        backgroundElevated = Color(0xFF151522),
        backgroundCard = Color(0xFF1E1E30),
        textSecondary = Color(0xFFC9CBD6),
        textMuted = Color(0xFF9A9DB0),
        borderColor = Color(0xFF2A2A40),
        borderStrongColor = Color(0xFF3E3E5C),
    )

    val Primefly = ThemeColorPalette(
        secondary = Color(0xFF00A8E1),
        secondaryVariant = Color(0xFF9E1B1B),
        nativeAccentHex = "#00A8E1",
        onSecondary = Color(0xFF06121C),
        focusRing = Color(0xFF33C4FF),
        focusBackground = Color(0xFF10344A),
        background = Color(0xFF0B1220),
        backgroundElevated = Color(0xFF131E30),
        backgroundCard = Color(0xFF1B2A42),
        textSecondary = Color(0xFFB9C6D8),
        textMuted = Color(0xFF8FA3BC),
        borderColor = Color(0xFF22344E),
        borderStrongColor = Color(0xFF324A6B),
    )

    val AmoledPure = ThemeColorPalette(
        secondary = Color(0xFF00C2B8),
        secondaryVariant = Color(0xFF9E1B1B),
        nativeAccentHex = "#00C2B8",
        onSecondary = Color(0xFF111111),
        focusRing = Color(0xFF00E0D4),
        focusBackground = Color(0xFF0A1F1E),
        background = Color(0xFF000000),
        backgroundElevated = Color(0xFF050505),
        backgroundCard = Color(0xFF0D0D0D),
        borderColor = Color(0xFF1F1F1F),
        borderStrongColor = Color(0xFF333333),
    )

    /** Branco (claro): fundo claro, texto escuro, destaque turquesa escuro p/ contraste. */
    val WhiteLight = ThemeColorPalette(
        secondary = Color(0xFF007A72),
        secondaryVariant = Color(0xFF9E1B1B),
        nativeAccentHex = "#007A72",
        focusRing = Color(0xFF007A72),
        focusBackground = Color(0xFFD9F0ED),
        background = Color(0xFFF5F5F3),
        backgroundElevated = Color(0xFFFFFFFF),
        backgroundCard = Color(0xFFECECE8),
        textPrimary = Color(0xFF141414),
        textSecondary = Color(0xFF4A4A4A),
        textMuted = Color(0xFF6B6B6B),
        borderColor = Color(0xFFD8D8D2),
        borderStrongColor = Color(0xFFB9B9B2),
        isLight = true,
    )

    val Glass = ThemeColorPalette(
        secondary = Color(0xFF7FD4FF),
        secondaryVariant = Color(0xFF2EE6C8),
        nativeAccentHex = "#7FD4FF",
        onSecondary = Color(0xFF0A1A24),
        onSecondaryVariant = Color(0xFF0A1A24),
        focusRing = Color(0xFFA8E6FF),
        focusBackground = Color(0xFF1B3A4A),
        background = Color(0xFF0C141A),
        backgroundElevated = Color(0xFF16222B),
        backgroundCard = Color(0xFF1E2E3A),
        textSecondary = Color(0xFFBFD3DE),
        textMuted = Color(0xFF8FA9B8),
        borderColor = Color(0xFF2A3F4D),
        borderStrongColor = Color(0xFF3D5A6E),
    )

    fun getColorPalette(
        theme: AppTheme,
        customColors: CustomThemeColors = CustomThemeColors.Default,
        customPaletteColors: CustomThemePaletteColors? = null,
    ): ThemeColorPalette = when (theme) {
        // Personalizado por papel (Frente 1) manda quando existe; sem ele,
        // vale o gradiente/solida historico.
        AppTheme.CUSTOM -> customPaletteColors?.toColorPalette() ?: customColors.toColorPalette()
        AppTheme.GOLD -> Gold
        AppTheme.JADE -> Jade
        AppTheme.ROSE_GOLD -> RoseGold
        AppTheme.ARCTIC_BLUE -> ArcticBlue
        AppTheme.GRAPHITE -> Graphite
        AppTheme.CRIMSON -> Crimson
        AppTheme.OCEAN -> Ocean
        AppTheme.VIOLET -> Violet
        AppTheme.EMERALD -> Emerald
        AppTheme.AMBER -> Amber
        AppTheme.ROSE -> Rose
        AppTheme.WHITE -> White
        AppTheme.DEFAULT -> Default
        AppTheme.NETFLIXY -> Netflixy
        AppTheme.CYBERPUNK -> Cyberpunk
        AppTheme.PRIMEFLY -> Primefly
        AppTheme.AMOLED_PURE -> AmoledPure
        AppTheme.WHITE_LIGHT -> WhiteLight
        AppTheme.GLASS -> Glass
    }
}
