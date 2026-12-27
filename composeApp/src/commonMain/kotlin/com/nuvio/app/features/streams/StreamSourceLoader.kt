package com.nuvio.app.features.streams

import co.touchlab.kermit.Logger
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.features.addons.AddonHealthKind
import com.nuvio.app.features.addons.AddonHealthRepository
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.addons.fetchAddonResponseText
import com.nuvio.app.features.debrid.DebridSettings
import com.nuvio.app.features.debrid.DebridSettingsRepository
import com.nuvio.app.features.debrid.DebridStreamPresentation
import com.nuvio.app.features.debrid.LocalDebridAvailabilityService
import com.nuvio.app.features.plugins.PluginRepository
import com.nuvio.app.features.plugins.PluginScraper
import com.nuvio.app.features.plugins.PluginsUiState
import com.nuvio.app.features.plugins.pluginContentId
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.servers.ServerStreamSource
import com.nuvio.app.features.servers.ServerStreams
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.streams_failed_to_load_scraper
import kotlin.time.TimeSource
import org.jetbrains.compose.resources.getString

internal data class StreamSourceTargets(
    val serverSources: List<ServerStreamSource>,
    val streamAddons: List<InstalledStreamAddonTarget>,
    val pluginProviderGroups: List<PluginProviderGroup>,
    val preferredGroupIds: Set<String>,
    val installedAddonOrder: List<String>,
    val streamAddonIds: Set<String>,
    /** Enabled addons before filtering by stream support; zero means none are installed. */
    val enabledAddonCount: Int,
    val pluginScraperCount: Int,
)

/** One place streams can come from, and how to load its group. */
private class StreamSource(
    val addonName: String,
    val addonId: String,
    /** Identifies this exact source in a shared search, so different setups never join. */
    val sourceKey: String,
    val load: suspend () -> AddonStreamGroup,
)

internal object StreamSourceLoader {
    const val EMBEDDED_ADDON_ID = "embedded"

    /** Wraps a title's embedded streams as one group; [streams] must not be empty. */
    fun embeddedStreamGroup(streams: List<StreamItem>): AddonStreamGroup =
        AddonStreamGroup(addonName = streams.first().addonName, addonId = EMBEDDED_ADDON_ID, streams = streams, isLoading = false)

    private val log = Logger.withTag("StreamSourceLoader")

    /** Identical download searches running at the same time share one round on the sources. */
    private val inFlightLoads = SharedInFlightSearches<String, List<StreamItem>>()

    fun resolveTargets(
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?,
        forceRefresh: Boolean = false,
        pluginUiState: PluginsUiState = if (AppFeaturePolicy.pluginsEnabled) {
            PluginRepository.initialize()
            PluginRepository.uiState.value
        } else {
            PluginsUiState(pluginsEnabled = false)
        },
    ): StreamSourceTargets {
        val isNativeServerRequest = ServerStreams.isNativeRequest(videoId)
        val serverSources = ServerStreams.sources(type, videoId, season, episode, forceRefresh)
        val preferredGroupIds = serverSources.filter { it.preferred }.mapTo(mutableSetOf()) { it.addonId }
        val installedAddons = if (isNativeServerRequest) emptyList() else AddonRepository.uiState.value.addons.enabledAddons()
        val pluginScrapers = if (AppFeaturePolicy.pluginsEnabled && !isNativeServerRequest) {
            PluginRepository.getEnabledScrapersForType(type)
        } else {
            emptyList()
        }
        val pluginProviderGroups = pluginScrapers.toPluginProviderGroups(
            repositories = pluginUiState.repositories,
            groupByRepository = pluginUiState.groupStreamsByRepository,
        )

        val alternateStreamVideoId = resolveAlternateStreamVideoId(
            type = type,
            videoId = videoId,
        )
        val streamAddons = installedAddons.mapNotNull { addon ->
            val manifest = addon.manifest ?: return@mapNotNull null
            val streamVideoId = manifest.streamRequestVideoId(
                type = type,
                videoId = videoId,
                alternateVideoId = alternateStreamVideoId,
            ) ?: return@mapNotNull null

            InstalledStreamAddonTarget(
                addonName = addon.displayTitle.ifBlank { manifest.name },
                addonId = addon.streamAddonInstanceId(manifest.id),
                manifest = manifest,
                streamVideoId = streamVideoId,
            )
        }

        val installedAddonOrder = streamAddons.map { it.addonName }
        val installedAddonIds = streamAddons.map { it.addonId }.toSet()

        return StreamSourceTargets(
            serverSources = serverSources,
            streamAddons = streamAddons,
            pluginProviderGroups = pluginProviderGroups,
            preferredGroupIds = preferredGroupIds,
            installedAddonOrder = installedAddonOrder,
            streamAddonIds = installedAddonIds,
            enabledAddonCount = installedAddons.size,
            pluginScraperCount = pluginScrapers.size,
        )
    }

