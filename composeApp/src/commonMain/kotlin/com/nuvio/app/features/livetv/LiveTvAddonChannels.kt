package com.nuvio.app.features.livetv

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.core.playback.isPlayableStreamUrl
import com.nuvio.app.core.playback.normalizeStreamUrl
import com.nuvio.app.core.playback.streamProtocolRank
import com.nuvio.app.core.playback.streamScheme
import com.nuvio.app.features.addons.AddonHealthKind
import com.nuvio.app.features.addons.AddonHealthOutcome
import com.nuvio.app.features.addons.AddonHealthRepository
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.ManagedAddon
import com.nuvio.app.features.addons.addonHealthCatalogKey
import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.catalog.buildCatalogUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.time.TimeSource

// Canais de addon no guia: addons instalados que expoem catalogo de TV ao
// vivo (type tv/channel + recurso stream) entram no LiveTV como fonte
// propria, agrupados por addon/categoria, sem misturar com a playlist do
// usuario. Ideia adaptada das forks NuvioPlusIPTV/Nuvio-One-M (GPL-3.0);
// implementacao propria sobre o modelo de canais existente.

internal data class LiveTvAddonCatalogRef(
    val manifestUrl: String,
    val addonName: String,
    val type: String,
    val catalogId: String,
    val catalogName: String,
)

private val liveTvAddonChannelTypes = setOf("tv", "channel")
private const val LIVE_TV_ADDON_CATALOG_TIMEOUT_MS = 20_000L
private const val LIVE_TV_ADDON_MAX_CHANNELS_PER_ADDON = 3_000
private val liveTvAddonJson = Json { ignoreUnknownKeys = true }
private val liveTvAddonFetchPermits = Semaphore(4)

/** Catalogos de TV ao vivo de um addon; vazio se ele nao expoe TV. */
internal fun liveTvAddonCatalogsOf(addon: ManagedAddon): List<LiveTvAddonCatalogRef> {
    val manifest = addon.manifest ?: return emptyList()
    if (!addon.isActive) return emptyList()
    val candidates = manifest.catalogs.filter { catalog ->
        catalog.type.lowercase() in liveTvAddonChannelTypes &&
            catalog.extra.none { it.isRequired } &&
            catalog.extraRequired.none { it != "genre" && it != "search" && it != "skip" } &&
            manifest.resources.any { resource ->
                resource.name == "stream" &&
                    (resource.types.isEmpty() || catalog.type in resource.types)
            }
    }
    if (candidates.isEmpty()) return emptyList()
    // Addon com catalogo principal por genero (ex.: King Cine TV) tambem
    // expoe um catalogo por categoria com os mesmos canais; usar so o
    // principal evita duplicar a lista inteira.
    val withGenreOptions = candidates.filter { catalog ->
        catalog.extra.any { it.name == "genre" && it.options.isNotEmpty() }
    }
    val selected = withGenreOptions.ifEmpty { candidates }
    return selected.map { catalog ->
        LiveTvAddonCatalogRef(
            manifestUrl = addon.manifestUrl,
            addonName = addon.displayTitle,
            type = catalog.type,
            catalogId = catalog.id,
            catalogName = catalog.name.ifBlank { catalog.id },
        )
    }
}

/** Todos os catalogos de TV dos addons ativos instalados. */
internal fun liveTvAddonCatalogRefs(): List<LiveTvAddonCatalogRef> =
    AddonRepository.uiState.value.addons.flatMap(::liveTvAddonCatalogsOf)

/**
 * Assinatura estavel do conjunto de catalogos de TV: muda quando um
 * manifesto chega, um addon entra/sai ou o perfil troca. Vazia quando
 * nenhum catalogo de TV e conhecido ainda.
 */
internal fun liveTvAddonCatalogSignature(catalogs: List<LiveTvAddonCatalogRef>): String =
    catalogs
        .map { "${it.manifestUrl}|${it.type}|${it.catalogId}" }
        .sorted()
        .joinToString("\n")

internal fun liveTvAddonChannelId(manifestUrl: String, type: String, metaId: String): String =
    "addon:$manifestUrl|$type|$metaId"

internal fun parseLiveTvAddonCatalog(
    payload: String,
    catalog: LiveTvAddonCatalogRef,
): List<LiveTvChannel> {
    val root = runCatching { liveTvAddonJson.parseToJsonElement(payload) as? JsonObject }
        .getOrNull() ?: return emptyList()
    val metas = root["metas"] as? JsonArray ?: return emptyList()
    return metas.mapNotNull { element ->
        val item = element as? JsonObject ?: return@mapNotNull null
        val metaId = item.addonText("id") ?: return@mapNotNull null
        val name = item.addonText("name") ?: item.addonText("title") ?: return@mapNotNull null
        val type = item.addonText("type") ?: catalog.type
        val genre = (item["genres"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotBlank) }
            ?.firstOrNull()
            ?: item.addonText("description")?.takeIf { it.length <= 40 }
        val group = listOfNotNull(catalog.addonName, genre ?: catalog.catalogName)
            .distinct()
            .joinToString(" · ")
        LiveTvChannel(
            id = liveTvAddonChannelId(catalog.manifestUrl, type, metaId),
            name = name,
            // URL real so existe ao tocar (resolve pelo addon); o
            // placeholder unico evita deduplicacao por streamUrl.
            streamUrl = "addon://${catalog.manifestUrl.hashCode()}/$type/$metaId",
            logoUrl = item.addonText("poster") ?: item.addonText("logo") ?: item.addonText("background"),
            group = group,
            playlistId = "addon:${catalog.manifestUrl}",
            playlistName = catalog.addonName,
            addonManifestUrl = catalog.manifestUrl,
            addonType = type,
            addonMetaId = metaId,
        )
    }
}

