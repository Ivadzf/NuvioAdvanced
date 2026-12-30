package com.nuvio.app.features.livetv

import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.features.addons.httpPostJsonWithHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.time.Clock

// Highlights/replay do jogo (10134, modelo do Enhanced adaptado):
// videos que a propria ESPN declara no summary do evento + busca no
// YouTube (canal verificado, titulo nomeando os dois lados, publicado
// na janela do jogo). Entram no painel trocar fonte rotulados como
// replay/highlights -- nunca como canal ao vivo, e jogo encerrado
// continua sem Watch na folha (decisao do Davi no 10131): o painel so
// existe pra quem ja esta no player.

enum class LiveTvSportsVideoKind { Full, Condensed, Recap, Highlights, Clip }

data class LiveTvSportsVideo(
    val id: String,
    val title: String,
    val provider: String,
    val kind: LiveTvSportsVideoKind,
    val duration: String? = null,
    val url: String? = null,
    val youTubeId: String? = null,
)

private const val VIDEO_HOUR_MILLIS = 60L * 60L * 1000L
private const val VIDEO_DAY_MILLIS = 24L * VIDEO_HOUR_MILLIS
private const val MAX_ESPN_VIDEOS = 8
private const val MAX_YOUTUBE_VIDEOS = 8

/** Videos declarados no summary da ESPN (campo `videos`). Puro, testavel. */
internal fun parseEspnSportsVideos(root: JsonObject): List<LiveTvSportsVideo> =
    (root["videos"] as? JsonArray).orEmpty().mapNotNull { element ->
        val video = element as? JsonObject ?: return@mapNotNull null
        val title = video.vText("headline") ?: return@mapNotNull null
        val source = video.vChild("links")?.vChild("source")
        val url = listOfNotNull(
            source?.vChild("HLS")?.vText("href"),
            source?.vChild("HD")?.vText("href"),
            source?.vText("href"),
        ).firstOrNull { it.startsWith("https://") }
            ?: return@mapNotNull null
        val coverage = video.vChild("tracking")?.vText("coverageType").orEmpty()
        LiveTvSportsVideo(
            id = "espn:${video.vText("id") ?: url}",
            title = title,
            provider = "ESPN",
            kind = when {
                title.contains("condensed", ignoreCase = true) -> LiveTvSportsVideoKind.Condensed
                title.contains("recap", ignoreCase = true) -> LiveTvSportsVideoKind.Recap
                title.contains("highlights", ignoreCase = true) ||
                    coverage.contains("Game Highlight", ignoreCase = true) ->
                    LiveTvSportsVideoKind.Highlights
                else -> LiveTvSportsVideoKind.Clip
            },
            duration = video.vText("duration")?.toIntOrNull()?.takeIf { it > 0 }
                ?.let { "${it / 60}:${(it % 60).toString().padStart(2, '0')}" },
            url = url,
        )
    }.distinctBy { it.id }.sortedBy { it.kind }.take(MAX_ESPN_VIDEOS)

internal fun sportsYouTubeSearchQuery(event: LiveTvSportsEvent): String {
    val subject = if (event.competitors.size == 2) {
        event.competitors.joinToString(" vs ") { it.name }
    } else {
        event.name.replace(" – ", " ")
    }
    return "$subject highlights"
}

private val fullVideoWords = Regex(
    "full (?:match|game|race|fight|event|replay)|(?:match|game|race) replay",
    RegexOption.IGNORE_CASE,
)
private val wantedVideoWords = Regex(
    "highlight|recap|condensed|full (?:match|game|race|fight|event|replay)|replay|all (?:the )?goals",
    RegexOption.IGNORE_CASE,
)
private val unwantedVideoWords = Regex(
    "preview|prediction|predict|watch ?along|reaction|podcast|gameplay|simulation|press conference|line ?ups?|training|" +
        "\\b(?:fifa|efootball|pes|2k\\d\\d|ea fc|fc ?2\\d|madden|esports?)\\b",
    RegexOption.IGNORE_CASE,
)
private val videoTitleYear = Regex("\\b(20\\d{2})\\b")
private val publishedAge = Regex("(\\d+)\\s+(minute|hour|day|week|month|year)s?\\s+ago", RegexOption.IGNORE_CASE)

