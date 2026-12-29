package com.nuvio.app.features.livetv

import co.touchlab.kermit.Logger
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.player.PlaybackDrm
import com.nuvio.app.features.player.PlaybackDrmRegistry
import com.nuvio.app.features.player.parseKodiDrm
import io.ktor.http.decodeURLQueryComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.random.Random
import kotlin.time.Clock
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_epg_load_failed
import nuvio.composeapp.generated.resources.live_tv_local_playlist_file_missing
import nuvio.composeapp.generated.resources.live_tv_no_channels_found
import nuvio.composeapp.generated.resources.live_tv_playlist_load_failed
import nuvio.composeapp.generated.resources.live_tv_playlist_repair_kept
import org.jetbrains.compose.resources.getString

object LiveTvRepository {
    private val log = Logger.withTag("LiveTvRepository")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _uiState = MutableStateFlow(LiveTvUiState())
    val uiState: StateFlow<LiveTvUiState> = _uiState.asStateFlow()

    private var hasLoaded = false
    private var channelsRequested = false
    private var channelsSignature: String? = null
    private var refreshJob: Job? = null
    private var restoredEpg: LiveTvCachedEpg? = null
    private var epgJob: Job? = null
    private var detectedEpgUrls: List<String> = emptyList()
    private var addonChannels: List<LiveTvChannel> = emptyList()
    // Canais da playlist sem agrupar; uiState.channels e a visao
    // (agrupada ou nao) publicada por publishChannels().
    private var playlistChannelsRaw: List<LiveTvChannel> = emptyList()
    private var addonChannelsLoadedAtMs = 0L
    private var addonChannelsJob: Job? = null
    private var addonCatalogWatcherJob: Job? = null
    // Assinatura dos catalogos de TV ja buscados com sucesso; quando os
    // manifestos chegam (ou o perfil troca) e a assinatura muda, busca
    // de novo sem depender de playlist nem de reabrir a aba.
    private var addonCatalogSignatureLoaded: String? = null
    private val epgGuideCache = mutableMapOf<String, LiveTvCachedEpgGuide>()

    fun ensureLoaded() {
        if (hasLoaded) return
        hasLoaded = true
        val playlists = loadSavedPlaylists()
        _uiState.value = LiveTvUiState(
            playlistUrl = playlists.firstEnabledUrlSource(),
            playlists = playlists,
            stalkerSettings = LiveTvStorage.loadStalkerSettings(),
            xtreamSettings = LiveTvStorage.loadXtreamSettings(),
            favoriteChannelIds = loadFavoriteChannelIds(),
            lastWatchedChannelId = LiveTvStorage.loadLastWatchedChannelId(),
            recentChannelIds = loadRecentChannelIds(),
            isChannelGridEnabled = LiveTvStorage.loadChannelViewMode() == "grid",
            isNavigationEnabled = LiveTvStorage.loadNavigationEnabled() ?: true,
            epgSources = decodeEpgSources(LiveTvStorage.loadEpgSourcesBlob().orEmpty()),
            isEpgAutoDetectEnabled = LiveTvStorage.loadEpgAutoDetectEnabled() ?: true,
            isEpgBrFallbackEnabled = LiveTvStorage.loadEpgBrFallbackEnabled() ?: true,
            epgOverrides = decodeEpgOverrides(LiveTvStorage.loadEpgOverridesBlob().orEmpty()),
            isAddonChannelsEnabled = LiveTvStorage.loadAddonChannelsEnabled() ?: true,
            isGroupDuplicatesEnabled = LiveTvStorage.loadGroupDuplicatesEnabled() ?: true,
            vodSources = decodeLiveTvVodSources(LiveTvStorage.loadVodSourcesBlob().orEmpty()),
            channelOrganizer = decodeLiveTvChannelOrganizer(
                LiveTvStorage.loadChannelOrganizerBlob().orEmpty(),
            ),
            channelSound = decodeLiveTvChannelSound(
                LiveTvStorage.loadChannelSoundBlob().orEmpty(),
            ),
            selectedChannelSourceKey = LiveTvStorage.loadSelectedChannelSourceKey()
                ?.trim()?.takeIf(String::isNotBlank),
        )
        publishNavigationVisibility()
    }

    fun ensureChannelsLoaded() {
        ensureLoaded()
        if (channelsRequested) return
        channelsRequested = true
        val state = _uiState.value
        watchAddonCatalogs()
        refreshAddonChannels(force = false)
        if (!state.hasPlaylist) return
        val signature = liveTvChannelSourceSignature(state)
        _uiState.value = state.copy(isLoading = true, errorMessage = null)
        refreshJob = scope.launch {
            val cachedChannels = withContext(Dispatchers.Default) { LiveTvCacheStore.loadChannels() }
                ?.takeIf { it.signature == signature && it.channels.isNotEmpty() }
            restoredEpg = withContext(Dispatchers.Default) { LiveTvCacheStore.loadEpg() }
            if (cachedChannels != null && liveTvChannelSourceSignature(_uiState.value) == signature) {
                detectedEpgUrls = cachedChannels.epgUrls
                channelsSignature = signature
                playlistChannelsRaw = cachedChannels.channels
                _uiState.value = _uiState.value.copy(isLoading = false, errorMessage = null)
                publishChannels()
                refreshEpg(force = false)
                return@launch
            }
            refresh()
        }
    }

    fun savePlaylistUrl(url: String) {
        ensureLoaded()
        val normalized = url.trim()
        val playlists = if (normalized.isBlank()) {
            emptyList()
        } else {
            listOf(createUrlPlaylist(normalized))
        }
        persistPlaylists(playlists)
        playlistChannelsRaw = emptyList()
        _uiState.value = _uiState.value.copy(
            playlistUrl = playlists.firstEnabledUrlSource(),
            playlists = playlists,
            channels = displayChannels(emptyList(), addonChannels),
            isLoading = false,
            errorMessage = null,
        )
        publishNavigationVisibility()
        if (playlists.isNotEmpty()) {
            refresh()
        }
    }

    fun addPlaylistUrl(url: String) {
        addPlaylistUrl(name = null, url = url)
    }

    fun addPlaylistUrl(name: String?, url: String) {
        ensureLoaded()
        val normalized = url.trim()
        if (normalized.isBlank()) return

        val current = _uiState.value.playlists
        if (current.any { it.type == LiveTvPlaylistType.Url && it.source.equals(normalized, ignoreCase = true) }) {
            return
        }

        val playlists = current + createUrlPlaylist(normalized, name)
        persistPlaylists(playlists)
        _uiState.value = _uiState.value.copy(
            playlistUrl = playlists.firstEnabledUrlSource(),
            playlists = playlists,
            errorMessage = null,
        )
        publishNavigationVisibility()
        refresh()
    }

    fun addLocalPlaylist(fileName: String?, content: String, reference: String? = null) {
        addLocalPlaylist(name = null, fileName = fileName, content = content, reference = reference)
    }

    fun addLocalPlaylist(name: String?, fileName: String?, content: String, reference: String? = null) {
        ensureLoaded()
        val normalizedContent = content.trim()
        if (normalizedContent.isBlank()) return
        val normalizedReference = reference?.trim()?.takeIf(String::isNotBlank)

        val fallbackName = name?.trim()?.takeIf(String::isNotBlank)
            ?: fileName
                ?.let { file -> file.substringBeforeLast('.', missingDelimiterValue = file) }
                ?.trim()
                ?.takeIf(String::isNotBlank)
            ?: "Local playlist"
        // Mesmo arquivo escolhido outra vez: atualiza a lista que ja
        // existe (conteudo + referencia) em vez de duplicar.
        val existing = normalizedReference?.let { ref ->
            _uiState.value.playlists.firstOrNull {
                it.type == LiveTvPlaylistType.LocalFile && it.localFileReference == ref
            }
        }
        val playlist = LiveTvPlaylist(
            id = existing?.id
                ?: stablePlaylistId("local:${fallbackName}:${normalizedContent.hashCode()}:${Random.nextInt()}", _uiState.value.playlists.size),
            name = fallbackName,
            type = LiveTvPlaylistType.LocalFile,
            source = normalizedContent,
            isEnabled = true,
            localFileReference = normalizedReference,
        )
        val playlists = if (existing != null) {
            _uiState.value.playlists.map { if (it.id == existing.id) playlist else it }
        } else {
            _uiState.value.playlists + playlist
        }
        persistPlaylists(playlists)
        _uiState.value = _uiState.value.copy(
            playlistUrl = playlists.firstEnabledUrlSource(),
            playlists = playlists,
            errorMessage = null,
        )
        publishNavigationVisibility()
        refresh()
    }

