package com.nuvio.app.features.addons

import com.nuvio.app.core.logging.InAppLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

// Saude de addon: estado por addon alimentado pelo trafego real que o app
// ja faz (manifest, catalogo, stream), sem requisicao nova so pra checar.
// Cada frente (manifest/catalogo/stream) guarda o ultimo resultado; o
// estado geral e o pior deles, com hora da checagem. Falha de manifest ou
// catalogo entra em backoff progressivo persistido: addon morto nao e
// re-tentado a cada abertura de aba/tela/app, volta depois da janela ou
// em acao manual ("testar agora", recarregar). Nada aqui desativa ou
// remove addon sozinho; so informa. Ideia do "saude OK/Slow/Down" da fork
// Arc + aviso de fileira vazia do AOTV, implementacao propria.

/** Resposta acima disso conta como lenta (mas respondeu). */
internal const val ADDON_HEALTH_SLOW_MS = 5_000L

enum class AddonHealthKind {
    MANIFEST,
    CATALOG,
    STREAM,
}

enum class AddonHealthOutcome {
    OK,
    SLOW,
    HTTP_ERROR,
    UNREACHABLE,
    INVALID,
    NO_STREAM,
}

enum class AddonHealthStatus {
    UNKNOWN,
    OK,
    SLOW,
    NO_STREAM,
    CATALOG_ERROR,
    HTTP_ERROR,
    MANIFEST_ERROR,
}

@Serializable
data class AddonHealthFacet(
    val kind: AddonHealthKind,
    /** "" p/ manifest/stream; "type/catalogId" p/ catalogo. */
    val key: String = "",
    val outcome: AddonHealthOutcome,
    val httpCode: Int? = null,
    /** Nome/id do catalogo ou resumo curto do erro, p/ mostrar ao usuario. */
    val detail: String? = null,
    val checkedAtMs: Long,
    val responseMs: Long? = null,
    val consecutiveFailures: Int = 0,
    /** Antes disso, manifest/catalogo com erro nao e re-tentado sozinho. */
    val nextRetryAtMs: Long = 0L,
) {
    val isFailure: Boolean
        get() = outcome != AddonHealthOutcome.OK &&
            outcome != AddonHealthOutcome.SLOW &&
            outcome != AddonHealthOutcome.NO_STREAM
}

@Serializable
data class AddonHealthState(
    val manifestUrl: String,
    val facets: List<AddonHealthFacet> = emptyList(),
) {
    fun facet(kind: AddonHealthKind, key: String = ""): AddonHealthFacet? =
        facets.firstOrNull { it.kind == kind && it.key == key }

    /** Frente que manda no estado geral (a pior, na ordem de gravidade). */
    fun primaryFacet(): AddonHealthFacet? {
        facets.firstOrNull { it.kind == AddonHealthKind.MANIFEST && it.isFailure }
            ?.let { return it }
        facets.filter { it.kind == AddonHealthKind.CATALOG && it.isFailure }
            .maxByOrNull { it.checkedAtMs }
            ?.let { return it }
        facets.firstOrNull { it.kind == AddonHealthKind.STREAM && it.isFailure }
            ?.let { return it }
        facets.firstOrNull { it.outcome == AddonHealthOutcome.NO_STREAM }
            ?.let { return it }
        facets.filter { it.outcome == AddonHealthOutcome.SLOW }
            .maxByOrNull { it.checkedAtMs }
            ?.let { return it }
        return facets.maxByOrNull { it.checkedAtMs }
    }

    fun overallStatus(): AddonHealthStatus {
        val primary = primaryFacet() ?: return AddonHealthStatus.UNKNOWN
        return when {
            primary.kind == AddonHealthKind.MANIFEST && primary.isFailure ->
                AddonHealthStatus.MANIFEST_ERROR
            primary.kind == AddonHealthKind.CATALOG && primary.isFailure ->
                AddonHealthStatus.CATALOG_ERROR
            primary.isFailure -> AddonHealthStatus.HTTP_ERROR
            primary.outcome == AddonHealthOutcome.NO_STREAM -> AddonHealthStatus.NO_STREAM
            primary.outcome == AddonHealthOutcome.SLOW -> AddonHealthStatus.SLOW
            else -> AddonHealthStatus.OK
        }
    }

    /** Checagem mais recente entre todas as frentes. */
    val lastCheckedAtMs: Long?
        get() = facets.maxOfOrNull { it.checkedAtMs }

    internal fun withFacet(facet: AddonHealthFacet): AddonHealthState =
        copy(
            facets = facets.filterNot { it.kind == facet.kind && it.key == facet.key } + facet,
        )
}

