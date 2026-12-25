package com.nuvio.app.core.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.Typography
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.jetbrains_sans_bold
import nuvio.composeapp.generated.resources.jetbrains_sans_regular
import nuvio.composeapp.generated.resources.jetbrains_sans_semibold
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.Font

val LocalAppTheme = staticCompositionLocalOf { AppTheme.WHITE }
val LocalThemePalette = staticCompositionLocalOf { ThemeColors.White }

val MaterialTheme.themePalette: ThemeColorPalette
    @Composable
    @ReadOnlyComposable
    get() = LocalThemePalette.current

val MaterialTheme.appTheme: AppTheme
    @Composable
    @ReadOnlyComposable
    get() = LocalAppTheme.current

private fun contentColorFor(background: Color): Color =
    if (background.luminance() > 0.5f) Color(0xFF111111) else Color(0xFFF5F7F8)

private fun buildColorScheme(palette: ThemeColorPalette, amoled: Boolean = false): androidx.compose.material3.ColorScheme {
    // Preto puro so sobre tema escuro (ver Tokens); tema claro ignora o toggle.
    val pureBlack = amoled && !palette.isLight
    val background = if (pureBlack) Color.Black else palette.background
    val surface = if (pureBlack) Color(0xFF0A0A0A) else palette.backgroundElevated
    val surfaceVariant = if (pureBlack) Color(0xFF101010) else palette.backgroundCard
    return if (palette.isLight) {
        lightColorScheme(
            primary = palette.secondary,
            onPrimary = palette.onSecondary,
            primaryContainer = palette.focusBackground,
            onPrimaryContainer = contentColorFor(palette.focusBackground),
            secondary = palette.secondaryVariant,
            onSecondary = palette.onSecondaryVariant,
            background = background,
            onBackground = palette.textPrimary,
            surface = surface,
            onSurface = palette.textPrimary,
            surfaceVariant = surfaceVariant,
            onSurfaceVariant = palette.textMuted,
            outline = palette.borderColor,
            error = Color(0xFFB3261E),
            onError = Color.White,
        )
    } else {
        darkColorScheme(
            primary = palette.secondary,
            onPrimary = palette.onSecondary,
            primaryContainer = palette.focusBackground,
            onPrimaryContainer = contentColorFor(palette.focusBackground),
            secondary = palette.secondaryVariant,
            onSecondary = palette.onSecondaryVariant,
            background = background,
            onBackground = palette.textPrimary,
            surface = surface,
            onSurface = palette.textPrimary,
            surfaceVariant = surfaceVariant,
            onSurfaceVariant = palette.textMuted,
            outline = palette.borderColor,
            error = Color(0xFFE36A8A),
            onError = Color(0xFFFCE5EC),
        )
    }
}

private val JetBrainsSans: FontFamily
    @Composable
    get() = LocalCustomAppFontFamily.current ?: FontFamily(
        Font(Res.font.jetbrains_sans_bold, FontWeight.Bold, FontStyle.Normal),
        Font(Res.font.jetbrains_sans_semibold, FontWeight.SemiBold, FontStyle.Normal),
        Font(Res.font.jetbrains_sans_regular, FontWeight.Normal, FontStyle.Normal),
    )

private val NuvioTypography: Typography
    @Composable
    get() {
        val defaults = Typography()
        return Typography(
        displayLarge = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.pageDisplay,
            lineHeight = NuvioTokens.LineHeight.pageDisplay,
            fontWeight = FontWeight.Bold,
            letterSpacing = NuvioTokens.LetterSpacing.pageDisplay,
        ),
        displayMedium = defaults.displayMedium.copy(fontFamily = JetBrainsSans),
        displaySmall = defaults.displaySmall.copy(fontFamily = JetBrainsSans),
        headlineLarge = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.headline,
            lineHeight = NuvioTokens.LineHeight.headline,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = NuvioTokens.LetterSpacing.headline,
        ),
        headlineMedium = defaults.headlineMedium.copy(fontFamily = JetBrainsSans),
        headlineSmall = defaults.headlineSmall.copy(fontFamily = JetBrainsSans),
        titleLarge = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.titleSm,
            lineHeight = NuvioTokens.LineHeight.materialTitleLarge,
            fontWeight = FontWeight.SemiBold,
        ),
        titleMedium = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.bodyLg,
            lineHeight = NuvioTokens.LineHeight.bodyMd,
            fontWeight = FontWeight.SemiBold,
        ),
        titleSmall = defaults.titleSmall.copy(fontFamily = JetBrainsSans),
        bodyLarge = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.bodyApp,
            lineHeight = NuvioTokens.LineHeight.bodyApp,
            fontWeight = FontWeight.Normal,
        ),
        bodyMedium = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.bodyMd,
            lineHeight = NuvioTokens.LineHeight.bodyMd,
            fontWeight = FontWeight.Normal,
        ),
        bodySmall = defaults.bodySmall.copy(fontFamily = JetBrainsSans),
        labelLarge = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.bodyMd,
            lineHeight = NuvioTokens.LineHeight.bodySm,
            fontWeight = FontWeight.SemiBold,
        ),
        labelSmall = defaults.labelSmall.copy(fontFamily = JetBrainsSans),
        labelMedium = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.labelSm,
            lineHeight = NuvioTokens.LineHeight.labelXs,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = NuvioTokens.LetterSpacing.label,
        ),
        )
    }

