package com.nuvio.app.features.player

import com.nuvio.app.core.storage.ProfileScopedKey
import platform.Foundation.NSUserDefaults

actual object SubtitleTranslateSettingsStorage {
    private const val payloadKey = "subtitle_translate_payload"

    actual fun loadPayload(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(payloadKey))

    actual fun savePayload(payload: String) {
        NSUserDefaults.standardUserDefaults.setObject(payload, forKey = ProfileScopedKey.of(payloadKey))
    }
}

internal actual fun prefetchSubtitleTranslateModel() = Unit

internal actual fun retrySubtitleTranslateModelDownload() = Unit

internal actual fun refreshDownloadedSubtitleTranslateModels() = Unit

internal actual fun deleteDownloadedSubtitleTranslateModel(language: String) = Unit
