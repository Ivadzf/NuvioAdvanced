package com.nuvio.app.features.streams

import co.touchlab.kermit.Logger
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.core.memory.PlaybackActivity
import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.features.addons.fetchAddonResponseText
import com.nuvio.app.features.debrid.LocalDebridAvailabilityService
import com.nuvio.app.features.plugins.PluginRepository
import com.nuvio.app.features.plugins.PluginScraperSlots
import com.nuvio.app.features.plugins.PluginScrapingSettings
import com.nuvio.app.features.plugins.pluginContentId
import com.nuvio.app.features.servers.ServerStreamSource
import com.nuvio.app.features.usenet.UsenetStreamSource
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.streams_failed_to_load_scraper
import org.jetbrains.compose.resources.getString

/** One source search: the same title, episode and source setup for the same profile. */
internal data class StreamSearchKey(
    val profileId: Int,
    val type: String,
    val videoId: String,
    val season: Int?,
    val episode: Int?,
    val sourceConfiguration: String,
)

/** The addons, servers and plugin scrapers one search queries. */
internal class StreamSearchTargets(
    val type: String,
    val videoId: String,
    val season: Int?,
    val episode: Int?,
    val streamAddons: List<InstalledStreamAddonTarget>,
    val serverSources: List<ServerStreamSource>,
    val pluginProviderGroups: List<PluginProviderGroup>,
    /** The built-in Usenet search, when it is set up and can search this title. */
    val usenetSource: UsenetStreamSource? = null,
    /** The debrid account streams are checked with, as the checked streams are kept with the search. */
    val debridConfiguration: String = LocalDebridAvailabilityService.cacheCheckConfiguration(),
) {
    val totalTasks: Int
        get() = streamAddons.size + serverSources.size + pluginProviderGroups.sumOf { it.scrapers.size } +
            (if (usenetSource != null) 1 else 0)

    /** Changes whenever the queried sources or the debrid account change, so a search for an older setup is not reused. */
    val sourceConfiguration: String
        get() = buildList {
            streamAddons.forEach { add("addon:${it.addonId}:${it.streamVideoId}") }
            serverSources.forEach { add("server:${it.addonId}") }
            usenetSource?.let { add("usenet:${it.configurationKey}") }
            pluginProviderGroups.forEach { group ->
                add("plugin:${group.addonId}:${group.scrapers.joinToString(",") { it.id }}")
            }
            add("debrid:$debridConfiguration")
        }.joinToString("|")
}

/**
 * Keeps source searches alive independently of the screens that show them, so the stream screen,
 * the player's sources panel and the next-episode search share one search per title and episode.
 * A search in progress is joined instead of starting another round on the addons, and a finished
 * one is reused for a short time (see [streamSearchReuseTtlMs]: an empty result caused by an
 * error or timeout is never kept as "no sources"). Results are memory-only because addon links
 * may expire.
 */
internal object StreamSearchSessions {
    private const val MAX_SESSIONS = 12
    private const val PARK_WAIT_STEPS = 20
    private const val PARK_WAIT_STEP_MS = 250L

    private val log = Logger.withTag("StreamSearchSessions")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private val sessions = LinkedHashMap<StreamSearchKey, Session>()

    private data class Progress(
        val completions: List<StreamLoadCompletion> = emptyList(),
        val isComplete: Boolean = false,
    )

    private class Session(val totalTasks: Int) {
        val progress = MutableStateFlow(Progress())
        var job: Job? = null

        @Volatile
        var completedAtMs: Long? = null
        var completedTtlMs: Long = STREAM_SEARCH_COMPLETED_TTL_MS
        var invalidated = false
        var pluginsSkipped = false

        @Volatile
        var abandoned = false

        /**
         * When the user pressed play while this search was still running (or
         * just after it finished). A parked session keeps the results it
         * already found for the reuse TTL counted from the parking, instead
         * of being dropped as abandoned or for skipped plugin scrapers, so
         * coming back to the source list does not redo the whole search.
         */
        @Volatile
        var parkedAtMs: Long? = null
    }