    fun updatePlaylist(playlistId: String, name: String, source: String) {
        ensureLoaded()
        val current = _uiState.value.playlists
        val existing = current.firstOrNull { it.id == playlistId } ?: return
        val normalizedName = name.trim().ifBlank { existing.name }
        // Lista local: editar e so o nome; conteudo/referencia do
        // arquivo ficam (a tela nem carrega o conteudo no rascunho).
        val normalizedSource = if (existing.type == LiveTvPlaylistType.LocalFile) {
            existing.source
        } else {
            source.trim()
        }
        if (normalizedSource.isBlank()) return
        if (existing.type == LiveTvPlaylistType.Url && current.any {
                it.id != playlistId &&
                    it.type == LiveTvPlaylistType.Url &&
                    it.source.equals(normalizedSource, ignoreCase = true)
            }
        ) {
            return
        }

        val playlists = current.map { playlist ->
            if (playlist.id == playlistId) {
                playlist.copy(
                    name = normalizedName,
                    source = normalizedSource,
                )
            } else {
                playlist
            }
        }
        persistPlaylists(playlists)
        _uiState.value = _uiState.value.copy(
            playlistUrl = playlists.firstEnabledUrlSource(),
            playlists = playlists,
            errorMessage = null,
        )
        publishNavigationVisibility()
        refresh()
    }

    fun removePlaylist(playlistId: String) {
        ensureLoaded()
        val playlists = _uiState.value.playlists.filterNot { it.id == playlistId }
        persistPlaylists(playlists)
        playlistChannelsRaw = emptyList()
        _uiState.value = _uiState.value.copy(
            playlistUrl = playlists.firstEnabledUrlSource(),
            playlists = playlists,
            channels = displayChannels(emptyList(), addonChannels),
            isLoading = false,
            errorMessage = null,
        )
        publishNavigationVisibility()
        if (playlists.any { it.isEnabled }) {
            refresh()
        }
    }

    fun setPlaylistEnabled(playlistId: String, isEnabled: Boolean) {
        ensureLoaded()
        val current = _uiState.value.playlists
        if (current.none { it.id == playlistId }) return

        val playlists = current.map { playlist ->
            if (playlist.id == playlistId) {
                playlist.copy(isEnabled = isEnabled)
            } else {
                playlist
            }
        }
        persistPlaylists(playlists)
        playlistChannelsRaw = emptyList()
        _uiState.value = _uiState.value.copy(
            playlistUrl = playlists.firstEnabledUrlSource(),
            playlists = playlists,
            channels = displayChannels(emptyList(), addonChannels),
            isLoading = false,
            errorMessage = null,
        )
        publishNavigationVisibility()
        if (playlists.any { it.isEnabled }) {
            refresh()
        }
    }

    fun setNavigationEnabled(enabled: Boolean) {
        ensureLoaded()
        if (_uiState.value.isNavigationEnabled == enabled) return

        LiveTvStorage.saveNavigationEnabled(enabled)
        _uiState.value = _uiState.value.copy(isNavigationEnabled = enabled)
        publishNavigationVisibility()
    }

    fun saveStalkerSettings(settings: LiveTvStalkerSettings) {
        ensureLoaded()
        val normalized = settings.copy(
            portalUrl = settings.portalUrl.trim().trimEnd('/'),
            macAddress = settings.macAddress.trim().uppercase(),
            username = settings.username.trim(),
            password = settings.password.trim(),
        )
        LiveTvStorage.saveStalkerSettings(normalized)
        _uiState.value = _uiState.value.copy(stalkerSettings = normalized, errorMessage = null)
        publishNavigationVisibility()
        refresh()
    }

    fun saveXtreamSettings(settings: LiveTvXtreamSettings) {
        ensureLoaded()
        val normalized = settings.copy(
            serverUrl = settings.serverUrl.trim().trimEnd('/').substringBefore("/player_api.php").trimEnd('/'),
            username = settings.username.trim(),
            password = settings.password.trim(),
        )
        LiveTvStorage.saveXtreamSettings(normalized)
        _uiState.value = _uiState.value.copy(xtreamSettings = normalized, errorMessage = null)
        publishNavigationVisibility()
        LiveTvOnDemandRepository.onSourcesChanged()
        refresh()
    }

    fun removeStalker() = saveStalkerSettings(LiveTvStalkerSettings())
    fun removeXtream() = saveXtreamSettings(LiveTvXtreamSettings())

    // Fontes VOD da propria pessoa (M3U de filmes/series ou Xtream so
    // de VOD). Por perfil, como as demais fontes; remover apaga tambem
    // o cache do catalogo dela no Sob demanda.
    fun addVodSource(
        name: String?,
        type: LiveTvVodSourceType,
        url: String,
        username: String = "",
        password: String = "",
    ): Boolean {
        ensureLoaded()
        val normalizedUrl = url.trim().let { trimmed ->
            if (type == LiveTvVodSourceType.Xtream) {
                trimmed.trimEnd('/').substringBefore("/player_api.php").trimEnd('/')
            } else {
                trimmed
            }
        }
        val source = LiveTvVodSource(
            id = stableLiveTvVodSourceId(type, normalizedUrl, username.trim()),
            name = name?.trim()?.takeIf(String::isNotBlank)
                ?: liveTvVodSourceHostLabel(normalizedUrl),
            type = type,
            url = normalizedUrl,
            username = username.trim(),
            password = password.trim(),
        )
        if (!source.isConfigured) return false
        val current = _uiState.value.vodSources
        if (current.any { it.id == source.id }) return false
        val sources = current + source
        LiveTvStorage.saveVodSourcesBlob(encodeLiveTvVodSources(sources))
        _uiState.value = _uiState.value.copy(vodSources = sources)
        publishNavigationVisibility()
        LiveTvOnDemandRepository.onSourcesChanged()
        return true
    }

    /**
     * Fonte VOD de arquivo M3U/M3U8 local: guarda a referencia
     * persistente do arquivo (por perfil, como as demais fontes) e
     * o Sob demanda rele o arquivo a cada atualizacao. O conteudo
     * lido na escolha so valida que o arquivo tem algo.
     */
    fun addVodLocalSource(name: String?, fileName: String?, reference: String?, content: String): Boolean {
        ensureLoaded()
        val normalizedReference = reference?.trim().orEmpty()
        if (normalizedReference.isBlank() || content.isBlank()) return false
        val fallbackName = name?.trim()?.takeIf(String::isNotBlank)
            ?: fileName
                ?.let { file -> file.substringBeforeLast('.', missingDelimiterValue = file) }
                ?.trim()
                ?.takeIf(String::isNotBlank)
            ?: "Local playlist"
        val source = LiveTvVodSource(
            id = stableLiveTvVodSourceId(LiveTvVodSourceType.M3uLocalFile, normalizedReference, ""),
            name = fallbackName,
            type = LiveTvVodSourceType.M3uLocalFile,
            url = normalizedReference,
        )
        val current = _uiState.value.vodSources
        if (current.any { it.id == source.id }) return false
        val sources = current + source
        LiveTvStorage.saveVodSourcesBlob(encodeLiveTvVodSources(sources))
        _uiState.value = _uiState.value.copy(vodSources = sources)
        publishNavigationVisibility()
        LiveTvOnDemandRepository.onSourcesChanged()
        return true
    }

    fun removeVodSource(sourceId: String) {
        ensureLoaded()
        val sources = _uiState.value.vodSources.filterNot { it.id == sourceId }
        if (sources.size == _uiState.value.vodSources.size) return
        LiveTvStorage.saveVodSourcesBlob(encodeLiveTvVodSources(sources))
        _uiState.value = _uiState.value.copy(vodSources = sources)
        publishNavigationVisibility()
        LiveTvOnDemandRepository.forgetSource(sourceId)
    }

    fun setVodSourceEnabled(sourceId: String, isEnabled: Boolean) {
        ensureLoaded()
        val current = _uiState.value.vodSources
        if (current.none { it.id == sourceId }) return
        val sources = current.map { source ->
            if (source.id == sourceId) source.copy(isEnabled = isEnabled) else source
        }
        LiveTvStorage.saveVodSourcesBlob(encodeLiveTvVodSources(sources))
        _uiState.value = _uiState.value.copy(vodSources = sources)
        publishNavigationVisibility()
        LiveTvOnDemandRepository.onSourcesChanged()
    }

    fun reloadChannels() {
        refresh()
        refreshAddonChannels(force = true)
    }

    fun hasConfigForProfile(profileId: Int): Boolean =
        LiveTvStorage.hasConfigForProfile(profileId)

    // Copia fontes/guia/interruptores de outro perfil p/ o ativo (ver
    // LiveTvStorage) e recarrega tudo do zero. Favoritos/recentes/
    // lembretes/times do perfil ativo nao sao tocados.
    fun copyConfigFromProfile(sourceProfileId: Int): Boolean {
        if (!LiveTvStorage.copyConfigFromProfile(sourceProfileId)) return false
        refreshJob?.cancel()
        epgJob?.cancel()
        addonChannelsJob?.cancel()
        hasLoaded = false
        channelsRequested = false
        channelsSignature = null
        playlistChannelsRaw = emptyList()
        addonChannels = emptyList()
        addonChannelsLoadedAtMs = 0L
        addonCatalogSignatureLoaded = null
        detectedEpgUrls = emptyList()
        restoredEpg = null
        epgGuideCache.clear()
        LiveTvOnDemandRepository.resetAll()
        ensureLoaded()
        ensureChannelsLoaded()
        return true
    }