    suspend fun fetchAddonGroup(
        addon: InstalledStreamAddonTarget,
        type: String,
        videoId: String,
        forceRefresh: Boolean,
    ): AddonStreamGroup {
        val url = buildAddonResourceUrl(
            manifestUrl = addon.manifest.transportUrl,
            resource = "stream",
            type = type,
            id = videoId,
        )
        val displayName = addon.addonName
        val startedAt = TimeSource.Monotonic.markNow()
        InAppLogger.info(
            "Streams/AddonFetch",
            "Fetching streams addon=$displayName addonId=${addon.addonId} url=${InAppLogger.redactUrl(url)}",
        )
        return runCatchingUnlessCancelled {
            val payload = fetchAddonResponseText(
                url = url,
                forceRefresh = forceRefresh,
            )
            StreamParser.parse(
                payload = payload,
                addonName = displayName,
                addonId = addon.addonId,
                addonLogo = addon.manifest.logoUrl,
            )
        }.fold(
            onSuccess = { streams ->
                val elapsedMs = startedAt.elapsedNow().inWholeMilliseconds
                if (streams.isEmpty()) {
                    AddonHealthRepository.recordNoStream(
                        manifestUrl = addon.manifest.transportUrl,
                        responseMs = elapsedMs,
                    )
                } else {
                    AddonHealthRepository.recordSuccess(
                        manifestUrl = addon.manifest.transportUrl,
                        kind = AddonHealthKind.STREAM,
                        responseMs = elapsedMs,
                    )
                }
                InAppLogger.info("Streams/AddonFetch", "Loaded streams addon=$displayName count=${streams.size} elapsedMs=$elapsedMs")
                AddonStreamGroup(
                    addonName = displayName,
                    addonId = addon.addonId,
                    streams = streams,
                    isLoading = false,
                )
            },
            onFailure = { err ->
                val elapsedMs = startedAt.elapsedNow().inWholeMilliseconds
                if (err !is CancellationException) {
                    AddonHealthRepository.recordFailure(
                        manifestUrl = addon.manifest.transportUrl,
                        kind = AddonHealthKind.STREAM,
                        error = err,
                        responseMs = elapsedMs,
                    )
                }
                InAppLogger.warn("Streams/AddonFetch", "Failed addon=$displayName elapsedMs=$elapsedMs error=${InAppLogger.throwableSummary(err)}", err)
                AddonStreamGroup(
                    addonName = displayName,
                    addonId = addon.addonId,
                    streams = emptyList(),
                    isLoading = false,
                    error = err.message,
                )
            },
        )
    }

    suspend fun executePluginScraper(
        scraper: PluginScraper,
        providerGroup: PluginProviderGroup,
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?,
        includeScraperNameInSubtitle: Boolean = false,
    ): StreamLoadCompletion.PluginScraper {
        val startedAt = TimeSource.Monotonic.markNow()
        InAppLogger.info(
            "Streams/PluginFetch",
            "Executing scraper=${scraper.name} provider=${providerGroup.addonName} type=$type id=$videoId season=${season ?: -1} episode=${episode ?: -1}",
        )
        return PluginRepository.executeScraper(
            scraper = scraper,
            tmdbId = pluginContentId(
                videoId = videoId,
                season = season,
                episode = episode,
            ),
            mediaType = type,
            season = season,
            episode = episode,
        ).fold(
            onSuccess = { results ->
                InAppLogger.info("Streams/PluginFetch", "Scraper loaded scraper=${scraper.name} provider=${providerGroup.addonName} count=${results.size} elapsedMs=${startedAt.elapsedNow().inWholeMilliseconds}")
                StreamLoadCompletion.PluginScraper(
                    addonId = providerGroup.addonId,
                    streams = results.map { result ->
                        result.toStreamItem(
                            scraper = scraper,
                            addonName = providerGroup.addonName,
                            addonId = providerGroup.addonId,
                            includeScraperNameInSubtitle = includeScraperNameInSubtitle,
                        )
                    },
                    error = null,
                )
            },
            onFailure = { error ->
                InAppLogger.warn("Streams/PluginFetch", "Scraper failed scraper=${scraper.name} provider=${providerGroup.addonName} elapsedMs=${startedAt.elapsedNow().inWholeMilliseconds} error=${InAppLogger.throwableSummary(error)}", error)
                StreamLoadCompletion.PluginScraper(
                    addonId = providerGroup.addonId,
                    streams = emptyList(),
                    error = error.message ?: getString(Res.string.streams_failed_to_load_scraper, scraper.name),
                )
            },
        )
    }

    fun presentStreamGroup(
        group: AddonStreamGroup,
        streamBadgeRules: StreamBadgeRules,
        debridSettings: DebridSettings,
    ): AddonStreamGroup {
        val badgeGroup = StreamBadgePresentation.apply(
            groups = listOf(group),
            rules = streamBadgeRules,
        ).firstOrNull() ?: group
        return DebridStreamPresentation.apply(
            groups = listOf(badgeGroup),
            settings = debridSettings,
        ).firstOrNull() ?: badgeGroup
    }

