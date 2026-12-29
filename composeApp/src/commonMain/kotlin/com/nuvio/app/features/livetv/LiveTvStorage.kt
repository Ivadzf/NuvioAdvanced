package com.nuvio.app.features.livetv

internal expect object LiveTvStorage {
    fun loadPlaylistUrl(): String?
    fun savePlaylistUrl(url: String)
    fun loadPlaylistsBlob(): String?
    fun savePlaylistsBlob(blob: String)
    fun loadFavoriteChannelIdsBlob(): String?
    fun saveFavoriteChannelIdsBlob(blob: String)
    fun loadLastWatchedChannelId(): String?
    fun saveLastWatchedChannelId(channelId: String)
    fun loadRecentChannelIdsBlob(): String?
    fun saveRecentChannelIdsBlob(blob: String)
    fun loadChannelViewMode(): String?
    fun saveChannelViewMode(mode: String)
    fun loadNavigationEnabled(): Boolean?
    fun saveNavigationEnabled(enabled: Boolean)
    fun loadStalkerSettings(): LiveTvStalkerSettings
    fun saveStalkerSettings(settings: LiveTvStalkerSettings)
    fun loadXtreamSettings(): LiveTvXtreamSettings
    fun saveXtreamSettings(settings: LiveTvXtreamSettings)
    fun publishNavigationVisibility(visible: Boolean)
    fun loadEpgSourcesBlob(): String?
    fun saveEpgSourcesBlob(blob: String)
    fun loadEpgAutoDetectEnabled(): Boolean?
    fun saveEpgAutoDetectEnabled(enabled: Boolean)
    fun loadEpgBrFallbackEnabled(): Boolean?
    fun saveEpgBrFallbackEnabled(enabled: Boolean)
    fun loadEpgOverridesBlob(): String?
    fun saveEpgOverridesBlob(blob: String)
    fun loadAddonChannelsEnabled(): Boolean?
    fun saveAddonChannelsEnabled(enabled: Boolean)
    fun loadGroupDuplicatesEnabled(): Boolean?
    fun saveGroupDuplicatesEnabled(enabled: Boolean)
    fun loadProgramRemindersBlob(): String?
    fun saveProgramRemindersBlob(blob: String)
    fun loadSportsFollowedTeamsBlob(): String?
    fun saveSportsFollowedTeamsBlob(blob: String)
    // Preferencias do SportsHub (liga favorita/recolhida, esconder
    // placar), do perfil; nao copia na copia de configuracao.
    fun loadSportsHubPrefsBlob(): String?
    fun saveSportsHubPrefsBlob(blob: String)
    // Grupos de canais recolhidos (10129), do perfil; nao copia na
    // copia de configuracao entre perfis.
    fun loadCollapsedChannelGroupsBlob(): String?
    fun saveCollapsedChannelGroupsBlob(blob: String)
    fun loadVodSourcesBlob(): String?
    fun saveVodSourcesBlob(blob: String)
    // Organizador de canais, som por canal e regras de gravacao:
    // do perfil (chave com perfil, como favoritos), nao copiam na
    // copia de configuracao entre perfis.
    fun loadChannelOrganizerBlob(): String?
    fun saveChannelOrganizerBlob(blob: String)
    fun loadChannelSoundBlob(): String?
    fun saveChannelSoundBlob(blob: String)
    fun loadRecordingRulesBlob(): String?
    fun saveRecordingRulesBlob(blob: String)
    // Fonte de canais escolhida (seletor da TV ao vivo), do perfil;
    // vazio = todas as fontes. Nao copia na copia de configuracao.
    fun loadSelectedChannelSourceKey(): String?
    fun saveSelectedChannelSourceKey(key: String)
    // Correspondencia manual do On Demand (TMDB), do perfil; nao
    // copia na copia de configuracao nem entra em backup/sync.
    fun loadVodMatchOverridesBlob(): String?
    fun saveVodMatchOverridesBlob(blob: String)

    // Frente 4: copiar a configuracao de TV ao vivo de outro perfil para
    // o perfil ativo. So fontes/guia/interruptores (listas abaixo);
    // favoritos, recentes, lembretes, times seguidos, modo de
    // visualizacao e visibilidade no menu sao do perfil e nao copiam.
    // O override de EPG copia junto: com as mesmas fontes, o casamento
    // manual continua valendo. Credenciais ficam no aparelho.
    fun hasConfigForProfile(profileId: Int): Boolean
    fun copyConfigFromProfile(sourceProfileId: Int): Boolean
}

internal val LiveTvConfigCopyStringKeys: List<String> = listOf(
    "playlist_url",
    "playlists_blob",
    "stalker_settings",
    "xtream_settings",
    "epg_sources_blob",
    "epg_overrides_blob",
    "vod_sources_blob",
)

internal val LiveTvConfigCopyBooleanKeys: List<String> = listOf(
    "epg_auto_detect_enabled",
    "epg_br_fallback_enabled",
    "addon_channels_enabled",
    "group_duplicates_enabled",
)

// Fonte de verdade configurada (nao so interruptor/guia): sem isso, copiar
// apagaria as fontes do perfil destino com vazio.
internal fun liveTvStoredConfigHasSource(
    playlistUrl: String?,
    playlistsBlob: String?,
    stalkerBlob: String?,
    xtreamBlob: String?,
    vodSourcesBlob: String? = null,
): Boolean {
    if (!playlistUrl.isNullOrBlank()) return true
    val playlists = playlistsBlob?.trim().orEmpty()
    if (playlists.isNotEmpty() && playlists != "[]" && playlists != "{}") return true
    val stalker = stalkerBlob?.split('\u001F').orEmpty()
    if (!stalker.getOrNull(0).isNullOrBlank() && !stalker.getOrNull(1).isNullOrBlank()) return true
    val xtream = xtreamBlob?.split('\u001F').orEmpty()
    if (!xtream.getOrNull(0).isNullOrBlank() && !xtream.getOrNull(1).isNullOrBlank() &&
        !xtream.getOrNull(2).isNullOrBlank()
    ) {
        return true
    }
    if (decodeLiveTvVodSources(vodSourcesBlob.orEmpty()).any { it.isConfigured }) return true
    return false
}
