package com.nuvio.app.features.autosync

import com.nuvio.app.features.addons.AddonHttpClientProvider
import com.nuvio.app.features.player.PlayerPlaybackNetworking
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Container index range requests: share PlayerPlaybackNetworking's warm connection pool,
 * dispatcher, IPv4-first DNS, HTTP/2 + HTTP/1.1 negotiation, and self-signed server fallback,
 * with tight per-request timeouts.
 */
private val containerIndexHttpClient: OkHttpClient by lazy {
    PlayerPlaybackNetworking.playbackHttpClient.newBuilder()
        .dns(com.nuvio.app.core.network.NuvioDns)
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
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
    val requestBuilder = Request.Builder().url(url).get()
    headers.forEach { (name, value) -> requestBuilder.header(name, value) }

    val client = when (kind) {
        AutoSyncHttpClientKind.CONTAINER_INDEX -> containerIndexHttpClient
        AutoSyncHttpClientKind.SUBTITLE -> AddonHttpClientProvider.get()
    }
    val call = client.newCall(requestBuilder.build())
    if (timeoutMs != null) call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)

    // OkHttp's async API lets coroutine cancellation interrupt DNS/connect/headers immediately
    // instead of waiting for a blocking execute() to return.
    val response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        continuation.resumeWith(Result.failure(cancellationIfCanceled(call, e)))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    if (continuation.isActive) {
                        continuation.resumeWith(Result.success(response))
                    } else {
                        response.close()
                    }
                }
            },
        )
    }

    // Cancelling the caller while the body is read cancels the call, which aborts the read.
    val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
        if (cause != null) call.cancel()
    }
    return try {
        response.use { current ->
            val stream: InputStream? = current.body?.byteStream()
            val wrapped = AutoSyncHttpResponse(
                status = current.code,
                statusText = current.message,
                finalUrl = current.request.url.toString(),
                headers = current.headers
                    .toMultimap()
                    .mapValues { (_, values) -> values.joinToString(",") }
                    .mapKeys { (name, _) -> name.lowercase() },
                body = object : AutoSyncHttpBody {
                    override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                        stream?.read(buffer, offset, length) ?: -1
                },
            )
            withContext(Dispatchers.IO) { block(wrapped) }
        }
    } catch (error: IOException) {
        throw cancellationIfCanceled(call, error)
    } finally {
        cancelHandle.dispose()
    }
}

/**
 * Reads a downloaded video/subtitle from disk with the same response shape the HTTP
 * path returns, honoring `Range` so the embedded container index and subtitle bodies
 * work offline exactly like streaming (#524). A missing file answers 404 instead of
 * throwing, matching how a dead subtitle URL is handled.
 */
private suspend fun <T> autoSyncLocalFileGet(
    url: String,
    headers: Map<String, String>,
    block: suspend (AutoSyncHttpResponse) -> T,
): T = withContext(Dispatchers.IO) {
    val file = runCatching {
        val trimmed = url.trim()
        if (trimmed.startsWith("file:", ignoreCase = true)) File(URI(trimmed)) else File(trimmed)
    }.getOrNull()
    if (file == null || !file.isFile) {
        return@withContext block(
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
    val totalLength = file.length()
    val rangeHeader = headers.entries
        .firstOrNull { it.key.equals("Range", ignoreCase = true) }?.value
    val range = parseAutoSyncRangeHeader(rangeHeader, totalLength)
    if (range != null && range.length <= 0L) {
        return@withContext block(
            AutoSyncHttpResponse(
                status = 416,
                statusText = "Range Not Satisfiable",
                finalUrl = url,
                headers = mapOf("content-range" to "bytes */$totalLength"),
                body = object : AutoSyncHttpBody {
                    override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int = -1
                },
            ),
        )
    }
    val start = range?.start ?: 0L
    val length = range?.length ?: totalLength
    RandomAccessFile(file, "r").use { raf ->
        raf.seek(start)
        var remaining = length
        val responseHeaders = mutableMapOf("content-length" to length.toString())
        if (range != null) {
            responseHeaders["content-range"] =
                "bytes ${range.start}-${range.endInclusive}/$totalLength"
        }
        block(
            AutoSyncHttpResponse(
                status = if (range != null) 206 else 200,
                statusText = if (range != null) "Partial Content" else "OK",
                finalUrl = url,
                headers = responseHeaders,
                body = object : AutoSyncHttpBody {
                    override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                        if (remaining <= 0L) return -1
                        val wanted = minOf(length.toLong(), remaining).toInt()
                        val read = raf.read(buffer, offset, wanted)
                        if (read > 0) remaining -= read.toLong()
                        return read
                    }
                },
            ),
        )
    }
}

private fun cancellationIfCanceled(call: Call, error: Throwable): Throwable =
    if (call.isCanceled() && error !is CancellationException) {
        CancellationException("Cancelled AutoSync HTTP request").also { it.initCause(error) }
    } else {
        error
    }

internal actual fun autoSyncIsCharsetSupported(charsetName: String): Boolean =
    try {
        Charset.isSupported(charsetName)
    } catch (_: Exception) {
        false
    }

internal actual fun autoSyncDecodeBytes(
    bytes: ByteArray,
    offset: Int,
    length: Int,
    charsetName: String,
    strict: Boolean,
): String? {
    val charset = try {
        Charset.forName(charsetName)
    } catch (_: Exception) {
        return null
    }
    if (!strict) return String(bytes, offset, length, charset)
    return try {
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes, offset, length))
            .toString()
    } catch (_: Exception) {
        null
    }
}
