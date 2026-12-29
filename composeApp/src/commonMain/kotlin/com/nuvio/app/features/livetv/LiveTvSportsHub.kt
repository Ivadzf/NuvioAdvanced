package com.nuvio.app.features.livetv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SportsSoccer
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.tvFocusRing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_reminder_action
import nuvio.composeapp.generated.resources.live_tv_reminder_action_remove
import nuvio.composeapp.generated.resources.live_tv_sports_broadcast
import nuvio.composeapp.generated.resources.live_tv_sports_can_watch
import nuvio.composeapp.generated.resources.live_tv_sports_choose_teams
import nuvio.composeapp.generated.resources.live_tv_sports_day_today
import nuvio.composeapp.generated.resources.live_tv_sports_day_tomorrow
import nuvio.composeapp.generated.resources.live_tv_sports_day_yesterday
import nuvio.composeapp.generated.resources.live_tv_sports_epg_match
import nuvio.composeapp.generated.resources.live_tv_sports_favorite_league
import nuvio.composeapp.generated.resources.live_tv_sports_filter_live
import nuvio.composeapp.generated.resources.live_tv_sports_follow_team
import nuvio.composeapp.generated.resources.live_tv_sports_games_count
import nuvio.composeapp.generated.resources.live_tv_sports_live_badge
import nuvio.composeapp.generated.resources.live_tv_sports_live_now
import nuvio.composeapp.generated.resources.live_tv_sports_my_teams
import nuvio.composeapp.generated.resources.live_tv_sports_no_channels
import nuvio.composeapp.generated.resources.live_tv_sports_no_watch_path
import nuvio.composeapp.generated.resources.live_tv_sports_search_teams
import nuvio.composeapp.generated.resources.live_tv_sports_see_all
import nuvio.composeapp.generated.resources.live_tv_sports_sport_baseball
import nuvio.composeapp.generated.resources.live_tv_sports_sport_basketball
import nuvio.composeapp.generated.resources.live_tv_sports_sport_football
import nuvio.composeapp.generated.resources.live_tv_sports_sport_hockey
import nuvio.composeapp.generated.resources.live_tv_sports_sport_mma
import nuvio.composeapp.generated.resources.live_tv_sports_sport_soccer
import nuvio.composeapp.generated.resources.live_tv_sports_unfavorite_league
import nuvio.composeapp.generated.resources.live_tv_sports_unfollow_team
import nuvio.composeapp.generated.resources.live_tv_sports_vs
import nuvio.composeapp.generated.resources.live_tv_sports_watch
import nuvio.composeapp.generated.resources.live_tv_sports_weekday_fri
import nuvio.composeapp.generated.resources.live_tv_sports_weekday_mon
import nuvio.composeapp.generated.resources.live_tv_sports_weekday_sat
import nuvio.composeapp.generated.resources.live_tv_sports_weekday_sun
import nuvio.composeapp.generated.resources.live_tv_sports_weekday_thu
import nuvio.composeapp.generated.resources.live_tv_sports_weekday_tue
import nuvio.composeapp.generated.resources.live_tv_sports_weekday_wed
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

// SportsHub (10128): casca de navegacao do modelo do Enhanced
// (dia -> filtro -> ao vivo agora -> ligas recolhiveis -> folha do
// jogo), adaptada sobre o miolo que ja existia (ESPN sem chave,
// jogo x canal, seguir time, lembrete, fontes por catalogo, cache/
// pausa do 10126). Sem playlist o hub abre igual: a aba TV continua
// sempre visivel e o esporte nao depende de lista configurada.
// Diferencas de proposito vs prints: Live now so existe em hoje,
// Watch so promete com caminho casado, anti-spoiler vale na folha
// tambem, emissora declarada nunca vira canal da lista.

// ---------------------------------------------------------------------------------------------
// Preferencias do hub (por perfil)
// ---------------------------------------------------------------------------------------------

internal data class LiveTvSportsHubPrefs(
    val favoriteLeagueIds: Set<String> = emptySet(),
    val collapsedLeagueIds: Set<String> = emptySet(),
    val hideScores: Boolean = false,
)

