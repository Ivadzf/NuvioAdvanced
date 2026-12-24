package com.nuvio.app.core.logging

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InAppLogRedactionTest {

    @Test
    fun xtreamCredentialsAndQueryNeverSurvive() {
        val line = InAppLogger.redact(
            "GET http://painel.exemplo.com:8080/live/usuarioSecreto/senhaSecreta/123.ts?token=abc123",
        )
        assertFalse(line.contains("usuarioSecreto"), line)
        assertFalse(line.contains("senhaSecreta"), line)
        assertFalse(line.contains("abc123"), line)
        assertTrue(line.contains("painel.exemplo.com:8080"), line)
    }

    @Test
    fun ipAndIpHostAreMasked() {
        val line = InAppLogger.redact(
            "manifest https://109-111-47-75.sslip.io/manifest.json host 192.168.0.10",
        )
        assertFalse(line.contains("109-111-47-75"), line)
        assertFalse(line.contains("192.168.0.10"), line)
        assertTrue(line.contains("/manifest.json"), line)
    }

    @Test
    fun keysTokensMacAndEmailAreMasked() {
        val line = InAppLogger.redact(
            "api_key=chaveTMDB123 Authorization: Bearer tokenSecreto " +
                "mac=AA:BB:CC:DD:EE:FF conta pessoa@exemplo.com " +
                "jwt eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.assinaturaSecreta",
        )
        assertFalse(line.contains("chaveTMDB123"), line)
        assertFalse(line.contains("tokenSecreto"), line)
        assertFalse(line.contains("AA:BB:CC:DD:EE:FF"), line)
        assertFalse(line.contains("pessoa@exemplo.com"), line)
        assertFalse(line.contains("assinaturaSecreta"), line)
    }

    @Test
    fun addonUrlKeepsHostAndPathWithoutQuery() {
        val url = InAppLogger.redactUrl(
            "https://addon.exemplo.com/stream/movie/tt123.json?apikey=segredo",
        )
        assertTrue(url.contains("addon.exemplo.com/stream/movie/tt123.json"), url)
        assertFalse(url.contains("segredo"), url)
    }

    @Test
    fun userinfoIsRemoved() {
        val url = InAppLogger.redactUrl("https://usuario:senha@addon.exemplo.com/manifest.json")
        assertFalse(url.contains("usuario"), url)
        assertFalse(url.contains("senha"), url)
    }
}
