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
        // Cache em disco do motor online (cacheDir); o contexto em si
        // não fica guardado aqui, só o arquivo dentro do tradutor.
        OnlineSubtitleTranslator.initialize(context.applicationContext)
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
    // Motor online não usa modelo: prefetch só baixa no ML Kit.
    if (SubtitleTranslateRepository.current().engine !=
        SubtitleTranslateEngine.ML_KIT
    ) {
        return
    }
    MlKitSubtitleTranslator.prefetchModel()
}

internal actual fun retrySubtitleTranslateModelDownload() {
    MlKitSubtitleTranslator.retryModelDownload()
}

internal actual fun refreshDownloadedSubtitleTranslateModels() {
    MlKitSubtitleTranslator.refreshDownloadedModels()
}

internal actual fun deleteDownloadedSubtitleTranslateModel(language: String) {
    MlKitSubtitleTranslator.deleteDownloadedModel(language)
}
