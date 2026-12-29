package com.nuvio.app.features.livetv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import co.touchlab.kermit.Logger
import com.nuvio.app.core.storage.AppFileCache
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.dismissNuvioBottomSheet
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.addons.httpGetTextWithHeaders
import com.nuvio.app.features.downloads.DownloadEnqueueResult
import com.nuvio.app.features.downloads.DownloadsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_on_demand_episode
import nuvio.composeapp.generated.resources.live_tv_on_demand_no_episodes
import nuvio.composeapp.generated.resources.live_tv_on_demand_recently_added
import nuvio.composeapp.generated.resources.live_tv_vod_match_title
import nuvio.composeapp.generated.resources.live_tv_vod_show_more
import nuvio.composeapp.generated.resources.action_play
import nuvio.composeapp.generated.resources.live_tv_on_demand_season
import nuvio.composeapp.generated.resources.live_tv_vod_download
import nuvio.composeapp.generated.resources.live_tv_vod_error_empty_catalog
import nuvio.composeapp.generated.resources.live_tv_vod_error_invalid_list
import nuvio.composeapp.generated.resources.live_tv_vod_error_local_file_missing
import nuvio.composeapp.generated.resources.live_tv_vod_error_login_refused
import nuvio.composeapp.generated.resources.live_tv_vod_error_no_stream
import nuvio.composeapp.generated.resources.live_tv_vod_error_source_failed
import nuvio.composeapp.generated.resources.live_tv_vod_error_source_unavailable
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

// ---------------------------------------------------------------------------------------------
// Models
// ---------------------------------------------------------------------------------------------

enum class LiveTvVodKind { Movies, Series }

data class LiveTvVodCategory(
    val id: String,
    val name: String,
)

data class LiveTvVodItem(
    val id: String,
    val remoteId: String,
    val kind: LiveTvVodKind,
    val name: String,
    val posterUrl: String? = null,
    val categoryId: String? = null,
    val rating: Double? = null,
    val plot: String? = null,
    val year: String? = null,
    val extension: String? = null,
    val addedSeconds: Long? = null,
    // Fonte de onde veio (mescla de fontes sem colisao) e, no M3U, a
    // URL direta do titulo; no Xtream a URL deriva da conta ao tocar.
    val sourceId: String = LIVE_TV_VOD_LEGACY_XTREAM_SOURCE_ID,
    val sourceName: String = "Xtream",
    val streamUrl: String? = null,
    val headers: Map<String, String> = emptyMap(),
)

data class LiveTvVodEpisode(
    val id: String,
    val season: Int,
    val episodeNumber: Int,
    val title: String,
    val plot: String? = null,
    val imageUrl: String? = null,
    val durationText: String? = null,
    val streamUrl: String,
    val extension: String,
    val headers: Map<String, String> = emptyMap(),
)

data class LiveTvVodCatalog(
    val categories: List<LiveTvVodCategory> = emptyList(),
    val items: List<LiveTvVodItem> = emptyList(),
)

/** What the app shell needs to open an On Demand title in the regular (seekable) player. */
data class LiveTvVodPlayback(
    val id: String,
    val title: String,
    val streamUrl: String,
    val headers: Map<String, String>,
    val streamType: String?,
    val posterUrl: String?,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val episodeTitle: String? = null,
    val episodeThumbnail: String? = null,
)

data class LiveTvVodCatalogState(
    val isLoading: Boolean = false,
    val hasLoaded: Boolean = false,
    val errorMessage: String? = null,
    val catalog: LiveTvVodCatalog = LiveTvVodCatalog(),
)

data class LiveTvVodEpisodesState(
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
    val episodes: List<LiveTvVodEpisode> = emptyList(),
)

data class LiveTvOnDemandUiState(
    val movies: LiveTvVodCatalogState = LiveTvVodCatalogState(),
    val series: LiveTvVodCatalogState = LiveTvVodCatalogState(),
    val episodes: Map<String, LiveTvVodEpisodesState> = emptyMap(),
) {
    fun catalog(kind: LiveTvVodKind): LiveTvVodCatalogState = when (kind) {
        LiveTvVodKind.Movies -> movies
        LiveTvVodKind.Series -> series
    }
}

// ---------------------------------------------------------------------------------------------
// Repository (fontes VOD da pessoa: Xtream da TV + fontes VOD M3U/Xtream)
// ---------------------------------------------------------------------------------------------

// Cache sensato: memoria e disco por fonte+tipo, 30 min de validade.
// Lista grande parseia fora da Main; atualizar forca rede; falha de
// rede com cache em disco mostra o cache e avisa, nao apaga o catalogo.
private const val LIVE_TV_VOD_CACHE_TTL_MILLIS = 30L * 60L * 1000L

private class LiveTvVodSourceCatalog(
    val catalog: LiveTvVodCatalog,
    val episodesBySeriesId: Map<String, List<LiveTvVodEpisode>> = emptyMap(),
    val loadedAtMillis: Long,
    val warning: String? = null,
)

object LiveTvOnDemandRepository {
    private val log = Logger.withTag("LiveTvOnDemand")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _uiState = MutableStateFlow(LiveTvOnDemandUiState())
    val uiState: StateFlow<LiveTvOnDemandUiState> = _uiState.asStateFlow()

