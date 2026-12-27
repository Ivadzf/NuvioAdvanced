package com.nuvio.app.core.network

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * DNS choice for the whole app on this device (not per profile): it has to
 * apply before any profile exists (sign-in, sync, addon manifests) and
 * switching profiles must not tear down live connections. SYSTEM is the
 * default and keeps the previous behaviour untouched.
 */
enum class DnsProvider(val storageId: String, val displayName: String) {
    SYSTEM("system", "System"),
    CLOUDFLARE("cloudflare", "Cloudflare"),
    GOOGLE("google", "Google"),
    ADGUARD("adguard", "AdGuard"),
    QUAD9("quad9", "Quad9"),
    CUSTOM("custom", "Custom"),
    ;

    companion object {
        fun fromStorage(id: String?): DnsProvider = entries.firstOrNull { it.storageId == id } ?: SYSTEM
    }
}

/**
 * Validates and normalizes a user-typed DNS-over-HTTPS endpoint, or returns
 * null when it cannot be used. HTTPS only (plain HTTP would defeat the
 * point), no userinfo, no fragment; a missing path becomes /dns-query, the
 * path every public DoH resolver expects. A query string is kept (some
 * resolvers need a token in it) and the dns parameter is appended to it.
 */
fun normalizeCustomDohUrl(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() } || '#' in trimmed) return null
    val rest = trimmed.removePrefix("https://")
    if (rest == trimmed) return null
    val authority = rest.substringBefore('/').substringBefore('?')
    if (authority.isEmpty() || '@' in authority) return null
    val host = authority.substringBefore(':')
    val port = authority.substringAfter(':', "")
    if (port.isNotEmpty() && port.toIntOrNull() !in 1..65535) return null
    if (!isValidDohHost(host)) return null
    val tail = rest.substring(authority.length)
    val path = tail.substringBefore('?')
    val query = tail.substringAfter('?', "")
    val normalizedPath = when {
        path.isEmpty() || path == "/" -> "/dns-query"
        path.endsWith("/") -> path.trimEnd('/').ifEmpty { "/dns-query" }
        else -> path
    }
    return buildString {
        append("https://")
        append(authority.lowercase())
        append(normalizedPath)
        if (query.isNotEmpty()) append('?').append(query)
    }
}

private fun isValidDohHost(host: String): Boolean {
    if (host.length !in 1..253) return false
    // IPv4 literal (e.g. a self-hosted resolver reached by address).
    if (host.all { it.isDigit() || it == '.' }) {
        val parts = host.split('.')
        return parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }
    }
    return host.split('.').all { label ->
        label.length in 1..63 &&
            label.all { it.isLetterOrDigit() || it == '-' } &&
            !label.startsWith('-') && !label.endsWith('-')
    }
}

/** Host part of a normalized custom DoH URL, for labels; null when invalid. */
fun customDohHost(url: String): String? =
    normalizeCustomDohUrl(url)?.removePrefix("https://")?.substringBefore('/')?.substringBefore(':')

data class DnsTestResult(
    val success: Boolean,
    val elapsedMs: Long,
    val addressCount: Int,
    val errorMessage: String? = null,
)

internal expect object DnsPlatform {
    val isSupported: Boolean
    fun load(): String?
    fun save(storageId: String)
    fun loadCustomUrl(): String?
    fun saveCustomUrl(url: String)
    fun apply(provider: DnsProvider, customUrl: String)
    suspend fun test(provider: DnsProvider, customUrl: String): DnsTestResult
}

object DnsSettingsRepository {
    val isSupported: Boolean get() = DnsPlatform.isSupported

    private val _provider = MutableStateFlow(DnsProvider.SYSTEM)
    val provider: StateFlow<DnsProvider> = _provider.asStateFlow()

    private val _customUrl = MutableStateFlow("")
    val customUrl: StateFlow<String> = _customUrl.asStateFlow()

    /**
     * Emits the provider display name each time a DoH lookup failed and the
     * system DNS answered instead (throttled on the platform side), so the
     * UI can warn once instead of failing silently.
     */
    private val _fallbackNotices = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val fallbackNotices: SharedFlow<String> = _fallbackNotices.asSharedFlow()

    private var loaded = false

    fun ensureLoaded() {
        if (loaded) return
        loaded = true
        _customUrl.value = DnsPlatform.loadCustomUrl()?.let(::normalizeCustomDohUrl).orEmpty()
        val stored = DnsProvider.fromStorage(DnsPlatform.load())
        // A custom provider without a usable URL would resolve nothing;
        // fall back to the system default instead of breaking lookups.
        _provider.value = if (stored == DnsProvider.CUSTOM && _customUrl.value.isEmpty()) {
            DnsProvider.SYSTEM
        } else {
            stored
        }
    }

    fun setProvider(provider: DnsProvider) {
        ensureLoaded()
        if (provider == DnsProvider.CUSTOM && _customUrl.value.isEmpty()) return
        if (_provider.value == provider) return
        _provider.value = provider
        DnsPlatform.save(provider.storageId)
        DnsPlatform.apply(provider, _customUrl.value)
    }

    /** Returns false when [rawUrl] is not a usable DoH endpoint. */
    fun setCustomUrl(rawUrl: String): Boolean {
        ensureLoaded()
        val normalized = normalizeCustomDohUrl(rawUrl) ?: return false
        _customUrl.value = normalized
        _provider.value = DnsProvider.CUSTOM
        DnsPlatform.saveCustomUrl(normalized)
        DnsPlatform.save(DnsProvider.CUSTOM.storageId)
        DnsPlatform.apply(DnsProvider.CUSTOM, normalized)
        return true
    }

    suspend fun test(provider: DnsProvider, customUrl: String): DnsTestResult =
        DnsPlatform.test(provider, customUrl)

    internal fun notifyFallback(providerDisplayName: String) {
        _fallbackNotices.tryEmit(providerDisplayName)
    }
}

internal expect fun platformHttpEngine(): io.ktor.client.engine.HttpClientEngine?
