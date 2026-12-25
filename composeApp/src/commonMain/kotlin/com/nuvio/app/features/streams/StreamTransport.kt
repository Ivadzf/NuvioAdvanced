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

/**
 * Transport of what is actually playing, for the player's expanded
 * controls. Same classification as the card, with the playback reality
 * on top: a torrent playing through the local engine is P2P (never the
 * loopback HTTP the player reads), a prepared Usenet stream is
 * Usenet/NNTP (same loopback trap), and a source with no stream item
 * (live TV) is classified by its URL scheme. Local files and loopback
 * URLs get no badge: there is no transport to name.
 */
internal fun playerTransport(
    stream: StreamItem?,
    torrentActive: Boolean,
    playbackUrl: String?,
): StreamTransport? {
    if (torrentActive) {
        return stream?.transport()?.takeIf { it.kind == StreamTransportKind.P2P }
            ?: StreamTransport(kind = StreamTransportKind.P2P)
    }
    if (stream != null && !stream.nzbUrl.isNullOrBlank()) {
        return StreamTransport(
            kind = if (stream.nzbServers.isNotEmpty()) {
                StreamTransportKind.NNTP
            } else {
                StreamTransportKind.USENET
            },
        )
    }
    stream?.transport()
        ?.takeIf { it.kind != StreamTransportKind.EXTERNAL }
        ?.let { return it }
    val url = playbackUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (url.isLoopbackUrl()) return null
    return when {
        url.startsWith("https://", ignoreCase = true) ->
            StreamTransport(kind = StreamTransportKind.HTTPS)
        url.startsWith("http://", ignoreCase = true) ->
            StreamTransport(kind = StreamTransportKind.HTTP)
        else -> null
    }
}

private fun String.isLoopbackUrl(): Boolean {
    val host = substringAfter("://", "")
        .substringBefore('/')
        .substringBefore('?')
        .substringAfter('@')
        .lowercase()
    return host == "localhost" || host.startsWith("localhost:") ||
        host == "127.0.0.1" || host.startsWith("127.0.0.1:") ||
        host == "[::1]" || host.startsWith("[::1]:") ||
        host == "0.0.0.0" || host.startsWith("0.0.0.0:")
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
