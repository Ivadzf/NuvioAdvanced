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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SportsSoccer
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import co.touchlab.kermit.Logger
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.storage.AppFileCache
import com.nuvio.app.features.addons.AddonHttpException
import com.nuvio.app.features.addons.httpGetTextWithHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_sports_broadcast
import nuvio.composeapp.generated.resources.live_tv_sports_live_badge
import nuvio.composeapp.generated.resources.live_tv_reminder_action
import nuvio.composeapp.generated.resources.live_tv_reminder_action_remove
import nuvio.composeapp.generated.resources.live_tv_sports_epg_match
import nuvio.composeapp.generated.resources.live_tv_sports_follow_team
import nuvio.composeapp.generated.resources.live_tv_sports_no_channels
import nuvio.composeapp.generated.resources.live_tv_sports_rate_limited
import nuvio.composeapp.generated.resources.live_tv_sports_unfollow_team
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock
import kotlin.time.Instant

// ---------------------------------------------------------------------------------------------
// Models
// ---------------------------------------------------------------------------------------------

/** One ESPN scoreboard feed. Public, keyless endpoints, so this works the same on Android and iOS. */
data class LiveTvSportsLeague(
    val id: String,
    val label: String,
    val path: String,
    /**
     * Dias buscados por liga (janela centrada em hoje): liga principal
     * cobre a faixa inteira (-3..+7); liga secundaria cobre -1..+1 p/
     * ampliar a cobertura sem multiplicar pedidos a ESPN (429 pausa
     * tudo, ver cache/pausa do 10126).
     */
    val fetchWindowDays: Int = 3,
)

// Esportes enxuto (jogo x canais da lista + seguir time + lembrete):
// ideia adaptada das forks IPTV analisadas (NuvioPlusIPTV/One-M/Lucid,
// GPL-3.0), reimplementada sobre a aba Sports/ESPN que ja existia.
// Cobertura provada ao vivo em 2026-12-24 na ESPN publica (sem chave):
// Brasileirao Serie A (bra.1) com a ultima rodada de 02/12/2026 e a
// proxima temporada ja tabelada p/ 27/01/2027, Copa do Brasil e
// Libertadores respondendo, UFC (mma/ufc) com evento em 12/12/2026 e
// proximo em 23/01/2027. A ESPN nao declara emissora brasileira
// (broadcasts vazio no bra.1; no UFC vem a emissora dos EUA), entao o
// casamento com canal e por nome dos times/emissora declarada e, como
// apoio rotulado, pela grade (EPG) -- nunca canal inventado.
internal val liveTvSportsLeagues = listOf(
    // Brasil e America do Sul primeiro (padrao do Davi); favorita do
    // usuario manda na ordem da lista quando ele marca.
    LiveTvSportsLeague("bra.1", "Brasileirão Série A", "soccer/bra.1", fetchWindowDays = 11),
    LiveTvSportsLeague("bra.2", "Brasileirão Série B", "soccer/bra.2"),
    LiveTvSportsLeague("bra.copa_do_brazil", "Copa do Brasil", "soccer/bra.copa_do_brazil", fetchWindowDays = 11),
    LiveTvSportsLeague("bra.copa_do_nordeste", "Copa do Nordeste", "soccer/bra.copa_do_nordeste"),
    LiveTvSportsLeague("conmebol.libertadores", "Libertadores", "soccer/conmebol.libertadores", fetchWindowDays = 11),
    LiveTvSportsLeague("conmebol.sudamericana", "Sul-Americana", "soccer/conmebol.sudamericana"),
    LiveTvSportsLeague("arg.1", "Liga Argentina", "soccer/arg.1"),
    LiveTvSportsLeague("mex.1", "Liga MX", "soccer/mex.1"),
    LiveTvSportsLeague("usa.1", "MLS", "soccer/usa.1"),
    LiveTvSportsLeague("chi.1", "Campeonato Chileno", "soccer/chi.1"),
    LiveTvSportsLeague("col.1", "Campeonato Colombiano", "soccer/col.1"),
    LiveTvSportsLeague("uru.1", "Campeonato Uruguaio", "soccer/uru.1"),
    LiveTvSportsLeague("par.1", "Campeonato Paraguaio", "soccer/par.1"),
    LiveTvSportsLeague("per.1", "Liga Peruana", "soccer/per.1"),
    LiveTvSportsLeague("ecu.1", "Liga Equatoriana", "soccer/ecu.1"),
    LiveTvSportsLeague("eng.1", "Premier League", "soccer/eng.1", fetchWindowDays = 11),
    LiveTvSportsLeague("esp.1", "LaLiga", "soccer/esp.1", fetchWindowDays = 11),
    LiveTvSportsLeague("ita.1", "Serie A", "soccer/ita.1", fetchWindowDays = 11),
    LiveTvSportsLeague("ger.1", "Bundesliga", "soccer/ger.1", fetchWindowDays = 11),
    LiveTvSportsLeague("fra.1", "Ligue 1", "soccer/fra.1", fetchWindowDays = 11),
    LiveTvSportsLeague("por.1", "Primeira Liga", "soccer/por.1", fetchWindowDays = 11),
    LiveTvSportsLeague("ned.1", "Eredivisie", "soccer/ned.1"),
    LiveTvSportsLeague("tur.1", "Campeonato Turco", "soccer/tur.1"),
    LiveTvSportsLeague("sco.1", "Campeonato Escocês", "soccer/sco.1"),
    LiveTvSportsLeague("bel.1", "Campeonato Belga", "soccer/bel.1"),
    LiveTvSportsLeague("aut.1", "Bundesliga Austríaca", "soccer/aut.1"),
    LiveTvSportsLeague("uefa.champions", "Champions League", "soccer/uefa.champions", fetchWindowDays = 11),
    LiveTvSportsLeague("uefa.europa", "Europa League", "soccer/uefa.europa"),
    LiveTvSportsLeague("uefa.europa.conf", "Conference League", "soccer/uefa.europa.conf"),
    LiveTvSportsLeague("eng.2", "Championship", "soccer/eng.2"),
    LiveTvSportsLeague("esp.2", "LaLiga 2", "soccer/esp.2"),
    LiveTvSportsLeague("ita.2", "Serie B Italiana", "soccer/ita.2"),
    LiveTvSportsLeague("ger.2", "2. Bundesliga", "soccer/ger.2"),
    LiveTvSportsLeague("fra.2", "Ligue 2", "soccer/fra.2"),
    LiveTvSportsLeague("eng.fa", "Copa da Inglaterra", "soccer/eng.fa"),
    LiveTvSportsLeague("eng.league_cup", "Copa da Liga Inglesa", "soccer/eng.league_cup"),
    LiveTvSportsLeague("esp.copa_del_rey", "Copa do Rei", "soccer/esp.copa_del_rey"),
    LiveTvSportsLeague("ita.coppa_italia", "Copa da Itália", "soccer/ita.coppa_italia"),
    LiveTvSportsLeague("ger.dfb_pokal", "Copa da Alemanha", "soccer/ger.dfb_pokal"),
    LiveTvSportsLeague("fra.coupe_de_france", "Copa da França", "soccer/fra.coupe_de_france"),
    LiveTvSportsLeague("fifa.world", "Copa do Mundo", "soccer/fifa.world"),
    LiveTvSportsLeague("fifa.wwc", "Copa do Mundo Feminina", "soccer/fifa.wwc"),
    LiveTvSportsLeague("conmebol.america", "Copa América", "soccer/conmebol.america"),
    LiveTvSportsLeague("uefa.euro", "Eurocopa", "soccer/uefa.euro"),
    LiveTvSportsLeague("uefa.nations", "Liga das Nações", "soccer/uefa.nations"),
    LiveTvSportsLeague("idn.1", "Liga 1 Indonesia", "soccer/idn.1"),
    LiveTvSportsLeague("nba", "NBA", "basketball/nba", fetchWindowDays = 11),
    LiveTvSportsLeague("wnba", "WNBA", "basketball/wnba"),
    LiveTvSportsLeague("nba-development", "NBA G League", "basketball/nba-development"),
    LiveTvSportsLeague("mens-college-basketball", "NCAA Basquete Masculino", "basketball/mens-college-basketball"),
    LiveTvSportsLeague("womens-college-basketball", "NCAA Basquete Feminino", "basketball/womens-college-basketball"),
    LiveTvSportsLeague("euroleague", "EuroLeague", "basketball/euroleague"),
    LiveTvSportsLeague("nfl", "NFL", "football/nfl", fetchWindowDays = 11),
    LiveTvSportsLeague("college-football", "NCAA Futebol Americano", "football/college-football"),
    LiveTvSportsLeague("nhl", "NHL", "hockey/nhl", fetchWindowDays = 11),
    LiveTvSportsLeague("mens-college-hockey", "NCAA Hóquei Masculino", "hockey/mens-college-hockey"),
    LiveTvSportsLeague("mlb", "MLB", "baseball/mlb", fetchWindowDays = 11),
    LiveTvSportsLeague("college-baseball", "NCAA Beisebol", "baseball/college-baseball"),
    LiveTvSportsLeague("ufc", "UFC", "mma/ufc", fetchWindowDays = 11),
    LiveTvSportsLeague("atp", "Tênis ATP", "tennis/atp"),
    LiveTvSportsLeague("wta", "Tênis WTA", "tennis/wta"),
    LiveTvSportsLeague("pga", "Golfe PGA", "golf/pga"),
    LiveTvSportsLeague("lpga", "Golfe LPGA", "golf/lpga"),
    LiveTvSportsLeague("f1", "Fórmula 1", "racing/f1"),
    LiveTvSportsLeague("cricket-ipl", "Críquete IPL", "cricket/8048"),
    LiveTvSportsLeague("cricket-world-cup", "Críquete Copa do Mundo", "cricket/8039"),
)