    /**
     * Troca de perfil: fontes, favoritos, organizador e som sao do
     * perfil (chave com perfil); recarrega do zero p/ nada do perfil
     * anterior vazar p/ o novo.
     */
    fun onProfileChanged() {
        val channelsWereRequested = channelsRequested
        refreshJob?.cancel()
        epgJob?.cancel()
        addonChannelsJob?.cancel()
        hasLoaded = false
        channelsRequested = false
        channelsSignature = null
        playlistChannelsRaw = emptyList()
        addonChannels = emptyList()
        addonChannelsLoadedAtMs = 0L
        addonCatalogSignatureLoaded = null
        detectedEpgUrls = emptyList()
        restoredEpg = null
        epgGuideCache.clear()
        LiveTvOnDemandRepository.resetAll()
        LiveTvVodMatchRepository.onProfileChanged()
        ensureLoaded()
        if (channelsWereRequested) ensureChannelsLoaded()
    }

    fun setAddonChannelsEnabled(enabled: Boolean) {
        ensureLoaded()
        if (_uiState.value.isAddonChannelsEnabled == enabled) return
        LiveTvStorage.saveAddonChannelsEnabled(enabled)
        if (enabled) {
            _uiState.value = _uiState.value.copy(isAddonChannelsEnabled = true)
            refreshAddonChannels(force = true)
        } else {
            addonChannelsJob?.cancel()
            addonChannels = emptyList()
            addonChannelsLoadedAtMs = 0L
            addonCatalogSignatureLoaded = null
            _uiState.value = _uiState.value.copy(
                isAddonChannelsEnabled = false,
                isAddonChannelsLoading = false,
            )
            scope.launch { publishChannels() }
            publishNavigationVisibility()
            refreshEpg(force = false)
        }
    }

    fun setGroupDuplicatesEnabled(enabled: Boolean) {
        ensureLoaded()
        if (_uiState.value.isGroupDuplicatesEnabled == enabled) return
        LiveTvStorage.saveGroupDuplicatesEnabled(enabled)
        _uiState.value = _uiState.value.copy(isGroupDuplicatesEnabled = enabled)
        scope.launch {
            publishChannels()
            refreshEpg(force = false)
        }
    }

    // Visao publicada: playlist + addon, agrupada se o interruptor
    // estiver ligado. Agrupar 63 mil canais roda fora da Main.
    private suspend fun publishChannels() {
        val playlist = playlistChannelsRaw
        val addon = addonChannels
        val display = if (_uiState.value.isGroupDuplicatesEnabled) {
            withContext(Dispatchers.Default) { groupLiveTvDuplicates(playlist + addon) }
        } else {
            playlist + addon
        }
        // Favorito de qualquer copia vale pro item agrupado.
        val favorites = _uiState.value.favoriteChannelIds
        val expandedFavorites = if (favorites.isEmpty()) {
            favorites
        } else {
            favorites + display
                .filter { channel -> channel.alternates.any { it.id in favorites } }
                .map { it.id }
        }
        _uiState.value = _uiState.value.copy(
            channels = display,
            favoriteChannelIds = expandedFavorites,
        )
    }

    private fun displayChannels(
        playlist: List<LiveTvChannel>,
        addon: List<LiveTvChannel>,
    ): List<LiveTvChannel> =
        if (_uiState.value.isGroupDuplicatesEnabled) {
            groupLiveTvDuplicates(playlist + addon)
        } else {
            playlist + addon
        }

    fun refreshAddonChannelsIfStale() {
        ensureLoaded()
        refreshAddonChannels(force = false)
    }

    // Os manifestos dos addons carregam depois da abertura da aba (e
    // trocam com o perfil): sem observar, a primeira descoberta roda
    // com zero catalogos de TV e o guia sem playlist fica vazio ate
    // reabrir. Assinatura nova = busca nova.
    private fun watchAddonCatalogs() {
        if (addonCatalogWatcherJob?.isActive == true) return
        addonCatalogWatcherJob = scope.launch {
            AddonRepository.uiState
                .map { liveTvAddonCatalogSignature(liveTvAddonCatalogRefs()) }
                .distinctUntilChanged()
                .collect { signature ->
                    if (signature.isNotEmpty() && signature != addonCatalogSignatureLoaded) {
                        refreshAddonChannels(force = true)
                    }
                }
        }
    }

    private fun refreshAddonChannels(force: Boolean) {
        if (!_uiState.value.isAddonChannelsEnabled) return
        val catalogs = liveTvAddonCatalogRefs()
        if (catalogs.isEmpty()) {
            // Manifestos ainda carregando: mostra carregando (o watcher
            // re-dispara quando chegarem) em vez do estado vazio de
            // setup, que parecia exigir lista IPTV.
            val manifestsPending = AddonRepository.uiState.value.addons.any {
                it.enabled && it.manifest == null && it.isRefreshing
            }
            if (_uiState.value.isAddonChannelsLoading != manifestsPending) {
                _uiState.value = _uiState.value.copy(isAddonChannelsLoading = manifestsPending)
            }
            return
        }
        val now = Clock.System.now().toEpochMilliseconds()
        if (!force && addonChannelsLoadedAtMs > 0L &&
            now - addonChannelsLoadedAtMs < LIVE_TV_ADDON_CHANNELS_TTL_MILLIS
        ) {
            return
        }
        if (addonChannelsJob?.isActive == true) return
        val signature = liveTvAddonCatalogSignature(catalogs)
        _uiState.value = _uiState.value.copy(isAddonChannelsLoading = true)
        addonChannelsJob = scope.launch {
            try {
                val fetched = runCatching {
                    withContext(Dispatchers.Default) {
                        fetchLiveTvAddonChannels(catalogs = catalogs, forceRefresh = force)
                    }
                }.getOrElse { error ->
                    if (error is CancellationException) throw error
                    log.w(error) { "Failed to load addon live TV channels" }
                    return@launch
                }
                // Falha transitoria no mesmo conjunto de catalogos nao
                // apaga os canais que ja estavam no guia.
                if (fetched.isNotEmpty() || signature != addonCatalogSignatureLoaded) {
                    addonChannels = fetched
                }
                // So carimba cache/assinatura com canal de verdade:
                // resultado vazio (rede, backoff, addon fora) nao pode
                // travar o guia por 30 min nem bloquear o retry.
                if (fetched.isNotEmpty()) {
                    addonChannelsLoadedAtMs = Clock.System.now().toEpochMilliseconds()
                    addonCatalogSignatureLoaded = signature
                }
                publishChannels()
                publishNavigationVisibility()
                refreshEpg(force = false)
            } finally {
                _uiState.value = _uiState.value.copy(isAddonChannelsLoading = false)
            }
        }
    }

    fun reloadEpg() {
        refreshEpg(force = true)
    }

    suspend fun prepareForPlayback(channel: LiveTvChannel): LiveTvChannel {
        val playable = when {
            channel.isAddonChannel -> resolveLiveTvAddonChannel(channel)
            channel.stalkerCommand.isNullOrBlank() -> channel
            else -> preparePortalChannelForPlayback(channel, _uiState.value.stalkerSettings)
        }
        PlaybackDrmRegistry.register(playable.streamUrl, playable.drm)
        return playable
    }

    /**
     * Reprise de um programa passado (ou do início do que está no ar), pelo
     * caminho VOD existente — posição e seek dentro do programa, com os
     * headers da fonte. Null quando a fonte não declara arquivo, o programa
     * está fora da janela ou a URL não monta/resolve. A URL montada nunca
     * vai pro log (no Xtream ela carrega a credencial).
     */
    suspend fun catchupPlayback(channel: LiveTvChannel, program: LiveTvEpgProgram): LiveTvVodPlayback? {
        val nowMillis = Clock.System.now().toEpochMilliseconds()
        logCatchupRequest(channel, program, nowMillis)
        val copy = channel.catchupCopy()
        if (copy == null || !channel.isCatchupAvailable(program, nowMillis)) {
            logCatchupFailure(copy?.catchup?.type, null)
            return null
        }
        return try {
            val (streamUrl, headers) = if (copy.catchup?.type == LiveTvCatchup.TYPE_STALKER) {
                val archiveId = program.archiveProgramId ?: return null
                prepareStalkerArchiveForPlayback(archiveId, _uiState.value.stalkerSettings)
                    ?: run {
                        logCatchupFailure(LiveTvCatchup.TYPE_STALKER, null)
                        return null
                    }
            } else {
                val url = buildLiveTvCatchupUrl(copy, program, nowMillis) ?: run {
                    logCatchupFailure(copy.catchup?.type, null)
                    return null
                }
                url to copy.headers
            }
            PlaybackDrmRegistry.register(streamUrl, copy.drm)
            LiveTvVodPlayback(
                id = "catchup:${copy.id}:${program.startMillis}",
                title = copy.name,
                streamUrl = streamUrl,
                headers = headers,
                streamType = streamUrl.substringBefore('?').substringAfterLast('.', "")
                    .takeIf(String::isNotBlank),
                posterUrl = copy.logoUrl,
                episodeTitle = program.title,
            )
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Throwable) {
            logCatchupFailure(copy.catchup?.type, error)
            null
        }
    }

