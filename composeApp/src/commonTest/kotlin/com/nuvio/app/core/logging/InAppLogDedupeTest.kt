package com.nuvio.app.core.logging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InAppLogDedupeTest {

    private fun entry(
        dedupe: InAppLogDedupe,
        level: InAppLogLevel,
        tag: String,
        message: String,
        nowMs: Long,
        hasThrowable: Boolean = false,
    ) = dedupe.onEntry(level, tag, message, hasThrowable, nowMs, "2026-12-24 21:00:00.000")

    @Test
    fun identicalInfoRepeatsAggregateWithCount() {
        val dedupe = InAppLogDedupe()
        assertTrue(entry(dedupe, InAppLogLevel.Info, "Sync/Foreground", "foreground pull requested profile=1", 0).writeEntry)
        assertFalse(entry(dedupe, InAppLogLevel.Info, "Sync/Foreground", "foreground pull requested profile=1", 1_000).writeEntry)
        assertFalse(entry(dedupe, InAppLogLevel.Info, "Sync/Foreground", "foreground pull requested profile=1", 2_000).writeEntry)
        // Mudou o campo: transicao entra.
        assertTrue(entry(dedupe, InAppLogLevel.Info, "Sync/Foreground", "foreground pull requested profile=2", 3_000).writeEntry)

        val summaries = dedupe.flushSuppressed()
        assertEquals(1, summaries.size)
        assertTrue(summaries.single().message.contains("repeated 2 more times, 3 total"), summaries.single().message)
    }

    @Test
    fun tmdbFallbackEmptyAggregatesAcrossIds() {
        val dedupe = InAppLogDedupe()
        assertTrue(
            entry(
                dedupe, InAppLogLevel.Warn, "Metadata/TMDB",
                "Standalone fallback returned empty type=channel id=cs:channel:um", 0,
            ).writeEntry,
        )
        assertFalse(
            entry(
                dedupe, InAppLogLevel.Warn, "Metadata/TMDB",
                "Standalone fallback returned empty type=channel id=cs:channel:dois", 1_000,
            ).writeEntry,
        )
        assertFalse(
            entry(
                dedupe, InAppLogLevel.Warn, "Metadata/TMDB",
                "Standalone fallback returned empty type=channel id=cs:channel:tres", 2_000,
            ).writeEntry,
        )
        val summary = dedupe.flushSuppressed().single()
        assertEquals(InAppLogLevel.Warn, summary.level)
        assertTrue(summary.message.contains("type=channel"), summary.message)
        assertTrue(summary.message.contains("3 total"), summary.message)
        assertTrue(summary.message.contains("cs:channel:dois"), summary.message)
    }

    @Test
    fun manifestSuccessAggregatesForSessionUntilFailure() {
        val dedupe = InAppLogDedupe()
        val success = "refresh success name=Exemplo url=https://addon.exemplo.com/<redacted>/manifest.json"
        assertTrue(entry(dedupe, InAppLogLevel.Info, "Addons/Manifest", success, 0).writeEntry)
        // Horas depois, mesma sessao: continua agregado.
        assertFalse(entry(dedupe, InAppLogLevel.Info, "Addons/Manifest", success, 3 * 60 * 60_000L).writeEntry)

        val failure = entry(
            dedupe, InAppLogLevel.Error, "Addons/Manifest",
            "refresh failed url=https://addon.exemplo.com/<redacted>/manifest.json: HTTP 504",
            3 * 60 * 60_000L + 1_000,
        )
        assertTrue(failure.writeEntry)
        assertEquals(1, failure.summariesBefore.size)

        // Recuperacao depois da falha entra como primeira de novo.
        assertTrue(entry(dedupe, InAppLogLevel.Info, "Addons/Manifest", success, 3 * 60 * 60_000L + 2_000).writeEntry)
    }

    @Test
    fun watchedPublishIdenticalAggregatesChangedEnters() {
        val dedupe = InAppLogDedupe()
        val publish = "Watched publish source=Nuvio provider=nuvio items=10 keys=10"
        assertTrue(entry(dedupe, InAppLogLevel.Info, "WatchedRepository", publish, 0).writeEntry)
        assertFalse(entry(dedupe, InAppLogLevel.Info, "WatchedRepository", publish, 1_000).writeEntry)
        assertTrue(
            entry(
                dedupe, InAppLogLevel.Info, "WatchedRepository",
                "Watched publish source=Nuvio provider=nuvio items=11 keys=11", 2_000,
            ).writeEntry,
        )
    }

    @Test
    fun errorsTransitionsAndExcludedTagsAlwaysEnter() {
        val dedupe = InAppLogDedupe()
        repeat(3) { index ->
            assertTrue(
                entry(dedupe, InAppLogLevel.Error, "Player/SourceFallback", "source failed", index * 1_000L).writeEntry,
            )
            assertTrue(
                entry(dedupe, InAppLogLevel.Info, "Navigation", "tab=Home", index * 1_000L).writeEntry,
            )
            assertTrue(
                entry(dedupe, InAppLogLevel.Warn, "Addons/Health", "addon=x outcome=http_error", index * 1_000L).writeEntry,
            )
            assertTrue(
                entry(
                    dedupe, InAppLogLevel.Info, "Streams/AddonFetch", "fetch done",
                    index * 1_000L, hasThrowable = true,
                ).writeEntry,
            )
        }
    }

    @Test
    fun expiredWindowFlushesSummaryAndWritesAgain() {
        val dedupe = InAppLogDedupe()
        assertTrue(entry(dedupe, InAppLogLevel.Debug, "Metadata/TMDB", "lookup done", 0).writeEntry)
        assertFalse(entry(dedupe, InAppLogLevel.Debug, "Metadata/TMDB", "lookup done", 1_000).writeEntry)
        val afterWindow = entry(
            dedupe, InAppLogLevel.Debug, "Metadata/TMDB", "lookup done", 6 * 60_000L,
        )
        assertTrue(afterWindow.writeEntry)
        assertEquals(1, afterWindow.summariesBefore.size)
        assertTrue(afterWindow.summariesBefore.single().message.contains("2 total"))
    }
}

