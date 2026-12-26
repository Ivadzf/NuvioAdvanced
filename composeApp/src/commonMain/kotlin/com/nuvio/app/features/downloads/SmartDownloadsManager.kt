package com.nuvio.app.features.downloads

import com.nuvio.app.features.details.findEmbeddedStreams
import com.nuvio.app.features.streams.StreamSourceLoader
import com.nuvio.app.features.streams.StreamAutoPlaySource
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.features.player.MiniPlayerController
import com.nuvio.app.features.player.PlayerStreamsRepository
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.debrid.DirectDebridPlayableResult
import com.nuvio.app.features.debrid.DirectDebridPlaybackResolver
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.player.skip.NextEpisodeInfo
import com.nuvio.app.features.player.skip.PlayerNextEpisodeRules
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.streams.BingeGroupCacheRepository
import com.nuvio.app.features.streams.SmartLanguageReader
import com.nuvio.app.features.streams.SmartStreamInfo
import com.nuvio.app.features.streams.SmartStreamQuality
import com.nuvio.app.features.streams.SmartStreamRanking
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamQualityProbe
import com.nuvio.app.features.streams.SmartStreamSettingsRepository
import com.nuvio.app.features.streams.StreamSourcePrefillSelector
import com.nuvio.app.features.streams.StreamVisibility
import com.nuvio.app.features.streams.runCatchingUnlessCancelled
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.smart_downloads_failed_episode_toast
import nuvio.composeapp.generated.resources.smart_downloads_failed_toast
import nuvio.composeapp.generated.resources.smart_downloads_queued_multiple_toast
import nuvio.composeapp.generated.resources.smart_downloads_queued_toast
import nuvio.composeapp.generated.resources.smart_downloads_storage_full_toast
import org.jetbrains.compose.resources.getString

internal const val SMART_DOWNLOAD_WATCHED_THRESHOLD = 0.90f
internal const val SMART_DOWNLOAD_RETRY_COOLDOWN_MS = 60_000L
private const val SMART_DOWNLOAD_SOURCE_TIMEOUT_MS = 30_000L
private const val SMART_DOWNLOAD_MIN_VALID_DURATION_MS = 30_000L
private const val SMART_DOWNLOAD_EXIT_FLUSH_GRACE_MS = 1_500L
internal const val MAX_SMART_DOWNLOAD_CANDIDATES = 4
private const val MAX_PENDING_SHOW_REQUESTS = 20
private const val MAX_CONCURRENT_SMART_RESOLUTIONS = 2
private const val SMART_DOWNLOAD_STORAGE_TOAST_COOLDOWN_MS = 60_000L

internal enum class SmartNextAttemptOutcome {
    QUEUED,
    ALREADY_DOWNLOADED,
    NO_NEXT_EPISODE,
    TRANSIENT_FAILURE,
    DEFERRED_OFFLINE,
}

internal class SmartNextAttemptTracker(
    private val retryCooldownMs: Long = SMART_DOWNLOAD_RETRY_COOLDOWN_MS,
) {
    private val terminalKeys = mutableSetOf<String>()
    private val inFlightKeys = mutableSetOf<String>()
    private val lastFailedAtMs = mutableMapOf<String, Long>()

    fun tryStart(
        triggerKey: String,
        nowMs: Long,
        bypassCooldown: Boolean = false,
    ): Boolean {
        if (triggerKey in terminalKeys || triggerKey in inFlightKeys) return false
        if (!bypassCooldown) {
            val lastFailed = lastFailedAtMs[triggerKey]
            if (lastFailed != null && (nowMs - lastFailed) in 0L until retryCooldownMs) {
                return false
            }
        }
        inFlightKeys.add(triggerKey)
        return true
    }

    fun finish(
        triggerKey: String,
        outcome: SmartNextAttemptOutcome,
        nowMs: Long,
    ) {
        inFlightKeys.remove(triggerKey)
        when (outcome) {
            SmartNextAttemptOutcome.QUEUED,
            SmartNextAttemptOutcome.ALREADY_DOWNLOADED,
            SmartNextAttemptOutcome.NO_NEXT_EPISODE,
            SmartNextAttemptOutcome.TRANSIENT_FAILURE,
            -> {
                terminalKeys.add(triggerKey)
                lastFailedAtMs.remove(triggerKey)
            }
            SmartNextAttemptOutcome.DEFERRED_OFFLINE -> {
                lastFailedAtMs.remove(triggerKey)
            }
        }
    }

    fun isQueued(triggerKey: String): Boolean = triggerKey in terminalKeys

    fun isInFlight(triggerKey: String): Boolean = triggerKey in inFlightKeys

    fun clear() {
        terminalKeys.clear()
        inFlightKeys.clear()
        lastFailedAtMs.clear()
    }
}

internal class SmartPendingDeletionTracker {
    private val pendingIds = mutableSetOf<String>()

    fun markWatched(downloadId: String) {
        pendingIds.add(downloadId)
    }

    fun unmarkWatched(downloadId: String) {
        pendingIds.remove(downloadId)
    }

    fun drainAll(autoDeleteEnabled: Boolean): List<String> {
        if (pendingIds.isEmpty()) return emptyList()
        val drained = pendingIds.toList()
        pendingIds.clear()
        return if (autoDeleteEnabled) drained else emptyList()
    }

    fun drainExcept(keepDownloadId: String?, autoDeleteEnabled: Boolean): List<String> {
        if (pendingIds.isEmpty()) return emptyList()
        val toDelete = pendingIds.filter { it != keepDownloadId }
        pendingIds.removeAll(toDelete.toSet())
        return if (autoDeleteEnabled) toDelete else emptyList()
    }

    fun isEmpty(): Boolean = pendingIds.isEmpty()

    fun size(): Int = pendingIds.size

    fun clear() {
        pendingIds.clear()
    }
}

