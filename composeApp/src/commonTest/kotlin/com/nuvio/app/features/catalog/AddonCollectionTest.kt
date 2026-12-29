package com.nuvio.app.features.catalog

import com.nuvio.app.features.addons.AddonManifest
import com.nuvio.app.features.addons.AddonCatalog
import com.nuvio.app.features.home.AddonCollectionSource
import com.nuvio.app.features.home.HomeCatalogParser
import com.nuvio.app.features.home.isAddonCollection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AddonCollectionTest {

    @Test
    fun `catalog entry with empty collection block is a collection`() {
        val result = HomeCatalogParser.parseCatalogResponse(
            """
            { "metas": [
              { "id": "example.netflix", "type": "movie", "name": "Netflix",
                "posterShape": "landscape", "collection": {} },
              { "id": "tt1", "type": "movie", "name": "One" },
              { "id": "streaming", "type": "collection", "name": "Streaming" }
            ] }
            """.trimIndent(),
        )
        assertTrue(result.items[0].isAddonCollection)
        assertFalse(result.items[1].isAddonCollection)
        assertTrue(result.items[2].isAddonCollection)
    }

    @Test
    fun `collection block parses items sources and nested collection`() {
        val result = HomeCatalogParser.parseCatalogResponse(
            """
            { "metas": [
              { "id": "example.netflix", "type": "collection", "name": "Netflix",
                "collection": {
                  "items": [
                    { "id": "tt0903747", "type": "series", "name": "Breaking Bad" },
                    { "id": "example.kids", "type": "collection", "name": "Kids",
                      "collection": { "items": [
                        { "id": "tt2", "type": "movie", "name": "Two" }
                      ] } }
                  ],
                  "sources": [
                    { "type": "movie", "catalogId": "netflix-movies" },
                    { "type": "series", "catalogId": "netflix-series",
                      "genre": "Drama", "name": "Drama series",
                      "addonId": "com.example.lists" },
                    { "type": "movie" }
                  ],
                  "layout": "rows",
                  "merge": "interleaved"
                } }
            ] }
            """.trimIndent(),
        )
        val block = result.items.single().collection
        assertEquals(listOf("tt0903747", "example.kids"), block?.items?.map { it.id })
        assertTrue(block?.items?.get(1)?.isAddonCollection == true)
        assertEquals(
            listOf("netflix-movies", "netflix-series"),
            block?.sources?.map { it.catalogId },
        )
        assertEquals("Drama", block?.sources?.get(1)?.genre)
        assertEquals("com.example.lists", block?.sources?.get(1)?.addonId)
        assertEquals("interleaved", block?.merge)
    }

    @Test
    fun `meta payload parses collection block and videos fallback`() {
        val fromBlock = parseCollectionMetaPayload(
            """
            { "meta": { "id": "example.netflix", "type": "collection",
              "name": "Netflix",
              "collection": { "sources": [
                { "type": "movie", "catalogId": "netflix-movies" }
              ] } } }
            """.trimIndent(),
        )
        assertEquals("netflix-movies", fromBlock?.sources?.single()?.catalogId)

        val fromVideos = parseCollectionMetaPayload(
            """
            { "meta": { "id": "franchise", "type": "movie", "name": "Saga",
              "videos": [
                { "id": "tt1", "title": "One", "thumbnail": "https://img/1.jpg" },
                { "id": "tt2", "title": "Two" }
              ] } }
            """.trimIndent(),
        )
        assertEquals(listOf("tt1", "tt2"), fromVideos?.items?.map { it.id })
        assertEquals("movie", fromVideos?.items?.first()?.type)

        assertNull(parseCollectionMetaPayload("""{ "meta": { "id": "tt1" } }"""))
        assertNull(parseCollectionMetaPayload("not json"))
    }

    @Test
    fun `chunk size follows merge mode`() {
        assertEquals(Int.MAX_VALUE, collectionChunkSize(null))
        assertEquals(Int.MAX_VALUE, collectionChunkSize("sequential"))
        assertEquals(1, collectionChunkSize("interleaved"))
        assertEquals(20, collectionChunkSize("alternating"))
    }

    @Test
    fun `source resolves by addon id origin then catalog match`() {
        val origin = manifest(
            id = "com.example.meta",
            transportUrl = "https://meta.example/manifest.json",
            catalogs = listOf(AddonCatalog(type = "movie", id = "netflix-movies", name = "Netflix")),
        )
        val other = manifest(
            id = "com.example.lists",
            transportUrl = "https://lists.example/manifest.json",
            catalogs = emptyList(),
        )
        val manifests = listOf(origin, other)

        assertEquals(
            "https://lists.example/manifest.json",
            resolveSourceManifestUrl(
                source = AddonCollectionSource(
                    type = "movie",
                    catalogId = "top",
                    addonId = "com.example.lists",
                ),
                originManifestUrl = origin.transportUrl,
                manifests = manifests,
            ),
        )
        assertEquals(
            origin.transportUrl,
            resolveSourceManifestUrl(
                source = AddonCollectionSource(type = "movie", catalogId = "netflix-movies"),
                originManifestUrl = origin.transportUrl,
                manifests = manifests,
            ),
        )
        assertEquals(
            origin.transportUrl,
            resolveSourceManifestUrl(
                source = AddonCollectionSource(type = "movie", catalogId = "netflix-movies"),
                originManifestUrl = null,
                manifests = manifests,
            ),
        )
        assertNull(
            resolveSourceManifestUrl(
                source = AddonCollectionSource(
                    type = "movie",
                    catalogId = "top",
                    addonId = "com.example.missing",
                ),
                originManifestUrl = origin.transportUrl,
                manifests = manifests,
            ),
        )
    }

    private fun manifest(
        id: String,
        transportUrl: String,
        catalogs: List<AddonCatalog>,
    ): AddonManifest = AddonManifest(
        id = id,
        name = id,
        description = "",
        version = "1.0.0",
        resources = emptyList(),
        types = emptyList(),
        catalogs = catalogs,
        transportUrl = transportUrl,
    )
}
