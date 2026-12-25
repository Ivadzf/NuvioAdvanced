package com.nuvio.app.features.downloads

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Per-show opt-in for Smart Downloads, scoped to the active profile.
 *
 * Smart Downloads never manages a show on its own: auto-download and auto-delete
 * only act on shows the user explicitly enabled here (on top of the global
 * switches in [SmartDownloadsSettings]). Persisted as one metaId per line via
 * [DownloadsStorage] under a profile-scoped key, same pattern as the downloads
 * payload.
 */
object SmartSeriesDownloads {
    private val lock = SynchronizedObject()
    private val _enabledMetaIds = MutableStateFlow<Set<String>>(emptySet())

    /** MetaIds of the shows opted in for the active profile. */
    val enabledMetaIds: StateFlow<Set<String>> = _enabledMetaIds.asStateFlow()

    private var hasLoaded = false

    fun ensureLoaded() {
        synchronized(lock) {
            if (hasLoaded) return
            hasLoaded = true
            _enabledMetaIds.value = decodeSmartSeriesPayload(DownloadsStorage.loadSmartSeriesPayload())
        }
    }

    fun isEnabled(metaId: String): Boolean {
        val normalized = metaId.trim()
        if (normalized.isEmpty()) return false
        ensureLoaded()
        return normalized in _enabledMetaIds.value
    }

    fun setEnabled(metaId: String, enabled: Boolean) {
        val normalized = metaId.trim()
        if (normalized.isEmpty()) return
        ensureLoaded()
        synchronized(lock) {
            val current = _enabledMetaIds.value
            val updated = if (enabled) current + normalized else current - normalized
            if (updated == current) return
            _enabledMetaIds.value = updated
            DownloadsStorage.saveSmartSeriesPayload(encodeSmartSeriesPayload(updated))
        }
    }

    /** Reloads the opt-ins for the profile that just became active. */
    fun onProfileChanged() {
        synchronized(lock) {
            hasLoaded = true
            _enabledMetaIds.value = decodeSmartSeriesPayload(DownloadsStorage.loadSmartSeriesPayload())
        }
    }

    /**
     * Resets in-memory state on sign-out. Must not write storage: by the time
     * this runs the active profile has already been reset, so a write would
     * land on another profile's key (same rule as DownloadsRepository).
     */
    fun clearLocalState() {
        synchronized(lock) {
            hasLoaded = false
            _enabledMetaIds.value = emptySet()
        }
    }
}

internal fun encodeSmartSeriesPayload(metaIds: Set<String>): String =
    metaIds.map(String::trim).filter(String::isNotEmpty).sorted().joinToString(separator = "\n")

internal fun decodeSmartSeriesPayload(payload: String?): Set<String> =
    payload?.split('\n')?.map(String::trim)?.filter(String::isNotEmpty)?.toSet().orEmpty()
