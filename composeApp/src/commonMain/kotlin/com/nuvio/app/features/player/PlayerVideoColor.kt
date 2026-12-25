package com.nuvio.app.features.player

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Cor do vídeo (personalização frente 2): ajuste que vale só para o vídeo,
 * nunca para a interface. Os valores são os mesmos nos dois motores:
 *
 * - libmpv: propriedades nativas `brightness`/`contrast`/`saturation`/`hue`
 *   (faixa -100..100 do mpv) e, para a correção de daltonismo, um user
 *   shader GLSL gerado com a matriz de daltonização (ver [daltonizeMatrix]).
 * - ExoPlayer: um efeito Media3 `RgbMatrix` com a matriz 4x4 completa de
 *   [videoColorMatrix] (brilho/contraste/saturação/matiz/daltonismo numa
 *   matriz só), lida a cada frame — mexer no slider vale na hora.
 *
 * Persistido por perfil como uma string só ([encode]/[decodeVideoColor]),
 * no mesmo molde das outras preferências do player.
 */
data class VideoColorSettings(
    /** -0.5..0.5, 0 = sem ajuste. */
    val brightness: Float = 0f,
    /** 0..2, 1 = sem ajuste. */
    val contrast: Float = 1f,
    /** 0..2, 1 = sem ajuste, 0 = preto e branco. */
    val saturation: Float = 1f,
    /** -180..180 graus, 0 = sem ajuste. */
    val hueDegrees: Float = 0f,
    val preset: VideoColorPreset = VideoColorPreset.Default,
    val colorBlindMode: VideoColorBlindMode = VideoColorBlindMode.Off,
) {
    val isDefault: Boolean
        get() = this == Default

    /** True quando algum ajuste muda o vídeo (predefinição sozinha não muda). */
    val hasAdjustment: Boolean
        get() = abs(brightness) > EPSILON ||
            abs(contrast - 1f) > EPSILON ||
            abs(saturation - 1f) > EPSILON ||
            abs(hueDegrees) > EPSILON ||
            colorBlindMode != VideoColorBlindMode.Off

    fun normalized(): VideoColorSettings = copy(
        brightness = brightness.coerceIn(BRIGHTNESS_RANGE.start, BRIGHTNESS_RANGE.endInclusive),
        contrast = contrast.coerceIn(CONTRAST_RANGE.start, CONTRAST_RANGE.endInclusive),
        saturation = saturation.coerceIn(SATURATION_RANGE.start, SATURATION_RANGE.endInclusive),
        hueDegrees = hueDegrees.coerceIn(HUE_RANGE.start, HUE_RANGE.endInclusive),
    )

    /** Mexer num slider sai da predefinição (vira Personalizado), daltonismo fica. */
    fun withSlider(
        brightness: Float = this.brightness,
        contrast: Float = this.contrast,
        saturation: Float = this.saturation,
        hueDegrees: Float = this.hueDegrees,
    ): VideoColorSettings = copy(
        brightness = brightness,
        contrast = contrast,
        saturation = saturation,
        hueDegrees = hueDegrees,
        preset = VideoColorPreset.Custom,
    ).normalized()

    fun withPreset(preset: VideoColorPreset): VideoColorSettings {
        val values = preset.values ?: return copy(preset = VideoColorPreset.Custom)
        return copy(
            brightness = values.brightness,
            contrast = values.contrast,
            saturation = values.saturation,
            hueDegrees = values.hueDegrees,
            preset = preset,
        )
    }

    fun encode(): String = listOf(
        "v1",
        brightness.toString(),
        contrast.toString(),
        saturation.toString(),
        hueDegrees.toString(),
        preset.storageId,
        colorBlindMode.storageId,
    ).joinToString(";")

    companion object {
        val Default = VideoColorSettings()
        val BRIGHTNESS_RANGE = -0.5f..0.5f
        val CONTRAST_RANGE = 0f..2f
        val SATURATION_RANGE = 0f..2f
        val HUE_RANGE = -180f..180f
        private const val EPSILON = 0.0001f
    }
}

/**
 * Valores crus de uma predefinição, sem preset/daltonismo.
 *
 * NÃO trocar por [VideoColorSettings]: o padrão de `preset` em
 * [VideoColorSettings] é [VideoColorPreset.Default], então construir um
 * VideoColorSettings dentro das entradas deste enum fecha um ciclo de
 * inicialização estática — a entrada Default ainda é null quando o
 * construtor lê o padrão, e o check de não-nulo do Kotlin derruba a
 * classe inteira com NPE (crash ao entrar no perfil, 1.0.1 10001–10003:
 * ExceptionInInitializerError via PlayerSettingsRepository).
 */
data class VideoColorPresetValues(
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val hueDegrees: Float = 0f,
)

