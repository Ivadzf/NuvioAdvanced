package com.nuvio.app.core.network

internal actual object DnsPlatform {
    actual val isSupported: Boolean = false
    actual fun load(): String? = null
    actual fun save(storageId: String) = Unit
    actual fun loadCustomUrl(): String? = null
    actual fun saveCustomUrl(url: String) = Unit
    actual fun apply(provider: DnsProvider, customUrl: String) = Unit
    actual suspend fun test(provider: DnsProvider, customUrl: String): DnsTestResult =
        DnsTestResult(success = false, elapsedMs = 0, addressCount = 0, errorMessage = "Not supported")
}

internal actual fun platformHttpEngine(): io.ktor.client.engine.HttpClientEngine? = null