internal fun encodeLiveTvSportsHubPrefs(prefs: LiveTvSportsHubPrefs): String = buildString {
    append("favorites=").append(prefs.favoriteLeagueIds.sorted().joinToString(",")).append('\n')
    append("collapsed=").append(prefs.collapsedLeagueIds.sorted().joinToString(",")).append('\n')
    append("hideScores=").append(if (prefs.hideScores) "1" else "0")
}

internal fun decodeLiveTvSportsHubPrefs(blob: String): LiveTvSportsHubPrefs {
    var prefs = LiveTvSportsHubPrefs()
    blob.lineSequence().forEach { line ->
        val key = line.substringBefore('=', "").trim()
        val value = line.substringAfter('=', "").trim()
        prefs = when (key) {
            "favorites" -> prefs.copy(
                favoriteLeagueIds = value.split(',').map(String::trim).filter(String::isNotEmpty).toSet(),
            )
            "collapsed" -> prefs.copy(
                collapsedLeagueIds = value.split(',').map(String::trim).filter(String::isNotEmpty).toSet(),
            )
            "hideScores" -> prefs.copy(hideScores = value == "1")
            else -> prefs
        }
    }
    return prefs
}

internal object LiveTvSportsHubPrefsRepository {
    private val _prefs = MutableStateFlow(LiveTvSportsHubPrefs())
    val prefs: StateFlow<LiveTvSportsHubPrefs> = _prefs.asStateFlow()
    private var hasLoaded = false

    fun ensureLoaded() {
        if (hasLoaded) return
        hasLoaded = true
        _prefs.value = decodeLiveTvSportsHubPrefs(LiveTvStorage.loadSportsHubPrefsBlob().orEmpty())
    }

    private fun update(transform: (LiveTvSportsHubPrefs) -> LiveTvSportsHubPrefs) {
        ensureLoaded()
        _prefs.value = transform(_prefs.value)
        LiveTvStorage.saveSportsHubPrefsBlob(encodeLiveTvSportsHubPrefs(_prefs.value))
    }

    fun toggleFavoriteLeague(leagueId: String) = update { prefs ->
        prefs.copy(
            favoriteLeagueIds = if (leagueId in prefs.favoriteLeagueIds) {
                prefs.favoriteLeagueIds - leagueId
            } else {
                prefs.favoriteLeagueIds + leagueId
            },
        )
    }

    fun toggleCollapsedLeague(leagueId: String) = update { prefs ->
        prefs.copy(
            collapsedLeagueIds = if (leagueId in prefs.collapsedLeagueIds) {
                prefs.collapsedLeagueIds - leagueId
            } else {
                prefs.collapsedLeagueIds + leagueId
            },
        )
    }

    fun setHideScores(hide: Boolean) = update { it.copy(hideScores = hide) }
}

// ---------------------------------------------------------------------------------------------
// Logica pura do hub
// ---------------------------------------------------------------------------------------------

internal const val LIVE_TV_SPORTS_FILTER_CAN_WATCH = "can-watch"
internal const val LIVE_TV_SPORTS_DAY_MIN_OFFSET = -3
internal const val LIVE_TV_SPORTS_DAY_MAX_OFFSET = 7

/** Esporte da liga pelo caminho ESPN ("soccer/bra.1" -> "soccer"). */
internal fun liveTvSportsSportOf(league: LiveTvSportsLeague): String =
    league.path.substringBefore('/')

internal fun liveTvSportsSportLabelRes(sport: String): StringResource? = when (sport) {
    "soccer" -> Res.string.live_tv_sports_sport_soccer
    "basketball" -> Res.string.live_tv_sports_sport_basketball
    "football" -> Res.string.live_tv_sports_sport_football
    "hockey" -> Res.string.live_tv_sports_sport_hockey
    "baseball" -> Res.string.live_tv_sports_sport_baseball
    "mma" -> Res.string.live_tv_sports_sport_mma
    else -> null
}

