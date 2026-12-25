package com.nuvio.app.features.player

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlayerVideoColorTest {

    @Test
    fun defaultHasNoAdjustmentAndIdentityMatrix() {
        val settings = VideoColorSettings.Default
        assertFalse(settings.hasAdjustment)
        assertTrue(settings.isDefault)
        val matrix = settings.videoColorMatrix()
        val identity = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        identity.forEachIndexed { index, expected ->
            assertEquals(expected, matrix[index], 0.0001f, "index $index")
        }
        assertEquals(MpvVideoColorProperties(0, 0, 0, 0), settings.toMpvProperties())
    }

    @Test
    fun presetEnumAndSettingsInitializeWithoutCycle() {
        // Regressão do crash ao entrar no perfil (1.0.1 10001–10003): as
        // entradas do enum construíam VideoColorSettings, cujo padrão de
        // preset lê VideoColorPreset.Default ainda null na inicialização
        // estática. Tocar nas duas classes tem que ser seguro em qualquer
        // ordem; os valores da predefinição são crus, sem settings dentro.
        assertEquals(VideoColorPreset.Default, VideoColorSettings.Default.preset)
        assertEquals(VideoColorPresetValues(), VideoColorPreset.Default.values)
        assertEquals(0f, VideoColorPreset.BlackAndWhite.values?.saturation)
        assertEquals(null, VideoColorPreset.Custom.values)
    }

    @Test
    fun presetsApplyValuesAndSliderLeavesPreset() {
        val vivid = VideoColorSettings.Default.withPreset(VideoColorPreset.Vivid)
        assertEquals(VideoColorPreset.Vivid, vivid.preset)
        assertTrue(vivid.saturation > 1f)
        assertTrue(vivid.contrast > 1f)
        assertTrue(vivid.hasAdjustment)

        val cinema = VideoColorSettings.Default.withPreset(VideoColorPreset.Cinema)
        assertTrue(cinema.brightness < 0f)
        assertTrue(cinema.saturation < 1f)

        val bw = VideoColorSettings.Default.withPreset(VideoColorPreset.BlackAndWhite)
        assertEquals(0f, bw.saturation)
        // Saturação 0 no mpv é -100: preto e branco de verdade.
        assertEquals(-100, bw.toMpvProperties().saturation)

        val custom = vivid.withSlider(brightness = 0.1f)
        assertEquals(VideoColorPreset.Custom, custom.preset)
        assertEquals(vivid.saturation, custom.saturation)

        val backToDefault = vivid.withPreset(VideoColorPreset.Default)
        assertFalse(backToDefault.hasAdjustment)
    }

    @Test
    fun encodeDecodeRoundTripsAndRejectsGarbage() {
        val settings = VideoColorSettings(
            brightness = -0.12f,
            contrast = 1.25f,
            saturation = 0.5f,
            hueDegrees = 45f,
            preset = VideoColorPreset.Custom,
            colorBlindMode = VideoColorBlindMode.Deuteranomalia,
        )
        assertEquals(settings, decodeVideoColor(settings.encode()))
        assertEquals(VideoColorSettings.Default, decodeVideoColor(null))
        assertEquals(VideoColorSettings.Default, decodeVideoColor("lixo"))
        assertEquals(VideoColorSettings.Default, decodeVideoColor("v2;0;1;1;0;default;off"))
    }

    @Test
    fun valuesAreClampedToSliderRanges() {
        val settings = VideoColorSettings(
            brightness = 5f,
            contrast = -1f,
            saturation = 9f,
            hueDegrees = 720f,
        ).normalized()
        assertEquals(0.5f, settings.brightness)
        assertEquals(0f, settings.contrast)
        assertEquals(2f, settings.saturation)
        assertEquals(180f, settings.hueDegrees)
        assertEquals(MpvVideoColorProperties(50, -100, 100, 100), settings.toMpvProperties())
    }

    @Test
    fun mpvPropertiesMatchSliderMeaning() {
        val settings = VideoColorSettings(
            brightness = -0.25f,
            contrast = 1.5f,
            saturation = 0.5f,
            hueDegrees = -90f,
        )
        assertEquals(MpvVideoColorProperties(-25, 50, -50, -50), settings.toMpvProperties())
    }

    @Test
    fun blackAndWhiteMatrixRemovesColorButKeepsGray() {
        val matrix = VideoColorSettings(saturation = 0f).videoColorMatrix()
        // Vermelho puro vira o cinza da luminância dele, igual nos 3 canais.
        val red = applyMatrix(matrix, 1f, 0f, 0f)
        assertEquals(red[0], red[1], 0.0001f)
        assertEquals(red[1], red[2], 0.0001f)
        assertEquals(0.2126f, red[0], 0.0001f)
        val gray = applyMatrix(matrix, 0.4f, 0.4f, 0.4f)
        assertEquals(0.4f, gray[0], 0.0001f)
    }

    @Test
    fun daltonizeKeepsGrayAndSeparatesConfusedColors() {
        for (mode in VideoColorBlindMode.entries) {
            if (mode == VideoColorBlindMode.Off) continue
            val matrix = daltonizeMatrix(mode)
            val gray = applyMatrix(matrix, 0.5f, 0.5f, 0.5f)
            gray.forEach { assertEquals(0.5f, it, 0.0001f, "$mode gray") }
            val white = applyMatrix(matrix, 1f, 1f, 1f)
            white.forEach { assertEquals(1f, it, 0.0001f, "$mode white") }
        }

        // Deuteranomalia: vermelho e verde puros ganham diferença no azul,
        // que é o canal que a pessoa distingue.
        val deutan = daltonizeMatrix(VideoColorBlindMode.Deuteranomalia)
        val red = applyMatrix(deutan, 1f, 0f, 0f)
        val green = applyMatrix(deutan, 0f, 1f, 0f)
        assertTrue(abs(red[2] - green[2]) > 0.5f, "red=$red green=$green")

        // Tritanomalia: azul e amarelo ganham diferença no vermelho.
        val tritan = daltonizeMatrix(VideoColorBlindMode.Tritanomalia)
        val blue = applyMatrix(tritan, 0f, 0f, 1f)
        val yellow = applyMatrix(tritan, 1f, 1f, 0f)
        assertTrue(abs(blue[0] - yellow[0]) > 0.3f, "blue=$blue yellow=$yellow")
    }

    @Test
    fun hueRotationBy180InvertsHue() {
        val matrix = VideoColorSettings(hueDegrees = 180f).videoColorMatrix()
        val red = applyMatrix(matrix, 1f, 0f, 0f)
        // Vermelho rodado 180° cai no ciano: verde e azul sobem.
        assertTrue(red[1] > 0.4f && red[2] > 0.4f && red[0] < 0f, "red=$red")
        val gray = applyMatrix(matrix, 0.5f, 0.5f, 0.5f)
        gray.forEach { assertEquals(0.5f, it, 0.001f) }
    }

    @Test
    fun columnMajorMatrixKeepsOffsetOutOfAlpha() {
        // O RgbMatrix do Media3 lê column-major sem transpor: o
        // deslocamento tem que estar na última coluna (12, 13, 14) e a
        // linha do alpha intacta, senão o shader aplica a transposta.
        val settings = VideoColorSettings(brightness = 0.1f, contrast = 1.2f, saturation = 0f)
        val rowMajor = settings.videoColorMatrix()
        val columnMajor = settings.videoColorMatrixColumnMajor()
        for (row in 0..3) {
            for (column in 0..3) {
                assertEquals(
                    rowMajor[row * 4 + column],
                    columnMajor[column * 4 + row],
                    0.0001f,
                    "row=$row column=$column",
                )
            }
        }
        assertEquals(0f, columnMajor[3], 0.0001f)
        assertEquals(0f, columnMajor[7], 0.0001f)
        assertEquals(0f, columnMajor[11], 0.0001f)
        assertEquals(1f, columnMajor[15], 0.0001f)
        // Deslocamento de brilho/contraste presente na última coluna.
        assertTrue(abs(columnMajor[12]) > 0.001f, "offset=${columnMajor[12]}")
        assertEquals(columnMajor[12], columnMajor[13], 0.0001f)
        assertEquals(columnMajor[12], columnMajor[14], 0.0001f)
    }

    @Test
    fun valueFormattingMatchesThePanel() {
        assertEquals("0,00", formatVideoColorValue(0f))
        assertEquals("1,00", formatVideoColorValue(1f))
        assertEquals("-0,08", formatVideoColorValue(-0.08f))
        assertEquals("1,35", formatVideoColorValue(1.35f))
        assertEquals("2,00", formatVideoColorValue(2f))
    }

    private fun applyMatrix(matrix: FloatArray, r: Float, g: Float, b: Float): List<Float> =
        (0..2).map { row ->
            matrix[row * 4] * r + matrix[row * 4 + 1] * g + matrix[row * 4 + 2] * b + matrix[row * 4 + 3]
        }
}
