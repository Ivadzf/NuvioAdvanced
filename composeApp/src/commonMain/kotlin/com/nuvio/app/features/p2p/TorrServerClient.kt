package com.nuvio.app.features.p2p

import com.nuvio.app.core.network.createApiHttpClient
import com.nuvio.app.core.network.readBoundedResponseBody
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import io.ktor.http.contentLength
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Cliente do TorrServer do proprio usuario (servidor externo configurado por
 * perfil; nada embutido, nenhum binario, nenhuma lista/credencial de terceiro).
 *
 * API documentada do TorrServer (YouROK/TorrServer):
 * - GET /echo -> versao do servidor (teste de conexao)
 * - POST /torrents {"action":"add","link":<magnet>,"save_to_db":false}
 * - POST /torrents {"action":"get","hash":<hash>} -> estado com file_stats
 * - GET /stream/<nome>?link=<hash>&index=<id>&play -> midia HTTP com Range
 *
 * O indice do TorrServer e 1-based e ordenado pelo caminho do arquivo, entao
 * pode divergir do fileIdx do addon (ordem original do torrent): a escolha do
 * arquivo casa primeiro pelo nome, depois pelo fileIdx, depois o maior video.
 *
 * A URL configurada nunca vai para log (pode conter usuario:senha); os erros
 * carregam so o tipo e o codigo HTTP, e a tela traduz.
 */
internal enum class TorrServerError {
    INVALID_URL,
    UNREACHABLE,
    AUTH_REQUIRED,
    HTTP_ERROR,
    BAD_RESPONSE,
    METADATA_TIMEOUT,
    NO_VIDEO_FILE,
}

internal class TorrServerException(
    val error: TorrServerError,
    val httpCode: Int? = null,
) : Exception("TorrServer ${error.name}${httpCode?.let { " HTTP $it" } ?: ""}")

internal data class TorrServerFile(
    val id: Int,
    val path: String,
    val length: Long,
)

/** Normaliza a URL digitada; null quando nao e uma URL http(s) utilizavel. */
internal fun normalizeTorrServerUrl(raw: String): String? {
    var value = raw.trim()
    if (value.isEmpty() || value.any { it.isWhitespace() }) return null
    if ("://" !in value) value = "http://$value"
    val scheme = value.substringBefore("://").lowercase()
    if (scheme != "http" && scheme != "https") return null
    val rest = value.substringAfter("://")
    if (rest.isEmpty() || '?' in rest || '#' in rest) return null
    val authority = rest.substringBefore('/')
    val hostPort = authority.substringAfterLast('@')
    if (hostPort.isEmpty()) return null
    val host: String
    val port: String?
    if (hostPort.startsWith("[")) {
        val close = hostPort.indexOf(']')
        if (close <= 1) return null
        host = hostPort.substring(1, close)
        val tail = hostPort.substring(close + 1)
        port = when {
            tail.isEmpty() -> null
            tail.startsWith(":") -> tail.substring(1)
            else -> return null
        }
    } else {
        host = hostPort.substringBefore(':')
        port = if (':' in hostPort) hostPort.substringAfter(':') else null
    }
    if (host.isEmpty()) return null
    if (port != null && (port.isEmpty() || port.any { !it.isDigit() })) return null
    return "$scheme://$rest".trimEnd('/')
}

/** URL ativa do perfil: interruptor ligado + URL valida; senao null. */
internal fun activeTorrServerUrl(settings: P2pSettingsUiState): String? =
    if (settings.torrServerEnabled) normalizeTorrServerUrl(settings.torrServerUrl) else null

internal fun torrServerStreamUrl(baseUrl: String, hash: String, file: TorrServerFile): String {
    val name = file.path.substringAfterLast('/').ifBlank { "stream" }
    return "$baseUrl/stream/${encodeTorrServerComponent(name)}" +
        "?link=${encodeTorrServerComponent(hash)}&index=${file.id}&play"
}

private val torrServerVideoExtensions = setOf(
    "mkv", "mp4", "m4v", "avi", "mov", "wmv", "flv", "webm", "ts", "m2ts", "mpg", "mpeg", "3gp",
)

