package com.nuvio.app.features.player

import android.os.Handler
import android.os.Looper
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
 * Sincronia: a cue atual fica segurada (nada na tela) enquanto a
 * tradução não volta, até o teto do presenter; modelo ainda
 * baixando não segura — o original entra na hora. Cada pedido
 * captura a geração da tradução e o par de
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

    /**
     * Teto do download do modelo: passou disso sem concluir nem
     * falhar, o painel mostra FAILED com diagnóstico e libera o
     * retry, em vez de "baixando" pra sempre (relato de usuário:
     * modelo baixando infinito, sem erro). Se o download concluir
     * depois do teto, o par ainda vira READY normalmente.
     */
    private const val MODEL_DOWNLOAD_TIMEOUT_MS = 90_000L

    private val mainHandler = Handler(Looper.getMainLooper())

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
    private val modelDownloadTimeouts = mutableMapOf<String, Runnable>()

    /**
     * Tentativa atual de download por par: falha de uma tentativa
     * antiga (depois de timeout/retry) não pode derrubar a nova.
     * Sucesso atrasado, ao contrário, sempre vale: modelo baixou.
     */
    private val modelDownloadAttempts = mutableMapOf<String, Long>()

    /**
     * Tradução pronta do cache ([SubtitleTranslationResult.Ready]),
     * em voo ([SubtitleTranslationResult.Pending], cue segurada até
     * [onTranslated] na thread principal — só se a geração/par
     * capturados ainda forem os atuais ao concluir) ou
     * [SubtitleTranslationResult.Unavailable] quando não vai traduzir
     * agora e o original deve entrar sem segurar.
     */
    fun translateAsync(
        rawText: String,
        onTranslated: () -> Unit,
    ): SubtitleTranslationResult {
        val settings = SubtitleTranslateRepository.current()
        if (!settings.enabled || !settings.downloadConsented) {
            return SubtitleTranslationResult.Unavailable
        }
        val text = cleanSubtitleTranslateText(rawText)
        if (text.isEmpty()) return SubtitleTranslationResult.Unavailable
        val source = normalizeTranslateLanguageCode(
            SubtitleTranslateRepository.sourceLanguageHint,
        ) ?: TranslateLanguage.ENGLISH
        val target = settings.targetLanguage
        if (source == target) return SubtitleTranslationResult.Unavailable
        val sourceCode = TranslateLanguage.fromLanguageTag(source)
            ?: return SubtitleTranslationResult.Unavailable
        val targetCode = TranslateLanguage.fromLanguageTag(target)
            ?: return SubtitleTranslationResult.Unavailable
        val generation = SubtitleTranslateRepository.generation

        val cacheKey = "$sourceCode|$targetCode|$text"
        synchronized(cache) { cache[cacheKey] }
            ?.let { return SubtitleTranslationResult.Ready(it) }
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
        if (alreadyPending) return SubtitleTranslationResult.Pending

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
        val modelIsReady = synchronized(modelReady) { pairKey in modelReady }
        if (!modelIsReady) {
            // Modelo ainda baixando (ou nem começou): não segura a
            // cue — original na hora, sem callback trocando no meio
            // da fala. Só dispara/garante o download pra próximas
            // cues já traduzirem; quem já espera na fila do par
            // continua esperando (prefetch/painel).
            synchronized(pending) { pending.remove(cacheKey) }
            val alreadyDownloading = synchronized(modelDownloading) {
                pairKey in modelDownloading
            }
            if (!alreadyDownloading) {
                ensureModel(translator, pairKey) { }
            }
            return SubtitleTranslationResult.Unavailable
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
                    SubtitleTranslateRepository.reportFailureDetail(
                        "A tradução no aparelho falhou " +
                            "(${error.localizedMessage ?: error::class.simpleName ?: "erro desconhecido"}). " +
                            "A legenda original continua na tela.",
                    )
                    SubtitleTranslateRepository.reportStatus(SubtitleTranslateStatus.FAILED)
                }
        }
        return SubtitleTranslationResult.Pending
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

    /**
     * Retry manual do download do par atual: limpa o estado travado
     * (baixando/pronto, timeout pendente e esperas) e pede o download
     * de novo. É o caminho de saída quando o download ficou infinito
     * ou falhou; sem tradução ligada/consentida, não faz nada.
     */
    fun retryModelDownload() {
        val settings = SubtitleTranslateRepository.current()
        if (!settings.enabled || !settings.downloadConsented) return
        val source = normalizeTranslateLanguageCode(
            SubtitleTranslateRepository.sourceLanguageHint,
        ) ?: TranslateLanguage.ENGLISH
        val sourceCode = TranslateLanguage.fromLanguageTag(source)
        val targetCode = TranslateLanguage.fromLanguageTag(settings.targetLanguage)
        if (sourceCode == null || targetCode == null || sourceCode == targetCode) {
            SubtitleTranslateRepository.reportFailureDetail(
                "Idioma de origem ou destino sem suporte no ML Kit; " +
                    "não há modelo pra baixar pra esse par.",
            )
            SubtitleTranslateRepository.reportStatus(SubtitleTranslateStatus.FAILED)
            return
        }
        val pairKey = "$sourceCode|$targetCode"
        synchronized(modelDownloadAttempts) {
            modelDownloadAttempts[pairKey] =
                (modelDownloadAttempts[pairKey] ?: 0L) + 1L
        }
        cancelModelDownloadTimeout(pairKey)
        synchronized(modelDownloading) { modelDownloading -= pairKey }
        synchronized(modelReady) { modelReady -= pairKey }
        SubtitleTranslateRepository.reportFailureDetail(null)
        // Quem esperava o download travado é avisado (original fica);
        // o pedido novo abaixo registra esperas novas se precisar.
        drainModelWaiters(pairKey, ready = false)
        InAppLogger.info("Player/Translate", "mlkit model download retry pair=$pairKey")
        prefetchModel()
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
        val cancelledTimeouts = synchronized(modelDownloadTimeouts) {
            val keys = modelDownloadTimeouts.keys.filter { pairKey ->
                pairUsesLanguage(pairKey)
            }
            keys.mapNotNull { pairKey -> modelDownloadTimeouts.remove(pairKey) }
        }
        cancelledTimeouts.forEach { timeout ->
            mainHandler.removeCallbacks(timeout)
        }
        synchronized(modelDownloadAttempts) {
            modelDownloadAttempts.keys.removeAll { pairKey ->
                pairUsesLanguage(pairKey)
            }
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
                // Quem disparou o download também espera na fila: o
                // timeout/retry avisa todo mundo de uma vez, sem cue
                // presa em pending pra sempre.
                synchronized(modelWaiters) {
                    modelWaiters.getOrPut(pairKey) { mutableListOf() } += onReady
                }
                false
            }
        }
        if (alreadyDownloading) return
        val attempt = synchronized(modelDownloadAttempts) {
            val next = (modelDownloadAttempts[pairKey] ?: 0L) + 1L
            modelDownloadAttempts[pairKey] = next
            next
        }
        // reportStatus(DOWNLOADING_MODEL) limpa o failureDetail velho.
        SubtitleTranslateRepository.reportStatus(SubtitleTranslateStatus.DOWNLOADING_MODEL)
        scheduleModelDownloadTimeout(pairKey)
        translator.downloadModelIfNeeded(DownloadConditions.Builder().build())
            .addOnSuccessListener {
                // Vale mesmo depois do timeout: modelo baixou, par
                // pronto, detalhe de falha limpo pelo READY.
                cancelModelDownloadTimeout(pairKey)
                synchronized(modelDownloading) { modelDownloading -= pairKey }
                synchronized(modelReady) { modelReady += pairKey }
                SubtitleTranslateRepository.reportStatus(SubtitleTranslateStatus.READY)
                refreshDownloadedModels()
                drainModelWaiters(pairKey, ready = true)
            }
            .addOnFailureListener { error ->
                val isCurrentAttempt = synchronized(modelDownloadAttempts) {
                    modelDownloadAttempts[pairKey] == attempt
                }
                if (!isCurrentAttempt) {
                    // Falha de tentativa antiga pós-retry: a nova segue.
                    return@addOnFailureListener
                }
                cancelModelDownloadTimeout(pairKey)
                val wasDownloading = synchronized(modelDownloading) {
                    modelDownloading.remove(pairKey)
                }
                InAppLogger.warn(
                    "Player/Translate",
                    "mlkit model download failed: ${error.localizedMessage ?: error::class.simpleName}",
                )
                // Falha que chega depois do timeout não sobrescreve o
                // diagnóstico já mostrado nem avisa esperas novas.
                if (wasDownloading) {
                    SubtitleTranslateRepository.reportFailureDetail(
                        modelDownloadFailureDetail(error),
                    )
                    SubtitleTranslateRepository.reportStatus(SubtitleTranslateStatus.FAILED)
                    drainModelWaiters(pairKey, ready = false)
                }
            }
    }

    /**
     * Se o download não concluir no teto, libera o par pra retry e
     * avisa quem esperava (legenda original fica), com diagnóstico
     * provável em vez de "baixando" infinito. O download em si não é
     * cancelado (a API não expõe cancelamento): se concluir depois,
     * o listener de sucesso ainda marca o par como pronto.
     */
    private fun scheduleModelDownloadTimeout(pairKey: String) {
        val timeout = Runnable {
            val wasDownloading = synchronized(modelDownloading) {
                modelDownloading.remove(pairKey)
            }
            synchronized(modelDownloadTimeouts) {
                modelDownloadTimeouts.remove(pairKey)
            }
            if (!wasDownloading) return@Runnable
            InAppLogger.warn(
                "Player/Translate",
                "mlkit model download timed out pair=$pairKey afterMs=$MODEL_DOWNLOAD_TIMEOUT_MS",
            )
            SubtitleTranslateRepository.reportFailureDetail(
                "O download do modelo de tradução não concluiu em " +
                    "${MODEL_DOWNLOAD_TIMEOUT_MS / 1000} segundos. Causa provável: rede " +
                    "instável ou lenta, pouco armazenamento livre, ou Google Play " +
                    "Services desatualizado/indisponível. Confira a conexão e o " +
                    "espaço livre e toque em tentar de novo.",
            )
            SubtitleTranslateRepository.reportStatus(SubtitleTranslateStatus.FAILED)
            drainModelWaiters(pairKey, ready = false)
        }
        synchronized(modelDownloadTimeouts) {
            modelDownloadTimeouts.remove(pairKey)?.let { previous ->
                mainHandler.removeCallbacks(previous)
            }
            modelDownloadTimeouts[pairKey] = timeout
        }
        mainHandler.postDelayed(timeout, MODEL_DOWNLOAD_TIMEOUT_MS)
    }

    private fun cancelModelDownloadTimeout(pairKey: String) {
        val timeout = synchronized(modelDownloadTimeouts) {
            modelDownloadTimeouts.remove(pairKey)
        }
        if (timeout != null) mainHandler.removeCallbacks(timeout)
    }

    /**
     * Diagnóstico legível do erro de download, pela mensagem/tipo.
     * É causa provável, nunca certeza: o ML Kit nem sempre diz o
     * motivo exato, então a mensagem original vai junto.
     */
    private fun modelDownloadFailureDetail(error: Exception): String {
        val rawMessage = error.localizedMessage?.trim().orEmpty()
        val haystack = (rawMessage + " " + (error::class.simpleName ?: ""))
            .lowercase()
        val probableCause = when {
            "space" in haystack || "storage" in haystack ||
                "disk" in haystack || "no room" in haystack ->
                "pouco armazenamento livre no aparelho (o modelo tem ~30 MB)"
            "play services" in haystack || "google play" in haystack ||
                "gms" in haystack || "api_not_connected" in haystack ||
                "service_missing" in haystack ||
                "service_version_update_required" in haystack ||
                "update_required" in haystack ->
                "Google Play Services desatualizado ou indisponível"
            "network" in haystack || "internet" in haystack ||
                "connection" in haystack || "offline" in haystack ||
                "timeout" in haystack || "timed out" in haystack ||
                "unavailable" in haystack ->
                "rede indisponível ou instável durante o download"
            else -> null
        }
        val suffix = if (rawMessage.isNotEmpty()) " ($rawMessage)" else ""
        return if (probableCause != null) {
            "O download do modelo de tradução falhou. Causa provável: " +
                "$probableCause$suffix. Toque em tentar de novo."
        } else {
            "O download do modelo de tradução falhou$suffix. " +
                "Confira a conexão e o espaço livre e toque em tentar de novo."
        }
    }

    private fun drainModelWaiters(pairKey: String, ready: Boolean) {
        val waiters = synchronized(modelWaiters) {
            modelWaiters.remove(pairKey).orEmpty()
        }
        waiters.forEach { waiter -> waiter(ready) }
    }
}