    fun refresh() {
        ensureLoaded()
        val currentState = _uiState.value
        val playlists = currentState.playlists
        if (!currentState.hasPlaylist) {
            playlistChannelsRaw = emptyList()
            _uiState.value = _uiState.value.copy(
                playlistUrl = "",
                playlists = emptyList(),
                channels = displayChannels(emptyList(), addonChannels),
                isLoading = false,
                errorMessage = null,
            )
            publishNavigationVisibility()
            refreshAddonChannels(force = false)
            return
        }

        val enabledPlaylists = playlists.filter { it.isEnabled }
        val hasEnabledPortal = (currentState.xtreamSettings.isConfigured && currentState.xtreamSettings.isEnabled) ||
            (currentState.stalkerSettings.isConfigured && currentState.stalkerSettings.isEnabled)
        if (enabledPlaylists.isEmpty() && !hasEnabledPortal) {
            playlistChannelsRaw = emptyList()
            _uiState.value = _uiState.value.copy(
                playlistUrl = "",
                playlists = playlists,
                channels = displayChannels(emptyList(), addonChannels),
                isLoading = false,
                errorMessage = null,
            )
            return
        }

        channelsRequested = true
        val signature = liveTvChannelSourceSignature(currentState)
        _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null)
        refreshJob?.cancel()
        refreshJob = scope.launch {
            val loadedChannels = mutableListOf<LiveTvChannel>()
            val failedPlaylistNames = mutableListOf<String>()
            val failedSourceCauses = mutableListOf<Pair<String, LiveTvErrorCause>>()
            val missingLocalFileNames = mutableListOf<String>()
            val failedSourceIds = mutableListOf<String>()
            val playlistEpgUrls = mutableListOf<String>()
            // Conteudo novo relido do arquivo local, p/ persistir como
            // ultimo conteudo bom (cache/assinatura acompanham).
            val refreshedLocalContent = mutableMapOf<String, String>()

            val playlistResults = enabledPlaylists.map { playlist ->
                async {
                    runCatching {
                        val payload = when (playlist.type) {
                            LiveTvPlaylistType.Url -> httpGetText(playlist.source)
                            LiveTvPlaylistType.LocalFile -> {
                                val reference = playlist.localFileReference
                                if (reference.isNullOrBlank()) {
                                    // Lista local antiga, so conteudo guardado.
                                    playlist.source
                                } else {
                                    // Atualizar = reler o arquivo escolhido.
                                    withContext(Dispatchers.Default) {
                                        readLiveTvLocalPlaylistFile(reference)
                                    }.trim().also { reread ->
                                        if (reread.isBlank()) {
                                            throw LiveTvLocalPlaylistFileMissingException()
                                        }
                                    }
                                }
                            }
                        }
                        val parsed = withContext(Dispatchers.Default) {
                            parseM3uEpgUrls(payload) to parseM3uPlaylist(payload, playlist)
                        }
                        Triple(parsed.first, parsed.second, payload)
                    }
                }
            }
            val xtreamResult = if (currentState.xtreamSettings.isConfigured && currentState.xtreamSettings.isEnabled) {
                async { runCatching { withContext(Dispatchers.Default) { fetchXtreamChannels(currentState.xtreamSettings) } } }
            } else {
                null
            }
            val stalkerResult = if (currentState.stalkerSettings.isConfigured && currentState.stalkerSettings.isEnabled) {
                async { runCatching { withContext(Dispatchers.Default) { fetchStalkerChannels(currentState.stalkerSettings) } } }
            } else {
                null
            }

            enabledPlaylists.zip(playlistResults.awaitAll()).forEach { (playlist, result) ->
                result.fold(
                    onSuccess = { (epgUrls, channels, payload) ->
                        playlistEpgUrls += epgUrls
                        loadedChannels += channels
                        if (playlist.type == LiveTvPlaylistType.LocalFile &&
                            payload != playlist.source
                        ) {
                            refreshedLocalContent[playlist.id] = payload
                        }
                    },
                    onFailure = { error ->
                        if (error is CancellationException) throw error
                        failedPlaylistNames += playlist.name
                        failedSourceCauses += playlist.name to liveTvErrorCause(error)
                        failedSourceIds += playlist.id
                        if (error is LiveTvLocalPlaylistFileMissingException) {
                            missingLocalFileNames += playlist.name
                        }
                        log.w(error) { "Failed to load live TV playlist ${playlist.name}" }
                    },
                )
            }

            xtreamResult?.await()?.fold(
                onSuccess = { loadedChannels += it },
                onFailure = { error ->
                    if (error is CancellationException) throw error
                    failedPlaylistNames += "Xtream"
                    failedSourceCauses += "Xtream" to liveTvErrorCause(error)
                    failedSourceIds += "provider:xtream"
                    log.w(error) { "Failed to load Xtream provider" }
                },
            )
            stalkerResult?.await()?.fold(
                onSuccess = { loadedChannels += it },
                onFailure = { error ->
                    if (error is CancellationException) throw error
                    failedPlaylistNames += "Stalker Portal"
                    failedSourceCauses += "Stalker Portal" to liveTvErrorCause(error)
                    failedSourceIds += "provider:stalker"
                    log.w(error) { "Failed to load Stalker provider" }
                },
            )

            // Playlist repair enxuto: fonte que falhou mantem os canais
            // da ultima lista boa (memoria ou cache em disco), em vez de
            // sumir do guia. Nada de reescrever URL nem cacar servidor:
            // a proxima abertura/refresh tenta a mesma fonte de novo.
            var previousChannels = playlistChannelsRaw
            if (previousChannels.isEmpty() && failedSourceIds.isNotEmpty()) {
                previousChannels = withContext(Dispatchers.Default) { LiveTvCacheStore.loadChannels() }
                    ?.takeIf { it.signature == signature }
                    ?.channels
                    .orEmpty()
            }
            val keptChannels = if (failedSourceIds.isEmpty()) {
                emptyList()
            } else {
                previousChannels.filter { it.playlistId in failedSourceIds }
            }
            val fetchedChannels = withContext(Dispatchers.Default) {
                (loadedChannels + keptChannels).distinctBy { it.streamUrl }
            }
            val keptLastGood = keptChannels.isNotEmpty()
            playlistChannelsRaw = fetchedChannels
            val failedCausesText = if (failedSourceCauses.isEmpty()) {
                null
            } else {
                liveTvFailedSourcesText(failedSourceCauses)
            }
            val errorMessage = when {
                missingLocalFileNames.isNotEmpty() ->
                    getString(
                        Res.string.live_tv_local_playlist_file_missing,
                        missingLocalFileNames.joinToString(),
                    )
                fetchedChannels.isEmpty() && addonChannels.isEmpty() &&
                    failedPlaylistNames.isNotEmpty() ->
                    listOfNotNull(
                        getString(Res.string.live_tv_playlist_load_failed),
                        failedCausesText,
                    ).joinToString("\n")
                fetchedChannels.isEmpty() && addonChannels.isEmpty() ->
                    getString(Res.string.live_tv_no_channels_found)
                failedPlaylistNames.isNotEmpty() && keptLastGood ->
                    listOfNotNull(
                        getString(
                            Res.string.live_tv_playlist_repair_kept,
                            failedPlaylistNames.joinToString(),
                        ),
                        failedCausesText,
                    ).joinToString("\n")
                failedPlaylistNames.isNotEmpty() ->
                    listOfNotNull(
                        getString(Res.string.live_tv_playlist_load_failed),
                        failedCausesText,
                    ).joinToString("\n")
                else -> null
            }
            val publishedPlaylists = if (refreshedLocalContent.isEmpty()) {
                playlists
            } else {
                playlists.map { playlist ->
                    refreshedLocalContent[playlist.id]?.let { content ->
                        playlist.copy(source = content)
                    } ?: playlist
                }.also { updated ->
                    runCatching { persistPlaylists(updated) }
                        .onFailure { error -> log.w(error) { "Persist refreshed local playlist failed" } }
                }
            }
            _uiState.value = _uiState.value.copy(
                playlistUrl = publishedPlaylists.firstEnabledUrlSource(),
                playlists = publishedPlaylists,
                isLoading = false,
                errorMessage = errorMessage,
            )
            publishChannels()
            val channelsChanged = previousChannels.isNotEmpty() &&
                withContext(Dispatchers.Default) { previousChannels != fetchedChannels }
            if (channelsChanged) restoredEpg = null
            if (playlistEpgUrls.isNotEmpty()) {
                detectedEpgUrls = playlistEpgUrls.distinct()
            }
            channelsSignature = signature
            if (fetchedChannels.isNotEmpty()) {
                val epgUrls = detectedEpgUrls
                val savedAt = Clock.System.now().toEpochMilliseconds()
                withContext(Dispatchers.Default) {
                    LiveTvCacheStore.saveChannels(signature, savedAt, epgUrls, fetchedChannels)
                }
            }
            refreshEpg(force = false)
        }
    }

    fun addEpgSource(name: String?, url: String) {
        ensureLoaded()
        val normalized = url.trim()
        if (normalized.isBlank()) return
        val current = _uiState.value.epgSources
        if (current.any { it.url.equals(normalized, ignoreCase = true) }) return
        val source = LiveTvEpgSource(
            id = stableEpgSourceId(normalized, current.size),
            name = name?.trim()?.takeIf(String::isNotBlank) ?: epgSourceNameFromUrl(normalized),
            url = normalized,
        )
        updateEpgSources(current + source)
    }

    fun removeEpgSource(sourceId: String) {
        ensureLoaded()
        updateEpgSources(_uiState.value.epgSources.filterNot { it.id == sourceId })
    }

    fun setEpgSourceEnabled(sourceId: String, isEnabled: Boolean) {
        ensureLoaded()
        val current = _uiState.value.epgSources
        if (current.none { it.id == sourceId }) return
        updateEpgSources(current.map { source -> if (source.id == sourceId) source.copy(isEnabled = isEnabled) else source })
    }

    fun setEpgAutoDetectEnabled(enabled: Boolean) {
        ensureLoaded()
        if (_uiState.value.isEpgAutoDetectEnabled == enabled) return
        LiveTvStorage.saveEpgAutoDetectEnabled(enabled)
        _uiState.value = _uiState.value.copy(isEpgAutoDetectEnabled = enabled)
        refreshEpg(force = false)
    }

    fun setEpgBrFallbackEnabled(enabled: Boolean) {
        ensureLoaded()
        if (_uiState.value.isEpgBrFallbackEnabled == enabled) return
        LiveTvStorage.saveEpgBrFallbackEnabled(enabled)
        _uiState.value = _uiState.value.copy(isEpgBrFallbackEnabled = enabled)
        refreshEpg(force = false)
    }

    // Correcao manual: canal da lista apontando pra um canal da grade.
    fun setEpgOverride(channelId: String, epgKey: String?) {
        ensureLoaded()
        val current = _uiState.value.epgOverrides
        val updated = if (epgKey.isNullOrBlank()) current - channelId else current + (channelId to epgKey)
        if (updated == current) return
        LiveTvStorage.saveEpgOverridesBlob(encodeEpgOverrides(updated))
        _uiState.value = _uiState.value.copy(epgOverrides = updated)
        refreshEpg(force = false)
    }

    fun refreshEpg(force: Boolean = true) {
        ensureLoaded()
        val state = _uiState.value
        val requests = buildEpgRequests(state)
        epgJob?.cancel()
        epgGuideCache.keys.retainAll(requests.map { it.cacheKey }.toSet())
        if (state.channels.isEmpty() || requests.isEmpty()) {
            _uiState.value = state.copy(
                epgPrograms = emptyMap(),
                isEpgLoading = false,
                epgErrorMessage = null,
            )
            return
        }

        if (!force && applyRestoredEpg()) return
        val epgSignature = liveTvEpgSignature(state, requests)

        _uiState.value = state.copy(isEpgLoading = true, epgErrorMessage = null)
        epgJob = scope.launch {
            val nowMillis = Clock.System.now().toEpochMilliseconds()
            val guides = mutableListOf<LiveTvEpgGuide>()
            val failedGuideNames = mutableListOf<String>()
            val failedGuideCauses = mutableListOf<Pair<String, LiveTvErrorCause>>()
            val results = requests.map { request ->
                val cached = epgGuideCache[request.cacheKey]
                    ?.takeIf { !force && nowMillis - it.loadedAtMillis < LIVE_TV_EPG_CACHE_TTL_MILLIS }
                if (cached != null) {
                    async { Result.success(cached.guide) }
                } else {
                    async { runCatching { withContext(Dispatchers.Default) { request.load(nowMillis) } } }
                }
            }.awaitAll()
            requests.zip(results).forEach { (request, result) ->
                result.fold(
                    onSuccess = { guide ->
                        if (epgGuideCache[request.cacheKey]?.guide !== guide) {
                            epgGuideCache[request.cacheKey] = LiveTvCachedEpgGuide(guide, nowMillis)
                        }
                        guides += guide
                    },
                    onFailure = { error ->
                        if (error is CancellationException) throw error
                        failedGuideNames += request.label
                        failedGuideCauses += request.label to liveTvErrorCause(error)
                        log.w(error) { "Failed to load live TV guide ${request.label}" }
                    },
                )
            }
            val channels = _uiState.value.channels
            // Correcao manual feita numa copia vale pro item agrupado.
            val overrides = _uiState.value.epgOverrides.toMutableMap().also { map ->
                for (channel in channels) {
                    if (channel.id !in map) {
                        channel.alternates.firstNotNullOfOrNull { map[it.id] }
                            ?.let { map[channel.id] = it }
                    }
                }
            }
            val programs = withContext(Dispatchers.Default) { matchEpgToChannels(channels, guides, overrides) }
            val channelOptions = withContext(Dispatchers.Default) {
                guides.flatMap { guide ->
                    guide.channelNamesByEpgKey.entries.map { (key, name) -> LiveTvEpgChannelOption(key, name) }
                }.distinctBy { it.epgKey }.sortedBy { it.name.lowercase() }
            }
            _uiState.value = _uiState.value.copy(
                epgPrograms = programs,
                epgChannelOptions = channelOptions.ifEmpty { _uiState.value.epgChannelOptions },
                isEpgLoading = false,
                epgErrorMessage = if (failedGuideNames.isNotEmpty()) {
                    getString(Res.string.live_tv_epg_load_failed) + "\n" +
                        liveTvFailedSourcesText(failedGuideCauses)
                } else {
                    null
                },
            )
            if (programs.isNotEmpty()) {
                restoredEpg = LiveTvCachedEpg(epgSignature, nowMillis, programs)
                withContext(Dispatchers.Default) {
                    LiveTvCacheStore.saveEpg(epgSignature, nowMillis, programs)
                }
            }
        }
    }

    private fun applyRestoredEpg(): Boolean {
        val state = _uiState.value
        val restored = restoredEpg ?: return false
        if (state.channels.isEmpty()) return false
        val requests = buildEpgRequests(state)
        if (requests.isEmpty()) return false
        if (restored.signature != liveTvEpgSignature(state, requests)) return false
        if (Clock.System.now().toEpochMilliseconds() - restored.savedAtMillis >= LIVE_TV_EPG_CACHE_TTL_MILLIS) return false
        _uiState.value = state.copy(
            epgPrograms = restored.programs,
            isEpgLoading = false,
            epgErrorMessage = null,
        )
        return true
    }

    private fun buildEpgRequests(state: LiveTvUiState): List<LiveTvEpgRequest> {
        val urls = linkedMapOf<String, String>()
        state.epgSources.filter { it.isEnabled }.forEach { source -> urls.getOrPut(source.url) { source.name } }
        if (state.isEpgAutoDetectEnabled) {
            detectedEpgUrls.forEach { url -> urls.getOrPut(url) { epgSourceNameFromUrl(url) } }
            if (state.xtreamSettings.isConfigured && state.xtreamSettings.isEnabled) {
                urls.getOrPut(xtreamEpgUrl(state.xtreamSettings)) { "Xtream" }
            }
        }
        // Fallback brasileiro por ultimo: so preenche canal que ficou sem
        // grade (lista sem url-tvg, url-tvg vazio/quebrado ou match falho).
        // Download pequeno (~1,2 MB gz) com o cache de 24 h das outras fontes.
        if (state.isEpgBrFallbackEnabled) {
            LIVE_TV_EPG_BR_FALLBACK_URLS.forEach { url ->
                urls.getOrPut(url) { "EPG Brasil (epgshare01)" }
            }
        }
        return buildList {
            urls.forEach { (url, label) ->
                add(LiveTvEpgRequest(cacheKey = "xmltv:$url", label = label) { nowMillis -> fetchXmltvGuide(url, nowMillis) })
            }
            val stalkerSettings = state.stalkerSettings
            if (state.isEpgAutoDetectEnabled && stalkerSettings.isConfigured && stalkerSettings.isEnabled) {
                add(
                    LiveTvEpgRequest(
                        cacheKey = "stalker:${stalkerSettings.portalUrl}:${stalkerSettings.macAddress}",
                        label = "Stalker Portal",
                    ) { nowMillis ->
                        fetchStalkerEpgGuide(
                            settings = stalkerSettings,
                            windowStartMillis = nowMillis - LIVE_TV_EPG_PAST_WINDOW_MILLIS,
                            windowEndMillis = nowMillis + LIVE_TV_EPG_FUTURE_WINDOW_MILLIS,
                        )
                    },
                )
            }
        }
    }

    private fun updateEpgSources(sources: List<LiveTvEpgSource>) {
        LiveTvStorage.saveEpgSourcesBlob(encodeEpgSources(sources))
        _uiState.value = _uiState.value.copy(epgSources = sources)
        refreshEpg(force = false)
    }

    fun toggleFavoriteChannel(channelId: String) {
        ensureLoaded()
        // Item agrupado: favorito vale pra todas as copias, pra seguir
        // valendo com o agrupamento desligado.
        val channel = _uiState.value.channels.firstOrNull { it.id == channelId }
        val copyIds = if (channel == null) {
            setOf(channelId)
        } else {
            setOf(channel.id) + channel.alternates.map { it.id }
        }
        val favorites = _uiState.value.favoriteChannelIds
            .let { current ->
                if (channelId in current) current - copyIds else current + copyIds
            }
        persistFavoriteChannelIds(favorites)
        _uiState.value = _uiState.value.copy(favoriteChannelIds = favorites)
    }

    fun markChannelWatched(channel: LiveTvChannel) {
        ensureLoaded()
        LiveTvStorage.saveLastWatchedChannelId(channel.id)
        val recents = (listOf(channel.id) + _uiState.value.recentChannelIds.filterNot { it == channel.id })
            .take(LIVE_TV_MAX_RECENT_CHANNELS)
        LiveTvStorage.saveRecentChannelIdsBlob(recents.joinToString("\n"))
        _uiState.value = _uiState.value.copy(
            lastWatchedChannelId = channel.id,
            recentChannelIds = recents,
        )
    }

    fun setChannelGridEnabled(enabled: Boolean) {
        ensureLoaded()
        LiveTvStorage.saveChannelViewMode(if (enabled) "grid" else "list")
        _uiState.value = _uiState.value.copy(isChannelGridEnabled = enabled)
    }

    /** Fonte do seletor de canais; null volta p/ todas. Do perfil. */
    fun setSelectedChannelSourceKey(sourceKey: String?) {
        ensureLoaded()
        val normalized = sourceKey?.trim()?.takeIf(String::isNotBlank)
        LiveTvStorage.saveSelectedChannelSourceKey(normalized.orEmpty())
        _uiState.value = _uiState.value.copy(selectedChannelSourceKey = normalized)
    }

    fun clearRecentChannels() {
        ensureLoaded()
        LiveTvStorage.saveRecentChannelIdsBlob("")
        _uiState.value = _uiState.value.copy(recentChannelIds = emptyList())
    }

    // Organizador de canais (Frente 4) --------------------------------
    // Ocultar/numero/categoria propria por perfil. Favorito, recente
    // e lembrete nao sao tocados: canal oculto so sai do guia/lista/
    // busca e volta como estava ao mostrar de novo.

    fun setChannelHidden(channel: LiveTvChannel, hidden: Boolean) {
        updateChannelOrganization(channel) { entry -> entry.copy(isHidden = hidden) }
    }

    fun setChannelNumber(channel: LiveTvChannel, number: Int?) {
        updateChannelOrganization(channel) { entry ->
            entry.copy(number = number?.takeIf { it > 0 })
        }
    }

    fun setChannelCustomCategory(channel: LiveTvChannel, categoryId: String?) {
        updateChannelOrganization(channel) { entry -> entry.copy(categoryId = categoryId) }
    }

    fun createCustomCategory(name: String): LiveTvCustomCategory? {
        ensureLoaded()
        val before = _uiState.value.channelOrganizer
        val after = before.withCategory(
            name = name,
            nowMillis = Clock.System.now().toEpochMilliseconds(),
        )
        if (after == before) {
            return before.categories.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
        }
        persistChannelOrganizer(after)
        return after.categories.lastOrNull()
    }

    fun renameCustomCategory(categoryId: String, name: String) {
        ensureLoaded()
        persistChannelOrganizer(
            _uiState.value.channelOrganizer.withRenamedCategory(categoryId, name),
        )
    }

    fun deleteCustomCategory(categoryId: String) {
        ensureLoaded()
        persistChannelOrganizer(
            _uiState.value.channelOrganizer.withoutCategory(categoryId),
        )
    }

    private fun updateChannelOrganization(
        channel: LiveTvChannel,
        update: (LiveTvChannelOrganization) -> LiveTvChannelOrganization,
    ) {
        ensureLoaded()
        persistChannelOrganizer(_uiState.value.channelOrganizer.withEntry(channel, update))
    }

    private fun persistChannelOrganizer(state: LiveTvChannelOrganizerState) {
        LiveTvStorage.saveChannelOrganizerBlob(encodeLiveTvChannelOrganizer(state))
        _uiState.value = _uiState.value.copy(channelOrganizer = state)
    }

    // Som por canal (Frente 6) ----------------------------------------
    // Volume inicial e faixa de audio preferida por perfil; sem
    // ajuste, o som e o atual (volume do aparelho + idioma geral).

    fun setChannelVolumePercent(channel: LiveTvChannel, volumePercent: Int?) {
        updateChannelSound(channel) { entry ->
            entry.copy(volumePercent = volumePercent?.coerceIn(0, 200))
        }
    }

    fun setChannelAudioPreference(
        channel: LiveTvChannel,
        audioLanguage: String?,
        audioLabel: String?,
        audioTrackId: String?,
    ) {
        updateChannelSound(channel) { entry ->
            entry.copy(
                audioLanguage = audioLanguage?.trim()?.takeIf(String::isNotBlank),
                audioLabel = audioLabel?.trim()?.takeIf(String::isNotBlank),
                audioTrackId = audioTrackId?.trim()?.takeIf(String::isNotBlank),
            )
        }
    }

    fun clearChannelAudioPreference(channel: LiveTvChannel) {
        setChannelAudioPreference(channel, null, null, null)
    }

    private fun updateChannelSound(
        channel: LiveTvChannel,
        update: (LiveTvChannelSound) -> LiveTvChannelSound,
    ) {
        ensureLoaded()
        val state = _uiState.value.channelSound.withEntry(channel, update)
        LiveTvStorage.saveChannelSoundBlob(encodeLiveTvChannelSound(state))
        _uiState.value = _uiState.value.copy(channelSound = state)
    }

    private fun loadRecentChannelIds(): List<String> =
        LiveTvStorage.loadRecentChannelIdsBlob()
            .orEmpty()
            .lineSequence()
            .map(String::trim)
            .filter(String::isNotBlank)
            .distinct()
            .take(LIVE_TV_MAX_RECENT_CHANNELS)
            .toList()

    private fun publishNavigationVisibility() {
        LiveTvStorage.publishNavigationVisibility(_uiState.value.showInNavigation)
    }

    private fun loadSavedPlaylists(): List<LiveTvPlaylist> {
        val saved = decodePlaylists(LiveTvStorage.loadPlaylistsBlob().orEmpty())
        if (saved.isNotEmpty()) return saved

        val legacyUrl = LiveTvStorage.loadPlaylistUrl()?.trim().orEmpty()
        return if (legacyUrl.isBlank()) emptyList() else listOf(createUrlPlaylist(legacyUrl))
    }

    private fun persistPlaylists(playlists: List<LiveTvPlaylist>) {
        LiveTvStorage.savePlaylistsBlob(encodePlaylists(playlists))
        LiveTvStorage.savePlaylistUrl(playlists.firstUrlSource())
    }

    private fun loadFavoriteChannelIds(): Set<String> =
        LiveTvStorage.loadFavoriteChannelIdsBlob()
            .orEmpty()
            .lineSequence()
            .map(String::trim)
            .filter(String::isNotBlank)
            .toSet()

    private fun persistFavoriteChannelIds(channelIds: Set<String>) {
        LiveTvStorage.saveFavoriteChannelIdsBlob(channelIds.sorted().joinToString("\n"))
    }
}