/** Data local (fuso do aparelho) de um instante. */
internal fun liveTvSportsLocalDate(millis: Long, zone: TimeZone): LocalDate =
    Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone).date

/**
 * Jogos do dia escolhido na faixa. Jogo ao vivo e sempre de hoje
 * (comecou ontem a noite e ainda rola = hoje), nunca vaza p/ dia
 * passado/futuro como nos prints.
 */
internal fun liveTvSportsEventsOnDay(
    events: List<LiveTvSportsEvent>,
    dayOffset: Int,
    nowMillis: Long,
    zone: TimeZone = TimeZone.currentSystemDefault(),
): List<LiveTvSportsEvent> {
    val target = liveTvSportsLocalDate(nowMillis, zone).plus(DatePeriod(days = dayOffset))
    return events.filter { event ->
        if (event.state == LiveTvSportsState.Live) {
            dayOffset == 0
        } else {
            liveTvSportsLocalDate(event.startMillis, zone) == target
        }
    }
}

internal data class LiveTvSportsLeagueGroup(
    val league: LiveTvSportsLeague,
    val events: List<LiveTvSportsEvent>,
    val liveCount: Int,
)

/**
 * Agrupa por liga: favorita primeiro, depois a ordem padrao (BR no
 * topo). Dentro da liga: ao vivo, proximos por horario, encerrados
 * do mais recente; jogo de time seguido sobe dentro do mesmo estado.
 */
internal fun liveTvSportsGroupByLeague(
    events: List<LiveTvSportsEvent>,
    favoriteLeagueIds: Set<String>,
    followedTeamKeys: Set<String> = emptySet(),
): List<LiveTvSportsLeagueGroup> {
    val leagueOrder = liveTvSportsLeagues.withIndex().associate { it.value.id to it.index }
    return events.groupBy { it.league.id }
        .values
        .map { leagueEvents ->
            val sorted = leagueEvents.sortedWith(
                compareBy<LiveTvSportsEvent> {
                    when (it.state) {
                        LiveTvSportsState.Live -> 0
                        LiveTvSportsState.Upcoming -> 1
                        LiveTvSportsState.Finished -> 2
                    }
                }.thenByDescending { it.hasFollowedTeam(followedTeamKeys) }
                    .thenBy { if (it.state == LiveTvSportsState.Finished) -it.startMillis else it.startMillis },
            )
            LiveTvSportsLeagueGroup(
                league = sorted.first().league,
                events = sorted,
                liveCount = sorted.count { it.state == LiveTvSportsState.Live },
            )
        }
        .sortedWith(
            compareByDescending<LiveTvSportsLeagueGroup> { it.league.id in favoriteLeagueIds }
                .thenBy { leagueOrder[it.league.id] ?: Int.MAX_VALUE },
        )
}

/** Chaves de jogo com caminho de assistir casado (canal ou addon). */
internal fun liveTvSportsCanWatchKeys(
    matchedChannels: Map<String, List<LiveTvSportsChannelMatch>>,
    matchedAddonEvents: Map<String, List<LiveTvSportsAddonEvent>>,
): Set<String> = buildSet {
    matchedChannels.forEach { (key, matches) -> if (matches.isNotEmpty()) add(key) }
    matchedAddonEvents.forEach { (key, matches) -> if (matches.isNotEmpty()) add(key) }
}

/**
 * Streams de addon do jogo agrupadas por canal/addon (o nome que a
 * fonte declara), maior grupo primeiro. Nada e descartado: duas
 * streams do mesmo addon continuam as duas, agrupadas.
 */
internal fun liveTvSportsGroupAddonStreams(
    addonEvents: List<LiveTvSportsAddonEvent>,
): List<Pair<String, List<LiveTvSportsAddonEvent>>> =
    addonEvents.groupBy { it.addonName }
        .entries
        .map { it.key to it.value }
        .sortedWith(compareByDescending<Pair<String, List<LiveTvSportsAddonEvent>>> { it.second.size }
            .thenBy { it.first.lowercase() })

