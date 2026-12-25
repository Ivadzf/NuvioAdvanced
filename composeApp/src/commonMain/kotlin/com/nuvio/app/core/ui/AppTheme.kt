package com.nuvio.app.core.ui

import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.theme_amber
import nuvio.composeapp.generated.resources.theme_amoled_pure
import nuvio.composeapp.generated.resources.theme_crimson
import nuvio.composeapp.generated.resources.theme_cyberpunk
import nuvio.composeapp.generated.resources.theme_default
import nuvio.composeapp.generated.resources.theme_emerald
import nuvio.composeapp.generated.resources.theme_glass
import nuvio.composeapp.generated.resources.theme_netflixy
import nuvio.composeapp.generated.resources.theme_ocean
import nuvio.composeapp.generated.resources.theme_primefly
import nuvio.composeapp.generated.resources.theme_rose
import nuvio.composeapp.generated.resources.theme_violet
import nuvio.composeapp.generated.resources.theme_white
import nuvio.composeapp.generated.resources.theme_white_light
import nuvio.composeapp.generated.resources.theme_gold
import nuvio.composeapp.generated.resources.theme_jade
import nuvio.composeapp.generated.resources.theme_rose_gold
import nuvio.composeapp.generated.resources.theme_arctic_blue
import nuvio.composeapp.generated.resources.theme_graphite
import nuvio.composeapp.generated.resources.theme_custom
import org.jetbrains.compose.resources.StringResource

enum class AppTheme {
    GOLD,
    JADE,
    ROSE_GOLD,
    ARCTIC_BLUE,
    GRAPHITE,
    CUSTOM,
    CRIMSON,
    OCEAN,
    VIOLET,
    EMERALD,
    AMBER,
    ROSE,
    WHITE,
    // Temas do lote de personalizacao (Frente 1), na ordem dos prints do AOTV.
    // WHITE continua sendo o acento branco sobre fundo escuro (padrao historico);
    // o tema claro e WHITE_LIGHT ("Branco").
    DEFAULT,
    NETFLIXY,
    CYBERPUNK,
    PRIMEFLY,
    AMOLED_PURE,
    WHITE_LIGHT,
    GLASS,
}

val AppTheme.labelRes: StringResource
    get() = when (this) {
        AppTheme.GOLD -> Res.string.theme_gold
        AppTheme.JADE -> Res.string.theme_jade
        AppTheme.ROSE_GOLD -> Res.string.theme_rose_gold
        AppTheme.ARCTIC_BLUE -> Res.string.theme_arctic_blue
        AppTheme.GRAPHITE -> Res.string.theme_graphite
        AppTheme.CUSTOM -> Res.string.theme_custom
        AppTheme.CRIMSON -> Res.string.theme_crimson
        AppTheme.OCEAN -> Res.string.theme_ocean
        AppTheme.VIOLET -> Res.string.theme_violet
        AppTheme.EMERALD -> Res.string.theme_emerald
        AppTheme.AMBER -> Res.string.theme_amber
        AppTheme.ROSE -> Res.string.theme_rose
        AppTheme.WHITE -> Res.string.theme_white
        AppTheme.DEFAULT -> Res.string.theme_default
        AppTheme.NETFLIXY -> Res.string.theme_netflixy
        AppTheme.CYBERPUNK -> Res.string.theme_cyberpunk
        AppTheme.PRIMEFLY -> Res.string.theme_primefly
        AppTheme.AMOLED_PURE -> Res.string.theme_amoled_pure
        AppTheme.WHITE_LIGHT -> Res.string.theme_white_light
        AppTheme.GLASS -> Res.string.theme_glass
    }