object SmartDownloadsManager {
    private data class PendingNextEpisodeRequest(
        val showKey: String,
        val triggerKey: String,
        val completedDownload: DownloadItem?,
        val fallbackTitle: String,
        val fallbackPoster: String?,
        val fallbackBackground: String?,
        val fallbackLogo: String?,
        val bingeGroup: String?,
        val parentMetaId: String,
        val contentType: String,
        val currentSeason: Int,
        val currentEpisode: Int,
        val fallbackNextEpisode: NextEpisodeInfo?,
        val profileId: Int,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = SynchronizedObject()
    private val nextAttemptTracker = SmartNextAttemptTracker()
    private val pendingDeletions = SmartPendingDeletionTracker()
    private val pendingNextRequests = linkedMapOf<String, PendingNextEpisodeRequest>()
    private val resolutionSemaphore = Semaphore(MAX_CONCURRENT_SMART_RESOLUTIONS)
    private var workJob = SupervisorJob(scope.coroutineContext[Job])
    private var sessionGeneration = 0L
    private var transportObserverStarted = false
    private var scheduledExitFlushJob: Job? = null
    private var lastStorageToastAtMs = 0L

    val settings: StateFlow<SmartDownloadsSettings>
        get() {
            DownloadsSettingsRepository.ensureLoaded()
            return DownloadsSettingsRepository.smartDownloads
        }

    fun setAutoDeleteWatched(enabled: Boolean) {
        DownloadsSettingsRepository.setSmartAutoDeleteWatched(enabled)
    }

    fun setAutoDownloadNext(enabled: Boolean) {
        DownloadsSettingsRepository.setSmartAutoDownloadNext(enabled)
    }

    fun setAutoDownloadTriggerPercent(percent: Int) {
        DownloadsSettingsRepository.setSmartAutoDownloadTriggerPercent(percent)
    }

    fun setKeepNextCount(count: Int) {
        DownloadsSettingsRepository.setSmartKeepNextCount(count)
    }

    internal fun onAutoDeleteWatchedDisabled() {
        synchronized(lock) {
            scheduledExitFlushJob?.cancel()
            scheduledExitFlushJob = null
            pendingDeletions.clear()
        }
    }

    internal fun onAutoDownloadNextDisabled() {
        synchronized(lock) {
            pendingNextRequests.clear()
        }
    }

    fun clearLocalState() {
        val oldWorkJob = synchronized(lock) {
            sessionGeneration += 1L
            val previous = workJob
            workJob = SupervisorJob(scope.coroutineContext[Job])
            scheduledExitFlushJob?.cancel()
            scheduledExitFlushJob = null
            nextAttemptTracker.clear()
            pendingDeletions.clear()
            pendingNextRequests.clear()
            previous
        }
        oldWorkJob.cancel()
    }

    internal fun onPlayerEntered(
        sourceUrl: String,
        parentMetaId: String,
        season: Int?,
        episode: Int?,
        videoId: String,
    ) {
        val enteringDownloadId = if (season != null && episode != null) {
            findCompletedDownloadInMemory(
                items = DownloadsRepository.uiState.value.items,
                sourceUrl = sourceUrl,
                parentMetaId = parentMetaId,
                season = season,
                episode = episode,
                videoId = videoId,
            )?.id
        } else {
            null
        }
        val autoDeleteEnabled = DownloadsSettingsRepository.smartDownloads.value.autoDeleteWatched
        val drainedIds = synchronized(lock) {
            scheduledExitFlushJob?.cancel()
            scheduledExitFlushJob = null
            pendingDeletions.drainExcept(enteringDownloadId, autoDeleteEnabled)
        }
        val idsToDelete = onlyOptedInDownloads(drainedIds)
        if (idsToDelete.isNotEmpty()) {
            DownloadsRepository.cancelDownloads(idsToDelete)
        }
    }

    /** Drops pending deletions whose show is not (or no longer) opted in. */
    private fun onlyOptedInDownloads(ids: List<String>): List<String> {
        if (ids.isEmpty()) return ids
        val itemsById = DownloadsRepository.uiState.value.items.associateBy { it.id }
        return ids.filter { id ->
            val item = itemsById[id] ?: return@filter false
            SmartSeriesDownloads.isEnabled(item.parentMetaId)
        }
    }

    internal fun scheduleExitFlush() {
        synchronized(lock) {
            if (pendingDeletions.isEmpty()) return
            scheduledExitFlushJob?.cancel()
            scheduledExitFlushJob = scope.launch {
                delay(SMART_DOWNLOAD_EXIT_FLUSH_GRACE_MS)
                withContext(Dispatchers.Main.immediate) {
                    flushPendingWatchedDeletionsOnMain(cancelScheduledJob = false)
                }
            }
        }
    }

    fun flushPendingWatchedDeletions() {
        flushPendingWatchedDeletionsOnMain(cancelScheduledJob = true)
    }

    private fun flushPendingWatchedDeletionsOnMain(cancelScheduledJob: Boolean) {
        if (MiniPlayerController.isActive) return
        val autoDeleteEnabled = DownloadsSettingsRepository.smartDownloads.value.autoDeleteWatched
        val drainedIds = synchronized(lock) {
            if (cancelScheduledJob) {
                scheduledExitFlushJob?.cancel()
            }
            scheduledExitFlushJob = null
            pendingDeletions.drainAll(autoDeleteEnabled)
        }
        val idsToDelete = onlyOptedInDownloads(drainedIds)
        if (idsToDelete.isNotEmpty()) {
            DownloadsRepository.cancelDownloads(idsToDelete)
        }
    }

    private fun ensureTransportObserverStarted() {
        val shouldStart = synchronized(lock) {
            if (transportObserverStarted) false else {
                transportObserverStarted = true
                true
            }
        }
        if (!shouldStart) return
        scope.launch {
            combine(
                DownloadNetworkGuard.transportState,
                DownloadsSettingsRepository.allowMobileDataDownloads,
            ) { onWifi, allowMobileData -> onWifi || allowMobileData }
                .distinctUntilChanged()
                .collect { networkAllowed ->
                    if (!networkAllowed || !DownloadsSettingsRepository.smartDownloads.value.autoDownloadNext) return@collect
                    val nowMs = DownloadsClock.nowEpochMs()
                    val (generation, parentJob, requestsToRun) = synchronized(lock) {
                        if (pendingNextRequests.isEmpty()) {
                            Triple(sessionGeneration, workJob, emptyList())
                        } else {
                            val ready = pendingNextRequests.values.filter { req ->
                                nextAttemptTracker.tryStart(req.triggerKey, nowMs, bypassCooldown = true)
                            }
                            ready.forEach { pendingNextRequests.remove(it.showKey) }
                            Triple(sessionGeneration, workJob, ready)
                        }
                    }
                    requestsToRun.forEach { request ->
                        scope.launch(parentJob) {
                            enqueueNextEpisodeIfAvailable(request, generation)
                        }
                    }
                }
        }
    }

    internal fun onPlaybackProgress(
        sourceUrl: String,
        videoId: String,
        parentMetaId: String,
        contentType: String,
        season: Int?,
        episode: Int?,
        positionMs: Long,
        durationMs: Long,
        isEnded: Boolean,
        fallbackNextEpisode: NextEpisodeInfo? = null,
        title: String = "",
        poster: String? = null,
        background: String? = null,
        logo: String? = null,
        currentBingeGroup: String? = null,
    ) {
        val currentSettings = settings.value
        if (!currentSettings.isEnabled) return
        if (season == null || episode == null) return

        val completedDownload = if (isLocalDownloadSourceUrl(sourceUrl)) {
            findCompletedDownloadInMemory(
                items = DownloadsRepository.uiState.value.items,
                sourceUrl = sourceUrl,
                parentMetaId = parentMetaId,
                season = season,
                episode = episode,
                videoId = videoId,
            )
        } else {
            null
        }
        if (completedDownload == null && !currentSettings.autoDownloadNext) return

        val reachedWatched = isSmartDownloadWatched(positionMs, durationMs, isEnded)
        val reachedAutoDownload = season > 0 && (reachedWatched || shouldTriggerSmartAutoDownload(
            positionMs = positionMs,
            durationMs = durationMs,
            isEnded = isEnded,
            triggerPercent = currentSettings.autoDownloadTriggerPercent,
        ))

        if (!reachedWatched && completedDownload != null) {
            synchronized(lock) {
                pendingDeletions.unmarkWatched(completedDownload.id)
            }
        }

        if (!reachedWatched && !reachedAutoDownload) return

        if (reachedAutoDownload && currentSettings.autoDownloadNext) {
            ensureTransportObserverStarted()
        }

        val normalizedMetaId = parentMetaId.trim()
        // Per-show opt-in: without it Smart Downloads neither queues nor deletes
        // anything for this show, whatever the global switches say.
        val seriesOptedIn = SmartSeriesDownloads.isEnabled(normalizedMetaId)
        val profileId = ProfileRepository.activeProfileId
        val showKey = "$profileId|$normalizedMetaId"
        val triggerKey = "${completedDownload?.id ?: videoId}|$normalizedMetaId|$season|$episode"
        val request = PendingNextEpisodeRequest(
            showKey = showKey,
            triggerKey = triggerKey,
            completedDownload = completedDownload,
            fallbackTitle = completedDownload?.title ?: title,
            fallbackPoster = completedDownload?.poster ?: poster,
            fallbackBackground = completedDownload?.background ?: background,
            fallbackLogo = completedDownload?.logo ?: logo,
            bingeGroup = completedDownload?.bingeGroup
                ?: currentBingeGroup?.trim()?.takeIf { it.isNotEmpty() },
            parentMetaId = normalizedMetaId,
            contentType = contentType.ifBlank { completedDownload?.parentMetaType.orEmpty() },
            currentSeason = season,
            currentEpisode = episode,
            fallbackNextEpisode = fallbackNextEpisode,
            profileId = profileId,
        )
        val nowMs = DownloadsClock.nowEpochMs()
        val networkAllowed = isDownloadNetworkAllowed()
        val launchTarget: Pair<Long, Job>? = synchronized(lock) {
            if (reachedWatched && currentSettings.autoDeleteWatched && seriesOptedIn && completedDownload != null) {
                pendingDeletions.markWatched(completedDownload.id)
            }
            if (!reachedAutoDownload || !currentSettings.autoDownloadNext || !seriesOptedIn ||
                nextAttemptTracker.isQueued(triggerKey) || nextAttemptTracker.isInFlight(triggerKey)
            ) {
                null
            } else if (networkAllowed) {
                val started = nextAttemptTracker.tryStart(triggerKey, nowMs, bypassCooldown = isEnded)
                if (started) {
                    if (pendingNextRequests[showKey]?.triggerKey == triggerKey) {
                        pendingNextRequests.remove(showKey)
                    }
                    sessionGeneration to workJob
                } else {
                    null
                }
            } else {
                putDeferredRequestLocked(request)
                null
            }
        }

        if (launchTarget != null) {
            val (generation, parentJob) = launchTarget
            scope.launch(parentJob) {
                enqueueNextEpisodeIfAvailable(request, generation)
            }
        }
    }

    private fun putDeferredRequestLocked(request: PendingNextEpisodeRequest) {
        val existing = pendingNextRequests[request.showKey]
        if (existing != null &&
            (existing.currentSeason > request.currentSeason ||
                (existing.currentSeason == request.currentSeason && existing.currentEpisode > request.currentEpisode))
        ) {
            return
        }
        pendingNextRequests.remove(request.showKey)
        pendingNextRequests[request.showKey] = request
        while (pendingNextRequests.size > MAX_PENDING_SHOW_REQUESTS) {
            val oldestKey = pendingNextRequests.keys.firstOrNull() ?: break
            pendingNextRequests.remove(oldestKey)
        }
    }

    private suspend fun enqueueNextEpisodeIfAvailable(
        request: PendingNextEpisodeRequest,
        generation: Long,
    ) {
        resolutionSemaphore.withPermit {
            var outcome = SmartNextAttemptOutcome.TRANSIENT_FAILURE
            var deferForNetworkReturn = false
            var attemptedEpisode: Pair<Int, Int>? = null
            var queuedCount = 0
            var firstQueuedEpisode: Pair<Int, Int>? = null
            try {
                if (!isCurrentSession(generation, request.profileId)) {
                    outcome = SmartNextAttemptOutcome.DEFERRED_OFFLINE
                    return
                }
                if (request.currentSeason <= 0) {
                    outcome = SmartNextAttemptOutcome.NO_NEXT_EPISODE
                    return
                }
                if (!SmartSeriesDownloads.isEnabled(request.parentMetaId)) {
                    outcome = SmartNextAttemptOutcome.DEFERRED_OFFLINE
                    return
                }
                if (!isDownloadNetworkAllowed()) {
                    outcome = SmartNextAttemptOutcome.DEFERRED_OFFLINE
                    deferForNetworkReturn = true
                    return
                }
                // Storage gate before resolving anything: defer without marking
                // the attempt terminal, so a later progress tick retries once
                // space is freed. Fresh stat here (Default dispatcher).
                if (!hasEnoughFreeSpaceForDownload(forceRefresh = true)) {
                    outcome = SmartNextAttemptOutcome.DEFERRED_OFFLINE
                    deferForNetworkReturn = true
                    notifySmartDownloadStorageFull()
                    return
                }

                val parentMetaId = request.parentMetaId
                val contentType = request.contentType.ifBlank { "series" }
                val keepNextCount = SmartDownloadsSettings.normalizeKeepNextCount(
                    DownloadsSettingsRepository.smartDownloads.value.keepNextCount,
                )
                val (storedMeta, peekedMeta, initialItems) = withContext(Dispatchers.Main.immediate) {
                    val items = DownloadsRepository.uiState.value.items
                    val showDownloads = items.filter { it.parentMetaId == parentMetaId }
                    val offlineMeta = DownloadsRepository.getOfflineMetadata(parentMetaId)?.toMetaDetails(showDownloads)
                    val peeked = MetaDetailsRepository.peek(contentType, parentMetaId)
                    Triple(offlineMeta, peeked, items)
                }

                var realMeta = if ((peekedMeta?.videos?.size ?: 0) > (storedMeta?.videos?.size ?: 0)) {
                    peekedMeta
                } else {
                    storedMeta ?: peekedMeta
                }
                var airedAfter = airedEpisodesAfterSmartDownload(
                    videos = realMeta?.videos.orEmpty(),
                    currentSeason = request.currentSeason,
                    currentEpisode = request.currentEpisode,
                )

                var freshMetaFetched = false
                if (airedAfter.size < keepNextCount) {
                    // Stored/peeked meta may not know the whole window yet (new
                    // episodes aired since); one fresh fetch before deciding.
                    val fetchedMeta = runCatchingUnlessCancelled {
                        MetaDetailsRepository.fetch(
                            type = contentType,
                            id = parentMetaId,
                            cacheResult = false,
                            useCache = false,
                        )
                    }.getOrNull()
                    if (fetchedMeta != null) {
                        freshMetaFetched = true
                        val fetchedAired = airedEpisodesAfterSmartDownload(
                            videos = fetchedMeta.videos,
                            currentSeason = request.currentSeason,
                            currentEpisode = request.currentEpisode,
                        )
                        if (fetchedAired.size >= airedAfter.size) {
                            realMeta = fetchedMeta
                            airedAfter = fetchedAired
                        }
                    }
                }

                if (airedAfter.isEmpty()) {
                    val fallback = filterSmartFallbackNextEpisode(
                        fallback = request.fallbackNextEpisode,
                        currentSeason = request.currentSeason,
                        currentEpisode = request.currentEpisode,
                    )
                    if (fallback == null) {
                        outcome = if (freshMetaFetched) {
                            SmartNextAttemptOutcome.NO_NEXT_EPISODE
                        } else {
                            SmartNextAttemptOutcome.TRANSIENT_FAILURE
                        }
                        return
                    }
                    // Without meta videos only the known next episode can be
                    // queued; the window fills further on later triggers.
                    airedAfter = listOf(fallback)
                }

                val missingKeys = smartWindowEpisodesToQueue(
                    airedAfterCurrent = airedAfter.map { (it.season ?: 0) to (it.episode ?: 0) },
                    covered = coveredEpisodeKeys(initialItems, parentMetaId),
                    keepNextCount = keepNextCount,
                )
                if (missingKeys.isEmpty()) {
                    outcome = SmartNextAttemptOutcome.ALREADY_DOWNLOADED
                    return
                }
                val videosByKey = airedAfter.associateBy { (it.season ?: 0) to (it.episode ?: 0) }
                attemptedEpisode = missingKeys.first()

                var preferredBingeGroup = request.bingeGroup ?: BingeGroupCacheRepository.get(parentMetaId)
                var stopOutcome: SmartNextAttemptOutcome? = null

                for (key in missingKeys) {
                    val nextVideo = videosByKey[key] ?: continue
                    val (nextSeason, nextEpisodeNumber) = key
                    if (nextSeason <= 0 || nextEpisodeNumber <= 0) continue
                    if (hasActiveOrCompletedDownload(DownloadsRepository.uiState.value.items, parentMetaId, nextSeason, nextEpisodeNumber)) {
                        continue
                    }
                    if (!isCurrentSession(generation, request.profileId) ||
                        !DownloadsSettingsRepository.smartDownloads.value.autoDownloadNext ||
                        !SmartSeriesDownloads.isEnabled(parentMetaId)
                    ) {
                        stopOutcome = SmartNextAttemptOutcome.DEFERRED_OFFLINE
                        break
                    }
                    if (!isDownloadNetworkAllowed()) {
                        stopOutcome = SmartNextAttemptOutcome.DEFERRED_OFFLINE
                        deferForNetworkReturn = true
                        break
                    }
                    if (!hasEnoughFreeSpaceForDownload()) {
                        stopOutcome = SmartNextAttemptOutcome.DEFERRED_OFFLINE
                        deferForNetworkReturn = true
                        notifySmartDownloadStorageFull()
                        break
                    }

                    val lookupMeta = realMeta ?: MetaDetails(
                        id = parentMetaId,
                        type = request.contentType.ifBlank { "series" },
                        name = request.fallbackTitle,
                        poster = request.fallbackPoster,
                        background = request.fallbackBackground,
                        logo = request.fallbackLogo,
                        videos = listOf(nextVideo),
                    )
                    val target = lookupMeta.batchTargetFor(nextVideo, nextSeason)
                    val streams = runCatchingUnlessCancelled {
                        loadSmartDownloadStreams(
                            type = lookupMeta.type,
                            videoId = target.streamVideoId,
                            season = target.season,
                            episode = target.episode,
                            parentMetaId = parentMetaId,
                            embeddedStreams = lookupMeta.findEmbeddedStreams(target.streamVideoId),
                        )
                    }.getOrElse { emptyList() }
                    if (streams.isEmpty()) {
                        stopOutcome = SmartNextAttemptOutcome.TRANSIENT_FAILURE
                        break
                    }

                    if (!isCurrentSession(generation, request.profileId) ||
                        !DownloadsSettingsRepository.smartDownloads.value.autoDownloadNext ||
                        !SmartSeriesDownloads.isEnabled(parentMetaId)
                    ) {
                        stopOutcome = SmartNextAttemptOutcome.DEFERRED_OFFLINE
                        break
                    }
                    if (!isDownloadNetworkAllowed()) {
                        stopOutcome = SmartNextAttemptOutcome.DEFERRED_OFFLINE
                        deferForNetworkReturn = true
                        break
                    }
                    if (hasActiveOrCompletedDownload(DownloadsRepository.uiState.value.items, parentMetaId, nextSeason, nextEpisodeNumber)) {
                        continue
                    }

                    val preferredResolution = DownloadsSettingsRepository.preferredResolution.value
                    val candidates = rankSmartDownloadCandidates(
                        streams = streams,
                        preferredResolution = preferredResolution,
                        preferredBingeGroup = preferredBingeGroup,
                    )
                    if (candidates.isEmpty()) {
                        stopOutcome = SmartNextAttemptOutcome.TRANSIENT_FAILURE
                        break
                    }

                    val resolvedStream = resolveNextCandidateStream(candidates, target)
                    if (resolvedStream == null) {
                        stopOutcome = SmartNextAttemptOutcome.TRANSIENT_FAILURE
                        break
                    }

                    if (!isCurrentSession(generation, request.profileId) ||
                        !DownloadsSettingsRepository.smartDownloads.value.autoDownloadNext ||
                        !SmartSeriesDownloads.isEnabled(parentMetaId)
                    ) {
                        stopOutcome = SmartNextAttemptOutcome.DEFERRED_OFFLINE
                        break
                    }
                    if (!isDownloadNetworkAllowed()) {
                        stopOutcome = SmartNextAttemptOutcome.DEFERRED_OFFLINE
                        deferForNetworkReturn = true
                        break
                    }

                    InAppLogger.info(
                        "Downloads/Smart",
                        "Auto-queueing next episode S${nextSeason}E${nextEpisodeNumber} for ${lookupMeta.name}",
                    )
                    val enqueueOutcome = withContext(Dispatchers.Main.immediate) {
                        if (!isCurrentSession(generation, request.profileId) ||
                            !DownloadsSettingsRepository.smartDownloads.value.autoDownloadNext ||
                            !SmartSeriesDownloads.isEnabled(parentMetaId)
                        ) {
                            SmartNextAttemptOutcome.DEFERRED_OFFLINE
                        } else if (hasActiveOrCompletedDownload(DownloadsRepository.uiState.value.items, parentMetaId, nextSeason, nextEpisodeNumber)) {
                            SmartNextAttemptOutcome.ALREADY_DOWNLOADED
                        } else {
                            val result = DownloadsRepository.enqueueFromStream(
                                contentType = lookupMeta.type,
                                videoId = target.streamVideoId,
                                parentMetaId = lookupMeta.id,
                                parentMetaType = lookupMeta.type,
                                title = lookupMeta.name,
                                logo = lookupMeta.logo,
                                poster = lookupMeta.poster,
                                background = lookupMeta.background,
                                seasonNumber = target.season,
                                episodeNumber = target.episode,
                                episodeTitle = nextVideo.title,
                                episodeThumbnail = nextVideo.thumbnail,
                                stream = resolvedStream,
                                episodeOverview = nextVideo.overview,
                                showMeta = realMeta,
                                // Same preferred resolution that ranked
                                // the candidates picks the HLS variant.
                                hlsPreferredHeight = preferredResolution.resolution,
                            )
                            if (result.isSuccess) {
                                SmartNextAttemptOutcome.QUEUED
                            } else {
                                InAppLogger.warn(
                                    "Downloads/Smart",
                                    "Enqueue returned ${result.name} for S${nextSeason}E${nextEpisodeNumber}",
                                )
                                SmartNextAttemptOutcome.TRANSIENT_FAILURE
                            }
                        }
                    }
                    when (enqueueOutcome) {
                        SmartNextAttemptOutcome.QUEUED -> {
                            queuedCount += 1
                            if (firstQueuedEpisode == null) firstQueuedEpisode = key
                            preferredBingeGroup = resolvedStream.behaviorHints.bingeGroup
                                ?.trim()?.takeIf { it.isNotEmpty() } ?: preferredBingeGroup
                        }
                        SmartNextAttemptOutcome.ALREADY_DOWNLOADED -> Unit
                        else -> {
                            stopOutcome = enqueueOutcome
                            break
                        }
                    }
                }

                // A deferral (network/storage/opt-in) after queueing part of
                // the window stays non-terminal so the rest fills later; a
                // transient failure after queueing some is terminal for this
                // trigger, to avoid hammering a failing source every tick.
                outcome = when {
                    stopOutcome == SmartNextAttemptOutcome.DEFERRED_OFFLINE -> stopOutcome
                    queuedCount > 0 -> SmartNextAttemptOutcome.QUEUED
                    stopOutcome != null -> stopOutcome
                    else -> SmartNextAttemptOutcome.ALREADY_DOWNLOADED
                }
                if (queuedCount > 0) {
                    notifySmartDownloadsQueued(firstQueuedEpisode, queuedCount)
                }
            } finally {
                val nowMs = DownloadsClock.nowEpochMs()
                if (outcome == SmartNextAttemptOutcome.TRANSIENT_FAILURE &&
                    queuedCount == 0 &&
                    isCurrentSession(generation, request.profileId)
                ) {
                    notifySmartDownloadFailed(attemptedEpisode)
                }
                synchronized(lock) {
                    if (generation == sessionGeneration) {
                        nextAttemptTracker.finish(request.triggerKey, outcome, nowMs)
                        if (deferForNetworkReturn &&
                            ProfileRepository.activeProfileId == request.profileId &&
                            DownloadsSettingsRepository.smartDownloads.value.autoDownloadNext &&
                            SmartSeriesDownloads.isEnabled(request.parentMetaId)
                        ) {
                            putDeferredRequestLocked(request)
                        }
                    }
                }
            }
        }
    }

    private suspend fun notifySmartDownloadsQueued(firstEpisode: Pair<Int, Int>?, queuedCount: Int) {
        val message = runCatching {
            if (queuedCount > 1 || firstEpisode == null) {
                getString(Res.string.smart_downloads_queued_multiple_toast, queuedCount)
            } else {
                getString(Res.string.smart_downloads_queued_toast, firstEpisode.first, firstEpisode.second)
            }
        }.getOrNull() ?: return
        withContext(Dispatchers.Main.immediate) { NuvioToastController.show(message) }
    }

    private suspend fun notifySmartDownloadStorageFull() {
        val nowMs = DownloadsClock.nowEpochMs()
        val shouldNotify = synchronized(lock) {
            if (nowMs - lastStorageToastAtMs >= SMART_DOWNLOAD_STORAGE_TOAST_COOLDOWN_MS) {
                lastStorageToastAtMs = nowMs
                true
            } else {
                false
            }
        }
        if (!shouldNotify) return
        val message = runCatching {
            getString(Res.string.smart_downloads_storage_full_toast)
        }.getOrNull() ?: return
        InAppLogger.warn("Downloads/Smart", message)
        withContext(Dispatchers.Main.immediate) { NuvioToastController.show(message, durationMillis = 4000L) }
    }

    private suspend fun loadSmartDownloadStreams(
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?,
        parentMetaId: String,
        embeddedStreams: List<StreamItem>,
    ): List<StreamItem> {
        val settings = DownloadsSettingsRepository.smartDownloads.value
        if (settings.searchesAllSources) {
            return PlayerStreamsRepository.awaitEpisodeStreams(
                type = type,
                videoId = videoId,
                season = season,
                episode = episode,
                parentMetaId = parentMetaId,
                timeoutMs = SMART_DOWNLOAD_SOURCE_TIMEOUT_MS,
            )
        }
        val allowAddons = settings.sourceScope != StreamAutoPlaySource.ENABLED_PLUGINS_ONLY
        val allowPlugins = AppFeaturePolicy.pluginsEnabled &&
            settings.sourceScope != StreamAutoPlaySource.INSTALLED_ADDONS_ONLY
        return StreamSourceLoader.loadStreams(
            type = type,
            videoId = videoId,
            season = season,
            episode = episode,
            embeddedStreams = embeddedStreams,
            timeoutMs = SMART_DOWNLOAD_SOURCE_TIMEOUT_MS,
            includeAddon = { name -> allowAddons && (settings.selectedAddons.isEmpty() || name in settings.selectedAddons) },
            includePlugin = { name -> allowPlugins && (settings.selectedPlugins.isEmpty() || name in settings.selectedPlugins) },
        )
    }

    private suspend fun notifySmartDownloadFailed(episode: Pair<Int, Int>?) {
        val message = runCatching {
            if (episode != null) {
                getString(Res.string.smart_downloads_failed_episode_toast, episode.first, episode.second)
            } else {
                getString(Res.string.smart_downloads_failed_toast)
            }
        }.getOrNull() ?: return
        InAppLogger.warn("Downloads/Smart", message)
        withContext(Dispatchers.Main.immediate) { NuvioToastController.show(message, durationMillis = 4000L) }
    }

    private fun isCurrentSession(generation: Long, profileId: Int): Boolean =
        synchronized(lock) { generation == sessionGeneration } &&
            ProfileRepository.activeProfileId == profileId

    private suspend fun resolveNextCandidateStream(
        candidates: List<StreamItem>,
        target: BatchEpisodeTarget,
    ): StreamItem? {
        for (candidate in candidates) {
            val resolved = when {
                isDownloadableDirectUrl(candidate.playableDirectUrl) -> candidate
                DirectDebridPlaybackResolver.shouldResolveToPlayableStream(candidate) -> {
                    val result = DirectDebridPlaybackResolver.resolveToPlayableStream(
                        stream = candidate,
                        season = target.season,
                        episode = target.episode,
                    )
                    (result as? DirectDebridPlayableResult.Success)
                        ?.stream
                        ?.takeIf { isDownloadableDirectUrl(it.playableDirectUrl) }
                }
                else -> null
            }
            if (resolved != null) {
                return resolved
            }
        }
        return null
    }

    private fun hasActiveOrCompletedDownload(
        items: List<DownloadItem>,
        parentMetaId: String,
        season: Int,
        episode: Int,
    ): Boolean = items.any {
        !it.isClip && !it.isRecording &&
            it.parentMetaId == parentMetaId &&
            it.seasonNumber == season &&
            it.episodeNumber == episode &&
            it.status != DownloadStatus.Failed
    }

    internal fun pendingDeletionCount(): Int = synchronized(lock) { pendingDeletions.size() }
    internal fun pendingNextRequestCount(): Int = synchronized(lock) { pendingNextRequests.size }
}

internal fun isLocalDownloadSourceUrl(sourceUrl: String): Boolean =
    sourceUrl.startsWith("file:", ignoreCase = true) ||
        sourceUrl.startsWith("content:", ignoreCase = true)

internal fun findCompletedDownloadInMemory(
    items: List<DownloadItem>,
    sourceUrl: String,
    parentMetaId: String,
    season: Int,
    episode: Int,
    videoId: String,
): DownloadItem? {
    if (!isLocalDownloadSourceUrl(sourceUrl)) return null
    val normalizedSource = sourceUrl.trim()
    val completed = items.filter { !it.isClip && !it.isRecording && it.status == DownloadStatus.Completed }
    if (completed.isEmpty()) return null
    completed.firstOrNull { it.localFileUri?.trim() == normalizedSource }?.let { return it }
    val normalizedMetaId = parentMetaId.trim()
    val normalizedVideoId = videoId.trim()
    return completed.firstOrNull {
        (normalizedMetaId.isNotEmpty() && it.parentMetaId == normalizedMetaId &&
            it.seasonNumber == season && it.episodeNumber == episode) ||
            (normalizedVideoId.isNotEmpty() && it.videoId == normalizedVideoId)
    }
}

internal fun filterSmartFallbackNextEpisode(
    fallback: NextEpisodeInfo?,
    currentSeason: Int,
    currentEpisode: Int,
): MetaVideo? {
    if (currentSeason <= 0) return null
    val info = fallback ?: return null
    if (!info.hasAired || info.season <= 0 || info.episode <= 0) return null
    val isStrictlyAfter = info.season > currentSeason ||
        (info.season == currentSeason && info.episode > currentEpisode)
    if (!isStrictlyAfter) return null
    return MetaVideo(
        id = info.videoId,
        title = info.title,
        released = info.released,
        thumbnail = info.thumbnail,
        season = info.season,
        episode = info.episode,
        overview = info.overview,
    )
}

/**
 * Episodes of the keep-next window that still need queueing: the first
 * [keepNextCount] aired episodes after the current one, minus the ones
 * already downloaded or in flight ([covered]). A hole inside the window is
 * filled even when later episodes are already covered.
 */
internal fun smartWindowEpisodesToQueue(
    airedAfterCurrent: List<Pair<Int, Int>>,
    covered: Set<Pair<Int, Int>>,
    keepNextCount: Int,
): List<Pair<Int, Int>> {
    if (keepNextCount <= 0) return emptyList()
    return airedAfterCurrent
        .distinct()
        .take(keepNextCount)
        .filter { it !in covered }
}

/** Season/episode keys already downloaded or in flight for [parentMetaId]. */
internal fun coveredEpisodeKeys(
    items: List<DownloadItem>,
    parentMetaId: String,
): Set<Pair<Int, Int>> = items
    .filter {
        !it.isClip && !it.isRecording &&
            it.parentMetaId == parentMetaId &&
            it.seasonNumber != null &&
            it.episodeNumber != null &&
            it.status != DownloadStatus.Failed
    }
    .mapTo(mutableSetOf()) { (it.seasonNumber ?: 0) to (it.episodeNumber ?: 0) }

/** Aired regular episodes strictly after the current one, in episode order. */
internal fun airedEpisodesAfterSmartDownload(
    videos: List<MetaVideo>,
    currentSeason: Int,
    currentEpisode: Int,
): List<MetaVideo> {
    if (currentSeason <= 0) return emptyList()
    return videos
        .filter { video ->
            val s = video.season ?: 0
            val e = video.episode ?: 0
            s > 0 &&
                e > 0 &&
                ((s > currentSeason) || (s == currentSeason && e > currentEpisode)) &&
                PlayerNextEpisodeRules.hasEpisodeAired(video.released)
        }
        .sortedWith(compareBy<MetaVideo> { it.season ?: 0 }.thenBy { it.episode ?: 0 })
}

/**
 * Quality rank for download candidates: effective lines (proven when the
 * probe already measured them, declared otherwise) capped at the preferred
 * resolution, with proof breaking ties at the same quality — proven 1080p
 * beats declared 1080p, declared 1080p still beats proven 720p.
 */
internal fun smartDownloadQualityRank(
    verifiedLines: Int?,
    declaredLines: Int?,
    preferredLines: Int,
): Int {
    val effective = verifiedLines ?: declaredLines ?: return 0
    val capped = minOf(effective, preferredLines.coerceAtLeast(1))
    return capped * 2 + if (verifiedLines != null) 1 else 0
}

/** Ordering key for download candidates; higher is picked first. */
internal data class SmartCandidateRankKey(
    val audioTier: Int,
    val bingeMatch: Boolean,
    val qualityRank: Int,
) : Comparable<SmartCandidateRankKey> {
    override fun compareTo(other: SmartCandidateRankKey): Int =
        compareValuesBy(this, other, { it.audioTier }, { it.bingeMatch }, { it.qualityRank })
}

internal fun smartCandidateRankKey(
    info: SmartStreamInfo,
    preferredLanguages: List<String>,
    bingeMatch: Boolean,
    preferredLines: Int,
): SmartCandidateRankKey = SmartCandidateRankKey(
    audioTier = SmartStreamRanking.audioTier(info, preferredLanguages),
    bingeMatch = bingeMatch,
    qualityRank = smartDownloadQualityRank(
        verifiedLines = info.verifiedLines,
        declaredLines = info.resolution?.lines,
        preferredLines = preferredLines,
    ),
)

/**
 * Candidate order for auto-download: audio group first (dubbed/dual before
 * subtitled before original, via [SmartStreamRanking.audioTier]), then the
 * preferred binge group, then proven/declared quality; inside the same key
 * the batch selector decides (resolution near the preference, smallest
 * first). Proven quality comes from the probe cache only — no probing is
 * triggered here, so an unprobed source ranks by its declared quality.
 */
internal fun rankSmartDownloadCandidates(
    streams: List<StreamItem>,
    preferredResolution: DownloadPreferredResolution,
    preferredBingeGroup: String?,
    maxCandidates: Int = MAX_SMART_DOWNLOAD_CANDIDATES,
    preferredLanguages: List<String> = runCatching { SmartLanguageReader.preferredLanguages() }
        .getOrDefault(emptyList()),
    infoOf: (StreamItem) -> SmartStreamInfo = { stream ->
        SmartStreamQuality.cached(stream).withVerified(StreamQualityProbe.verifiedLines(stream))
    },
    applyHideRules: Boolean = true,
): List<StreamItem> {
    if (streams.isEmpty() || maxCandidates <= 0) return emptyList()
    if (applyHideRules) {
        // So-PT/ocultar manual tambem valem pro download automatico:
        // visiveis primeiro, escondidas so como reserva no fim da fila.
        val smartSettings = SmartStreamSettingsRepository.state.value
        if (StreamVisibility.isActive(smartSettings)) {
            val (visible, hidden) = StreamVisibility.partition(streams, smartSettings, infoOf)
            if (hidden.isNotEmpty()) {
                val rankedVisible = rankSmartDownloadCandidates(
                    streams = visible,
                    preferredResolution = preferredResolution,
                    preferredBingeGroup = preferredBingeGroup,
                    maxCandidates = maxCandidates,
                    preferredLanguages = preferredLanguages,
                    infoOf = infoOf,
                    applyHideRules = false,
                )
                val rankedHidden = rankSmartDownloadCandidates(
                    streams = hidden,
                    preferredResolution = preferredResolution,
                    preferredBingeGroup = preferredBingeGroup,
                    maxCandidates = maxCandidates,
                    preferredLanguages = preferredLanguages,
                    infoOf = infoOf,
                    applyHideRules = false,
                )
                return (rankedVisible + rankedHidden).take(maxCandidates)
            }
        }
    }
    val bingeKey = preferredBingeGroup?.trim()?.takeIf { it.isNotEmpty() }
    fun keyOf(stream: StreamItem): SmartCandidateRankKey = smartCandidateRankKey(
        info = infoOf(stream),
        preferredLanguages = preferredLanguages,
        bingeMatch = bingeKey != null &&
            stream.behaviorHints.bingeGroup?.trim()?.equals(bingeKey, ignoreCase = true) == true,
        preferredLines = preferredResolution.resolution,
    )
    val result = mutableListOf<StreamItem>()
    val remaining = streams.toMutableList()
    while (result.size < maxCandidates && remaining.isNotEmpty()) {
        val bestKey = remaining.maxOf { keyOf(it) }
        val group = remaining.filter { keyOf(it) == bestKey }
        val pick = StreamSourcePrefillSelector.selectForBatch(group, preferredResolution)?.stream
        if (pick == null) {
            // Nothing downloadable in this key group; drop it and try the next.
            remaining.removeAll(group.toSet())
            continue
        }
        val remIdx = remaining.indexOfFirst { it === pick }
        if (remIdx < 0) break
        remaining.removeAt(remIdx)
        result.add(pick)
    }
    return result
}

internal fun isSmartDownloadWatched(
    positionMs: Long,
    durationMs: Long,
    isEnded: Boolean,
): Boolean {
    if (durationMs < SMART_DOWNLOAD_MIN_VALID_DURATION_MS) return false
    if (isEnded) return true
    if (positionMs <= 0L) return false
    val fraction = positionMs.toDouble() / durationMs.toDouble()
    return fraction >= SMART_DOWNLOAD_WATCHED_THRESHOLD.toDouble()
}

internal fun shouldTriggerSmartAutoDownload(
    positionMs: Long,
    durationMs: Long,
    isEnded: Boolean,
    triggerPercent: Int,
): Boolean {
    if (durationMs < SMART_DOWNLOAD_MIN_VALID_DURATION_MS) return false
    if (isEnded) return true
    if (positionMs <= 0L) return false
    val threshold = SmartDownloadsSettings.normalizeTriggerPercent(triggerPercent) / 100.0
    val fraction = positionMs.toDouble() / durationMs.toDouble()
    return fraction >= threshold
}

internal fun findNextEpisodeForSmartDownload(
    videos: List<MetaVideo>,
    currentSeason: Int,
    currentEpisode: Int,
    isAlreadyDownloaded: (season: Int, episode: Int) -> Boolean = { _, _ -> false },
): MetaVideo? {
    val regularEpisodes = airedEpisodesAfterSmartDownload(videos, currentSeason, currentEpisode)
    if (regularEpisodes.isEmpty()) return null

    return regularEpisodes.firstOrNull { video ->
        val s = video.season ?: 0
        val e = video.episode ?: 0
        !isAlreadyDownloaded(s, e)
    }
}