/**
 * Busca os canais de todos os addons com TV. Falha de um addon/catalogo
 * nao derruba os outros nem o guia.
 */
internal suspend fun fetchLiveTvAddonChannels(
    catalogs: List<LiveTvAddonCatalogRef> = liveTvAddonCatalogRefs(),
    forceRefresh: Boolean = false,
): List<LiveTvChannel> {
    if (catalogs.isEmpty()) return emptyList()
    return coroutineScope {
        catalogs.map { catalog ->
            async { fetchLiveTvAddonCatalogChannels(catalog, forceRefresh) }
        }.awaitAll().flatten()
    }.distinctBy { it.id }
}

private suspend fun fetchLiveTvAddonCatalogChannels(
    catalog: LiveTvAddonCatalogRef,
    forceRefresh: Boolean = false,
): List<LiveTvChannel> = liveTvAddonFetchPermits.withPermit {
    val catalogKey = addonHealthCatalogKey(catalog.type, catalog.catalogId)
    if (forceRefresh) {
        AddonHealthRepository.clearBackoff(catalog.manifestUrl)
    } else if (!AddonHealthRepository.shouldAttempt(
            catalog.manifestUrl,
            AddonHealthKind.CATALOG,
            catalogKey,
        )
    ) {
        // Catalogo em backoff (ex.: 404 do Meu Futebol): nao re-tenta nem
        // repete a linha de erro a cada abertura do guia.
        return@withPermit emptyList()
    }
    val channels = mutableListOf<LiveTvChannel>()
    var skip = 0
    var firstPageSize = -1
    var recordedOutcome = false
    while (channels.size < LIVE_TV_ADDON_MAX_CHANNELS_PER_ADDON) {
        val startedAt = TimeSource.Monotonic.markNow()
        val page = try {
            val url = buildCatalogUrl(catalog.manifestUrl, catalog.type, catalog.catalogId, null, null, skip)
            val payload = withTimeoutOrNull(LIVE_TV_ADDON_CATALOG_TIMEOUT_MS) { httpGetText(url) }
            if (payload == null) {
                if (!recordedOutcome) {
                    AddonHealthRepository.recordFailure(
                        manifestUrl = catalog.manifestUrl,
                        kind = AddonHealthKind.CATALOG,
                        key = catalogKey,
                        outcome = AddonHealthOutcome.UNREACHABLE,
                        detail = catalog.catalogName,
                        responseMs = startedAt.elapsedNow().inWholeMilliseconds,
                    )
                }
                null
            } else parseLiveTvAddonCatalog(payload, catalog).also {
                if (!recordedOutcome) {
                    recordedOutcome = true
                    AddonHealthRepository.recordSuccess(
                        manifestUrl = catalog.manifestUrl,
                        kind = AddonHealthKind.CATALOG,
                        key = catalogKey,
                        responseMs = startedAt.elapsedNow().inWholeMilliseconds,
                        detail = catalog.catalogName,
                    )
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Log resumido sai da saude (so transicao), sem repetir a
            // mesma linha a cada abertura.
            if (!recordedOutcome) {
                AddonHealthRepository.recordFailure(
                    manifestUrl = catalog.manifestUrl,
                    kind = AddonHealthKind.CATALOG,
                    key = catalogKey,
                    error = error,
                    detail = catalog.catalogName,
                    responseMs = startedAt.elapsedNow().inWholeMilliseconds,
                )
            }
            break
        }
        if (page.isNullOrEmpty()) break
        if (firstPageSize < 0) firstPageSize = page.size
        val fresh = page.filter { candidate -> channels.none { it.id == candidate.id } }
        channels += fresh
        // Pagina menor que a primeira ou sem canal novo: fim do catalogo.
        if (fresh.isEmpty() || page.size < firstPageSize) break
        skip += page.size
    }
    channels
}

/**
 * Resolve a stream do canal pelo addon na hora de tocar, com os headers
 * declarados (headers + behaviorHints.proxyHeaders.request).
 */
internal suspend fun resolveLiveTvAddonChannel(channel: LiveTvChannel): LiveTvChannel {
    val manifestUrl = channel.addonManifestUrl ?: return channel
    val type = channel.addonType ?: return channel
    val metaId = channel.addonMetaId ?: return channel
    val url = buildAddonResourceUrl(manifestUrl, "stream", type, metaId)
    val startedAt = TimeSource.Monotonic.markNow()
    val payloadOrNull = try {
        withTimeoutOrNull(LIVE_TV_ADDON_CATALOG_TIMEOUT_MS) { httpGetText(url) }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        AddonHealthRepository.recordFailure(
            manifestUrl = manifestUrl,
            kind = AddonHealthKind.STREAM,
            error = error,
            responseMs = startedAt.elapsedNow().inWholeMilliseconds,
        )
        throw error
    }
    val payload = payloadOrNull ?: run {
            AddonHealthRepository.recordFailure(
                manifestUrl = manifestUrl,
                kind = AddonHealthKind.STREAM,
                outcome = AddonHealthOutcome.UNREACHABLE,
                responseMs = startedAt.elapsedNow().inWholeMilliseconds,
            )
            InAppLogger.error(
                "LiveTv/AddonChannel",
                "resolve timeout channel=${channel.name} addon=${channel.playlistName}",
            )
            error("Addon did not answer for channel ${channel.name}")
        }
    val parsed = parseLiveTvAddonStreamResult(payload)
    val resolved = parsed.stream ?: run {
        AddonHealthRepository.recordNoStream(
            manifestUrl = manifestUrl,
            responseMs = startedAt.elapsedNow().inWholeMilliseconds,
        )
        // Erro honesto: diz o(s) protocolo(s) que o addon devolveu. Host
        // nunca vai pro log (pode carregar credencial na URL).
        InAppLogger.error(
            "LiveTv/AddonChannel",
            "resolve no playable stream channel=${channel.name} addon=${channel.playlistName} " +
                "protocols=${parsed.seenProtocols.joinToString(",").ifBlank { "none" }} host=redacted",
        )
        error(
            "Addon returned no playable stream for channel ${channel.name} " +
                "(protocols: ${parsed.seenProtocols.joinToString(", ").ifBlank { "none" }})",
        )
    }
    AddonHealthRepository.recordSuccess(
        manifestUrl = manifestUrl,
        kind = AddonHealthKind.STREAM,
        responseMs = startedAt.elapsedNow().inWholeMilliseconds,
    )
    InAppLogger.info(
        "LiveTv/AddonChannel",
        "resolve ok channel=${channel.name} addon=${channel.playlistName} " +
            "protocol=${streamScheme(resolved.first)} host=redacted",
    )
    return channel.copy(
        streamUrl = resolved.first,
        headers = resolved.second,
        streamType = liveTvAddonStreamType(resolved.first) ?: channel.streamType,
    )
}

private fun liveTvAddonStreamType(url: String): String? {
    val path = url.substringBefore('?').substringBefore('#').lowercase()
    return when {
        path.endsWith(".m3u8") || path.contains(".m3u8/") -> "hls"
        path.endsWith(".mpd") -> "dash"
        else -> streamScheme(url)?.takeIf { it != "http" && it != "https" }
    }
}

/** Resultado da resolucao: stream tocavel (se houver) + protocolos vistos. */
internal data class LiveTvAddonStreamResult(
    val stream: Pair<String, Map<String, String>>?,
    val seenProtocols: List<String>,
)

internal fun parseLiveTvAddonStream(payload: String): Pair<String, Map<String, String>>? =
    parseLiveTvAddonStreamResult(payload).stream

internal fun parseLiveTvAddonStreamResult(payload: String): LiveTvAddonStreamResult {
    val root = runCatching { liveTvAddonJson.parseToJsonElement(payload) as? JsonObject }
        .getOrNull() ?: return LiveTvAddonStreamResult(null, emptyList())
    val streams = root["streams"] as? JsonArray
        ?: return LiveTvAddonStreamResult(null, emptyList())
    val seenProtocols = linkedSetOf<String>()
    val candidates = mutableListOf<Pair<String, Map<String, String>>>()
    for (element in streams) {
        val stream = element as? JsonObject ?: continue
        val rawUrl = stream.addonText("url") ?: continue
        val url = normalizeStreamUrl(rawUrl)
        streamScheme(url)?.let(seenProtocols::add)
        // Alem de http(s): rtsp toca no ExoPlayer e rtmp/udp/rtp/mms no
        // libmpv (motor forcado pelo protocolo). O resto e descartado,
        // mas o protocolo fica registrado p/ o erro dizer o que veio.
        if (!isPlayableStreamUrl(url)) continue
        val headers = linkedMapOf<String, String>()
        (stream["headers"] as? JsonObject)?.let { headers.putAddonHeaders(it) }
        val proxyRequest = ((stream["behaviorHints"] as? JsonObject)
            ?.get("proxyHeaders") as? JsonObject)
            ?.get("request") as? JsonObject
        proxyRequest?.let { headers.putAddonHeaders(it) }
        candidates += url to headers
    }
    // Melhor protocolo primeiro, ordem do addon como desempate.
    val best = candidates.withIndex()
        .minWithOrNull(compareBy({ streamProtocolRank(it.value.first) }, { it.index }))
        ?.value
    return LiveTvAddonStreamResult(best, seenProtocols.toList())
}

private fun MutableMap<String, String>.putAddonHeaders(source: JsonObject) {
    source.forEach { (key, value) ->
        (value as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)?.let { put(key, it) }
    }
}

private fun JsonObject.addonText(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
