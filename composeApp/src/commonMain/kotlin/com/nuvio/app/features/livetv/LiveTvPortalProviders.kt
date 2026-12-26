package com.nuvio.app.features.livetv

import com.nuvio.app.features.addons.httpGetTextWithHeaders
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

private const val STALKER_PLAYLIST_ID = "provider:stalker"
private const val XTREAM_PLAYLIST_ID = "provider:xtream"

private val portalJson = Json { ignoreUnknownKeys = true; isLenient = true }
private val playlistRequestHeaders = mapOf("Accept" to "application/json, text/plain, */*", "User-Agent" to "Nuvio/1.0")
// IPTV panels are made for IPTV players and often refuse or stall a browser's user agent, so
// channels are opened as VLC opens them, as Nuvio TV does.
private val streamRequestHeaders = mapOf("User-Agent" to LIVE_TV_STREAM_USER_AGENT, "Accept" to "*/*")

internal suspend fun fetchXtreamChannels(settings: LiveTvXtreamSettings): List<LiveTvChannel> {
    val normalized = settings.normalized()
    val categories = xtreamRequest(normalized, "get_live_categories").arrayOrEmpty().mapNotNull { element ->
        val item = element as? JsonObject ?: return@mapNotNull null
        val id = item.string("category_id") ?: item.string("id") ?: return@mapNotNull null
        id to (item.string("category_name") ?: item.string("name") ?: id)
    }.toMap()
    val (extension, serverTimezone) = xtreamLiveFormat(normalized)
    return xtreamRequest(normalized, "get_live_streams").arrayOrEmpty().mapIndexedNotNull { index, element ->
        val item = element as? JsonObject ?: return@mapIndexedNotNull null
        val name = item.string("name") ?: return@mapIndexedNotNull null
        val streamId = item.string("stream_id") ?: item.string("id") ?: return@mapIndexedNotNull null
        LiveTvChannel(
            id = "xtream:$streamId",
            name = name,
            // Always the panel's own link, as IPTV players use: "direct_source" is often the panel's
            // upstream origin, which refuses or stalls clients, and the panel redirects to it when
            // it is meant to be used.
            streamUrl = normalized.liveStreamUrl(streamId, extension),
            logoUrl = item.string("stream_icon") ?: item.string("logo"),
            group = item.categoryId()?.let(categories::get),
            playlistId = XTREAM_PLAYLIST_ID,
            playlistName = "Xtream",
            headers = streamRequestHeaders,
            streamType = extension,
            epgId = item.string("epg_channel_id"),
            catchup = item.xtreamCatchup(serverTimezone),
        )
    }.distinctBy { it.streamUrl }
}

/**
 * The live format the account may play (MPEG-TS unless the panel only allows
 * HLS) and the server time zone, from the same login call. A panel serves a
 * format the account is not allowed as an error or an endless wait, whatever
 * the stream's own `container_extension` says. The time zone matters for
 * catch-up: the /timeshift/ stamp is written in server time.
 */
private suspend fun xtreamLiveFormat(settings: LiveTvXtreamSettings): Pair<String, String?> {
    val login = try {
        val url = "${settings.serverUrl}/player_api.php?username=${settings.username.encodeURLParameter()}" +
            "&password=${settings.password.encodeURLParameter()}"
        parsePortalJson(httpGetTextWithHeaders(url, playlistRequestHeaders)) as? JsonObject
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        null
    }
    val formats = ((login?.get("user_info") as? JsonObject)?.get("allowed_output_formats") as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() }
        .orEmpty()
    val extension = if (formats.isEmpty() || "ts" in formats || "m3u8" !in formats) "ts" else "m3u8"
    val timezone = (login?.get("server_info") as? JsonObject)?.string("timezone")
        ?: (login?.get("user_info") as? JsonObject)?.string("timezone")
    return extension to timezone
}

/** Catch-up só onde o painel declara arquivo: tv_archive ligado e janela > 0 dias. */
private fun JsonObject.xtreamCatchup(serverTimezone: String?): LiveTvCatchup? {
    val days = string("tv_archive_duration")?.toIntOrNull() ?: return null
    if (!flag("tv_archive") || days <= 0) return null
    return LiveTvCatchup(
        type = LiveTvCatchup.TYPE_XTREAM,
        days = days,
        serverTimezone = serverTimezone,
    )
}