enum class LiveTvSportsState { Upcoming, Live, Finished }

data class LiveTvSportsCompetitor(
    /** Id ESPN do time/lutador (chave do seguir time); vazio se a fonte nao der. */
    val id: String = "",
    val name: String,
    val shortName: String,
    val logoUrl: String?,
    val score: String?,
    val isHome: Boolean,
    val isWinner: Boolean,
)

data class LiveTvSportsEvent(
    val id: String,
    val league: LiveTvSportsLeague,
    val name: String,
    val startMillis: Long,
    val state: LiveTvSportsState,
    val statusDetail: String,
    val competitors: List<LiveTvSportsCompetitor>,
    val broadcasts: List<String>,
)

data class LiveTvSportsUiState(
    val isLoading: Boolean = false,
    val hasLoaded: Boolean = false,
    val errorMessage: String? = null,
    val events: List<LiveTvSportsEvent> = emptyList(),
    val updatedAtMillis: Long = 0L,
    /** ESPN limitou os pedidos: sem fetch novo ate este instante. */
    val rateLimitedUntilMillis: Long = 0L,
    /** Eventos vieram do snapshot em disco, ainda sem confirmar na ESPN. */
    val isStaleCache: Boolean = false,
)

// ---------------------------------------------------------------------------------------------
// Repository
// ---------------------------------------------------------------------------------------------

object LiveTvSportsRepository {
    private val log = Logger.withTag("LiveTvSports")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    // Sem User-Agent de navegador: com UA Chrome a ESPN passou a
    // recusar os pedidos de placar (Enhanced 7a8bc39). So o Accept.
    private val espnHeaders = mapOf("Accept" to "application/json")
    private val _uiState = MutableStateFlow(LiveTvSportsUiState())
    val uiState: StateFlow<LiveTvSportsUiState> = _uiState.asStateFlow()
    private var job: Job? = null
    private var followJob: Job? = null
    // Portoes do refresh parcial (Home): ultima tentativa por liga,
    // ultimo fetch largo completo e ultima falha do largo. Em memoria
    // de proposito -- reiniciar o app refaz o largo uma vez.
    private val leagueAttemptAtMillis = mutableMapOf<String, Long>()
    private val leagueWideFetchedAtMillis = mutableMapOf<String, Long>()
    private val leagueWideFailedAtMillis = mutableMapOf<String, Long>()
    private var cacheRestored = false
    @Volatile
    private var rateLimitedUntilMillis = 0L

    /** Pausa ESPN compartilhada (placar + folha de detalhes). */
    internal fun rateLimitedUntilMillis(): Long = rateLimitedUntilMillis

    internal fun noteRateLimited() {
        rateLimitedUntilMillis =
            Clock.System.now().toEpochMilliseconds() + SPORTS_RATE_LIMIT_PAUSE_MILLIS
    }

    // Snapshot em disco (lote 1 Enhanced): abrir Esportes mostra o
    // ultimo placar conhecido na hora e atualiza atras, em vez de
    // tela vazia/carregando a cada abertura do app.
    private fun restoreCacheIfNeeded() {
        if (cacheRestored) return
        cacheRestored = true
        val snapshot = runCatching {
            AppFileCache.read(SPORTS_CACHE_PATH)?.takeIf(String::isNotBlank)
                ?.let(::decodeLiveTvSportsSnapshot)
        }.getOrNull() ?: return
        rateLimitedUntilMillis = snapshot.rateLimitedUntilMillis
        val nowMillis = Clock.System.now().toEpochMilliseconds()
        val events = snapshot.events.filter { event ->
            when (event.state) {
                LiveTvSportsState.Live -> nowMillis - event.startMillis <= 12 * HOUR_MILLIS
                LiveTvSportsState.Upcoming -> event.startMillis - nowMillis <= 7 * 24 * HOUR_MILLIS
                LiveTvSportsState.Finished -> nowMillis - event.startMillis <= 4 * 24 * HOUR_MILLIS
            }
        }
        if (events.isEmpty() && rateLimitedUntilMillis <= nowMillis) return
        LiveTvSportsTeamsRepository.backfillLeagueIds(events)
        _uiState.value = LiveTvSportsUiState(
            isLoading = false,
            hasLoaded = events.isNotEmpty(),
            events = events,
            updatedAtMillis = snapshot.updatedAtMillis,
            rateLimitedUntilMillis = rateLimitedUntilMillis,
            isStaleCache = events.isNotEmpty(),
        )
    }

    private fun persistSnapshot(events: List<LiveTvSportsEvent>, updatedAtMillis: Long) {
        runCatching {
            AppFileCache.write(
                SPORTS_CACHE_PATH,
                encodeLiveTvSportsSnapshot(
                    LiveTvSportsSnapshot(
                        events = events,
                        updatedAtMillis = updatedAtMillis,
                        rateLimitedUntilMillis = rateLimitedUntilMillis,
                    ),
                ),
            )
        }
    }

    /** Refreshes when stale: every minute while something is live, otherwise every five minutes. */
    fun refreshIfStale() {
        restoreCacheIfNeeded()
        val state = _uiState.value
        if (state.isLoading) return
        val now = Clock.System.now().toEpochMilliseconds()
        if (now < rateLimitedUntilMillis) return
        val maxAge = if (state.events.any { it.state == LiveTvSportsState.Live }) 60_000L else 5 * 60_000L
        if (state.hasLoaded && now - state.updatedAtMillis < maxAge) return
        refresh()
    }

