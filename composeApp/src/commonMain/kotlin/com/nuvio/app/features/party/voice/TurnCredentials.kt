package com.nuvio.app.features.party.voice

import com.nuvio.app.core.network.SupabaseProvider
import com.nuvio.app.core.network.createApiHttpClient
import com.nuvio.app.core.network.readBoundedResponseBody
import io.github.jan.supabase.auth.auth
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import io.ktor.http.contentLength
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Clock

/**
 * Relay TURN da voz da sessão: por padrão o relay do Advanced
 * (coturn na VPS do projeto, decisão do Davi 2026-12-27), sem
 * ninguém configurar nada; quem quiser cola a URL de um relay
 * próprio por perfil, ou desliga o relay (STUN-only). O app pede
 * uma credencial curta ao serviço de credencial mandando o JWT do
 * Supabase do usuário logado; o serviço valida o JWT (só logado) e
 * minta a credencial efêmera do coturn, que tem limites anti-abuso.
 *
 * Contrato esperado do serviço de credencial:
 * - POST {base}/v1/turn-credentials (se a URL colada já terminar
 *   nesse caminho, ele não é duplicado)
 * - Headers: Authorization: Bearer <JWT Supabase>,
 *   Accept: application/json, Content-Type: application/json
 * - Corpo: {"partyId":"...","memberId":"..."} (campos omitidos
 *   quando não há sessão; o serviço decide se exige participação)
 * - Resposta 200: {"iceServers":[{"urls":["turn:...","turns:..."],
 *   "username":"...","credential":"..."}], "expiresInSeconds":3600}
 *   Também aceita o formato nativo do Cloudflare (iceServers como
 *   objeto único, urls como string) e "ttl"/"expiresAt" no lugar de
 *   "expiresInSeconds".
 * - Sem redirect: o cliente HTTP do app não segue redirect, então o
 *   serviço tem que responder direto no caminho acima.
 *
 * Relay desligado, sem sessão, com timeout ou qualquer falha: a voz entra
 * só com STUN, como na fase 1. Credencial, token e URL nunca vão
 * para log — este arquivo nem tem logger, e os erros carregam só o
 * tipo e o código HTTP.
 */

internal enum class TurnFetchStatus {
    /** Relay desligado neste perfil: STUN-only, sem erro. */
    NotConfigured,

    /** URL salva neste perfil, ainda sem teste nesta sessão. */
    Configured,

    /** Credencial curta recebida, com pelo menos um servidor TURN. */
    Ready,

    /** URL própria colada não é utilizável (exige https; http só em loopback). */
    InvalidUrl,

    /** Sem JWT do Supabase (deslogado/anônimo): não há o que mandar. */
    NoSession,

    /** Serviço recusou o JWT (401/403). */
    AuthRejected,

    /** Serviço respondeu outro código HTTP (ver httpCode). */
    HttpError,

    /** Timeout ou falha de rede. */
    Unreachable,

    /** Resposta 200 mas JSON fora do contrato. */
    BadResponse,

    /** Resposta válida, mas sem nenhum servidor TURN utilizável. */
    NoTurnServers,
}

internal data class TurnFetchResult(
    val status: TurnFetchStatus,
    val iceServers: List<VoiceIceServer> = emptyList(),
    val expiresInSeconds: Long? = null,
    val httpCode: Int? = null,
) {
    val ready: Boolean get() = status == TurnFetchStatus.Ready
}

internal expect object TurnSettingsStorage {
    fun loadUrl(): String?
    fun saveUrl(url: String)
}

/**
 * Relay padrão do Advanced (coturn na VPS do projeto): vale pra
 * todo perfil sem URL própria salva. Só a URL do serviço de
 * credencial vem embutida — credencial nenhuma: ela é curta,
 * pedida com o JWT do usuário logado e limitada no coturn.
 */
internal const val DEFAULT_TURN_ENDPOINT_URL =
    "https://turn.79-182-27-188.sslip.io"

/** Valor salvo quando o usuário desliga o relay de propósito. */
private const val TURN_DISABLED_VALUE = "off"

/**
 * URL efetiva do relay, por perfil (chave escopada no storage):
 * sem nada salvo (ou apagado) vale o padrão do Advanced; URL
 * própria salva manda; "off" é STUN-only explícito. Trocar de
 * perfil não vaza a escolha do outro.
 */
internal object TurnSettingsRepository {
    private val _endpointUrl = MutableStateFlow(DEFAULT_TURN_ENDPOINT_URL)
    val endpointUrl: StateFlow<String> = _endpointUrl.asStateFlow()