private const val LIVE_TV_MAX_RECENT_CHANNELS = 30

private const val LIVE_TV_EPG_CACHE_TTL_MILLIS = 24L * 60L * 60L * 1000L

private const val LIVE_TV_ADDON_CHANNELS_TTL_MILLIS = 30L * 60L * 1000L

// Grade brasileira publica (mesma fonte que Nuviofy/Abra embutem).
private val LIVE_TV_EPG_BR_FALLBACK_URLS = listOf(
    "https://epgshare01.online/epgshare01/epg_ripper_BR1.xml.gz",
    "https://epgshare01.online/epgshare01/epg_ripper_BR2.xml.gz",
)

private fun liveTvEpgSignature(state: LiveTvUiState, requests: List<LiveTvEpgRequest>): String {
    val overridesPart = state.epgOverrides.entries
        .sortedBy { it.key }
        .joinToString("|") { "${it.key}=${it.value}" }
    val addonPart = state.channels.filter { it.isAddonChannel }
        .joinToString("|") { it.id }
        .let { "${it.length}:${it.hashCode()}" }
    return liveTvChannelSourceSignature(state) + "#" +
        requests.joinToString("|") { it.cacheKey }.let { "${it.length}:${it.hashCode()}" } +
        "#" + overridesPart.hashCode() + "#" + addonPart
}

