package com.nuvio.app.features.streams

import com.nuvio.app.features.cloud.CloudStreamSource
import nuvio.composeapp.generated.resources.cloud_stream_source
import co.touchlab.kermit.Logger
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.debrid.DirectDebridStreamPreparer
import com.nuvio.app.features.debrid.DebridSettingsRepository
import com.nuvio.app.features.debrid.DebridStreamPresentation
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.downloads.DownloadsRepository
import com.nuvio.app.features.downloads.DownloadSubtitles
import com.nuvio.app.features.downloads.displayTitle
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.plugins.PluginRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.plugins.PluginsUiState
import com.nuvio.app.features.servers.ServerStreams
import com.nuvio.app.features.usenet.BuiltInUsenetOrder
import com.nuvio.app.features.usenet.UsenetPlayback
import com.nuvio.app.features.usenet.UsenetRepository
import com.nuvio.app.features.usenet.UsenetStreamSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString

object StreamsRepository {
    private val log = Logger.withTag("StreamsRepo")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _uiState = MutableStateFlow(StreamsUiState())
    val uiState: StateFlow<StreamsUiState> = _uiState.asStateFlow()

    private var activeJob: Job? = null
    private var activeRequestKey: String? = null
    private var deferredBadges: DeferredStreamBadges? = null

    // Play direto (Lote 2, Frente 1): token da busca em que a pessoa
    // apertou "Escolher fonte" na tela de carregamento — a escolha
    // automática não pode fechar depois disso nesta busca.
    private var directAutoPlayCancelledToken: String? = null

    // Sondagem precisa (Frente 2): token em que a pessoa apertou
    // "Usar a melhor agora" — para de esperar e escolhe com o que tem.
    private var preciseProbeSkipToken: String? = null

    init {
        // A release that just failed for good, or played, is relabelled and moved in the list on screen.
        scope.launch {
            UsenetPlayback.outcomeChanges.drop(1).collect {
                _uiState.update { current ->
                    val groups = UsenetPlayback.arrangeOutcomes(current.groups)
                    if (groups === current.groups) current else current.copy(groups = groups)
                }
            }
        }
    }

    fun requestToken(
        type: String,
        videoId: String,
        season: Int? = null,
        episode: Int? = null,
        manualSelection: Boolean = false,
    ): String =
        "$type::$videoId::$season::$episode::$manualSelection"

    fun load(type: String, videoId: String, parentMetaId: String? = null, season: Int? = null, episode: Int? = null, manualSelection: Boolean = false) {
        PluginRepository.setLocalPluginSearchPaused(false)
        load(
            type = type,
            videoId = videoId,
            parentMetaId = parentMetaId,
            season = season,
            episode = episode,
            manualSelection = manualSelection,
            forceRefresh = false,
        )
    }

    fun reload(type: String, videoId: String, parentMetaId: String? = null, season: Int? = null, episode: Int? = null, manualSelection: Boolean = false) {
        PluginRepository.setLocalPluginSearchPaused(false)
        load(
            type = type,
            videoId = videoId,
            parentMetaId = parentMetaId,
            season = season,
            episode = episode,
            manualSelection = manualSelection,
            forceRefresh = true,
        )
    }