    private val _relayDisabled = MutableStateFlow(false)
    val relayDisabled: StateFlow<Boolean> = _relayDisabled.asStateFlow()

    private var hasLoaded = false

    /** URL própria lembrada ao desligar, pra religar sem perder. */
    private var lastCustomUrl: String? = null

    fun ensureLoaded() {
        if (hasLoaded) return
        hasLoaded = true
        applyStored(TurnSettingsStorage.loadUrl())
    }

    private fun applyStored(stored: String?) {
        when {
            stored.isNullOrBlank() -> {
                _relayDisabled.value = false
                _endpointUrl.value = DEFAULT_TURN_ENDPOINT_URL
            }
            stored == TURN_DISABLED_VALUE -> {
                _relayDisabled.value = true
                _endpointUrl.value = ""
            }
            else -> {
                _relayDisabled.value = false
                _endpointUrl.value = stored
                lastCustomUrl = stored
            }
        }
    }

    fun current(): String {
        ensureLoaded()
        return _endpointUrl.value
    }

    /**
     * Salva a URL própria colada (normalizada). Em branco volta ao
     * relay padrão do Advanced. Devolve false sem salvar se for
     * inválida.
     */
    fun update(rawUrl: String): Boolean {
        ensureLoaded()
        if (rawUrl.isBlank()) {
            lastCustomUrl = null
            if (_relayDisabled.value ||
                _endpointUrl.value != DEFAULT_TURN_ENDPOINT_URL
            ) {
                _relayDisabled.value = false
                _endpointUrl.value = DEFAULT_TURN_ENDPOINT_URL
                TurnSettingsStorage.saveUrl("")
                TurnCredentialsClient.clearCache()
            }
            return true
        }
        val normalized = normalizeTurnEndpointUrl(rawUrl) ?: return false
        lastCustomUrl =
            if (normalized == DEFAULT_TURN_ENDPOINT_URL) null else normalized
        if (normalized != _endpointUrl.value || _relayDisabled.value) {
            _relayDisabled.value = false
            _endpointUrl.value = normalized
            // URL igual ao padrão não precisa ficar salva: apagar
            // depois continua voltando pro mesmo lugar.
            TurnSettingsStorage.saveUrl(
                if (normalized == DEFAULT_TURN_ENDPOINT_URL) "" else normalized,
            )
            TurnCredentialsClient.clearCache()
        }
        return true
    }

    /** Liga/desliga o relay; desligado é STUN-only explícito. */
    fun setRelayDisabled(disabled: Boolean) {
        ensureLoaded()
        if (disabled == _relayDisabled.value) return
        _relayDisabled.value = disabled
        if (disabled) {
            if (_endpointUrl.value != DEFAULT_TURN_ENDPOINT_URL &&
                _endpointUrl.value.isNotBlank()
            ) {
                lastCustomUrl = _endpointUrl.value
            }
            _endpointUrl.value = ""
            TurnSettingsStorage.saveUrl(TURN_DISABLED_VALUE)
        } else {
            val restored = lastCustomUrl ?: DEFAULT_TURN_ENDPOINT_URL
            _endpointUrl.value = restored
            TurnSettingsStorage.saveUrl(lastCustomUrl.orEmpty())
        }
        TurnCredentialsClient.clearCache()
    }

    fun onProfileChanged() {
        hasLoaded = false
        lastCustomUrl = null
        _relayDisabled.value = false
        _endpointUrl.value = DEFAULT_TURN_ENDPOINT_URL
        TurnCredentialsClient.clearCache()
        ensureLoaded()
    }
}

/**
 * Normaliza a URL base colada; null quando não é utilizável. Exige
 * https (o JWT do usuário viaja nela); http só em loopback, p/ teste
 * local do serviço. Sem usuário:senha, query ou fragmento: segredo em
 * URL não entra nem fica salvo.
 */
internal fun normalizeTurnEndpointUrl(raw: String): String? {
    var value = raw.trim()
    if (value.isEmpty() || value.any { it.isWhitespace() }) return null
    if ("://" !in value) value = "https://$value"
    val scheme = value.substringBefore("://").lowercase()
    if (scheme != "https" && scheme != "http") return null
    val rest = value.substringAfter("://")
    if (rest.isEmpty() || '?' in rest || '#' in rest) return null
    val authority = rest.substringBefore('/')
    if (authority.isEmpty() || '@' in authority) return null
    val host: String
    val port: String?
    if (authority.startsWith("[")) {
        val close = authority.indexOf(']')
        if (close <= 1) return null
        host = authority.substring(1, close)
        val tail = authority.substring(close + 1)
        port = when {
            tail.isEmpty() -> null
            tail.startsWith(":") -> tail.substring(1)
            else -> return null
        }
    } else {
        host = authority.substringBefore(':')
        port = if (':' in authority) authority.substringAfter(':') else null
    }
    if (host.isEmpty()) return null
    if (port != null) {
        val portNumber = port.toIntOrNull() ?: return null
        if (portNumber !in 1..65535) return null
    }
    if (scheme == "http" && !isLoopbackHost(host)) return null
    return "$scheme://$rest".trimEnd('/')
}