    private var sourcesSignature: String? = null
    private val catalogJobs = mutableMapOf<LiveTvVodKind, Job>()
    // Catalogo cru (sem correspondencia manual) por tipo: a tela
    // recebe a versao com override aplicado e desfazer a correcao
    // volta ao dado da fonte sem recarregar.
    private val rawCatalogs = mutableMapOf<LiveTvVodKind, LiveTvVodCatalog>()
    // StateFlow p/ leitura/escrita segura entre Main e Default.
    private val memoryCache = MutableStateFlow<Map<String, LiveTvVodSourceCatalog>>(emptyMap())

    private fun resolvedSources(): List<LiveTvResolvedVodSource> =
        liveTvResolvedVodSources(LiveTvRepository.uiState.value)

    private fun signatureOf(sources: List<LiveTvResolvedVodSource>): String =
        sources.joinToString(";") { it.signature() }

    /** Fontes mudaram (cadastro/remocao/interruptor/conta Xtream). */
    fun onSourcesChanged() {
        val signature = signatureOf(resolvedSources())
        if (sourcesSignature == signature) return
        sourcesSignature = signature
        catalogJobs.values.forEach(Job::cancel)
        catalogJobs.clear()
        rawCatalogs.clear()
        memoryCache.value = emptyMap()
        _uiState.value = LiveTvOnDemandUiState()
    }

    /** Remover a fonte apaga o cache dela (memoria e disco). */
    fun forgetSource(sourceId: String) {
        memoryCache.update { current ->
            current.filterKeys { key -> !key.startsWith("$sourceId|") }
        }
        LiveTvVodKind.entries.forEach { kind ->
            runCatching { AppFileCache.write(vodCachePath(sourceId, kind), "") }
        }
        onSourcesChanged()
    }

    /** Copia de config de outro perfil: nada do perfil anterior fica. */
    fun resetAll() {
        catalogJobs.values.forEach(Job::cancel)
        catalogJobs.clear()
        rawCatalogs.clear()
        memoryCache.value = emptyMap()
        sourcesSignature = null
        _uiState.value = LiveTvOnDemandUiState()
    }

    fun ensureLoaded(kind: LiveTvVodKind) {
        onSourcesChanged()
        if (resolvedSources().isEmpty()) return
        val current = _uiState.value.catalog(kind)
        if (current.hasLoaded || current.isLoading) return
        load(kind, force = false)
    }

    fun refresh(kind: LiveTvVodKind) {
        onSourcesChanged()
        if (resolvedSources().isEmpty()) return
        load(kind, force = true)
    }

    private fun load(kind: LiveTvVodKind, force: Boolean) {
        val sources = resolvedSources()
        catalogJobs[kind]?.cancel()
        LiveTvVodMatchRepository.ensureLoaded()
        // Progressivo: cada fonte publica assim que chega (cache em
        // disco primeiro), sem esperar a lista inteira das outras.
        // No refresh o catalogo atual fica na tela ate a primeira
        // fonte nova chegar, ai troca de uma vez p/ nao misturar.
        updateCatalog(kind) { it.copy(isLoading = true, errorMessage = null) }
        catalogJobs[kind] = scope.launch {
            val catalogs = mutableListOf<LiveTvVodCatalog>()
            val problems = mutableListOf<String>()
            fun publish(isLoading: Boolean) {
                val merged = LiveTvVodCatalog(
                    categories = catalogs.flatMap { it.categories }.distinctBy { it.id },
                    items = catalogs.flatMap { it.items }.distinctBy { it.id },
                )
                rawCatalogs[kind] = merged
                updateCatalog(kind) {
                    LiveTvVodCatalogState(
                        isLoading = isLoading,
                        hasLoaded = true,
                        errorMessage = problems.takeIf { it.isNotEmpty() }?.joinToString("\n"),
                        catalog = applyVodMatchOverrides(merged),
                    )
                }
            }
            // Sequencial por fonte: painel IPTV nao gosta de rajada e
            // o cache fica consistente; parse/rede fora da Main.
            sources.forEach { source ->
                val result = runCatching {
                    withContext(Dispatchers.Default) {
                        fetchSourceCatalog(source, kind, force)
                    }
                }
                result.fold(
                    onSuccess = { fetched ->
                        catalogs += fetched.catalog
                        fetched.warning?.let { warning -> problems += warning }
                    },
                    onFailure = { error ->
                        if (error is CancellationException) throw error
                        // So o tipo do erro vai pro log: a mensagem pode
                        // trazer a URL da lista com a credencial.
                        log.w { "VOD source ${source.type.name} failed: ${error::class.simpleName}" }
                        problems += vodErrorText(error, source.name)
                    },
                )
                publish(isLoading = true)
            }
            publish(isLoading = false)
        }
    }

    private fun applyVodMatchOverrides(catalog: LiveTvVodCatalog): LiveTvVodCatalog {
        val overrides = LiveTvVodMatchRepository.overrides.value
        if (overrides.isEmpty()) return catalog
        return catalog.copy(
            items = catalog.items.map { item -> item.withVodMatchOverride(overrides[item.id]) },
        )
    }

    /** Correcao manual mudou: republica do cru, sem rede. */
    fun onVodMatchOverridesChanged() {
        LiveTvVodKind.entries.forEach { kind ->
            val raw = rawCatalogs[kind] ?: return@forEach
            updateCatalog(kind) { current ->
                current.copy(catalog = applyVodMatchOverrides(raw))
            }
        }
    }

