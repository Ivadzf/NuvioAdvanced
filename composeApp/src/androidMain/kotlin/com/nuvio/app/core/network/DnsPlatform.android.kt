package com.nuvio.app.core.network

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns

internal actual object DnsPlatform {
    private const val preferencesName = "nuvio_network"
    private const val providerKey = "dns_provider"
    private const val customUrlKey = "dns_custom_url"
    private var preferences: SharedPreferences? = null

    fun initialize(context: Context) {
        preferences = context.applicationContext.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
        val customUrl = loadCustomUrl()?.let(::normalizeCustomDohUrl).orEmpty()
        val stored = DnsProvider.fromStorage(load())
        NuvioDns.apply(
            if (stored == DnsProvider.CUSTOM && customUrl.isEmpty()) DnsProvider.SYSTEM else stored,
            customUrl,
        )
    }

    actual val isSupported: Boolean = true

    actual fun load(): String? = preferences?.getString(providerKey, null)

    actual fun save(storageId: String) {
        preferences?.edit()?.putString(providerKey, storageId)?.apply()
    }

    actual fun loadCustomUrl(): String? = preferences?.getString(customUrlKey, null)

    actual fun saveCustomUrl(url: String) {
        preferences?.edit()?.putString(customUrlKey, url)?.apply()
    }

    actual fun apply(provider: DnsProvider, customUrl: String) {
        NuvioDns.apply(provider, customUrl)
    }

    actual suspend fun test(provider: DnsProvider, customUrl: String): DnsTestResult =
        withContext(Dispatchers.IO) {
            val startedAt = SystemClock.elapsedRealtime()
            try {
                val count = if (provider == DnsProvider.SYSTEM) {
                    Dns.SYSTEM.lookup(TEST_HOST).size
                } else {
                    val endpoint = DohEndpoint.forProvider(provider, customUrl)
                        ?: throw IllegalArgumentException("Invalid DNS over HTTPS URL")
                    DohClient.resolve(endpoint, TEST_HOST).addresses.size
                }
                DnsTestResult(
                    success = count > 0,
                    elapsedMs = SystemClock.elapsedRealtime() - startedAt,
                    addressCount = count,
                    errorMessage = if (count > 0) null else "No addresses returned",
                )
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                DnsTestResult(
                    success = false,
                    elapsedMs = SystemClock.elapsedRealtime() - startedAt,
                    addressCount = 0,
                    errorMessage = error.message ?: error.javaClass.simpleName,
                )
            }
        }

    private const val TEST_HOST = "example.com"
}

internal actual fun platformHttpEngine(): io.ktor.client.engine.HttpClientEngine? =
    io.ktor.client.engine.okhttp.OkHttp.create { preconfigured = SharedOkHttpClient.base }
