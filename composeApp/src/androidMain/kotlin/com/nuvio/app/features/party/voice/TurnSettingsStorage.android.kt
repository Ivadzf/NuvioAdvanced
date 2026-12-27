package com.nuvio.app.features.party.voice

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.core.storage.ProfileScopedKey

/**
 * URL do relay TURN próprio (vazio = padrão do Advanced, "off" = desligado), por perfil. Só a URL fica salva —
 * credencial TURN nunca vai para disco (cache em memória com TTL).
 */
internal actual object TurnSettingsStorage {
    private const val preferencesName = "nuvio_party_voice_turn"
    private const val urlKey = "turn_worker_url"

    private var preferences: SharedPreferences? = null

    fun initialize(context: Context) {
        preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
    }

    actual fun loadUrl(): String? =
        preferences?.getString(ProfileScopedKey.of(urlKey), null)

    actual fun saveUrl(url: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(urlKey), url)
            ?.apply()
    }
}