private fun encodeEpgOverrides(overrides: Map<String, String>): String =
    overrides.entries.joinToString(playlistRecordSeparator) { (channelId, epgKey) ->
        listOf(channelId, epgKey).joinToString(playlistFieldSeparator) { escapePlaylistField(it) }
    }

private fun decodeEpgOverrides(blob: String): Map<String, String> =
    blob.split(playlistRecordSeparator).mapNotNull { record ->
        if (record.isBlank()) return@mapNotNull null
        val fields = record.split(playlistFieldSeparator).map(::unescapePlaylistField)
        val channelId = fields.getOrNull(0)?.takeIf(String::isNotBlank) ?: return@mapNotNull null
        val epgKey = fields.getOrNull(1)?.takeIf(String::isNotBlank) ?: return@mapNotNull null
        channelId to epgKey
    }.toMap()

internal data class LiveTvCachedEpgGuide(
    val guide: LiveTvEpgGuide,
    val loadedAtMillis: Long,
)

internal class LiveTvEpgRequest(
    val cacheKey: String,
    val label: String,
    val load: suspend (Long) -> LiveTvEpgGuide,
)

internal fun parseM3uEpgUrls(payload: String): List<String> {
    val header = payload.lineSequence()
        .map(String::trim)
        .firstOrNull(String::isNotBlank)
        ?: return emptyList()
    if (!header.startsWith("#EXTM3U", ignoreCase = true)) return emptyList()
    return listOf("url-tvg", "x-tvg-url", "tvg-url")
        .mapNotNull { key -> readM3uAttribute(header, key) }
        .flatMap { value -> value.split(',') }
        .map(String::trim)
        .filter { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
        .distinct()
}

internal fun parseM3uPlaylist(
    payload: String,
    playlist: LiveTvPlaylist? = null,
): List<LiveTvChannel> {
    val channels = mutableListOf<LiveTvChannel>()
    // Declaração no cabeçalho #EXTM3U vale pros canais sem declaração própria.
    val headerCatchup = payload.lineSequence()
        .map(String::trim)
        .firstOrNull(String::isNotBlank)
        ?.takeIf { it.startsWith("#EXTM3U", ignoreCase = true) }
        ?.let(::parseM3uCatchup)
    var pendingInfo: M3uInfo? = null
    val pendingHeaders = LinkedHashMap<String, String>()
    var pendingStreamType: String? = null
    val pendingDrm = PendingKodiDrm()

    payload.lineSequence()
        .map(String::trim)
        .filter(String::isNotBlank)
        .forEach { line ->
            when {
                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    val info = parseExtInf(line)
                    pendingInfo = info
                    info.headers.forEach { (key, value) -> pendingHeaders.putM3uHeader(key, value) }
                }
                line.startsWith("#EXTVLCOPT", ignoreCase = true) -> {
                    parseVlcOption(line.substringAfter(':', missingDelimiterValue = ""))
                        ?.let { (key, value) -> pendingHeaders.putM3uHeader(key, value) }
                }
                line.startsWith("#EXTHTTP", ignoreCase = true) -> {
                    parseExtHttp(line.substringAfter(':', missingDelimiterValue = ""))
                        .forEach { (key, value) -> pendingHeaders.putM3uHeader(key, value) }
                }
                line.startsWith("#KODIPROP", ignoreCase = true) -> {
                    parseKodiProp(line.substringAfter(':', missingDelimiterValue = ""), pendingHeaders, pendingDrm)
                        ?.let { pendingStreamType = it }
                }
                line.startsWith("#") -> Unit
                else -> {
                    val (streamUrl, urlHeaders) = splitM3uStreamUrl(line)
                    if (streamUrl.isBlank()) return@forEach
                    urlHeaders.forEach { (key, value) -> pendingHeaders.putM3uHeader(key, value) }
                    val info = pendingInfo
                    val name = info?.name?.takeIf(String::isNotBlank)
                        ?: streamUrl.substringAfterLast('/').substringBefore('?').ifBlank { "Channel" }
                    channels += LiveTvChannel(
                        id = stableChannelId(streamUrl, channels.size),
                        name = name,
                        streamUrl = streamUrl,
                        logoUrl = info?.logoUrl?.takeIf(String::isNotBlank),
                        group = info?.group?.takeIf(String::isNotBlank),
                        playlistId = playlist?.id,
                        playlistName = playlist?.name,
                        // The playlist's own headers win; otherwise the channel opens as VLC does.
                        headers = defaultLiveTvStreamHeaders(streamUrl) + pendingHeaders,
                        streamType = pendingStreamType,
                        epgId = info?.epgId?.takeIf(String::isNotBlank),
                        drm = pendingDrm.build(),
                        catchup = if (info?.catchupOff == true) null else info?.catchup ?: headerCatchup,
                        tvgName = info?.tvgName?.takeIf(String::isNotBlank),
                    )
                    pendingInfo = null
                    pendingHeaders.clear()
                    pendingStreamType = null
                    pendingDrm.clear()
                }
            }
        }

    return channels.distinctBy { it.streamUrl }
}