private fun isLoopbackHost(host: String): Boolean {
    val normalized = host.lowercase()
    return normalized == "localhost" || normalized == "::1" ||
        normalized.startsWith("127.")
}

/** Caminho do minting; não duplica se já vier na URL colada. */
internal const val TURN_CREDENTIALS_PATH = "/v1/turn-credentials"

internal fun turnCredentialsEndpoint(normalizedBaseUrl: String): String =
    if (normalizedBaseUrl.endsWith(TURN_CREDENTIALS_PATH)) {
        normalizedBaseUrl
    } else {
        normalizedBaseUrl + TURN_CREDENTIALS_PATH
    }

private val turnJson = Json { ignoreUnknownKeys = true }

/**
 * Lê a resposta do serviço (contrato no topo do arquivo). Devolve o
 * resultado já classificado; nunca lança e nunca inclui credencial
 * em mensagem de erro.
 */
internal fun parseTurnCredentialsResponse(
    body: String,
    nowEpochSeconds: Long = Clock.System.now().epochSeconds,
): TurnFetchResult {
    val root = runCatching { turnJson.parseToJsonElement(body) }.getOrNull() as? JsonObject
        ?: return TurnFetchResult(TurnFetchStatus.BadResponse)
    val entries: List<JsonObject> = when (val node = root["iceServers"]) {
        is JsonArray -> node.mapNotNull { it as? JsonObject }
        is JsonObject -> listOf(node)
        else -> return TurnFetchResult(TurnFetchStatus.BadResponse)
    }
    val servers = entries.take(MAX_ICE_SERVERS).mapNotNull { entry ->
        val urls = when (val node = entry["urls"]) {
            is JsonPrimitive -> listOfNotNull(node.turnString())
            is JsonArray -> node.mapNotNull { (it as? JsonPrimitive)?.turnString() }
            else -> emptyList()
        }.map { it.trim() }
            .filter { it.isValidIceUrl() }
            .distinct()
            .take(MAX_URLS_PER_SERVER)
        if (urls.isEmpty()) return@mapNotNull null
        val username = entry.turnString("username")?.trim()?.takeIf { it.isNotEmpty() }
        val credential = (entry.turnString("credential") ?: entry.turnString("password"))
            ?.trim()?.takeIf { it.isNotEmpty() }
        // TURN sem usuário/senha não autentica: fora. STUN do mesmo
        // item continua utilizável.
        val usableUrls = if (username == null || credential == null) {
            urls.filter { it.isStunUrl() }
        } else {
            urls
        }
        if (usableUrls.isEmpty()) return@mapNotNull null
        VoiceIceServer(
            urls = usableUrls,
            username = username.takeIf { usableUrls.any { url -> url.isTurnUrl() } },
            credential = credential.takeIf { usableUrls.any { url -> url.isTurnUrl() } },
        )
    }
    if (servers.none { server -> server.urls.any { it.isTurnUrl() } }) {
        return TurnFetchResult(TurnFetchStatus.NoTurnServers)
    }
    val expiresInSeconds = turnExpirySeconds(root, nowEpochSeconds)
    return TurnFetchResult(
        status = TurnFetchStatus.Ready,
        iceServers = servers,
        expiresInSeconds = expiresInSeconds,
    )
}

private fun turnExpirySeconds(root: JsonObject, nowEpochSeconds: Long): Long? {
    val direct = root.turnLong("expiresInSeconds")
        ?: root.turnLong("ttlSeconds")
        ?: root.turnLong("ttl")
    if (direct != null) return direct.coerceIn(0L, MAX_TTL_SECONDS)
    val expiresAt = root.turnLong("expiresAt") ?: return null
    return (expiresAt - nowEpochSeconds).coerceIn(0L, MAX_TTL_SECONDS)
}

private fun JsonPrimitive.turnString(): String? =
    takeIf { it.isString }?.content

private fun JsonObject.turnString(key: String): String? =
    (this[key] as? JsonPrimitive)?.turnString()

