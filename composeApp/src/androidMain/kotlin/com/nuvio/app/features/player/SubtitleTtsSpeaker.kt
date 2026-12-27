package com.nuvio.app.features.player

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.nuvio.app.core.logging.InAppLogger
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Narra o texto da legenda ativa com o TTS do Android (voz e idioma
 * do aparelho, sem baixar modelo nem serviço externo). Cada fala nova
 * interrompe a anterior; [stop] cala na hora (pausa, seek, troca de
 * faixa). [onSpeakingChanged] avisa o motor pra abaixar o volume do
 * vídeo enquanto a voz fala.
 */
internal class SubtitleTtsSpeaker(
    context: Context,
    private val onSpeakingChanged: (Boolean) -> Unit,
) {
    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    private var ready = false
    private var failed = false
    private var lastFailureAtMs = 0L
    private var pending: PendingUtterance? = null
    private var lastSpokenText: String? = null
    private var lastLanguageTag: String? = null
    private val utteranceCounter = AtomicLong(0L)

    @Volatile
    var isSpeaking: Boolean = false
        private set

    private data class PendingUtterance(
        val text: String,
        val languageTag: String?,
        val speechRate: Float,
    )

    /**
     * Fala [rawText] se a narração estiver ligada. [languageTag] é o
     * idioma da legenda (código da faixa ou dica do painel); sem ele,
     * a voz fica no idioma padrão do aparelho.
     */
    fun speakCue(rawText: String, languageTag: String?) {
        val settings = SubtitleTtsRepository.current()
        if (!settings.enabled) {
            stop()
            return
        }
        val text = cleanSubtitleTtsText(rawText)
        if (text.isEmpty()) return
        if (text == lastSpokenText) return
        lastSpokenText = text
        val utterance = PendingUtterance(text, languageTag, settings.speechRate)
        if (ready) {
            speakNow(utterance)
        } else if (!failed || retryDue()) {
            // Falha de inicialização não é sentença: depois da espera o
            // motor tenta de novo (usuário pode ter ligado o TTS do
            // aparelho no meio). Enquanto isso o painel mostra o motivo.
            failed = false
            pending = utterance
            ensureInitialized()
        }
    }

    /** Cala a fala atual e esquece a última legenda (pausa/seek/troca). */
    fun stop() {
        pending = null
        lastSpokenText = null
        if (ready) {
            tts?.stop()
        }
        setSpeaking(false)
    }

    fun release() {
        stop()
        tts?.shutdown()
        tts = null
        ready = false
        failed = false
    }

    private fun retryDue(): Boolean =
        System.currentTimeMillis() - lastFailureAtMs >= RETRY_AFTER_FAILURE_MS

    private fun ensureInitialized() {
        if (tts != null) return
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ready = true
                failed = false
                SubtitleTtsRepository.clearFailure()
                tts?.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = setSpeaking(true)

                    override fun onDone(utteranceId: String?) = setSpeaking(false)

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        onUtteranceError(utteranceId, TextToSpeech.ERROR)
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        onUtteranceError(utteranceId, errorCode)
                    }

                    override fun onStop(utteranceId: String?, interrupted: Boolean) =
                        setSpeaking(false)
                })
                pending?.let { utterance ->
                    pending = null
                    speakNow(utterance)
                }
            } else {
                // Sem <queries> TTS_SERVICE no manifest o Android 11+
                // esconde o motor e cai aqui; também cai sem TTS
                // instalado. O painel avisa — nunca silêncio sem motivo.
                failed = true
                lastFailureAtMs = System.currentTimeMillis()
                pending = null
                lastSpokenText = null
                tts?.shutdown()
                tts = null
                SubtitleTtsRepository.reportFailure(
                    SubtitleTtsFailure.ENGINE_UNAVAILABLE,
                )
                InAppLogger.warn("SubtitleTts/Android", "TTS init failed status=$status")
            }
        }
    }

    private fun speakNow(utterance: PendingUtterance) {
        val engine = tts ?: return
        applyLanguage(engine, utterance.languageTag)
        engine.setSpeechRate(utterance.speechRate)
        val utteranceId = "subtitle-tts-${utteranceCounter.incrementAndGet()}"
        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1f)
        }
        // QUEUE_FLUSH: legenda nova corta a fala velha, nunca enfileira atraso.
        val result = engine.speak(
            utterance.text,
            TextToSpeech.QUEUE_FLUSH,
            params,
            utteranceId,
        )
        if (result == TextToSpeech.ERROR) {
            lastSpokenText = null
            setSpeaking(false)
            SubtitleTtsRepository.reportFailure(SubtitleTtsFailure.SPEAK_FAILED)
            InAppLogger.warn("SubtitleTts/Android", "TTS speak refused")
        }
    }

    private fun onUtteranceError(utteranceId: String?, errorCode: Int) {
        setSpeaking(false)
        lastSpokenText = null
        SubtitleTtsRepository.reportFailure(SubtitleTtsFailure.SPEAK_FAILED)
        InAppLogger.warn(
            "SubtitleTts/Android",
            "TTS utterance error id=$utteranceId code=$errorCode",
        )
    }

    private fun applyLanguage(engine: TextToSpeech, languageTag: String?) {
        val tag = languageTag?.trim()?.takeIf { it.isNotEmpty() } ?: return
        if (tag == lastLanguageTag) return
        val locale = localeForSubtitleLanguage(tag) ?: return
        val result = engine.setLanguage(locale)
        if (result == TextToSpeech.LANG_MISSING_DATA ||
            result == TextToSpeech.LANG_NOT_SUPPORTED
        ) {
            InAppLogger.warn(
                "SubtitleTts/Android",
                "TTS language not available tag=$tag result=$result",
            )
            // Sem voz nesse idioma, volta pro padrão do aparelho e o
            // painel avisa, em vez de narrar com sotaque de outra
            // língua sem explicação.
            engine.language = Locale.getDefault()
            lastLanguageTag = null
            SubtitleTtsRepository.reportFailure(
                SubtitleTtsFailure.LANGUAGE_MISSING,
            )
        } else {
            lastLanguageTag = tag
            if (SubtitleTtsRepository.failure.value ==
                SubtitleTtsFailure.LANGUAGE_MISSING
            ) {
                SubtitleTtsRepository.clearFailure()
            }
        }
    }

    private fun setSpeaking(speaking: Boolean) {
        if (isSpeaking == speaking) return
        isSpeaking = speaking
        onSpeakingChanged(speaking)
    }

    private companion object {
        const val RETRY_AFTER_FAILURE_MS = 15_000L
    }
}