private data class M3uInfo(
    val name: String,
    val logoUrl: String?,
    val group: String?,
    val epgId: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val catchup: LiveTvCatchup? = null,
    // catchup="0"/"false" explicito: vence o padrao do cabecalho.
    val catchupOff: Boolean = false,
    val tvgName: String? = null,
)

private fun parseExtInf(line: String): M3uInfo {
    val name = line.substring(extInfNameDelimiterIndex(line) + 1)
        .trim()
        .ifBlank {
            readM3uAttribute(line, "tvg-name").orEmpty()
        }
    val headers = buildMap {
        (readM3uAttribute(line, "http-user-agent") ?: readM3uAttribute(line, "user-agent"))
            ?.let { put("User-Agent", it) }
        (
            readM3uAttribute(line, "http-referrer")
                ?: readM3uAttribute(line, "http-referer")
                ?: readM3uAttribute(line, "referrer")
                ?: readM3uAttribute(line, "referer")
            )?.let { put("Referer", it) }
    }
    return M3uInfo(
        name = name,
        logoUrl = readM3uAttribute(line, "tvg-logo"),
        group = readM3uAttribute(line, "group-title"),
        epgId = readM3uAttribute(line, "tvg-id"),
        headers = headers,
        catchup = parseM3uCatchup(line),
        catchupOff = isM3uCatchupOff(line),
        tvgName = readM3uAttribute(line, "tvg-name"),
    )
}

private val M3U_CATCHUP_OFF = setOf("0", "false", "none", "no", "off")

/**
 * Catch-up declarado no M3U (#EXTINF ou cabeçalho #EXTM3U): catchup /
 * catchup-type (default, append, shift, flussonic, xc...), catchup-days,
 * catchup-source (template), catchup-correction e a forma timeshift
 * (timeshift="7" = 7 dias). Sem declaração — ou desligado
 * (0/false/none) — null: nenhuma promessa de reprise na tela.
 */
internal fun isM3uCatchupOff(line: String): Boolean {
    val type = (readM3uAttributeValue(line, "catchup") ?: readM3uAttributeValue(line, "catchup-type"))
        ?.trim()?.lowercase()
    return type in M3U_CATCHUP_OFF
}

internal fun parseM3uCatchup(line: String): LiveTvCatchup? {
    val source = readM3uAttribute(line, "catchup-source")?.takeIf(String::isNotBlank)
    val timeshift = readM3uAttributeValue(line, "timeshift")
    var type = (readM3uAttributeValue(line, "catchup") ?: readM3uAttributeValue(line, "catchup-type"))
        ?.trim()?.lowercase()?.takeIf(String::isNotBlank)
    if (type in M3U_CATCHUP_OFF) return null
    if (type == null && timeshift != null) type = "shift"
    if (type == null && source != null) type = "default"
    if (type == null) return null
    // catchup="1" declara sem dizer o formato: com template é default,
    // sem template o shift/Xtream resolve pela URL.
    if (type in setOf("1", "true", "yes")) type = if (source != null) "default" else "shift"
    val days = readM3uAttributeValue(line, "catchup-days")?.toIntOrNull()
        ?: readM3uAttributeValue(line, "timeshift-days")?.toIntOrNull()
        ?: timeshift?.toIntOrNull()?.takeIf { it > 0 }
        ?: 1
    if (days <= 0) return null
    return LiveTvCatchup(
        type = type,
        source = source,
        days = days,
        correctionHours = readM3uAttributeValue(line, "catchup-correction")?.toDoubleOrNull() ?: 0.0,
    )
}

/** Atributo M3U com ou sem aspas (catchup=7 aparece sem aspas em lista real). */
private fun readM3uAttributeValue(line: String, key: String): String? {
    readM3uAttribute(line, key)?.let { return it }
    val regex = Regex("""(?i)(?:^|[\s,])""" + Regex.escape(key) + """=([^\s,"]+)""")
    return regex.find(line)?.groupValues?.get(1)?.trim()?.takeIf(String::isNotBlank)
}

private fun extInfNameDelimiterIndex(line: String): Int {
    var inQuotes = false
    line.forEachIndexed { index, char ->
        when {
            char == '"' -> inQuotes = !inQuotes
            char == ',' && !inQuotes -> return index
        }
    }
    return line.lastIndex
}

private fun parseVlcOption(option: String): Pair<String, String>? {
    val key = option.substringBefore('=', missingDelimiterValue = "").trim().lowercase()
    val value = option.substringAfter('=', missingDelimiterValue = "").trim().trim('"')
    if (value.isBlank()) return null
    return when (key) {
        "http-user-agent" -> "User-Agent" to value
        "http-referrer", "http-referer" -> "Referer" to value
        "http-origin" -> "Origin" to value
        "http-cookie" -> "Cookie" to value
        else -> null
    }
}