enum class VideoColorPreset(val storageId: String, val values: VideoColorPresetValues?) {
    Default("default", VideoColorPresetValues()),
    Vivid(
        "vivid",
        VideoColorPresetValues(brightness = 0.02f, contrast = 1.15f, saturation = 1.35f),
    ),
    Cinema(
        "cinema",
        VideoColorPresetValues(brightness = -0.08f, contrast = 1.05f, saturation = 0.82f),
    ),
    BlackAndWhite(
        "bw",
        VideoColorPresetValues(saturation = 0f),
    ),
    /** Só aparece como estado depois de mexer num slider; não é selecionável. */
    Custom("custom", null),
    ;

    companion object {
        fun fromStorageId(value: String?): VideoColorPreset =
            entries.firstOrNull { it.storageId == value } ?: Default
    }
}

enum class VideoColorBlindMode(val storageId: String) {
    Off("off"),
    Deuteranomalia("deuteranomalia"),
    Protanomalia("protanomalia"),
    Tritanomalia("tritanomalia"),
    ;

    companion object {
        fun fromStorageId(value: String?): VideoColorBlindMode =
            entries.firstOrNull { it.storageId == value } ?: Off
    }
}

fun decodeVideoColor(value: String?): VideoColorSettings {
    if (value.isNullOrBlank()) return VideoColorSettings.Default
    val parts = value.split(';')
    if (parts.size < 7 || parts[0] != "v1") return VideoColorSettings.Default
    return VideoColorSettings(
        brightness = parts[1].toFloatOrNull() ?: 0f,
        contrast = parts[2].toFloatOrNull() ?: 1f,
        saturation = parts[3].toFloatOrNull() ?: 1f,
        hueDegrees = parts[4].toFloatOrNull() ?: 0f,
        preset = VideoColorPreset.fromStorageId(parts[5]),
        colorBlindMode = VideoColorBlindMode.fromStorageId(parts[6]),
    ).normalized()
}

/**
 * Propriedades do mpv (faixa -100..100, 0 = sem ajuste): brilho soma
 * valor/100, contraste/saturação multiplicam por 1 + valor/100 (logo
 * saturação -100 é preto e branco de verdade) e matiz 100 = 180°.
 */
data class MpvVideoColorProperties(
    val brightness: Int,
    val contrast: Int,
    val saturation: Int,
    val hue: Int,
)

fun VideoColorSettings.toMpvProperties(): MpvVideoColorProperties {
    val settings = normalized()
    return MpvVideoColorProperties(
        brightness = (settings.brightness * 100f).roundToInt().coerceIn(-100, 100),
        contrast = ((settings.contrast - 1f) * 100f).roundToInt().coerceIn(-100, 100),
        saturation = ((settings.saturation - 1f) * 100f).roundToInt().coerceIn(-100, 100),
        hue = (settings.hueDegrees * 100f / 180f).roundToInt().coerceIn(-100, 100),
    )
}

/**
 * Matriz 4x4 (linha a linha, última coluna = deslocamento) com o ajuste
 * inteiro, na ordem: brilho/contraste, saturação, matiz e por último a
 * daltonização, que corrige as cores já ajustadas. Cinza fica cinza em
 * qualquer modo de daltonismo (as linhas da matriz somam 1).
 */
fun VideoColorSettings.videoColorMatrix(): FloatArray {
    val settings = normalized()
    var matrix = brightnessContrastMatrix(settings.brightness, settings.contrast)
    matrix = multiplyMatrices(saturationMatrix(settings.saturation), matrix)
    matrix = multiplyMatrices(hueMatrix(settings.hueDegrees), matrix)
    if (settings.colorBlindMode != VideoColorBlindMode.Off) {
        matrix = multiplyMatrices(daltonizeMatrix(settings.colorBlindMode), matrix)
    }
    return matrix
}

/**
 * A mesma matriz de [videoColorMatrix] transposta para column-major, o
 * layout que o `RgbMatrix` do Media3 espera (mat4 do OpenGL, sem
 * transposição na subida). Entregar a matriz linha a linha fazia o shader
 * ler a transposta: o deslocamento de brilho/contraste caía na linha do
 * alpha e os canais se misturavam errado (tela preta/escura no ExoPlayer).
 * Aqui o deslocamento fica na última coluna (índices 12, 13, 14) e o
 * alpha passa intacto (índices 3, 7, 11 = 0 e 15 = 1).
 */
fun VideoColorSettings.videoColorMatrixColumnMajor(): FloatArray {
    val rowMajor = videoColorMatrix()
    return FloatArray(16) { index ->
        val row = index % 4
        val column = index / 4
        rowMajor[row * 4 + column]
    }
}

private fun brightnessContrastMatrix(brightness: Float, contrast: Float): FloatArray {
    val offset = 0.5f - 0.5f * contrast + brightness
    return floatArrayOf(
        contrast, 0f, 0f, offset,
        0f, contrast, 0f, offset,
        0f, 0f, contrast, offset,
        0f, 0f, 0f, 1f,
    )
}

