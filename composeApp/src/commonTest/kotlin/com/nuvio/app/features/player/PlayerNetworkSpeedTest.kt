package com.nuvio.app.features.player

import com.nuvio.app.features.p2p.P2pStreamingState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlayerNetworkSpeedTest {

    @Test
    fun samplerNeedsBaselineThenMeasures() {
        val sampler = ByteRateSampler()
        assertNull(sampler.sample(totalBytes = 1_000_000L, nowMs = 0L))
        assertEquals(344_000L, sampler.sample(totalBytes = 1_344_000L, nowMs = 1_000L))
    }

    @Test
    fun samplerDropsRateWhenTrafficStops() {
        val sampler = ByteRateSampler()
        sampler.sample(totalBytes = 0L, nowMs = 0L)
        assertEquals(500_000L, sampler.sample(totalBytes = 500_000L, nowMs = 1_000L))
        // No new byte: the smoothed rate decays, then disappears instead
        // of freezing on the last number.
        sampler.sample(totalBytes = 500_000L, nowMs = 2_000L)
        sampler.sample(totalBytes = 500_000L, nowMs = 3_000L)
        sampler.sample(totalBytes = 500_000L, nowMs = 4_000L)
        assertNull(sampler.sample(totalBytes = 500_000L, nowMs = 5_000L))
    }

    @Test
    fun samplerRebaselinesAfterLongGapAndCounterReset() {
        val sampler = ByteRateSampler()
        sampler.sample(totalBytes = 0L, nowMs = 0L)
        assertEquals(500_000L, sampler.sample(totalBytes = 500_000L, nowMs = 1_000L))
        // Controls were hidden for a while: old traffic must not average
        // into the reopened row.
        assertNull(sampler.sample(totalBytes = 9_500_000L, nowMs = 20_000L))
        assertEquals(250_000L, sampler.sample(totalBytes = 9_750_000L, nowMs = 21_000L))
        // New source, counter restarted.
        assertNull(sampler.sample(totalBytes = 10L, nowMs = 22_000L))
    }

    @Test
    fun formatUsesLocalizedDecimalSeparator() {
        assertEquals("344 KB/s", formatNetworkSpeed(344_000L))
        assertEquals("1.5 MB/s", formatNetworkSpeed(1_500_000L))
        assertEquals("1,5 MB/s", formatNetworkSpeed(1_500_000L, ','))
        assertEquals("512 B/s", formatNetworkSpeed(512L))
    }

    @Test
    fun p2pNumbersComeFromEngineNotLoopbackRate() {
        val snapshot = playerExpandedInfoSnapshot(
            isP2p = true,
            p2pState = P2pStreamingState.Streaming(
                localUrl = "http://127.0.0.1:1234/stream",
                downloadSpeed = 2_000_000L,
                uploadSpeed = 100_000L,
                peers = 12,
                seeds = 5,
                bufferProgress = 0.5f,
                totalProgress = 0.25f,
            ),
            engineDownloadBytesPerSecond = 9_999_999L,
            hideTorrentStats = false,
            isCasting = false,
        )
        assertEquals(2_000_000L, snapshot.downloadBytesPerSecond)
        assertEquals(100_000L, snapshot.uploadBytesPerSecond)
        assertEquals(12, snapshot.connectedPeers)
        assertEquals(5, snapshot.connectedSeeds)
    }

    @Test
    fun hiddenTorrentStatsAndCastingShowNoNumbers() {
        val streaming = P2pStreamingState.Streaming(
            localUrl = "http://127.0.0.1:1234/stream",
            downloadSpeed = 2_000_000L,
            uploadSpeed = 100_000L,
            peers = 12,
            seeds = 5,
            bufferProgress = 0.5f,
            totalProgress = 0.25f,
        )
        assertEquals(
            PlayerExpandedInfoSnapshot(),
            playerExpandedInfoSnapshot(
                isP2p = true,
                p2pState = streaming,
                engineDownloadBytesPerSecond = null,
                hideTorrentStats = true,
                isCasting = false,
            ),
        )
        assertEquals(
            PlayerExpandedInfoSnapshot(),
            playerExpandedInfoSnapshot(
                isP2p = false,
                p2pState = P2pStreamingState.Idle,
                engineDownloadBytesPerSecond = 2_000_000L,
                hideTorrentStats = false,
                isCasting = true,
            ),
        )
    }

    @Test
    fun noTrafficMeansNoSpeed() {
        assertNull(
            playerExpandedInfoSnapshot(
                isP2p = false,
                p2pState = P2pStreamingState.Idle,
                engineDownloadBytesPerSecond = 0L,
                hideTorrentStats = false,
                isCasting = false,
            ).downloadBytesPerSecond,
        )
        assertNull(
            playerExpandedInfoSnapshot(
                isP2p = false,
                p2pState = P2pStreamingState.Idle,
                engineDownloadBytesPerSecond = null,
                hideTorrentStats = false,
                isCasting = false,
            ).downloadBytesPerSecond,
        )
    }
}