/** Janela aproximada de publicacao a partir do "x days ago" do YouTube. */
internal fun sportsVideoPublishedRange(text: String, nowMillis: Long): LongRange? {
    val match = publishedAge.find(text) ?: return null
    val unit = when (match.groupValues[2].lowercase()) {
        "minute" -> VIDEO_HOUR_MILLIS / 60
        "hour" -> VIDEO_HOUR_MILLIS
        "day" -> VIDEO_DAY_MILLIS
        "week" -> 7 * VIDEO_DAY_MILLIS
        "month" -> 30 * VIDEO_DAY_MILLIS
        else -> 365 * VIDEO_DAY_MILLIS
    }
    val count = match.groupValues[1].toLong()
    return (nowMillis - (count + 1) * unit)..(nowMillis - count * unit)
}

/** Titulo nomeia os dois lados do jogo (nome ou apelido, palavra inteira). */
internal fun sportsVideoTitleNames(event: LiveTvSportsEvent, title: String): Boolean {
    val paddedTitle = " ${normalizeSportsName(title)} "
    if (event.competitors.size == 2) {
        return event.competitors.all { competitor ->
            listOf(competitor.name, competitor.shortName)
                .map(::normalizeSportsName)
                .filter { it.length >= 3 }
                .any { paddedTitle.contains(" $it ") }
        }
    }
    val words = normalizeSportsName(event.name).split(' ')
        .filter { it.length >= 4 }
        .distinct()
    if (words.size < 2) return false
    val hits = words.count { paddedTitle.contains(" $it ") }
    return hits >= 2 && hits * 10 >= words.size * 6
}

/** Filtra a busca do YouTube: verificado, nomeando o jogo, na janela. Puro. */
internal fun parseYouTubeSportsVideos(
    root: JsonElement,
    event: LiveTvSportsEvent,
    nowMillis: Long,
): List<LiveTvSportsVideo> {
    val renderers = mutableListOf<JsonObject>()
    collectVideoRenderers(root, renderers)
    return renderers.mapNotNull { video ->
        val id = video.vText("videoId")?.takeIf { it.length == 11 } ?: return@mapNotNull null
        val title = video.vLabel("title") ?: return@mapNotNull null
        if (!wantedVideoWords.containsMatchIn(title) || unwantedVideoWords.containsMatchIn(title)) {
            return@mapNotNull null
        }
        if (!isVerifiedChannel(video) || !sportsVideoTitleNames(event, title)) return@mapNotNull null
        val published = video.vLabel("publishedTimeText")
            ?.let { sportsVideoPublishedRange(it, nowMillis) }
            ?: return@mapNotNull null
        if (published.last < event.startMillis || published.first > event.startMillis + 4 * VIDEO_DAY_MILLIS) {
            return@mapNotNull null
        }
        val eventYear = sportsVideoYear(event.startMillis)
        if (videoTitleYear.findAll(title).any { it.value.toInt() !in (eventYear - 1)..(eventYear + 1) }) {
            return@mapNotNull null
        }
        LiveTvSportsVideo(
            id = "youtube:$id",
            title = title,
            provider = video.vLabel("ownerText") ?: video.vLabel("longBylineText") ?: "YouTube",
            kind = when {
                title.contains("highlight", ignoreCase = true) -> LiveTvSportsVideoKind.Highlights
                title.contains("condensed", ignoreCase = true) -> LiveTvSportsVideoKind.Condensed
                fullVideoWords.containsMatchIn(title) -> LiveTvSportsVideoKind.Full
                title.contains("recap", ignoreCase = true) -> LiveTvSportsVideoKind.Recap
                else -> LiveTvSportsVideoKind.Highlights
            },
            duration = video.vLabel("lengthText"),
            youTubeId = id,
        )
    }.distinctBy { it.id }.sortedBy { it.kind }.take(MAX_YOUTUBE_VIDEOS)
}

internal fun countYouTubeSportsVideos(root: JsonElement): Int =
    mutableListOf<JsonObject>().also { collectVideoRenderers(root, it) }.size

private fun sportsVideoYear(millis: Long): Int = 1970 + (millis / (365.2425 * VIDEO_DAY_MILLIS)).toInt()

private fun collectVideoRenderers(element: JsonElement, into: MutableList<JsonObject>) {
    when (element) {
        is JsonObject -> element.forEach { (key, value) ->
            if (key == "videoRenderer" && value is JsonObject) {
                into += value
            } else {
                collectVideoRenderers(value, into)
            }
        }
        is JsonArray -> element.forEach { collectVideoRenderers(it, into) }
        else -> Unit
    }
}

private fun isVerifiedChannel(video: JsonObject): Boolean =
    (video["ownerBadges"] as? JsonArray).orEmpty().any { badge ->
        (badge as? JsonObject)?.vChild("metadataBadgeRenderer")?.vText("style").orEmpty()
            .contains("VERIFIED")
    }

