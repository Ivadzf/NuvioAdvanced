package com.nuvio.app.features.player

import com.nuvio.app.features.streams.StreamItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlayerSourceFallbackRunTest {
    private val sources = (1..4).map { index ->
        StreamItem(name = "Source $index", url = "https://example.com/source-$index.mkv", addonName = "Test", addonId = "test")
    }
    private val expired = PlayerSourceResolveAttempt.Failed("expired")

    @Test
    fun aSourceThatResolvesPlaysWithoutAFallback() = runBlocking {
        val run = run(outcomes = mapOf(sources[0] to resolved(sources[0])))

        assertEquals("Source 1", run.resolved)
        assertEquals(0, run.tried.attempts)
        assertEquals(setOfNotNull(sources[0].playerSourceIdentityKey()), run.tried.keys)
    }

    @Test
    fun anExpiredDebridResultFallsBackToTheNextSource() = runBlocking {
        val run = run(outcomes = mapOf(sources[0] to expired, sources[1] to resolved(sources[1])))

        assertEquals("Source 2", run.resolved)
        assertNull(run.failure)
        // The source that plays counts, the way the player counts the ones it falls back to.
        assertEquals(1, run.tried.attempts)
        assertEquals(sources.take(2).mapNotNull { it.playerSourceIdentityKey() }.toSet(), run.tried.keys)
    }

    @Test
    fun theConfiguredNumberOfFurtherSourcesIsTheLimit() = runBlocking {
        val run = run(outcomes = sources.associateWith { expired }, maxSources = 2)

        assertNull(run.resolved)
        assertEquals("expired", run.failure)
        assertEquals(2, run.tried.attempts)
    }

    @Test
    fun withTheFallbackOffOnlyTheFirstSourceIsTried() = runBlocking {
        val run = run(outcomes = mapOf(sources[0] to PlayerSourceResolveAttempt.Failed("not cached")), maxSources = 0)

        assertNull(run.resolved)
        assertEquals("not cached", run.failure)
        assertEquals(0, run.tried.attempts)
    }

    @Test
    fun inParallelTheNextSourceStartsAfterTheDelayAndTheFirstResolvedWins() = runBlocking {
        var firstCancelled = false
        val run = resolveWithSourceFallback(
            first = sources[0],
            maxSources = 3,
            parallel = true,
            parallelDelayMs = 50L,
            resolve = { stream ->
                if (stream == sources[0]) {
                    try {
                        delay(5_000L)
                    } catch (error: CancellationException) {
                        firstCancelled = true
                        throw error
                    }
                    resolved(stream)
                } else {
                    resolved(stream)
                }
            },
            nextCandidate = { _, triedKeys ->
                sources.firstOrNull { it.playerSourceIdentityKey() !in triedKeys }
            },
        )

        assertEquals("Source 2", run.resolved)
        assertEquals(1, run.tried.attempts)
        assertEquals(sources.take(2).mapNotNull { it.playerSourceIdentityKey() }.toSet(), run.tried.keys)
        assertTrue(firstCancelled)
    }

    @Test
    fun inParallelAFastFirstSourceNeverStartsTheNext() = runBlocking {
        val started = mutableListOf<String>()
        val run = resolveWithSourceFallback(
            first = sources[0],
            maxSources = 3,
            parallel = true,
            parallelDelayMs = 50L,
            resolve = { stream ->
                started += stream.name.orEmpty()
                resolved(stream)
            },
            nextCandidate = { _, triedKeys ->
                sources.firstOrNull { it.playerSourceIdentityKey() !in triedKeys }
            },
        )

        assertEquals("Source 1", run.resolved)
        assertEquals(listOf("Source 1"), started)
        assertEquals(0, run.tried.attempts)
    }

    @Test
    fun inParallelAllFailingShowsTheLastSourcesFailure() = runBlocking {
        val run = resolveWithSourceFallback<String, String>(
            first = sources[0],
            maxSources = 2,
            parallel = true,
            parallelDelayMs = 10L,
            resolve = { stream ->
                delay(if (stream == sources[0]) 100L else 0L)
                PlayerSourceResolveAttempt.Failed("failed ${stream.name}")
            },
            nextCandidate = { _, triedKeys ->
                sources.firstOrNull { it.playerSourceIdentityKey() !in triedKeys }
            },
        )

        assertNull(run.resolved)
        assertEquals("failed Source 3", run.failure)
        assertEquals(2, run.tried.attempts)
    }

    private fun resolved(stream: StreamItem) = PlayerSourceResolveAttempt.Resolved(stream.name.orEmpty())

    /** Picks the first untried source, like the auto selection in first-stream mode. */
    private suspend fun run(
        outcomes: Map<StreamItem, PlayerSourceResolveAttempt<String, String>>,
        maxSources: Int = 3,
    ): PlayerSourceFallbackRun<String, String> = resolveWithSourceFallback(
        first = sources[0],
        maxSources = maxSources,
        resolve = { stream -> outcomes[stream] ?: error("${stream.name} was not expected to be tried") },
        nextCandidate = { _, triedKeys -> sources.firstOrNull { it.playerSourceIdentityKey() !in triedKeys } },
    )
}