class InAppLogExportTest {

    private fun logEntry(
        index: Int,
        level: InAppLogLevel = InAppLogLevel.Info,
        tag: String = "App/Runtime",
        message: String = "entry $index",
    ): InAppLogEntry {
        val timestamp = "2026-12-24 21:00:00.000"
        return InAppLogEntry(
            timestamp = timestamp,
            level = level,
            tag = tag,
            category = "App",
            message = message,
            line = "$timestamp [${level.label}] [$tag] $message",
        )
    }

    @Test
    fun collapseOnlyConsecutiveIdentical() {
        val entries = listOf(
            logEntry(1, message = "same"),
            logEntry(2, message = "same"),
            logEntry(3, message = "same"),
            logEntry(4, message = "other"),
            logEntry(5, message = "same"),
        )
        val collapsed = InAppLogExport.collapseConsecutiveDuplicates(entries)
        assertEquals(4, collapsed.size)
        assertTrue(collapsed[1].message.contains("repeated 2 more times, 3 total"))
        assertEquals("same", collapsed[3].message)
    }

    @Test
    fun errorDumpWindowsAroundLastErrorWithMarkers() {
        val entries = (0 until 1_000).map { index ->
            when (index) {
                0 -> logEntry(index, tag = "App/Session", message = "Session started app=1.0")
                5 -> logEntry(index, level = InAppLogLevel.Error, tag = "App/Crash", message = "crash anterior stack")
                900 -> logEntry(index, level = InAppLogLevel.Error, tag = "Player", message = "playback failed stack")
                else -> logEntry(index)
            }
        }
        val dump = InAppLogExport.buildErrorDump(entries, listOf("Nuvio Advanced log"))
        assertTrue(dump.contains("Session started"), dump.take(500))
        assertTrue(dump.contains("crash anterior"), dump.take(500))
        assertTrue(dump.contains("playback failed stack"), dump.takeLast(500))
        assertTrue(dump.contains("omitted"), dump.take(500))
        assertTrue(dump.contains("Copy full log"), dump.take(500))
        assertFalse(dump.contains("entry 100\n"), "janela nao pode trazer o meio antigo")
        assertTrue(dump.lines().size < 300, "recorte tem ${dump.lines().size} linhas")
    }

