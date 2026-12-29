package com.nuvio.app.features.livetv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.dismissNuvioBottomSheet
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import com.nuvio.app.features.tmdb.buildTmdbUrl
import com.nuvio.app.features.tmdb.normalizeTmdbLanguage
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_remove
import nuvio.composeapp.generated.resources.live_tv_on_demand_movies
import nuvio.composeapp.generated.resources.live_tv_on_demand_series
import nuvio.composeapp.generated.resources.live_tv_vod_match_failed
import nuvio.composeapp.generated.resources.live_tv_vod_match_hint
import nuvio.composeapp.generated.resources.live_tv_vod_match_no_key
import nuvio.composeapp.generated.resources.live_tv_vod_match_no_results
import nuvio.composeapp.generated.resources.live_tv_vod_match_saved
import nuvio.composeapp.generated.resources.live_tv_vod_match_search
import nuvio.composeapp.generated.resources.live_tv_vod_match_title
import nuvio.composeapp.generated.resources.live_tv_vod_match_year
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

// ---------------------------------------------------------------------------------------------
// Corrigir correspondencia do On Demand: o titulo da lista do usuario
// casado na mao com o TMDB (chave do proprio usuario, nenhuma embutida).
// A correcao troca nome/poster/ano/sinopse/nota exibidos; a fonte, a URL
// e os episodios continuam os da lista. Guardada por perfil, teto de
// entradas, fora de sync/backup/exportacao.
// ---------------------------------------------------------------------------------------------

@Serializable
data class LiveTvVodMatchOverride(
    val tmdbId: Int,
    val mediaType: String,
    val imdbId: String? = null,
    val name: String,
    val posterUrl: String? = null,
    val year: String? = null,
    val plot: String? = null,
    val rating: Double? = null,
)

internal fun LiveTvVodItem.withVodMatchOverride(override: LiveTvVodMatchOverride?): LiveTvVodItem =
    if (override == null) {
        this
    } else {
        copy(
            name = override.name,
            posterUrl = override.posterUrl ?: posterUrl,
            year = override.year ?: year,
            plot = override.plot ?: plot,
            rating = override.rating ?: rating,
        )
    }

private const val LIVE_TV_VOD_MATCH_MAX_ENTRIES = 500

object LiveTvVodMatchRepository {
    private val json = Json { ignoreUnknownKeys = true }
    private val _overrides = MutableStateFlow<Map<String, LiveTvVodMatchOverride>>(emptyMap())
    val overrides: StateFlow<Map<String, LiveTvVodMatchOverride>> = _overrides.asStateFlow()
    private var loaded = false

    fun ensureLoaded() {
        if (loaded) return
        loaded = true
        _overrides.value = runCatching {
            val blob = LiveTvStorage.loadVodMatchOverridesBlob()?.takeIf(String::isNotBlank)
                ?: return@runCatching emptyMap()
            json.decodeFromString<Map<String, LiveTvVodMatchOverride>>(blob)
        }.getOrDefault(emptyMap())
    }

    /** Troca de perfil: reler do storage do perfil novo. */
    fun onProfileChanged() {
        loaded = false
        _overrides.value = emptyMap()
        ensureLoaded()
        LiveTvOnDemandRepository.onVodMatchOverridesChanged()
    }

    fun overrideFor(itemId: String): LiveTvVodMatchOverride? {
        ensureLoaded()
        return _overrides.value[itemId]
    }

    fun save(itemId: String, override: LiveTvVodMatchOverride) {
        ensureLoaded()
        val next = (_overrides.value + (itemId to override))
            .entries
            .toList()
            .takeLast(LIVE_TV_VOD_MATCH_MAX_ENTRIES)
            .associate { it.key to it.value }
        persist(next)
    }

    fun clear(itemId: String) {
        ensureLoaded()
        if (itemId !in _overrides.value) return
        persist(_overrides.value - itemId)
    }

    private fun persist(next: Map<String, LiveTvVodMatchOverride>) {
        _overrides.value = next
        runCatching {
            LiveTvStorage.saveVodMatchOverridesBlob(
                if (next.isEmpty()) "" else json.encodeToString(next),
            )
        }
        LiveTvOnDemandRepository.onVodMatchOverridesChanged()
    }
}

// ---------------------------------------------------------------------------------------------
// Busca no TMDB (nome/ano/tipo ou ID do IMDb colado)
// ---------------------------------------------------------------------------------------------

internal class LiveTvVodMatchNoKeyException : Exception()

internal fun extractVodMatchImdbId(query: String): String? =
    Regex("""tt\d{7,10}""").find(query.trim().lowercase())?.value

