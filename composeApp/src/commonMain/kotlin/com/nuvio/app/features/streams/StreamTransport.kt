package com.nuvio.app.features.streams

import com.nuvio.app.features.debrid.DebridProviders

// Selo de transporte no card da fonte, ideia adaptada do JOTV
// (LucasR0cha/JOTV-Android, Apache-2.0): identificar pelo tipo real da
// fonte, nao pelo texto do addon. So classifica com dado que o modelo ja
// tem; sem dado, sem selo (nada de inventar transporte).

internal enum class StreamTransportKind {
    HTTPS,
    HTTP,
    P2P,
    DEBRID_READY,
    DEBRID_DOWNLOAD,
    DEBRID,
    USENET,
    NNTP,
    YOUTUBE,
    EXTERNAL,
}

internal data class StreamTransport(
    val kind: StreamTransportKind,
    val providerLabel: String? = null,
    val seeds: Int? = null,
)

internal fun StreamItem.transport(): StreamTransport? {
    if (isUsenet) {
        return StreamTransport(
            kind = if (nzbServers.isNotEmpty()) {
                StreamTransportKind.NNTP
            } else {
                StreamTransportKind.USENET
            },
        )
    }

    debridCacheStatus?.let { status ->
        val provider = DebridProviders.shortName(status.providerId)
            .ifBlank { status.providerName.trim() }
            .ifBlank { DebridProviders.displayName(status.providerId) }
            .takeIf { it.isNotBlank() }
        return StreamTransport(
            kind = when (status.state) {
                StreamDebridCacheState.CACHED -> StreamTransportKind.DEBRID_READY
                StreamDebridCacheState.NOT_CACHED -> StreamTransportKind.DEBRID_DOWNLOAD
                StreamDebridCacheState.CHECKING,
                StreamDebridCacheState.UNKNOWN -> StreamTransportKind.DEBRID
            },
            providerLabel = provider,
        )
    }

    val resolve = clientResolve
    if (resolve != null && resolve.type.equals("debrid", ignoreCase = true)) {
        val provider = resolve.service?.trim()?.takeIf { it.isNotBlank() }?.let { service ->
            DebridProviders.shortName(service).ifBlank { service }
        }
        return StreamTransport(
            kind = when (resolve.isCached) {
                true -> StreamTransportKind.DEBRID_READY
                false -> StreamTransportKind.DEBRID_DOWNLOAD
                null -> StreamTransportKind.DEBRID
            },
            providerLabel = provider,
        )
    }

    if (debridResolved) {
        return StreamTransport(kind = StreamTransportKind.DEBRID_READY)
    }

    if (isTorrentStream) {
        return StreamTransport(kind = StreamTransportKind.P2P, seeds = seedCount())
    }

    playableDirectUrl?.let { url ->
        return when {
            url.startsWith("https://", ignoreCase = true) ->
                StreamTransport(kind = StreamTransportKind.HTTPS)
            url.startsWith("http://", ignoreCase = true) ->
                StreamTransport(kind = StreamTransportKind.HTTP)
            else -> null
        }
    }

    if (youTubeIdToResolve != null) {
        return StreamTransport(kind = StreamTransportKind.YOUTUBE)
    }

    if (shouldOpenExternally) {
        return StreamTransport(kind = StreamTransportKind.EXTERNAL)
    }

    return null
}

// Seeds so quando o addon declara no texto (ex.: "14 seeds", "👤 14");
// sem declaracao, o selo fica so "P2P".
private fun StreamItem.seedCount(): Int? {
    val text = listOfNotNull(name, title, description).joinToString(" ")
    val patterns = listOf(
        Regex("""(\d{1,6})\s*(?:seeds?|seeders?)\b""", RegexOption.IGNORE_CASE),
        Regex("""👤\s*(\d{1,6})"""),
    )
    for (pattern in patterns) {
        pattern.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
    }
    return null
}