    suspend fun checkDebridCache(
        group: AddonStreamGroup,
        eligibleGroupIds: Set<String>,
    ): AddonStreamGroup {
        if (group.addonId !in eligibleGroupIds || group.streams.isEmpty()) {
            return group
        }

        return LocalDebridAvailabilityService.checkCachedAvailability(group, eligibleGroupIds)
    }

    private fun failedGroup(addonName: String, addonId: String, error: Throwable) = AddonStreamGroup(
        addonName = addonName,
        addonId = addonId,
        streams = emptyList(),
        isLoading = false,
        error = error.message,
    )

    /**
     * Loads every source's streams for one title and returns them in display order. Sources that
     * haven't answered within [timeoutMs] are left out. An identical search already running
     * (same profile, title, episode, timeout and source setup, filters included) is joined
     * instead of querying every addon and plugin again; nothing is cached once it finishes,
     * so an empty result caused by a timeout is searched again next time.
     */
    suspend fun loadStreams(
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?,
        embeddedStreams: List<StreamItem>,
        timeoutMs: Long,
        includeAddon: (addonName: String) -> Boolean = { true },
        includePlugin: (scraperName: String) -> Boolean = { true },
    ): List<StreamItem> {
        val streamBadgeRules = StreamBadgeSettingsRepository.snapshot()
        val debridSettings = DebridSettingsRepository.snapshot()
        fun present(group: AddonStreamGroup) = presentStreamGroup(group, streamBadgeRules, debridSettings)

        if (embeddedStreams.isNotEmpty()) {
            val group = embeddedStreamGroup(embeddedStreams)
            return present(group).streams
        }

        val targets = resolveTargets(type = type, videoId = videoId, season = season, episode = episode)
        val sources =
            targets.streamAddons.filter { includeAddon(it.addonName) }.map { addon ->
                StreamSource(
                    addonName = addon.addonName,
                    addonId = addon.addonId,
                    sourceKey = "addon:${addon.addonId}:${addon.streamVideoId}",
                ) {
                    val group = fetchAddonGroup(
                        addon,
                        type,
                        addon.streamVideoId.ifBlank { videoId },
                        forceRefresh = false,
                    )
                    checkDebridCache(group, targets.streamAddonIds)
                }
            } + targets.pluginProviderGroups.flatMap { providerGroup ->
                providerGroup.scrapers.filter { includePlugin(it.name) }.map { scraper ->
                    StreamSource(
                        addonName = providerGroup.addonName,
                        addonId = providerGroup.addonId,
                        sourceKey = "plugin:${scraper.id}",
                    ) {
                        val completion = executePluginScraper(scraper, providerGroup, type, videoId, season, episode)
                        AddonStreamGroup(
                            addonName = providerGroup.addonName,
                            addonId = providerGroup.addonId,
                            streams = completion.streams.sortedForGroupedDisplay(),
                            isLoading = false,
                        )
                    }
                }
            } + targets.serverSources.filter { includeAddon(it.addonName) }.map { source ->
                StreamSource(
                    addonName = source.addonName,
                    addonId = source.addonId,
                    sourceKey = "server:${source.addonId}",
                ) { source.load() }
            }
        if (sources.isEmpty()) return emptyList()

        val searchKey = buildList {
            add("profile:${ProfileRepository.activeProfileId}")
            add("title:$type:$videoId:$season:$episode")
            add("timeout:$timeoutMs")
            add("debrid:${LocalDebridAvailabilityService.cacheCheckConfiguration()}")
            sources.forEach { add(it.sourceKey) }
        }.joinToString("|")
        return inFlightLoads.share(searchKey) {
            loadSources(sources = sources, targets = targets, timeoutMs = timeoutMs, present = ::present)
        }
    }

    private suspend fun loadSources(
        sources: List<StreamSource>,
        targets: StreamSourceTargets,
        timeoutMs: Long,
        present: (AddonStreamGroup) -> AddonStreamGroup,
    ): List<StreamItem> {
        val results = Channel<Pair<Int, AddonStreamGroup>>(Channel.UNLIMITED)
        val arrivedByIndex = mutableMapOf<Int, AddonStreamGroup>()
        val loadScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            sources.forEachIndexed { index, source ->
                loadScope.launch {
                    val group = try {
                        present(source.load())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        failedGroup(source.addonName, source.addonId, e)
                    }
                    results.send(index to group)
                }
            }
            withTimeoutOrNull(timeoutMs) {
                repeat(sources.size) {
                    val (index, group) = results.receive()
                    arrivedByIndex[index] = group
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            log.w(e) { "Stream loading error: ${e.message}" }
        } finally {
            loadScope.cancel()
        }

        val arrivedGroups = sources.indices
            .mapNotNull { arrivedByIndex[it] }
            .groupBy { it.addonId }
            .values
            .map { groups ->
                if (groups.size == 1) {
                    groups.first()
                } else {
                    groups.first().copy(streams = groups.flatMap { it.streams }.sortedForGroupedDisplay())
                }
            }
        return StreamAutoPlaySelector.orderAddonStreams(
            groups = arrivedGroups,
            installedOrder = targets.installedAddonOrder,
            preferredGroupIds = targets.preferredGroupIds,
        ).flatMap { it.streams }
    }
}
