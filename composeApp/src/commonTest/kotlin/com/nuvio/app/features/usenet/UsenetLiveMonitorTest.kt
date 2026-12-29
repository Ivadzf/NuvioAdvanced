package com.nuvio.app.features.usenet

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UsenetLiveMonitorTest {
    private val names = listOf("Main", "Backup")

    private fun monitor() = UsenetLiveMonitor(
        indexerName = "Indexer",
        providers = names.map { UsenetLiveProvider(name = it) },
        startedAtMs = 1_000,
        updatedAtMs = 1_000,
    )

    @Test
    fun diagnosticsProvidersMergeByDisplayNameWithSpeed() {
        val first = mergeUsenetDiagnostics(
            monitor(),
            parseUsenetDiagnostics(
                """{"providers":[{"server":0,"articles":10,"bytes":1048576,"missing":1,"errors":0,"ttfbMs":42.4},
                {"server":1,"articles":2,"bytes":2048,"missing":0,"errors":1}],"filledArticles":3}""",
            ),
            names,
            nowMs = 3_000,
        )
        assertEquals(2, first.providers.size)
        assertEquals("Main", first.providers[0].name)
        assertEquals(10, first.providers[0].articles)
        assertEquals(42, first.providers[0].firstByteMs)
        assertEquals(3, first.filledArticles)
        // First reading has no previous byte count to measure against.
        assertEquals(0, first.bytesPerSecond)

        val second = mergeUsenetDiagnostics(
            first,
            parseUsenetDiagnostics(
                """{"providers":[{"server":0,"articles":30,"bytes":3145728,"missing":1,"errors":0},
                {"server":1,"articles":2,"bytes":2048,"missing":0,"errors":1}]}""",
            ),
            names,
            nowMs = 5_000,
        )
        // 2 MiB in 2 s.
        assertEquals(1_048_576, second.bytesPerSecond)
        assertEquals(42, second.providers[0].firstByteMs)
    }

    @Test
    fun twoListingsOfOneProviderMergeAndUnknownServerIsNumbered() {
        val merged = mergeUsenetDiagnostics(
            monitor(),
            parseUsenetDiagnostics(
                """{"providers":[{"server":0,"articles":1,"bytes":10,"missing":0,"errors":0},
                {"server":0,"articles":2,"bytes":20,"missing":1,"errors":0},
                {"server":5,"articles":7,"bytes":70,"missing":0,"errors":2}]}""",
            ),
            listOf("Main", "Main"),
            nowMs = 2_000,
        )
        assertEquals(listOf("Main", "Provider 6"), merged.providers.map { it.name })
        assertEquals(3, merged.providers[0].articles)
        assertEquals(30, merged.providers[0].bytes)
        assertEquals(1, merged.providers[0].missing)
    }

    @Test
    fun olderEngineDiagnosticsKeepLastCounts() {
        val withCounts = mergeUsenetDiagnostics(
            monitor(),
            parseUsenetDiagnostics(
                """{"providers":[{"server":0,"articles":4,"bytes":4096,"missing":0,"errors":0}]}""",
            ),
            names,
            nowMs = 2_000,
        )
        val marksOnly = mergeUsenetDiagnostics(
            withCounts,
            parseUsenetDiagnostics("""{"marksMs":{"session_request":12},"streamFailure":"missing-article"}"""),
            names,
            nowMs = 4_000,
        )
        assertEquals(4, marksOnly.totalArticles)
        assertEquals("missing-article", marksOnly.failure)
        assertEquals(4_000, marksOnly.updatedAtMs)
    }

    @Test
    fun unreadableBodyIsAnEmptyReading() {
        val reading = parseUsenetDiagnostics("not json")
        assertTrue(reading.providers.isEmpty())
        assertNull(reading.failure)
        assertTrue(parseUsenetDiagnostics("").providers.isEmpty())
    }

    @Test
    fun byteFormatting() {
        assertEquals("512 B", formatUsenetBytes(512))
        assertEquals("1 KB", formatUsenetBytes(1_024))
        assertEquals("1.5 MB", formatUsenetBytes(1_572_864))
        assertEquals("2 GB", formatUsenetBytes(2_147_483_648))
        assertEquals("", formatUsenetSpeed(0))
        assertEquals("1 MB/s", formatUsenetSpeed(1_048_576))
    }
}