    @Volatile
    private var latestSession: Session? = null

    private fun Session.isAbandoned(): Boolean {
        if (parkedAtMs != null) return false
        if (!abandoned && latestSession !== this && progress.subscriptionCount.value == 0) abandoned = true
        return abandoned
    }

    /** Parks [session] for playback; see [Session.parkedAtMs]. */
    private fun park(key: StreamSearchKey, session: Session) {
        if (session.invalidated || session.parkedAtMs != null) return
        val now = epochMs()
        session.parkedAtMs = now
        session.abandoned = false
        val completedAt = session.completedAtMs
        if (completedAt != null) {
            // Already finished: the reuse window counts from the parking,
            // and a search that found something is kept for the full TTL
            // even if it was partial (plugin scrapers skipped for playback).
            if (now > completedAt) session.completedAtMs = now
            val hasResults = session.progress.value.completions.any { completion ->
                when (completion) {
                    is StreamLoadCompletion.Addon -> completion.group.streams.isNotEmpty()
                    is StreamLoadCompletion.PluginScraper -> completion.streams.isNotEmpty()
                }
            }
            if (hasResults) session.completedTtlMs = STREAM_SEARCH_COMPLETED_TTL_MS
        }
        log.d { "Parked source search for ${key.type} ${key.videoId} during playback" }
    }

    /**
     * Emits every result of the search for [targets], first the ones that already arrived and
     * then new ones, and completes when the search ends. A new search starts only when none is
     * held for the same request or [forceRefresh] is set.
     */
    fun search(
        profileId: Int,
        targets: StreamSearchTargets,
        forceRefresh: Boolean,
    ): Flow<StreamLoadCompletion> = flow {
        val key = StreamSearchKey(
            profileId = profileId,
            type = targets.type,
            videoId = targets.videoId,
            season = targets.season,
            episode = targets.episode,
            sourceConfiguration = targets.sourceConfiguration,
        )
        val session = acquire(key, targets, forceRefresh)
        var emitted = 0
        try {
            emitAll(
                session.progress.transformWhile { progress ->
                    while (emitted < progress.completions.size) {
                        emit(progress.completions[emitted])
                        emitted++
                    }
                    !progress.isComplete
                },
            )
        } finally {
            // Pressing play early leaves this collector before the search
            // ends. Park the session so the results already found survive
            // until the user comes back to the source list. Playback may
            // only register a moment after this screen goes away, so wait
            // briefly for it instead of guessing from the cancellation.
            if (PlaybackActivity.isActive) {
                park(key, session)
            } else if (!session.progress.value.isComplete) {
                scope.launch {
                    repeat(PARK_WAIT_STEPS) {
                        delay(PARK_WAIT_STEP_MS)
                        if (PlaybackActivity.isActive) {
                            if (session.progress.subscriptionCount.value == 0) park(key, session)
                            return@launch
                        }
                    }
                }
            }
        }
    }

    fun releaseIdleSessions() {
        scope.launch {
            mutex.withLock {
                // Keep the two most recent finished searches (the title being
                // watched and the next episode's), plus any session parked
                // for playback, whose results the user may still come back to.
                val keep = sessions.entries
                    .filter { it.value.completedAtMs != null }
                    .takeLast(2)
                    .map { it.key }
                    .toSet()
                val iterator = sessions.entries.iterator()
                while (iterator.hasNext()) {
                    val (key, session) = iterator.next()
                    if (key !in keep && session.parkedAtMs == null && session.completedAtMs != null) {
                        iterator.remove()
                        session.cancel()
                    }
                }
            }
        }
    }

    /** Drops every held search, for example after the source setup or the profile changed. */
    suspend fun clear() = mutex.withLock {
        sessions.values.forEach { it.cancel() }
        sessions.clear()
        latestSession = null
    }

