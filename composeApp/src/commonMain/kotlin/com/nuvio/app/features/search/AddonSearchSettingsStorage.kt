package com.nuvio.app.features.search

internal expect object AddonSearchSettingsStorage {
    fun loadPayload(): String?
    fun savePayload(payload: String)
}
