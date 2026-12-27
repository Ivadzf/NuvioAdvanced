package com.nuvio.app.features.privatehome

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.core.storage.ProfileScopedKey

internal actual object PrivateHomeStorage {
    private const val preferencesName = "nuvio_private_home"
    private const val settingsKey = "private_home_payload"

    private var preferences: SharedPreferences? = null

    fun initialize(context: Context) {
        preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
    }

    actual fun load(): String? = preferences?.getString(ProfileScopedKey.of(settingsKey), null)

    actual fun save(value: String) {
        preferences?.edit()?.putString(ProfileScopedKey.of(settingsKey), value)?.apply()
    }

    actual fun clear(profileIndex: Int) {
        preferences?.edit()
            ?.remove(ProfileScopedKey.of(settingsKey, profileIndex))
            ?.apply()
    }
}