    private suspend fun acquire(key: StreamSearchKey, targets: StreamSearchTargets, forceRefresh: Boolean): Session {
        var created: Session? = null
        val selected = mutex.withLock {
            removeExpiredLocked()
            removeObsoleteLocked(key)
            if (forceRefresh) {
                sessions.remove(key)?.cancel()
            } else {
                sessions[key]?.let { existing ->
                    latestSession = existing
                    if (existing.parkedAtMs != null) {
                        // The user came back to the source list: the parked
                        // results are reused as they are, no new search round.
                        existing.parkedAtMs = null
                        log.d { "Reusing parked source search for ${key.type} ${key.videoId}" }
                        return@withLock existing
                    }
                    if (existing.abandoned) {
                        sessions.remove(key)?.cancel()
                        return@let
                    }
                    log.d { "Joining source search for ${key.type} ${key.videoId}" }
                    return@withLock existing
                }
            }
            Session(targets.totalTasks).also { session ->
                session.job = scope.launch(start = CoroutineStart.LAZY) {
                    try {
                        coroutineScope {
                            val startedDuringPlayback = PlaybackActivity.isActive
                            launchStreamSearchTasks(
                                targets = targets,
                                forceRefresh = forceRefresh,
                                skipPlugins = {
                                    val skip = !startedDuringPlayback && PlaybackActivity.isActive
                                    if (skip) session.pluginsSkipped = true
                                    skip || session.isAbandoned()
                                },
                            ) { completion ->
                                session.progress.update { it.copy(completions = it.completions + completion) }
                            }
                        }
                    } finally {
                        complete(key, session)
                    }
                }
                sessions[key] = session
                latestSession = session
                trimLocked()
                created = session
            }
        }
        withContext(NonCancellable) { created?.job?.start() }
        return selected
    }

    private suspend fun complete(key: StreamSearchKey, session: Session) {
        session.progress.update { it.copy(isComplete = true) }
        if (session.invalidated) return
        // A search that finishes while the user is already watching (play
        // pressed before it ended) is parked, so its results are kept for
        // the return to the source list instead of dropped as partial.
        if (session.parkedAtMs == null && PlaybackActivity.isActive &&
            session.progress.subscriptionCount.value == 0
        ) {
            park(key, session)
        }
        mutex.withLock {
            if (sessions[key] !== session) return@withLock
            val reuseTtlMs = streamSearchReuseTtlMs(
                completions = session.progress.value.completions,
                pluginsSkipped = session.pluginsSkipped,
                abandoned = session.abandoned,
                parked = session.parkedAtMs != null,
            )
            if (reuseTtlMs != null) {
                val parkedAt = session.parkedAtMs
                session.completedAtMs = if (parkedAt != null) maxOf(epochMs(), parkedAt) else epochMs()
                session.completedTtlMs = reuseTtlMs
            } else {
                sessions.remove(key)
            }
        }
    }

    private fun removeExpiredLocked() {
        val now = epochMs()
        val iterator = sessions.entries.iterator()
        while (iterator.hasNext()) {
            val session = iterator.next().value
            val completedAt = session.completedAtMs ?: continue
            val reuseStartMs = maxOf(completedAt, session.parkedAtMs ?: completedAt)
            if (now - reuseStartMs >= session.completedTtlMs) {
                iterator.remove()
                session.cancel()
            }
        }
    }

    /** Another profile's searches, and searches for the same episode with an older source setup, are dropped. */
    private fun removeObsoleteLocked(requested: StreamSearchKey) {
        val iterator = sessions.entries.iterator()
        while (iterator.hasNext()) {
            val (existing, session) = iterator.next()
            val otherProfile = existing.profileId != requested.profileId
            val sameEpisode = existing.type == requested.type &&
                existing.videoId == requested.videoId &&
                existing.season == requested.season &&
                existing.episode == requested.episode
            if (otherProfile || (sameEpisode && existing.sourceConfiguration != requested.sourceConfiguration)) {
                iterator.remove()
                session.cancel()
            }
        }
    }

