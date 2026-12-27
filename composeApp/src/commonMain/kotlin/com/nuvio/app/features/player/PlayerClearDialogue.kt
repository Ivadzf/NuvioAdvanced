package com.nuvio.app.features.player

/**
 * Clear dialogue (Lote 2): EQ de presença p/ inteligibilidade da fala —
 * realça a faixa de presença (2–4 kHz, onde mora a consoante) e corta o
 * grave embolado (~200 Hz) que mascara a voz. Diferente do Night Mode,
 * que comprime a dinâmica: aqui a dinâmica fica, só o timbre muda.
 * Desligado por padrão; vale por perfil (storage profile-scoped).
 */
internal object PlayerClearDialogue {
    const val MPV_FILTER_LABEL = "@nuvio_clear_dialogue"

    fun mpvFilter(level: ClearDialogueMode): String {
        val presenceGain = when (level) {
            ClearDialogueMode.OFF -> "0"
            ClearDialogueMode.LIGHT -> "3"
            ClearDialogueMode.STRONG -> "6"
        }
        val mudGain = when (level) {
            ClearDialogueMode.OFF -> "0"
            ClearDialogueMode.LIGHT -> "-2"
            ClearDialogueMode.STRONG -> "-3.5"
        }
        return "$MPV_FILTER_LABEL:lavfi=[" +
            "equalizer=f=220:width_type=o:width=0.8:g=$mudGain," +
            "equalizer=f=3200:width_type=o:width=0.9:g=$presenceGain," +
            "alimiter=limit=0.94:attack=1:release=150:level=0" +
            "]"
    }
}
