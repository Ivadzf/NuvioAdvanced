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
 * Sincronia: a cue atual mostra o original enquanto a tradução não
 * volta. Cada pedido captura a geração da tradução e o par de
 * idiomas; ao concluir, [onTranslated] só roda se a geração ainda for
 * a atual (mesma faixa/destino/perfil, tradução ligada) — tradução
 * atrasada de cue/faixa anterior entra no cache, mas nunca é aplicada
 * na tela. Quem apresenta a cue ainda confere se ela continua sendo a
 * cue exibida antes de re-renderizar. Pedidos repetidos do mesmo
 * texto compartilham a tradução em voo sem perder o callback de
 * nenhum deles, e pedido feito enquanto o modelo baixa espera na
 * fila do par em vez de ser descartado.
 */
internal object MlKitSubtitleTranslator {
    private const val MAX_CACHE_ENTRIES = 4000
    private const val MAX_PENDING_CALLBACKS = 8

    private val cache = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    /** Callback esperando uma tradução: geração/par capturados + aviso. */
    private class PendingCallback(
        val generation: Long,
        val sourceCode: String,
        val targetCode: String,
        val onTranslated: () -> Unit,
    )

    private val pending = mutableMapOf<String, MutableList<PendingCallback>>()
    private val translators = mutableMapOf<String, Translator>()
    private val modelReady = mutableSetOf<String>()
    private val modelDownloading = mutableSetOf<String>()
    private val modelWaiters = mutableMapOf<String, MutableList<(Boolean) -> Unit>>()

    /**
     * Tradução pronta do cache, ou null (original fica na tela e a
     * tradução é pedida; [onTranslated] roda na thread principal só se
     * a geração/par capturados ainda forem os atuais ao concluir).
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
        val generation = SubtitleTranslateRepository.generation

        val cacheKey = "$sourceCode|$targetCode|$text"
        synchronized(cache) { cache[cacheKey] }?.let { return it }
        val callback = PendingCallback(generation, sourceCode, targetCode, onTranslated)
        val alreadyPending = synchronized(pending) {
            val callbacks = pending[cacheKey]
            if (callbacks != null) {
                if (callbacks.size < MAX_PENDING_CALLBACKS) callbacks += callback
                true
            } else {
                pending[cacheKey] = mutableListOf(callback)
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
                synchronized(pending) { pending.remove(cacheKey) }
                return@ensureModel
            }
            translator.translate(text)
                .addOnSuccessListener { translated ->
                    val cleaned = translated.trim()
                    if (cleaned.isNotEmpty()) {
                        synchronized(cache) { cache[cacheKey] = cleaned }
                    }
                    val callbacks = synchronized(pending) {
                        pending.remove(cacheKey).orEmpty()
                    }
                    // Só avisa quem ainda está na mesma geração/par:
                    // cue, faixa, destino ou perfil trocou no caminho,
                    // o resultado fica só no cache e não toca a tela.
                    callbacks.forEach { pendingCallback ->
                        if (isStillCurrent(pendingCallback)) {
                            pendingCallback.onTranslated()
                        }
                    }
                }
                .addOnFailureListener { error ->
                    synchronized(pending) { pending.remove(cacheKey) }
                    InAppLogger.warn(
                        "Player/Translate",
                        "mlkit translate failed: ${error.localizedMessage ?: error::class.simpleName}",
                    )
                    SubtitleTranslateRepository.reportStatus(SubtitleTranslateStatus.FAILED)
                }
        }
        return null
    }

    /**
     * O pedido ainda vale pra tela? Mesma geração (nada de
     * ligar/desligar, destino, faixa ou perfil mudou), tradução ligada
     * e consentida, e o par origem/destino continua o mesmo.
     */
    private fun isStillCurrent(callback: PendingCallback): Boolean {
        if (callback.generation != SubtitleTranslateRepository.generation) {
            return false
        }
        val settings = SubtitleTranslateRepository.current()
        if (!settings.enabled || !settings.downloadConsented) return false
        if (settings.targetLanguage != callback.targetCode) return false
        val source = normalizeTranslateLanguageCode(
            SubtitleTranslateRepository.sourceLanguageHint,
        ) ?: TranslateLanguage.ENGLISH
        val sourceCode = TranslateLanguage.fromLanguageTag(source) ?: return false
        return sourceCode == callback.sourceCode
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
     * traduzir do cache: fecha tradutores e limpa os registros do par,
     * incluindo callbacks e esperas de download do idioma.
     */
    private fun evictLanguage(code: String) {
        fun pairUsesLanguage(pairKey: String): Boolean =
            pairKey.split("|").contains(code)

        fun cacheKeyUsesLanguage(cacheKey: String): Boolean =
            cacheKey.startsWith("$code|") || cacheKey.contains("|$code|")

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
        val orphanedWaiters = synchronized(modelWaiters) {
            val keys = modelWaiters.keys.filter { pairKey -> pairUsesLanguage(pairKey) }
            keys.flatMap { pairKey -> modelWaiters.remove(pairKey).orEmpty() }
        }
        orphanedWaiters.forEach { waiter -> waiter(false) }
        synchronized(cache) {
            cache.keys.removeAll { cacheKey -> cacheKeyUsesLanguage(cacheKey) }
        }
        synchronized(pending) {
            pending.keys.removeAll { cacheKey -> cacheKeyUsesLanguage(cacheKey) }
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
            if (pairKey in modelDownloading) {
                // Outro pedido já está baixando: entra na fila do par e
                // é avisado quando o download termina, sem descartar a
                // cue nem baixar duas vezes.
                synchronized(modelWaiters) {
                    modelWaiters.getOrPut(pairKey) { mutableListOf() } += onReady
                }
                true
            } else {
                modelDownloading += pairKey
                false
            }
        }
        if (alreadyDownloading) return
        SubtitleTranslateRepository.reportStatus(SubtitleTranslateStatus.DOWNLOADING_MODEL)
        translator.downloadModelIfNeeded(DownloadConditions.Builder().build())
            .addOnSuccessListener {
                synchronized(modelDownloading) { modelDownloading -= pairKey }
                synchronized(modelReady) { modelReady += pairKey }
                SubtitleTranslateRepository.reportStatus(SubtitleTranslateStatus.READY)
                refreshDownloadedModels()
                onReady(true)
                drainModelWaiters(pairKey, ready = true)
            }
            .addOnFailureListener { error ->
                synchronized(modelDownloading) { modelDownloading -= pairKey }
                InAppLogger.warn(
                    "Player/Translate",
                    "mlkit model download failed: ${error.localizedMessage ?: error::class.simpleName}",
                )
                SubtitleTranslateRepository.reportStatus(SubtitleTranslateStatus.FAILED)
                onReady(false)
                drainModelWaiters(pairKey, ready = false)
            }
    }

    private fun drainModelWaiters(pairKey: String, ready: Boolean) {
        val waiters = synchronized(modelWaiters) {
            modelWaiters.remove(pairKey).orEmpty()
        }
        waiters.forEach { waiter -> waiter(ready) }
    }
}