/** Nome da lista limpo p/ pre-preencher a busca (tags de qualidade/idioma fora). */
internal fun cleanVodMatchQuery(name: String): String {
    var cleaned = name
    cleaned = cleaned.replace(Regex("""\[[^\]]*]"""), " ")
    cleaned = cleaned.replace(
        Regex(
            """(?i)\b(4k|uhd|fhd|full\s*hd|hd|720p|1080p|2160p|480p|dual\s*audio|dublado|legendado|nacional|web-?dl|bluray|hdtv|x264|x265|hevc)\b""",
        ),
        " ",
    )
    cleaned = cleaned.replace(Regex("""\(\d{4}\)"""), " ")
    cleaned = cleaned.replace(Regex("""\s+"""), " ").trim()
    return cleaned.ifBlank { name.trim() }
}

internal fun parseVodMatchResults(payload: String, mediaType: String): List<LiveTvVodMatchOverride> {
    val root = runCatching { Json.parseToJsonElement(payload) as? JsonObject }.getOrNull()
        ?: return emptyList()
    val results = when {
        root["results"] is JsonArray -> root["results"] as JsonArray
        mediaType == "movie" -> root["movie_results"] as? JsonArray
        else -> root["tv_results"] as? JsonArray
    } ?: return emptyList()
    return results.mapNotNull { element ->
        val item = element as? JsonObject ?: return@mapNotNull null
        val id = (item["id"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
            ?: return@mapNotNull null
        val name = listOf("title", "name", "original_title", "original_name")
            .firstNotNullOfOrNull { key ->
                (item[key] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
            } ?: return@mapNotNull null
        val date = listOf("release_date", "first_air_date")
            .firstNotNullOfOrNull { key -> (item[key] as? JsonPrimitive)?.contentOrNull }
        val posterPath = (item["poster_path"] as? JsonPrimitive)?.contentOrNull
            ?.takeIf(String::isNotBlank)
        LiveTvVodMatchOverride(
            tmdbId = id,
            mediaType = mediaType,
            name = name,
            posterUrl = posterPath?.let { path -> "https://image.tmdb.org/t/p/w500$path" },
            year = date?.take(4)?.takeIf { year -> year.all(Char::isDigit) },
            plot = (item["overview"] as? JsonPrimitive)?.contentOrNull
                ?.takeIf(String::isNotBlank),
            rating = (item["vote_average"] as? JsonPrimitive)?.contentOrNull
                ?.toDoubleOrNull()?.takeIf { it > 0.0 },
        )
    }
}

internal suspend fun searchVodMatch(
    query: String,
    year: String,
    kind: LiveTvVodKind,
): List<LiveTvVodMatchOverride> = withContext(Dispatchers.Default) {
    val settings = TmdbSettingsRepository.snapshot()
    val apiKey = TmdbSettingsRepository.effectiveApiKey()
    if (apiKey.isBlank()) throw LiveTvVodMatchNoKeyException()
    val language = normalizeTmdbLanguage(settings.language)
    val mediaType = if (kind == LiveTvVodKind.Movies) "movie" else "tv"
    val imdbId = extractVodMatchImdbId(query)
    val url = if (imdbId != null) {
        buildTmdbUrl(
            endpoint = "find/$imdbId",
            apiKey = apiKey,
            query = mapOf(
                "external_source" to "imdb_id",
                "language" to language,
            ),
        )
    } else {
        val yearParam = if (mediaType == "movie") "primary_release_year" else "first_air_date_year"
        buildTmdbUrl(
            endpoint = "search/$mediaType",
            apiKey = apiKey,
            query = mapOf(
                "query" to query.trim().encodeURLParameter(),
                "language" to language,
                "include_adult" to "false",
                yearParam to year.trim().takeIf { it.length == 4 && it.all(Char::isDigit) }.orEmpty(),
            ),
        )
    }
    val payload = httpGetText(url)
    parseVodMatchResults(payload, mediaType).map { candidate ->
        if (imdbId != null) candidate.copy(imdbId = imdbId) else candidate
    }
}

// ---------------------------------------------------------------------------------------------
// UI
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiveTvVodMatchSheet(
    item: LiveTvVodItem,
    onDismiss: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val coroutineScope = rememberCoroutineScope()
    val dismiss: () -> Unit = {
        coroutineScope.launch { dismissNuvioBottomSheet(sheetState = sheetState, onDismiss = onDismiss) }
    }
    var query by rememberSaveable(item.id) { mutableStateOf(cleanVodMatchQuery(item.name)) }
    var year by rememberSaveable(item.id) { mutableStateOf(item.year.orEmpty()) }
    var kind by rememberSaveable(item.id) { mutableStateOf(item.kind) }
    var isSearching by remember(item.id) { mutableStateOf(false) }
    var results by remember(item.id) { mutableStateOf<List<LiveTvVodMatchOverride>>(emptyList()) }
    var message by remember(item.id) { mutableStateOf<String?>(null) }
    var searched by remember(item.id) { mutableStateOf(false) }
    val overrides by LiveTvVodMatchRepository.overrides.collectAsState()
    val hasOverride = overrides.containsKey(item.id)

    fun runSearch() {
        if (isSearching || query.isBlank()) return
        isSearching = true
        message = null
        coroutineScope.launch {
            try {
                results = searchVodMatch(query = query, year = year, kind = kind)
                searched = true
            } catch (error: CancellationException) {
                throw error
            } catch (error: LiveTvVodMatchNoKeyException) {
                results = emptyList()
                searched = true
                message = getString(Res.string.live_tv_vod_match_no_key)
            } catch (error: Throwable) {
                results = emptyList()
                searched = true
                message = getString(Res.string.live_tv_vod_match_failed)
            } finally {
                isSearching = false
            }
        }
    }

    LaunchedEffect(item.id) { LiveTvVodMatchRepository.ensureLoaded() }

    NuvioModalBottomSheet(
        scrollContent = false,
        onDismissRequest = dismiss,
        sheetState = sheetState,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "match-header") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(Res.string.live_tv_vod_match_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = tokens.colors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(Res.string.live_tv_vod_match_hint, item.name),
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textMuted,
                    )
                }
            }
            item(key = "match-fields") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            label = { Text(stringResource(Res.string.live_tv_vod_match_search)) },
                        )
                        OutlinedTextField(
                            value = year,
                            onValueChange = { value -> year = value.filter(Char::isDigit).take(4) },
                            modifier = Modifier.width(96.dp),
                            singleLine = true,
                            label = { Text(stringResource(Res.string.live_tv_vod_match_year)) },
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LiveTvPanelFilterChip(
                            label = stringResource(Res.string.live_tv_on_demand_movies),
                            selected = kind == LiveTvVodKind.Movies,
                            onClick = { kind = LiveTvVodKind.Movies },
                        )
                        LiveTvPanelFilterChip(
                            label = stringResource(Res.string.live_tv_on_demand_series),
                            selected = kind == LiveTvVodKind.Series,
                            onClick = { kind = LiveTvVodKind.Series },
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Button(onClick = ::runSearch, enabled = !isSearching && query.isNotBlank()) {
                            if (isSearching) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    color = tokens.colors.onAccent,
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = stringResource(Res.string.live_tv_vod_match_search))
                        }
                    }
                    if (hasOverride) {
                        OutlinedButton(
                            onClick = {
                                LiveTvVodMatchRepository.clear(item.id)
                                dismiss()
                            },
                        ) {
                            Text(text = stringResource(Res.string.action_remove))
                        }
                    }
                }
            }
            when {
                message != null -> item(key = "match-message") {
                    Text(
                        text = message.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.colors.textMuted,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                }

                searched && results.isEmpty() && !isSearching -> item(key = "match-empty") {
                    Text(
                        text = stringResource(Res.string.live_tv_vod_match_no_results),
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.colors.textMuted,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                }

                else -> items(results, key = { candidate -> "match:${candidate.mediaType}:${candidate.tmdbId}" }) { candidate ->
                    LiveTvVodMatchCandidateRow(
                        candidate = candidate,
                        onClick = {
                            LiveTvVodMatchRepository.save(item.id, candidate)
                            coroutineScope.launch {
                                NuvioToastController.show(
                                    getString(Res.string.live_tv_vod_match_saved, candidate.name),
                                )
                            }
                            dismiss()
                        },
                    )
                }
            }
            item(key = "match-bottom-space") { Spacer(modifier = Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun LiveTvVodMatchCandidateRow(
    candidate: LiveTvVodMatchOverride,
    onClick: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(tokens.shapes.compactCard)
            .clickable(onClick = onClick)
            .padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(52.dp)
                .aspectRatio(2f / 3f)
                .clip(tokens.shapes.compactCard)
                .background(tokens.colors.surfaceCard),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Movie,
                contentDescription = null,
                tint = tokens.colors.textMuted,
                modifier = Modifier.size(20.dp),
            )
            if (!candidate.posterUrl.isNullOrBlank()) {
                AsyncImage(
                    model = candidate.posterUrl,
                    contentDescription = candidate.name,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = candidate.name,
                style = MaterialTheme.typography.labelLarge,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOfNotNull(
                candidate.year,
                candidate.rating?.let { rating -> formatVodRating(rating) },
            ).joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.textMuted,
                )
            }
            candidate.plot?.let { plot ->
                Text(
                    text = plot,
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
