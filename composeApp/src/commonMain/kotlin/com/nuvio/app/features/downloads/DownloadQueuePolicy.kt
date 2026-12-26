package com.nuvio.app.features.downloads

import kotlin.concurrent.Volatile

/** Downloads never start with less than this much free space on the device. */
internal const val MIN_FREE_SPACE_BYTES = 500L * 1024L * 1024L

/**
 * Whether [stats] leaves room to start a download. Unknown stats (total == 0,
 * e.g. the platform could not read the volume) allow the start rather than
 * blocking every download on a failed stat.
 */
internal fun hasEnoughFreeSpace(stats: DeviceStorageStats): Boolean =
    stats.totalBytes == 0L || stats.freeBytes >= MIN_FREE_SPACE_BYTES

private const val FREE_SPACE_CACHE_TTL_MS = 15_000L

@Volatile
private var freeSpaceCache: Pair<Long, Boolean>? = null

/**
 * Cached free-space gate for queue starts. Reading the volume stats is a
 * single stat call, but queue advancement can run on the main thread, so the
 * result is reused for a few seconds instead of stat-ing on every pass.
 * Callers off the main thread may pass [forceRefresh] for a fresh reading.
 */
internal fun hasEnoughFreeSpaceForDownload(forceRefresh: Boolean = false): Boolean {
    val nowMs = DownloadsClock.nowEpochMs()
    val cached = freeSpaceCache
    if (!forceRefresh && cached != null && nowMs - cached.first in 0L until FREE_SPACE_CACHE_TTL_MS) {
        return cached.second
    }
    val allowed = hasEnoughFreeSpace(DownloadsStoragePlatform.getDeviceStorageStats())
    freeSpaceCache = nowMs to allowed
    return allowed
}

/** Decides which downloads may run, given the user's concurrency limits and network policy. */
internal data class DownloadQueuePolicy(
    val maxDownloads: Int,
    val maxEpisodesPerShow: Int,
    val maxShows: Int,
    val isNetworkAllowed: Boolean,
    val hasEnoughFreeSpace: Boolean = true,
) {
    /** Whether a download for [showKey] can start next to [downloading] without exceeding the limits. */
    fun canStart(showKey: String?, downloading: List<DownloadItem>): Boolean {
        if (!isNetworkAllowed) return false
        if (!hasEnoughFreeSpace) return false
        if (downloading.size >= maxDownloads) return false
        if (showKey == null) return true
        val activeShows = downloading.mapNotNullTo(mutableSetOf()) { it.showKey }
        if (showKey !in activeShows && activeShows.size >= maxShows) return false
        return downloading.count { it.showKey == showKey } < maxEpisodesPerShow
    }

    /** The oldest queued download that may start now, or null when none can. */
    fun nextToStart(items: List<DownloadItem>): DownloadItem? {
        val downloading = items.filter { it.status == DownloadStatus.Downloading }
        return items
            .filter { it.status == DownloadStatus.Queued }
            .sortedWith(compareByDescending<DownloadItem> { it.isRecording }.then(queueOrder))
            .firstOrNull { canStart(it.showKey, downloading) }
    }

    companion object {
        private val queueOrder = compareBy<DownloadItem> { it.createdAtEpochMs }
            .thenBy { it.seasonNumber ?: 0 }
            .thenBy { it.episodeNumber ?: 0 }
            .thenBy { it.id }

        fun current(): DownloadQueuePolicy {
            DownloadsSettingsRepository.ensureLoaded()
            val limits = DownloadsSettingsRepository.concurrencyLimits.value
            return DownloadQueuePolicy(
                maxDownloads = limits.getValue(DownloadConcurrencyLimit.TotalDownloads),
                maxEpisodesPerShow = limits.getValue(DownloadConcurrencyLimit.EpisodesPerShow),
                maxShows = limits.getValue(DownloadConcurrencyLimit.ConcurrentShows),
                isNetworkAllowed = isDownloadNetworkAllowed(),
                hasEnoughFreeSpace = hasEnoughFreeSpaceForDownload(),
            )
        }
    }
}

/** False when the user only allows downloads on Wi-Fi and the device is on mobile data. */
internal fun isDownloadNetworkAllowed(): Boolean {
    DownloadsSettingsRepository.ensureLoaded()
    return DownloadsSettingsRepository.allowMobileDataDownloads.value || DownloadNetworkGuard.transportState.value
}

/** The show an episode download counts against for per-show limits; null for movies. */
internal val DownloadItem.showKey: String?
    get() = parentMetaId.takeIf { isEpisode && !isClip && !isRecording && it.isNotBlank() }