    private fun load(type: String, videoId: String, parentMetaId: String?, season: Int?, episode: Int?, manualSelection: Boolean, forceRefresh: Boolean) {
        val pluginUiState = if (AppFeaturePolicy.pluginsEnabled) {
            PluginRepository.initialize()
            PluginRepository.uiState.value
        } else {
            PluginsUiState(pluginsEnabled = false)
        }
        val requestToken = requestToken(
            type = type,
            videoId = videoId,
            season = season,
            episode = episode,
            manualSelection = manualSelection,
        )
        val requestKey = "$requestToken::profile=${ProfileRepository.activeProfileId}" +
            "::pluginsGrouped=${pluginUiState.groupStreamsByRepository}"
        val currentState = _uiState.value
        // Voltou pra tocar o mesmo título depois de ter escolhido a lista
        // na mão: a opção do perfil volta a mandar (não fica preso na
        // lista). Reload explícito da lista (forceRefresh) mantém a
        // escolha manual desta busca.
        val returningAfterManualChoice = !forceRefresh && !manualSelection &&
            directAutoPlayCancelledToken == requestToken
        if (returningAfterManualChoice) {
            directAutoPlayCancelledToken = null
            preciseProbeSkipToken = null
        }
        if (
            !forceRefresh &&
            !returningAfterManualChoice &&
            activeRequestKey == requestKey &&
            currentState.isReusableStreamSearch(epochMs())
        ) {
            log.d { "Skipping stream reload for unchanged request type=$type id=$videoId" }
            // Playback paused the badges of the streams shown; back on the list, they carry on.
            deferredBadges?.resume()
            return
        }

        activeRequestKey = requestKey
        activeJob?.cancel()
        deferredBadges?.cancel()
        deferredBadges = null
        _uiState.value = StreamsUiState(requestToken = requestToken)

        PlayerSettingsRepository.ensureLoaded()
        val playerSettings = PlayerSettingsRepository.uiState.value
        val debridSettings = DebridSettingsRepository.snapshot()
        val streamBadgeRules = StreamBadgeSettingsRepository.snapshot()
        InAppLogger.info(
            "Streams/StreamsRepository",
            "Loading streams type=$type id=$videoId season=${season ?: -1} episode=${episode ?: -1} " +
                "manual=$manualSelection force=$forceRefresh",
        )
        val autoPlayMode = playerSettings.streamAutoPlayMode
        val smartSettings = SmartStreamSettingsRepository.state.value
        // Play direto (Lote 2, Frente 1): "Reproduzir automaticamente"
        // força a escolha inteligente (teto/regras/filtros/ordenação do
        // Lote 1); "Escolher fonte na lista" suprime o autoplay desta
        // busca; sem opção explícita, comportamento atual. Baixado toca
        // antes e não passa por aqui; próximo episódio é outro caminho.
        val directPlaySuppressed = !manualSelection && directPlayListOnly(smartSettings)
        val smartAutoPlay = !manualSelection && !directPlaySuppressed &&
            (smartSettings.autoPlay || smartSettings.directPlayAuto == true)
        // Frente 4: teto/regras do perfil (opt-in, padrão desligado) valem
        // também no autoplay "primeira fonte" — a escolha passa pela mesma
        // ordenação inteligente, sem duplicar seletor. Regex é padrão
        // explícito da pessoa e não é sobrescrito.
        val connectionRulesActive = !manualSelection && !directPlaySuppressed &&
            autoPlayMode != StreamAutoPlayMode.REGEX_MATCH &&
            smartSettings.autoPlayRulesActive(ConnectionSpeedStore.measuredMbps())
        val smartDevice = if (smartAutoPlay || connectionRulesActive) currentSmartDeviceProfile() else null
        val isAutoPlayEnabled = smartAutoPlay || (
            !manualSelection && !directPlaySuppressed && autoPlayMode != StreamAutoPlayMode.MANUAL &&
                !(autoPlayMode == StreamAutoPlayMode.REGEX_MATCH &&
                    !StreamAutoPlayPolicy.isRegexSelectionConfigured(playerSettings.streamAutoPlayRegex))
            )

        // Look up persisted binge group when both settings are enabled
        val persistedBingeGroup = if (
            playerSettings.streamAutoPlayPreferBingeGroup &&
            playerSettings.streamAutoPlayReuseBingeGroup
        ) {
            parentMetaId?.let { BingeGroupCacheRepository.get(it) }
        } else null
        val persistedFilename = if (persistedBingeGroup != null) {
            parentMetaId?.let { BingeGroupCacheRepository.getFilename(it) }
        } else null
        val persistedInfoHash = if (persistedBingeGroup != null) {
            parentMetaId?.let { BingeGroupCacheRepository.getInfoHash(it) }
        } else null

        // Enable direct auto-play flow if normal auto-play is enabled,
        // OR if we have a persisted binge group in MANUAL mode
        val bingeGroupDirectFlow = !manualSelection && !directPlaySuppressed &&
            persistedBingeGroup != null &&
            autoPlayMode == StreamAutoPlayMode.MANUAL
        val isDirectAutoPlayFlow = isAutoPlayEnabled || bingeGroupDirectFlow

        if (isDirectAutoPlayFlow) {
            _uiState.value = StreamsUiState(
                requestToken = requestToken,
                isDirectAutoPlayFlow = true,
                autoPlayDecided = true,
                showDirectAutoPlayOverlay = true,
            )
        }

        val downloadedGroup = findDownloadedStreamGroup(type, videoId, parentMetaId, season, episode)
        val cloudGroup = CloudStreamSource.group(type, videoId, parentMetaId, season, episode, runBlocking { getString(Res.string.cloud_stream_source) })
        if (cloudGroup != null && CloudStreamSource.isFocused(videoId, parentMetaId)) {
            val single = cloudGroup.streams.singleOrNull()
            _uiState.value = StreamsUiState(
                requestToken = requestToken,
                groups = listOf(cloudGroup),
                activeAddonIds = setOf(cloudGroup.addonId),
                isAnyLoading = false,
                autoPlayDecided = true,
                autoPlayStream = single,
                isDirectAutoPlayFlow = single != null,
                showDirectAutoPlayOverlay = single != null,
            )
            return
        }

        val embeddedStreams = MetaDetailsRepository.findEmbeddedStreams(videoId)
        if (embeddedStreams.isNotEmpty()) {
            log.d { "Using ${embeddedStreams.size} embedded streams for type=$type id=$videoId" }
            InAppLogger.info("Streams/StreamsRepository", "Using embedded streams count=${embeddedStreams.size} type=$type id=$videoId")
            val group = AddonStreamGroup(
                addonName = embeddedStreams.first().addonName,
                addonId = "embedded",
                streams = embeddedStreams,
                isLoading = false,
            )
            val presentedGroup = StreamBadgePresentation.apply(
                groups = listOf(group),
                rules = streamBadgeRules,
            ).firstOrNull() ?: group
            val finalGroups = listOfNotNull(downloadedGroup, cloudGroup, presentedGroup)
            _uiState.value = StreamsUiState(
                requestToken = requestToken,
                groups = finalGroups,
                autoPlayDecided = true,
                activeAddonIds = finalGroups.map { it.addonId }.toSet(),
                isAnyLoading = false,
            )
            return
        }

        val isNativeServerRequest = ServerStreams.isNativeRequest(videoId)
        val serverSources = ServerStreams.sources(type, videoId, season, episode, forceRefresh, debridSettings)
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
        // Built-in sources are searched on play, so a title can play even with no addon installed.
        val usenetSource = if (isNativeServerRequest) null else UsenetStreamSource.create(type, videoId, season, episode, parentMetaId)

        fun showOnlyDownloadedOrEmpty(reason: StreamsEmptyStateReason, logMessage: String) {
            val localGroups = listOfNotNull(downloadedGroup, cloudGroup)
            _uiState.value = if (localGroups.isNotEmpty()) {
                StreamsUiState(
                    requestToken = requestToken,
                    groups = localGroups,
                    activeAddonIds = localGroups.map { it.addonId }.toSet(),
                    isAnyLoading = false,
                    autoPlayDecided = true,
                )
            } else {
                InAppLogger.warn("Streams/StreamsRepository", logMessage)
                StreamsUiState(
                    requestToken = requestToken,
                    isAnyLoading = false,
                    emptyStateReason = reason,
                    autoPlayDecided = true,
                )
            }
        }

        if (installedAddons.isEmpty() && pluginProviderGroups.isEmpty() && serverSources.isEmpty() && usenetSource == null) {
            showOnlyDownloadedOrEmpty(
                StreamsEmptyStateReason.NoAddonsInstalled,
                "No stream addons or plugin scrapers installed for type=$type id=$videoId",
            )
            return
        }

        val alternateStreamVideoId = resolveAlternateStreamVideoId(
            type = type,
            videoId = videoId,
            parentMetaId = parentMetaId,
        )
        val streamAddons = installedAddons
            .mapNotNull { addon ->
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
                    manifestUrl = addon.manifestUrl,
                    streamVideoId = streamVideoId,
                )
            }