    fun refresh() {
        restoreCacheIfNeeded()
        // Pausa nomeada em rate limit: nem o retry manual fura, senao
        // cada toque vira outra rajada de pedidos na ESPN.
        if (Clock.System.now().toEpochMilliseconds() < rateLimitedUntilMillis) return
        // Single-flight: o refresh completo cancela o parcial da Home
        // (e o parcial nunca comeca com um completo em voo).
        job?.cancel()
        followJob?.cancel()
        _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null)
        job = scope.launch {
          try {
            val now = Clock.System.now()
            val range = espnDates(now.toEpochMilliseconds())
            // Teto de ligas em paralelo: 16 ligas x 9 dias sao 144
            // pedidos; sem teto, abrir a aba disparava tudo de uma vez
            // e derrubava o app no aparelho (memoria/rede).
            val leagueGate = Semaphore(4)
            val results = withContext(Dispatchers.Default) {
                liveTvSportsLeagues.map { league ->
                    async {
                      leagueGate.withPermit {
                        try {
                            if (Clock.System.now().toEpochMilliseconds() < rateLimitedUntilMillis) {
                                error("ESPN rate limited")
                            }
                            Result.success(fetchLeague(league, range))
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Throwable) {
                            log.w { "ESPN ${league.id} failed: ${error.message}" }
                            InAppLogger.warn(SPORTS_LOG_TAG, "ESPN ${league.id} failed: ${error.message ?: error::class.simpleName}")
                            Result.failure(error)
                        }
                      }
                    }
                }.awaitAll()
            }
            val nowMillis = now.toEpochMilliseconds()
            val events = results
                .flatMap { it.getOrNull()?.events.orEmpty() }
                .filter { event ->
                    when (event.state) {
                        LiveTvSportsState.Live -> true
                        LiveTvSportsState.Upcoming -> event.startMillis - nowMillis <= 7 * 24 * HOUR_MILLIS
                        LiveTvSportsState.Finished -> nowMillis - event.startMillis <= 4 * 24 * HOUR_MILLIS
                    }
                }
                .distinctBy { "${it.league.id}:${it.id}" }
                .sortedWith(liveTvSportsEventOrder)
                .take(1600)
            val allFailed = results.isNotEmpty() && results.all { it.isFailure }
            val failures = results.mapIndexedNotNull { index, result ->
                result.exceptionOrNull()?.let { "${liveTvSportsLeagues[index].label}: ${it.message ?: it::class.simpleName}" }
            }
            val rawCount = results.sumOf { it.getOrNull()?.events?.size ?: 0 }
            // Portoes do parcial: tentativa registrada p/ toda liga; a
            // principal que completou a janela cheia conta como largo.
            val finishedAtMillis = Clock.System.now().toEpochMilliseconds()
            results.forEachIndexed { index, result ->
                val league = liveTvSportsLeagues[index]
                leagueAttemptAtMillis[league.id] = finishedAtMillis
                val fetch = result.getOrNull()
                if (fetch != null && fetch.complete && league.fetchWindowDays >= 11) {
                    leagueWideFetchedAtMillis[league.id] = finishedAtMillis
                    leagueWideFailedAtMillis.remove(league.id)
                }
            }
            InAppLogger.info(
                SPORTS_LOG_TAG,
                "ESPN refresh: ${events.size} shown, $rawCount parsed, ${failures.size} leagues failed, range=${range.range}",
            )
            val rateLimited = nowMillis < rateLimitedUntilMillis
            val previous = _uiState.value
            val shownEvents = when {
                events.isNotEmpty() -> events
                previous.events.isNotEmpty() -> previous.events
                else -> events
            }
            val emptyReason = when {
                shownEvents.isNotEmpty() -> null
                failures.isNotEmpty() -> failures.take(3).joinToString("\n")
                else -> null
            }
            val fresh = events.isNotEmpty() && !rateLimited
            if (fresh || rateLimited) {
                persistSnapshot(shownEvents, if (fresh) nowMillis else previous.updatedAtMillis)
            }
            _uiState.value = LiveTvSportsUiState(
                isLoading = false,
                hasLoaded = true,
                errorMessage = when {
                    rateLimited -> getString(Res.string.live_tv_sports_rate_limited)
                    else -> emptyReason
                        ?: if (allFailed) results.first().exceptionOrNull()?.message ?: "Network error" else null
                },
                events = shownEvents,
                updatedAtMillis = if (fresh) nowMillis else previous.updatedAtMillis,
                rateLimitedUntilMillis = rateLimitedUntilMillis,
                isStaleCache = shownEvents.isNotEmpty() && !fresh,
            )
            LiveTvSportsTeamsRepository.backfillLeagueIds(shownEvents)
          } catch (error: CancellationException) {
            throw error
          } catch (error: Throwable) {
            // Erro vira estado de erro na tela, nunca crash.
            log.w { "ESPN refresh failed: ${error.message}" }
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                hasLoaded = true,
                errorMessage = error.message ?: "Network error",
            )
          }
        }
    }


    /**
     * Refresh parcial da fileira My teams da Home: so as ligas dos
     * times seguidos (mais a liga de jogo seguido perto, ex.: copa),
     * nunca o catalogo inteiro. Liga seguida busca a janela cheia
     * (-3..+7) na primeira vez e depois a cada ~6h; entre isso, so
     * hoje+-1, com portao de 60s se ha jogo ao vivo na liga e 5min
     * senao. O merge troca so a faixa buscada de cada liga e nao
     * avanca o updatedAt global -- abrir Esportes continua fazendo o
     * refresh completo pelo refreshIfStale. Respeita a pausa do 429
     * e e single-flight com o refresh completo.
     */
    internal fun refreshFollowed(teams: List<LiveTvFollowedTeam>) {
        if (teams.isEmpty()) return
        restoreCacheIfNeeded()
        val nowMillis = Clock.System.now().toEpochMilliseconds()
        if (nowMillis < rateLimitedUntilMillis) return
        if (job?.isActive == true || followJob?.isActive == true) return
        followJob = scope.launch {
            try {
                val currentEvents = _uiState.value.events
                val followedLeagueIds = teams.mapNotNull { it.leagueId }.toSet()
                val leagueIds = liveTvSportsFollowedLeagueIds(teams, currentEvents, nowMillis)
                val leagues = liveTvSportsLeagues.filter { it.id in leagueIds }
                if (leagues.isEmpty()) return@launch
                val liveLeagueIds = currentEvents
                    .filter { event ->
                        event.state == LiveTvSportsState.Live ||
                            (event.state == LiveTvSportsState.Upcoming &&
                                event.startMillis <= nowMillis &&
                                event.startMillis >= nowMillis - 3 * HOUR_MILLIS)
                    }
                    .mapTo(mutableSetOf()) { it.league.id }
                val plan = liveTvSportsFollowedFetchPlan(
                    leagueIds = leagues.mapTo(mutableSetOf()) { it.id },
                    followedLeagueIds = followedLeagueIds,
                    attemptAtMillis = leagueAttemptAtMillis,
                    wideFetchedAtMillis = leagueWideFetchedAtMillis,
                    wideFailedAtMillis = leagueWideFailedAtMillis,
                    liveLeagueIds = liveLeagueIds,
                    nowMillis = nowMillis,
                )
                if (plan.wideLeagueIds.isEmpty() && plan.narrowLeagueIds.isEmpty()) return@launch
                val dates = espnDates(nowMillis)
                val leagueGate = Semaphore(4)
                val selected = leagues.filter {
                    it.id in plan.wideLeagueIds || it.id in plan.narrowLeagueIds
                }
                val results = withContext(Dispatchers.Default) {
                    selected.map { league ->
                        async {
                            leagueGate.withPermit {
                                val isWide = league.id in plan.wideLeagueIds
                                val result = try {
                                    if (Clock.System.now().toEpochMilliseconds() < rateLimitedUntilMillis) {
                                        error("ESPN rate limited")
                                    }
                                    Result.success(
                                        fetchLeagueWindow(
                                            league = league,
                                            dates = dates,
                                            dayIndices = if (isWide) 0..10 else 2..4,
                                            allowBaseFallback = false,
                                        ),
                                    )
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (error: Throwable) {
                                    log.w { "ESPN followed ${league.id} failed: ${error.message}" }
                                    Result.failure(error)
                                }
                                Triple(league, isWide, result)
                            }
                        }
                    }.awaitAll()
                }
                val finishedAtMillis = Clock.System.now().toEpochMilliseconds()
                val previous = _uiState.value
                var merged = previous.events
                results.forEach { (league, isWide, result) ->
                    leagueAttemptAtMillis[league.id] = finishedAtMillis
                    val fetch = result.getOrNull()
                    if (fetch != null && fetch.complete) {
                        val band = if (isWide) {
                            liveTvSportsEasternBandMillis(nowMillis, firstOffset = -3, lastOffset = 7)
                        } else {
                            liveTvSportsEasternBandMillis(nowMillis, firstOffset = -1, lastOffset = 1)
                        }
                        merged = mergeLiveTvSportsBand(
                            current = merged,
                            fetched = fetch.events,
                            leagueIds = setOf(league.id),
                            bandStartMillis = band.first,
                            bandEndMillis = band.second,
                            nowMillis = finishedAtMillis,
                        )
                        if (isWide) {
                            leagueWideFetchedAtMillis[league.id] = finishedAtMillis
                            leagueWideFailedAtMillis.remove(league.id)
                        }
                    } else if (isWide) {
                        // Largo incompleto nao faz merge (apagaria jogo
                        // do dia que falhou); tenta de novo apos a
                        // espera curta, o estreito segue atualizando.
                        leagueWideFailedAtMillis[league.id] = finishedAtMillis
                    }
                }
                LiveTvSportsTeamsRepository.backfillLeagueIds(merged)
                if (merged != previous.events) {
                    persistSnapshot(merged, previous.updatedAtMillis)
                }
                _uiState.value = previous.copy(
                    events = merged,
                    hasLoaded = previous.hasLoaded || merged.isNotEmpty(),
                    rateLimitedUntilMillis = rateLimitedUntilMillis,
                    isStaleCache = previous.isStaleCache && merged.isNotEmpty(),
                )
                InAppLogger.info(
                    SPORTS_LOG_TAG,
                    "ESPN followed refresh: wide=${plan.wideLeagueIds.size} " +
                        "narrow=${plan.narrowLeagueIds.size} events=${merged.size}",
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                log.w { "ESPN followed refresh failed: ${error.message}" }
            }
        }
    }

    private data class LeagueFetch(
        val events: List<LiveTvSportsEvent>,
        /** Todos os dias pedidos responderam (merge da faixa e seguro). */
        val complete: Boolean,
    )

    private suspend fun fetchLeague(league: LiveTvSportsLeague, dates: LiveTvSportsDates): LeagueFetch =
        fetchLeagueWindow(
            league = league,
            dates = dates,
            dayIndices = leagueDayIndices(league),
            allowBaseFallback = true,
        )

    /**
     * Dias da liga na faixa -3..+7 (hoje = indice 3): principal a
     * janela cheia, secundaria hoje+-1. O calculo antigo por raio
     * (subList(3-5, 4+5)) lancava IndexOutOfBounds p/ liga principal
     * e ela falhava inteira no refresh completo.
     */
    private fun leagueDayIndices(league: LiveTvSportsLeague): IntRange =
        if (league.fetchWindowDays >= 11) {
            0..10
        } else {
            val radius = ((league.fetchWindowDays - 1) / 2).coerceIn(0, 3)
            (3 - radius)..(3 + radius)
        }

    private suspend fun fetchLeagueWindow(
        league: LiveTvSportsLeague,
        dates: LiveTvSportsDates,
        dayIndices: IntRange,
        allowBaseFallback: Boolean,
    ): LeagueFetch {
        val base = "https://site.api.espn.com/apis/site/v2/sports/${league.path}/scoreboard"
        var lastError: Throwable? = null
        suspend fun attempt(url: String): List<LiveTvSportsEvent>? = try {
            withTimeoutOrNull(20_000L) { fetchScoreboard(league, url) }
                ?: error("timeout")
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            lastError = error
            if ((error as? AddonHttpException)?.statusCode == 429) {
                // 429 = pausa nomeada: para a rajada inteira (todas as
                // ligas/dias) em vez de insistir e piorar o limite.
                rateLimitedUntilMillis =
                    Clock.System.now().toEpochMilliseconds() + SPORTS_RATE_LIMIT_PAUSE_MILLIS
                InAppLogger.warn(SPORTS_LOG_TAG, "ESPN rate limited (429), pausing updates")
            } else {
                InAppLogger.warn(SPORTS_LOG_TAG, "ESPN ${league.id} ${error.message ?: error::class.simpleName} for $url")
            }
            null
        }

        // Sem tentativa de range: dates=AAAAMMDD-AAAAMMDD devolve 400 no
        // soccer da ESPN (provado ao vivo em 2026-12-24, inclusive eng.1);
        // por dia e o caminho que responde, p/ todas as ligas.
        val perDay = mutableListOf<LiveTvSportsEvent>()
        var anyDaySucceeded = false
        var allDaysSucceeded = true
        for (index in dayIndices) {
            val day = dates.days[index]
            if (Clock.System.now().toEpochMilliseconds() < rateLimitedUntilMillis) {
                allDaysSucceeded = false
                break
            }
            val events = attempt("$base?dates=$day&limit=200")
            if (events == null) {
                allDaysSucceeded = false
            } else {
                anyDaySucceeded = true
                perDay += events
            }
        }
        if (perDay.isNotEmpty()) return LeagueFetch(perDay, complete = allDaysSucceeded)

        if (allowBaseFallback &&
            Clock.System.now().toEpochMilliseconds() >= rateLimitedUntilMillis
        ) {
            // Scoreboard de hoje sem dates: cobre so hoje, entao nao
            // conta como janela completa p/ merge de faixa.
            attempt(base)?.let { return LeagueFetch(it, complete = false) }
        }
        if (anyDaySucceeded) return LeagueFetch(emptyList(), complete = allDaysSucceeded)
        throw lastError ?: IllegalStateException("No scoreboard response")
    }

    private suspend fun fetchScoreboard(league: LiveTvSportsLeague, url: String): List<LiveTvSportsEvent> {
        val text = httpGetTextWithHeaders(url, espnHeaders)
        val root = json.parseToJsonElement(text) as? JsonObject ?: return emptyList()
        val raw = root.arr("events")
        var firstFailure: String? = null
        val parsed = raw.mapNotNull { element ->
            val event = element as? JsonObject ?: return@mapNotNull null
            runCatching { parseEvent(event, league) }
                .onFailure { if (firstFailure == null) firstFailure = it.message ?: it::class.simpleName }
                .getOrNull()
        }
        if (raw.isNotEmpty() && parsed.isEmpty()) {
            val reason = firstFailure?.let { failure -> " ($failure)" }.orEmpty()
            error("0 of " + raw.size + " events readable" + reason)
        }
        return parsed
    }

    private fun parseEvent(event: JsonObject, league: LiveTvSportsLeague): LiveTvSportsEvent? {
        val id = event.str("id") ?: return null
        val rawDate = event.str("date")
        val startMillis = rawDate?.let(::parseEspnDate) ?: error("unreadable date: " + rawDate)
        val statusType = (event.obj("status") ?: event.arr("competitions").firstObj()?.obj("status"))?.obj("type")
        val state = when (statusType?.str("state")) {
            "in" -> LiveTvSportsState.Live
            "post" -> LiveTvSportsState.Finished
            else -> LiveTvSportsState.Upcoming
        }
        val competitions = event.arr("competitions").mapNotNull { it as? JsonObject }
        val competition = if (league.id == "ufc") competitions.lastOrNull() else competitions.firstOrNull()
        val competitors = competition?.arr("competitors").orEmpty().mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val team = item.obj("team")
            val athlete = item.obj("athlete")
            val name = team?.str("displayName") ?: athlete?.str("displayName") ?: return@mapNotNull null
            LiveTvSportsCompetitor(
                id = team?.str("id") ?: athlete?.str("id") ?: "",
                name = name,
                shortName = team?.str("shortDisplayName") ?: athlete?.str("shortName") ?: name,
                logoUrl = team?.str("logo") ?: athlete?.obj("flag")?.str("href"),
                score = item.str("score"),
                isHome = item.str("homeAway") == "home",
                isWinner = (item["winner"] as? JsonPrimitive)?.contentOrNull == "true",
            )
        }.sortedBy { if (it.isHome) 1 else 0 }
        val broadcasts = buildList {
            competitions.forEach { comp ->
                comp.arr("broadcasts").forEach { broadcast ->
                    (broadcast as? JsonObject)?.arr("names")?.forEach { name ->
                        (name as? JsonPrimitive)?.contentOrNull?.let(::add)
                    }
                }
                comp.arr("geoBroadcasts").forEach { broadcast ->
                    (broadcast as? JsonObject)?.obj("media")?.str("shortName")?.let(::add)
                }
            }
        }.map(String::trim).filter(String::isNotBlank).distinctBy(String::lowercase)
        return LiveTvSportsEvent(
            id = id,
            league = league,
            name = event.str("name") ?: event.str("shortName") ?: competitors.joinToString(" vs ") { it.name },
            startMillis = startMillis,
            state = state,
            statusDetail = statusType?.str("shortDetail") ?: statusType?.str("detail").orEmpty(),
            competitors = competitors,
            broadcasts = broadcasts,
        )
    }
}


