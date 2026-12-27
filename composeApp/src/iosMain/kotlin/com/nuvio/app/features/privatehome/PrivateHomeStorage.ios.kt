package com.nuvio.app.features.privatehome

import com.nuvio.app.core.storage.ProfileScopedKey
import platform.Foundation.NSUserDefaults

internal actual object PrivateHomeStorage {
    private const val settingsKey = "private_home_payload"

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
