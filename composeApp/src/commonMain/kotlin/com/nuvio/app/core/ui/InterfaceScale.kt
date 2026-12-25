package com.nuvio.app.core.ui

import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.settings_appearance_scale_default
import nuvio.composeapp.generated.resources.settings_appearance_scale_large
import nuvio.composeapp.generated.resources.settings_appearance_scale_small
import org.jetbrains.compose.resources.StringResource

/**
 * Escala da interface (Pequeno/Padrao/Grande). Aplicada na raiz via
 * LocalDensity: o fator multiplica a densidade, entao dp e sp escalam juntos
 * (controles do player, botoes, barra de progresso, paineis, listas e textos).
 */
enum class InterfaceScale(val factor: Float, val key: String) {
    SMALL(0.85f, "small"),
    DEFAULT(1f, "default"),
    LARGE(1.15f, "large"),
    ;

    companion object {
        fun fromKey(key: String?): InterfaceScale =
            entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}

val InterfaceScale.labelRes: StringResource
    get() = when (this) {
        InterfaceScale.SMALL -> Res.string.settings_appearance_scale_small
        InterfaceScale.DEFAULT -> Res.string.settings_appearance_scale_default
        InterfaceScale.LARGE -> Res.string.settings_appearance_scale_large
    }