/** Flag de painel: "1"/"true"/"yes" (número ou booleano no JSON também). */
private fun JsonObject.flag(key: String): Boolean =
    string(key)?.lowercase() in setOf("1", "true", "yes")

internal fun xtreamEpgUrl(settings: LiveTvXtreamSettings): String {
    val normalized = settings.normalized()
    return "${normalized.serverUrl}/xmltv.php?username=${normalized.username.encodeURLParameter()}&password=${normalized.password.encodeURLParameter()}"
}

private suspend fun xtreamRequest(
    settings: LiveTvXtreamSettings,
    action: String,
    params: Map<String, String> = emptyMap(),
): JsonElement {
    val extra = params.entries.joinToString("") { (key, value) -> "&${key.encodeURLParameter()}=${value.encodeURLParameter()}" }
    val url = "${settings.serverUrl}/player_api.php?username=${settings.username.encodeURLParameter()}&password=${settings.password.encodeURLParameter()}&action=${action.encodeURLParameter()}$extra"
    return parsePortalJson(httpGetTextWithHeaders(url, playlistRequestHeaders))
}

private data class StalkerSession(val settings: LiveTvStalkerSettings, val token: String)
private var cachedStalkerSession: StalkerSession? = null

internal suspend fun fetchStalkerChannels(settings: LiveTvStalkerSettings): List<LiveTvChannel> {
    val session = stalkerSession(settings.normalized())
    val genres = stalkerRequest(session.settings, session.token, "itv", "get_genres")
        .js().array("data").mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val id = item.string("id") ?: item.string("alias") ?: return@mapNotNull null
            id to (item.string("title") ?: item.string("name") ?: id)
        }.toMap()
    val channels = mutableListOf<LiveTvChannel>()
    for (page in 1..20) {
        val data = stalkerRequest(session.settings, session.token, "itv", "get_ordered_list", mapOf("p" to page.toString()))
            .js().array("data")
        if (data.isEmpty()) break
        data.forEachIndexed { index, element ->
            val item = element as? JsonObject ?: return@forEachIndexed
            val command = item.string("cmd") ?: item.string("mc_cmd") ?: item.string("url") ?: return@forEachIndexed
            val url = command.playableUrl()
            if (url.isBlank()) return@forEachIndexed
            LiveTvChannel(
                id = "stalker:${item.string("id") ?: "$page:$index"}",
                name = item.string("name") ?: item.string("title") ?: return@forEachIndexed,
                streamUrl = url,
                logoUrl = item.string("logo") ?: item.string("logo_url"),
                group = (item.string("tv_genre_id") ?: item.string("genre_id"))?.let(genres::get),
                playlistId = STALKER_PLAYLIST_ID,
                playlistName = "Stalker Portal",
                headers = stalkerHeaders(session.settings, session.token),
                stalkerCommand = command,
                epgId = item.string("xmltv_id"),
                catchup = item.stalkerCatchup(),
            ).also(channels::add)
        }
    }
    return channels.distinctBy { it.id }
}

internal suspend fun fetchStalkerEpgGuide(
    settings: LiveTvStalkerSettings,
    windowStartMillis: Long,
    windowEndMillis: Long,
): LiveTvEpgGuide {
    val session = stalkerSession(settings.normalized())
    val data = stalkerRequest(session.settings, session.token, "itv", "get_epg_info", mapOf("period" to "48"))
        .js()["data"] as? JsonObject ?: return LiveTvEpgGuide()
    val programs = data.mapNotNull { (channelId, element) ->
        val items = (element as? JsonArray)?.mapNotNull { entry ->
            val item = entry as? JsonObject ?: return@mapNotNull null
            val title = item.string("name") ?: return@mapNotNull null
            val start = item.string("start_timestamp")?.toLongOrNull()?.times(1000L) ?: return@mapNotNull null
            val stop = item.string("stop_timestamp")?.toLongOrNull()?.times(1000L) ?: return@mapNotNull null
            LiveTvEpgProgram(
                title = title,
                startMillis = start,
                endMillis = stop,
                description = item.string("descr"),
                category = item.string("category"),
                archiveProgramId = item.archiveProgramId(),
            )
        }.orEmpty()
            .filter { it.endMillis >= windowStartMillis && it.startMillis <= windowEndMillis }
            .sortedBy { it.startMillis }
        if (items.isEmpty()) null else "stalker:$channelId" to items
    }.toMap()
    return LiveTvEpgGuide(programsByChannelId = programs)
}

