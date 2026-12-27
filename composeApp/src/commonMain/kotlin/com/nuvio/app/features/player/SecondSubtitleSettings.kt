package com.nuvio.app.features.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Segunda legenda simultânea (ex.: PT em cima, EN embaixo p/ estudar
 * idioma). Por perfil, desligada por padrão: sem ligar, nada muda no
 * player. [language] é a chave de idioma preferida da segunda legenda
 * (ex.: "en", "pt-br"), salva ao escolher no painel; não confundir com
 * `secondaryPreferredSubtitleLanguage`, que é só o fallback da legenda
 * principal. Estilo/fonte são os da legenda principal, sem ajuste próprio.
 */
data class SecondSubtitleSettings(
    val enabled: Boolean = false,
    val language: String? = null,
) {
    fun normalized(): SecondSubtitleSettings = copy(
        language = language?.trim()?.lowercase()?.takeIf { it.isNotEmpty() },
    )
}

internal expect object SecondSubtitleSettingsStorage {
    fun loadPayload(): String?
    fun savePayload(payload: String)
}

internal fun encodeSecondSubtitlePayload(settings: SecondSubtitleSettings): String {
    val normalized = settings.normalized()
    return listOf(
        if (normalized.enabled) "1" else "0",
        normalized.language.orEmpty(),
    ).joinToString(separator = ";")
}

internal fun parseSecondSubtitlePayload(payload: String?): SecondSubtitleSettings {
    val parts = payload?.split(";") ?: return SecondSubtitleSettings()
    if (parts.size != 2) return SecondSubtitleSettings()
    return SecondSubtitleSettings(
        enabled = parts[0] == "1",
        language = parts[1].takeIf { it.isNotEmpty() },
    ).normalized()
}

object SecondSubtitleRepository {
    private val _settings = MutableStateFlow(SecondSubtitleSettings())
    val settings: StateFlow<SecondSubtitleSettings> = _settings.asStateFlow()

    private var hasLoaded = false

    fun ensureLoaded() {
        if (hasLoaded) return
        hasLoaded = true
        _settings.value = parseSecondSubtitlePayload(SecondSubtitleSettingsStorage.loadPayload())
    }

    fun current(): SecondSubtitleSettings {
        ensureLoaded()
        return _settings.value
    }

    fun update(settings: SecondSubtitleSettings) {
        ensureLoaded()
        val normalized = settings.normalized()
        if (normalized == _settings.value) return
        _settings.value = normalized
        SecondSubtitleSettingsStorage.savePayload(encodeSecondSubtitlePayload(normalized))
    }

    fun onProfileChanged() {
        hasLoaded = false
        _settings.value = SecondSubtitleSettings()
        ensureLoaded()
    }
}

/** Legenda de imagem (PGS/VobSub/DVB): não dá pra desenhar como segunda. */
internal fun SubtitleTrack.isBitmapSubtitle(): Boolean = when (formatBadge) {
    SubtitleFormatBadge.PGS,
    SubtitleFormatBadge.VOBSUB,
    SubtitleFormatBadge.DVB,
    -> true

    SubtitleFormatBadge.ASS,
    null,
    -> false
}

/**
 * Guarda da seleção: a segunda legenda nunca pode ser a mesma opção da
 * principal (mesma faixa embutida ou mesmo addon), nem faixa de imagem.
 */
internal fun secondSubtitleBuiltInAllowed(
    track: SubtitleTrack,
    primarySubtitleIndex: Int,
    primaryIsCustom: Boolean,
): Boolean {
    if (track.isBitmapSubtitle()) return false
    if (!primaryIsCustom && track.index == primarySubtitleIndex) return false
    return true
}

internal fun secondSubtitleAddonAllowed(
    addon: AddonSubtitle,
    primaryAddonSubtitle: AddonSubtitle?,
    primaryIsCustom: Boolean,
): Boolean {
    if (!primaryIsCustom) return true
    val primary = primaryAddonSubtitle ?: return true
    return addon.selectionKey != primary.selectionKey && addon.url != primary.url
}