    private suspend fun fetchSourceCatalog(
        source: LiveTvResolvedVodSource,
        kind: LiveTvVodKind,
        force: Boolean,
    ): LiveTvVodSourceCatalog {
        val now = Clock.System.now().toEpochMilliseconds()
        val cacheKey = "${source.id}|${kind.name}"
        if (!force) {
            memoryCache.value[cacheKey]
                ?.takeIf { now - it.loadedAtMillis < LIVE_TV_VOD_CACHE_TTL_MILLIS }
                ?.let { cached -> return cached }
            loadDiskCache(source, kind)
                ?.takeIf { now - it.loadedAtMillis < LIVE_TV_VOD_CACHE_TTL_MILLIS }
                ?.also { cached -> memoryCache.update { it + (cacheKey to cached) } }
                ?.let { cached -> return cached }
        }
        return try {
            val fetched = when (source.type) {
                LiveTvVodSourceType.Xtream -> LiveTvVodSourceCatalog(
                    catalog = fetchXtreamVodCatalog(
                        settings = source.xtreamSettings(),
                        kind = kind,
                        sourceId = source.id,
                        sourceName = source.name,
                    ),
                    loadedAtMillis = now,
                )
                LiveTvVodSourceType.M3uUrl,
                LiveTvVodSourceType.M3uLocalFile,
                -> {
                    // Arquivo local: atualizar rele o arquivo escolhido;
                    // sumiu/moveu vira erro claro, cache em disco (se
                    // houver) continua aparecendo com o aviso.
                    val payload = if (source.type == LiveTvVodSourceType.M3uLocalFile) {
                        try {
                            readLiveTvLocalPlaylistFile(source.url)
                        } catch (error: LiveTvLocalPlaylistFileMissingException) {
                            throw LiveTvVodException(LiveTvVodError.LocalFileMissing, source.name)
                        }
                    } else {
                        httpGetTextWithHeaders(source.url, liveTvVodRequestHeaders)
                    }
                    val parsed = parseLiveTvVodM3u(payload, source.id, source.name)
                    // A lista traz filmes e series juntos: os dois
                    // catalogos entram no cache de uma vez.
                    val movies = LiveTvVodSourceCatalog(parsed.movies, loadedAtMillis = now)
                    val series = LiveTvVodSourceCatalog(
                        catalog = parsed.series,
                        episodesBySeriesId = parsed.episodesBySeriesId,
                        loadedAtMillis = now,
                    )
                    memoryCache.update { current ->
                        current +
                            ("${source.id}|${LiveTvVodKind.Movies.name}" to movies) +
                            ("${source.id}|${LiveTvVodKind.Series.name}" to series)
                    }
                    saveDiskCache(source, LiveTvVodKind.Movies, movies)
                    saveDiskCache(source, LiveTvVodKind.Series, series)
                    if (kind == LiveTvVodKind.Movies) movies else series
                }
            }
            memoryCache.update { it + (cacheKey to fetched) }
            if (source.type == LiveTvVodSourceType.Xtream) {
                saveDiskCache(source, kind, fetched)
            }
            fetched
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            // Rede falhou mas ha catalogo em disco: mostra o cache e
            // avisa, em vez de esvaziar a tela.
            val disk = loadDiskCache(source, kind)
            if (disk != null && disk.catalog.items.isNotEmpty()) {
                val withWarning = LiveTvVodSourceCatalog(
                    catalog = disk.catalog,
                    episodesBySeriesId = disk.episodesBySeriesId,
                    loadedAtMillis = disk.loadedAtMillis,
                    warning = vodErrorText(error, source.name),
                )
                memoryCache.update { it + (cacheKey to withWarning) }
                withWarning
            } else {
                throw error
            }
        }
    }