// ---------------------------------------------------------------------------------------------
// Refresh parcial da Home (puro, testavel)
// ---------------------------------------------------------------------------------------------

private const val FOLLOWED_WIDE_INTERVAL_MILLIS = 6L * 60L * 60L * 1000L
private const val FOLLOWED_WIDE_RETRY_MILLIS = 15L * 60L * 1000L
private const val FOLLOWED_LIVE_GATE_MILLIS = 60_000L
private const val FOLLOWED_NARROW_GATE_MILLIS = 5L * 60L * 1000L

/**
 * Ligas do refresh parcial: a liga guardada de cada time seguido,
 * mais a liga de jogo seguido perto (hoje+-1) -- o time pode jogar a
 * copa no meio da semana e e esse jogo que a fileira mostra.
 */
internal fun liveTvSportsFollowedLeagueIds(
    teams: List<LiveTvFollowedTeam>,
    events: List<LiveTvSportsEvent>,
    nowMillis: Long,
): Set<String> {
    val followedKeys = teams.mapTo(mutableSetOf()) { it.key }
    val fromEvents = events
        .filter { event ->
            event.startMillis in (nowMillis - 24 * HOUR_MILLIS)..(nowMillis + 24 * HOUR_MILLIS) &&
                event.hasFollowedTeam(followedKeys)
        }
        .map { it.league.id }
    return teams.mapNotNullTo(mutableSetOf()) { it.leagueId } + fromEvents
}

