package com.nuvio.app.features.usenet

/**
 * A one-purpose loopback server for a single NZB with a typed archive password injected: the
 * engine fetches it from [url] (an unguessable path on 127.0.0.1) instead of the indexer, so the
 * password reaches the engine inside the NZB it already knows how to read. It stays up while its
 * engine session lives, since the engine may fetch the NZB again to recover, and [close] ends it
 * with the session.
 */
internal interface UsenetNzbServerHandle {
    val url: String
    fun close()
}

/** Whether this platform can serve an injected NZB over loopback; checked before downloading one. */
internal expect val usenetNzbLoopbackSupported: Boolean

/**
 * Serves [bytes] as an NZB over loopback until the returned handle is closed; null where that is
 * not supported. Throws when the server cannot start.
 */
internal expect fun serveUsenetNzb(bytes: ByteArray): UsenetNzbServerHandle?
