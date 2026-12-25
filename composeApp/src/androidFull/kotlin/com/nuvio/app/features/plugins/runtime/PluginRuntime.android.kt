package com.nuvio.app.features.plugins.runtime

import android.os.Process
import com.dokar.quickjs.QuickJs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

internal val pluginDispatcher: CoroutineDispatcher =
    Executors.newFixedThreadPool(MAX_CONCURRENT_PLUGINS) { runnable ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            runnable.run()
        }, "plugin-worker").apply {
            isDaemon = true
        }
    }.asCoroutineDispatcher()

// Plugin JS blocks its thread (synchronous QuickJS evaluation and a runBlocking fetch bridge),
// and a scraper that times out keeps that thread until the evaluation timeout. Running it on the
// shared Dispatchers.Default pool let a few hung scrapers starve addon/stream loading (#3000);
// the dedicated pool above existed for this but nothing dispatched to it on Android.
internal suspend fun <T> withPluginThread(block: suspend () -> T): T =
    withContext(pluginDispatcher) { block() }

internal fun QuickJs.configurePluginRuntime() {
    evaluationTimeoutMillis = PLUGIN_TIMEOUT_MS
}