internal data class LiveTvSportsFollowedFetchPlan(
    val wideLeagueIds: Set<String>,
    val narrowLeagueIds: Set<String>,
)

/**
 * Quem busca o que agora. Largo (janela cheia) so p/ liga de time
 * seguido, na primeira vez ou apos ~6h, com espera curta apos falha;
 * o primeiro largo nao espera o portao do estreito. Estreito
 * (hoje+-1) p/ o resto, portao de 60s com jogo ao vivo na liga e
 * 5min senao, contados da ultima tentativa.
 */
internal fun liveTvSportsFollowedFetchPlan(
    leagueIds: Set<String>,
    followedLeagueIds: Set<String>,
    attemptAtMillis: Map<String, Long>,
    wideFetchedAtMillis: Map<String, Long>,
    wideFailedAtMillis: Map<String, Long>,
    liveLeagueIds: Set<String>,
    nowMillis: Long,
): LiveTvSportsFollowedFetchPlan {
    val wide = mutableSetOf<String>()
    val narrow = mutableSetOf<String>()
    leagueIds.forEach { leagueId ->
        val gate = if (leagueId in liveLeagueIds) {
            FOLLOWED_LIVE_GATE_MILLIS
        } else {
            FOLLOWED_NARROW_GATE_MILLIS
        }
        val attemptAt = attemptAtMillis[leagueId]
        val gatePassed = attemptAt == null || nowMillis - attemptAt >= gate
        val wideFetchedAt = wideFetchedAtMillis[leagueId]
        val wideFailedAt = wideFailedAtMillis[leagueId]
        val wideDue = leagueId in followedLeagueIds &&
            (wideFetchedAt == null || nowMillis - wideFetchedAt >= FOLLOWED_WIDE_INTERVAL_MILLIS) &&
            (wideFailedAt == null || nowMillis - wideFailedAt >= FOLLOWED_WIDE_RETRY_MILLIS) &&
            (wideFetchedAt == null || gatePassed)
        when {
            wideDue -> wide += leagueId
            gatePassed -> narrow += leagueId
        }
    }
    return LiveTvSportsFollowedFetchPlan(wideLeagueIds = wide, narrowLeagueIds = narrow)
}

/** Faixa [inicio, fim) dos dias ESPN (fuso leste fixo UTC-5, igual espnDates). */
internal fun liveTvSportsEasternBandMillis(
    nowMillis: Long,
    firstOffset: Int,
    lastOffset: Int,
): Pair<Long, Long> {
    val dayMillis = 24 * HOUR_MILLIS
    val easternOffsetMillis = -5 * HOUR_MILLIS
    val shifted = nowMillis + easternOffsetMillis
    val dayStartShifted = shifted - ((shifted % dayMillis) + dayMillis) % dayMillis
    val todayStart = dayStartShifted - easternOffsetMillis
    return (todayStart + firstOffset * dayMillis) to (todayStart + (lastOffset + 1) * dayMillis)
}

/**
 * Merge de faixa: troca so os jogos das ligas buscadas dentro da
 * faixa; jogo fora da faixa e de outra liga fica como estava. O
 * buscado vence duplicata e vale o mesmo filtro de validade do
 * refresh completo.
 */
internal fun mergeLiveTvSportsBand(
    current: List<LiveTvSportsEvent>,
    fetched: List<LiveTvSportsEvent>,
    leagueIds: Set<String>,
    bandStartMillis: Long,
    bandEndMillis: Long,
    nowMillis: Long,
): List<LiveTvSportsEvent> {
    val kept = current.filterNot { event ->
        event.league.id in leagueIds &&
            event.startMillis >= bandStartMillis &&
            event.startMillis < bandEndMillis
    }
    val fresh = fetched.filter { event ->
        when (event.state) {
            LiveTvSportsState.Live -> true
            LiveTvSportsState.Upcoming -> event.startMillis - nowMillis <= 7 * 24 * HOUR_MILLIS
            LiveTvSportsState.Finished -> nowMillis - event.startMillis <= 4 * 24 * HOUR_MILLIS
        }
    }
    return (fresh + kept)
        .distinctBy { "${it.league.id}:${it.id}" }
        .sortedWith(liveTvSportsEventOrder)
        .take(1600)
}

private const val SPORTS_CACHE_PATH = "live_tv/sports_snapshot.json"
private const val SPORTS_RATE_LIMIT_PAUSE_MILLIS = 15L * 60L * 1000L

internal data class LiveTvSportsSnapshot(
    val events: List<LiveTvSportsEvent>,
    val updatedAtMillis: Long,
    val rateLimitedUntilMillis: Long,
)

internal fun encodeLiveTvSportsSnapshot(snapshot: LiveTvSportsSnapshot): String =
    JsonObject(
        mapOf(
            "updatedAtMillis" to JsonPrimitive(snapshot.updatedAtMillis),
            "rateLimitedUntilMillis" to JsonPrimitive(snapshot.rateLimitedUntilMillis),
            "events" to JsonArray(snapshot.events.map { event ->
                JsonObject(
                    mapOf(
                        "id" to JsonPrimitive(event.id),
                        "leagueId" to JsonPrimitive(event.league.id),
                        "name" to JsonPrimitive(event.name),
                        "startMillis" to JsonPrimitive(event.startMillis),
                        "state" to JsonPrimitive(event.state.name),
                        "statusDetail" to JsonPrimitive(event.statusDetail),
                        "broadcasts" to JsonArray(event.broadcasts.map { JsonPrimitive(it) }),
                        "competitors" to JsonArray(event.competitors.map { competitor ->
                            JsonObject(
                                buildMap {
                                    put("id", JsonPrimitive(competitor.id))
                                    put("name", JsonPrimitive(competitor.name))
                                    put("shortName", JsonPrimitive(competitor.shortName))
                                    competitor.logoUrl?.let { put("logoUrl", JsonPrimitive(it)) }
                                    competitor.score?.let { put("score", JsonPrimitive(it)) }
                                    put("isHome", JsonPrimitive(competitor.isHome))
                                    put("isWinner", JsonPrimitive(competitor.isWinner))
                                },
                            )
                        }),
                    ),
                )
            }),
        ),
    ).toString()

