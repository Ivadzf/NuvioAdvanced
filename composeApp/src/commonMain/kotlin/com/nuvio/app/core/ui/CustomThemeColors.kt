package com.nuvio.app.core.ui

data class CustomThemeColors(
    val first: Int = 0xB75AFF,
    val second: Int = 0xEC70A9,
    val third: Int = 0xFFB37A,
) {
    init {
        require(listOf(first, second, third).all { it in 0..0xFFFFFF })
    }

    val colors: List<Int> get() = listOf(first, second, third)
    val isSolid: Boolean get() = first == second && second == third

    fun withColor(index: Int, color: Int): CustomThemeColors = when (index) {
        0 -> copy(first = color)
        1 -> copy(second = color)
        2 -> copy(third = color)
        else -> this
    }

    fun encode(): String = colors.joinToString(",", transform = ::formatHexColor)

    companion object {
        val Default = CustomThemeColors()

        fun solid(color: Int): CustomThemeColors = CustomThemeColors(color, color, color)

        fun decode(value: String?): CustomThemeColors {
            val colors = value?.split(",")?.map { parseHexColor(it) ?: return Default }
                ?: return Default
            return if (colors.size == 3) CustomThemeColors(colors[0], colors[1], colors[2]) else Default
        }
    }
}

fun parseHexColor(value: String): Int? {
    val hex = value.trim().removePrefix("#")
    if (hex.length != 6 || hex.any { it !in '0'..'9' && it.uppercaseChar() !in 'A'..'F' }) return null
    return hex.toIntOrNull(16)
}

fun formatHexColor(color: Int): String = "#" + color.toString(16).padStart(6, '0').uppercase()

/**
 * Cores do tema Personalizado por papel (prints do AOTV): destaque, destaque
 * secundario, fundo, fundo elevado, cartoes, texto principal e secundario.
 * So valem quando o tema Personalizado esta selecionado. Persistido por perfil
 * como hex separados por virgula, na ordem dos campos.
 */
data class CustomThemePaletteColors(
    val accent: Int = 0x00C2B8,
    val accentSecondary: Int = 0x9E1B1B,
    val background: Int = 0x0D0D0D,
    val backgroundElevated: Int = 0x191919,
    val card: Int = 0x222222,
    val textPrimary: Int = 0xF5F7F8,
    val textSecondary: Int = 0xB8BEC5,
) {
    init {
        require(colors.all { it in 0..0xFFFFFF })
    }

    val colors: List<Int>
        get() = listOf(
            accent, accentSecondary, background, backgroundElevated, card, textPrimary, textSecondary,
        )

    fun withColor(index: Int, color: Int): CustomThemePaletteColors = when (index) {
        0 -> copy(accent = color)
        1 -> copy(accentSecondary = color)
        2 -> copy(background = color)
        3 -> copy(backgroundElevated = color)
        4 -> copy(card = color)
        5 -> copy(textPrimary = color)
        6 -> copy(textSecondary = color)
        else -> this
    }

    fun encode(): String = colors.joinToString(",", transform = ::formatHexColor)

    companion object {
        val Default = CustomThemePaletteColors()

        /** Semente p/ quem ja tinha cor personalizada (gradiente/solida antiga). */
        fun fromLegacy(colors: CustomThemeColors): CustomThemePaletteColors =
            Default.copy(accent = colors.second, accentSecondary = colors.third)

        fun decode(value: String?): CustomThemePaletteColors? {
            val colors = value?.split(",")?.map { parseHexColor(it) ?: return null }
                ?: return null
            if (colors.size != 7) return null
            return CustomThemePaletteColors(
                accent = colors[0],
                accentSecondary = colors[1],
                background = colors[2],
                backgroundElevated = colors[3],
                card = colors[4],
                textPrimary = colors[5],
                textSecondary = colors[6],
            )
        }
    }
}
