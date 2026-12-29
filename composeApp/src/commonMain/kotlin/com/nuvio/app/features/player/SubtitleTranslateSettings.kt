package com.nuvio.app.features.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Tradução da legenda principal no aparelho (ML Kit, grátis e offline
 * depois do modelo). Por perfil, desligada por padrão: sem ligar, nada
 * muda no player e nenhum modelo é baixado. [downloadConsented] registra
 * o consentimento explícito pro download do modelo (~30 MB por idioma);
 * ligar sem consentir não baixa nada, e trocar pra um destino cujo
 * modelo ainda não baixou pede consentimento de novo no painel.
 * [targetLanguage] é código ML Kit (qualquer um de [SUPPORTED_TARGETS],
 * padrão "pt"); o idioma de origem vem da faixa selecionada.
 * Português do ML Kit é genérico, não pt-BR — a UI avisa.
 *
 * [engine] escolhe o motor: [SubtitleTranslateEngine.ML_KIT] (padrão,
 * no aparelho, offline depois do modelo) ou
 * [SubtitleTranslateEngine.ONLINE] (endpoint gratuito não-oficial do
 * Google Translate; o texto da legenda sai do aparelho, por isso só
 * roda com [onlineConsented] explícito e nunca é o padrão). Os dois
 * consentimentos são independentes: consentir o online não baixa
 * modelo, e consentir o download não envia texto pra fora. Com o
 * motor online, o ML Kit só entra como reserva se o download também
 * tiver sido consentido.
 */
enum class SubtitleTranslateEngine {
    ML_KIT,
    ONLINE,
}

data class SubtitleTranslateSettings(
    val enabled: Boolean = false,
    val targetLanguage: String = "pt",
    val downloadConsented: Boolean = false,
    val engine: SubtitleTranslateEngine = SubtitleTranslateEngine.ML_KIT,
    val onlineConsented: Boolean = false,
) {
    // copy preserva engine/onlineConsented; só o destino é saneado.
    fun normalized(): SubtitleTranslateSettings = copy(
        targetLanguage = targetLanguage.trim().lowercase()
            .takeIf { it in SUPPORTED_TARGETS } ?: "pt",
    )

    companion object {
        /**
         * Todos os idiomas do ML Kit Translate (`TranslateLanguage`,
         * conferido na doc oficial em 2026-12-28): 59 códigos BCP-47.
         * O motor ainda valida cada código com
         * `TranslateLanguage.fromLanguageTag` antes de traduzir/baixar,
         * então um código fora da lib instalada nunca baixa nem traduz.
         */
        val SUPPORTED_TARGETS = listOf(
            "af", "sq", "ar", "be", "bn", "bg", "ca", "zh", "hr", "cs",
            "da", "nl", "en", "eo", "et", "fi", "fr", "gl", "ka", "de",
            "el", "gu", "ht", "he", "hi", "hu", "is", "id", "ga", "it",
            "ja", "kn", "ko", "lv", "lt", "mk", "ms", "mt", "mr", "no",
            "fa", "pl", "pt", "ro", "ru", "sk", "sl", "es", "sw", "sv",
            "tl", "ta", "te", "th", "tr", "uk", "ur", "vi", "cy",
        )
    }
}

/** Baixa o modelo do par atual se a tradução estiver ligada e consentida. */
internal expect fun prefetchSubtitleTranslateModel()

/** Relê do aparelho quais modelos de idioma estão baixados (~30 MB cada). */
internal expect fun refreshDownloadedSubtitleTranslateModels()

/**
 * Desinstala o modelo do idioma [language] (código ML Kit, ex. "pt"),
 * liberando ~30 MB. Se for o modelo em uso, a tradução desliga, o
 * consentimento de download é revogado (religar pede de novo) e a
 * legenda original volta; modelo fora de uso só sai da lista.
 */
internal expect fun deleteDownloadedSubtitleTranslateModel(language: String)

/**
 * Tenta baixar de novo o modelo do par atual, limpando um download
 * travado (sem concluir nem falhar) antes. Sem efeito onde não há
 * ML Kit (iOS) ou sem tradução ligada/consentida.
 */
internal expect fun retrySubtitleTranslateModelDownload()

/**
 * O modelo [deletedLanguage] é o que a tradução atual usa? Destino
 * escolhido ou origem da faixa (sem dica, o motor assume inglês).
 * Desligada, nenhum modelo está em uso.
 */
internal fun subtitleTranslateModelInUse(
    settings: SubtitleTranslateSettings,
    sourceLanguageHint: String?,
    deletedLanguage: String,
): Boolean {
    if (!settings.enabled) return false
    // Motor online não usa modelo: desinstalar não desliga a tradução.
    if (settings.engine != SubtitleTranslateEngine.ML_KIT) return false
    val deleted = normalizeTranslateLanguageCode(deletedLanguage) ?: return false
    val source = normalizeTranslateLanguageCode(sourceLanguageHint) ?: "en"
    return deleted == settings.targetLanguage || deleted == source
}

