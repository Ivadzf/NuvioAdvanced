package com.nuvio.app.features.player

/**
 * Periodic open-file-descriptor count while libmpv plays (#2730). Upstream traced that leak to
 * libplacebo's OpenGL sync objects (one fd per frame on Adreno, fixed in mpv-android-lib 0.2.1;
 * this app ships 0.2.2), so this is evidence, not a fix: a flat count over a long session closes
 * the issue on the device, a count growing by roughly the frame rate reopens it. Counts only —
 * no paths, URLs or titles ever reach the log.
 */
internal const val MPV_FD_WATCH_INTERVAL_MS = 60_000L

/** Growth since the baseline that is worth a warning instead of an info line. */
internal const val MPV_FD_WATCH_ALARM_DELTA = 512

internal fun mpvFdWatchIsAlarming(fdCount: Int, baselineFdCount: Int): Boolean =
    fdCount - baselineFdCount >= MPV_FD_WATCH_ALARM_DELTA

internal fun mpvFdWatchLine(fdCount: Int, baselineFdCount: Int, elapsedMs: Long): String =
    "fdCount=$fdCount baseline=$baselineFdCount delta=${fdCount - baselineFdCount} " +
        "elapsedMin=${elapsedMs / 60_000L}"
