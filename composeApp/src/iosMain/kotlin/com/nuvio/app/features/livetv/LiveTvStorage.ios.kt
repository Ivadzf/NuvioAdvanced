package com.nuvio.app.features.livetv

import com.nuvio.app.core.storage.ProfileScopedKey
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSUserDefaults

actual object LiveTvStorage {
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
    private const val nativeNavigationVisibleKey = "NuvioLiveTvNavigationVisible"
    private const val nativeNavigationDidChangeNotification = "NuvioLiveTvNavigationVisibilityDidChange"

    actual fun loadPlaylistUrl(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(playlistUrlKey))

    actual fun savePlaylistUrl(url: String) {
        NSUserDefaults.standardUserDefaults.setObject(url, forKey = ProfileScopedKey.of(playlistUrlKey))
    }

    actual fun loadPlaylistsBlob(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(playlistsBlobKey))

    actual fun savePlaylistsBlob(blob: String) {
        NSUserDefaults.standardUserDefaults.setObject(blob, forKey = ProfileScopedKey.of(playlistsBlobKey))
    }

    actual fun loadFavoriteChannelIdsBlob(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(favoriteChannelIdsBlobKey))

    actual fun saveFavoriteChannelIdsBlob(blob: String) {
        NSUserDefaults.standardUserDefaults.setObject(blob, forKey = ProfileScopedKey.of(favoriteChannelIdsBlobKey))
    }

    actual fun loadLastWatchedChannelId(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(lastWatchedChannelIdKey))

    actual fun saveLastWatchedChannelId(channelId: String) {
        NSUserDefaults.standardUserDefaults.setObject(channelId, forKey = ProfileScopedKey.of(lastWatchedChannelIdKey))
    }

    actual fun loadRecentChannelIdsBlob(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(recentChannelIdsBlobKey))

    actual fun saveRecentChannelIdsBlob(blob: String) {
        NSUserDefaults.standardUserDefaults.setObject(blob, forKey = ProfileScopedKey.of(recentChannelIdsBlobKey))
    }

    actual fun loadChannelViewMode(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(channelViewModeKey))

    actual fun saveChannelViewMode(mode: String) {
        NSUserDefaults.standardUserDefaults.setObject(mode, forKey = ProfileScopedKey.of(channelViewModeKey))
    }

    actual fun loadNavigationEnabled(): Boolean? {
        val defaults = NSUserDefaults.standardUserDefaults
        val key = ProfileScopedKey.of(navigationEnabledKey)
        return if (defaults.objectForKey(key) == null) null else defaults.boolForKey(key)
    }

    actual fun saveNavigationEnabled(enabled: Boolean) {
        NSUserDefaults.standardUserDefaults.setBool(
            enabled,
            forKey = ProfileScopedKey.of(navigationEnabledKey),
        )
    }

    actual fun loadStalkerSettings(): LiveTvStalkerSettings =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(stalkerSettingsKey))
            ?.split('\u001F')
            ?.let { LiveTvStalkerSettings(it.getOrNull(0).orEmpty(), it.getOrNull(1).orEmpty(), it.getOrNull(2).orEmpty(), it.getOrNull(3).orEmpty(), it.getOrNull(4) != "false") }
            ?: LiveTvStalkerSettings()

    actual fun saveStalkerSettings(settings: LiveTvStalkerSettings) {
        NSUserDefaults.standardUserDefaults.setObject(listOf(settings.portalUrl, settings.macAddress, settings.username, settings.password, settings.isEnabled).joinToString("\u001F"), forKey = ProfileScopedKey.of(stalkerSettingsKey))
    }

    actual fun loadXtreamSettings(): LiveTvXtreamSettings =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(xtreamSettingsKey))
            ?.split('\u001F')
            ?.let { LiveTvXtreamSettings(it.getOrNull(0).orEmpty(), it.getOrNull(1).orEmpty(), it.getOrNull(2).orEmpty(), it.getOrNull(3) != "false") }
            ?: LiveTvXtreamSettings()

    actual fun saveXtreamSettings(settings: LiveTvXtreamSettings) {
        NSUserDefaults.standardUserDefaults.setObject(listOf(settings.serverUrl, settings.username, settings.password, settings.isEnabled).joinToString("\u001F"), forKey = ProfileScopedKey.of(xtreamSettingsKey))
    }

    actual fun publishNavigationVisibility(visible: Boolean) {
        NSUserDefaults.standardUserDefaults.setBool(visible, forKey = nativeNavigationVisibleKey)
        NSNotificationCenter.defaultCenter.postNotificationName(
            nativeNavigationDidChangeNotification,
            null,
        )
    }

    actual fun loadEpgSourcesBlob(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(epgSourcesBlobKey))

    actual fun saveEpgSourcesBlob(blob: String) {
        NSUserDefaults.standardUserDefaults.setObject(blob, forKey = ProfileScopedKey.of(epgSourcesBlobKey))
    }

    actual fun loadEpgAutoDetectEnabled(): Boolean? {
        val defaults = NSUserDefaults.standardUserDefaults
        val key = ProfileScopedKey.of(epgAutoDetectEnabledKey)
        return if (defaults.objectForKey(key) == null) null else defaults.boolForKey(key)
    }

    actual fun saveEpgAutoDetectEnabled(enabled: Boolean) {
        NSUserDefaults.standardUserDefaults.setBool(
            enabled,
            forKey = ProfileScopedKey.of(epgAutoDetectEnabledKey),
        )
    }

    actual fun loadEpgBrFallbackEnabled(): Boolean? {
        val defaults = NSUserDefaults.standardUserDefaults
        val key = ProfileScopedKey.of(epgBrFallbackEnabledKey)
        return if (defaults.objectForKey(key) == null) null else defaults.boolForKey(key)
    }

    actual fun saveEpgBrFallbackEnabled(enabled: Boolean) {
        NSUserDefaults.standardUserDefaults.setBool(
            enabled,
            forKey = ProfileScopedKey.of(epgBrFallbackEnabledKey),
        )
    }

    actual fun loadAddonChannelsEnabled(): Boolean? {
        val defaults = NSUserDefaults.standardUserDefaults
        val key = ProfileScopedKey.of(addonChannelsEnabledKey)
        return if (defaults.objectForKey(key) == null) null else defaults.boolForKey(key)
    }

    actual fun saveAddonChannelsEnabled(enabled: Boolean) {
        NSUserDefaults.standardUserDefaults.setBool(
            enabled,
            forKey = ProfileScopedKey.of(addonChannelsEnabledKey),
        )
    }

    actual fun loadGroupDuplicatesEnabled(): Boolean? {
        val defaults = NSUserDefaults.standardUserDefaults
        val key = ProfileScopedKey.of(groupDuplicatesEnabledKey)
        return if (defaults.objectForKey(key) == null) null else defaults.boolForKey(key)
    }

    actual fun saveGroupDuplicatesEnabled(enabled: Boolean) {
        NSUserDefaults.standardUserDefaults.setBool(
            enabled,
            forKey = ProfileScopedKey.of(groupDuplicatesEnabledKey),
        )
    }

    actual fun loadProgramRemindersBlob(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(programRemindersBlobKey))

    actual fun saveProgramRemindersBlob(blob: String) {
        NSUserDefaults.standardUserDefaults.setObject(blob, forKey = ProfileScopedKey.of(programRemindersBlobKey))
    }

    actual fun loadSportsFollowedTeamsBlob(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(sportsFollowedTeamsBlobKey))

    actual fun saveSportsFollowedTeamsBlob(blob: String) {
        NSUserDefaults.standardUserDefaults.setObject(blob, forKey = ProfileScopedKey.of(sportsFollowedTeamsBlobKey))
    }

    actual fun loadSportsHubPrefsBlob(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(sportsHubPrefsBlobKey))

    actual fun saveSportsHubPrefsBlob(blob: String) {
        NSUserDefaults.standardUserDefaults.setObject(blob, forKey = ProfileScopedKey.of(sportsHubPrefsBlobKey))
    }

    actual fun loadCollapsedChannelGroupsBlob(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(collapsedChannelGroupsBlobKey))

    actual fun saveCollapsedChannelGroupsBlob(blob: String) {
        NSUserDefaults.standardUserDefaults.setObject(blob, forKey = ProfileScopedKey.of(collapsedChannelGroupsBlobKey))
    }

    actual fun loadEpgOverridesBlob(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(epgOverridesBlobKey))

    actual fun saveEpgOverridesBlob(blob: String) {
        NSUserDefaults.standardUserDefaults.setObject(blob, forKey = ProfileScopedKey.of(epgOverridesBlobKey))
    }

    actual fun loadVodSourcesBlob(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(vodSourcesBlobKey))

    actual fun saveVodSourcesBlob(blob: String) {
        NSUserDefaults.standardUserDefaults.setObject(blob, forKey = ProfileScopedKey.of(vodSourcesBlobKey))
    }

    actual fun loadChannelOrganizerBlob(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(channelOrganizerBlobKey))

    actual fun saveChannelOrganizerBlob(blob: String) {
        NSUserDefaults.standardUserDefaults.setObject(blob, forKey = ProfileScopedKey.of(channelOrganizerBlobKey))
    }

    actual fun loadChannelSoundBlob(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(channelSoundBlobKey))

    actual fun saveChannelSoundBlob(blob: String) {
        NSUserDefaults.standardUserDefaults.setObject(blob, forKey = ProfileScopedKey.of(channelSoundBlobKey))
    }

    actual fun loadRecordingRulesBlob(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(recordingRulesBlobKey))

    actual fun saveRecordingRulesBlob(blob: String) {
        NSUserDefaults.standardUserDefaults.setObject(blob, forKey = ProfileScopedKey.of(recordingRulesBlobKey))
    }

    actual fun loadSelectedChannelSourceKey(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(selectedChannelSourceKeyKey))

    actual fun saveSelectedChannelSourceKey(key: String) {
        NSUserDefaults.standardUserDefaults.setObject(key, forKey = ProfileScopedKey.of(selectedChannelSourceKeyKey))
    }

    actual fun loadVodMatchOverridesBlob(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(vodMatchOverridesBlobKey))

    actual fun saveVodMatchOverridesBlob(blob: String) {
        NSUserDefaults.standardUserDefaults.setObject(blob, forKey = ProfileScopedKey.of(vodMatchOverridesBlobKey))
    }

    actual fun hasConfigForProfile(profileId: Int): Boolean {
        val defaults = NSUserDefaults.standardUserDefaults
        return liveTvStoredConfigHasSource(
            playlistUrl = defaults.stringForKey(ProfileScopedKey.of(playlistUrlKey, profileId)),
            playlistsBlob = defaults.stringForKey(ProfileScopedKey.of(playlistsBlobKey, profileId)),
            stalkerBlob = defaults.stringForKey(ProfileScopedKey.of(stalkerSettingsKey, profileId)),
            xtreamBlob = defaults.stringForKey(ProfileScopedKey.of(xtreamSettingsKey, profileId)),
            vodSourcesBlob = defaults.stringForKey(ProfileScopedKey.of(vodSourcesBlobKey, profileId)),
        )
    }

    actual fun copyConfigFromProfile(sourceProfileId: Int): Boolean {
        if (!hasConfigForProfile(sourceProfileId)) return false
        val defaults = NSUserDefaults.standardUserDefaults
        LiveTvConfigCopyStringKeys.forEach { baseKey ->
            val value = defaults.stringForKey(ProfileScopedKey.of(baseKey, sourceProfileId))
            if (value == null) {
                defaults.removeObjectForKey(ProfileScopedKey.of(baseKey))
            } else {
                defaults.setObject(value, forKey = ProfileScopedKey.of(baseKey))
            }
        }
        LiveTvConfigCopyBooleanKeys.forEach { baseKey ->
            val sourceKey = ProfileScopedKey.of(baseKey, sourceProfileId)
            if (defaults.objectForKey(sourceKey) == null) {
                defaults.removeObjectForKey(ProfileScopedKey.of(baseKey))
            } else {
                defaults.setBool(defaults.boolForKey(sourceKey), forKey = ProfileScopedKey.of(baseKey))
            }
        }
        return true
    }
}