/** Time do seletor: competidor visto nos jogos carregados + liga. */
internal data class LiveTvSportsTeamOption(
    val competitor: LiveTvSportsCompetitor,
    val league: LiveTvSportsLeague,
)

internal fun liveTvSportsTeamOptions(events: List<LiveTvSportsEvent>): List<LiveTvSportsTeamOption> =
    events.flatMap { event ->
        event.competitors.map { competitor -> LiveTvSportsTeamOption(competitor, event.league) }
    }.distinctBy { liveTvSportsTeamKey(it.competitor) }
        .sortedBy { it.competitor.name.lowercase() }

// ---------------------------------------------------------------------------------------------
// Faixa de dias + chips
// ---------------------------------------------------------------------------------------------

@Composable
internal fun LiveTvSportsDayStrip(
    selectedOffset: Int,
    nowMillis: Long,
    onOffsetSelected: (Int) -> Unit,
) {
    val zone = TimeZone.currentSystemDefault()
    val today = liveTvSportsLocalDate(nowMillis, zone)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
    ) {
        (LIVE_TV_SPORTS_DAY_MIN_OFFSET..LIVE_TV_SPORTS_DAY_MAX_OFFSET).forEach { offset ->
            val date = today.plus(DatePeriod(days = offset))
            val label = when (offset) {
                0 -> stringResource(Res.string.live_tv_sports_day_today)
                -1 -> stringResource(Res.string.live_tv_sports_day_yesterday)
                1 -> stringResource(Res.string.live_tv_sports_day_tomorrow)
                else -> stringResource(liveTvSportsWeekdayRes(date))
            }
            LiveTvPanelFilterChip(
                label = "$label ${date.dayOfMonth.toString().padStart(2, '0')}/" +
                    date.monthNumber.toString().padStart(2, '0'),
                selected = offset == selectedOffset,
                onClick = { onOffsetSelected(offset) },
            )
        }
    }
}

private fun liveTvSportsWeekdayRes(date: LocalDate): StringResource =
    when (date.dayOfWeek.name) {
        "MONDAY" -> Res.string.live_tv_sports_weekday_mon
        "TUESDAY" -> Res.string.live_tv_sports_weekday_tue
        "WEDNESDAY" -> Res.string.live_tv_sports_weekday_wed
        "THURSDAY" -> Res.string.live_tv_sports_weekday_thu
        "FRIDAY" -> Res.string.live_tv_sports_weekday_fri
        "SATURDAY" -> Res.string.live_tv_sports_weekday_sat
        else -> Res.string.live_tv_sports_weekday_sun
    }

