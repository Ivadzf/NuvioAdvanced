package com.nuvio.app.features.player

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.core.storage.ProfileScopedKey

actual object SubtitleTranslateSettingsStorage {
    private const val preferencesName = "nuvio_subtitle_translate_settings"
    private const val payloadKey = "subtitle_translate_payload"

    private var preferences: SharedPreferences? = null

    fun initialize(context: Context) {
        preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
    }

    actual fun loadPayload(): String? =
        preferences?.getString(ProfileScopedKey.of(payloadKey), null)

    actual fun savePayload(payload: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(payloadKey), payload)
            ?.apply()
    }
}

internal actual fun prefetchSubtitleTranslateModel() {
    MlKitSubtitleTranslator.prefetchModel()
}

internal actual fun refreshDownloadedSubtitleTranslateModels() {
    MlKitSubtitleTranslator.refreshDownloadedModels()
}

internal actual fun deleteDownloadedSubtitleTranslateModel(language: String) {
    MlKitSubtitleTranslator.deleteDownloadedModel(language)
}
