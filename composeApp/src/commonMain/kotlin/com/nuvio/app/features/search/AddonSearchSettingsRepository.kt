package com.nuvio.app.features.search

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Per-profile choice of which addons take part in search results
 * (issue #1). Excluded addons keep working everywhere else: home
 * catalogs, streams and live TV are untouched. Default is empty,
 * meaning every addon participates, as before.
 */
object AddonSearchSettingsRepository {
    private val _excludedManifestUrls = MutableStateFlow<Set<String>>(emptySet())
    val excludedManifestUrls: StateFlow<Set<String>> = _excludedManifestUrls.asStateFlow()

    private var hasLoaded = false

    fun ensureLoaded() {
        if (hasLoaded) return
        hasLoaded = true
        _excludedManifestUrls.value = AddonSearchSettingsStorage.loadPayload()
            ?.lineSequence()
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            .orEmpty()
    }

    fun isIncludedInSearch(manifestUrl: String): Boolean {
        ensureLoaded()
        return manifestUrl !in _excludedManifestUrls.value
    }

    fun setIncludedInSearch(manifestUrl: String, included: Boolean) {
        ensureLoaded()
        val current = _excludedManifestUrls.value
        val updated = if (included) current - manifestUrl else current + manifestUrl
        if (updated == current) return
        _excludedManifestUrls.value = updated
        AddonSearchSettingsStorage.savePayload(updated.joinToString(separator = "\n"))
    }

    fun onProfileChanged() {
        hasLoaded = false
        _excludedManifestUrls.value = emptySet()
        ensureLoaded()
    }
}
