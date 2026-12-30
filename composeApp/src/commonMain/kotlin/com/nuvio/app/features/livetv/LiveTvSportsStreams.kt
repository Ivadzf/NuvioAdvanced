package com.nuvio.app.features.livetv

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamParser
import com.nuvio.app.features.streams.YouTubeStreamResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock

// Streams dos eventos de addon casados com o jogo (10134, modelo do
// Enhanced adaptado): o painel trocar fonte lista TODAS as streams de
// TODOS os eventos casados, nao so as do meta aberto. Link de stream
// ao vivo expira rapido: lista velha (>90s) e refeita antes de tocar,
// casando a stream escolhida pelo rotulo na lista nova.

data class LiveTvSportsStreams(
    val streams: List<StreamItem>,
    val fetchedAtMillis: Long,
)

internal val LiveTvSportsAddonEvent.streamKey: String
    get() = "$manifestUrl|$type|$id"

/** Evento casado que e highlights/replay, nao transmissao ao vivo. */
internal val LiveTvSportsAddonEvent.isHighlights: Boolean
    get() = highlightsWords.containsMatchIn(name)

private val highlightsWords = Regex(
    "highlight|replay|recap|condensed|melhores momentos|compacto",
    RegexOption.IGNORE_CASE,
)

/** Stream que o player toca direto da sessao (sem debrid/usenet/servidor). */
internal val StreamItem.playsFromSportsHub: Boolean
    get() = youTubeIdToResolve != null ||
        (playableDirectUrl != null && serverTarget == null && clientResolve == null && !isUsenet)

private val supportEntry = Regex(
    "support us|donat|ko-?fi|patreon|buy (?:me|us) a coffee",
    RegexOption.IGNORE_CASE,
)
private val qualityWords = Regex(
    "\\b(4k|uhd|2160p?|1440p|1080p?|fhd|720p?|576p|540p|480p|360p)\\b",
    RegexOption.IGNORE_CASE,
)

internal fun sportsStreamQuality(text: String): String? =
    when (val word = qualityWords.find(text)?.value?.lowercase()) {
        null -> null
        "4k", "uhd", "2160", "2160p" -> "4K"
        "fhd", "1080" -> "1080p"
        "720" -> "720p"
        else -> word
    }

internal fun sportsQualityRank(quality: String?): Int = when (quality) {
    "4K" -> 6
    "1440p" -> 5
    "1080p" -> 4
    "720p" -> 3
    null -> 2
    else -> 1
}

/** Mesma stream na lista refeita: rotulo igual, mesma posicao entre iguais. */
internal fun <T> sameSportsStream(
    before: List<T>,
    picked: T,
    after: List<T>,
    label: (T) -> String,
): T? {
    val wanted = label(picked)
    val position = before.filter { label(it) == wanted }.indexOf(picked).coerceAtLeast(0)
    val same = after.filter { label(it) == wanted }
    return same.getOrNull(position)
        ?: same.firstOrNull()
        ?: after.getOrNull(before.indexOf(picked)).takeIf { before.size == after.size }
}

object LiveTvSportsStreamRepository {
    private const val LOG_TAG = "LiveTvSports"
    private const val FRESH_MILLIS = 90_000L
    private const val TIMEOUT_MILLIS = 25_000L
    private const val MAX_KEPT = 60
    private val permits = Semaphore(4)
    private val kept = mutableMapOf<String, LiveTvSportsStreams>()

    suspend fun streams(
        event: LiveTvSportsAddonEvent,
        forceRefresh: Boolean = false,
    ): LiveTvSportsStreams {
        if (!forceRefresh) kept[event.streamKey]?.takeIf(::isFresh)?.let { return it }
        val fetched = permits.withPermit { fetch(event) }
        val result = LiveTvSportsStreams(fetched.orEmpty(), nowMillis())
        if (fetched != null) {
            if (kept.size >= MAX_KEPT) kept.clear()
            kept[event.streamKey] = result
        }
        return result
    }

    /** Stream pronta pra tocar: link refeito se a lista envelheceu. */
    suspend fun playable(
        event: LiveTvSportsAddonEvent,
        listed: LiveTvSportsStreams,
        stream: StreamItem,
    ): StreamItem? {
        val current = if (isFresh(listed)) {
            stream
        } else {
            sameSportsStream(
                before = listed.streams,
                picked = stream,
                after = streams(event, forceRefresh = true).streams,
                label = { "${it.name}\n${it.description}" },
            )
        } ?: return null
        return YouTubeStreamResolver.Default.resolve(current)
    }

    internal fun isFresh(streams: LiveTvSportsStreams): Boolean =
        nowMillis() - streams.fetchedAtMillis < FRESH_MILLIS

    private suspend fun fetch(event: LiveTvSportsAddonEvent): List<StreamItem>? {
        val addons = AddonRepository.uiState.value.addons
        // Snapshot antigo sem manifestUrl: casa pelo nome do addon.
        val addon = addons.firstOrNull { it.manifestUrl == event.manifestUrl }
            ?: addons.firstOrNull { it.displayTitle == event.addonName }
            ?: return null
        val manifest = addon.manifest ?: return null
        return try {
            withContext(Dispatchers.Default) {
                val url = buildAddonResourceUrl(addon.manifestUrl, "stream", event.type, event.id)
                val payload = withTimeoutOrNull(TIMEOUT_MILLIS) { httpGetText(url) }
                    ?: error("timed out")
                StreamParser.parse(
                    payload = payload,
                    addonName = event.addonName,
                    addonId = "addon:${manifest.id}:${addon.manifestUrl}",
                    addonLogo = manifest.logoUrl,
                ).filter { stream ->
                    stream.hasPlayableSource &&
                        !supportEntry.containsMatchIn("${stream.name} ${stream.description}")
                }.distinctBy { stream ->
                    stream.url ?: stream.infoHash ?: stream.externalUrl
                        ?: stream.ytId ?: stream.nzbUrl ?: stream
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            // Sem URL/host no log: so o addon e o tipo do erro.
            InAppLogger.warn(
                LOG_TAG,
                "streams of ${event.addonName} failed: ${error.message ?: error::class.simpleName}",
            )
            null
        }
    }

    private fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()
}