internal fun selectTorrServerFile(
    files: List<TorrServerFile>,
    filename: String?,
    fileIdx: Int?,
): TorrServerFile? {
    if (files.isEmpty()) return null
    val wantedName = filename?.substringAfterLast('/')?.trim()?.takeIf { it.isNotEmpty() }
    if (wantedName != null) {
        files.firstOrNull { it.path.substringAfterLast('/').equals(wantedName, ignoreCase = true) }
            ?.let { return it }
        files.firstOrNull { it.path.endsWith(wantedName, ignoreCase = true) }?.let { return it }
    }
    if (fileIdx != null) {
        files.firstOrNull { it.id == fileIdx + 1 }?.let { return it }
    }
    val videos = files.filter {
        it.path.substringAfterLast('.', "").lowercase() in torrServerVideoExtensions
    }
    return videos.maxByOrNull { it.length } ?: files.maxByOrNull { it.length }
}

private val torrServerJson = Json { ignoreUnknownKeys = true }

internal fun parseTorrServerFiles(body: String): List<TorrServerFile> {
    val root = runCatching { torrServerJson.parseToJsonElement(body) }.getOrNull() as? JsonObject
        ?: return emptyList()
    val array = listOf("file_stats", "fileStats", "files")
        .firstNotNullOfOrNull { key -> root[key] as? JsonArray }
        ?: return emptyList()
    return array.mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        val id = obj.torrInt("id") ?: obj.torrInt("Id") ?: return@mapNotNull null
        val path = obj.torrString("path") ?: obj.torrString("Path") ?: return@mapNotNull null
        val length = obj.torrLong("length") ?: obj.torrLong("Length")
            ?: obj.torrLong("size") ?: obj.torrLong("Size") ?: 0L
        TorrServerFile(id = id, path = path, length = length)
    }
}

internal fun parseTorrServerHash(body: String): String? {
    val root = runCatching { torrServerJson.parseToJsonElement(body) }.getOrNull() as? JsonObject
        ?: return null
    return (root.torrString("hash") ?: root.torrString("Hash"))
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
}

private fun JsonObject.torrString(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.torrLong(key: String): Long? =
    (this[key] as? JsonPrimitive)?.content?.toLongOrNull()

private fun JsonObject.torrInt(key: String): Int? =
    (this[key] as? JsonPrimitive)?.content?.toIntOrNull()

internal object TorrServerClient {
    private const val ECHO_TIMEOUT_MS = 10_000L
    private const val REQUEST_TIMEOUT_MS = 20_000L
    private const val METADATA_POLL_ATTEMPTS = 45
    private const val METADATA_POLL_DELAY_MS = 2_000L

    /** GET /echo; devolve a versao declarada pelo servidor. */
    suspend fun testConnection(rawUrl: String): String {
        val baseUrl = normalizeTorrServerUrl(rawUrl)
            ?: throw TorrServerException(TorrServerError.INVALID_URL)
        val client = createApiHttpClient()
        try {
            val response = withTimeoutOrNull(ECHO_TIMEOUT_MS) {
                request(client, baseUrl, HttpMethod.Get, "/echo", body = null)
            } ?: throw TorrServerException(TorrServerError.UNREACHABLE)
            ensureSuccess(response.status)
            return response.body.trim().take(64)
        } finally {
            client.close()
        }
    }

    /**
     * Adiciona o magnet no servidor do usuario, espera a lista de arquivos e
     * devolve a URL HTTP tocavel. Erro vira TorrServerException (sem travar):
     * quem chama mostra o motivo e/ou cai para a proxima fonte.
     */
    suspend fun resolveStreamUrl(baseUrl: String, request: P2pStreamRequest): String {
        val magnet = buildP2pMagnetUri(request.infoHash, request.trackers)
        val client = createApiHttpClient()
        try {
            val addBody = buildJsonObject {
                put("action", "add")
                put("link", magnet)
                put("save_to_db", false)
            }.toString()
            val addResponse = withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
                request(client, baseUrl, HttpMethod.Post, "/torrents", addBody)
            } ?: throw TorrServerException(TorrServerError.UNREACHABLE)
            ensureSuccess(addResponse.status)
            val hash = parseTorrServerHash(addResponse.body)
                ?: canonicalP2pInfoHash(request.infoHash)

            val getBody = buildJsonObject {
                put("action", "get")
                put("hash", hash)
            }.toString()
            var files = parseTorrServerFiles(addResponse.body)
            var attempt = 0
            while (files.isEmpty() && attempt < METADATA_POLL_ATTEMPTS) {
                attempt++
                delay(METADATA_POLL_DELAY_MS)
                val getResponse = withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
                    request(client, baseUrl, HttpMethod.Post, "/torrents", getBody)
                } ?: throw TorrServerException(TorrServerError.UNREACHABLE)
                ensureSuccess(getResponse.status)
                files = parseTorrServerFiles(getResponse.body)
            }
            if (files.isEmpty()) {
                throw TorrServerException(TorrServerError.METADATA_TIMEOUT)
            }
            val file = selectTorrServerFile(files, request.filename, request.fileIdx)
                ?: throw TorrServerException(TorrServerError.NO_VIDEO_FILE)
            return torrServerStreamUrl(baseUrl, hash, file)
        } finally {
            client.close()
        }
    }

    private fun ensureSuccess(status: Int) {
        when {
            status in 200..299 -> Unit
            status == 401 || status == 403 ->
                throw TorrServerException(TorrServerError.AUTH_REQUIRED, status)
            else -> throw TorrServerException(TorrServerError.HTTP_ERROR, status)
        }
    }

    private data class TorrResponse(val status: Int, val body: String)

    private suspend fun request(
        client: HttpClient,
        baseUrl: String,
        method: HttpMethod,
        path: String,
        body: String?,
    ): TorrResponse {
        // Usuario:senha na URL vira Authorization Basic e sai da URL pedida,
        // para a credencial nao viajar em caminho nem aparecer em log de rede.
        val (cleanBase, authorization) = splitTorrServerCredentials(baseUrl)
        try {
            return client.prepareRequest("$cleanBase$path") {
                this.method = method
                header("Accept", "application/json")
                authorization?.let { header("Authorization", it) }
                body?.let { setBody(TextContent(it, ContentType.Application.Json)) }
            }.execute { response ->
                TorrResponse(
                    status = response.status.value,
                    body = readBoundedResponseBody(response.bodyAsChannel(), response.contentLength()),
                )
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: TorrServerException) {
            throw error
        } catch (_: Exception) {
            throw TorrServerException(TorrServerError.UNREACHABLE)
        }
    }
}