internal expect object SubtitleTranslateSettingsStorage {
    fun loadPayload(): String?
    fun savePayload(payload: String)
}

internal fun encodeSubtitleTranslatePayload(settings: SubtitleTranslateSettings): String {
    val normalized = settings.normalized()
    return listOf(
        if (normalized.enabled) "1" else "0",
        normalized.targetLanguage,
        if (normalized.downloadConsented) "1" else "0",
        normalized.engine.name,
        if (normalized.onlineConsented) "1" else "0",
    ).joinToString(separator = ";")
}

internal fun parseSubtitleTranslatePayload(payload: String?): SubtitleTranslateSettings {
    val parts = payload?.split(";") ?: return SubtitleTranslateSettings()
    // Legado de 3 partes (antes do motor online) continua valendo:
    // motor ML Kit e sem consentimento online.
    if (parts.size != 3 && parts.size != 5) return SubtitleTranslateSettings()
    return SubtitleTranslateSettings(
        enabled = parts[0] == "1",
        targetLanguage = parts[1],
        downloadConsented = parts[2] == "1",
        engine = if (parts.size == 5) {
            SubtitleTranslateEngine.entries.firstOrNull { entry ->
                entry.name == parts[3].trim().uppercase()
            } ?: SubtitleTranslateEngine.ML_KIT
        } else {
            SubtitleTranslateEngine.ML_KIT
        },
        onlineConsented = parts.size == 5 && parts[4] == "1",
    ).normalized()
}

/** Estado do modelo de tradução; o painel mostra, nunca silêncio sem motivo. */
enum class SubtitleTranslateStatus {
    IDLE,
    DOWNLOADING_MODEL,
    READY,
    FAILED,
}

object SubtitleTranslateRepository {
    private val _settings = MutableStateFlow(SubtitleTranslateSettings())
    val settings: StateFlow<SubtitleTranslateSettings> = _settings.asStateFlow()

    private val _status = MutableStateFlow(SubtitleTranslateStatus.IDLE)
    val status: StateFlow<SubtitleTranslateStatus> = _status.asStateFlow()

    /**
     * Motivo legível da última falha (download do modelo ou motor
     * online), pro painel mostrar em vez de só "falhou". Null sem
     * falha pendente; limpa ao desligar, trocar de perfil, começar um
     * download novo ou voltar a traduzir (READY).
     */
    private val _failureDetail = MutableStateFlow<String?>(null)
    val failureDetail: StateFlow<String?> = _failureDetail.asStateFlow()

    fun reportFailureDetail(detail: String?) {
        _failureDetail.value = detail?.trim()?.takeIf { it.isNotEmpty() }
    }

    /** Códigos ML Kit dos modelos baixados no aparelho; o painel lista. */
    private val _downloadedModels = MutableStateFlow<List<String>>(emptyList())
    val downloadedModels: StateFlow<List<String>> = _downloadedModels.asStateFlow()

    /**
     * Idioma da legenda principal selecionada, avisado pelo painel.
     * É a origem da tradução; sem dica, o motor assume inglês.
     * Não persiste.
     */
    @Volatile
    var sourceLanguageHint: String? = null
        private set

    /**
     * Geração da tradução: sobe a cada mudança que invalida tradução em
     * voo (ligar/desligar, trocar destino/consentimento, trocar a faixa
     * de origem, trocar de perfil, desinstalar modelo em uso). Quem
     * pede tradução captura a geração e só aplica o resultado se ela
     * ainda for a atual — tradução atrasada de cue/faixa/título
     * anterior nunca sobrescreve a cue da tela.
     */
    @Volatile
    var generation: Long = 0L
        private set

    private fun bumpGeneration() {
        generation += 1L
    }

    private var hasLoaded = false

    fun ensureLoaded() {
        if (hasLoaded) return
        hasLoaded = true
        _settings.value = parseSubtitleTranslatePayload(
            SubtitleTranslateSettingsStorage.loadPayload(),
        )
    }

    fun current(): SubtitleTranslateSettings {
        ensureLoaded()
        return _settings.value
    }

    fun update(settings: SubtitleTranslateSettings) {
        ensureLoaded()
        val normalized = settings.normalized()
        if (normalized == _settings.value) return
        bumpGeneration()
        if (!normalized.enabled) {
            _status.value = SubtitleTranslateStatus.IDLE
            reportFailureDetail(null)
        }
        _settings.value = normalized
        SubtitleTranslateSettingsStorage.savePayload(
            encodeSubtitleTranslatePayload(normalized),
        )
    }

    fun reportStatus(status: SubtitleTranslateStatus) {
        // Download novo ou tradução de volta: o motivo velho não vale.
        if (status == SubtitleTranslateStatus.DOWNLOADING_MODEL ||
            status == SubtitleTranslateStatus.READY
        ) {
            reportFailureDetail(null)
        }
        _status.value = status
    }

