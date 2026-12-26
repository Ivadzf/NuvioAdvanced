package com.nuvio.app.features.kids

import com.nuvio.app.core.storage.ProfileScopedKey
import platform.Foundation.NSUserDefaults

internal actual object KidsModeStorage {
    private const val settingsKey = "kids_mode_config"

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