private fun saturationMatrix(saturation: Float): FloatArray {
    // Pesos de luminância Rec. 709.
    val r = 0.2126f
    val g = 0.7152f
    val b = 0.0722f
    val s = saturation
    return floatArrayOf(
        r + s * (1f - r), g - s * g, b - s * b, 0f,
        r - s * r, g + s * (1f - g), b - s * b, 0f,
        r - s * r, g - s * g, b + s * (1f - b), 0f,
        0f, 0f, 0f, 1f,
    )
}

private fun hueMatrix(hueDegrees: Float): FloatArray {
    // Matriz de rotação de matiz do feColorMatrix (SVG), pesos 0.213/0.715/0.072.
    val radians = hueDegrees * PI / 180f
    val c = cos(radians)
    val s = sin(radians)
    return floatArrayOf(
        0.213f + c * 0.787f - s * 0.213f,
        0.715f - c * 0.715f - s * 0.715f,
        0.072f - c * 0.072f + s * 0.928f,
        0f,
        0.213f - c * 0.213f + s * 0.143f,
        0.715f + c * 0.285f + s * 0.140f,
        0.072f - c * 0.072f - s * 0.283f,
        0f,
        0.213f - c * 0.213f - s * 0.787f,
        0.715f - c * 0.715f + s * 0.715f,
        0.072f + c * 0.928f + s * 0.072f,
        0f,
        0f, 0f, 0f, 1f,
    )
}

private const val PI = 3.141592653589793f

/**
 * Daltonização de verdade (não simulação): simula como a cor é confundida
 * (matrizes de Vienot, Brettel & Mollon 1999), pega o erro entre o original
 * e o simulado e redistribui esse erro para os canais que a pessoa distingue
 * (o algoritmo clássico de daltonização). Como tudo é linear, o resultado é
 * uma matriz só: `I + E·(I − S)`, com S = simulação e E = redistribuição.
 */
fun daltonizeMatrix(mode: VideoColorBlindMode): FloatArray {
    val simulation = when (mode) {
        VideoColorBlindMode.Off -> return identityMatrix()
        VideoColorBlindMode.Deuteranomalia -> floatArrayOf(
            0.625f, 0.375f, 0f,
            0.7f, 0.3f, 0f,
            0f, 0.3f, 0.7f,
        )
        VideoColorBlindMode.Protanomalia -> floatArrayOf(
            0.567f, 0.433f, 0f,
            0.558f, 0.442f, 0f,
            0f, 0.242f, 0.758f,
        )
        VideoColorBlindMode.Tritanomalia -> floatArrayOf(
            0.95f, 0.05f, 0f,
            0f, 0.433f, 0.567f,
            0f, 0.475f, 0.525f,
        )
    }
    // Verde-vermelho: o erro vai para verde e azul. Azul-amarelo: para
    // vermelho e verde.
    val redistribute = if (mode == VideoColorBlindMode.Tritanomalia) {
        floatArrayOf(
            1f, 0f, 0.7f,
            0f, 1f, 0.7f,
            0f, 0f, 0f,
        )
    } else {
        floatArrayOf(
            0f, 0f, 0f,
            0.7f, 1f, 0f,
            0.7f, 0f, 1f,
        )
    }
    val error = FloatArray(9) { index ->
        val identity = if (index % 4 == 0) 1f else 0f
        identity - simulation[index]
    }
    val correction = multiply3x3(redistribute, error)
    return floatArrayOf(
        1f + correction[0], correction[1], correction[2], 0f,
        correction[3], 1f + correction[4], correction[5], 0f,
        correction[6], correction[7], 1f + correction[8], 0f,
        0f, 0f, 0f, 1f,
    )
}

private fun identityMatrix(): FloatArray = floatArrayOf(
    1f, 0f, 0f, 0f,
    0f, 1f, 0f, 0f,
    0f, 0f, 1f, 0f,
    0f, 0f, 0f, 1f,
)

private fun multiply3x3(a: FloatArray, b: FloatArray): FloatArray {
    val result = FloatArray(9)
    for (row in 0..2) {
        for (column in 0..2) {
            var sum = 0f
            for (k in 0..2) {
                sum += a[row * 3 + k] * b[k * 3 + column]
            }
            result[row * 3 + column] = sum
        }
    }
    return result
}

private fun multiplyMatrices(a: FloatArray, b: FloatArray): FloatArray {
    val result = FloatArray(16)
    for (row in 0..3) {
        for (column in 0..3) {
            var sum = 0f
            for (k in 0..3) {
                sum += a[row * 4 + k] * b[k * 4 + column]
            }
            result[row * 4 + column] = sum
        }
    }
    return result
}
