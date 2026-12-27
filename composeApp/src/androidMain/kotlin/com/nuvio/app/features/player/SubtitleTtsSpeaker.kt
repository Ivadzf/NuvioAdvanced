package com.nuvio.app.features.player

import android.content.Context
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
        } else if (!failed) {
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
    }

    private fun ensureInitialized() {
        if (tts != null) return
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ready = true
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = setSpeaking(true)

                    override fun onDone(utteranceId: String?) = setSpeaking(false)

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) = setSpeaking(false)

                    override fun onError(utteranceId: String?, errorCode: Int) =
                        setSpeaking(false)

                    override fun onStop(utteranceId: String?, interrupted: Boolean) =
                        setSpeaking(false)
                })
                pending?.let { utterance ->
                    pending = null
                    speakNow(utterance)
                }
            } else {
                failed = true
                pending = null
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
        }
        // QUEUE_FLUSH: legenda nova corta a fala velha, nunca enfileira atraso.
        engine.speak(utterance.text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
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
            // Sem voz nesse idioma, volta pro padrão do aparelho em vez
            // de narrar com sotaque de outra língua sem avisar no log.
            engine.language = Locale.getDefault()
            lastLanguageTag = null
        } else {
            lastLanguageTag = tag
        }
    }

    private fun setSpeaking(speaking: Boolean) {
        if (isSpeaking == speaking) return
        isSpeaking = speaking
        onSpeakingChanged(speaking)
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