internal fun decodeLiveTvSportsSnapshot(payload: String): LiveTvSportsSnapshot? {
    val root = runCatching { Json.parseToJsonElement(payload) as? JsonObject }.getOrNull() ?: return null
    val leaguesById = liveTvSportsLeagues.associateBy { it.id }
    val events = root.arr("events").mapNotNull { element ->
        val item = element as? JsonObject ?: return@mapNotNull null
        val league = item.str("leagueId")?.let(leaguesById::get) ?: return@mapNotNull null
        LiveTvSportsEvent(
            id = item.str("id") ?: return@mapNotNull null,
            league = league,
            name = item.str("name").orEmpty(),
            startMillis = (item["startMillis"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null,
            state = runCatching {
                LiveTvSportsState.valueOf(item.str("state").orEmpty())
            }.getOrDefault(LiveTvSportsState.Upcoming),
            statusDetail = item.str("statusDetail").orEmpty(),
            competitors = item.arr("competitors").mapNotNull { competitorElement ->
                val competitor = competitorElement as? JsonObject ?: return@mapNotNull null
                LiveTvSportsCompetitor(
                    id = competitor.str("id").orEmpty(),
                    name = competitor.str("name") ?: return@mapNotNull null,
                    shortName = competitor.str("shortName") ?: competitor.str("name").orEmpty(),
                    logoUrl = competitor.str("logoUrl"),
                    score = competitor.str("score"),
                    isHome = (competitor["isHome"] as? JsonPrimitive)?.booleanOrNull == true,
                    isWinner = (competitor["isWinner"] as? JsonPrimitive)?.booleanOrNull == true,
                )
            },
            broadcasts = item.arr("broadcasts").mapNotNull {
                (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
            },
        )
    }
    return LiveTvSportsSnapshot(
        events = events,
        updatedAtMillis = (root["updatedAtMillis"] as? JsonPrimitive)?.longOrNull ?: 0L,
        rateLimitedUntilMillis = (root["rateLimitedUntilMillis"] as? JsonPrimitive)?.longOrNull ?: 0L,
    )
}

private const val HOUR_MILLIS = 60L * 60L * 1000L
private const val SPORTS_LOG_TAG = "LiveTvSports"

private val liveTvSportsEventOrder = Comparator<LiveTvSportsEvent> { a, b ->
    val rank = { event: LiveTvSportsEvent ->
        when (event.state) {
            LiveTvSportsState.Live -> 0
            LiveTvSportsState.Upcoming -> 1
            LiveTvSportsState.Finished -> 2
        }
    }
    val byRank = rank(a).compareTo(rank(b))
    when {
        byRank != 0 -> byRank
        a.state == LiveTvSportsState.Finished -> b.startMillis.compareTo(a.startMillis)
        else -> a.startMillis.compareTo(b.startMillis)
    }
}

internal class LiveTvSportsDates(val range: String, val days: List<String>)

/**
 * ESPN scoreboards are keyed by US Eastern calendar days. Covers three days back through a week ahead
 * (hoje/amanhã/semana), in Eastern time (fixed UTC-5; the one-hour DST error only shifts the
 * window edges). One request per day per league, leagues in parallel.
 */
private fun espnDates(nowMillis: Long): LiveTvSportsDates {
    val easternOffsetMillis = -5 * HOUR_MILLIS
    fun ymd(millis: Long): String {
        val date = Instant.fromEpochMilliseconds(millis + easternOffsetMillis).toLocalDateTime(TimeZone.UTC).date
        return "${date.year}${date.monthNumber.toString().padStart(2, '0')}${date.dayOfMonth.toString().padStart(2, '0')}"
    }
    val days = (-3..7).map { offset -> ymd(nowMillis + offset * 24 * HOUR_MILLIS) }
    return LiveTvSportsDates(range = "${days.first()}-${days.last()}", days = days)
}

private val espnDateRegex = Regex("""(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})(?::(\d{2}))?""")

private fun parseEspnDate(value: String): Long? {
    val match = espnDateRegex.find(value) ?: return null
    val g = match.groupValues
    val year = g[1].toInt()
    val month = g[2].toInt()
    val day = g[3].toInt()
    val hour = g[4].toInt()
    val minute = g[5].toInt()
    val second = g.getOrNull(6)?.toIntOrNull() ?: 0
    val y = if (month <= 2) year - 1 else year
    val era = (if (y >= 0) y else y - 399) / 400
    val yoe = y - era * 400
    val mp = if (month > 2) month - 3 else month + 9
    val doy = (153 * mp + 2) / 5 + day - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    val days = era * 146097L + doe - 719468L
    return ((days * 24 + hour) * 60 + minute) * 60_000L + second * 1000L
}

private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
private fun JsonObject.obj(key: String) = this[key] as? JsonObject
private fun JsonObject.arr(key: String): List<JsonElement> = (this[key] as? JsonArray)?.toList().orEmpty()
private fun List<JsonElement>.firstObj() = firstOrNull() as? JsonObject

// ---------------------------------------------------------------------------------------------
// Channel matching
// ---------------------------------------------------------------------------------------------

private val channelNoiseTokens = setOf(
    "hd", "fhd", "uhd", "sd", "4k", "8k", "hevc", "h265", "h264", "1080p", "720p", "50fps", "60fps",
    "raw", "vip", "backup", "live", "tv",
)

private val sportsNameSeparator = Regex("[^\\p{L}\\p{N}]+")

internal fun normalizeSportsName(value: String): String =
    foldSportsAccents(value.lowercase())
        .replace(sportsNameSeparator, " ")
        .split(' ')
        .filter { it.isNotBlank() && it !in channelNoiseTokens }
        .joinToString(" ")

/** "São Paulo" da ESPN casa com "SAO PAULO" da lista (e vice-versa). */
private fun foldSportsAccents(value: String): String = buildString(value.length) {
    value.forEach { char ->
        append(
            when (char) {
                'á', 'à', 'â', 'ã', 'ä' -> 'a'
                'é', 'è', 'ê', 'ë' -> 'e'
                'í', 'ì', 'î', 'ï' -> 'i'
                'ó', 'ò', 'ô', 'õ', 'ö' -> 'o'
                'ú', 'ù', 'û', 'ü' -> 'u'
                'ç' -> 'c'
                'ñ' -> 'n'
                else -> char
            },
        )
    }
}

/** Canal casado com o jogo; [viaEpg] = achado pela grade, nao pela emissora. */
internal data class LiveTvSportsChannelMatch(
    val channel: LiveTvChannel,
    val viaEpg: Boolean = false,
)

/**
 * Indice de canais p/ o casamento jogo x canal: com ~63 mil canais na
 * lista, varrer tudo por jogo nao escala. Monta uma vez (fora da thread
 * principal) nome normalizado -> canais e palavra -> canais; a consulta
 * so olha candidatos que compartilham palavra com time/emissora.
 */
internal class LiveTvSportsChannelIndex(channels: List<LiveTvChannel>) {
    private val normalizedNames: Map<String, String> =
        channels.associate { it.id to normalizeSportsName(it.name) }
    private val byId: Map<String, LiveTvChannel> = channels.associateBy { it.id }
    private val byWord: Map<String, List<String>> = buildMap<String, MutableList<String>> {
        channels.forEach { channel ->
            normalizedNames[channel.id].orEmpty().split(' ').filter(String::isNotBlank)
                .distinct().forEach { word -> getOrPut(word) { mutableListOf() }.add(channel.id) }
        }
    }

    /**
     * Canais que provavelmente passam [event]: canal com o nome dos dois
     * times (canal de jogo que provedor cria) primeiro, depois canal cujo
     * nome casa com a emissora declarada pela fonte como sequencia de
     * palavras inteiras. Sem emissora declarada e sem canal de jogo,
     * devolve vazio -- a UI diz que nao identificou, nao inventa.
     */
    fun match(event: LiveTvSportsEvent, limit: Int = 8): List<LiveTvSportsChannelMatch> {
        val teamKeys = event.competitors
            .map { normalizeSportsName(it.shortName).ifBlank { normalizeSportsName(it.name) } }
            .filter { it.length >= 3 }
        val broadcastKeys = event.broadcasts.map(::normalizeSportsName).filter { it.length >= 3 }
        if (teamKeys.size < 2 && broadcastKeys.isEmpty()) return emptyList()
        // Candidatos so pela palavra mais rara de cada chave: quem casa
        // a chave inteira contem todas as palavras dela, entao a mais
        // rara basta -- e palavra comum ("sports", "fox") numa lista de
        // dezenas de milhares de canais nao vira varredura por jogo.
        val candidateIds = (teamKeys + broadcastKeys)
            .flatMap { key ->
                key.split(' ')
                    .map { word -> byWord[word].orEmpty() }
                    .minByOrNull { it.size }
                    .orEmpty()
            }
            .toSet()
        return candidateIds.asSequence()
            .mapNotNull { id ->
                val channel = byId[id] ?: return@mapNotNull null
                val normalized = normalizedNames[id].orEmpty()
                val padded = " $normalized "
                val score = when {
                    teamKeys.size >= 2 && teamKeys.all { padded.contains(" $it ") } -> 3
                    broadcastKeys.any { it == normalized } -> 2
                    broadcastKeys.any { padded.contains(" $it ") } -> 1
                    else -> 0
                }
                if (score > 0) channel to score else null
            }
            .sortedWith(compareByDescending<Pair<LiveTvChannel, Int>> { it.second }.thenBy { it.first.name.length })
            .take(limit)
            .map { LiveTvSportsChannelMatch(it.first) }
            .toList()
    }
}

/**
 * Apoio pela grade: programa do EPG no horario do jogo cujo titulo cita
 * os dois times. So entra quando o casamento por emissora/nome nao achou
 * nada, e a UI rotula como "pela grade" -- e pista, nao certeza.
 */
internal fun matchSportsEpgChannels(
    event: LiveTvSportsEvent,
    channelsById: Map<String, LiveTvChannel>,
    epgPrograms: Map<String, List<LiveTvEpgProgram>>,
    limit: Int = 4,
): List<LiveTvSportsChannelMatch> {
    val teamKeys = event.competitors
        .map { normalizeSportsName(it.shortName).ifBlank { normalizeSportsName(it.name) } }
        .filter { it.length >= 3 }
    if (teamKeys.size < 2) return emptyList()
    val windowStart = event.startMillis - 30L * 60L * 1000L
    val windowEnd = event.startMillis + 3L * 60L * 60L * 1000L
    return epgPrograms.asSequence()
        .mapNotNull { (channelId, programs) ->
            val channel = channelsById[channelId] ?: return@mapNotNull null
            val hit = programs.any { program ->
                program.endMillis > windowStart && program.startMillis < windowEnd &&
                    normalizeSportsName(program.title).let { title ->
                        teamKeys.all { key -> " $title ".contains(" $key ") || title.contains(key) }
                    }
            }
            if (hit) LiveTvSportsChannelMatch(channel, viaEpg = true) else null
        }
        .take(limit)
        .toList()
}

/**
 * Apoio pela grade p/ varios jogos numa passada so pelo EPG. A versao
 * por jogo varria a grade inteira (dezenas de milhares de canais) p/
 * cada jogo sem casamento -- com a janela de semana, isso derrubava o
 * app ao abrir a aba. Aqui cada titulo e normalizado uma vez e so
 * olha jogos que compartilham palavra com o titulo.
 */
internal fun matchSportsEpgChannelsBatch(
    events: List<LiveTvSportsEvent>,
    channelsById: Map<String, LiveTvChannel>,
    epgPrograms: Map<String, List<LiveTvEpgProgram>>,
    limit: Int = 4,
): Map<String, List<LiveTvSportsChannelMatch>> {
    data class Pending(
        val event: LiveTvSportsEvent,
        val teamKeys: List<String>,
        val windowStart: Long,
        val windowEnd: Long,
    )
    val pending = events.mapNotNull { event ->
        val teamKeys = event.competitors
            .map { normalizeSportsName(it.shortName).ifBlank { normalizeSportsName(it.name) } }
            .filter { it.length >= 3 }
        if (teamKeys.size < 2) {
            null
        } else {
            Pending(
                event = event,
                teamKeys = teamKeys,
                windowStart = event.startMillis - 30L * 60L * 1000L,
                windowEnd = event.startMillis + 3L * 60L * 60L * 1000L,
            )
        }
    }
    if (pending.isEmpty()) return emptyMap()
    val byWord = buildMap<String, MutableList<Pending>> {
        pending.forEach { item ->
            item.teamKeys.flatMap { it.split(' ') }.distinct()
                .forEach { word -> getOrPut(word) { mutableListOf() }.add(item) }
        }
    }
    val found = mutableMapOf<String, MutableList<LiveTvSportsChannelMatch>>()
    val seenChannels = mutableMapOf<String, MutableSet<String>>()
    for ((channelId, programs) in epgPrograms) {
        val channel = channelsById[channelId] ?: continue
        for (program in programs) {
            val title = normalizeSportsName(program.title)
            if (title.isBlank()) continue
            val candidates = title.split(' ').flatMap { byWord[it].orEmpty() }.distinct()
            for (item in candidates) {
                if (program.endMillis <= item.windowStart || program.startMillis >= item.windowEnd) continue
                val key = liveTvSportsEventKey(item.event)
                if ((found[key]?.size ?: 0) >= limit) continue
                if (channelId in seenChannels[key].orEmpty()) continue
                val padded = " $title "
                if (item.teamKeys.all { padded.contains(" $it ") || title.contains(it) }) {
                    found.getOrPut(key) { mutableListOf() }
                        .add(LiveTvSportsChannelMatch(channel, viaEpg = true))
                    seenChannels.getOrPut(key) { mutableSetOf() }.add(channelId)
                }
            }
        }
    }
    return found
}

// ---------------------------------------------------------------------------------------------
// UI
// ---------------------------------------------------------------------------------------------

internal const val LIVE_TV_SPORTS_FILTER_ALL = "all"
internal const val LIVE_TV_SPORTS_FILTER_LIVE = "live"
internal const val LIVE_TV_SPORTS_FILTER_MY_TEAMS = "my-teams"

internal fun LazyListScope.liveTvSportsList(
    events: List<LiveTvSportsEvent>,
    matchedChannels: Map<String, List<LiveTvSportsChannelMatch>>,
    matchedAddonEvents: Map<String, List<LiveTvSportsAddonEvent>>,
    nowMillis: Long,
    followedTeamKeys: Set<String> = emptySet(),
    reminderEventKeys: Set<String> = emptySet(),
    hideScores: Boolean = false,
    onEventClick: (LiveTvSportsEvent) -> Unit = {},
    onChannelClick: (LiveTvSportsEvent, LiveTvChannel) -> Unit,
    onAddonEventClick: (LiveTvSportsEvent, LiveTvSportsAddonEvent) -> Unit,
    onToggleFollowTeam: (LiveTvSportsCompetitor, String?) -> Unit = { _, _ -> },
    onToggleReminder: (LiveTvSportsEvent, LiveTvChannel?) -> Unit = { _, _ -> },
) {
    items(events, key = { "sports:${it.league.id}:${it.id}" }) { event ->
        LiveTvSportsEventCard(
            event = event,
            channels = matchedChannels["${event.league.id}:${event.id}"].orEmpty(),
            addonEvents = matchedAddonEvents["${event.league.id}:${event.id}"].orEmpty(),
            nowMillis = nowMillis,
            followedTeamKeys = followedTeamKeys,
            hasReminder = liveTvSportsEventKey(event) in reminderEventKeys,
            hideScores = hideScores,
            onEventClick = onEventClick,
            onChannelClick = onChannelClick,
            onAddonEventClick = onAddonEventClick,
            onToggleFollowTeam = onToggleFollowTeam,
            onToggleReminder = onToggleReminder,
        )
    }
}

internal fun liveTvSportsEventKey(event: LiveTvSportsEvent): String =
    "${event.league.id}:${event.id}"

@Composable
internal fun LiveTvSportsEventCard(
    event: LiveTvSportsEvent,
    channels: List<LiveTvSportsChannelMatch>,
    addonEvents: List<LiveTvSportsAddonEvent>,
    nowMillis: Long,
    followedTeamKeys: Set<String>,
    hasReminder: Boolean,
    hideScores: Boolean = false,
    onEventClick: (LiveTvSportsEvent) -> Unit = {},
    onChannelClick: (LiveTvSportsEvent, LiveTvChannel) -> Unit,
    onAddonEventClick: (LiveTvSportsEvent, LiveTvSportsAddonEvent) -> Unit,
    onToggleFollowTeam: (LiveTvSportsCompetitor, String?) -> Unit,
    onToggleReminder: (LiveTvSportsEvent, LiveTvChannel?) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Surface(
        modifier = Modifier.fillMaxWidth(),
        // Tocar abre a folha do jogo (Watch agrupado, seguir,
        // lembrete); assistir direto pelos chips continua valendo.
        onClick = { onEventClick(event) },
        color = tokens.colors.surface,
        shape = tokens.shapes.compactCard,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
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
                LiveTvSportsStatus(event = event, nowMillis = nowMillis, hideScores = hideScores)
                if (event.state == LiveTvSportsState.Upcoming) {
                    IconButton(
                        onClick = { onToggleReminder(event, channels.firstOrNull()?.channel) },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = if (hasReminder) {
                                Icons.Rounded.NotificationsActive
                            } else {
                                Icons.Rounded.NotificationsNone
                            },
                            contentDescription = stringResource(
                                if (hasReminder) {
                                    Res.string.live_tv_reminder_action_remove
                                } else {
                                    Res.string.live_tv_reminder_action
                                },
                            ),
                            tint = if (hasReminder) tokens.colors.accent else tokens.colors.textMuted,
                            modifier = Modifier.size(20.dp),
                        )
                    }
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
                        onToggleFollow = { onToggleFollowTeam(competitor, event.league.id) },
                    )
                }
            } else {
                Text(
                    text = event.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = tokens.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (event.broadcasts.isNotEmpty()) {
                Text(
                    text = stringResource(Res.string.live_tv_sports_broadcast, event.broadcasts.joinToString(", ")),
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // Jogo encerrado nao oferece reproduzir: canal/addon
            // casado era do horario do jogo, nao e replay.
            if (event.state != LiveTvSportsState.Finished &&
                (channels.isNotEmpty() || addonEvents.isNotEmpty())
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
                ) {
                    addonEvents.forEach { addonEvent ->
                        LiveTvSportsAddonChip(addonEvent = addonEvent, onClick = { onAddonEventClick(event, addonEvent) })
                    }
                    channels.forEach { match ->
                        LiveTvSportsChannelChip(match = match, onClick = { onChannelClick(event, match.channel) })
                    }
                }
            } else if (event.state != LiveTvSportsState.Finished) {
                Text(
                    text = stringResource(Res.string.live_tv_sports_no_channels),
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.textMuted.copy(alpha = 0.7f),
                )
            }
        }
    }
}

@Composable
private fun LiveTvSportsStatus(event: LiveTvSportsEvent, nowMillis: Long, hideScores: Boolean) {
    val tokens = MaterialTheme.nuvio
    when (event.state) {
        LiveTvSportsState.Live -> Row(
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
            // Anti-spoiler: minuto/detalhe do ao vivo tambem some.
            if (!hideScores && event.statusDetail.isNotBlank()) {
                Text(
                    text = event.statusDetail,
                    style = MaterialTheme.typography.labelMedium,
                    color = tokens.colors.textSecondary,
                    maxLines = 1,
                )
            }
        }

        LiveTvSportsState.Upcoming -> Text(
            text = formatSportsStart(event.startMillis, nowMillis),
            style = MaterialTheme.typography.labelMedium,
            color = tokens.colors.accent,
            fontWeight = FontWeight.SemiBold,
        )

        LiveTvSportsState.Finished -> Text(
            text = if (hideScores) {
                formatSportsStart(event.startMillis, nowMillis)
            } else {
                event.statusDetail.ifBlank { formatSportsStart(event.startMillis, nowMillis) }
            },
            style = MaterialTheme.typography.labelMedium,
            color = tokens.colors.textMuted,
        )
    }
}

internal fun formatSportsStart(startMillis: Long, nowMillis: Long): String {
    val zone = TimeZone.currentSystemDefault()
    val start = Instant.fromEpochMilliseconds(startMillis).toLocalDateTime(zone)
    val today = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone).date
    val time = formatLiveTvEpgTime(startMillis)
    return if (start.date == today) {
        time
    } else {
        "${start.dayOfMonth.toString().padStart(2, '0')}/${start.monthNumber.toString().padStart(2, '0')} $time"
    }
}

@Composable
internal fun LiveTvSportsCompetitorRow(
    competitor: LiveTvSportsCompetitor,
    showScore: Boolean,
    dimmed: Boolean,
    isFollowed: Boolean = false,
    onToggleFollow: (() -> Unit)? = null,
) {
    val tokens = MaterialTheme.nuvio
    val textColor = if (dimmed) tokens.colors.textMuted else tokens.colors.textPrimary
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier.size(26.dp),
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
        Text(
            text = competitor.name,
            style = MaterialTheme.typography.titleSmall,
            color = textColor,
            // Anti-spoiler: vencedor em negrito so com placar visivel.
            fontWeight = if (competitor.isWinner && showScore) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (showScore && !competitor.score.isNullOrBlank()) {
            Text(
                text = competitor.score,
                style = MaterialTheme.typography.titleMedium,
                color = textColor,
                fontWeight = FontWeight.Bold,
            )
        }
        if (onToggleFollow != null) IconButton(onClick = onToggleFollow, modifier = Modifier.size(32.dp)) {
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
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun LiveTvSportsChannelChip(
    match: LiveTvSportsChannelMatch,
    onClick: () -> Unit,
) {
    val channel = match.channel
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = Modifier
            .clip(tokens.shapes.chip)
            .background(tokens.colors.overlaySelected)
            .clickable(onClick = onClick)
            .padding(start = 6.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(tokens.colors.surfaceCard),
            contentAlignment = Alignment.Center,
        ) {
            if (!channel.logoUrl.isNullOrBlank()) {
                AsyncImage(
                    model = channel.logoUrl,
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(2.dp),
                    contentScale = ContentScale.Fit,
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = tokens.colors.accent,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        Text(
            text = channel.name,
            style = MaterialTheme.typography.labelLarge,
            color = tokens.colors.accent,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
        if (match.viaEpg) {
            Text(
                text = stringResource(Res.string.live_tv_sports_epg_match),
                style = MaterialTheme.typography.labelSmall,
                color = tokens.colors.textMuted,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun LiveTvSportsAddonChip(
    addonEvent: LiveTvSportsAddonEvent,
    onClick: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = Modifier
            .clip(tokens.shapes.chip)
            .background(tokens.colors.accent.copy(alpha = 0.18f))
            .clickable(onClick = onClick)
            .padding(start = 8.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.PlayArrow,
            contentDescription = null,
            tint = tokens.colors.accent,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = addonEvent.addonName,
            style = MaterialTheme.typography.labelLarge,
            color = tokens.colors.accent,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}
