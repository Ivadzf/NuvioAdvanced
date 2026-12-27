package com.nuvio.app.features.party.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TurnCredentialsTest {

    @Test
    fun defaultRelayIsTheAdvancedVps() {
        assertEquals(
            "https://turn.79-182-27-188.sslip.io",
            DEFAULT_TURN_ENDPOINT_URL,
        )
        assertEquals(
            DEFAULT_TURN_ENDPOINT_URL,
            normalizeTurnEndpointUrl(DEFAULT_TURN_ENDPOINT_URL),
        )
    }

    @Test
    fun normalizeRequiresHttpsExceptLoopback() {
        assertEquals(
            "https://turn.example.workers.dev",
            normalizeTurnEndpointUrl("turn.example.workers.dev/"),
        )
        assertEquals(
            "https://turn.example.workers.dev/base",
            normalizeTurnEndpointUrl(" https://turn.example.workers.dev/base/ "),
        )
        assertEquals(
            "http://127.0.0.1:8787",
            normalizeTurnEndpointUrl("http://127.0.0.1:8787"),
        )
        assertNull(normalizeTurnEndpointUrl("http://turn.example.workers.dev"))
        assertNull(normalizeTurnEndpointUrl("https://user:secret@turn.example.workers.dev"))
        assertNull(normalizeTurnEndpointUrl("https://turn.example.workers.dev/?token=x"))
        assertNull(normalizeTurnEndpointUrl("https://turn.example.workers.dev:99999"))
        assertNull(normalizeTurnEndpointUrl(""))
        assertNull(normalizeTurnEndpointUrl("not a url"))
    }

    @Test
    fun endpointPathIsAppendedOnce() {
        assertEquals(
            "https://turn.example.workers.dev/v1/turn-credentials",
            turnCredentialsEndpoint("https://turn.example.workers.dev"),
        )
        assertEquals(
            "https://turn.example.workers.dev/v1/turn-credentials",
            turnCredentialsEndpoint("https://turn.example.workers.dev/v1/turn-credentials"),
        )
    }

    @Test
    fun parseWorkerContract() {
        val result = parseTurnCredentialsResponse(
            """
            {"iceServers":[
              {"urls":["stun:stun.cloudflare.com:3478"]},
              {"urls":["turn:turn.cloudflare.com:3478?transport=udp",
                       "turns:turn.cloudflare.com:5349?transport=tcp"],
               "username":"user-1","credential":"secret-1"}
            ],"expiresInSeconds":3600}
            """.trimIndent(),
            nowEpochSeconds = 1_000L,
        )
        assertEquals(TurnFetchStatus.Ready, result.status)
        assertEquals(3600L, result.expiresInSeconds)
        assertEquals(2, result.iceServers.size)
        assertEquals("user-1", result.iceServers[1].username)
        assertEquals(2, result.iceServers[1].urls.size)
    }

    @Test
    fun parseCloudflareNativeShape() {
        val result = parseTurnCredentialsResponse(
            """
            {"iceServers":{"urls":"turn:turn.cloudflare.com:3478",
             "username":"user-1","credential":"secret-1"},"ttl":600}
            """.trimIndent(),
            nowEpochSeconds = 1_000L,
        )
        assertEquals(TurnFetchStatus.Ready, result.status)
        assertEquals(600L, result.expiresInSeconds)
        assertEquals(1, result.iceServers.size)
    }

    @Test
    fun parseRejectsMissingTurnAndBadJson() {
        assertEquals(
            TurnFetchStatus.NoTurnServers,
            parseTurnCredentialsResponse(
                """{"iceServers":[{"urls":["stun:stun.cloudflare.com:3478"]}]}""",
                nowEpochSeconds = 1_000L,
            ).status,
        )
        // TURN sem credencial não autentica: não conta como relay.
        assertEquals(
            TurnFetchStatus.NoTurnServers,
            parseTurnCredentialsResponse(
                """{"iceServers":[{"urls":["turn:turn.cloudflare.com:3478"]}]}""",
                nowEpochSeconds = 1_000L,
            ).status,
        )
        assertEquals(
            TurnFetchStatus.BadResponse,
            parseTurnCredentialsResponse("not json", nowEpochSeconds = 1_000L).status,
        )
        assertEquals(
            TurnFetchStatus.BadResponse,
            parseTurnCredentialsResponse("""{"ok":true}""", nowEpochSeconds = 1_000L).status,
        )
    }

    @Test
    fun iceServerToStringRedactsCredential() {
        val server = VoiceIceServer(
            urls = listOf("turn:turn.cloudflare.com:3478"),
            username = "user-1",
            credential = "secret-1",
        )
        assertFalse(server.toString().contains("user-1"))
        assertFalse(server.toString().contains("secret-1"))
        assertTrue(server.toString().contains("turn:turn.cloudflare.com:3478"))
    }
}
