package com.nuvio.app.features.trailer

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Per-profile switch for the hold-to-preview trailer inside poster cards
 * (Lote 3, frente 4). Default is on: nothing plays on its own, the preview
 * only starts on a long press and only on an unmetered (Wi-Fi) connection,
 * so the current long-press menu stays one tap away on the preview itself
 * and comes back untouched when this is off or the network is metered.
 */
object CardPreviewSettingsRepository {
    private val _enabled = MutableStateFlow(true)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private var hasLoaded = false

    fun ensureLoaded() {
        if (hasLoaded) return
        hasLoaded = true
        _enabled.value = CardPreviewSettingsStorage.loadPayload() != PAYLOAD_OFF
    }

    fun isEnabled(): Boolean {
        ensureLoaded()
        return _enabled.value
    }

    fun setEnabled(enabled: Boolean) {
        ensureLoaded()
        if (_enabled.value == enabled) return
        _enabled.value = enabled
        CardPreviewSettingsStorage.savePayload(if (enabled) PAYLOAD_ON else PAYLOAD_OFF)
    }

    fun onProfileChanged() {
        hasLoaded = false
        _enabled.value = true
        ensureLoaded()
    }

    private const val PAYLOAD_ON = "on"
    private const val PAYLOAD_OFF = "off"
}

internal expect object CardPreviewSettingsStorage {
    fun loadPayload(): String?
    fun savePayload(payload: String)
}
