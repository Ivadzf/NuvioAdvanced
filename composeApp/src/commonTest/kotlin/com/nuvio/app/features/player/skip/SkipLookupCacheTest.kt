package com.nuvio.app.features.player.skip

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SkipLookupCacheTest {

    @Test
    fun lookupWithEveryRequestCompletedIsCacheable() {
        assertTrue(skipLookupCacheable(true, true, true, true, true))
    }

    @Test
    fun lookupWithAnyFailedRequestIsNotCacheable() {
        // #3162: a network failure must not be cached as "no skip segments".
        assertFalse(skipLookupCacheable(false, true, true))
        assertFalse(skipLookupCacheable(true, false, true))
        assertFalse(skipLookupCacheable(true, true, false))
    }

    @Test
    fun lookupWithNoRequestsIsCacheable() {
        assertTrue(skipLookupCacheable())
    }

    @Test
    fun aniSkipNotFoundCountsAsCompleted() {
        assertTrue(aniSkipStatusCompleted(200))
        assertTrue(aniSkipStatusCompleted(404))
    }

    @Test
    fun aniSkipServerAndRateLimitErrorsAreNotCompleted() {
        assertFalse(aniSkipStatusCompleted(429))
        assertFalse(aniSkipStatusCompleted(500))
        assertFalse(aniSkipStatusCompleted(503))
    }

    @Test
    fun providerResultCarriesItsCompletionState() {
        val failed = SkipProviderResult(emptyList(), completed = false)
        val emptyButCompleted = SkipProviderResult(emptyList(), completed = true)

        assertFalse(skipLookupCacheable(failed.completed, true))
        assertTrue(skipLookupCacheable(emptyButCompleted.completed, true))
    }
}
