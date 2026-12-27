package com.nuvio.app.features.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Narração da legenda ativa com o TTS do aparelho (lote 5, ideia do
 * NuvioTV .fast). Por perfil, desligada por padrão: sem ligar, nada
 * muda no player. [duckFraction] é quanto do volume do vídeo resta
 * enquanto a voz fala (1 = não abaixa, 0 = silencia o vídeo).
 */
data class SubtitleTtsSettings(
    val enabled: Boolean = false,
    val speechRate: Float = 1f,
    val duckFraction: Float = 0.3f,
) {
    fun normalized(): SubtitleTtsSettings = copy(
        speechRate = speechRate.coerceIn(MIN_SPEECH_RATE, MAX_SPEECH_RATE),
        duckFraction = duckFraction.coerceIn(0f, 1f),
    )

    companion object {
        const val MIN_SPEECH_RATE = 0.5f
        const val MAX_SPEECH_RATE = 2f
    }
}

internal expect object SubtitleTtsSettingsStorage {
    fun loadPayload(): String?
    fun savePayload(payload: String)
}

/** Por que a narração não está falando; o painel mostra, nunca silêncio sem motivo. */
enum class SubtitleTtsFailure {
    /** Motor de voz do aparelho não inicializou (sem TTS instalado/desativado). */
    ENGINE_UNAVAILABLE,

    /** O motor aceitou inicializar mas recusou falar a legenda. */
    SPEAK_FAILED,

    /** Sem voz no idioma da legenda; narra no idioma padrão do aparelho. */
    LANGUAGE_MISSING,
}

object SubtitleTtsRepository {
    private val _settings = MutableStateFlow(SubtitleTtsSettings())
    val settings: StateFlow<SubtitleTtsSettings> = _settings.asStateFlow()

    private val _failure = MutableStateFlow<SubtitleTtsFailure?>(null)

    /** Última falha da narração, pra UI avisar em vez de ficar muda sem explicação. */
    val failure: StateFlow<SubtitleTtsFailure?> = _failure.asStateFlow()

    fun reportFailure(failure: SubtitleTtsFailure) {
        _failure.value = failure
    }

    fun clearFailure() {
        _failure.value = null
    }

    /**
     * Idioma da legenda selecionada, avisado pelo painel de legendas.
     * Legenda externa de addon não declara idioma pro motor; sem essa
     * dica a voz falaria no idioma errado. Não persiste.
     */
    @Volatile
    var languageHint: String? = null
        private set

    private var hasLoaded = false

    fun ensureLoaded() {
        if (hasLoaded) return
        hasLoaded = true
        _settings.value = parsePayload(SubtitleTtsSettingsStorage.loadPayload())
    }

    fun current(): SubtitleTtsSettings {
        ensureLoaded()
        return _settings.value
    }

    fun update(settings: SubtitleTtsSettings) {
        ensureLoaded()
        val normalized = settings.normalized()
        if (normalized == _settings.value) return
        // Religar a narração limpa a falha antiga: o motor tenta de novo
        // e, se falhar outra vez, o aviso volta com o motivo atual.
        if (normalized.enabled && !_settings.value.enabled) clearFailure()
        _settings.value = normalized
        SubtitleTtsSettingsStorage.savePayload(
            listOf(
                if (normalized.enabled) "1" else "0",
                normalized.speechRate.toString(),
                normalized.duckFraction.toString(),
            ).joinToString(separator = ";"),
        )
    }

    fun setLanguageHint(language: String?) {
        languageHint = language?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun onProfileChanged() {
        hasLoaded = false
        languageHint = null
        clearFailure()
        _settings.value = SubtitleTtsSettings()
        ensureLoaded()
    }

    private fun parsePayload(payload: String?): SubtitleTtsSettings {
        val parts = payload?.split(";") ?: return SubtitleTtsSettings()
        if (parts.size != 3) return SubtitleTtsSettings()
        return SubtitleTtsSettings(
            enabled = parts[0] == "1",
            speechRate = parts[1].toFloatOrNull() ?: 1f,
            duckFraction = parts[2].toFloatOrNull() ?: 0.3f,
        ).normalized()
    }
}

/**
 * Texto da legenda pronto pra voz: sem tags ASS/HTML, sem marcação
 * SDH entre colchetes/parênteses e sem nome de quem fala em caixa
 * alta no começo da linha. Vazio = nada pra narrar.
 */
internal fun cleanSubtitleTtsText(raw: String): String {
    var text = raw
    text = text.replace(Regex("\\{[^}]*\\}"), " ")
    text = text.replace(Regex("<[^>]*>"), " ")
    text = text.replace("\\N", " ").replace("\\n", " ").replace("\\h", " ")
    text = text.replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
    val lines = text.lineSequence().map { line ->
        var cleaned = line.trim()
        cleaned = cleaned.replace(Regex("^[-–—]\\s*"), "")
        cleaned = cleaned.replace(Regex("\\[[^\\]]*\\]"), " ")
        cleaned = cleaned.replace(Regex("\\([^)]*\\)"), " ")
        // "JOÃO: fala" / "MARY-JANE: fala" — nome de quem fala não se narra.
        cleaned = cleaned.replace(Regex("^[A-ZÀ-Þ][A-ZÀ-Þ0-9 .'-]{1,30}:\\s*"), "")
        cleaned.trim()
    }.filter { it.isNotEmpty() }
    return lines.joinToString(separator = " ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .takeIf { cleaned -> cleaned.any { it.isLetterOrDigit() } }
        .orEmpty()
}