internal suspend fun preparePortalChannelForPlayback(channel: LiveTvChannel, settings: LiveTvStalkerSettings): LiveTvChannel {
    val command = channel.stalkerCommand?.takeIf(String::isNotBlank) ?: return channel
    val session = stalkerSession(settings.normalized())
    val result = stalkerRequest(session.settings, session.token, "itv", "create_link", mapOf("cmd" to command)).js()
    val url = (result.string("cmd") ?: result.string("url") ?: result.string("stream_url"))?.playableUrl()
    return channel.copy(
        streamUrl = url?.takeIf(String::isNotBlank) ?: channel.streamUrl,
        headers = channel.headers + stalkerHeaders(session.settings, session.token),
    )
}

/** Catch-up só onde o portal declara arquivo no canal: tv_archive + janela > 0 dias. */
private fun JsonObject.stalkerCatchup(): LiveTvCatchup? {
    val days = (string("tv_archive_duration") ?: string("archive_duration"))?.toIntOrNull() ?: return null
    val enabled = flag("tv_archive") || flag("allow_tv_archive") || flag("archive")
    if (!enabled || days <= 0) return null
    return LiveTvCatchup(type = LiveTvCatchup.TYPE_STALKER, days = days)
}

/**
 * Id do programa no arquivo, só quando o portal marcou o programa como
 * arquivado (mark_archive/is_archive/archive). Sem marca, sem reprise —
 * mesmo em canal com arquivo.
 */
private fun JsonObject.archiveProgramId(): String? {
    val marked = flag("mark_archive") || flag("is_archive") || flag("archive")
    if (!marked) return null
    return (string("id") ?: string("program_id"))
        ?.takeIf { id -> id.length <= 256 && id.all { it.isLetterOrDigit() && it.code < 128 || it == '_' || it == '-' } }
}

/**
 * Resolve a reprise de um programa arquivado no portal: create_link do
 * tv_archive com o comando do arquivo (auto /media/<id>.mpg), como os
 * clientes Stalker fazem. Devolve URL + headers da sessão; a URL nunca
 * vai pro log.
 */
internal suspend fun prepareStalkerArchiveForPlayback(
    archiveProgramId: String,
    settings: LiveTvStalkerSettings,
): Pair<String, Map<String, String>>? {
    val session = stalkerSession(settings.normalized())
    val result = stalkerRequest(
        session.settings,
        session.token,
        "tv_archive",
        "create_link",
        mapOf(
            "cmd" to "auto /media/$archiveProgramId.mpg",
            "series" to "",
            "forced_storage" to "",
            "disable_ad" to "0",
            "download" to "0",
        ),
    ).js()
    val url = (result.string("cmd") ?: result.string("url") ?: result.string("stream_url"))
        ?.playableUrl()
        ?.takeIf(String::isNotBlank)
        ?: return null
    return url to stalkerHeaders(session.settings, session.token)
}

private suspend fun stalkerSession(settings: LiveTvStalkerSettings): StalkerSession {
    cachedStalkerSession?.takeIf { it.settings == settings && it.token.isNotBlank() }?.let { return it }
    val token = stalkerRequest(settings, null, "stb", "handshake").js().string("token").orEmpty()
    require(token.isNotBlank()) { "Stalker Portal did not return an authorization token." }
    return StalkerSession(settings, token).also { cachedStalkerSession = it }
}