private fun JsonObject.vChild(key: String): JsonObject? = this[key] as? JsonObject

private fun JsonObject.vText(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotBlank)

private fun JsonObject.vLabel(key: String): String? {
    val label = vChild(key) ?: return null
    return label.vText("simpleText")
        ?: (label["runs"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.get("text") as? JsonPrimitive }
            .joinToString("") { it.contentOrNull.orEmpty() }
            .trim()
            .takeIf(String::isNotBlank)
}

object LiveTvSportsVideoRepository {
    private class Found(val videos: List<LiveTvSportsVideo>, val fetchedAtMillis: Long)

    private const val LOG_TAG = "LiveTvSports"
    private const val YOUTUBE_SEARCH = "https://www.youtube.com/youtubei/v1/search?prettyPrint=false"
    private const val YOUTUBE_CLIENT_VERSION = "2.20261201.00.00"
    private const val VIDEOS_THIS_WEEK = "EgQIAxAB"
    private const val VIDEOS_ANY_TIME = "EgIQAQ=="
    private const val WEEK_FILTER_MILLIS = 6L * VIDEO_DAY_MILLIS
    private const val MAX_AGE_MILLIS = 10L * 60L * 1000L
    private const val TIMEOUT_MILLIS = 20_000L
    private const val MAX_KEPT = 30
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val kept = mutableMapOf<String, Found>()

    suspend fun find(event: LiveTvSportsEvent): List<LiveTvSportsVideo> {
        val now = Clock.System.now().toEpochMilliseconds()
        kept[liveTvSportsEventKey(event)]
            ?.takeIf { now - it.fetchedAtMillis < MAX_AGE_MILLIS }
            ?.let { return it.videos }
        val videos = withContext(Dispatchers.Default) {
            val espn = async { espnVideos(event) }
            val youTube = async { attempt("YouTube search") { searchYouTube(event, now) } }
            (espn.await() + youTube.await()).sortedBy { it.kind }
        }
        if (kept.size >= MAX_KEPT) kept.clear()
        if (videos.isNotEmpty()) kept[liveTvSportsEventKey(event)] = Found(videos, now)
        return videos
    }

    private suspend fun espnVideos(event: LiveTvSportsEvent): List<LiveTvSportsVideo> =
        (LiveTvSportsDetailsRepository.load(event) as? LiveTvSportsDetailsResult.Loaded)
            ?.details?.videos.orEmpty()

    private suspend fun searchYouTube(event: LiveTvSportsEvent, nowMillis: Long): List<LiveTvSportsVideo> {
        if (!AppFeaturePolicy.youTubeTrailerPlaybackEnabled) return emptyList()
        val isRecent = nowMillis - event.startMillis < WEEK_FILTER_MILLIS
        val videos = searchYouTube(event, nowMillis, if (isRecent) VIDEOS_THIS_WEEK else VIDEOS_ANY_TIME)
        return if (videos.isEmpty() && isRecent) {
            searchYouTube(event, nowMillis, VIDEOS_ANY_TIME)
        } else {
            videos
        }
    }

    private suspend fun searchYouTube(
        event: LiveTvSportsEvent,
        nowMillis: Long,
        params: String,
    ): List<LiveTvSportsVideo> {
        val body = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", "WEB")
                    put("clientVersion", YOUTUBE_CLIENT_VERSION)
                    put("hl", "en")
                    put("gl", "US")
                }
            }
            put("query", sportsYouTubeSearchQuery(event))
            put("params", params)
        }
        val headers = mapOf(
            "Origin" to "https://www.youtube.com",
            "User-Agent" to USER_AGENT,
            "Accept-Language" to "en-US,en;q=0.9",
            "X-YouTube-Client-Name" to "1",
            "X-YouTube-Client-Version" to YOUTUBE_CLIENT_VERSION,
        )
        val text = withTimeoutOrNull(TIMEOUT_MILLIS) {
            httpPostJsonWithHeaders(YOUTUBE_SEARCH, body.toString(), headers)
        } ?: error("timeout")
        val root = json.parseToJsonElement(text)
        val videos = parseYouTubeSportsVideos(root, event, nowMillis)
        InAppLogger.info(LOG_TAG, "YouTube search: ${countYouTubeSportsVideos(root)} results, ${videos.size} kept")
        return videos
    }

    private suspend fun attempt(
        label: String,
        load: suspend () -> List<LiveTvSportsVideo>,
    ): List<LiveTvSportsVideo> = try {
        load()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) {
        InAppLogger.warn(LOG_TAG, "$label failed: ${error.message ?: error::class.simpleName}")
        emptyList()
    }
}