private val NuvioTypeTokens: NuvioTypeScale
    @Composable
    get() = NuvioTypeScale(
        labelXs = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.labelXs,
            lineHeight = NuvioTokens.LineHeight.labelXs,
            fontWeight = FontWeight.SemiBold,
        ),
        labelSm = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.labelSm,
            lineHeight = NuvioTokens.LineHeight.labelSm,
            fontWeight = FontWeight.SemiBold,
        ),
        bodySm = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.bodySm,
            lineHeight = NuvioTokens.LineHeight.bodySm,
            fontWeight = FontWeight.Normal,
        ),
        bodyMd = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.bodyMd,
            lineHeight = NuvioTokens.LineHeight.bodyMd,
            fontWeight = FontWeight.Normal,
        ),
        bodyLg = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.bodyLg,
            lineHeight = NuvioTokens.LineHeight.bodyLg,
            fontWeight = FontWeight.Normal,
        ),
        titleSm = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.titleSm,
            lineHeight = NuvioTokens.LineHeight.titleSm,
            fontWeight = FontWeight.SemiBold,
        ),
        titleMd = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.titleMd,
            lineHeight = NuvioTokens.LineHeight.titleMd,
            fontWeight = FontWeight.SemiBold,
        ),
        titleLg = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.titleLg,
            lineHeight = NuvioTokens.LineHeight.titleLg,
            fontWeight = FontWeight.SemiBold,
        ),
        displaySm = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.displaySm,
            lineHeight = NuvioTokens.LineHeight.displaySm,
            fontWeight = FontWeight.Bold,
        ),
        displayMd = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.displayMd,
            lineHeight = NuvioTokens.LineHeight.displayMd,
            fontWeight = FontWeight.Bold,
        ),
    )

private val NuvioRippleConfiguration = RippleConfiguration(
    color = Color.Black,
)

private val NuvioLightRippleConfiguration = RippleConfiguration(
    color = Color(0xFF141414),
)

@Composable
fun NuvioTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    appTheme: AppTheme = AppTheme.WHITE,
    amoled: Boolean = false,
    customThemeColors: CustomThemeColors = CustomThemeColors.Default,
    customPaletteColors: CustomThemePaletteColors? = null,
    interfaceScale: InterfaceScale = InterfaceScale.DEFAULT,
    content: @Composable () -> Unit,
) {
    val fontRevision by AppFont.revision.collectAsState()
    val customFont by produceState<FontFamily?>(null, fontRevision) {
        value = withContext(Dispatchers.Default) { AppFont.loadFamily() }
    }
    CompositionLocalProvider(LocalCustomAppFontFamily provides customFont) {
        NuvioThemeContent(
            darkTheme = darkTheme,
            appTheme = appTheme,
            amoled = amoled,
            customThemeColors = customThemeColors,
            customPaletteColors = customPaletteColors,
            interfaceScale = interfaceScale,
            content = content,
        )
    }
}

@Composable
private fun NuvioThemeContent(
    darkTheme: Boolean,
    appTheme: AppTheme,
    amoled: Boolean,
    customThemeColors: CustomThemeColors,
    customPaletteColors: CustomThemePaletteColors?,
    interfaceScale: InterfaceScale,
    content: @Composable () -> Unit,
) {
    val palette = remember(appTheme, customThemeColors, customPaletteColors) {
        ThemeColors.getColorPalette(appTheme, customThemeColors, customPaletteColors)
    }
    val colorScheme = buildColorScheme(palette, amoled = amoled)
    val tokens = defaultNuvioThemeTokens(palette, amoled = amoled, colorScheme = colorScheme)

    val density = LocalDensity.current
    CompositionLocalProvider(
        // Escala da interface: multiplicar a densidade escala dp e sp juntos
        // (tudo: player, botoes, progresso, paineis, listas e textos), sem
        // dobrar o texto (fontScale continua 1, como ja era).
        LocalDensity provides Density(
            density = density.density * interfaceScale.factor,
            fontScale = 1f,
        ),
        LocalNuvioThemeTokens provides tokens,
        LocalNuvioTypeScale provides NuvioTypeTokens,
        LocalRippleConfiguration provides if (palette.isLight) NuvioLightRippleConfiguration else NuvioRippleConfiguration,
        LocalAppTheme provides appTheme,
        LocalThemePalette provides palette,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = NuvioTypography,
        ) {
            SharedCardStylesProvider {
                SkeletonAnimationProvider(content = content)
            }
        }
    }
}