private suspend fun stalkerRequest(
    settings: LiveTvStalkerSettings,
    token: String?,
    type: String,
    action: String,
    extra: Map<String, String> = emptyMap(),
): JsonObject {
    val parameters = buildMap {
        put("type", type); put("action", action); put("JsHttpRequest", "1-xml")
        if (!token.isNullOrBlank()) put("token", token)
        if (settings.username.isNotBlank()) put("login", settings.username)
        if (settings.password.isNotBlank()) put("password", settings.password)
        putAll(extra)
    }
    val endpoint = settings.portalEndpoint()
    val query = parameters.entries.joinToString("&", prefix = if ('?' in endpoint) "&" else "?") { (key, value) ->
        "${key.encodeURLParameter()}=${value.encodeURLParameter()}"
    }
    return parsePortalJson(httpGetTextWithHeaders(endpoint + query, stalkerHeaders(settings, token))).jsonObject
}

private fun stalkerHeaders(settings: LiveTvStalkerSettings, token: String?): Map<String, String> = buildMap {
    put("User-Agent", "Mozilla/5.0 (QtEmbedded; U; Linux; MAG254; en) AppleWebKit/533.3 MAG200 stbapp ver: 4 rev: 2721 Mobile Safari/533.3")
    put("X-User-Agent", "Model: MAG254; Link: Ethernet")
    put("Referer", settings.portalBaseUrl())
    put("Cookie", "mac=${settings.macAddress}; stb_lang=en; timezone=Europe%2FIstanbul")
    if (!token.isNullOrBlank()) put("Authorization", "Bearer $token")
}

private fun LiveTvXtreamSettings.normalized() = copy(
    serverUrl = serverUrl.trim().trimEnd('/').substringBefore("/player_api.php").trimEnd('/'),
    username = username.trim(), password = password.trim(),
)
private fun LiveTvXtreamSettings.liveStreamUrl(id: String, extension: String) =
    "$serverUrl/live/${username.encodeURLParameter()}/${password.encodeURLParameter()}/${id.encodeURLParameter()}.${extension.encodeURLParameter()}"
private fun LiveTvStalkerSettings.normalized() = copy(
    portalUrl = portalUrl.trim().trimEnd('/'), macAddress = macAddress.trim().uppercase(),
    username = username.trim(), password = password.trim(),
)
private fun LiveTvStalkerSettings.portalEndpoint(): String {
    val normalized = portalUrl.trim().trimEnd('/')
    return when {
        normalized.contains("portal.php", ignoreCase = true) -> normalized
        normalized.contains("server/load.php", ignoreCase = true) -> normalized
        normalized.endsWith("/c", ignoreCase = true) -> normalized.dropLast(2) + "/portal.php"
        else -> "$normalized/portal.php"
    }
}
private fun LiveTvStalkerSettings.portalBaseUrl(): String {
    val base = portalUrl.trim()
        .substringBefore("/portal.php")
        .substringBefore("/server/load.php")
        .trimEnd('/')
        .removeSuffix("/c")
    return "$base/c/"
}
private fun String.playableUrl() = trim().removePrefix("ffmpeg ").removePrefix("auto ").substringBefore(' ').trim()
private fun JsonObject.js() = (this["js"] as? JsonObject) ?: this

/**
 * Campo escalar de painel, tolerante ao formato: painéis Xtream/Stalker
 * mandam o mesmo id ora como número, ora como string, ora dentro de array
 * ("category_ids":[9] em vez de "category_id":"9" — teste do Davi,
 * 2026-12-26). Array vale o primeiro elemento escalar (ou o id/name do
 * primeiro objeto); objeto vale o id/name dele. Um campo fora do formato
 * esperado nunca derruba o catálogo inteiro.
 */
private fun JsonObject.string(key: String): String? = this[key].scalarText()

private fun JsonElement?.scalarText(): String? = when (this) {
    is JsonPrimitive -> contentOrNull?.trim()?.takeIf(String::isNotBlank)
    is JsonArray -> firstNotNullOfOrNull { it.scalarText() }
    is JsonObject -> (this["id"] ?: this["category_id"] ?: this["name"]).scalarText()
    else -> null
}

/** Id de categoria do item: category_id escalar ou category_ids array. */
private fun JsonObject.categoryId(): String? =
    string("category_id") ?: string("category_ids") ?: string("categoryId")

