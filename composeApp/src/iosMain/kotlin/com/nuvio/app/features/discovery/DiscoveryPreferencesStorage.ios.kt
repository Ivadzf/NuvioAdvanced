package com.nuvio.app.features.discovery

import com.nuvio.app.core.storage.ProfileScopedKey
import platform.Foundation.NSUserDefaults

internal actual object DiscoveryPreferencesStorage {
    private const val settingsKey = "discovery_preferences"

    actual fun load(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(settingsKey))

    actual fun save(value: String) {
        NSUserDefaults.standardUserDefaults.setObject(
            value,
            forKey = ProfileScopedKey.of(settingsKey),
        )
    }

    actual fun clear(profileIndex: Int) {
        NSUserDefaults.standardUserDefaults.removeObjectForKey(
            ProfileScopedKey.of(settingsKey, profileIndex),
        )
    }
}
