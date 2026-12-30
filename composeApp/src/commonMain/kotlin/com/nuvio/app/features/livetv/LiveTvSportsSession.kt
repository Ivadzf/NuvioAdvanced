package com.nuvio.app.features.livetv

import com.nuvio.app.features.streams.AddonStreamGroup
import com.nuvio.app.features.streams.StreamBehaviorHints
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamProxyHeaders
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

// Sessao do SportsHub no player (10134, modelo do Enhanced adaptado):
// ao tocar um canal casado ou um evento de addon casado, a folha/card
// registra a sessao (jogo + eventos casados + canais casados). E ela
// que alimenta o painel trocar fonte (streams de todos os eventos
// casados + canais ao vivo casados + highlights/replay ESPN/YouTube),
// a troca automatica quando a fonte falha e o botao detalhes da
// partida. Emissora declarada nunca vira canal: so entra canal casado
// da lista do usuario. Jogo encerrado: canais somem da sessao (canal
// era do horario, nao e replay) e so highlights/replay rotulados
// ficam -- e a folha continua sem Watch p/ encerrado.

internal const val LIVE_TV_ADDON_ID = "live-tv"
private const val VIDEO_GROUP_ID = "sports-videos"

/** Grupos do painel: um por addon/evento, highlights por ultimo. Puro. */
internal fun sportsSourceGroups(
    items: List<LiveTvSportsAddonEvent>,
    streams: Map<String, LiveTvSportsStreams>,
    loading: Set<String> = emptySet(),
): List<AddonStreamGroup> = items
    .groupBy { it.manifestUrl.ifBlank { it.addonName } }
    .values
    .flatMapIndexed { addonIndex, addonItems ->
        val byName = addonItems.groupBy { it.name }
        byName.entries.mapIndexed { index, (name, sameItems) ->
            val addonName = sameItems.first().addonName
            sameItems.all { it.isHighlights } to AddonStreamGroup(
                addonName = if (byName.size == 1) addonName else "$addonName · $name",
                addonId = "sports:$addonIndex:$index",
                streams = sameItems.flatMap { streams[it.streamKey]?.streams.orEmpty() },
                isLoading = sameItems.any { it.streamKey in loading },
            )
        }
    }
    .filter { (_, group) -> group.isLoading || group.streams.isNotEmpty() }
    .sortedBy { (isHighlights, _) -> isHighlights }
    .map { (_, group) -> group }

internal fun LiveTvSportsChannelMatch.toStreamItem(addonName: String): StreamItem = StreamItem(
    name = channel.name,
    description = channel.group,
    url = channel.streamUrl,
    addonName = addonName,
    addonId = LIVE_TV_ADDON_ID,
    addonLogo = channel.logoUrl,
    streamType = channel.streamType,
    behaviorHints = StreamBehaviorHints(
        proxyHeaders = channel.headers.takeIf { it.isNotEmpty() }
            ?.let { StreamProxyHeaders(request = it) },
    ),
)

internal fun LiveTvSportsVideo.toStreamItem(
    addonName: String,
    kindLabel: String,
): StreamItem = StreamItem(
    name = title,
    description = listOfNotNull(
        kindLabel,
        "YouTube".takeIf { youTubeId != null },
        provider,
        duration,
    ).distinct().joinToString(" · "),
    url = url.takeIf { youTubeId == null },
    ytId = youTubeId,
    addonName = addonName,
    addonId = LIVE_TV_ADDON_ID,
)

internal class LiveTvSportsSource(
    val key: String,
    val stream: StreamItem,
    val provider: String,
    val isHighlights: Boolean = false,
    val channel: LiveTvSportsChannelMatch? = null,
) {
    val quality: Int = sportsQualityRank(
        sportsStreamQuality("${stream.name.orEmpty()} ${stream.description.orEmpty()}"),
    )
}

internal fun sportsSources(
    items: List<LiveTvSportsAddonEvent>,
    streams: Map<String, LiveTvSportsStreams>,
    channels: List<LiveTvSportsChannelMatch>,
): List<LiveTvSportsSource> = items.flatMap { item ->
    val seen = mutableMapOf<String, Int>()
    streams[item.streamKey]?.streams.orEmpty().map { stream ->
        val label = "${item.streamKey}|${stream.name}|${stream.description}"
        val position = seen[label] ?: 0
        seen[label] = position + 1
        LiveTvSportsSource(
            key = "$label|$position",
            stream = stream,
            provider = item.manifestUrl.ifBlank { item.addonName },
            isHighlights = item.isHighlights,
        )
    }
} + channels.map { match ->
    LiveTvSportsSource(
        key = "channel|${match.channel.id}",
        stream = match.toStreamItem(""),
        provider = match.channel.playlistId.orEmpty(),
        channel = match,
    )
}

