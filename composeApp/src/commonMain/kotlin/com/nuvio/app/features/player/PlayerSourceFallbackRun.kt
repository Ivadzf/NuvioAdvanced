package com.nuvio.app.features.player

import com.nuvio.app.features.streams.StreamItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The sources auto source selection tried before the one that plays, and how many further ones. */
internal data class PlayerSourceFallbackTried(val keys: Set<String>, val attempts: Int) {
    companion object {
        /** A source auto selection picked first, with nothing tried before it. */
        val None = PlayerSourceFallbackTried(keys = emptySet(), attempts = 0)
    }
}

/** What resolving one auto-selected source gave. */
internal sealed interface PlayerSourceResolveAttempt<out T, out F> {
    /** The source is ready to play. */
    data class Resolved<T>(val value: T) : PlayerSourceResolveAttempt<T, Nothing>

    /** The source cannot be played, in a way the next source may get past. */
    data class Failed<F>(val failure: F) : PlayerSourceResolveAttempt<Nothing, F>
}

internal data class PlayerSourceFallbackRun<T, F>(
    /** What the source that resolved gave, or null when none did. */
    val resolved: T?,
    /** The failure of the last source tried, to show when none resolved. */
    val failure: F?,
    /** The sources tried, the one that resolved included. */
    val tried: PlayerSourceFallbackTried,
)

/** How long a candidate may take before the next one also starts, when resolving in parallel. */
internal const val PARALLEL_SOURCE_RESOLVE_DELAY_MS = 4_000L

/**
 * Resolves [first] and, while a source cannot be played, the one [nextCandidate] picks next, up to
 * [maxSources] further ones. With [maxSources] at 0 only [first] is tried.
 *
 * Sequential by default. With [parallel] on (opt-in: on debrid, every candidate started may add
 * its file to the user's account), the next candidate also starts once the ones already running
 * have had [parallelDelayMs] without resolving; the first one that resolves wins and the rest are
 * cancelled. Candidates are picked in the same order the sequential run would pick them.
 */
internal suspend fun <T : Any, F : Any> resolveWithSourceFallback(
    first: StreamItem,
    maxSources: Int,
    parallel: Boolean = false,
    parallelDelayMs: Long = PARALLEL_SOURCE_RESOLVE_DELAY_MS,
    resolve: suspend (StreamItem) -> PlayerSourceResolveAttempt<T, F>,
    nextCandidate: (failed: StreamItem, triedKeys: Set<String>) -> StreamItem?,
): PlayerSourceFallbackRun<T, F> {
    if (!parallel || maxSources <= 0) {
        val triedKeys = mutableSetOf<String>()
        var attempts = 0
        var candidate = first
        while (true) {
            val attempt = resolve(candidate)
            candidate.playerSourceIdentityKey()?.let(triedKeys::add)
            val failure = when (attempt) {
                is PlayerSourceResolveAttempt.Resolved -> {
                    return PlayerSourceFallbackRun(attempt.value, null, PlayerSourceFallbackTried(triedKeys, attempts))
                }
                is PlayerSourceResolveAttempt.Failed -> attempt.failure
            }
            val next = if (attempts < maxSources) nextCandidate(candidate, triedKeys) else null
            if (next == null) return PlayerSourceFallbackRun(null, failure, PlayerSourceFallbackTried(triedKeys, attempts))
            attempts++
            candidate = next
        }
    }
    return resolveWithSourceFallbackParallel(first, maxSources, parallelDelayMs, resolve, nextCandidate)
}

private suspend fun <T : Any, F : Any> resolveWithSourceFallbackParallel(
    first: StreamItem,
    maxSources: Int,
    parallelDelayMs: Long,
    resolve: suspend (StreamItem) -> PlayerSourceResolveAttempt<T, F>,
    nextCandidate: (failed: StreamItem, triedKeys: Set<String>) -> StreamItem?,
): PlayerSourceFallbackRun<T, F> = coroutineScope {
    // The candidate chain is picked up front in sequential order: each next candidate is the one
    // auto selection would pick after the previous one failed, with the ones before it tried.
    val candidates = mutableListOf(first)
    val chainKeys = mutableSetOf<String>()
    while (candidates.size <= maxSources) {
        val last = candidates.last()
        last.playerSourceIdentityKey()?.let(chainKeys::add)
        val next = nextCandidate(last, chainKeys) ?: break
        candidates += next
    }

    val triedKeys = mutableSetOf<String>()
    val jobs = mutableListOf<Job>()
    val results = Channel<Pair<Int, Result<PlayerSourceResolveAttempt<T, F>>>>(Channel.UNLIMITED)
    var launched = 0
    var inFlight = 0
    var lastFailure: Pair<Int, F>? = null

    fun launchNext() {
        val index = launched
        val candidate = candidates[index]
        launched++
        inFlight++
        candidate.playerSourceIdentityKey()?.let(triedKeys::add)
        jobs += launch {
            try {
                results.trySend(index to Result.success(resolve(candidate)))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                // A resolve that throws instead of failing: surface it like the sequential run.
                results.trySend(index to Result.failure(error))
            }
        }
    }

    try {
        launchNext()
        while (true) {
            val canLaunchMore = launched < candidates.size
            val received = if (canLaunchMore && inFlight > 0) {
                withTimeoutOrNull(parallelDelayMs.coerceAtLeast(0L)) { results.receive() }
            } else {
                results.receive()
            }
            if (received == null) {
                // The running candidates had their head start and none resolved: start the next.
                launchNext()
                continue
            }
            inFlight--
            val (index, outcome) = received
            val attempt = outcome.getOrThrow()
            when (attempt) {
                is PlayerSourceResolveAttempt.Resolved -> {
                    return@coroutineScope PlayerSourceFallbackRun(
                        attempt.value,
                        null,
                        PlayerSourceFallbackTried(triedKeys, launched - 1),
                    )
                }
                is PlayerSourceResolveAttempt.Failed -> {
                    if (lastFailure == null || index > lastFailure.first) {
                        lastFailure = index to attempt.failure
                    }
                    when {
                        // Everything running failed: move on at once, like the sequential run.
                        inFlight == 0 && launched < candidates.size -> launchNext()
                        inFlight == 0 -> return@coroutineScope PlayerSourceFallbackRun(
                            null,
                            lastFailure!!.second,
                            PlayerSourceFallbackTried(triedKeys, launched - 1),
                        )
                    }
                }
            }
        }
        @Suppress("UNREACHABLE_CODE")
        error("unreachable")
    } finally {
        jobs.forEach { it.cancel() }
    }
}

/**
 * Starts the fallback session over for a new episode: tried sources and the
 * attempt count belong to the episode they were tried for. [autoSelection]
 * holds what auto source selection already tried while resolving this one,
 * and marks the source for the startup-timeout path.
 */
internal fun PlayerScreenRuntime.restartSourceFallback(
    sourceUrl: String,
    autoSelection: PlayerSourceFallbackTried?,
) {
    sourceFallbackJob?.cancel()
    sourceFallbackKeptExternalAudioForUrl = null
    autoSelectedSourceUrl = sourceUrl.takeIf { autoSelection != null && it.isNotBlank() }
    sourceFallbackAttempts = autoSelection?.attempts ?: 0
    sourceFallbackTriedKeys.clear()
    autoSelection?.let { tried -> sourceFallbackTriedKeys += tried.keys }
}
