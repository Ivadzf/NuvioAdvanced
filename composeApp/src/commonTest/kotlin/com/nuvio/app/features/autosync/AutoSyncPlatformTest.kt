package com.nuvio.app.features.autosync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutoSyncPlatformTest {

    @Test
    fun lruCacheEvictsTheLeastRecentlyUsedEntry() {
        val cache = AutoSyncLruCache<String, Int>(maxEntries = 2)
        cache["a"] = 1
        cache["b"] = 2
        assertEquals(1, cache["a"]) // touch "a", so "b" is now the oldest
        cache["c"] = 3
        assertNull(cache["b"])
        assertEquals(1, cache["a"])
        assertEquals(3, cache["c"])
        assertEquals(3, cache.remove("c"))
        assertNull(cache["c"])
    }

    @Test
    fun putIfAbsentKeepsTheFirstValueAndReturnsIt() {
        val map = mutableMapOf<Long, Long>()
        assertNull(map.autoSyncPutIfAbsent(1L, 10L))
        assertEquals(10L, map.autoSyncPutIfAbsent(1L, 20L))
        assertEquals(10L, map[1L])
    }

    @Test
    fun downloadedSourcesSupportSyncLikeStreaming() {
        assertTrue(autoSyncSourceSupportsSync("https://example.com/movie.mkv"))
        assertTrue(autoSyncSourceSupportsSync("http://example.com/movie.mkv"))
        assertTrue(autoSyncSourceSupportsSync("file:///storage/emulated/0/Movie.mkv"))
        assertTrue(autoSyncSourceSupportsSync("/storage/emulated/0/Movie.mkv"))
        assertFalse(autoSyncSourceSupportsSync("content://downloads/movie.mkv"))
        assertFalse(autoSyncSourceSupportsSync("torrent://abc123"))
        assertFalse(autoSyncSourceSupportsSync(""))
        assertTrue(autoSyncIsLocalFileUrl("file:///storage/Movie.pt.srt"))
        assertFalse(autoSyncIsLocalFileUrl("https://example.com/Movie.pt.srt"))
    }

    @Test
    fun localRangeHeaderParsesLikeAWebServer() {
        assertEquals(AutoSyncLocalRange(0L, 99L), parseAutoSyncRangeHeader("bytes=0-99", 1_000L))
        assertEquals(AutoSyncLocalRange(500L, 999L), parseAutoSyncRangeHeader("bytes=500-", 1_000L))
        assertEquals(AutoSyncLocalRange(900L, 999L), parseAutoSyncRangeHeader("bytes=-100", 1_000L))
        assertEquals(AutoSyncLocalRange(0L, 999L), parseAutoSyncRangeHeader("bytes=0-99999", 1_000L))
        assertEquals(AutoSyncLocalRange(0L, 999L), parseAutoSyncRangeHeader("bytes=-5000", 1_000L))
        // Unsatisfiable: end before start, the caller answers 416.
        assertEquals(AutoSyncLocalRange(1_000L, 999L), parseAutoSyncRangeHeader("bytes=1000-", 1_000L))
        assertNull(parseAutoSyncRangeHeader(null, 1_000L))
        assertNull(parseAutoSyncRangeHeader("items=0-99", 1_000L))
        assertNull(parseAutoSyncRangeHeader("bytes=abc-def", 1_000L))
        assertNull(parseAutoSyncRangeHeader("bytes=99-0", 1_000L))
        assertNull(parseAutoSyncRangeHeader("bytes=-0", 1_000L))
    }

    @Test
    fun monotonicClockMovesForward() {
        val first = autoSyncNanoTime()
        val second = autoSyncNanoTime()
        assertEquals(true, second >= first)
        assertEquals(true, autoSyncElapsedRealtimeMs() >= 0L)
    }
}
