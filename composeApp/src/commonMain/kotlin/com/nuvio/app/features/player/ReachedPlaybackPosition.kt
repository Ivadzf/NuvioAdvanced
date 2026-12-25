package com.nuvio.app.features.player

import com.nuvio.app.features.tracking.TRACKING_COMPLETION_BAR_PERCENT
import kotlin.math.abs

/** A seek this close to the end can finish before a position is read there. */
private const val SEEK_TO_END_MS = 5_000L

/** How close to the duration an engine can report the end of the file. */
private const val NEAR_END_MS = 500L

/**
 * Whether the position is where a viewing ends. An unknown duration is left to the normal path.
 */
internal fun hasReachedPlaybackEnd(positionMs: Long, durationMs: Long): Boolean =
    durationMs <= 0L || positionMs * 100.0 / durationMs >= TRACKING_COMPLETION_BAR_PERCENT

/**
 * Tells the real end of a playback from the one an engine reports when the stream dies.
 *
 * An expired link or a server that stops answering ends the file mid-way. After a seek the engines
 * report its target before anything shows there, and when that seek finds no data, mpv with
 * `keep-open` even moves to the end of the file. What counts is where playback really got to.
 */
internal class ReachedPlaybackPosition {
    private var reachedMs = 0L
    private var seekTargetMs: Long? = null
    private var hasRendered = false

    /** What to keep while a seek is on its way: never ahead of what played. */
    private val beforeArrivalMs: Long
        get() = seekTargetMs?.let { minOf(it, reachedMs) } ?: reachedMs

    fun onLoad(startMs: Long) {
        reachedMs = startMs
        seekTargetMs = null
        hasRendered = false
    }

    /**
     * The same item loads again on another source or engine (dead-source fallback, manual source
     * or engine switch, server track restart), starting at [startMs]. The start is where playback
     * continues, not proof anything showed there: what had really been reached carries over, so a
     * reload that dies before its first frame ends early at the old position, not at a seek target
     * the dead source never showed.
     */
    fun onReload(startMs: Long) {
        seekTargetMs = startMs.takeIf { it != reachedMs }
        hasRendered = false
    }

    fun onSeek(targetMs: Long) {
        // Even before the first frame a seek is only a target: moving the reached position to it
        // would let a stream that never rendered finish the item at the target.
        seekTargetMs = targetMs
    }

    /** [snapshot] with an end that came early marked as such, at the position playback got to. */
    fun resolve(snapshot: PlayerPlaybackSnapshot): PlayerPlaybackSnapshot {
        val durationMs = snapshot.durationMs
        if (!snapshot.isEnded && !snapshot.isOnItsWay) {
            onReached(snapshot.positionMs)
            return snapshot
        }
        if (!snapshot.isEnded && snapshot.positionMs < durationMs - NEAR_END_MS) return snapshot
        val positionMs = atEnd(snapshot.positionMs, durationMs)
        val endedEarly = snapshot.isEnded && !(hasRendered && hasReachedPlaybackEnd(positionMs, durationMs))
        return snapshot.copy(
            // An early end never sits past what was reached, whatever the engine reported:
            // a load that never rendered at a resume past the bar, or a seek made before the
            // first frame, must not flush the duration as progress.
            positionMs = if (endedEarly) minOf(positionMs, beforeArrivalMs) else positionMs,
            isEnded = snapshot.isEnded && !endedEarly,
            endedEarly = endedEarly,
        )
    }

    /** A resolved [snapshot] at the position to save or to report as watched: a seek target only once it shows. */
    fun reached(snapshot: PlayerPlaybackSnapshot): PlayerPlaybackSnapshot =
        if (snapshot.isOnItsWay) snapshot.copy(positionMs = beforeArrivalMs) else snapshot

    private val PlayerPlaybackSnapshot.isOnItsWay: Boolean
        get() = isLoading || isOpening

    private fun onReached(positionMs: Long) {
        // A position read just before the seek runs is still the old one: it does not reach the target.
        seekTargetMs = seekTargetMs?.takeIf { abs(positionMs - it) > abs(positionMs - reachedMs) }
        reachedMs = positionMs
        hasRendered = true
    }

    private fun atEnd(reportedMs: Long, durationMs: Long): Long {
        val endMs = seekTargetMs?.takeIf { it >= durationMs - SEEK_TO_END_MS } ?: beforeArrivalMs
        val endedEarly = hasReachedPlaybackEnd(reportedMs, durationMs) && !hasReachedPlaybackEnd(endMs, durationMs)
        return if (endedEarly) endMs else reportedMs
    }
}