    @Test
    fun errorDumpCharCapKeepsAnchorError() {
        val entries = (0 until 300).map { index ->
            if (index == 250) {
                logEntry(index, level = InAppLogLevel.Error, tag = "Player", message = "erro ancora")
            } else {
                logEntry(index, message = "entry $index " + "x".repeat(400))
            }
        }
        val dump = InAppLogExport.buildErrorDump(
            entries,
            listOf("Nuvio Advanced log"),
            maxChars = 10_000,
        )
        assertTrue(dump.contains("erro ancora"))
        assertTrue(dump.length <= 10_000 + 2_000, "dump com ${dump.length} chars")
    }

    @Test
    fun crashDumpWindowsAroundMostRecentCrash() {
        val entries = (0 until 1_000).map { index ->
            when (index) {
                0 -> logEntry(index, tag = "App/Session", message = "Session started app=1.0.1")
                200 -> logEntry(index, level = InAppLogLevel.Error, tag = "App/Crash", message = "crash antigo stack")
                500 -> logEntry(index, level = InAppLogLevel.Error, tag = "App/Crash", message = "crash recente stack")
                900 -> logEntry(index, level = InAppLogLevel.Error, tag = "Player", message = "erro depois do crash")
                else -> logEntry(index)
            }
        }
        val dump = InAppLogExport.buildCrashDump(entries, listOf("Nuvio Advanced log"))
        assertTrue(dump.contains("most recent crash"), dump.take(500))
        assertTrue(dump.contains("Session started"), dump.take(500))
        assertTrue(dump.contains("crash recente stack"), dump.takeLast(500))
        assertFalse(dump.contains("crash antigo"), "crash antigo fora do recorte")
        assertFalse(dump.contains("entry 100\n"), "janela nao pode trazer o meio antigo")
        assertFalse(dump.contains("erro depois do crash"), "erro longe do crash fora do recorte")
        assertTrue(dump.lines().size < 300, "recorte tem ${dump.lines().size} linhas")
    }

    @Test
    fun crashDumpWithoutCrashShowsLastEntries() {
        val entries = (0 until 1_000).map { index -> logEntry(index) }
        val dump = InAppLogExport.buildCrashDump(entries, listOf("Nuvio Advanced log"))
        assertTrue(dump.contains("no crash entry found"), dump.take(500))
        assertTrue(dump.contains("entry 999"), dump.takeLast(500))
        assertFalse(dump.contains("entry 100\n"), "sem crash mostra so as ultimas entradas")
        assertTrue(dump.lines().size < 300, "recorte tem ${dump.lines().size} linhas")
    }

    @Test
    fun crashDumpCharCapKeepsAnchorCrash() {
        val entries = (0 until 300).map { index ->
            if (index == 250) {
                logEntry(index, level = InAppLogLevel.Error, tag = "App/Crash", message = "crash ancora stack")
            } else {
                logEntry(index, message = "entry $index " + "x".repeat(400))
            }
        }
        val dump = InAppLogExport.buildCrashDump(
            entries,
            listOf("Nuvio Advanced log"),
            maxChars = 10_000,
        )
        assertTrue(dump.contains("crash ancora stack"))
        assertTrue(dump.length <= 10_000 + 2_000, "dump com ${dump.length} chars")
    }
}
