package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlayerClearDialogueTest {
    @Test
    fun `clear dialogue defaults off and night mode untouched`() {
        val settings = PlayerSettingsUiState()
        assertEquals(ClearDialogueMode.OFF, settings.clearDialogueMode)
        assertEquals(NightMode.OFF, settings.nightMode)
        assertEquals(MpvShaderPresetOff, settings.androidMpvShaderPreset)
    }

    @Test
    fun `setting value round trips and unknown falls back off`() {
        assertEquals(ClearDialogueMode.LIGHT, ClearDialogueMode.fromSettingValue("light"))
        assertEquals(ClearDialogueMode.STRONG, ClearDialogueMode.fromSettingValue("strong"))
        assertEquals(ClearDialogueMode.OFF, ClearDialogueMode.fromSettingValue(null))
        assertEquals(ClearDialogueMode.OFF, ClearDialogueMode.fromSettingValue("turbo"))
    }

    @Test
    fun `mpv filter carries label presence and limiter`() {
        val light = PlayerClearDialogue.mpvFilter(ClearDialogueMode.LIGHT)
        assertTrue(light.startsWith("@nuvio_clear_dialogue:lavfi=["))
        assertTrue("equalizer=f=3200" in light && "g=3" in light)
        assertTrue("alimiter" in light)
        val strong = PlayerClearDialogue.mpvFilter(ClearDialogueMode.STRONG)
        assertTrue("g=6" in strong && "g=-3.5" in strong)
    }

    @Test
    fun `new shader presets sit after existing values`() {
        // Valores antigos não podem mudar: preset salvo de quem já usa
        // sharpen/deband/upscale continua significando a mesma coisa.
        assertEquals(0, MpvShaderPresetOff)
        assertEquals(1, MpvShaderPresetSharpen)
        assertEquals(2, MpvShaderPresetDeband)
        assertEquals(3, MpvShaderPresetUpscale)
        assertEquals(4, MpvShaderPresetSharpenDeband)
        assertEquals(5, MpvShaderPresetFsr)
        assertEquals(6, MpvShaderPresetVibrance)
    }
}
