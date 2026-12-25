package com.nuvio.app.features.player

import com.nuvio.app.features.p2p.P2pStreamingState

/**
 * Download rate from a cumulative network byte counter (ExoPlayer's
 * TransferListener counts only bytes that really came over the network).
 *
 * Honest by construction: the first sample only sets the baseline, a long
 * gap between polls (controls hidden, so nobody sampled) re-baselines
 * instead of averaging old traffic into "now", and once no new byte has
 * arrived for [StaleAfterMs] the rate is gone (null) instead of freezing
 * on the last number or showing a made-up 0.
 */
internal class ByteRateSampler {
    private var lastBytes = -1L
    private var lastAtMs = 0L
    private var lastTrafficAtMs = 0L
    private var rate: Long? = null

    fun sample(totalBytes: Long, nowMs: Long): Long? {
        if (lastBytes < 0L || totalBytes < lastBytes || nowMs - lastAtMs > StaleAfterMs) {
            lastBytes = totalBytes
            lastAtMs = nowMs
            lastTrafficAtMs = nowMs
            rate = null
            return null
        }
        val elapsedMs = nowMs - lastAtMs
        if (elapsedMs < MinSampleMs) return rate
        val deltaBytes = totalBytes - lastBytes
        if (deltaBytes > 0L) lastTrafficAtMs = nowMs
        val instant = deltaBytes * 1000L / elapsedMs
        rate = rate?.let { previous -> (previous * 0.4 + instant * 0.6).toLong() } ?: instant
        lastBytes = totalBytes
        lastAtMs = nowMs
        if (nowMs - lastTrafficAtMs >= StaleAfterMs) {
            rate = null
            return null
        }
        return rate?.takeIf { it > 0L }
    }

    private companion object {
        const val MinSampleMs = 500L
        const val StaleAfterMs = 4_000L
    }
}

internal fun formatNetworkSpeed(
    bytesPerSecond: Long,
    decimalSeparator: Char = '.',
): String {
    val value = bytesPerSecond.coerceAtLeast(0L)
    return when {
        value >= 1_000_000L -> {
            val tenths = (value + 50_000L) / 100_000L
            "${tenths / 10}$decimalSeparator${tenths % 10} MB/s"
        }
        value >= 1_000L -> "${(value + 500L) / 1_000L} KB/s"
        else -> "$value B/s"
    }
}

/** Live numbers shown next to the transport badge while the controls are up. */
internal data class PlayerExpandedInfoSnapshot(
    val downloadBytesPerSecond: Long? = null,
    val uploadBytesPerSecond: Long? = null,
    val connectedPeers: Int? = null,
    val connectedSeeds: Int? = null,
)

/**
 * Picks the measured numbers for the expanded-controls row.
 *
 * P2P numbers come from the torrent engine itself (real connected
 * peers/seeds and payload rate), never from the loopback HTTP rate the
 * player sees, and the "hide torrent stats" setting hides all of them.
 * Other sources use the engine's measured download rate (ExoPlayer byte
 * counter, libmpv `cache-speed`); no measurement or no traffic means no
 * speed at all. While casting, the download happens on the TV, so no
 * local number is shown as if it were the content's.
 */
internal fun playerExpandedInfoSnapshot(
    isP2p: Boolean,
    p2pState: P2pStreamingState,
    engineDownloadBytesPerSecond: Long?,
    hideTorrentStats: Boolean,
    isCasting: Boolean,
): PlayerExpandedInfoSnapshot {
    if (isCasting) return PlayerExpandedInfoSnapshot()
    if (isP2p) {
        if (hideTorrentStats) return PlayerExpandedInfoSnapshot()
        val (download, upload, peers, seeds) = when (p2pState) {
            is P2pStreamingState.Connecting -> listOf(
                p2pState.downloadSpeed,
                p2pState.uploadSpeed,
                p2pState.peers.toLong(),
                p2pState.seeds.toLong(),
            )
            is P2pStreamingState.Streaming -> listOf(
                p2pState.downloadSpeed,
                p2pState.uploadSpeed,
                p2pState.peers.toLong(),
                p2pState.seeds.toLong(),
            )
            P2pStreamingState.Idle,
            is P2pStreamingState.Error -> return PlayerExpandedInfoSnapshot()
        }
        return PlayerExpandedInfoSnapshot(
            downloadBytesPerSecond = download.takeIf { it > 0L },
            uploadBytesPerSecond = upload.takeIf { it > 0L },
            connectedPeers = peers.toInt(),
            connectedSeeds = seeds.toInt(),
        )
    }
    return PlayerExpandedInfoSnapshot(
        downloadBytesPerSecond = engineDownloadBytesPerSecond?.takeIf { it > 0L },
    )
}