    fun ensureEpisodes(series: LiveTvVodItem) {
        onSourcesChanged()
        val existing = _uiState.value.episodes[series.id]
        if (existing != null && (existing.isLoading || existing.errorMessage == null)) return
        _uiState.value = _uiState.value.copy(
            episodes = _uiState.value.episodes + (series.id to LiveTvVodEpisodesState(isLoading = true)),
        )
        scope.launch {
            val result = try {
                val episodes = withContext(Dispatchers.Default) { loadEpisodes(series) }
                if (episodes.isEmpty()) {
                    LiveTvVodEpisodesState(
                        isLoading = false,
                        errorMessage = getString(
                            Res.string.live_tv_vod_error_no_stream,
                            series.sourceName,
                        ),
                    )
                } else {
                    LiveTvVodEpisodesState(isLoading = false, episodes = episodes)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                log.w { "VOD episodes failed: ${error::class.simpleName}" }
                LiveTvVodEpisodesState(
                    isLoading = false,
                    errorMessage = vodErrorText(error, series.sourceName),
                )
            }
            _uiState.value = _uiState.value.copy(episodes = _uiState.value.episodes + (series.id to result))
        }
    }

    private suspend fun loadEpisodes(series: LiveTvVodItem): List<LiveTvVodEpisode> {
        val source = resolvedSources().firstOrNull { it.id == series.sourceId }
            ?: throw LiveTvVodException(LiveTvVodError.SourceUnavailable, series.sourceName)
        return when (source.type) {
            LiveTvVodSourceType.Xtream -> fetchXtreamSeriesEpisodes(
                settings = source.xtreamSettings(),
                seriesId = series.remoteId,
                sourceName = source.name,
            )
            LiveTvVodSourceType.M3uUrl,
            LiveTvVodSourceType.M3uLocalFile,
            -> {
                val cached = fetchSourceCatalog(source, LiveTvVodKind.Series, force = false)
                cached.episodesBySeriesId[series.id].orEmpty()
            }
        }
    }

    fun moviePlayback(item: LiveTvVodItem): LiveTvVodPlayback? {
        val streamUrl = item.streamUrl?.takeIf(String::isNotBlank) ?: run {
            val source = resolvedSources().firstOrNull { it.id == item.sourceId }
                ?: return null
            if (source.type != LiveTvVodSourceType.Xtream) return null
            xtreamMovieStreamUrl(source.xtreamSettings(), item)
        }
        return LiveTvVodPlayback(
            id = item.id,
            title = item.name,
            streamUrl = streamUrl,
            headers = item.headers.ifEmpty { liveTvVodRequestHeaders },
            streamType = item.extension ?: "mp4",
            posterUrl = item.posterUrl,
        )
    }

    fun episodePlayback(series: LiveTvVodItem, episode: LiveTvVodEpisode): LiveTvVodPlayback =
        LiveTvVodPlayback(
            id = "${series.id}:${episode.id}",
            title = series.name,
            streamUrl = episode.streamUrl,
            headers = episode.headers.ifEmpty { liveTvVodRequestHeaders },
            streamType = episode.extension,
            posterUrl = series.posterUrl,
            seasonNumber = episode.season,
            episodeNumber = episode.episodeNumber,
            episodeTitle = episode.title,
            episodeThumbnail = episode.imageUrl,
        )

    /** Download pelo caminho existente (mesma fila/gates dos demais). */
    fun downloadMovie(item: LiveTvVodItem): DownloadEnqueueResult {
        val playback = moviePlayback(item) ?: return DownloadEnqueueResult.MissingUrl
        return DownloadsRepository.enqueueDirectVod(
            videoId = item.id,
            parentMetaId = item.id,
            title = item.name,
            poster = item.posterUrl,
            seasonNumber = null,
            episodeNumber = null,
            episodeTitle = null,
            episodeThumbnail = null,
            episodeOverview = item.plot,
            sourceName = item.sourceName,
            sourceUrl = playback.streamUrl,
            sourceHeaders = playback.headers,
        )
    }

    fun downloadEpisode(series: LiveTvVodItem, episode: LiveTvVodEpisode): DownloadEnqueueResult {
        if (episode.streamUrl.isBlank()) return DownloadEnqueueResult.MissingUrl
        val playback = episodePlayback(series, episode)
        return DownloadsRepository.enqueueDirectVod(
            videoId = playback.id,
            parentMetaId = series.id,
            title = series.name,
            poster = series.posterUrl,
            seasonNumber = episode.season,
            episodeNumber = episode.episodeNumber,
            episodeTitle = episode.title,
            episodeThumbnail = episode.imageUrl,
            episodeOverview = episode.plot,
            sourceName = series.sourceName,
            sourceUrl = playback.streamUrl,
            sourceHeaders = playback.headers,
        )
    }

    private fun updateCatalog(kind: LiveTvVodKind, transform: (LiveTvVodCatalogState) -> LiveTvVodCatalogState) {
        val state = _uiState.value
        _uiState.value = when (kind) {
            LiveTvVodKind.Movies -> state.copy(movies = transform(state.movies))
            LiveTvVodKind.Series -> state.copy(series = transform(state.series))
        }
    }

    // Cache em disco por fonte+tipo. A assinatura guarda hash da
    // configuracao, nao a credencial; os itens M3U guardam a URL
    // direta (como o cache de canais ja guarda a URL do canal) e os
    // Xtream nao guardam URL nenhuma (deriva da conta ao tocar).
    private fun vodCachePath(sourceId: String, kind: LiveTvVodKind): String =
        "live_tv/vod_${sourceId.hashCode().toUInt().toString(16)}_${kind.name.lowercase()}.json"

    private fun loadDiskCache(
        source: LiveTvResolvedVodSource,
        kind: LiveTvVodKind,
    ): LiveTvVodSourceCatalog? = runCatching {
        val payload = AppFileCache.read(vodCachePath(source.id, kind))
            ?.takeIf(String::isNotBlank) ?: return null
        val decoded = vodCacheJson.decodeFromString<CachedVodCatalogPayload>(payload)
        if (decoded.signature != source.signature()) return null
        LiveTvVodSourceCatalog(
            catalog = LiveTvVodCatalog(
                categories = decoded.categories.map { LiveTvVodCategory(it.id, it.name) },
                items = decoded.items.map { it.toItem(kind) },
            ),
            episodesBySeriesId = decoded.episodes.mapValues { (_, episodes) ->
                episodes.map { it.toEpisode() }
            },
            loadedAtMillis = decoded.savedAtMillis,
        )
    }.getOrNull()

    private fun saveDiskCache(
        source: LiveTvResolvedVodSource,
        kind: LiveTvVodKind,
        fetched: LiveTvVodSourceCatalog,
    ) {
        runCatching {
            val payload = CachedVodCatalogPayload(
                signature = source.signature(),
                savedAtMillis = fetched.loadedAtMillis,
                categories = fetched.catalog.categories.map { CachedVodCategory(it.id, it.name) },
                items = fetched.catalog.items.map { CachedVodItem.from(it) },
                episodes = fetched.episodesBySeriesId.mapValues { (_, episodes) ->
                    episodes.map { CachedVodEpisode.from(it) }
                },
            )
            AppFileCache.write(
                vodCachePath(source.id, kind),
                vodCacheJson.encodeToString(payload),
            )
        }
    }
}

private val vodCacheJson = Json { ignoreUnknownKeys = true }

@Serializable
private data class CachedVodCategory(val id: String, val name: String)

@Serializable
private data class CachedVodItem(
    val id: String,
    val remoteId: String,
    val name: String,
    val posterUrl: String? = null,
    val categoryId: String? = null,
    val rating: Double? = null,
    val plot: String? = null,
    val year: String? = null,
    val extension: String? = null,
    val addedSeconds: Long? = null,
    val sourceId: String,
    val sourceName: String,
    val streamUrl: String? = null,
    val headers: Map<String, String> = emptyMap(),
) {
    fun toItem(kind: LiveTvVodKind): LiveTvVodItem = LiveTvVodItem(
        id = id,
        remoteId = remoteId,
        kind = kind,
        name = name,
        posterUrl = posterUrl,
        categoryId = categoryId,
        rating = rating,
        plot = plot,
        year = year,
        extension = extension,
        addedSeconds = addedSeconds,
        sourceId = sourceId,
        sourceName = sourceName,
        streamUrl = streamUrl,
        headers = headers,
    )

    companion object {
        fun from(item: LiveTvVodItem): CachedVodItem = CachedVodItem(
            id = item.id,
            remoteId = item.remoteId,
            name = item.name,
            posterUrl = item.posterUrl,
            categoryId = item.categoryId,
            rating = item.rating,
            plot = item.plot,
            year = item.year,
            extension = item.extension,
            addedSeconds = item.addedSeconds,
            sourceId = item.sourceId,
            sourceName = item.sourceName,
            streamUrl = item.streamUrl,
            headers = item.headers,
        )
    }
}

@Serializable
private data class CachedVodEpisode(
    val id: String,
    val season: Int,
    val episodeNumber: Int,
    val title: String,
    val plot: String? = null,
    val imageUrl: String? = null,
    val durationText: String? = null,
    val streamUrl: String,
    val extension: String,
    val headers: Map<String, String> = emptyMap(),
) {
    fun toEpisode(): LiveTvVodEpisode = LiveTvVodEpisode(
        id = id,
        season = season,
        episodeNumber = episodeNumber,
        title = title,
        plot = plot,
        imageUrl = imageUrl,
        durationText = durationText,
        streamUrl = streamUrl,
        extension = extension,
        headers = headers,
    )

    companion object {
        fun from(episode: LiveTvVodEpisode): CachedVodEpisode = CachedVodEpisode(
            id = episode.id,
            season = episode.season,
            episodeNumber = episode.episodeNumber,
            title = episode.title,
            plot = episode.plot,
            imageUrl = episode.imageUrl,
            durationText = episode.durationText,
            streamUrl = episode.streamUrl,
            extension = episode.extension,
            headers = episode.headers,
        )
    }
}

@Serializable
private data class CachedVodCatalogPayload(
    val signature: String,
    val savedAtMillis: Long,
    val categories: List<CachedVodCategory> = emptyList(),
    val items: List<CachedVodItem> = emptyList(),
    val episodes: Map<String, List<CachedVodEpisode>> = emptyMap(),
)

/** Motivo claro por fonte, sem URL nem credencial na tela. */
private suspend fun vodErrorText(error: Throwable, sourceName: String): String {
    val vodError = (error as? LiveTvVodException)?.error
    val message = error.message.orEmpty()
    return when {
        vodError == LiveTvVodError.InvalidList ->
            getString(Res.string.live_tv_vod_error_invalid_list, sourceName)
        vodError == LiveTvVodError.LoginRefused ||
            message.contains("401") || message.contains("403") ->
            getString(Res.string.live_tv_vod_error_login_refused, sourceName)
        vodError == LiveTvVodError.EmptyCatalog ->
            getString(Res.string.live_tv_vod_error_empty_catalog, sourceName)
        vodError == LiveTvVodError.NoStream ->
            getString(Res.string.live_tv_vod_error_no_stream, sourceName)
        vodError == LiveTvVodError.SourceUnavailable ->
            getString(Res.string.live_tv_vod_error_source_unavailable, sourceName)
        vodError == LiveTvVodError.LocalFileMissing ->
            getString(Res.string.live_tv_vod_error_local_file_missing, sourceName)
        else -> getString(
            Res.string.live_tv_vod_error_source_failed,
            sourceName,
            sanitizeVodErrorMessage(message).ifBlank { error::class.simpleName.orEmpty() },
        )
    }
}

internal fun filterLiveTvVodItems(
    items: List<LiveTvVodItem>,
    categoryId: String?,
    searchQuery: String,
): List<LiveTvVodItem> {
    val query = searchQuery.trim()
    return items.filter { item ->
        (categoryId == null || item.categoryId == categoryId) &&
            (query.isEmpty() || item.name.contains(query, ignoreCase = true))
    }
}


/** Fileira do On Demand: categoria (ou recentes) com os titulos dela. */
data class LiveTvVodSection(
    val categoryId: String?,
    val title: String,
    val items: List<LiveTvVodItem>,
    val totalCount: Int,
    val isRecentlyAdded: Boolean = false,
)

internal const val LIVE_TV_VOD_ROW_MAX_ITEMS = 30

/**
 * Agrupa por categoria na ordem das categorias, recentes primeiro
 * (so com data declarada pela fonte) e sem categoria por ultimo.
 * Fileira corta em [LIVE_TV_VOD_ROW_MAX_ITEMS]; o resto abre na
 * categoria. Agrupar e O(n) uma vez, fora da composicao das fileiras.
 */
internal fun buildLiveTvVodSections(
    categories: List<LiveTvVodCategory>,
    items: List<LiveTvVodItem>,
    recentlyAddedTitle: String,
    uncategorizedTitle: String,
): List<LiveTvVodSection> {
    if (items.isEmpty()) return emptyList()
    val sections = mutableListOf<LiveTvVodSection>()
    val recent = items
        .filter { (it.addedSeconds ?: 0L) > 0L }
        .sortedByDescending { it.addedSeconds }
    if (recent.isNotEmpty()) {
        sections += LiveTvVodSection(
            categoryId = null,
            title = recentlyAddedTitle,
            items = recent.take(LIVE_TV_VOD_ROW_MAX_ITEMS),
            totalCount = recent.size,
            isRecentlyAdded = true,
        )
    }
    val byCategory = items.groupBy { it.categoryId }
    categories.forEach { category ->
        val categoryItems = byCategory[category.id].orEmpty()
        if (categoryItems.isNotEmpty()) {
            sections += LiveTvVodSection(
                categoryId = category.id,
                title = category.name,
                items = categoryItems.take(LIVE_TV_VOD_ROW_MAX_ITEMS),
                totalCount = categoryItems.size,
            )
        }
    }
    val knownIds = categories.map { it.id }.toSet()
    val uncategorized = items.filter { it.categoryId == null || it.categoryId !in knownIds }
    if (uncategorized.isNotEmpty()) {
        sections += LiveTvVodSection(
            categoryId = null,
            title = uncategorizedTitle,
            items = uncategorized.take(LIVE_TV_VOD_ROW_MAX_ITEMS),
            totalCount = uncategorized.size,
        )
    }
    return sections
}

// ---------------------------------------------------------------------------------------------
// UI
// ---------------------------------------------------------------------------------------------

internal val LiveTvVodMinCellWidth = 104.dp

internal const val LIVE_TV_VOD_COUNT_ALL = " all"

@Composable
internal fun LiveTvOnDemandControls(
    kind: LiveTvVodKind,
    moviesLabel: String,
    seriesLabel: String,
    allLabel: String,
    categories: List<LiveTvVodCategory>,
    selectedCategoryId: String?,
    counts: Map<String, Int>,
    onKindSelected: (LiveTvVodKind) -> Unit,
    onCategorySelected: (String?) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(tokens.spacing.listGap),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8)) {
            LiveTvPanelFilterChip(
                label = moviesLabel,
                selected = kind == LiveTvVodKind.Movies,
                onClick = { onKindSelected(LiveTvVodKind.Movies) },
            )
            LiveTvPanelFilterChip(
                label = seriesLabel,
                selected = kind == LiveTvVodKind.Series,
                onClick = { onKindSelected(LiveTvVodKind.Series) },
            )
        }
        if (categories.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
                ) {
                    LiveTvPanelFilterChip(
                        label = allLabel,
                        selected = selectedCategoryId == null,
                        onClick = { onCategorySelected(null) },
                        count = counts[LIVE_TV_VOD_COUNT_ALL],
                    )
                    categories.forEach { category ->
                        LiveTvPanelFilterChip(
                            label = category.name,
                            selected = selectedCategoryId == category.id,
                            onClick = { onCategorySelected(category.id) },
                            count = counts[category.id] ?: 0,
                        )
                    }
                }
            }
        }
    }
}

