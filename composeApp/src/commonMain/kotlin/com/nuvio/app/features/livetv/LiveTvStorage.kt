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
}
