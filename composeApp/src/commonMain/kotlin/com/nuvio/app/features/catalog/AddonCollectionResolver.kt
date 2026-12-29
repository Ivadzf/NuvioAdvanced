package com.nuvio.app.features.catalog

import com.nuvio.app.features.addons.AddonManifest
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.addons.fetchAddonResponseText
import com.nuvio.app.features.addons.supportsResource
import com.nuvio.app.features.home.AddonCollectionBlock
import com.nuvio.app.features.home.AddonCollectionSource
import com.nuvio.app.features.home.HomeCatalogParser
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.addon_collection_load_failed
import org.jetbrains.compose.resources.getString

// Colecao de addon: o meta carrega o bloco `collection` com items
// (previews prontos) e sources (catalogos lidos pagina a pagina).
// A grade pagina sobre as partes sem esperar carregar tudo: cada
// source busca a proxima pagina so quando o buffer dela acaba.
internal object AddonCollectionResolver {
    private const val PAGE_SIZE = 60
    private const val META_TIMEOUT_MS = 15_000L
    private const val MANIFEST_READY_TIMEOUT_MS = 10_000L

    private val sessions = mutableMapOf<String, Session>()

    suspend fun page(
        target: CatalogTarget.AddonCollection,
        reset: Boolean,
        forceRefresh: Boolean,
    ): CatalogPage {
        val key = "${target.metaType}:${target.metaId}"
        val session = if (reset || sessions[key] == null) {
            createSession(target, forceRefresh).also { sessions[key] = it }
        } else {
            sessions.getValue(key)
        }
        return session.nextPage()
    }

    private suspend fun createSession(
        target: CatalogTarget.AddonCollection,
        forceRefresh: Boolean,
    ): Session {
        val previewBlock = target.previewBlock?.takeIf { it.hasContent }
        val resolved = if (previewBlock != null) {
            ResolvedBlock(block = previewBlock, originManifestUrl = null)
        } else {
            fetchMetaBlock(target, forceRefresh)
        } ?: throw IllegalStateException(getString(Res.string.addon_collection_load_failed))

        val manifests = readyManifests()
        val parts = buildList {
            if (resolved.block.items.isNotEmpty()) {
                add(PartState(fixedItems = resolved.block.items, source = null))
            }
            resolved.block.sources.forEach { source ->
                val manifestUrl = resolveSourceManifestUrl(
                    source = source,
                    originManifestUrl = resolved.originManifestUrl,
                    manifests = manifests,
                )
                if (manifestUrl != null) {
                    add(
                        PartState(
                            fixedItems = null,
                            source = ResolvedSource(
                                manifestUrl = manifestUrl,
                                type = source.type,
                                catalogId = source.catalogId,
                                genre = source.genre,
                            ),
                        ),
                    )
                }
            }
        }
        if (parts.isEmpty()) {
            // Bloco do preview sem source resolvivel (addon de origem
            // desconhecido): tenta o meta, que sabe a origem.
            if (previewBlock != null) {
                val fromMeta = fetchMetaBlock(target, forceRefresh)
                if (fromMeta != null) {
                    return createSession(
                        target.copy(previewBlock = null),
                        forceRefresh,
                    )
                }
            }
            throw IllegalStateException(getString(Res.string.addon_collection_load_failed))
        }
        return Session(
            parts = parts,
            chunkSize = collectionChunkSize(resolved.block.merge),
            forceRefresh = forceRefresh,
        )
    }

    private suspend fun fetchMetaBlock(
        target: CatalogTarget.AddonCollection,
        forceRefresh: Boolean,
    ): ResolvedBlock? {
        val candidates = candidateManifests(target)
        if (candidates.isEmpty()) return null
        return coroutineScope {
            val attempts = candidates.map { manifest ->
                async {
                    withTimeoutOrNull(META_TIMEOUT_MS) {
                        runCatching {
                            val url = buildAddonResourceUrl(
                                manifestUrl = manifest.transportUrl,
                                resource = "meta",
                                type = target.metaType,
                                id = target.metaId,
                            )
                            val payload = fetchAddonResponseText(
                                url = url,
                                forceRefresh = forceRefresh,
                            )
                            parseCollectionMetaPayload(payload)?.let { block ->
                                ResolvedBlock(
                                    block = block,
                                    originManifestUrl = manifest.transportUrl,
                                )
                            }
                        }.onFailure { error ->
                            if (error is CancellationException) throw error
                        }.getOrNull()
                    }
                }
            }
            var resolved: ResolvedBlock? = null
            for (attempt in attempts) {
                resolved = attempt.await()
                if (resolved != null) break
            }
            attempts.forEach { it.cancel() }
            resolved
        }
    }

    private suspend fun candidateManifests(
        target: CatalogTarget.AddonCollection,
    ): List<AddonManifest> {
        val manifests = readyManifests()
        val supporting = manifests.filter { manifest ->
            manifest.supportsResource("meta", target.metaType, target.metaId)
        }
        val withCollectionCatalog = manifests.filter { manifest ->
            manifest !in supporting &&
                manifest.catalogs.any { catalog ->
                    catalog.type.equals(target.metaType, ignoreCase = true)
                }
        }
        val withMetaResource = manifests.filter { manifest ->
            manifest !in supporting && manifest !in withCollectionCatalog &&
                manifest.resources.any { resource -> resource.name == "meta" }
        }
        return supporting + withCollectionCatalog + withMetaResource
    }