/** Código de legenda (pt, pob, por, pt-BR...) -> Locale da voz. */
internal fun localeForSubtitleLanguage(tag: String): Locale? {
    val normalized = tag.trim().lowercase().replace('_', '-')
    if (normalized.isEmpty() || normalized == "und" || normalized == "unknown") return null
    val parts = normalized.split('-')
    val language = when (parts[0]) {
        "pob", "por", "pt" -> "pt"
        "eng", "en" -> "en"
        "spa", "es" -> "es"
        "fra", "fre", "fr" -> "fr"
        "deu", "ger", "de" -> "de"
        "ita", "it" -> "it"
        "jpn", "ja" -> "ja"
        "kor", "ko" -> "ko"
        "zho", "chi", "zh" -> "zh"
        "rus", "ru" -> "ru"
        "ara", "ar" -> "ar"
        "hin", "hi" -> "hi"
        "nld", "dut", "nl" -> "nl"
        "pol", "pl" -> "pl"
        "tur", "tr" -> "tr"
        else -> parts[0].takeIf { it.length in 2..3 } ?: return null
    }
    val region = when {
        parts.size > 1 && parts[1].length == 2 -> parts[1].uppercase()
        language == "pt" -> "BR"
        else -> null
    }
    return if (region != null) Locale(language, region) else Locale(language)
}