private fun JsonObject.turnLong(key: String): Long? =
    (this[key] as? JsonPrimitive)?.content?.toLongOrNull()

private fun String.isStunUrl(): Boolean = lowercase().startsWith("stun:")

private fun String.isTurnUrl(): Boolean {
    val normalized = lowercase()
    return normalized.startsWith("turn:") || normalized.startsWith("turns:")
}

private fun String.isValidIceUrl(): Boolean =
    length in 8..MAX_ICE_URL_LENGTH &&
        none { it.isWhitespace() } &&
        (isStunUrl() || isTurnUrl())

private const val MAX_ICE_SERVERS = 8
private const val MAX_URLS_PER_SERVER = 16
private const val MAX_ICE_URL_LENGTH = 512
private const val MAX_TTL_SECONDS = 86_400L

/**
 * Pede a credencial curta ao relay efetivo (padrão ou próprio). Cache só em memória
 * e só até perto do vencimento (testar e logo entrar na voz reusa;
 * nada de credencial em disco). Qualquer falha devolve o motivo
 * classificado e lista vazia: quem chama entra só com STUN.
 */
internal object TurnCredentialsClient {
    private const val FETCH_TIMEOUT_MS = 6_000L
    private const val DEFAULT_CACHE_SECONDS = 300L
    private const val EXPIRY_MARGIN_SECONDS = 30L

    private data class Cached(
        val endpoint: String,
        val partyId: String?,
        val result: TurnFetchResult,
        val validUntilEpochSeconds: Long,
    )

    @Volatile
    private var cached: Cached? = null

    fun clearCache() {
        cached = null
    }

    suspend fun fetch(partyId: String?, memberId: String?): TurnFetchResult {
        val configured = TurnSettingsRepository.current()
        if (configured.isBlank()) {
            return TurnFetchResult(TurnFetchStatus.NotConfigured)
        }
        val baseUrl = normalizeTurnEndpointUrl(configured)
            ?: return TurnFetchResult(TurnFetchStatus.InvalidUrl)
        val endpoint = turnCredentialsEndpoint(baseUrl)

        val nowSeconds = Clock.System.now().epochSeconds
        cached?.takeIf {
            it.endpoint == endpoint && it.partyId == partyId &&
                nowSeconds < it.validUntilEpochSeconds
        }?.let { return it.result }

        val accessToken = runCatching {
            SupabaseProvider.client.auth.currentSessionOrNull()?.accessToken
        }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: return TurnFetchResult(TurnFetchStatus.NoSession)

        val requestBody = buildJsonObject {
            partyId?.takeIf { it.isNotBlank() }?.let { put("partyId", it) }
            memberId?.takeIf { it.isNotBlank() }?.let { put("memberId", it) }
        }.toString()

        val client = createApiHttpClient()
        try {
            val response = withTimeoutOrNull(FETCH_TIMEOUT_MS) {
                client.prepareRequest(endpoint) {
                    method = HttpMethod.Post
                    header("Accept", "application/json")
                    header("Authorization", "Bearer $accessToken")
                    setBody(TextContent(requestBody, ContentType.Application.Json))
                }.execute { httpResponse ->
                    httpResponse.status.value to readBoundedResponseBody(
                        httpResponse.bodyAsChannel(),
                        httpResponse.contentLength(),
                        MAX_RESPONSE_BYTES,
                    )
                }
            } ?: return TurnFetchResult(TurnFetchStatus.Unreachable)
            val (status, body) = response
            val result = when {
                status in 200..299 -> parseTurnCredentialsResponse(body)
                status == 401 || status == 403 -> TurnFetchResult(
                    status = TurnFetchStatus.AuthRejected,
                    httpCode = status,
                )
                else -> TurnFetchResult(
                    status = TurnFetchStatus.HttpError,
                    httpCode = status,
                )
            }
            if (result.ready) {
                val ttl = result.expiresInSeconds ?: DEFAULT_CACHE_SECONDS
                val validFor = (ttl - EXPIRY_MARGIN_SECONDS).coerceAtLeast(0L)
                cached = Cached(
                    endpoint = endpoint,
                    partyId = partyId,
                    result = result,
                    validUntilEpochSeconds = nowSeconds + validFor,
                )
            }
            return result
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Sem logar a exceção: ela pode carregar a URL do relay.
            return TurnFetchResult(TurnFetchStatus.Unreachable)
        } finally {
            client.close()
        }
    }

    private const val MAX_RESPONSE_BYTES = 64 * 1024
}