/**
 * Proxima fonte da troca automatica: mesmo tipo da atual primeiro
 * (canal<->canal, addon<->addon), qualidade mais perto da atual,
 * outro provedor antes do mesmo; canal achado so pela grade (EPG)
 * por ultimo. Highlights nunca entra como substituta ao vivo. Puro.
 */
internal fun nextSportsSource(
    sources: List<LiveTvSportsSource>,
    current: LiveTvSportsSource?,
    triedKeys: Set<String>,
): LiveTvSportsSource? {
    val prefersChannels = current?.channel != null
    val quality = current?.quality ?: sportsQualityRank("1080p")
    return sources
        .filter { source ->
            source.key !in triedKeys &&
                !source.isHighlights &&
                (source.channel != null || source.stream.playsFromSportsHub)
        }
        .minWithOrNull(
            compareBy<LiveTvSportsSource> { source ->
                when {
                    source.channel?.viaEpg == true -> 2
                    (source.channel != null) == prefersChannels -> 0
                    else -> 1
                }
            }
                .thenBy { abs(it.quality - quality) }
                .thenByDescending { it.quality }
                .thenBy { it.provider == current?.provider },
        )
}

class LiveTvSportsSession internal constructor(
    val event: LiveTvSportsEvent,
    private val items: List<LiveTvSportsAddonEvent>,
    streams: Map<String, LiveTvSportsStreams> = emptyMap(),
    matches: List<LiveTvSportsChannelMatch>,
    private var videos: List<LiveTvSportsVideo>? = null,
) {
    private val listed = streams.toMutableMap()

    val isReplay: Boolean = event.state == LiveTvSportsState.Finished

    private val channels = if (isReplay) {
        emptyList()
    } else {
        matches.distinctBy { it.channel.id }
    }

    val channelIds: Set<String> = channels.mapTo(mutableSetOf()) { it.channel.id }

    val hasSources: Boolean
        get() = items.isNotEmpty() || channels.size > 1 || !videos.isNullOrEmpty()

    private var leftReplayAtMs: Long? = null

    /**
     * Posicao ao trocar de fonte: ao vivo comeca do zero (live edge);
     * replay mantem a posicao, highlights comeca do zero e voltar ao
     * replay retoma de onde saiu dele.
     */
    internal fun positionAfterSwitch(
        fromHighlights: Boolean,
        toHighlights: Boolean,
        reachedMs: Long?,
    ): Long? = when {
        !isReplay -> 0L
        toHighlights -> {
            if (!fromHighlights) leftReplayAtMs = reachedMs
            0L
        }
        fromHighlights -> leftReplayAtMs ?: 0L
        else -> reachedMs
    }

    internal fun isHighlights(
        url: String,
        addonId: String?,
        title: String?,
        subtitle: String?,
    ): Boolean {
        if (addonId == LIVE_TV_ADDON_ID) {
            return videos.orEmpty().any {
                it.title == title && it.kind != LiveTvSportsVideoKind.Full
            }
        }
        return source(url, addonId, videoId = null, title, subtitle)?.isHighlights == true
    }

    /** Placar fresco do mesmo jogo (a folha pode ter aberto faz tempo). */
    fun currentEvent(): LiveTvSportsEvent =
        LiveTvSportsRepository.uiState.value.events
            .firstOrNull { liveTvSportsEventKey(it) == liveTvSportsEventKey(event) }
            ?: event

    internal fun channel(id: String?): LiveTvChannel? =
        channels.firstOrNull { it.channel.id == id }?.channel

    internal fun channel(stream: StreamItem): LiveTvChannel? = stream
        .takeIf { it.addonId == LIVE_TV_ADDON_ID }
        ?.let { picked ->
            channels.firstOrNull {
                it.channel.streamUrl == picked.url && it.channel.name == picked.name
            }?.channel
        }

    internal fun source(
        url: String,
        addonId: String?,
        videoId: String?,
        title: String?,
        subtitle: String?,
    ): LiveTvSportsSource? {
        val sources = sportsSources(items, listed, channels)
        if (addonId == null || addonId == LIVE_TV_ADDON_ID) {
            return sources.firstOrNull {
                it.channel != null && it.channel.channel.id == videoId
            }
        }
        val fromAddons = sources.filter { it.channel == null }
        return fromAddons.firstOrNull { it.stream.url == url }
            ?: fromAddons.firstOrNull {
                it.stream.addonId == addonId &&
                    it.stream.streamLabel == title &&
                    it.stream.streamSubtitle == subtitle
            }
    }

    internal fun nextSource(
        current: LiveTvSportsSource?,
        triedKeys: Set<String>,
    ): LiveTvSportsSource? =
        nextSportsSource(sportsSources(items, listed, channels), current, triedKeys)

    internal suspend fun loadMissing() =
        load(
            forceRefresh = false,
            channelsName = "",
            videosName = "",
            kindLabels = emptyMap(),
            onChange = { _, _ -> },
        )

    internal suspend fun load(
        forceRefresh: Boolean,
        channelsName: String,
        videosName: String,
        kindLabels: Map<LiveTvSportsVideoKind, String>,
        onChange: (List<AddonStreamGroup>, Boolean) -> Unit,
    ) = coroutineScope {
        val channelGroup = AddonStreamGroup(
            addonName = channelsName,
            addonId = LIVE_TV_ADDON_ID,
            streams = channels.map { it.toStreamItem(channelsName) },
        ).takeIf { channels.isNotEmpty() }
        val pending = items.filter { forceRefresh || it.streamKey !in listed }
        val loading = pending.mapTo(mutableSetOf()) { it.streamKey }
        // Highlights/replay so depois que o jogo acaba (ou ja acabou):
        // durante o jogo o painel e fonte ao vivo, sem video velho.
        var isLoadingVideos = isReplay && (forceRefresh || videos == null)
        fun videoGroup() = AddonStreamGroup(
            addonName = videosName,
            addonId = VIDEO_GROUP_ID,
            streams = videos.orEmpty().map { video ->
                video.toStreamItem(videosName, kindLabels[video.kind].orEmpty())
            },
            isLoading = isLoadingVideos,
        ).takeIf { it.isLoading || it.streams.isNotEmpty() }
        fun publish() = onChange(
            sportsSourceGroups(items, listed - loading, loading) +
                listOfNotNull(channelGroup, videoGroup()),
            loading.isNotEmpty() || isLoadingVideos,
        )
        publish()
        if (isLoadingVideos) {
            launch {
                val found = LiveTvSportsVideoRepository.find(currentEvent())
                if (found.isNotEmpty() || videos == null) videos = found
                isLoadingVideos = false
                publish()
            }
        }
        pending.forEach { item ->
            launch {
                val found = LiveTvSportsStreamRepository.streams(item, forceRefresh)
                if (found.streams.isNotEmpty() || item.streamKey !in listed) {
                    listed[item.streamKey] = found
                }
                loading -= item.streamKey
                publish()
            }
        }
    }

    internal fun needsNewLink(stream: StreamItem): Boolean {
        val (_, streams) = find(stream) ?: return false
        return stream.playsFromSportsHub && !LiveTvSportsStreamRepository.isFresh(streams)
    }

    internal suspend fun withNewLink(
        stream: StreamItem,
        isDead: Boolean = false,
    ): StreamItem? {
        val (item, streams) = find(stream) ?: return stream
        val known = if (isDead) streams.copy(fetchedAtMillis = 0L) else streams
        val playable = LiveTvSportsStreamRepository.playable(item, known, stream)
        if (playable != null) {
            listed[item.streamKey] = LiveTvSportsStreamRepository.streams(item)
        }
        return playable
    }

    private fun find(
        stream: StreamItem,
    ): Pair<LiveTvSportsAddonEvent, LiveTvSportsStreams>? =
        items.firstNotNullOfOrNull { item ->
            listed[item.streamKey]
                ?.takeIf { stream in it.streams }
                ?.let { item to it }
        }
}

object LiveTvSportsSessions {
    private const val MAX_KEPT = 6
    private val sessions = LinkedHashMap<String, LiveTvSportsSession>()

    /** Registra a sessao sob o id que o player vai conhecer (canal ou meta). */
    fun remember(playbackId: String, session: LiveTvSportsSession) {
        sessions.remove(playbackId)
        sessions[playbackId] = session
        while (sessions.size > MAX_KEPT) {
            sessions.remove(sessions.keys.first())
        }
    }

    fun find(playbackId: String?): LiveTvSportsSession? =
        playbackId?.let(sessions::get)
}
