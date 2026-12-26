package com.nuvio.app.features.livetv

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LiveTvXtreamJsonTest {
    @Test
    fun truncatedGiantCatalogSalvagesCompleteItems() {
        // Corte do teto de leitura HTTP (16 MiB) no meio do terceiro item,
        // com o marcador que a camada HTTP injeta. Antes: o Sob demanda
        // inteiro morria com "Unexpected JSON token".
        val payload = """
            [
              {"stream_id":"1","name":"Filme Um","category_id":"9"},
              {"stream_id":2,"name":"Filme Dois","category_ids":[9]},
              {"stream_id":"3","name":"Filme Tr
            """.trimIndent() + "\n...[truncated]"

        val parsed = parsePortalJson(payload) as JsonArray

        assertEquals(2, parsed.size)
        val second = parsed[1] as JsonObject
        assertEquals("Filme Dois", (second["name"] as JsonPrimitive).contentOrNull)
    }

    @Test
    fun bracesInsideStringsDoNotFoolSalvage() {
        val payload = """
            [
              {"stream_id":"1","name":"Filme } ] \" estranho","category_ids":["7","8"]},
              {"stream_id":"2","name":"Cortado
            """.trimIndent() + "\n...[truncated]"

        val parsed = parsePortalJson(payload) as JsonArray

        assertEquals(1, parsed.size)
    }

    @Test
    fun validJsonParsesUnchanged() {
        val parsed = parsePortalJson("""[{"category_id":9,"category_name":"Ação"}]""") as JsonArray
        assertEquals(1, parsed.size)
    }

    @Test
    fun garbageWithoutCompleteItemStillFails() {
        assertFailsWith<Exception> { parsePortalJson("""[{"stream_id":"1","name":"Cort""") }
        assertFailsWith<Exception> { parsePortalJson("nao e json") }
    }
}