internal fun LazyListScope.liveTvVodGrid(
    items: List<LiveTvVodItem>,
    columns: Int,
    gap: Dp,
    onItemClick: (LiveTvVodItem) -> Unit,
) {
    val rows = items.chunked(columns)
    items(
        count = rows.size,
        key = { index -> "vod-grid:$columns:${rows[index].first().id}" },
    ) { index ->
        val row = rows[index]
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            row.forEach { item ->
                LiveTvVodPosterCell(
                    item = item,
                    onClick = { onItemClick(item) },
                    modifier = Modifier.weight(1f),
                )
            }
            repeat(columns - row.size) {
                Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}


/**
 * Fileiras por categoria (visao "Todas"): a LazyColumn de fora so
 * compoe a fileira visivel e cada LazyRow so o poster visivel, entao
 * catalogo gigante nao trava a rolagem. Tocar o titulo da categoria
 * (ou a seta) abre a grade daquela categoria.
 */
internal fun LazyListScope.liveTvVodCategoryRows(
    sections: List<LiveTvVodSection>,
    onItemClick: (LiveTvVodItem) -> Unit,
    onCategoryClick: (String) -> Unit,
) {
    items(
        count = sections.size,
        key = { index ->
            val section = sections[index]
            "vod-section:" + (section.categoryId ?: if (section.isRecentlyAdded) "recent" else "uncategorized")
        },
    ) { index ->
        val section = sections[index]
        LiveTvVodCategoryRow(
            section = section,
            onItemClick = onItemClick,
            onCategoryClick = onCategoryClick,
        )
    }
}

@Composable
private fun LiveTvVodCategoryRow(
    section: LiveTvVodSection,
    onItemClick: (LiveTvVodItem) -> Unit,
    onCategoryClick: (String) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (section.categoryId != null) {
                        Modifier.clickable { onCategoryClick(section.categoryId) }
                    } else {
                        Modifier
                    },
                )
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = section.title,
                style = MaterialTheme.typography.titleSmall,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text(
                text = section.totalCount.toString(),
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.textMuted,
            )
            if (section.categoryId != null) {
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = tokens.colors.textMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(section.items, key = { item -> "vod-row:${section.categoryId}:${item.id}" }) { item ->
                LiveTvVodPosterCell(
                    item = item,
                    onClick = { onItemClick(item) },
                    modifier = Modifier.width(LiveTvVodMinCellWidth),
                )
            }
            if (section.categoryId != null && section.totalCount > section.items.size) {
                item(key = "vod-row-more:${section.categoryId}") {
                    Box(
                        modifier = Modifier
                            .width(LiveTvVodMinCellWidth)
                            .aspectRatio(2f / 3f)
                            .clip(tokens.shapes.compactCard)
                            .background(tokens.colors.surfaceCard)
                            .clickable { onCategoryClick(section.categoryId) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = tokens.colors.textSecondary,
                            )
                            Text(
                                text = stringResource(Res.string.live_tv_vod_show_more),
                                style = MaterialTheme.typography.labelLarge,
                                color = tokens.colors.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Skeleton de fileiras enquanto a primeira fonte nao chegou. */
internal fun LazyListScope.liveTvVodSkeletonRows() {
    items(count = 3, key = { index -> "vod-skeleton:$index" }) {
        val tokens = MaterialTheme.nuvio
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(160.dp)
                    .height(16.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(tokens.colors.surfaceCard),
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(count = 6, key = { index -> "vod-skeleton-cell:$index" }) {
                    Box(
                        modifier = Modifier
                            .width(LiveTvVodMinCellWidth)
                            .aspectRatio(2f / 3f)
                            .clip(tokens.shapes.compactCard)
                            .background(tokens.colors.surfaceCard),
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveTvVodPosterCell(
    item: LiveTvVodItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = modifier
            .clip(tokens.shapes.compactCard)
            .clickable(onClick = onClick)
            .padding(bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(tokens.shapes.compactCard)
                .background(tokens.colors.surfaceCard),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Movie,
                contentDescription = null,
                tint = tokens.colors.textMuted,
                modifier = Modifier.size(28.dp),
            )
            if (!item.posterUrl.isNullOrBlank()) {
                AsyncImage(
                    model = item.posterUrl,
                    contentDescription = item.name,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            item.rating?.let { rating ->
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.6f))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Star,
                        contentDescription = null,
                        tint = tokens.colors.warning,
                        modifier = Modifier.size(11.dp),
                    )
                    Text(
                        text = formatVodRating(rating),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                    )
                }
            }
        }
        Text(
            text = item.name,
            style = MaterialTheme.typography.labelLarge,
            color = tokens.colors.textPrimary,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        item.year?.let { year ->
            Text(
                text = year,
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.textMuted,
                maxLines = 1,
            )
        }
        Text(
            text = item.sourceName,
            style = MaterialTheme.typography.bodySmall,
            color = tokens.colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal fun formatVodRating(rating: Double): String {
    val normalized = if (rating > 10.0) rating / 10.0 else rating
    val tenths = (normalized * 10).toInt()
    return "${tenths / 10}.${tenths % 10}"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiveTvSeriesSheet(
    series: LiveTvVodItem,
    onEpisodeClick: (LiveTvVodEpisode) -> Unit,
    onEpisodeDownload: (LiveTvVodEpisode) -> Unit,
    onDismiss: () -> Unit,
    onCorrectMatchClick: () -> Unit = {},
) {
    val tokens = MaterialTheme.nuvio
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val coroutineScope = rememberCoroutineScope()
    val dismiss: () -> Unit = {
        coroutineScope.launch { dismissNuvioBottomSheet(sheetState = sheetState, onDismiss = onDismiss) }
    }
    // Fecha a folha antes do player girar a tela (lote 1 Enhanced).
    val closeThenPlay: (() -> Unit) -> Unit = { action ->
        coroutineScope.launch {
            dismissNuvioBottomSheet(sheetState = sheetState, onDismiss = onDismiss)
            action()
        }
    }
    LaunchedEffect(series.id) {
        LiveTvOnDemandRepository.ensureEpisodes(series)
    }
    val uiState by LiveTvOnDemandRepository.uiState.collectAsState()
    val episodesState = uiState.episodes[series.id] ?: LiveTvVodEpisodesState()
    val seasons = remember(episodesState.episodes) { episodesState.episodes.map { it.season }.distinct() }
    var selectedSeason by rememberSaveable(series.id) { mutableStateOf<Int?>(null) }
    val activeSeason = selectedSeason?.takeIf { it in seasons } ?: seasons.firstOrNull()
    val seasonEpisodes = remember(episodesState.episodes, activeSeason) {
        episodesState.episodes.filter { it.season == activeSeason }
    }

    NuvioModalBottomSheet(
        scrollContent = false,
        onDismissRequest = dismiss,
        sheetState = sheetState,
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .width(84.dp)
                            .aspectRatio(2f / 3f)
                            .clip(tokens.shapes.compactCard)
                            .background(tokens.colors.surfaceCard),
                    ) {
                        if (!series.posterUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = series.posterUrl,
                                contentDescription = series.name,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = series.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = tokens.colors.textPrimary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        series.year?.let {
                            Text(text = it, style = MaterialTheme.typography.bodySmall, color = tokens.colors.textMuted)
                        }
                        series.plot?.let {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.colors.textSecondary,
                                maxLines = 5,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        OutlinedButton(onClick = onCorrectMatchClick) {
                            Text(text = stringResource(Res.string.live_tv_vod_match_title))
                        }
                    }
                }
            }
            if (seasons.size > 1) {
                item(key = "seasons") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
                    ) {
                        seasons.forEach { season ->
                            LiveTvPanelFilterChip(
                                label = stringResource(Res.string.live_tv_on_demand_season, season),
                                selected = season == activeSeason,
                                onClick = { selectedSeason = season },
                            )
                        }
                    }
                }
            }
            when {
                episodesState.isLoading -> item(key = "loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = tokens.colors.accent, strokeWidth = 2.dp)
                    }
                }

                episodesState.errorMessage != null || seasonEpisodes.isEmpty() -> item(key = "empty") {
                    Text(
                        text = episodesState.errorMessage ?: stringResource(Res.string.live_tv_on_demand_no_episodes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.colors.textMuted,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
                    )
                }

                else -> items(seasonEpisodes, key = { "episode:${it.id}" }) { episode ->
                    LiveTvEpisodeRow(
                        episode = episode,
                        onClick = { closeThenPlay { onEpisodeClick(episode) } },
                        onDownload = { onEpisodeDownload(episode) },
                    )
                }
            }
            item(key = "bottom-space") { Spacer(modifier = Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun LiveTvEpisodeRow(
    episode: LiveTvVodEpisode,
    onClick: () -> Unit,
    onDownload: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        onClick = onClick,
        color = tokens.colors.surface,
        shape = tokens.shapes.compactCard,
    ) {
        Row(
            modifier = Modifier.padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(112.dp)
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(tokens.colors.surfaceCard),
                contentAlignment = Alignment.Center,
            ) {
                if (!episode.imageUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = episode.imageUrl,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(Color.Black.copy(alpha = 0.45f))
                        .padding(4.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(Res.string.live_tv_on_demand_episode, episode.episodeNumber, episode.title),
                    style = MaterialTheme.typography.labelLarge,
                    color = tokens.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                episode.durationText?.let {
                    Text(text = it, style = MaterialTheme.typography.bodySmall, color = tokens.colors.textMuted)
                }
                episode.plot?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(onClick = onDownload) {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = stringResource(Res.string.live_tv_vod_download),
                    tint = tokens.colors.textSecondary,
                )
            }
        }
    }
}

/** Detalhes do filme: tocar ou baixar, com o que a fonte declarou. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiveTvMovieSheet(
    movie: LiveTvVodItem,
    onPlayClick: () -> Unit,
    onDownloadClick: () -> Unit,
    onDismiss: () -> Unit,
    onCorrectMatchClick: () -> Unit = {},
) {
    val tokens = MaterialTheme.nuvio
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val coroutineScope = rememberCoroutineScope()
    val dismiss: () -> Unit = {
        coroutineScope.launch { dismissNuvioBottomSheet(sheetState = sheetState, onDismiss = onDismiss) }
    }
    val closeThenPlay: (() -> Unit) -> Unit = { action ->
        coroutineScope.launch {
            dismissNuvioBottomSheet(sheetState = sheetState, onDismiss = onDismiss)
            action()
        }
    }
    NuvioModalBottomSheet(
        scrollContent = false,
        onDismissRequest = dismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(84.dp)
                        .aspectRatio(2f / 3f)
                        .clip(tokens.shapes.compactCard)
                        .background(tokens.colors.surfaceCard),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Movie,
                        contentDescription = null,
                        tint = tokens.colors.textMuted,
                        modifier = Modifier.size(28.dp),
                    )
                    if (!movie.posterUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = movie.posterUrl,
                            contentDescription = movie.name,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = movie.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = tokens.colors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val meta = listOfNotNull(
                        movie.year,
                        movie.rating?.let { rating -> formatVodRating(rating) },
                        movie.sourceName,
                    ).joinToString(" · ")
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textMuted,
                    )
                    movie.plot?.let { plot ->
                        Text(
                            text = plot,
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.colors.textSecondary,
                            maxLines = 6,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { closeThenPlay(onPlayClick) },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = stringResource(Res.string.action_play))
                }
                OutlinedButton(onClick = onDownloadClick) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = stringResource(Res.string.live_tv_vod_download))
                }
            }
            OutlinedButton(onClick = onCorrectMatchClick) {
                Text(text = stringResource(Res.string.live_tv_vod_match_title))
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