        log.d { "Found ${streamAddons.size} addons for stream type=$type id=$videoId" }
        InAppLogger.info(
            "Streams/StreamsRepository",
            "Found addons=${streamAddons.size} pluginGroups=${pluginProviderGroups.size} pluginScrapers=${pluginScrapers.size} " +
                "for type=$type id=$videoId",
        )

        if (streamAddons.isEmpty() && pluginProviderGroups.isEmpty() && serverSources.isEmpty() && usenetSource == null) {
            showOnlyDownloadedOrEmpty(
                StreamsEmptyStateReason.NoCompatibleAddons,
                "No compatible stream addon/plugin for type=$type id=$videoId",
            )
            return
        }

        // Initialise loading placeholders
        val searchTargets = StreamSearchTargets(
            type = type,
            videoId = videoId,
            season = season,
            episode = episode,
            streamAddons = streamAddons,
            serverSources = serverSources,
            pluginProviderGroups = pluginProviderGroups,
            usenetSource = usenetSource,
        )
        val installedAddonOrder = BuiltInUsenetOrder.sourceOrder(
            addonNames = streamAddons.map { it.addonName },
            addonUrls = streamAddons.map { it.manifestUrl },
            usenetName = usenetSource?.addonName,
            addonsAbove = UsenetRepository.sources().addonsAbove,
        )
        val placeholderGroups = StreamAutoPlaySelector.orderAddonStreams(streamAddons.map { addon ->
            AddonStreamGroup(
                addonName = addon.addonName,
                addonId = addon.addonId,
                streams = emptyList(),
                isLoading = true,
            )
        } + pluginProviderGroups.map { providerGroup ->
            AddonStreamGroup(
                addonName = providerGroup.addonName,
                addonId = providerGroup.addonId,
                streams = emptyList(),
                isLoading = true,
            )
        } + serverSources.map { it.loadingGroup() } + listOfNotNull(usenetSource?.loadingGroup()),
            installedAddonOrder, preferredGroupIds)
        val initialGroups = listOfNotNull(downloadedGroup, cloudGroup) + placeholderGroups
        val isInitiallyLoading = initialGroups.any { it.isLoading }
        _uiState.value = StreamsUiState(
            requestToken = requestToken,
            groups = initialGroups,
            activeAddonIds = initialGroups.map { it.addonId }.toSet(),
            isAnyLoading = isInitiallyLoading,
            emptyStateReason = null,
            isDirectAutoPlayFlow = isDirectAutoPlayFlow,
            autoPlayDecided = true,
            showDirectAutoPlayOverlay = isDirectAutoPlayFlow,
        )

        val badges = DeferredStreamBadges(scope, streamBadgeRules) { matched ->
            _uiState.update { current ->
                val groups = StreamBadgePresentation.merge(current.groups, matched)
                if (groups === current.groups) current else current.copy(groups = groups)
            }
        }
        deferredBadges = badges

