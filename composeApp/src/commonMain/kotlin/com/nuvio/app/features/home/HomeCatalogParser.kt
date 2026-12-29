package com.nuvio.app.features.home

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

internal object HomeCatalogParser {
    private val json = Json {
        ignoreUnknownKeys = true
    }

    fun parseCatalog(
        payload: String,
        maxItems: Int? = null,
    ): List<MetaPreview> {
        return parseCatalogResponse(
            payload = payload,
            maxItems = maxItems,
        ).items
    }

    fun parseCatalogResponse(
        payload: String,
        maxItems: Int? = null,
    ): ParsedCatalogResponse {
        val root = json.parseToJsonElement(payload).jsonObject
        val metas = root.array("metas")
        val parsedItems = buildList {
            val seenKeys = mutableSetOf<String>()
            for (element in metas) {
                if (maxItems != null && size >= maxItems) break

                val meta = element as? JsonObject ?: continue
                val item = parseMetaPreview(meta) ?: continue
                if (seenKeys.add(item.stableKey())) {
                    add(item)
                }
            }
        }
        return ParsedCatalogResponse(
            items = parsedItems,
            rawItemCount = metas.size,
        )
    }


    // Um meta de catalogo (ou item de colecao). Colecao dentro de
    // colecao mantem o bloco ate 2 niveis; abaixo disso o item segue
    // colecao pelo type e o bloco completo vem do meta ao abrir.
    fun parseMetaPreview(meta: JsonObject, depth: Int = 0): MetaPreview? {
        val id = meta.string("id")
        val type = meta.string("type")
        val name = meta.string("name")
        if (id.isNullOrBlank() || type.isNullOrBlank() || name.isNullOrBlank()) {
            return null
        }
        val landscapePoster = meta.string("landscapePoster")?.takeIf { it.isNotBlank() }
        return MetaPreview(
            id = id,
            type = type,
            name = name,
            poster = meta.string("poster"),
            banner = meta.string("banner") ?: meta.string("background") ?: landscapePoster,
            logo = meta.string("logo"),
            posterShape = meta.string("posterShape").toPosterShape(),
            description = meta.string("description"),
            releaseInfo = meta.string("releaseInfo"),
            rawReleaseDate = meta.string("released"),
            imdbRating = meta.string("imdbRating"),
            genres = meta.array("genres").mapNotNull { genre ->
                (genre as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            },
            landscapePoster = landscapePoster,
            runtime = meta.string("runtime")?.trim()?.takeIf { it.isNotBlank() },
            status = meta.string("status")?.trim()?.takeIf { it.isNotBlank() },
            // Classificacao/idioma do preview: o modo infantil
            // filtra por eles; sem o campo, fica desconhecido.
            ageRating = meta.ageRating(),
            language = meta.string("language")?.trim()?.takeIf { it.isNotBlank() },
            collection = (meta["collection"] as? JsonObject)?.let { block ->
                parseCollectionBlock(block, depth)
            },
        )
    }

    // Bloco `collection` do meta: items sao previews completos,
    // sources sao catalogos lidos pagina a pagina. Bloco vazio {}
    // tambem marca colecao (conteudo vem do meta ao abrir).
    fun parseCollectionBlock(block: JsonObject, depth: Int = 0): AddonCollectionBlock =
        AddonCollectionBlock(
            items = if (depth >= 2) {
                emptyList()
            } else {
                block.array("items").mapNotNull { element ->
                    (element as? JsonObject)?.let { parseMetaPreview(it, depth + 1) }
                }
            },
            sources = block.array("sources").mapNotNull { element ->
                val source = element as? JsonObject ?: return@mapNotNull null
                val type = source.string("type")?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                val catalogId = source.string("catalogId")?.takeIf { it.isNotBlank() }
                    ?: source.string("id")?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                AddonCollectionSource(
                    type = type,
                    catalogId = catalogId,
                    genre = source.string("genre")?.takeIf { it.isNotBlank() },
                    addonId = source.string("addonId")?.takeIf { it.isNotBlank() },
                    name = source.string("name")?.takeIf { it.isNotBlank() },
                )
            },
            layout = block.string("layout")?.takeIf { it.isNotBlank() },
            merge = block.string("merge")?.takeIf { it.isNotBlank() },
        )

    private fun JsonObject.string(name: String): String? =
        (this[name] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.ageRating(): String? {
        val appExtras = this["app_extras"] as? JsonObject
        return listOf(
            string("ageRating"),
            string("certification"),
            appExtras?.string("certificationLocal"),
            appExtras?.string("certification"),
        ).firstNotNullOfOrNull { value ->
            value?.trim()?.takeIf { it.isNotBlank() }
        }
    }

    private fun JsonObject.array(name: String): JsonArray =
        this[name] as? JsonArray ?: JsonArray(emptyList())

    private fun String?.toPosterShape(): PosterShape =
        when (this?.lowercase()) {
            "square" -> PosterShape.Square
            "landscape" -> PosterShape.Landscape
            else -> PosterShape.Poster
        }
}

data class ParsedCatalogResponse(
    val items: List<MetaPreview>,
    val rawItemCount: Int,
)
