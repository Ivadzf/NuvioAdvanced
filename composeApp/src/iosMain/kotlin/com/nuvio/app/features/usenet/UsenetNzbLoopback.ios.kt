package com.nuvio.app.features.usenet

/**
 * iOS has no loopback NZB server yet, so a typed archive password cannot reach the engine there:
 * releases whose NZB itself carries the password still open, and the app says so plainly instead
 * of failing silently. Remembered passwords are stored the same, ready for when this lands.
 */
internal actual val usenetNzbLoopbackSupported: Boolean = false

internal actual fun serveUsenetNzb(bytes: ByteArray): UsenetNzbServerHandle? = null