/**
 * Parse do JSON de painel que não quebra por catálogo gigante: a leitura
 * HTTP tem teto de 16 MiB e marca o corte com "...[truncated]" — lista
 * Xtream de filmes/séries passa disso fácil (erro do Davi: offset
 * 16746806, bem no teto) e o JSON truncado derrubava o Sob demanda
 * inteiro. Se o parse completo falhar e a raiz for um array, salva os
 * elementos completos até o corte e fecha o array: catálogo parcial
 * tocável vale mais que erro. Sem elemento completo, o erro original
 * sobe como antes.
 */
internal fun parsePortalJson(text: String): JsonElement {
    val body = text.trim().trimStart('\uFEFF')
    return try {
        portalJson.parseToJsonElement(body)
    } catch (failure: Exception) {
        val salvaged = salvageTruncatedJsonArray(body)
            ?: throw failure
        portalJson.parseToJsonElement(salvaged)
    }
}

private fun salvageTruncatedJsonArray(text: String): String? {
    val body = text.substringBefore("\n...[truncated]").trim()
    if (!body.startsWith('[')) return null
    var depth = 0
    var inString = false
    var escaped = false
    var lastCompleteEnd = -1
    for (index in body.indices) {
        val char = body[index]
        if (inString) {
            when {
                escaped -> escaped = false
                char == '\\' -> escaped = true
                char == '"' -> inString = false
            }
            continue
        }
        when (char) {
            '"' -> inString = true
            '[', '{' -> depth++
            ']', '}' -> {
                depth--
                // Fechou um elemento objeto da raiz: até aqui é JSON válido
                // se fechar o array logo depois.
                if (depth == 1 && char == '}') lastCompleteEnd = index
                if (depth == 0) return null
            }
        }
    }
    if (lastCompleteEnd < 0) return null
    return body.substring(0, lastCompleteEnd + 1) + "]"
}
private fun JsonObject.array(key: String) = (this[key] as? JsonArray)?.toList().orEmpty()
private fun JsonElement.arrayOrEmpty() = (this as? JsonArray)?.toList() ?: (this as? JsonObject)?.array("data").orEmpty()


internal suspend fun fetchXtreamVodCatalog(
    settings: LiveTvXtreamSettings,
    kind: LiveTvVodKind,
    sourceId: String = LIVE_TV_VOD_LEGACY_XTREAM_SOURCE_ID,
    sourceName: String = "Xtream",
): LiveTvVodCatalog {
    val normalized = settings.normalized()
    val (categoryAction, listAction) = when (kind) {
        LiveTvVodKind.Movies -> "get_vod_categories" to "get_vod_streams"
        LiveTvVodKind.Series -> "get_series_categories" to "get_series"
    }
    // Ids com prefixo da fonte p/ mesclar fontes sem colisao; a fonte
    // legada (Xtream da TV) mantem os ids de sempre.
    val prefix = if (sourceId == LIVE_TV_VOD_LEGACY_XTREAM_SOURCE_ID) "" else "$sourceId:"
    val categoriesElement = xtreamRequest(normalized, categoryAction)
    checkXtreamVodAuth(categoriesElement, sourceName)
    val categories = categoriesElement.arrayOrEmpty().mapNotNull { element ->
        val item = element as? JsonObject ?: return@mapNotNull null
        val id = item.categoryId() ?: item.string("id") ?: return@mapNotNull null
        LiveTvVodCategory(id = prefix + id, name = item.string("category_name") ?: item.string("name") ?: id)
    }
    val itemsElement = xtreamRequest(normalized, listAction)
    checkXtreamVodAuth(itemsElement, sourceName)
    val items = itemsElement.arrayOrEmpty().mapNotNull { element ->
        val item = element as? JsonObject ?: return@mapNotNull null
        val name = item.string("name") ?: item.string("title") ?: return@mapNotNull null
        val remoteId = when (kind) {
            LiveTvVodKind.Movies -> item.string("stream_id")
            LiveTvVodKind.Series -> item.string("series_id")
        } ?: return@mapNotNull null
        LiveTvVodItem(
            id = "$prefix" + "xtream-${kind.name.lowercase()}:$remoteId",
            remoteId = remoteId,
            kind = kind,
            name = name,
            posterUrl = item.string("stream_icon") ?: item.string("cover"),
            categoryId = item.categoryId()?.let { categoryId -> prefix + categoryId },
            rating = item.string("rating")?.toDoubleOrNull()?.takeIf { it > 0.0 },
            plot = item.string("plot"),
            year = (item.string("year") ?: item.string("releaseDate") ?: item.string("release_date"))
                ?.take(4)
                ?.takeIf { year -> year.all(Char::isDigit) },
            extension = item.string("container_extension")?.trim()?.trimStart('.')?.ifBlank { null },
            addedSeconds = item.string("added")?.toLongOrNull() ?: item.string("last_modified")?.toLongOrNull(),
            sourceId = sourceId,
            sourceName = sourceName,
        )
    }.distinctBy { it.id }
    val usedCategoryIds = items.mapNotNull { it.categoryId }.toSet()
    return LiveTvVodCatalog(
        categories = categories.filter { it.id in usedCategoryIds },
        items = items,
    )
}