    private fun trimLocked() {
        while (sessions.size > MAX_SESSIONS) {
            val oldest = sessions.entries.iterator()
            if (!oldest.hasNext()) return
            val session = oldest.next().value
            oldest.remove()
            session.cancel()
        }
    }

    private fun Session.cancel() {
        invalidated = true
        progress.update { it.copy(isComplete = true) }
        job?.cancel()
    }
}

/** Queries every addon, server and plugin scraper of [targets] in parallel and reports each result. */
private fun CoroutineScope.launchStreamSearchTasks(
    targets: StreamSearchTargets,
    forceRefresh: Boolean,
    skipPlugins: () -> Boolean,
    onCompletion: (StreamLoadCompletion) -> Unit,
) {
    val log = Logger.withTag("StreamSearch")
    val pluginSlots = PluginScraperSlots(PluginScrapingSettings.concurrency())
    targets.streamAddons.forEach { addon ->
        launch {
            val url = buildAddonResourceUrl(
                manifestUrl = addon.manifest.transportUrl,
                resource = "stream",
                type = targets.type,
                id = addon.streamVideoId.ifBlank { targets.videoId },
            )
            val startedAt = TimeSource.Monotonic.markNow()
            log.d { "Fetching streams from: $url" }
            InAppLogger.info(
                "Streams/AddonFetch",
                "Fetching streams addon=${addon.addonName} addonId=${addon.addonId} url=${InAppLogger.redactUrl(url)}",
            )
            val group = runCatchingUnlessCancelled {
                val payload = fetchAddonResponseText(url = url, forceRefresh = forceRefresh)
                StreamParser.parse(
                    payload = payload,
                    addonName = addon.addonName,
                    addonId = addon.addonId,
                    addonLogo = addon.manifest.logoUrl,
                )
            }.fold(
                onSuccess = { streams ->
                    log.d { "Got ${streams.size} streams from ${addon.addonName}" }
                    InAppLogger.info("Streams/AddonFetch", "Loaded streams addon=${addon.addonName} count=${streams.size} elapsedMs=${startedAt.elapsedNow().inWholeMilliseconds}")
                    AddonStreamGroup(addon.addonName, addon.addonId, streams, isLoading = false)
                },
                onFailure = { error ->
                    log.w(error) { "Failed to fetch streams from ${addon.addonName}" }
                    InAppLogger.warn("Streams/AddonFetch", "Failed addon=${addon.addonName} elapsedMs=${startedAt.elapsedNow().inWholeMilliseconds} error=${InAppLogger.throwableSummary(error)}", error)
                    AddonStreamGroup(addon.addonName, addon.addonId, emptyList(), isLoading = false, error = error.message)
                },
            )
            onCompletion(StreamLoadCompletion.Addon(group.withDebridAvailability()))
        }
    }

    targets.serverSources.forEach { source ->
        launch { onCompletion(StreamLoadCompletion.Addon(source.load())) }
    }

    targets.usenetSource?.let { source ->
        // Each update replaces the group; it stays loading until every indexer answered.
        launch { source.search().collect { group -> onCompletion(StreamLoadCompletion.Addon(group)) } }
    }

    targets.pluginProviderGroups.forEach { providerGroup ->
        providerGroup.scrapers.forEach { scraper ->
            launch {
                InAppLogger.info(
                    "Streams/PluginFetch",
                    "Executing scraper=${scraper.name} provider=${providerGroup.addonName} type=${targets.type} id=${targets.videoId} season=${targets.season ?: -1} episode=${targets.episode ?: -1}",
                )
                // One scraper throwing outside its Result (mapping, string lookup) must not cancel
                // the coroutineScope siblings: that took every addon result down with it (#3000).
                val completion = runCatchingUnlessCancelled {
                    pluginSlots.withSlot {
                        if (skipPlugins()) {
                            return@withSlot StreamLoadCompletion.PluginScraper(
                                addonId = providerGroup.addonId,
                                streams = emptyList(),
                                error = null,
                            )
                        }
                        PluginRepository.executeScraper(
                            scraper = scraper,
                            tmdbId = pluginContentId(
                                videoId = targets.videoId,
                                season = targets.season,
                                episode = targets.episode,
                            ),
                            mediaType = targets.type,
                            season = targets.season,
                            episode = targets.episode,
                        ).fold(
                            onSuccess = { results ->
                                InAppLogger.info("Streams/PluginFetch", "Scraper loaded scraper=${scraper.name} provider=${providerGroup.addonName} count=${results.size}")
                                StreamLoadCompletion.PluginScraper(
                                    addonId = providerGroup.addonId,
                                    streams = results.map { result ->
                                        result.toStreamItem(
                                            scraper = scraper,
                                            addonName = providerGroup.addonName,
                                            addonId = providerGroup.addonId,
                                            includeScraperNameInSubtitle = false,
                                        )
                                    },
                                    error = null,
                                )
                            },
                            onFailure = { error ->
                                log.w(error) { "Plugin scraper failed: ${scraper.name}" }
                                InAppLogger.warn("Streams/PluginFetch", "Scraper failed scraper=${scraper.name} provider=${providerGroup.addonName} error=${InAppLogger.throwableSummary(error)}", error)
                                StreamLoadCompletion.PluginScraper(
                                    addonId = providerGroup.addonId,
                                    streams = emptyList(),
                                    error = error.message ?: getString(Res.string.streams_failed_to_load_scraper, scraper.name),
                                )
                            },
                        )
                    }
                }.getOrElse { error ->
                    InAppLogger.warn("Streams/PluginFetch", "Scraper crashed scraper=${scraper.name} provider=${providerGroup.addonName} error=${InAppLogger.throwableSummary(error)}", error)
                    StreamLoadCompletion.PluginScraper(
                        addonId = providerGroup.addonId,
                        streams = emptyList(),
                        error = error.message,
                    )
                }
                onCompletion(completion)
            }
        }
    }
}

