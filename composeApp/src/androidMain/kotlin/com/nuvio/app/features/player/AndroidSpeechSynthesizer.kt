package com.nuvio.app.features.player

import android.content.Context
import com.nuvio.app.features.party.voice.SpeechSynthesizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Adaptador mínimo do TTS atual do Android atrás de [SpeechSynthesizer]
 * (motor de reserva/padrão da narração). O caminho atual do player
 * continua usando [SubtitleTtsSpeaker] direto, sem risco para a
 * narração que já funciona; quando o motor próprio entrar, a escolha
 * do usuário troca a implementação atrás desta interface, com este
 * adaptador de fallback. A taxa vem das configurações da narração
 * (o parâmetro [rate] é aceito para a interface e aplicado pelo motor
 * próprio futuro).
 */
internal class AndroidSpeechSynthesizer(
    context: Context,
    private val onSpeakingChanged: (Boolean) -> Unit = {},
) : SpeechSynthesizer {

    private val _speaking = MutableStateFlow(false)
    override val speaking: StateFlow<Boolean> = _speaking.asStateFlow()

    private val _available = MutableStateFlow(true)
    override val available: StateFlow<Boolean> = _available.asStateFlow()

    private val speaker = SubtitleTtsSpeaker(context) { isSpeaking ->
        _speaking.value = isSpeaking
        _available.value = SubtitleTtsRepository.failure.value == null
        onSpeakingChanged(isSpeaking)
    }

    override fun speak(text: String, languageTag: String?, rate: Float) {
        speaker.speakCue(text, languageTag)
        _available.value = SubtitleTtsRepository.failure.value == null
    }

    override fun stop() {
        speaker.stop()
        _speaking.value = false
    }

    override fun release() {
        speaker.release()
        _speaking.value = false
    }
}
