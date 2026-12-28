package com.nuvio.app.features.player

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.nuvio.app.core.logging.InAppLogger

/**
 * Tradução de legenda no aparelho com ML Kit: grátis, offline depois do
 * modelo (~30 MB por idioma, baixado só com consentimento explícito no
 * painel). Cache em memória por origem|destino|texto — rever o mesmo
 * título não retraduz. Falha em qualquer etapa mantém o texto original
 * e avisa no painel pelo status; nunca trava a reprodução.
 *
 * A cue atual mostra o original enquanto a tradução não volta; quando
 * volta, [onTranslated] pede o refresh de quem apresentou a cue.
 */
internal object MlKitSubtitleTranslator {
    private const val MAX_CACHE_ENTRIES = 4000

    private val cache = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean =
            size > MAX_CACHE_ENTRIES
    }
    private val pending = mutableSetOf<String>()
    private val translators = mutableMapOf<String, Translator>()
    private val modelReady = mutableSetOf<String>()
    private val modelDownloading = mutableSetOf<String>()

    /**
     * Tradução pronta do cache, ou null (original fica na tela e a
     * tradução é pedida; [onTranslated] roda na thread principal).
     */
    fun translateAsync(rawText: String, onTranslated: () -> Unit): String? {
        val settings = SubtitleTranslateRepository.current()
        if (!settings.enabled || !settings.downloadConsented) return null
        val text = cleanSubtitleTranslateText(rawText)
        if (text.isEmpty()) return null
        val source = normalizeTranslateLanguageCode(
            SubtitleTranslateRepository.sourceLanguageHint,
        ) ?: TranslateLanguage.ENGLISH
        val target = settings.targetLanguage
        if (source == target) return null
        val sourceCode = TranslateLanguage.fromLanguageTag(source) ?: return null
        val targetCode = TranslateLanguage.fromLanguageTag(target) ?: return null

        val cacheKey = "$sourceCode|$targetCode|$text"
        synchronized(cache) { cache[cacheKey] }?.let { return it }
        val alreadyPending = synchronized(pending) {
            if (cacheKey in pending) true else {
                pending += cacheKey
                false
            }
        }
        if (alreadyPending) return null

        val pairKey = "$sourceCode|$targetCode"
        val translator = synchronized(translators) {
            translators.getOrPut(pairKey) {
                Translation.getClient(
                    TranslatorOptions.Builder()
                        .setSourceLanguage(sourceCode)
                        .setTargetLanguage(targetCode)
                        .build(),
                )
            }
        }
        ensureModel(translator, pairKey) { ready ->
            if (!ready) {
                synchronized(pending) { pending -= cacheKey }
                return@ensureModel
            }
            translator.translate(text)
                .addOnSuccessListener { translated ->
                    val cleaned = translated.trim()
                    if (cleaned.isNotEmpty()) {
                        synchronized(cache) { cache[cacheKey] = cleaned }
                    }
                    synchronized(pending) { pending -= cacheKey }
                    onTranslated()
                }
                .addOnFailureListener { error ->
                    synchronized(pending) { pending -= cacheKey }
                    InAppLogger.warn(
                        "Player/Translate",
                        "mlkit translate failed: ${error.localizedMessage ?: error::class.simpleName}",
                    )
                    SubtitleTranslateRepository.reportStatus(SubtitleTranslateStatus.FAILED)
                }
        }
        return null
    }

    /** Baixa o modelo do par atual (consentimento já dado no painel). */
    fun prefetchModel() {
        val settings = SubtitleTranslateRepository.current()
        if (!settings.enabled || !settings.downloadConsented) return
        val source = normalizeTranslateLanguageCode(
            SubtitleTranslateRepository.sourceLanguageHint,
        ) ?: TranslateLanguage.ENGLISH
        if (source == settings.targetLanguage) return
        val sourceCode = TranslateLanguage.fromLanguageTag(source) ?: return
        val targetCode = TranslateLanguage.fromLanguageTag(settings.targetLanguage) ?: return
        val pairKey = "$sourceCode|$targetCode"
        val translator = synchronized(translators) {
            translators.getOrPut(pairKey) {
                Translation.getClient(
                    TranslatorOptions.Builder()
                        .setSourceLanguage(sourceCode)
                        .setTargetLanguage(targetCode)
                        .build(),
                )
            }
        }
        ensureModel(translator, pairKey) { }
    }

    private fun ensureModel(
        translator: Translator,
        pairKey: String,
        onReady: (Boolean) -> Unit,
    ) {
        synchronized(modelReady) {
            if (pairKey in modelReady) {
                onReady(true)
                return
            }
        }
        val alreadyDownloading = synchronized(modelDownloading) {
            if (pairKey in modelDownloading) true else {
                modelDownloading += pairKey
                false
            }
        }
        if (alreadyDownloading) {
            // Outro pedido já está baixando: espera curta e tenta de novo
            // pelo próximo cue/refresh, sem fila própria.
            onReady(false)
            return
        }
        SubtitleTranslateRepository.reportStatus(SubtitleTranslateStatus.DOWNLOADING_MODEL)
        translator.downloadModelIfNeeded(DownloadConditions.Builder().build())
            .addOnSuccessListener {
                synchronized(modelDownloading) { modelDownloading -= pairKey }
                synchronized(modelReady) { modelReady += pairKey }
                SubtitleTranslateRepository.reportStatus(SubtitleTranslateStatus.READY)
                onReady(true)
            }
            .addOnFailureListener { error ->
                synchronized(modelDownloading) { modelDownloading -= pairKey }
                InAppLogger.warn(
                    "Player/Translate",
                    "mlkit model download failed: ${error.localizedMessage ?: error::class.simpleName}",
                )
                SubtitleTranslateRepository.reportStatus(SubtitleTranslateStatus.FAILED)
                onReady(false)
            }
    }
}
