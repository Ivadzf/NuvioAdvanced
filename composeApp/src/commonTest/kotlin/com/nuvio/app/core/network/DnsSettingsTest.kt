package com.nuvio.app.core.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DnsSettingsTest {

    @Test
    fun customUrlGetsDefaultPath() {
        assertEquals(
            "https://dns.example.com/dns-query",
            normalizeCustomDohUrl(" https://dns.example.com "),
        )
        assertEquals(
            "https://dns.example.com/dns-query",
            normalizeCustomDohUrl("https://dns.example.com/"),
        )
    }

    @Test
    fun customUrlKeepsPathPortAndQuery() {
        assertEquals(
            "https://dns.example.com:8443/custom-query?token=abc",
            normalizeCustomDohUrl("https://DNS.Example.com:8443/custom-query?token=abc"),
        )
        assertEquals(
            "https://1.1.1.1/dns-query",
            normalizeCustomDohUrl("https://1.1.1.1/dns-query/"),
        )
    }

    @Test
    fun customUrlRejectsUnsafeOrBrokenInput() {
        assertNull(normalizeCustomDohUrl(""))
        assertNull(normalizeCustomDohUrl("http://dns.example.com/dns-query"))
        assertNull(normalizeCustomDohUrl("dns.example.com"))
        assertNull(normalizeCustomDohUrl("https://user:pass@dns.example.com/dns-query"))
        assertNull(normalizeCustomDohUrl("https://dns.example.com/dns-query#frag"))
        assertNull(normalizeCustomDohUrl("https://dns example.com/dns-query"))
        assertNull(normalizeCustomDohUrl("https://dns.example.com:99999/dns-query"))
        assertNull(normalizeCustomDohUrl("https://-bad-.example.com/dns-query"))
        assertNull(normalizeCustomDohUrl("https://999.1.1.1/dns-query"))
    }

    @Test
    fun customHostLabel() {
        assertEquals("dns.example.com", customDohHost("https://dns.example.com:8443/dns-query"))
        assertNull(customDohHost("not a url"))
    }
}