@OptIn(ExperimentalEncodingApi::class)
internal fun splitTorrServerCredentials(baseUrl: String): Pair<String, String?> {
    val schemeEnd = baseUrl.indexOf("://")
    if (schemeEnd <= 0) return baseUrl to null
    val authorityStart = schemeEnd + 3
    val authorityEnd = baseUrl.indexOf('/', authorityStart).let { if (it < 0) baseUrl.length else it }
    val authority = baseUrl.substring(authorityStart, authorityEnd)
    val at = authority.lastIndexOf('@')
    if (at < 0) return baseUrl to null
    val userInfo = authority.substring(0, at)
    val clean = baseUrl.substring(0, authorityStart) +
        authority.substring(at + 1) +
        baseUrl.substring(authorityEnd)
    val user = decodeTorrServerComponent(userInfo.substringBefore(':'))
    val password = decodeTorrServerComponent(userInfo.substringAfter(':', ""))
    val token = Base64.encode("$user:$password".encodeToByteArray())
    return clean to "Basic $token"
}

private fun encodeTorrServerComponent(value: String): String = buildString {
    for (byte in value.encodeToByteArray()) {
        val code = byte.toInt() and 0xff
        if ((code in 'a'.code..'z'.code) ||
            (code in 'A'.code..'Z'.code) ||
            (code in '0'.code..'9'.code) ||
            code == '-'.code || code == '.'.code || code == '_'.code || code == '~'.code
        ) {
            append(code.toChar())
        } else {
            append('%')
            append(TORR_HEX[code ushr 4])
            append(TORR_HEX[code and 0x0f])
        }
    }
}

private fun decodeTorrServerComponent(value: String): String {
    if ('%' !in value) return value
    val bytes = ArrayList<Byte>(value.length)
    var index = 0
    while (index < value.length) {
        val char = value[index]
        if (char == '%' && index + 2 < value.length) {
            val hex = value.substring(index + 1, index + 3).toIntOrNull(16)
            if (hex != null) {
                bytes.add(hex.toByte())
                index += 3
                continue
            }
        }
        char.toString().encodeToByteArray().forEach(bytes::add)
        index++
    }
    return bytes.toByteArray().decodeToString()
}

private const val TORR_HEX = "0123456789ABCDEF"
