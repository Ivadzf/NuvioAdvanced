package com.nuvio.app.features.tmdb

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TmdbServiceCacheTest {
    @Test
    fun `cache round trips positive and negative entries`() {
        val entries = linkedMapOf(
            "1726:movie" to "tt0371746",
            "999:tv" to negativeImdbIdValue(1_700_000_000_000L),
        )

        assertEquals(entries, parseImdbIdCache(formatImdbIdCache(entries.entries.toList())))
    }

    @Test
    fun `cache parsing drops malformed lines`() {
        val parsed = parseImdbIdCache(
            listOf(
                "1726:movie=tt0371746",
                "garbage",
                "=tt0000000",
                "55:movie=not-an-id",
                "56:movie=-not-a-date",
                "",
            ).joinToString("\n"),
        )

        assertEquals(mapOf("1726:movie" to "tt0371746"), parsed)
        assertEquals(emptyMap(), parseImdbIdCache(null))
    }

    @Test
    fun `negative entry is trusted only within its ttl`() {
        val learnedAt = 1_700_000_000_000L
        val value = negativeImdbIdValue(learnedAt)

        assertTrue(isFreshNegativeImdbId(value, learnedAt))
        assertTrue(isFreshNegativeImdbId(value, learnedAt + NegativeImdbIdTtlMs - 1))
        assertFalse(isFreshNegativeImdbId(value, learnedAt + NegativeImdbIdTtlMs))
        assertFalse(isFreshNegativeImdbId("tt0371746", learnedAt))
    }
}
