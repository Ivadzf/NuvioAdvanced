package com.nuvio.app.features.autosync

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

class AutoSyncSyncedSubtitleTest {

    @AfterTest
    fun reset() {
        AutoSyncSyncedSubtitle.clear()
        AutoSyncSyncedSubtitle.inProgressTimeoutMs = 10 * 60_000L
    }

    @Test
    fun `a run that ends late leaves the run that replaced it in progress`() {
        val first = AutoSyncSyncedSubtitle.start("https://subs/a.srt")
        val second = AutoSyncSyncedSubtitle.start("https://subs/a.srt")

        AutoSyncSyncedSubtitle.end(first)
        assertSame(second, AutoSyncSyncedSubtitle.status.value)

        AutoSyncSyncedSubtitle.end(second)
        assertNull(AutoSyncSyncedSubtitle.status.value)
    }

    @Test
    fun `ending a run keeps the result it reached`() {
        val run = AutoSyncSyncedSubtitle.start("https://subs/b.srt")
        AutoSyncSyncedSubtitle.mark("https://subs/b.srt", AutoSyncState.NOT_NEEDED)

        AutoSyncSyncedSubtitle.end(run)

        val status = AutoSyncSyncedSubtitle.status.value
        assertEquals("https://subs/b.srt", status?.url)
        assertEquals(AutoSyncState.NOT_NEEDED, status?.state)
    }

    @Test
    fun `a stale run cannot fail the subtitle that replaced it`() {
        val stale = AutoSyncSyncedSubtitle.start("https://subs/c.srt")
        val current = AutoSyncSyncedSubtitle.start("https://subs/d.srt")

        AutoSyncSyncedSubtitle.fail(stale)
        assertSame(current, AutoSyncSyncedSubtitle.status.value)

        AutoSyncSyncedSubtitle.fail(current)
        val status = AutoSyncSyncedSubtitle.status.value
        assertEquals("https://subs/d.srt", status?.url)
        assertEquals(AutoSyncState.FAILED, status?.state)
    }

    @Test
    fun `a cleared run stays cleared`() {
        val run = AutoSyncSyncedSubtitle.start("https://subs/e.srt")
        AutoSyncSyncedSubtitle.clear()

        AutoSyncSyncedSubtitle.fail(run)

        assertNull(AutoSyncSyncedSubtitle.status.value)
    }

    @Test
    fun `an in-progress indicator that nothing resolves clears itself`() = runTest {
        AutoSyncSyncedSubtitle.inProgressTimeoutMs = 30L
        AutoSyncSyncedSubtitle.start("https://subs/f.srt")
        assertEquals(AutoSyncState.IN_PROGRESS, AutoSyncSyncedSubtitle.status.value?.state)

        withContext(Dispatchers.Default) { delay(300L) }

        assertNull(AutoSyncSyncedSubtitle.status.value)
    }

    @Test
    fun `the safety timeout leaves a resolved status and a newer run alone`() = runTest {
        AutoSyncSyncedSubtitle.inProgressTimeoutMs = 30L
        AutoSyncSyncedSubtitle.start("https://subs/g.srt")
        AutoSyncSyncedSubtitle.mark("https://subs/g.srt", AutoSyncState.SYNCED)

        withContext(Dispatchers.Default) { delay(300L) }
        assertEquals(AutoSyncState.SYNCED, AutoSyncSyncedSubtitle.status.value?.state)

        val stale = AutoSyncSyncedSubtitle.start("https://subs/h.srt")
        AutoSyncSyncedSubtitle.inProgressTimeoutMs = 60_000L
        val current = AutoSyncSyncedSubtitle.start("https://subs/i.srt")
        AutoSyncSyncedSubtitle.end(stale)

        withContext(Dispatchers.Default) { delay(300L) }
        assertSame(current, AutoSyncSyncedSubtitle.status.value)
    }
}
