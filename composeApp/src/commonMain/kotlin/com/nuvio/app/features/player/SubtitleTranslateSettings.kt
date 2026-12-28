package com.nuvio.app.features.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Tradução da legenda principal no aparelho (ML Kit, grátis e offline
 * depois do modelo). Por perfil, desligada por padrão: sem ligar, nada
 * muda no player e nenhum modelo é baixado. [downloadConsented] registra
 * o consentimento explícito pro download do modelo (~30 MB por idioma);
 * ligar sem consentir não baixa nada. [targetLanguage] é código ML Kit
 * ("pt", "en", "es"); o idioma de origem vem da faixa selecionada.
 * Português do ML Kit é genérico, não pt-BR — a UI avisa.
 */
data class SubtitleTranslateSettings(
    val enabled: Boolean = false,
    val targetLanguage: String = "pt",
    val downloadConsented: Boolean = false,
) {
    fun normalized(): SubtitleTranslateSettings = copy(
        targetLanguage = targetLanguage.trim().lowercase()
            .takeIf { it in SUPPORTED_TARGETS } ?: "pt",
    )

    companion object {
        val SUPPORTED_TARGETS = listOf("pt", "en", "es")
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
    ).joinToString(separator = ";")
}

internal fun parseSubtitleTranslatePayload(payload: String?): SubtitleTranslateSettings {
    val parts = payload?.split(";") ?: return SubtitleTranslateSettings()
    if (parts.size != 3) return SubtitleTranslateSettings()
    return SubtitleTranslateSettings(
        enabled = parts[0] == "1",
        targetLanguage = parts[1],
        downloadConsented = parts[2] == "1",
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
        if (!normalized.enabled) _status.value = SubtitleTranslateStatus.IDLE
        _settings.value = normalized
        SubtitleTranslateSettingsStorage.savePayload(
            encodeSubtitleTranslatePayload(normalized),
        )
    }

    fun reportStatus(status: SubtitleTranslateStatus) {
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
        sourceLanguageHint = language?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun onProfileChanged() {
        hasLoaded = false
        sourceLanguageHint = null
        _status.value = SubtitleTranslateStatus.IDLE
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