/** Janela de espera apos a n-esima falha seguida: 2, 5, 15, 30, teto 60 min. */
internal fun addonHealthBackoffMs(consecutiveFailures: Int): Long =
    when {
        consecutiveFailures <= 1 -> 2L * 60L * 1000L
        consecutiveFailures == 2 -> 5L * 60L * 1000L
        consecutiveFailures == 3 -> 15L * 60L * 1000L
        consecutiveFailures == 4 -> 30L * 60L * 1000L
        else -> 60L * 60L * 1000L
    }

internal fun addonHealthCatalogKey(type: String, catalogId: String): String =
    "$type/$catalogId"

/** Codigo HTTP do erro, do tipo proprio ou da mensagem localizada ("HTTP 404"). */
internal fun addonHealthHttpCode(error: Throwable): Int? {
    (error as? AddonHttpException)?.let { return it.statusCode }
    val message = error.message ?: return null
    return ADDON_HTTP_CODE_REGEX.find(message)?.groupValues?.getOrNull(1)?.toIntOrNull()
}

private val ADDON_HTTP_CODE_REGEX = Regex("""HTTP\s+(\d{3})""")

internal fun addonHealthFailureOutcome(error: Throwable, httpCode: Int?): AddonHealthOutcome =
    when {
        httpCode != null -> AddonHealthOutcome.HTTP_ERROR
        error is IllegalArgumentException -> AddonHealthOutcome.INVALID
        error::class.simpleName?.contains("Serialization") == true -> AddonHealthOutcome.INVALID
        else -> AddonHealthOutcome.UNREACHABLE
    }

/**
 * Erro cacheado de catalogo em backoff: quem chama recebe o mesmo tipo de
 * falha de antes (fileira vazia/erro), mas sem requisicao nova.
 */
class AddonCatalogBackoffException(
    message: String,
    val httpCode: Int?,
) : IllegalStateException(message)

object AddonHealthRepository {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _states = MutableStateFlow<Map<String, AddonHealthState>>(emptyMap())
    val states: StateFlow<Map<String, AddonHealthState>> = _states.asStateFlow()

    private var profileId: Int = 1
    private var loadedProfileId: Int? = null

    internal var nowProvider: () -> Long = { Clock.System.now().toEpochMilliseconds() }