private fun parseExtHttp(json: String): Map<String, String> = runCatching {
    val element = m3uJson.parseToJsonElement(json.trim()) as? JsonObject ?: return emptyMap()
    element.mapNotNull { (key, value) ->
        val content = (value as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
        content?.let { key.trim() to it }
    }.toMap()
}.getOrDefault(emptyMap())

private class PendingKodiDrm {
    var licenseType: String? = null
    var licenseKey: String? = null

    fun build(): PlaybackDrm? = parseKodiDrm(licenseType, licenseKey, ::parseM3uHeaderQuery)

    fun clear() {
        licenseType = null
        licenseKey = null
    }
}

private fun parseKodiProp(
    property: String,
    headers: MutableMap<String, String>,
    drm: PendingKodiDrm,
): String? {
    val key = property.substringBefore('=', missingDelimiterValue = "").trim().lowercase()
    val value = property.substringAfter('=', missingDelimiterValue = "").trim()
    if (value.isBlank()) return null
    return when (key) {
        "inputstream.adaptive.manifest_type" -> when (value.lowercase()) {
            "mpd", "dash" -> "dash"
            "hls", "m3u8" -> "hls"
            "ism", "isml", "smoothstreaming" -> "ss"
            else -> null
        }
        "mimetype" -> when {
            value.contains("mpegurl", ignoreCase = true) -> "hls"
            value.contains("dash", ignoreCase = true) -> "dash"
            else -> null
        }
        "inputstream.adaptive.stream_headers",
        "inputstream.adaptive.common_headers",
        "inputstream.adaptive.manifest_headers" -> {
            parseM3uHeaderQuery(value).forEach { (headerKey, headerValue) -> headers.putM3uHeader(headerKey, headerValue) }
            null
        }
        "inputstream.adaptive.license_type" -> {
            drm.licenseType = value
            null
        }
        "inputstream.adaptive.license_key" -> {
            drm.licenseKey = value
            null
        }
        "inputstream.adaptive.drm_legacy" -> {
            val parts = value.split('|', limit = 2)
            drm.licenseType = parts.first()
            drm.licenseKey = parts.getOrNull(1)
            null
        }
        else -> null
    }
}

private fun splitM3uStreamUrl(line: String): Pair<String, Map<String, String>> {
    val separator = line.indexOf('|')
    if (separator < 0) return line.trim() to emptyMap()
    return line.substring(0, separator).trim() to parseM3uHeaderQuery(line.substring(separator + 1))
}

private fun parseM3uHeaderQuery(query: String): Map<String, String> =
    query.split('&')
        .mapNotNull { parameter ->
            val key = parameter.substringBefore('=', missingDelimiterValue = "").trim().decodeM3uComponent()
            val value = parameter.substringAfter('=', missingDelimiterValue = "").trim().trim('"').decodeM3uComponent()
            if (key.isBlank() || value.isBlank()) null else key to value
        }
        .toMap()

private fun String.decodeM3uComponent(): String =
    if ('%' in this) runCatching { decodeURLQueryComponent() }.getOrDefault(this) else this

private fun MutableMap<String, String>.putM3uHeader(rawKey: String, value: String) {
    val trimmedValue = value.trim()
    if (trimmedValue.isBlank()) return
    val key = when (rawKey.trim().lowercase()) {
        "user-agent", "useragent", "http-user-agent" -> "User-Agent"
        "referer", "referrer", "http-referer", "http-referrer" -> "Referer"
        "origin", "http-origin" -> "Origin"
        "cookie", "http-cookie" -> "Cookie"
        else -> rawKey.trim()
    }
    if (key.isBlank() || key.any { it.isWhitespace() || it == ':' }) return
    keys.firstOrNull { it.equals(key, ignoreCase = true) }?.let(::remove)
    put(key, trimmedValue)
}

private val m3uJson = Json { ignoreUnknownKeys = true; isLenient = true }

private fun readM3uAttribute(line: String, key: String): String? {
    val marker = "$key=\""
    val start = line.indexOf(marker, ignoreCase = true)
    if (start < 0) return null
    val valueStart = start + marker.length
    val valueEnd = line.indexOf('"', startIndex = valueStart).takeIf { it >= 0 } ?: return null
    return line.substring(valueStart, valueEnd).trim()
}

private fun createUrlPlaylist(url: String, customName: String? = null): LiveTvPlaylist =
    LiveTvPlaylist(
        id = stablePlaylistId(url, 0),
        name = customName?.trim()?.takeIf(String::isNotBlank) ?: playlistNameFromUrl(url),
        type = LiveTvPlaylistType.Url,
        source = url,
    )

private fun playlistNameFromUrl(url: String): String {
    val trimmed = url.trim()
    val fileName = trimmed
        .substringBefore('?')
        .substringAfterLast('/')
        .substringBeforeLast('.', missingDelimiterValue = "")
        .trim()
    if (fileName.isNotBlank()) return fileName

    return trimmed
        .substringAfter("://", missingDelimiterValue = trimmed)
        .substringBefore('/')
        .trim()
        .ifBlank { "M3U playlist" }
}

private fun List<LiveTvPlaylist>.firstUrlSource(): String =
    firstOrNull { it.type == LiveTvPlaylistType.Url }?.source.orEmpty()

private fun List<LiveTvPlaylist>.firstEnabledUrlSource(): String =
    firstOrNull { it.isEnabled && it.type == LiveTvPlaylistType.Url }?.source.orEmpty()

private fun decodePlaylistEnabled(value: String?): Boolean =
    value?.equals("false", ignoreCase = true) != true

private const val playlistRecordSeparator = "\u001E"
private const val playlistFieldSeparator = "\u001F"

private fun encodePlaylists(playlists: List<LiveTvPlaylist>): String =
    playlists.joinToString(playlistRecordSeparator) { playlist ->
        listOf(
            playlist.id,
            playlist.name,
            playlist.type.name,
            playlist.source,
            playlist.isEnabled.toString(),
            playlist.localFileReference.orEmpty(),
        ).joinToString(playlistFieldSeparator) { escapePlaylistField(it) }
    }

private fun decodePlaylists(blob: String): List<LiveTvPlaylist> =
    blob
        .split(playlistRecordSeparator)
        .mapNotNull { record ->
            if (record.isBlank()) return@mapNotNull null
            val fields = record.split(playlistFieldSeparator).map(::unescapePlaylistField)
            val type = fields.getOrNull(2)?.let { raw ->
                runCatching { LiveTvPlaylistType.valueOf(raw) }.getOrNull()
            } ?: return@mapNotNull null
            LiveTvPlaylist(
                id = fields.getOrNull(0)?.takeIf(String::isNotBlank) ?: return@mapNotNull null,
                name = fields.getOrNull(1)?.takeIf(String::isNotBlank) ?: "M3U playlist",
                type = type,
                source = fields.getOrNull(3)?.takeIf(String::isNotBlank) ?: return@mapNotNull null,
                isEnabled = decodePlaylistEnabled(fields.getOrNull(4)),
                localFileReference = fields.getOrNull(5)?.takeIf(String::isNotBlank),
            )
        }

private fun escapePlaylistField(value: String): String =
    value
        .replace("%", "%25")
        .replace(playlistRecordSeparator, "%1E")
        .replace(playlistFieldSeparator, "%1F")

private fun unescapePlaylistField(value: String): String =
    value
        .replace("%1F", playlistFieldSeparator)
        .replace("%1E", playlistRecordSeparator)
        .replace("%25", "%")

private fun encodeEpgSources(sources: List<LiveTvEpgSource>): String =
    sources.joinToString(playlistRecordSeparator) { source ->
        listOf(
            source.id,
            source.name,
            source.url,
            source.isEnabled.toString(),
        ).joinToString(playlistFieldSeparator) { escapePlaylistField(it) }
    }

private fun decodeEpgSources(blob: String): List<LiveTvEpgSource> =
    blob
        .split(playlistRecordSeparator)
        .mapNotNull { record ->
            if (record.isBlank()) return@mapNotNull null
            val fields = record.split(playlistFieldSeparator).map(::unescapePlaylistField)
            val url = fields.getOrNull(2)?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            LiveTvEpgSource(
                id = fields.getOrNull(0)?.takeIf(String::isNotBlank) ?: return@mapNotNull null,
                name = fields.getOrNull(1)?.takeIf(String::isNotBlank) ?: epgSourceNameFromUrl(url),
                url = url,
                isEnabled = decodePlaylistEnabled(fields.getOrNull(3)),
            )
        }

private fun epgSourceNameFromUrl(url: String): String {
    val trimmed = url.trim()
    val fileName = trimmed
        .substringBefore('?')
        .substringAfterLast('/')
        .removeSuffix(".gz")
        .removeSuffix(".GZ")
        .substringBeforeLast('.', missingDelimiterValue = "")
        .trim()
    if (fileName.isNotBlank() && !fileName.equals("xmltv", ignoreCase = true)) return fileName

    return trimmed
        .substringAfter("://", missingDelimiterValue = trimmed)
        .substringBefore('/')
        .trim()
        .ifBlank { "EPG" }
}

private fun stableEpgSourceId(source: String, index: Int): String =
    "epg:${source.hashCode().toUInt().toString(16)}:$index"

private fun stableChannelId(streamUrl: String, index: Int): String =
    "live:${streamUrl.hashCode().toUInt().toString(16)}:$index"

private fun stablePlaylistId(source: String, index: Int): String =
    "playlist:${source.hashCode().toUInt().toString(16)}:$index"
