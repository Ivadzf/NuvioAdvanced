package com.nuvio.app.features.livetv

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.core.storage.ProfileScopedKey

actual object LiveTvStorage {
    private const val preferencesName = "nuvio_live_tv"
    private const val playlistUrlKey = "playlist_url"
    private const val playlistsBlobKey = "playlists_blob"
    private const val favoriteChannelIdsBlobKey = "favorite_channel_ids_blob"
    private const val lastWatchedChannelIdKey = "last_watched_channel_id"
    private const val recentChannelIdsBlobKey = "recent_channel_ids"
    private const val channelViewModeKey = "channel_view_mode"
    private const val navigationEnabledKey = "navigation_enabled"
    private const val stalkerSettingsKey = "stalker_settings"
    private const val xtreamSettingsKey = "xtream_settings"
    private const val epgSourcesBlobKey = "epg_sources_blob"
    private const val epgAutoDetectEnabledKey = "epg_auto_detect_enabled"
    private const val epgBrFallbackEnabledKey = "epg_br_fallback_enabled"
    private const val epgOverridesBlobKey = "epg_overrides_blob"
    private const val addonChannelsEnabledKey = "addon_channels_enabled"
    private const val groupDuplicatesEnabledKey = "group_duplicates_enabled"
    private const val programRemindersBlobKey = "program_reminders_blob"
    private const val sportsFollowedTeamsBlobKey = "sports_followed_teams_blob"
    private const val sportsHubPrefsBlobKey = "sports_hub_prefs_blob"
    private const val collapsedChannelGroupsBlobKey = "collapsed_channel_groups_blob"
    private const val vodSourcesBlobKey = "vod_sources_blob"
    private const val channelOrganizerBlobKey = "channel_organizer_blob"
    private const val channelSoundBlobKey = "channel_sound_blob"
    private const val recordingRulesBlobKey = "recording_rules_blob"
    private const val selectedChannelSourceKeyKey = "selected_channel_source_key"
    private const val vodMatchOverridesBlobKey = "vod_match_overrides_blob"

    private var preferences: SharedPreferences? = null

    fun initialize(context: Context) {
        preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
    }

    actual fun loadPlaylistUrl(): String? =
        preferences?.getString(ProfileScopedKey.of(playlistUrlKey), null)

    actual fun savePlaylistUrl(url: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(playlistUrlKey), url)
            ?.apply()
    }

    actual fun loadPlaylistsBlob(): String? =
        preferences?.getString(ProfileScopedKey.of(playlistsBlobKey), null)

    actual fun savePlaylistsBlob(blob: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(playlistsBlobKey), blob)
            ?.apply()
    }

    actual fun loadFavoriteChannelIdsBlob(): String? =
        preferences?.getString(ProfileScopedKey.of(favoriteChannelIdsBlobKey), null)

    actual fun saveFavoriteChannelIdsBlob(blob: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(favoriteChannelIdsBlobKey), blob)
            ?.apply()
    }

    actual fun loadLastWatchedChannelId(): String? =
        preferences?.getString(ProfileScopedKey.of(lastWatchedChannelIdKey), null)

    actual fun saveLastWatchedChannelId(channelId: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(lastWatchedChannelIdKey), channelId)
            ?.apply()
    }

    actual fun loadRecentChannelIdsBlob(): String? =
        preferences?.getString(ProfileScopedKey.of(recentChannelIdsBlobKey), null)

    actual fun saveRecentChannelIdsBlob(blob: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(recentChannelIdsBlobKey), blob)
            ?.apply()
    }

    actual fun loadChannelViewMode(): String? =
        preferences?.getString(ProfileScopedKey.of(channelViewModeKey), null)

    actual fun saveChannelViewMode(mode: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(channelViewModeKey), mode)
            ?.apply()
    }

    actual fun loadNavigationEnabled(): Boolean? {
        val preferences = preferences ?: return null
        val key = ProfileScopedKey.of(navigationEnabledKey)
        return if (preferences.contains(key)) preferences.getBoolean(key, true) else null
    }

    actual fun saveNavigationEnabled(enabled: Boolean) {
        preferences
            ?.edit()
            ?.putBoolean(ProfileScopedKey.of(navigationEnabledKey), enabled)
            ?.apply()
    }

    actual fun loadStalkerSettings(): LiveTvStalkerSettings =
        preferences?.getString(ProfileScopedKey.of(stalkerSettingsKey), null)
            ?.split('\u001F')
            ?.let { LiveTvStalkerSettings(it.getOrNull(0).orEmpty(), it.getOrNull(1).orEmpty(), it.getOrNull(2).orEmpty(), it.getOrNull(3).orEmpty(), it.getOrNull(4) != "false") }
            ?: LiveTvStalkerSettings()

    actual fun saveStalkerSettings(settings: LiveTvStalkerSettings) {
        preferences?.edit()?.putString(ProfileScopedKey.of(stalkerSettingsKey), listOf(settings.portalUrl, settings.macAddress, settings.username, settings.password, settings.isEnabled).joinToString("\u001F"))?.apply()
    }

    actual fun loadXtreamSettings(): LiveTvXtreamSettings =
        preferences?.getString(ProfileScopedKey.of(xtreamSettingsKey), null)
            ?.split('\u001F')
            ?.let { LiveTvXtreamSettings(it.getOrNull(0).orEmpty(), it.getOrNull(1).orEmpty(), it.getOrNull(2).orEmpty(), it.getOrNull(3) != "false") }
            ?: LiveTvXtreamSettings()

    actual fun saveXtreamSettings(settings: LiveTvXtreamSettings) {
        preferences?.edit()?.putString(ProfileScopedKey.of(xtreamSettingsKey), listOf(settings.serverUrl, settings.username, settings.password, settings.isEnabled).joinToString("\u001F"))?.apply()
    }

    actual fun publishNavigationVisibility(visible: Boolean) = Unit

    actual fun loadEpgSourcesBlob(): String? =
        preferences?.getString(ProfileScopedKey.of(epgSourcesBlobKey), null)

    actual fun saveEpgSourcesBlob(blob: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(epgSourcesBlobKey), blob)
            ?.apply()
    }

    actual fun loadEpgAutoDetectEnabled(): Boolean? {
        val preferences = preferences ?: return null
        val key = ProfileScopedKey.of(epgAutoDetectEnabledKey)
        return if (preferences.contains(key)) preferences.getBoolean(key, true) else null
    }

    actual fun saveEpgAutoDetectEnabled(enabled: Boolean) {
        preferences
            ?.edit()
            ?.putBoolean(ProfileScopedKey.of(epgAutoDetectEnabledKey), enabled)
            ?.apply()
    }

    actual fun loadEpgBrFallbackEnabled(): Boolean? {
        val preferences = preferences ?: return null
        val key = ProfileScopedKey.of(epgBrFallbackEnabledKey)
        return if (preferences.contains(key)) preferences.getBoolean(key, true) else null
    }

    actual fun saveEpgBrFallbackEnabled(enabled: Boolean) {
        preferences
            ?.edit()
            ?.putBoolean(ProfileScopedKey.of(epgBrFallbackEnabledKey), enabled)
            ?.apply()
    }

    actual fun loadAddonChannelsEnabled(): Boolean? {
        val preferences = preferences ?: return null
        val key = ProfileScopedKey.of(addonChannelsEnabledKey)
        return if (preferences.contains(key)) preferences.getBoolean(key, true) else null
    }

    actual fun saveAddonChannelsEnabled(enabled: Boolean) {
        preferences
            ?.edit()
            ?.putBoolean(ProfileScopedKey.of(addonChannelsEnabledKey), enabled)
            ?.apply()
    }

    actual fun loadGroupDuplicatesEnabled(): Boolean? {
        val preferences = preferences ?: return null
        val key = ProfileScopedKey.of(groupDuplicatesEnabledKey)
        return if (preferences.contains(key)) preferences.getBoolean(key, true) else null
    }

    actual fun saveGroupDuplicatesEnabled(enabled: Boolean) {
        preferences
            ?.edit()
            ?.putBoolean(ProfileScopedKey.of(groupDuplicatesEnabledKey), enabled)
            ?.apply()
    }

    actual fun loadProgramRemindersBlob(): String? =
        preferences?.getString(ProfileScopedKey.of(programRemindersBlobKey), null)

    actual fun saveProgramRemindersBlob(blob: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(programRemindersBlobKey), blob)
            ?.apply()
    }

    actual fun loadSportsFollowedTeamsBlob(): String? =
        preferences?.getString(ProfileScopedKey.of(sportsFollowedTeamsBlobKey), null)

    actual fun saveSportsFollowedTeamsBlob(blob: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(sportsFollowedTeamsBlobKey), blob)
            ?.apply()
    }

    actual fun loadSportsHubPrefsBlob(): String? =
        preferences?.getString(ProfileScopedKey.of(sportsHubPrefsBlobKey), null)

    actual fun saveSportsHubPrefsBlob(blob: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(sportsHubPrefsBlobKey), blob)
            ?.apply()
    }

    actual fun loadCollapsedChannelGroupsBlob(): String? =
        preferences?.getString(ProfileScopedKey.of(collapsedChannelGroupsBlobKey), null)

    actual fun saveCollapsedChannelGroupsBlob(blob: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(collapsedChannelGroupsBlobKey), blob)
            ?.apply()
    }

    actual fun loadEpgOverridesBlob(): String? =
        preferences?.getString(ProfileScopedKey.of(epgOverridesBlobKey), null)

    actual fun saveEpgOverridesBlob(blob: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(epgOverridesBlobKey), blob)
            ?.apply()
    }

    actual fun loadVodSourcesBlob(): String? =
        preferences?.getString(ProfileScopedKey.of(vodSourcesBlobKey), null)

    actual fun saveVodSourcesBlob(blob: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(vodSourcesBlobKey), blob)
            ?.apply()
    }

    actual fun loadChannelOrganizerBlob(): String? =
        preferences?.getString(ProfileScopedKey.of(channelOrganizerBlobKey), null)

    actual fun saveChannelOrganizerBlob(blob: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(channelOrganizerBlobKey), blob)
            ?.apply()
    }

    actual fun loadChannelSoundBlob(): String? =
        preferences?.getString(ProfileScopedKey.of(channelSoundBlobKey), null)

    actual fun saveChannelSoundBlob(blob: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(channelSoundBlobKey), blob)
            ?.apply()
    }

    actual fun loadRecordingRulesBlob(): String? =
        preferences?.getString(ProfileScopedKey.of(recordingRulesBlobKey), null)

    actual fun saveRecordingRulesBlob(blob: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(recordingRulesBlobKey), blob)
            ?.apply()
    }

    actual fun loadSelectedChannelSourceKey(): String? =
        preferences?.getString(ProfileScopedKey.of(selectedChannelSourceKeyKey), null)

    actual fun saveSelectedChannelSourceKey(key: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(selectedChannelSourceKeyKey), key)
            ?.apply()
    }

    actual fun loadVodMatchOverridesBlob(): String? =
        preferences?.getString(ProfileScopedKey.of(vodMatchOverridesBlobKey), null)

    actual fun saveVodMatchOverridesBlob(blob: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(vodMatchOverridesBlobKey), blob)
            ?.apply()
    }

    actual fun hasConfigForProfile(profileId: Int): Boolean {
        val preferences = preferences ?: return false
        return liveTvStoredConfigHasSource(
            playlistUrl = preferences.getString(ProfileScopedKey.of(playlistUrlKey, profileId), null),
            playlistsBlob = preferences.getString(ProfileScopedKey.of(playlistsBlobKey, profileId), null),
            stalkerBlob = preferences.getString(ProfileScopedKey.of(stalkerSettingsKey, profileId), null),
            xtreamBlob = preferences.getString(ProfileScopedKey.of(xtreamSettingsKey, profileId), null),
            vodSourcesBlob = preferences.getString(ProfileScopedKey.of(vodSourcesBlobKey, profileId), null),
        )
    }

    actual fun copyConfigFromProfile(sourceProfileId: Int): Boolean {
        val preferences = preferences ?: return false
        if (!hasConfigForProfile(sourceProfileId)) return false
        val editor = preferences.edit()
        LiveTvConfigCopyStringKeys.forEach { baseKey ->
            val value = preferences.getString(ProfileScopedKey.of(baseKey, sourceProfileId), null)
            if (value == null) {
                editor.remove(ProfileScopedKey.of(baseKey))
            } else {
                editor.putString(ProfileScopedKey.of(baseKey), value)
            }
        }
        LiveTvConfigCopyBooleanKeys.forEach { baseKey ->
            val sourceKey = ProfileScopedKey.of(baseKey, sourceProfileId)
            if (preferences.contains(sourceKey)) {
                editor.putBoolean(ProfileScopedKey.of(baseKey), preferences.getBoolean(sourceKey, true))
            } else {
                editor.remove(ProfileScopedKey.of(baseKey))
            }
        }
        editor.apply()
        return true
    }
}
