package com.nuvio.app.features.usenet

import java.io.BufferedInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import kotlin.concurrent.thread

internal actual val usenetNzbLoopbackSupported: Boolean = true

internal actual fun serveUsenetNzb(bytes: ByteArray): UsenetNzbServerHandle? = LoopbackNzbServer(bytes)

/**
 * Serves one NZB, with its typed archive password inside, to the engine on this device only:
 * 127.0.0.1 on an ephemeral port, one unguessable path, GET only. Nothing is logged; the bytes
 * hold the password and leave only through that path.
 */
private class LoopbackNzbServer(private val bytes: ByteArray) : UsenetNzbServerHandle {
    private val path: String
    private val server: ServerSocket
    @Volatile private var closed = false

    override val url: String

    init {
        val tokenBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val token = buildString(tokenBytes.size * 2) {
            for (byte in tokenBytes) {
                val value = byte.toInt() and 0xFF
                append(HEX[value shr 4])
                append(HEX[value and 0x0F])
            }
        }
        path = "/$token.nzb"
        server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        url = "http://127.0.0.1:${server.localPort}$path"
        thread(isDaemon = true, name = "usenet-nzb-loopback") { acceptLoop() }
    }

    override fun close() {
        closed = true
        runCatching { server.close() }
    }

    private fun acceptLoop() {
        while (!closed) {
            val socket = try {
                server.accept()
            } catch (_: Exception) {
                // Closed with its session, or the socket failed: either way serving is over.
                return
            }
            runCatching { socket.use(::answer) }
        }
    }

    /** Answers one request: the NZB for a GET of the exact path, 404 for anything else. */
    private fun answer(socket: Socket) {
        socket.soTimeout = 10_000
        val input = BufferedInputStream(socket.getInputStream())
        val header = StringBuilder()
        var matched = 0
        while (header.length < MAX_HEADER_BYTES) {
            val next = input.read()
            if (next < 0) break
            header.append(next.toChar())
            matched = when {
                next == '\r'.code && (matched == 0 || matched == 2) -> matched + 1
                next == '\n'.code && (matched == 1 || matched == 3) -> matched + 1
                else -> 0
            }
            if (matched == 4) break
        }
        val requestLine = header.lineSequence().firstOrNull().orEmpty()
        val parts = requestLine.split(' ')
        val found = parts.size >= 2 && parts[0] == "GET" && parts[1].substringBefore('?') == path
        val output = socket.getOutputStream()
        if (found) {
            output.write(
                ("HTTP/1.1 200 OK\r\nContent-Type: application/x-nzb\r\n" +
                    "Content-Length: ${bytes.size}\r\nCache-Control: no-store\r\n" +
                    "Connection: close\r\n\r\n").encodeToByteArray(),
            )
            output.write(bytes)
        } else {
            output.write(
                ("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                    .encodeToByteArray(),
            )
        }
        output.flush()
    }

    private companion object {
        const val MAX_HEADER_BYTES = 16 * 1024
        const val HEX = "0123456789abcdef"
    }
}