/**
 * Checks which torrents of an installed addon are cached with the debrid service, once per search
 * as on TV, so every screen joining the search gets the checked streams instead of asking again.
 * A failed check leaves the streams unchecked rather than ending the whole search.
 */
private suspend fun AddonStreamGroup.withDebridAvailability(): AddonStreamGroup {
    if (streams.isEmpty()) return this
    val eligibleGroupIds = setOf(addonId)
    if (!LocalDebridAvailabilityService.hasPendingCacheCheck(listOf(this), eligibleGroupIds)) return this
    val checking = LocalDebridAvailabilityService.markChecking(listOf(this), eligibleGroupIds).firstOrNull() ?: this
    return runCatchingUnlessCancelled {
        LocalDebridAvailabilityService.annotateCachedAvailability(listOf(checking), eligibleGroupIds).firstOrNull()
    }.getOrNull() ?: this
}

/** Ends the loading state of sources a dropped search never reported. */
internal fun StreamsUiState.withoutPendingGroups(): StreamsUiState {
    if (groups.none { it.isLoading } && !isAnyLoading) return this
    val settled = groups.map { group -> if (group.isLoading) group.copy(isLoading = false) else group }
    return copy(
        groups = settled,
        isAnyLoading = false,
        emptyStateReason = settled.toEmptyStateReason(anyLoading = false),
    )
}

/** How long a clean, finished source search is reused instead of querying the addons again. */
internal const val STREAM_SEARCH_COMPLETED_TTL_MS = 15 * 60 * 1_000L

