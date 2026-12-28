package com.nuvio.app.features.player

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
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

    /** Lista no painel os modelos baixados, lidos do ML Kit. */
    fun refreshDownloadedModels() {
        runCatching {
            RemoteModelManager.getInstance()
                .getDownloadedModels(TranslateRemoteModel::class.java)
                .addOnSuccessListener { models ->
                    SubtitleTranslateRepository.reportDownloadedModels(
                        models.map { model -> model.language },
                    )
                }
                .addOnFailureListener { error ->
                    InAppLogger.warn(
                        "Player/Translate",
                        "mlkit list models failed: ${error.localizedMessage ?: error::class.simpleName}",
                    )
                }
        }.onFailure { error ->
            InAppLogger.warn(
                "Player/Translate",
                "mlkit list models failed: ${error.localizedMessage ?: error::class.simpleName}",
            )
        }
    }

    /**
     * Desinstala o modelo do idioma (libera ~30 MB) pela API oficial.
     * Sucesso: fecha os tradutores do idioma, limpa cache/prontidão e
     * avisa o repositório (modelo em uso desliga a tradução e revoga o
     * consentimento). Falha: o modelo continua na lista relida.
     */
    fun deleteDownloadedModel(language: String) {
        val code = TranslateLanguage.fromLanguageTag(language)
        if (code == null) {
            InAppLogger.warn(
                "Player/Translate",
                "mlkit delete model skipped: unsupported language $language",
            )
            refreshDownloadedModels()
            return
        }
        runCatching {
            RemoteModelManager.getInstance()
                .deleteDownloadedModel(
                    TranslateRemoteModel.Builder(code).build(),
                )
                .addOnSuccessListener {
                    evictLanguage(code)
                    SubtitleTranslateRepository.onDownloadedModelDeleted(code)
                    refreshDownloadedModels()
                }
                .addOnFailureListener { error ->
                    InAppLogger.warn(
                        "Player/Translate",
                        "mlkit delete model failed: ${error.localizedMessage ?: error::class.simpleName}",
                    )
                    refreshDownloadedModels()
                }
        }.onFailure { error ->
            InAppLogger.warn(
                "Player/Translate",
                "mlkit delete model failed: ${error.localizedMessage ?: error::class.simpleName}",
            )
            refreshDownloadedModels()
        }
    }

    /**
     * Sem o modelo, nenhum par com o idioma pode seguir "pronto" nem
     * traduzir do cache: fecha tradutores e limpa os registros do par.
     */
    private fun evictLanguage(code: String) {
        fun pairUsesLanguage(pairKey: String): Boolean =
            pairKey.split("|").contains(code)

        val evicted = synchronized(translators) {
            val keys = translators.keys.filter { pairKey -> pairUsesLanguage(pairKey) }
            keys.mapNotNull { pairKey -> translators.remove(pairKey) }
        }
        evicted.forEach { translator ->
            runCatching { translator.close() }
        }
        synchronized(modelReady) {
            modelReady.removeAll { pairKey -> pairUsesLanguage(pairKey) }
        }
        synchronized(modelDownloading) {
            modelDownloading.removeAll { pairKey -> pairUsesLanguage(pairKey) }
        }
        synchronized(cache) {
            cache.keys.removeAll { cacheKey ->
                cacheKey.startsWith("$code|") || cacheKey.contains("|$code|")
            }
        }
        synchronized(pending) {
            pending.removeAll { cacheKey ->
                cacheKey.startsWith("$code|") || cacheKey.contains("|$code|")
            }
        }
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
                refreshDownloadedModels()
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