        activeJob = scope.launch {
            val pluginRemainingByAddonId = pluginProviderGroups
                .associate { it.addonId to it.scrapers.size }
                .toMutableMap()
            val pluginFirstErrorByAddonId = mutableMapOf<String, String>()
                pluginProviderGroups.sumOf { it.scrapers.size } +
                serverSources.size

            val installedAddonNames = installedAddonOrder.toSet()
            val installedAddonIds = streamAddons.map { it.addonId }.toSet()
            val autoPlayAddonIds = installedAddonIds + listOfNotNull(usenetSource?.addonId)
            var autoSelectTriggered = false
            var timeoutElapsed = false
            var preciseProbeStarted = false
            var preciseProbeDone = false
            fun directAutoPlayCancelled(): Boolean =
                directAutoPlayCancelledToken == requestToken
            val smartRuntime = smartRuntimeSeconds(type, parentMetaId, videoId, season, episode)
            fun smartRanking(): SmartAutoPlayRanking? = smartDevice?.let { device ->
                SmartStreamRanking.rankForAutoPlay(
                    streams = _uiState.value.groups.flatMap { it.streams },
                    settings = smartSettings,
                    device = device,
                    debridEnabled = debridSettings.canResolvePlayableLinks,
                    runtimeSeconds = smartRuntime,
                    preferredBingeGroup = persistedBingeGroup,
                )
            }

            fun smartEvaluation(ranking: SmartAutoPlayRanking): StreamAutoPlayEvaluation {
                val ready = ranking.ranked.map { it.stream }
                return StreamAutoPlayEvaluation(
                    stream = ready.firstOrNull(),
                    readyStreams = ready,
                    onlyHiddenSources = ranking.onlyHidden && ready.isNotEmpty(),
                    capExceeded = ranking.capExceeded,
                    capMbps = ranking.capMbps,
                    weakFallback = ranking.weakFallback,
                )
            }

            fun evaluateAutoPlay(bingeGroupOnly: Boolean = false): StreamAutoPlayEvaluation =
                if ((smartAutoPlay || connectionRulesActive) && !bingeGroupOnly) {
                    smartRanking()?.let(::smartEvaluation) ?: StreamAutoPlayEvaluation()
                } else StreamAutoPlaySelector.evaluateAutoPlayStream(
                    streams = _uiState.value.groups.flatMap { it.streams },
                    mode = autoPlayMode,
                    regexPattern = playerSettings.streamAutoPlayRegex,
                    source = playerSettings.streamAutoPlaySource,
                    installedAddonNames = installedAddonNames,
                    selectedAddons = playerSettings.streamAutoPlaySelectedAddons,
                    selectedPlugins = playerSettings.streamAutoPlaySelectedPlugins,
                    preferredBingeGroup = persistedBingeGroup,
                    preferBingeGroupInSelection = persistedBingeGroup != null,
                    bingeGroupOnly = bingeGroupOnly,
                    debridEnabled = debridSettings.canResolvePlayableLinks,
                    activeResolverProviderId = debridSettings.activeResolverProviderId,
                )

            fun settleAutoPlay(evaluation: StreamAutoPlayEvaluation) {
                if (autoSelectTriggered) return
                // Pessoa apertou "Escolher fonte": a lista manda, a
                // escolha automática não fecha por cima dela.
                if (directAutoPlayCancelled()) return
                autoSelectTriggered = true
                if (evaluation.stream == null &&
                    _uiState.value.groups.any { it.streams.isNotEmpty() }
                ) {
                    // Falha na escolha automática cai pra lista com aviso,
                    // nunca trava na tela de carregamento.
                    scope.launch {
                        NuvioToastController.show(
                            getString(Res.string.direct_play_auto_failed_choose_source),
                        )
                    }
                }
                if (evaluation.onlyHiddenSources && evaluation.stream != null) {
                    // So havia fonte escondida pelos filtros: toca ela, avisando.
                    scope.launch {
                        NuvioToastController.show(getString(Res.string.smart_streams_only_hidden_playing))
                    }
                }
                // Nada coube no teto de Mbps: a menor que serve toca do
                // mesmo jeito (nunca travar sem tocar), com aviso curto.
                val exceededCap = evaluation.capMbps
                if (evaluation.stream != null && evaluation.capExceeded && exceededCap != null) {
                    InAppLogger.info(
                        "Streams/StreamsRepository",
                        "Autoplay cap exceeded capMbps=${formatAutoPlayCapMbps(exceededCap)}; playing smallest that serves",
                    )
                    scope.launch {
                        NuvioToastController.show(
                            getString(
                                Res.string.autoplay_connection_cap_exceeded,
                                formatAutoPlayCapMbps(exceededCap),
                            ),
                        )
                    }
                }
                if (evaluation.stream != null && evaluation.weakFallback) {
                    scope.launch {
                        NuvioToastController.show(
                            getString(Res.string.precise_probe_weak_fallback),
                        )
                    }
                }
                _uiState.update { current ->
                    if (evaluation.stream == null) {
                        current.copy(
                            autoPlayStream = null,
                            autoPlayCandidates = emptyList(),
                            isDirectAutoPlayFlow = false,
                            showDirectAutoPlayOverlay = false,
                            preciseProbeProgress = null,
                        )
                    } else {
                        current.copy(
                            autoPlayStream = evaluation.stream,
                            autoPlayCandidates = evaluation.readyStreams,
                            preciseProbeProgress = null,
                        )
                    }
                }
            }

            /**
             * Fecha a escolha inteligente, sondando antes se a sondagem
             * precisa estiver ligada (Frente 2): mede as primeiras
             * candidatas do ranking vigente (teto fixo de fontes/tempo,
             * progresso no estado, cancelável pela tela) e reordena com
             * qualidade/bitrate reais antes de fechar. Falha, timeout ou
             * cancelar escolhe com o que já tem — nunca trava o play.
             * Candidata que chegar durante a sondagem entra na reordenação
             * final, só não é medida nesta rodada.
             */
            fun settleSmartAutoPlay(ranking: SmartAutoPlayRanking) {
                if (!smartSettings.preciseProbeBeforeAutoPlay || preciseProbeDone ||
                    ranking.ranked.isEmpty()
                ) {
                    settleAutoPlay(smartEvaluation(ranking))
                    return
                }
                if (preciseProbeStarted) return
                val candidates = preciseProbeCandidates(
                    rankedStreams = ranking.ranked.map { it.stream },
                    isProbeable = StreamQualityProbe::isProbeable,
                )
                if (candidates.isEmpty()) {
                    preciseProbeDone = true
                    settleAutoPlay(smartEvaluation(ranking))
                    return
                }
                preciseProbeStarted = true
                InAppLogger.info(
                    "Streams/StreamsRepository",
                    "Precise probe before autoplay candidates=${candidates.size}",
                )
                scope.launch {
                    _uiState.update { current ->
                        if (current.requestToken != requestToken) {
                            current
                        } else {
                            current.copy(
                                preciseProbeProgress = PreciseProbeProgress(
                                    doneSources = 0,
                                    totalSources = candidates.size,
                                ),
                            )
                        }
                    }
                    runCatching {
                        StreamQualityProbe.probePrecisely(
                            streams = candidates,
                            timeoutMs = PRECISE_PROBE_TIMEOUT_MS,
                            onProgress = { done, total ->
                                _uiState.update { current ->
                                    if (current.requestToken != requestToken) {
                                        current
                                    } else {
                                        current.copy(
                                            preciseProbeProgress = PreciseProbeProgress(
                                                doneSources = done,
                                                totalSources = total,
                                            ),
                                        )
                                    }
                                }
                            },
                            isCancelled = {
                                preciseProbeSkipToken == requestToken ||
                                    directAutoPlayCancelled()
                            },
                        )
                    }.onFailure { error ->
                        if (error is kotlinx.coroutines.CancellationException) throw error
                        InAppLogger.warn(
                            "Streams/StreamsRepository",
                            "Precise probe failed; choosing with current ranking",
                        )
                    }
                    preciseProbeDone = true
                    _uiState.update { current ->
                        if (current.requestToken != requestToken) {
                            current
                        } else {
                            current.copy(preciseProbeProgress = null)
                        }
                    }
                    if (directAutoPlayCancelled()) return@launch
                    val reranked = smartRanking()
                    settleAutoPlay(
                        reranked?.let(::smartEvaluation) ?: smartEvaluation(ranking),
                    )
                }
            }

            fun updateAutoPlayAfterStreamsChanged() {
                if (!isDirectAutoPlayFlow || autoSelectTriggered) return
                if (directAutoPlayCancelled()) return
                // Sondagem precisa em andamento fecha a escolha no fim
                // dela; resultado novo não settleia por cima.
                if (preciseProbeStarted && !preciseProbeDone) return

                // Try binge group + filename first (most precise), then infoHash
                if (persistedBingeGroup != null && !timeoutElapsed) {
                    val allStreams = _uiState.value.groups.flatMap { it.streams }
                    // Filename match
                    if (persistedFilename != null) {
                        val nextFilename = run {
                            val extracted = FilenameEpisodeMatcher.extractSeasonEpisode(persistedFilename)
                            if (extracted != null) {
                                FilenameEpisodeMatcher.buildNextFilename(
                                    persistedFilename, extracted.first, extracted.second, season, episode ?: 0
                                ) ?: persistedFilename
                            } else persistedFilename
                        }
                        val bingeAndFilename = allStreams.firstOrNull { stream ->
                            stream.behaviorHints.bingeGroup == persistedBingeGroup &&
                                FilenameEpisodeMatcher.matches(stream.behaviorHints.filename, nextFilename) &&
                                !StreamVisibility.isHidden(stream, smartSettings)
                        }
                        if (bingeAndFilename != null) {
                            settleAutoPlay(StreamAutoPlayEvaluation(bingeAndFilename, allStreams))
                            return
                        }
                    }
                    // InfoHash match (fallback when filename didn't match or was null)
                    if (persistedInfoHash != null) {
                        val bingeAndInfoHash = allStreams.firstOrNull { stream ->
                            stream.behaviorHints.bingeGroup == persistedBingeGroup &&
                                stream.infoHash?.equals(persistedInfoHash, ignoreCase = true) == true &&
                                !StreamVisibility.isHidden(stream, smartSettings)
                        }
                        if (bingeAndInfoHash != null) {
                            settleAutoPlay(StreamAutoPlayEvaluation(bingeAndInfoHash, allStreams))
                            return
                        }
                    }
                }

                if (smartAutoPlay) {
                    val ranking = smartRanking() ?: return
                    val groups = _uiState.value.groups.filterNot { it.isLocalDownload }
                    _uiState.update { current ->
                        current.copy(
                            smartAutoPlaySearch = SmartAutoPlaySearch(
                                loadedSources = groups.count { !it.isLoading },
                                totalSources = groups.size,
                                candidateSummary = ranking.ranked.firstOrNull()?.info?.summary(instantLabel = null),
                            ),
                        )
                    }
                    val allLoaded = groups.none { it.isLoading }
                    when {
                        allLoaded -> settleSmartAutoPlay(ranking)
                        // Frente 2: comecar na primeira que ja serve pro aparelho.
                        // Frente 3: escondida nao settleia cedo; visivel ainda pode chegar.
                        // Sondagem precisa ligada espera as candidatas: o
                        // "primeira que serve" não fecha antes de medir.
                        smartSettings.waitMode == SmartWaitMode.FIRST_GOOD && ranking.goodEnough &&
                            !ranking.onlyHidden &&
                            !smartSettings.preciseProbeBeforeAutoPlay ->
                            settleSmartAutoPlay(ranking)
                        timeoutElapsed && ranking.ranked.isNotEmpty() -> settleSmartAutoPlay(ranking)
                    }
                    return
                }

                val earlyEvaluation = when {
                    timeoutElapsed -> evaluateAutoPlay()
                    // Frente 2: primeira fonte que o seletor aceita ja comeca.
                    smartSettings.waitMode == SmartWaitMode.FIRST_GOOD -> evaluateAutoPlay()
                    persistedBingeGroup != null -> evaluateAutoPlay(bingeGroupOnly = true)
                    else -> null
                }
                // Frente 3: no FIRST_GOOD, fonte escondida nao settleia cedo.
                val earlyIsHiddenOnly = earlyEvaluation?.onlyHiddenSources == true &&
                    !timeoutElapsed &&
                    smartSettings.waitMode == SmartWaitMode.FIRST_GOOD
                if (earlyEvaluation?.stream != null && !earlyIsHiddenOnly) {
                    settleAutoPlay(earlyEvaluation)
                    return
                }

                if (
                    _uiState.value.groups.areAutoPlaySourcesLoaded(
                        source = playerSettings.streamAutoPlaySource,
                        installedAddonIds = autoPlayAddonIds,
                    )
                ) {
                    settleAutoPlay(evaluateAutoPlay())
                }
            }

            fun presentStreamGroup(group: AddonStreamGroup): AddonStreamGroup {
                // Results held from earlier predate releases tried since: label and arrange them again.
                val arrangedGroup = UsenetPlayback.arrangeOutcomes(group)
                val badgeGroup = badges.present(arrangedGroup) { stream ->
                    DebridStreamPresentation.rendersBadges(stream, debridSettings)
                }
                return DebridStreamPresentation.apply(
                    groups = listOf(badgeGroup),
                    settings = debridSettings,
                ).firstOrNull() ?: badgeGroup
            }

            fun publishAddonGroup(group: AddonStreamGroup) {
                _uiState.update { current ->
                    val updated = StreamAutoPlaySelector.orderAddonStreams(
                        groups = current.groups.map { currentGroup ->
                            if (currentGroup.addonId == group.addonId) group else currentGroup
                        },
                        installedOrder = installedAddonOrder,
                        preferredGroupIds = preferredGroupIds,
                    )
                    val anyLoading = updated.any { it.isLoading }
                    current.copy(
                        groups = updated,
                        isAnyLoading = anyLoading,
                        emptyStateReason = updated.toEmptyStateReason(anyLoading),
                    )
                }
                updateAutoPlayAfterStreamsChanged()
            }

            updateAutoPlayAfterStreamsChanged()

            val timeoutJob = if (smartAutoPlay) {
                val timeoutSeconds = playerSettings.streamAutoPlayTimeoutSeconds
                val configuredWaitMs = when {
                    timeoutSeconds <= 0 -> 0L
                    timeoutSeconds == Int.MAX_VALUE -> SMART_AUTOPLAY_UNLIMITED_WAIT_MS
                    else -> timeoutSeconds * 1_000L
                }
                // Frente 2: esperar todos ignora o limite curto (teto 12 s,
                // ou o limite do usuario quando ele e maior).
                val maxWaitMs = if (smartSettings.waitMode == SmartWaitMode.WAIT_ALL) {
                    maxOf(configuredWaitMs, WAIT_ALL_ADDONS_MS)
                } else {
                    configuredWaitMs
                }
                launch {
                    delay(maxWaitMs)
                    timeoutElapsed = true
                    updateAutoPlayAfterStreamsChanged()
                }
            } else if (isDirectAutoPlayFlow) {
                val timeoutSeconds = playerSettings.streamAutoPlayTimeoutSeconds
                val isUnlimitedTimeout = timeoutSeconds == Int.MAX_VALUE
                // Timeout semantics:
                // - 0 (instant): timeoutElapsed immediately, full select on each response
                // - 1-30 (bounded): wait the configured delay, then full select
                // - unlimited (Int.MAX_VALUE): timeoutElapsed immediately, full select on each response,
                //   with 60s hard fallback to stream picker
                val waitAllAddons = smartSettings.waitMode == SmartWaitMode.WAIT_ALL
                if ((timeoutSeconds <= 0 || isUnlimitedTimeout) && !waitAllAddons) {
                    timeoutElapsed = true
                    // For unlimited: launch a hard 60s fallback to dismiss overlay
                    if (isUnlimitedTimeout) {
                        launch {
                            delay(60_000L)
                            if (!autoSelectTriggered) {
                                settleAutoPlay(evaluateAutoPlay())
                            }
                        }
                    } else {
                        null
                    }
                } else {
                    // Bounded timeout (1-30s). Frente 2: esperar todos
                    // estica o teto pra 12 s (instantaneo) ou mantem o do
                    // usuario quando maior; sem limite vira o teto de 60 s.
                    launch {
                        delay(
                            when {
                                isUnlimitedTimeout -> 60_000L
                                waitAllAddons -> maxOf(timeoutSeconds * 1_000L, WAIT_ALL_ADDONS_MS)
                                else -> timeoutSeconds * 1_000L
                            },
                        )
                        timeoutElapsed = true
                        if (!autoSelectTriggered) {
                            val allStreams = _uiState.value.groups.flatMap { it.streams }
                            if (allStreams.isNotEmpty()) {
                                val evaluation = evaluateAutoPlay()
                                if (evaluation.stream != null || !evaluation.hasPendingDebridCandidate) {
                                    settleAutoPlay(evaluation)
                                }
                            }
                        }
                    }
                }
            } else {
                null
            }

            var searchHadError = false
            StreamSearchSessions.search(
                profileId = ProfileRepository.activeProfileId,
                targets = searchTargets,
                forceRefresh = forceRefresh,
            ).collect { completion ->
                when (completion) {
                    is StreamLoadCompletion.Addon -> {
                        val result = completion.group
                        if (!result.error.isNullOrBlank()) searchHadError = true
                        publishAddonGroup(presentStreamGroup(result))
                    }

                    is StreamLoadCompletion.PluginScraper -> {
                        if (!completion.error.isNullOrBlank()) searchHadError = true
                        val remaining = (pluginRemainingByAddonId[completion.addonId] ?: 1) - 1
                        pluginRemainingByAddonId[completion.addonId] = remaining.coerceAtLeast(0)
                        if (!completion.error.isNullOrBlank() && pluginFirstErrorByAddonId[completion.addonId].isNullOrBlank()) {
                            pluginFirstErrorByAddonId[completion.addonId] = completion.error
                        }

                        _uiState.update { current ->
                            val updated = StreamAutoPlaySelector.orderAddonStreams(
                                groups = current.groups.map { group ->
                                    if (group.addonId != completion.addonId) {
                                        group
                                    } else {
                                        val mergedStreams = if (completion.streams.isEmpty()) {
                                            group.streams
                                        } else {
                                            (group.streams + StreamBadgePresentation.applyToStreams(completion.streams, streamBadgeRules))
                                                .sortedForGroupedDisplay()
                                        }
                                        val stillLoading = remaining > 0
                                        val finalError = if (mergedStreams.isEmpty() && !stillLoading) {
                                            pluginFirstErrorByAddonId[completion.addonId]
                                        } else {
                                            null
                                        }
                                        group.copy(
                                            streams = mergedStreams,
                                            isLoading = stillLoading,
                                            error = finalError,
                                        )
                                    }
                                },
                                installedOrder = installedAddonOrder,
                                preferredGroupIds = preferredGroupIds,
                            )
                            val anyLoading = updated.any { it.isLoading }
                            current.copy(
                                groups = updated,
                                isAnyLoading = anyLoading,
                                emptyStateReason = updated.toEmptyStateReason(anyLoading),
                            )
                        }
                        updateAutoPlayAfterStreamsChanged()
                    }

                }
            }

            // A search dropped before it finished leaves its remaining sources without a result.
            // Stamp the outcome so coming back to this title reuses it only while it is fresh
            // enough (an empty result with an error is never reused; see isReusableStreamSearch).
            _uiState.update {
                it.withoutPendingGroups().copy(
                    searchFinishedAtMs = epochMs(),
                    searchHadError = searchHadError,
                )
            }

            launch {
                DirectDebridStreamPreparer.prepare(
                    streams = _uiState.value.groups
                        .filter { it.addonId in installedAddonIds }
                        .flatMap { it.streams },
                    season = season,
                    episode = episode,
                    playerSettings = playerSettings,
                    installedAddonNames = installedAddonNames,
                ) { original, prepared ->
                    _uiState.update { current ->
                        current.copy(
                            groups = DirectDebridStreamPreparer.replacePreparedStream(
                                groups = current.groups,
                                original = original,
                                prepared = prepared,
                                eligibleGroupIds = installedAddonIds,
                            ),
                        )
                    }
                    updateAutoPlayAfterStreamsChanged()
                }
            }

            if (isDirectAutoPlayFlow && !autoSelectTriggered &&
                !(preciseProbeStarted && !preciseProbeDone)
            ) {
                if (smartAutoPlay) {
                    val ranking = smartRanking()
                    if (ranking != null) {
                        settleSmartAutoPlay(ranking)
                    } else {
                        settleAutoPlay(evaluateAutoPlay())
                    }
                } else {
                    settleAutoPlay(evaluateAutoPlay())
                }
            }
            InAppLogger.info(
                "Streams/StreamsRepository",
                "Finished loading streams type=$type id=$videoId groups=${_uiState.value.groups.size} streams=${_uiState.value.groups.sumOf { it.streams.size }}",
            )
            timeoutJob?.cancel()
        }
    }

    fun selectFilter(addonId: String?) {
        _uiState.update { it.copy(selectedFilter = addonId) }
    }

    /**
     * "Escolher fonte" na tela de carregamento do play direto
     * automático (Frente 1): cancela a escolha automática desta busca
     * (inclusive a sondagem precisa) e mostra a lista, que continua
     * carregando. Não muda a preferência do perfil.
     */
    fun chooseSourceManually() {
        val token = _uiState.value.requestToken ?: return
        directAutoPlayCancelledToken = token
        preciseProbeSkipToken = token
        _uiState.update { current ->
            current.copy(
                autoPlayStream = null,
                autoPlayCandidates = emptyList(),
                isDirectAutoPlayFlow = false,
                showDirectAutoPlayOverlay = false,
                preciseProbeProgress = null,
            )
        }
    }

    /**
     * "Usar a melhor agora" durante a sondagem precisa (Frente 2):
     * para de esperar a medição e escolhe com o que já foi medido.
     */
    fun skipPreciseProbe() {
        preciseProbeSkipToken = _uiState.value.requestToken
    }

    fun consumeAutoPlay() {
        activeRequestKey = null
        directAutoPlayCancelledToken = null
        preciseProbeSkipToken = null
        _uiState.update {
            it.copy(
                autoPlayStream = null,
                autoPlayCandidates = emptyList(),
                isDirectAutoPlayFlow = false,
                showDirectAutoPlayOverlay = false,
                preciseProbeProgress = null,
            )
        }
    }

    fun skipAutoPlayStream(stream: StreamItem): Boolean {
        var hasNext = false
        _uiState.update { current ->
            val failedIndex = current.autoPlayCandidates.indexOf(stream)
            val remaining = if (failedIndex >= 0) {
                current.autoPlayCandidates.drop(failedIndex + 1)
            } else {
                current.autoPlayCandidates.drop(1)
            }
            hasNext = remaining.isNotEmpty()
            current.copy(
                autoPlayStream = remaining.firstOrNull(),
                autoPlayCandidates = remaining,
                isDirectAutoPlayFlow = remaining.isNotEmpty(),
                showDirectAutoPlayOverlay = remaining.isNotEmpty(),
                overlayMessage = null,
                preciseProbeProgress = null,
            )
        }
        return hasNext
    }

    fun cancelLoading() {
        PluginRepository.setLocalPluginSearchPaused(true)
        activeJob?.cancel()
        activeJob = null
        // This hands over to playback: badges wait so they don't slow its start.
        deferredBadges?.pause()
        _uiState.update { current ->
            if (!current.isAnyLoading && current.groups.none { it.isLoading }) {
                current
            } else {
                val updatedGroups = current.groups.map { group ->
                    if (group.isLoading) group.copy(isLoading = false) else group
                }
                current.copy(
                    groups = updatedGroups,
                    isAnyLoading = false,
                    emptyStateReason = if (updatedGroups.isEmpty()) {
                        current.emptyStateReason
                    } else {
                        updatedGroups.toEmptyStateReason(anyLoading = false)
                    },
                )
            }
        }
    }

    fun clear() {
        PluginRepository.setLocalPluginSearchPaused(true)
        activeJob?.cancel()
        activeJob = null
        deferredBadges?.cancel()
        deferredBadges = null
        activeRequestKey = null
        directAutoPlayCancelledToken = null
        preciseProbeSkipToken = null
        _uiState.value = StreamsUiState()
    }

    fun setOverlayVisible(visible: Boolean, message: String? = null) {
        _uiState.update { it.copy(showDirectAutoPlayOverlay = visible, overlayMessage = message) }
    }

    private fun findDownloadedStreamGroup(
        type: String,
        videoId: String,
        parentMetaId: String?,
        season: Int?,
        episode: Int?,
    ): AddonStreamGroup? {
        DownloadsRepository.ensureLoaded()
        val downloadedItem = DownloadsRepository.findPlayableDownload(
            parentMetaId = parentMetaId ?: videoId,
            seasonNumber = season,
            episodeNumber = episode,
            videoId = videoId,
        ) ?: return null
        val localUri = DownloadsRepository.playableLocalFileUri(downloadedItem) ?: return null

        val streamTitle = downloadedItem.streamTitle.ifBlank { downloadedItem.displayTitle() }
        val streamSubtitle = downloadedItem.streamSubtitle
            ?: downloadedItem.providerName.takeIf { it.isNotBlank() }
        val streamItem = StreamItem(
            name = streamTitle,
            title = downloadedItem.episodeTitle ?: downloadedItem.title,
            description = streamSubtitle,
            url = localUri,
            // StreamDestination forwards this name to the player as its provider label.
            addonName = runBlocking { getString(Res.string.provider_downloaded) },
            addonId = DOWNLOADED_ADDON_ID,
            streamType = type,
            behaviorHints = StreamBehaviorHints(
                videoSize = downloadedItem.totalBytes?.takeIf { it > 0L } ?: downloadedItem.downloadedBytes,
            ),
            externalSubtitles = DownloadSubtitles.localSubtitles(localUri),
        )
        return AddonStreamGroup(
            addonName = DOWNLOADED_ADDON_ID,
            addonId = DOWNLOADED_ADDON_ID,
            streams = listOf(streamItem),
            isLoading = false,
        )
    }
}

private const val SMART_AUTOPLAY_UNLIMITED_WAIT_MS = 60_000L

/** Teto do modo "esperar todos os addons" (Frente 2), como no Origin. */
private const val WAIT_ALL_ADDONS_MS = 12_000L