    /** Carrega o estado persistido do perfil (saude acompanha o perfil). */
    fun load(profileId: Int) {
        if (loadedProfileId == profileId) return
        val firstLoad = loadedProfileId == null
        this.profileId = profileId
        loadedProfileId = profileId
        val payload = runCatching { AddonStorage.loadAddonHealth(profileId) }.getOrNull()
        val persisted = payload
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { json.decodeFromString<Map<String, AddonHealthState>>(it) }.getOrNull() }
            .orEmpty()
        // Trafego antes do primeiro load (raro) nao se perde; troca de
        // perfil nao mistura estado do perfil anterior.
        _states.value = if (firstLoad) persisted + _states.value else persisted
    }

    fun clearInMemory() {
        loadedProfileId = null
        _states.value = emptyMap()
    }

    fun stateFor(manifestUrl: String): AddonHealthState? = _states.value[manifestUrl]

    /**
     * Manifest/catalogo com erro recente nao e re-tentado sozinho ate a
     * janela passar. Stream nunca e barrado (busca e acao do usuario).
     */
    fun shouldAttempt(manifestUrl: String, kind: AddonHealthKind, key: String = ""): Boolean {
        if (kind == AddonHealthKind.STREAM) return true
        val facet = stateFor(manifestUrl)?.facet(kind, key) ?: return true
        if (!facet.isFailure) return true
        return nowProvider() >= facet.nextRetryAtMs
    }

    /** Faceta em backoff agora, se houver (p/ montar o erro cacheado). */
    fun backoffFacet(manifestUrl: String, kind: AddonHealthKind, key: String = ""): AddonHealthFacet? {
        val facet = stateFor(manifestUrl)?.facet(kind, key) ?: return null
        return facet.takeIf { it.isFailure && nowProvider() < it.nextRetryAtMs }
    }

    fun recordSuccess(
        manifestUrl: String,
        kind: AddonHealthKind,
        key: String = "",
        responseMs: Long? = null,
        detail: String? = null,
    ) {
        val slow = responseMs != null && responseMs >= ADDON_HEALTH_SLOW_MS
        record(
            manifestUrl = manifestUrl,
            facet = AddonHealthFacet(
                kind = kind,
                key = key,
                outcome = if (slow) AddonHealthOutcome.SLOW else AddonHealthOutcome.OK,
                detail = detail,
                checkedAtMs = nowProvider(),
                responseMs = responseMs,
            ),
        )
    }

    fun recordNoStream(
        manifestUrl: String,
        responseMs: Long? = null,
    ) {
        record(
            manifestUrl = manifestUrl,
            facet = AddonHealthFacet(
                kind = AddonHealthKind.STREAM,
                outcome = AddonHealthOutcome.NO_STREAM,
                checkedAtMs = nowProvider(),
                responseMs = responseMs,
            ),
        )
    }

    /**
     * Registra falha. [applyBackoff] falso p/ busca (query do usuario nao
     * barra o catalogo da Home) e stream (nunca barrado).
     */
    fun recordFailure(
        manifestUrl: String,
        kind: AddonHealthKind,
        key: String = "",
        error: Throwable? = null,
        outcome: AddonHealthOutcome? = null,
        httpCode: Int? = null,
        detail: String? = null,
        responseMs: Long? = null,
        applyBackoff: Boolean = kind != AddonHealthKind.STREAM,
    ) {
        val now = nowProvider()
        val previous = stateFor(manifestUrl)?.facet(kind, key)
        val failures = (previous?.consecutiveFailures ?: 0) + 1
        val resolvedCode = httpCode ?: error?.let(::addonHealthHttpCode)
        record(
            manifestUrl = manifestUrl,
            facet = AddonHealthFacet(
                kind = kind,
                key = key,
                outcome = outcome
                    ?: error?.let { addonHealthFailureOutcome(it, resolvedCode) }
                    ?: AddonHealthOutcome.UNREACHABLE,
                httpCode = resolvedCode,
                detail = detail ?: error?.message?.take(120),
                checkedAtMs = now,
                responseMs = responseMs,
                consecutiveFailures = failures,
                nextRetryAtMs = if (applyBackoff) now + addonHealthBackoffMs(failures) else 0L,
            ),
        )
    }

    /** Acao manual ("testar agora"/recarregar): zera a janela, mantem historico. */
    fun clearBackoff(manifestUrl: String) {
        val current = stateFor(manifestUrl) ?: return
        if (current.facets.none { it.nextRetryAtMs > 0L }) return
        _states.update { states ->
            val state = states[manifestUrl] ?: return@update states
            states + (manifestUrl to state.copy(
                facets = state.facets.map { it.copy(nextRetryAtMs = 0L) },
            ))
        }
        persist()
    }

    fun remove(manifestUrl: String) {
        if (manifestUrl !in _states.value) return
        _states.update { it - manifestUrl }
        persist()
    }

    private fun record(manifestUrl: String, facet: AddonHealthFacet) {
        var previous: AddonHealthFacet? = null
        _states.update { states ->
            val current = states[manifestUrl] ?: AddonHealthState(manifestUrl)
            previous = current.facet(facet.kind, facet.key)
            states + (manifestUrl to current.withFacet(facet))
        }
        // Sucesso repetido nao precisa gravar toda vez; transicao e falha sim.
        val materialChange = previous == null ||
            previous.outcome != facet.outcome ||
            previous.httpCode != facet.httpCode ||
            previous.consecutiveFailures != facet.consecutiveFailures ||
            facet.checkedAtMs - previous.checkedAtMs >= 60_000L
        if (materialChange) persist()
        logTransition(manifestUrl, previous, facet)
    }

    /**
     * Log resumido: so transicao (entrou em erro, mudou o erro, voltou).
     * A mesma falha repetida nao repete linha; a contagem vai na transicao.
     */
    private fun logTransition(
        manifestUrl: String,
        previous: AddonHealthFacet?,
        facet: AddonHealthFacet,
    ) {
        val wasFailure = previous?.isFailure == true
        val sameFailure = wasFailure && facet.isFailure &&
            previous.outcome == facet.outcome &&
            previous.httpCode == facet.httpCode
        if (sameFailure) return
        if (!facet.isFailure && !wasFailure && previous != null) return
        val addon = InAppLogger.redactUrl(manifestUrl)
        when {
            facet.isFailure -> InAppLogger.warn(
                "Addons/Health",
                "addon=$addon kind=${facet.kind.name.lowercase()} key=${facet.key} " +
                    "outcome=${facet.outcome.name.lowercase()} http=${facet.httpCode ?: "-"} " +
                    "failures=${facet.consecutiveFailures} " +
                    "retryInMs=${(facet.nextRetryAtMs - facet.checkedAtMs).coerceAtLeast(0L)}",
            )
            wasFailure -> InAppLogger.info(
                "Addons/Health",
                "addon=$addon kind=${facet.kind.name.lowercase()} key=${facet.key} recovered " +
                    "outcome=${facet.outcome.name.lowercase()} responseMs=${facet.responseMs ?: -1L}",
            )
            else -> Unit
        }
    }

    private fun persist() {
        if (loadedProfileId == null) return
        val payload = runCatching { json.encodeToString(_states.value) }.getOrNull() ?: return
        runCatching { AddonStorage.saveAddonHealth(profileId, payload) }
    }
}
