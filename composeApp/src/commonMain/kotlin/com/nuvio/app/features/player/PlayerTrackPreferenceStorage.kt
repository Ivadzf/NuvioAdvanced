package com.nuvio.app.features.player

data class PersistedPlayerTrackPreference(
    val subtitleType: String? = null,
    val subtitleLanguage: String? = null,
    val subtitleName: String? = null,
    val subtitleTrackId: String? = null,
    val addonSubtitleId: String? = null,
    val addonSubtitleUrl: String? = null,
    val addonSubtitleAddonName: String? = null,
    val audioLanguage: String? = null,
    val audioName: String? = null,
    val audioTrackId: String? = null,
    val subtitleIsForced: Boolean? = null,
    /** [SeriesAudioSubtitleMode] persistido ("sub"/"dub"); null = padrao/manual. */
    val audioSubtitleMode: String? = null,
)

object PersistedSubtitleSelectionType {
    const val INTERNAL = "INTERNAL"
    const val ADDON = "ADDON"
    const val DISABLED = "DISABLED"
}

/**
 * Preferencia audio/legenda por serie, acima da preferencia geral de idioma e
 * abaixo da escolha manual de faixa daquele titulo.
 * Sub = audio original + legenda no idioma do aparelho.
 * Dub = audio no idioma do aparelho, sem legenda (forced segue a opcao global).
 */
enum class SeriesAudioSubtitleMode {
    Sub,
    Dub,
    ;

    companion object {
        fun parse(raw: String?): SeriesAudioSubtitleMode? = when (raw?.trim()?.lowercase()) {
            "sub" -> Sub
            "dub" -> Dub
            else -> null
        }

        fun persist(mode: SeriesAudioSubtitleMode?): String? = when (mode) {
            Sub -> "sub"
            Dub -> "dub"
            null -> null
        }
    }
}

/** Chave reservada, no mesmo store por perfil, p/ a regra global de anime. */
internal const val AnimeAudioSubtitleRuleContentId = "__anime_audio_subtitle_rule__"

internal fun loadSeriesAudioSubtitleMode(contentId: String): SeriesAudioSubtitleMode? =
    SeriesAudioSubtitleMode.parse(PlayerTrackPreferenceStorage.load(contentId)?.audioSubtitleMode)

internal fun saveSeriesAudioSubtitleMode(contentId: String, mode: SeriesAudioSubtitleMode?) {
    if (contentId.isBlank()) return
    val current = PlayerTrackPreferenceStorage.load(contentId) ?: PersistedPlayerTrackPreference()
    PlayerTrackPreferenceStorage.save(
        contentId,
        if (mode == null) {
            current.copy(audioSubtitleMode = null)
        } else {
            // Escolher Sub/Dub substitui a faixa manual salva, senao ela venceria sempre.
            current.copy(
                audioSubtitleMode = SeriesAudioSubtitleMode.persist(mode),
                subtitleType = null,
                subtitleLanguage = null,
                subtitleName = null,
                subtitleTrackId = null,
                addonSubtitleId = null,
                addonSubtitleUrl = null,
                addonSubtitleAddonName = null,
                audioLanguage = null,
                audioName = null,
                audioTrackId = null,
                subtitleIsForced = null,
            )
        },
    )
}

internal fun loadAnimeAudioSubtitleMode(): SeriesAudioSubtitleMode? =
    loadSeriesAudioSubtitleMode(AnimeAudioSubtitleRuleContentId)

internal fun saveAnimeAudioSubtitleMode(mode: SeriesAudioSubtitleMode?) {
    // A regra global nao tem faixa manual p/ limpar; grava so o modo.
    val current = PlayerTrackPreferenceStorage.load(AnimeAudioSubtitleRuleContentId)
        ?: PersistedPlayerTrackPreference()
    PlayerTrackPreferenceStorage.save(
        AnimeAudioSubtitleRuleContentId,
        current.copy(audioSubtitleMode = SeriesAudioSubtitleMode.persist(mode)),
    )
}

internal expect object PlayerTrackPreferenceStorage {
    fun load(contentId: String): PersistedPlayerTrackPreference?
    fun save(contentId: String, preference: PersistedPlayerTrackPreference)
    fun loadSubtitleDelayMs(videoId: String): Int?
    fun saveSubtitleDelayMs(videoId: String, delayMs: Int)
    fun loadAudioDelayMs(audioOutputKey: String): Int?
    fun saveAudioDelayMs(audioOutputKey: String, delayMs: Int)
}
