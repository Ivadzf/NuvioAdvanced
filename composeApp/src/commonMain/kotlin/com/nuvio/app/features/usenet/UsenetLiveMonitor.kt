package com.nuvio.app.features.usenet

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * The live Usenet session as the monitor shows it: which indexer listed the release, what each
 * provider has done for it so far and how fast articles are arriving. Names are the ones the user
 * gave their sources (or a plain "Provider N" for an addon's servers); no URL, host, username or
 * key ever reaches this snapshot, so it is safe to show and to keep after the session ends.
 */
data class UsenetLiveProvider(
    val name: String,
    val articles: Long = 0,
    val bytes: Long = 0,
    val missing: Long = 0,
    val errors: Long = 0,
    /** The session's first byte from this provider, when the engine measured one. */
    val firstByteMs: Long? = null,
)

data class UsenetLiveMonitor(
    /** The indexer that listed the release, when a built-in search did; null for an addon's. */
    val indexerName: String? = null,
    val providers: List<UsenetLiveProvider> = emptyList(),
    /** Article bytes per second across providers, from the last two engine reports. */
    val bytesPerSecond: Long = 0,
    /** Articles the engine had to fill from another provider, when it reports them. */
    val filledArticles: Long = 0,
    /** The engine's stream failure kind for this session, when one happened. */
    val failure: String? = null,
    val startedAtMs: Long = 0,
    val updatedAtMs: Long = 0,
    /** False once the session closed; the last counts stay as the session's summary. */
    val live: Boolean = true,
) {
    val totalBytes: Long get() = providers.sumOf { it.bytes }
    val totalArticles: Long get() = providers.sumOf { it.articles }
    val totalMissing: Long get() = providers.sumOf { it.missing }
    val totalErrors: Long get() = providers.sumOf { it.errors }
}

/** One provider line of an engine report, named by its index in the session's servers. */
internal data class UsenetProviderReportLine(
    val server: Int,
    val articles: Long,
    val bytes: Long,
    val missing: Long,
    val errors: Long,
    val firstByteMs: Long?,
)

/** What one engine diagnostics answer says about the live session; every field may be absent. */
internal data class UsenetDiagnosticsReading(
    val providers: List<UsenetProviderReportLine> = emptyList(),
    val filledArticles: Long = 0,
    val failure: String? = null,
)

/**
 * Reads the engine's session diagnostics (or a session close answer, which carries the same
 * providers array). Defensive on purpose: an older pinned engine may send only startup marks,
 * and a monitor that shows less beats one that crashes the player.
 */
internal fun parseUsenetDiagnostics(body: String): UsenetDiagnosticsReading {
    val root = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
        ?: return UsenetDiagnosticsReading()
    val lines = runCatching { root["providers"]?.jsonArray }.getOrNull().orEmpty().mapNotNull { element ->
        val obj = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
        val server = obj.intOrNull("server") ?: return@mapNotNull null
        UsenetProviderReportLine(
            server = server,
            articles = (obj.longOrNull("articles") ?: 0).coerceAtLeast(0),
            bytes = (obj.longOrNull("bytes") ?: 0).coerceAtLeast(0),
            missing = (obj.longOrNull("missing") ?: 0).coerceAtLeast(0),
            errors = (obj.longOrNull("errors") ?: 0).coerceAtLeast(0),
            firstByteMs = obj.doubleOrNull("ttfbMs")
                ?.takeIf { it > 0 && it.isFinite() }
                ?.let { kotlin.math.round(it).toLong() },
        )
    }
    return UsenetDiagnosticsReading(
        providers = lines,
        filledArticles = (root.longOrNull("filledArticles") ?: 0).coerceAtLeast(0),
        failure = root.stringOrNull("streamFailure")?.takeIf { it.isNotBlank() },
    )
}

private fun JsonObject.intOrNull(key: String): Int? =
    runCatching { this[key]?.jsonPrimitive?.intOrNull }.getOrNull()

private fun JsonObject.longOrNull(key: String): Long? =
    runCatching { this[key]?.jsonPrimitive?.longOrNull }.getOrNull()

private fun JsonObject.doubleOrNull(key: String): Double? =
    runCatching { this[key]?.jsonPrimitive?.doubleOrNull }.getOrNull()

private fun JsonObject.stringOrNull(key: String): String? =
    runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()

/**
 * Folds one diagnostics reading into [previous]: provider lines keep their display names by
 * server index, two listings of one provider merge, and the speed is the byte delta over the
 * time between readings. A reading without providers (older engine) keeps the last counts.
 */
internal fun mergeUsenetDiagnostics(
    previous: UsenetLiveMonitor,
    reading: UsenetDiagnosticsReading,
    providerNames: List<String>,
    nowMs: Long,
): UsenetLiveMonitor {
    if (reading.providers.isEmpty()) {
        return previous.copy(
            filledArticles = maxOf(previous.filledArticles, reading.filledArticles),
            failure = reading.failure ?: previous.failure,
            updatedAtMs = nowMs,
        )
    }
    val merged = linkedMapOf<String, UsenetLiveProvider>()
    reading.providers.forEach { line ->
        val name = providerNames.getOrNull(line.server) ?: "Provider ${line.server + 1}"
        val known = merged[name]
        merged[name] = if (known == null) {
            UsenetLiveProvider(
                name = name,
                articles = line.articles,
                bytes = line.bytes,
                missing = line.missing,
                errors = line.errors,
                firstByteMs = line.firstByteMs,
            )
        } else {
            known.copy(
                articles = known.articles + line.articles,
                bytes = known.bytes + line.bytes,
                missing = known.missing + line.missing,
                errors = known.errors + line.errors,
                firstByteMs = known.firstByteMs ?: line.firstByteMs,
            )
        }
    }
    val providers = merged.values.toList()
    val elapsedMs = nowMs - previous.updatedAtMs
    val byteDelta = providers.sumOf { it.bytes } - previous.totalBytes
    val speed = if (elapsedMs > 0 && byteDelta > 0 && previous.updatedAtMs > 0) {
        byteDelta * 1_000 / elapsedMs
    } else {
        0
    }
    return previous.copy(
        providers = providers,
        bytesPerSecond = speed,
        filledArticles = maxOf(previous.filledArticles, reading.filledArticles),
        failure = reading.failure ?: previous.failure,
        updatedAtMs = nowMs,
    )
}

/** "1.4 GB" / "320 MB" / "12 KB" for article bytes; one decimal past KB. */
internal fun formatUsenetBytes(bytes: Long): String {
    if (bytes < 1_024) return "$bytes B"
    val units = listOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = -1
    while (value >= 1_024 && unit < units.lastIndex) {
        value /= 1_024
        unit++
    }
    val rounded = kotlin.math.round(value * 10) / 10
    val text = if (rounded == rounded.toLong().toDouble()) {
        rounded.toLong().toString()
    } else {
        rounded.toString()
    }
    return "$text ${units[unit]}"
}

/** Article arrival speed for the monitor; empty when nothing is arriving. */
internal fun formatUsenetSpeed(bytesPerSecond: Long): String =
    if (bytesPerSecond <= 0) "" else "${formatUsenetBytes(bytesPerSecond)}/s"
