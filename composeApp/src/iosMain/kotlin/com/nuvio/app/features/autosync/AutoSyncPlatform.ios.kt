package com.nuvio.app.features.autosync

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readAvailable
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringConvertEncodingToNSStringEncoding
import platform.CoreFoundation.CFStringConvertIANACharSetNameToEncoding
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.Foundation.NSData
import platform.Foundation.NSFileHandle
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSStringEncoding
import platform.Foundation.NSURL
import platform.Foundation.create
import platform.posix.memcpy

/** Container index range requests: short timeouts, like Android's dedicated client. */
private val containerIndexHttpClient: HttpClient by lazy {
    HttpClient(Darwin) {
        followRedirects = true
        expectSuccess = false
        install(HttpTimeout) {
            connectTimeoutMillis = 3_000
            socketTimeoutMillis = 4_000
            requestTimeoutMillis = 5_000
        }
    }
}

/** Subtitle downloads. */
private val subtitleHttpClient: HttpClient by lazy {
    HttpClient(Darwin) {
        followRedirects = true
        expectSuccess = false
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 30_000
            requestTimeoutMillis = 30_000
        }
    }
}

internal actual suspend fun <T> autoSyncHttpGet(
    url: String,
    headers: Map<String, String>,
    kind: AutoSyncHttpClientKind,
    timeoutMs: Long?,
    block: suspend (AutoSyncHttpResponse) -> T,
): T {
    if (autoSyncIsLocalFileUrl(url)) {
        return autoSyncLocalFileGet(url, headers, block)
    }
    val client = when (kind) {
        AutoSyncHttpClientKind.CONTAINER_INDEX -> containerIndexHttpClient
        AutoSyncHttpClientKind.SUBTITLE -> subtitleHttpClient
    }
    return client.prepareGet(url) {
        headers.forEach { (name, value) ->
            // Ktor refuses headers it manages itself (Content-Length, Transfer-Encoding, ...).
            if (!HttpHeaders.isUnsafe(name)) header(name, value)
        }
        if (timeoutMs != null) {
            timeout { requestTimeoutMillis = timeoutMs }
        }
    }.execute { response ->
        val channel = response.bodyAsChannel()
        block(
            AutoSyncHttpResponse(
                status = response.status.value,
                statusText = response.status.description,
                finalUrl = response.call.request.url.toString(),
                headers = response.headers.entries().associate { (name, values) ->
                    name.lowercase() to values.joinToString(",")
                },
                body = object : AutoSyncHttpBody {
                    override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                        channel.readAvailable(buffer, offset, length)
                },
            ),
        )
    }
}

/**
 * Reads a downloaded video/subtitle from disk with the same response shape the HTTP
 * path returns, honoring `Range` so the embedded container index and subtitle bodies
 * work offline exactly like streaming (#524). A missing file answers 404.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private suspend fun <T> autoSyncLocalFileGet(
    url: String,
    headers: Map<String, String>,
    block: suspend (AutoSyncHttpResponse) -> T,
): T {
    val trimmed = url.trim()
    val path = if (trimmed.startsWith("file:", ignoreCase = true)) {
        NSURL(string = trimmed).path
    } else {
        trimmed
    }
    val handle = path?.let { NSFileHandle.fileHandleForReadingAtPath(it) }
    if (path == null || handle == null ||
        !NSFileManager.defaultManager.fileExistsAtPath(path)
    ) {
        handle?.closeFile()
        return block(
            AutoSyncHttpResponse(
                status = 404,
                statusText = "Not Found",
                finalUrl = url,
                headers = emptyMap(),
                body = object : AutoSyncHttpBody {
                    override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int = -1
                },
            ),
        )
    }
    try {
        val totalLength = handle.seekToEndOfFile().toLong()
        val rangeHeader = headers.entries
            .firstOrNull { it.key.equals("Range", ignoreCase = true) }?.value
        val range = parseAutoSyncRangeHeader(rangeHeader, totalLength)
        if (range != null && range.length <= 0L) {
            return block(
                AutoSyncHttpResponse(
                    status = 416,
                    statusText = "Range Not Satisfiable",
                    finalUrl = url,
                    headers = mapOf("content-range" to "bytes */$totalLength"),
                    body = object : AutoSyncHttpBody {
                        override suspend fun read(
                            buffer: ByteArray,
                            offset: Int,
                            length: Int,
                        ): Int = -1
                    },
                ),
            )
        }
        val start = range?.start ?: 0L
        val length = range?.length ?: totalLength
        handle.seekToFileOffset(start.toULong())
        var remaining = length
        val responseHeaders = mutableMapOf("content-length" to length.toString())
        if (range != null) {
            responseHeaders["content-range"] =
                "bytes ${range.start}-${range.endInclusive}/$totalLength"
        }
        return block(
            AutoSyncHttpResponse(
                status = if (range != null) 206 else 200,
                statusText = if (range != null) "Partial Content" else "OK",
                finalUrl = url,
                headers = responseHeaders,
                body = object : AutoSyncHttpBody {
                    override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                        if (remaining <= 0L) return -1
                        val wanted = minOf(length.toLong(), remaining)
                        val data = handle.readDataOfLength(wanted.toULong())
                        val read = data.length.toInt()
                        if (read <= 0) return -1
                        buffer.usePinned { pinned ->
                            memcpy(pinned.addressOf(offset), data.bytes, data.length)
                        }
                        remaining -= read.toLong()
                        return read
                    }
                },
            ),
        )
    } finally {
        handle.closeFile()
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun nsStringEncodingFor(charsetName: String): NSStringEncoding? {
    val cfName = CFStringCreateWithCString(null, charsetName, kCFStringEncodingUTF8) ?: return null
    try {
        val cfEncoding = CFStringConvertIANACharSetNameToEncoding(cfName)
        // kCFStringEncodingInvalidId
        if (cfEncoding == 0xFFFFFFFFu) return null
        return CFStringConvertEncodingToNSStringEncoding(cfEncoding)
    } finally {
        CFRelease(cfName)
    }
}

internal actual fun autoSyncIsCharsetSupported(charsetName: String): Boolean =
    nsStringEncodingFor(charsetName) != null

internal actual fun autoSyncDecodeBytes(
    bytes: ByteArray,
    offset: Int,
    length: Int,
    charsetName: String,
    strict: Boolean,
): String? {
    val encoding = nsStringEncodingFor(charsetName) ?: return null
    if (length <= 0) return ""
    decodeStrict(bytes, offset, length, encoding)?.let { return it }
    if (strict) return null

    // Lenient: keep every decodable character and replace the rest with U+FFFD,
    // like String(bytes, charset) on the JVM.
    val result = StringBuilder(length)
    var position = offset
    val end = offset + length
    while (position < end) {
        var decoded: String? = null
        var consumed = 0
        for (size in 1..minOf(4, end - position)) {
            decoded = decodeStrict(bytes, position, size, encoding)
            if (decoded != null) {
                consumed = size
                break
            }
        }
        if (decoded != null) {
            result.append(decoded)
            position += consumed
        } else {
            result.append('�')
            position++
        }
    }
    return result.toString()
}

/** Decodes the bytes in [encoding], or returns null when they are not valid in it. */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun decodeStrict(bytes: ByteArray, offset: Int, length: Int, encoding: NSStringEncoding): String? {
    val data = bytes.usePinned { pinned ->
        NSData.create(bytes = pinned.addressOf(offset), length = length.toULong())
    }
    return NSString.create(data = data, encoding = encoding) as String?
}