    fun reportDownloadedModels(models: List<String>) {
        _downloadedModels.value = models
            .mapNotNull { model -> normalizeTranslateLanguageCode(model) }
            .distinct()
            .sorted()
    }

    /**
     * Modelo desinstalado no aparelho: sai da lista na hora e, se era o
     * em uso, desliga a tradução e revoga o consentimento — religar
     * pede o download de novo e a legenda original já voltou pelo
     * coletor de [settings] nos motores. Retorna se estava em uso.
     */
    fun onDownloadedModelDeleted(language: String): Boolean {
        val deleted = normalizeTranslateLanguageCode(language) ?: return false
        _downloadedModels.value = _downloadedModels.value - deleted
        val inUse = subtitleTranslateModelInUse(
            settings = current(),
            sourceLanguageHint = sourceLanguageHint,
            deletedLanguage = deleted,
        )
        if (inUse) {
            update(
                _settings.value.copy(enabled = false, downloadConsented = false),
            )
            _status.value = SubtitleTranslateStatus.IDLE
        }
        return inUse
    }

    fun setSourceLanguageHint(language: String?) {
        val hint = language?.trim()?.takeIf { it.isNotEmpty() }
        if (hint == sourceLanguageHint) return
        sourceLanguageHint = hint
        // Faixa de origem trocou: tradução em voo era de outra faixa.
        bumpGeneration()
    }

    fun onProfileChanged() {
        hasLoaded = false
        sourceLanguageHint = null
        bumpGeneration()
        _status.value = SubtitleTranslateStatus.IDLE
        reportFailureDetail(null)
        _settings.value = SubtitleTranslateSettings()
        ensureLoaded()
    }
}

/**
 * Normaliza código de idioma de faixa/dica pro código que o ML Kit
 * entende: pt-BR/pob/por viram "pt", en-US vira "en", ja/jpn "ja" etc.
 * Null quando não dá pra saber (o chamador decide o fallback).
 */
internal fun normalizeTranslateLanguageCode(raw: String?): String? {
    val code = raw?.trim()?.lowercase()?.replace('_', '-') ?: return null
    if (code.isEmpty() || code == "und" || code == "unknown") return null
    val base = code.substringBefore('-')
    return when (base) {
        "pob", "por" -> "pt"
        "eng" -> "en"
        "spa" -> "es"
        "jpn" -> "ja"
        "kor" -> "ko"
        "fra", "fre" -> "fr"
        "deu", "ger" -> "de"
        "ita" -> "it"
        "zho", "chi" -> "zh"
        "rus" -> "ru"
        "ara" -> "ar"
        "hin" -> "hi"
        "afr" -> "af"
        "sqi", "alb" -> "sq"
        "bel" -> "be"
        "ben" -> "bn"
        "bul" -> "bg"
        "cat" -> "ca"
        "hrv" -> "hr"
        "ces", "cze" -> "cs"
        "dan" -> "da"
        "nld", "dut" -> "nl"
        "epo" -> "eo"
        "est" -> "et"
        "fin" -> "fi"
        "glg" -> "gl"
        "kat", "geo" -> "ka"
        "ell", "gre" -> "el"
        "guj" -> "gu"
        "hat" -> "ht"
        "heb", "iw" -> "he"
        "hun" -> "hu"
        "isl", "ice" -> "is"
        "ind", "in" -> "id"
        "gle" -> "ga"
        "kan" -> "kn"
        "lav" -> "lv"
        "lit" -> "lt"
        "mkd", "mac" -> "mk"
        "msa", "may" -> "ms"
        "mlt" -> "mt"
        "mar" -> "mr"
        "nor", "nob", "nno" -> "no"
        "fas", "per" -> "fa"
        "pol" -> "pl"
        "ron", "rum" -> "ro"
        "slk", "slo" -> "sk"
        "slv" -> "sl"
        "swa" -> "sw"
        "swe" -> "sv"
        "tgl", "fil" -> "tl"
        "tam" -> "ta"
        "tel" -> "te"
        "tha" -> "th"
        "tur" -> "tr"
        "ukr" -> "uk"
        "urd" -> "ur"
        "vie" -> "vi"
        "cym", "wel" -> "cy"
        else -> base.takeIf { it.length in 2..3 }
    }
}

/**
 * Texto da cue pronto pra traduzir: sem tags ASS/HTML, mantendo as
 * quebras de linha. Vazio = nada pra traduzir (mantém o original).
 */
internal fun cleanSubtitleTranslateText(raw: String): String {
    var text = raw
    text = text.replace(Regex("\\{[^}]*\\}"), "")
    text = text.replace(Regex("<[^>]*>"), "")
    text = text.replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ")
    text = text.replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
    return text.lineSequence()
        .map { it.trim().replace(Regex("\\s+"), " ") }
        .filter { it.isNotEmpty() }
        .joinToString(separator = "\n")
        .takeIf { cleaned -> cleaned.any { it.isLetter() } }
        .orEmpty()
}