/**
 * Login recusado no painel volta como objeto com user_info.auth = 0
 * (nao como erro HTTP): sem esta checagem viraria catalogo vazio mudo.
 */
private fun checkXtreamVodAuth(element: JsonElement, sourceName: String) {
    val root = element as? JsonObject ?: return
    val userInfo = root["user_info"] as? JsonObject ?: return
    val auth = (userInfo["auth"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase()
    if (auth == "0" || auth == "false") {
        throw LiveTvVodException(LiveTvVodError.LoginRefused, sourceName)
    }
}

internal suspend fun fetchXtreamSeriesEpisodes(
    settings: LiveTvXtreamSettings,
    seriesId: String,
    sourceName: String = "Xtream",
): List<LiveTvVodEpisode> {
    val normalized = settings.normalized()
    val element = xtreamRequest(normalized, "get_series_info", mapOf("series_id" to seriesId))
    checkXtreamVodAuth(element, sourceName)
    val root = element as? JsonObject ?: return emptyList()
    val episodes = root["episodes"]
    val groups: List<Pair<String?, JsonElement>> = when (episodes) {
        is JsonObject -> episodes.entries.map { (season, value) -> season to value }
        is JsonArray -> episodes.map { null to it }
        else -> emptyList()
    }
    return groups.flatMap { (seasonKey, value) ->
        val list = (value as? JsonArray)?.toList() ?: listOf(value)
        list.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val id = item.string("id") ?: return@mapNotNull null
            val info = item["info"] as? JsonObject
            val season = item.string("season")?.toIntOrNull() ?: seasonKey?.toIntOrNull() ?: 1
            val number = item.string("episode_num")?.toIntOrNull() ?: 0
            val extension = item.string("container_extension")?.trim()?.trimStart('.')?.ifBlank { null } ?: "mp4"
            val streamUrl = item.string("direct_source")
                ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                ?: normalized.seriesStreamUrl(id, extension)
            if (streamUrl.isBlank()) return@mapNotNull null
            LiveTvVodEpisode(
                id = id,
                season = season,
                episodeNumber = number,
                title = item.string("title")?.takeIf(String::isNotBlank) ?: "Episode $number",
                plot = info?.string("plot"),
                imageUrl = info?.string("movie_image"),
                durationText = info?.string("duration"),
                streamUrl = streamUrl,
                extension = extension,
                headers = streamRequestHeaders,
            )
        }
    }.sortedWith(compareBy({ it.season }, { it.episodeNumber }))
}

internal fun xtreamMovieStreamUrl(settings: LiveTvXtreamSettings, item: LiveTvVodItem): String {
    val normalized = settings.normalized()
    val extension = item.extension ?: "mp4"
    return "${normalized.serverUrl}/movie/${normalized.username.encodeURLParameter()}/${normalized.password.encodeURLParameter()}/${item.remoteId.encodeURLParameter()}.${extension.encodeURLParameter()}"
}

internal val liveTvVodRequestHeaders: Map<String, String> get() = streamRequestHeaders

private fun LiveTvXtreamSettings.seriesStreamUrl(id: String, extension: String) =
    "$serverUrl/series/${username.encodeURLParameter()}/${password.encodeURLParameter()}/${id.encodeURLParameter()}.${extension.encodeURLParameter()}"