@Composable
internal fun LiveTvSportsHubChips(
    allLabel: String,
    sportsPresent: List<String>,
    liveCount: Int,
    showLiveChip: Boolean,
    followedCount: Int,
    canWatchCount: Int,
    selectedFilter: String,
    onFilterSelected: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
    ) {
        LiveTvPanelFilterChip(
            label = allLabel,
            selected = selectedFilter == LIVE_TV_SPORTS_FILTER_ALL,
            onClick = { onFilterSelected(LIVE_TV_SPORTS_FILTER_ALL) },
        )
        LiveTvPanelFilterChip(
            label = stringResource(Res.string.live_tv_sports_my_teams),
            selected = selectedFilter == LIVE_TV_SPORTS_FILTER_MY_TEAMS,
            onClick = { onFilterSelected(LIVE_TV_SPORTS_FILTER_MY_TEAMS) },
            count = followedCount.takeIf { it > 0 },
        )
        if (canWatchCount > 0) {
            LiveTvPanelFilterChip(
                label = stringResource(Res.string.live_tv_sports_can_watch),
                selected = selectedFilter == LIVE_TV_SPORTS_FILTER_CAN_WATCH,
                onClick = { onFilterSelected(LIVE_TV_SPORTS_FILTER_CAN_WATCH) },
                count = canWatchCount,
            )
        }
        if (showLiveChip && liveCount > 0) {
            LiveTvPanelFilterChip(
                label = stringResource(Res.string.live_tv_sports_filter_live),
                selected = selectedFilter == LIVE_TV_SPORTS_FILTER_LIVE,
                onClick = { onFilterSelected(LIVE_TV_SPORTS_FILTER_LIVE) },
                count = liveCount,
            )
        }
        sportsPresent.forEach { sport ->
            val labelRes = liveTvSportsSportLabelRes(sport)
            LiveTvPanelFilterChip(
                label = if (labelRes != null) stringResource(labelRes) else sport,
                selected = selectedFilter == "sport:$sport",
                onClick = { onFilterSelected("sport:$sport") },
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Live now + cabecalho de liga
// ---------------------------------------------------------------------------------------------

@Composable
internal fun LiveTvSportsLiveNow(
    events: List<LiveTvSportsEvent>,
    hideScores: Boolean,
    onEventClick: (LiveTvSportsEvent) -> Unit,
    onSeeAll: () -> Unit,
) {
    if (events.isEmpty()) return
    val tokens = MaterialTheme.nuvio
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(Res.string.live_tv_sports_live_now),
                style = MaterialTheme.typography.titleSmall,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(Res.string.live_tv_sports_see_all, events.size),
                style = MaterialTheme.typography.labelLarge,
                color = tokens.colors.accent,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onSeeAll)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8)) {
            items(events, key = { "live-now:${liveTvSportsEventKey(it)}" }) { event ->
                Surface(
                    modifier = Modifier.width(264.dp),
                    onClick = { onEventClick(event) },
                    color = tokens.colors.surface,
                    shape = tokens.shapes.compactCard,
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = event.league.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = tokens.colors.textMuted,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            LiveTvSportsLiveBadge(statusDetail = event.statusDetail)
                        }
                        if (event.competitors.size >= 2) {
                            event.competitors.forEach { competitor ->
                                LiveTvSportsCompetitorRow(
                                    competitor = competitor,
                                    showScore = !hideScores,
                                    dimmed = false,
                                )
                            }
                        } else {
                            Text(
                                text = event.name,
                                style = MaterialTheme.typography.titleSmall,
                                color = tokens.colors.textPrimary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (hideScores) {
                            Text(
                                text = stringResource(Res.string.live_tv_sports_vs),
                                style = MaterialTheme.typography.labelMedium,
                                color = tokens.colors.textMuted,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun LiveTvSportsLiveBadge(statusDetail: String) {
    val tokens = MaterialTheme.nuvio
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(Res.string.live_tv_sports_live_badge),
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(Color(0xFFE53935))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
        if (statusDetail.isNotBlank()) {
            Text(
                text = statusDetail,
                style = MaterialTheme.typography.labelMedium,
                color = tokens.colors.textSecondary,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun LiveTvSportsLeagueHeader(
    group: LiveTvSportsLeagueGroup,
    isFavorite: Boolean,
    isCollapsed: Boolean,
    onToggleCollapsed: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusRing(shape = RoundedCornerShape(10.dp))
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onToggleCollapsed)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = if (isCollapsed) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess,
            contentDescription = null,
            tint = tokens.colors.textMuted,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = group.league.label,
                style = MaterialTheme.typography.titleSmall,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = buildString {
                    if (group.liveCount > 0) {
                        append(stringResource(Res.string.live_tv_sports_live_badge))
                        append(' ').append(group.liveCount).append(" · ")
                    }
                    append(stringResource(Res.string.live_tv_sports_games_count, group.events.size))
                },
                style = MaterialTheme.typography.labelMedium,
                color = tokens.colors.textMuted,
                maxLines = 1,
            )
        }
        IconButton(onClick = onToggleFavorite, modifier = Modifier.size(36.dp)) {
            Icon(
                imageVector = if (isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                contentDescription = stringResource(
                    if (isFavorite) {
                        Res.string.live_tv_sports_unfavorite_league
                    } else {
                        Res.string.live_tv_sports_favorite_league
                    },
                    group.league.label,
                ),
                tint = if (isFavorite) tokens.colors.accent else tokens.colors.textMuted,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Folha do jogo
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiveTvSportsGameSheet(
    event: LiveTvSportsEvent,
    channels: List<LiveTvSportsChannelMatch>,
    addonEvents: List<LiveTvSportsAddonEvent>,
    nowMillis: Long,
    hideScores: Boolean,
    followedTeamKeys: Set<String>,
    hasReminder: Boolean,
    onDismiss: () -> Unit,
    onChannelClick: (LiveTvChannel) -> Unit,
    onAddonEventClick: (LiveTvSportsAddonEvent) -> Unit,
    onToggleFollowTeam: (LiveTvSportsCompetitor) -> Unit,
    onToggleReminder: (LiveTvSportsEvent, LiveTvChannel?) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    NuvioModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = event.league.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = tokens.colors.textMuted,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                when (event.state) {
                    LiveTvSportsState.Live -> LiveTvSportsLiveBadge(statusDetail = event.statusDetail)
                    LiveTvSportsState.Upcoming -> Text(
                        text = formatSportsStart(event.startMillis, nowMillis),
                        style = MaterialTheme.typography.labelLarge,
                        color = tokens.colors.accent,
                        fontWeight = FontWeight.SemiBold,
                    )
                    LiveTvSportsState.Finished -> Text(
                        text = event.statusDetail.ifBlank { formatSportsStart(event.startMillis, nowMillis) },
                        style = MaterialTheme.typography.labelLarge,
                        color = tokens.colors.textMuted,
                    )
                }
            }
            if (event.competitors.size >= 2) {
                event.competitors.forEach { competitor ->
                    LiveTvSportsCompetitorRow(
                        competitor = competitor,
                        showScore = !hideScores && event.state != LiveTvSportsState.Upcoming,
                        dimmed = !hideScores && event.state == LiveTvSportsState.Finished &&
                            event.competitors.any { it.isWinner } && !competitor.isWinner,
                        isFollowed = liveTvSportsTeamKey(competitor) in followedTeamKeys,
                        onToggleFollow = { onToggleFollowTeam(competitor) },
                    )
                }
                if (hideScores && event.state != LiveTvSportsState.Upcoming) {
                    Text(
                        text = stringResource(Res.string.live_tv_sports_vs),
                        style = MaterialTheme.typography.labelMedium,
                        color = tokens.colors.textMuted,
                    )
                }
            } else {
                Text(
                    text = event.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (event.broadcasts.isNotEmpty()) {
                Text(
                    text = stringResource(
                        Res.string.live_tv_sports_broadcast,
                        event.broadcasts.joinToString(", "),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.textMuted,
                )
            }
            val hasWatchPath = channels.isNotEmpty() || addonEvents.isNotEmpty()
            if (hasWatchPath && event.state != LiveTvSportsState.Finished) {
                Text(
                    text = stringResource(Res.string.live_tv_sports_watch),
                    style = MaterialTheme.typography.titleSmall,
                    color = tokens.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                // Streams de addon agrupadas por canal/addon, ao vivo
                // primeiro na pratica: o grupo maior abre a lista.
                liveTvSportsGroupAddonStreams(addonEvents).forEach { (addonName, streams) ->
                    Text(
                        text = addonName,
                        style = MaterialTheme.typography.labelMedium,
                        color = tokens.colors.textMuted,
                    )
                    streams.forEach { stream ->
                        LiveTvSportsWatchRow(
                            title = stream.name.ifBlank { addonName },
                            subtitle = null,
                            onClick = { onAddonEventClick(stream) },
                        )
                    }
                }
                channels.forEach { match ->
                    LiveTvSportsWatchRow(
                        title = match.channel.name,
                        subtitle = if (match.viaEpg) {
                            stringResource(Res.string.live_tv_sports_epg_match)
                        } else {
                            null
                        },
                        onClick = { onChannelClick(match.channel) },
                    )
                }
            } else if (event.state != LiveTvSportsState.Finished) {
                Text(
                    text = stringResource(Res.string.live_tv_sports_no_watch_path),
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.textMuted,
                )
            }
            if (event.state == LiveTvSportsState.Upcoming) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(tokens.colors.surface)
                        .clickable { onToggleReminder(event, channels.firstOrNull()?.channel) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = if (hasReminder) {
                            Icons.Rounded.NotificationsActive
                        } else {
                            Icons.Rounded.NotificationsNone
                        },
                        contentDescription = null,
                        tint = if (hasReminder) tokens.colors.accent else tokens.colors.textMuted,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = stringResource(
                            if (hasReminder) {
                                Res.string.live_tv_reminder_action_remove
                            } else {
                                Res.string.live_tv_reminder_action
                            },
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.colors.textPrimary,
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveTvSportsWatchRow(
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(tokens.colors.accent.copy(alpha = 0.14f))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.PlayArrow,
            contentDescription = null,
            tint = tokens.colors.accent,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.colors.textMuted,
                    maxLines = 1,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Seletor de times (esporte -> liga -> busca -> estrela)
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiveTvSportsTeamPickerSheet(
    options: List<LiveTvSportsTeamOption>,
    followedTeamKeys: Set<String>,
    onDismiss: () -> Unit,
    onToggleFollowTeam: (LiveTvSportsCompetitor) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedSport by remember { mutableStateOf<String?>(null) }
    var selectedLeagueId by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    val sportsPresent = remember(options) {
        options.map { liveTvSportsSportOf(it.league) }.distinct()
    }
    val leaguesPresent = remember(options, selectedSport) {
        options.filter { selectedSport == null || liveTvSportsSportOf(it.league) == selectedSport }
            .map { it.league }.distinctBy { it.id }
    }
    val visible = remember(options, selectedSport, selectedLeagueId, query) {
        options.filter { option ->
            (selectedSport == null || liveTvSportsSportOf(option.league) == selectedSport) &&
                (selectedLeagueId == null || option.league.id == selectedLeagueId) &&
                (query.isBlank() ||
                    normalizeSportsName(option.competitor.name).contains(normalizeSportsName(query)))
        }
    }
    NuvioModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(Res.string.live_tv_sports_choose_teams),
                style = MaterialTheme.typography.titleMedium,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
            ) {
                sportsPresent.forEach { sport ->
                    val labelRes = liveTvSportsSportLabelRes(sport)
                    LiveTvPanelFilterChip(
                        label = if (labelRes != null) stringResource(labelRes) else sport,
                        selected = selectedSport == sport,
                        onClick = {
                            selectedSport = if (selectedSport == sport) null else sport
                            selectedLeagueId = null
                        },
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
            ) {
                leaguesPresent.forEach { league ->
                    LiveTvPanelFilterChip(
                        label = league.label,
                        selected = selectedLeagueId == league.id,
                        onClick = {
                            selectedLeagueId = if (selectedLeagueId == league.id) null else league.id
                        },
                    )
                }
            }
            NuvioInputField(
                value = query,
                onValueChange = { query = it },
                placeholder = stringResource(Res.string.live_tv_sports_search_teams),
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(visible, key = { liveTvSportsTeamKey(it.competitor) }) { option ->
                    val competitor = option.competitor
                    val isFollowed = liveTvSportsTeamKey(competitor) in followedTeamKeys
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onToggleFollowTeam(competitor) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier.size(28.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (!competitor.logoUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = competitor.logoUrl,
                                    contentDescription = null,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Fit,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.SportsSoccer,
                                    contentDescription = null,
                                    tint = tokens.colors.textMuted,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = competitor.name,
                                style = MaterialTheme.typography.bodyMedium,
                                color = tokens.colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = option.league.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.colors.textMuted,
                                maxLines = 1,
                            )
                        }
                        Icon(
                            imageVector = if (isFollowed) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                            contentDescription = stringResource(
                                if (isFollowed) {
                                    Res.string.live_tv_sports_unfollow_team
                                } else {
                                    Res.string.live_tv_sports_follow_team
                                },
                                competitor.name,
                            ),
                            tint = if (isFollowed) tokens.colors.accent else tokens.colors.textMuted,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}
