package com.nuvio.app.features.party.voice

import com.nuvio.app.core.storage.ProfileScopedKey
import platform.Foundation.NSUserDefaults

/**
 * URL do relay TURN próprio (vazio = padrão do Advanced, "off" = desligado), por perfil. A voz no iOS segue
 * indisponível na fase 1, mas a configuração já fica guardada do
 * mesmo jeito que no Android.
 */
internal actual object TurnSettingsStorage {
    private const val urlKey = "turn_worker_url"

    actual fun loadUrl(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(urlKey))

    actual fun saveUrl(url: String) {
        NSUserDefaults.standardUserDefaults.setObject(url, forKey = ProfileScopedKey.of(urlKey))
    }
}