    private suspend fun readyManifests(): List<AddonManifest> {
        AddonRepository.initialize()
        fun manifests(): List<AddonManifest> =
            AddonRepository.uiState.value.addons.enabledAddons().mapNotNull { it.manifest }
        if (manifests().isNotEmpty()) return manifests()
        val pending = AddonRepository.uiState.value.addons.enabledAddons()
            .any { addon -> addon.manifest == null && addon.isRefreshing }
        if (!pending) return manifests()
        withTimeoutOrNull(MANIFEST_READY_TIMEOUT_MS) {
            AddonRepository.uiState.first { state ->
                state.addons.enabledAddons().any { it.manifest != null } ||
                    state.addons.enabledAddons().none { it.manifest == null && it.isRefreshing }
            }
        }
        return manifests()
    }

    private data class ResolvedBlock(
        val block: AddonCollectionBlock,
        val originManifestUrl: String?,
    )

    private data class ResolvedSource(
        val manifestUrl: String,
        val type: String,
        val catalogId: String,
        val genre: String?,
    )

    private class PartState(
        fixedItems: List<MetaPreview>?,
        val source: ResolvedSource?,
    ) {
        val buffer: ArrayDeque<MetaPreview> = ArrayDeque(fixedItems.orEmpty())
        var nextSkip: Int = 0
        var exhausted: Boolean = fixedItems != null && fixedItems.isEmpty()
    }

    private class Session(
        private val parts: List<PartState>,
        private val chunkSize: Int,
        private val forceRefresh: Boolean,
    ) {
        private val seenKeys = mutableSetOf<String>()
        private var servedCount: Int = 0

        suspend fun nextPage(): CatalogPage {
            val pageItems = mutableListOf<MetaPreview>()
            while (pageItems.size < PAGE_SIZE && parts.any { !it.exhausted }) {
                var progressed = false
                for (part in parts) {
                    if (pageItems.size >= PAGE_SIZE) break
                    if (part.exhausted) continue
                    fillBuffer(part)
                    var taken = 0
                    while (
                        taken < chunkSize &&
                        pageItems.size < PAGE_SIZE &&
                        part.buffer.isNotEmpty()
                    ) {
                        val item = part.buffer.removeFirst()
                        if (seenKeys.add(item.stableKey())) {
                            pageItems += item
                            taken++
                            progressed = true
                        }
                    }
                    if (part.source == null && part.buffer.isEmpty()) {
                        part.exhausted = true
                    }
                }
                if (!progressed && parts.all { it.exhausted }) break
            }
            servedCount += pageItems.size
            val hasMore = parts.any { !it.exhausted }
            return CatalogPage(
                items = pageItems,
                rawItemCount = pageItems.size,
                nextSkip = if (hasMore && pageItems.isNotEmpty()) servedCount else null,
            )
        }

        private suspend fun fillBuffer(part: PartState) {
            val source = part.source ?: return
            if (part.buffer.isNotEmpty() || part.exhausted) return
            val fetched = fetchCatalogPage(
                manifestUrl = source.manifestUrl,
                type = source.type,
                catalogId = source.catalogId,
                genre = source.genre,
                skip = part.nextSkip.takeIf { it > 0 },
                forceRefresh = forceRefresh && part.nextSkip == 0,
            )
            if (fetched.rawItemCount <= 0) {
                part.exhausted = true
                return
            }
            part.nextSkip += fetched.rawItemCount
            val fresh = fetched.items.filter { item -> item.stableKey() !in seenKeys }
            if (fresh.isEmpty()) {
                // Addon ignorou o skip e repetiu a pagina: encerra a
                // source em vez de paginar em circulo.
                part.exhausted = true
                return
            }
            part.buffer.addAll(fresh)
        }
    }
}

// sequential (padrao): parte inteira antes da proxima; interleaved:
// um de cada parte por vez; alternating: 20 de cada.
internal fun collectionChunkSize(merge: String?): Int = when (merge?.lowercase()) {
    "interleaved" -> 1
    "alternating" -> 20
    else -> Int.MAX_VALUE
}

internal fun resolveSourceManifestUrl(
    source: AddonCollectionSource,
    originManifestUrl: String?,
    manifests: List<AddonManifest>,
): String? {
    val addonId = source.addonId
    if (addonId != null) {
        return manifests.firstOrNull { manifest ->
            manifest.id == addonId ||
                manifest.transportUrl == addonId ||
                manifest.transportUrl.removeSuffix("/manifest.json") ==
                addonId.removeSuffix("/manifest.json")
        }?.transportUrl
    }
    if (originManifestUrl != null) return originManifestUrl
    return manifests.firstOrNull { manifest ->
        manifest.catalogs.any { catalog ->
            catalog.type == source.type && catalog.id == source.catalogId
        }
    }?.transportUrl
}

// Meta de colecao: bloco `collection`, ou (sem bloco) `videos`
// listando filmes, que alguns addons servem como colecao.
internal fun parseCollectionMetaPayload(payload: String): AddonCollectionBlock? {
    val root = runCatching {
        Json { ignoreUnknownKeys = true }.parseToJsonElement(payload).jsonObject
    }.getOrNull() ?: return null
    val meta = root["meta"] as? JsonObject ?: return null
    val block = (meta["collection"] as? JsonObject)
        ?.let { HomeCatalogParser.parseCollectionBlock(it) }
    if (block != null && block.hasContent) return block
    val videos = meta["videos"] as? JsonArray ?: return block
    val items = videos.mapNotNull { element ->
        val video = element as? JsonObject ?: return@mapNotNull null
        val id = (video["id"] as? JsonPrimitive)?.contentOrNull
            ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val name = (video["title"] as? JsonPrimitive)?.contentOrNull
            ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        MetaPreview(
            id = id,
            type = "movie",
            name = name,
            poster = (video["thumbnail"] as? JsonPrimitive)?.contentOrNull,
            rawReleaseDate = (video["released"] as? JsonPrimitive)?.contentOrNull,
        )
    }
    return if (items.isEmpty()) block else AddonCollectionBlock(items = items)
}