/**
 * Short reuse for a search that answered but may be missing something: a genuinely empty
 * result (every source answered, none had the title) or a partial one (some sources, another
 * errored or timed out). Long enough to not hammer the addons on every screen entry, short
 * enough that a source that was only slow comes back on its own.
 */
internal const val STREAM_SEARCH_SHORT_TTL_MS = 2 * 60 * 1_000L

/**
 * How long a finished search may be reused, or null when it must not be kept at all.
 * An empty result caused by an error or timeout is never kept: the next request searches
 * again instead of showing a cached "no sources". A search whose plugins were skipped, or
 * that nobody was waiting for anymore, is likewise dropped.
 */
internal fun streamSearchReuseTtlMs(
    completions: List<StreamLoadCompletion>,
    pluginsSkipped: Boolean,
    abandoned: Boolean,
    parked: Boolean = false,
): Long? {
    val hasResults = completions.any { completion ->
        when (completion) {
            is StreamLoadCompletion.Addon -> completion.group.streams.isNotEmpty()
            is StreamLoadCompletion.PluginScraper -> completion.streams.isNotEmpty()
        }
    }
    // Parked for playback: what was already found is kept for the full TTL
    // (counted from the parking) even when plugin scrapers were skipped to
    // protect playback or nobody was subscribed anymore. An empty parked
    // result still follows the normal rule below, so an errored empty
    // search is retried instead of shown as "no sources".
    if (parked && hasResults) return STREAM_SEARCH_COMPLETED_TTL_MS
    if (pluginsSkipped || abandoned) return null
    val hasError = completions.any { completion ->
        when (completion) {
            is StreamLoadCompletion.Addon -> !completion.group.error.isNullOrBlank()
            is StreamLoadCompletion.PluginScraper -> !completion.error.isNullOrBlank()
        }
    }
    return when {
        hasResults && !hasError -> STREAM_SEARCH_COMPLETED_TTL_MS
        hasResults || !hasError -> STREAM_SEARCH_SHORT_TTL_MS
        else -> null
    }
}

/**
 * Whether the result a screen already holds for a title can be shown again instead of
 * searching again. Same rule as [streamSearchReuseTtlMs], from the screen's side: a search
 * still running is joined, an empty result with an error is never reused, a genuinely empty
 * or partial one only briefly, and a clean one for [STREAM_SEARCH_COMPLETED_TTL_MS] (addon
 * links expire). A state that never came from a search (embedded/downloaded streams, or
 * "no addons installed") is reused only while it actually has streams, so installing an
 * addon and coming back searches instead of repeating the old empty state.
 */
internal fun StreamsUiState.isReusableStreamSearch(nowMs: Long): Boolean {
    if (isAnyLoading) return true
    val finishedAtMs = searchFinishedAtMs ?: return hasAnyStreams
    if (!hasAnyStreams && searchHadError) return false
    val ttlMs = if (searchHadError || !hasAnyStreams) {
        STREAM_SEARCH_SHORT_TTL_MS
    } else {
        STREAM_SEARCH_COMPLETED_TTL_MS
    }
    return nowMs - finishedAtMs < ttlMs
}

/**
 * Shares one in-flight search between identical requests: the second caller waits for the
 * first one's result instead of starting another round on the addons/plugins. Nothing is
 * kept once the search finishes, so an empty or failed result is never cached here.
 * Cancelling one caller does not cancel the shared search for the others.
 */
internal class SharedInFlightSearches<K, T> {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private val inFlight = mutableMapOf<K, Deferred<T>>()

    suspend fun share(key: K, search: suspend () -> T): T {
        val deferred = mutex.withLock {
            inFlight[key] ?: scope.async { search() }.also { inFlight[key] = it }
        }
        try {
            return deferred.await()
        } finally {
            if (deferred.isCompleted) {
                mutex.withLock {
                    if (inFlight[key] === deferred) inFlight.remove(key)
                }
            }
        }
    }
}
