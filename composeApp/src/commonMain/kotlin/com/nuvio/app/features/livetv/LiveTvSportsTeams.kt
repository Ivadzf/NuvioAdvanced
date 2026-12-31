package com.nuvio.app.features.livetv

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// Seguir time: ideia adaptada das forks IPTV analisadas
// (NuvioPlusIPTV/One-M/Lucid, GPL-3.0), reimplementada enxuta --
// estrela no time/lutador, filtro "Meus times" e jogo de time seguido
// em destaque. Persistido por perfil (ProfileScopedKey no storage).

/**
 * Time/lutador seguido. [key] e a chave estavel do casamento.
 * [leagueId] e a liga onde ele foi seguido (opcional: blob antigo nao
 * tem, e o backfill preenche quando um jogo dele aparece) -- e ela que
 * diz ao refresh parcial da Home quais ligas buscar sem varrer tudo.
 */
internal data class LiveTvFollowedTeam(
    val key: String,
    val name: String,
    val leagueId: String? = null,
)

/**
 * Chave do competidor: id ESPN quando a fonte da (o mesmo time mantem o
 * id entre competicoes), senao o nome normalizado.
 */
internal fun liveTvSportsTeamKey(competitor: LiveTvSportsCompetitor): String =
    if (competitor.id.isNotBlank()) {
        "espn:${competitor.id}"
    } else {
        "name:${normalizeSportsName(competitor.name)}"
    }

internal fun LiveTvSportsEvent.hasFollowedTeam(followedKeys: Set<String>): Boolean =
    followedKeys.isNotEmpty() && competitors.any { liveTvSportsTeamKey(it) in followedKeys }

internal object LiveTvSportsTeamsRepository {
    private val _teams = MutableStateFlow<List<LiveTvFollowedTeam>>(emptyList())
    val teams: StateFlow<List<LiveTvFollowedTeam>> = _teams.asStateFlow()

    private var hasLoaded = false

    fun ensureLoaded() {
        if (hasLoaded) return
        hasLoaded = true
        _teams.value = decodeLiveTvFollowedTeams(LiveTvStorage.loadSportsFollowedTeamsBlob().orEmpty())
    }

    /**
     * Troca de perfil: os times sao do perfil (chave com perfil no
     * storage), mas sem isto o cache em memoria do perfil anterior
     * vazava p/ o novo ate o app reiniciar.
     */
    fun onProfileChanged() {
        hasLoaded = false
        ensureLoaded()
    }

    /** Liga/desliga o seguir; devolve true se passou a seguir. */
    fun toggle(competitor: LiveTvSportsCompetitor, leagueId: String? = null): Boolean {
        ensureLoaded()
        val key = liveTvSportsTeamKey(competitor)
        val current = _teams.value
        val updated = if (current.any { it.key == key }) {
            current.filterNot { it.key == key }
        } else {
            current + LiveTvFollowedTeam(
                key = key,
                name = competitor.name,
                leagueId = leagueId?.takeIf(String::isNotBlank),
            )
        }
        _teams.value = updated
        LiveTvStorage.saveSportsFollowedTeamsBlob(encodeLiveTvFollowedTeams(updated))
        return updated.any { it.key == key }
    }

    /**
     * Preenche a liga de quem foi seguido antes de ela ser guardada,
     * a partir dos jogos carregados (o mesmo time mantem a chave entre
     * competicoes; a primeira liga vista vira a dele). Sem mudanca,
     * nao escreve nada.
     */
    fun backfillLeagueIds(events: List<LiveTvSportsEvent>) {
        ensureLoaded()
        val updated = liveTvFollowedTeamsWithLeagueBackfill(_teams.value, events)
        if (updated == _teams.value) return
        _teams.value = updated
        LiveTvStorage.saveSportsFollowedTeamsBlob(encodeLiveTvFollowedTeams(updated))
    }
}

/** Backfill puro: liga da primeira aparicao do time nos jogos. */
internal fun liveTvFollowedTeamsWithLeagueBackfill(
    teams: List<LiveTvFollowedTeam>,
    events: List<LiveTvSportsEvent>,
): List<LiveTvFollowedTeam> {
    if (teams.none { it.leagueId == null }) return teams
    val leagueByKey = mutableMapOf<String, String>()
    events.forEach { event ->
        event.competitors.forEach { competitor ->
            val key = liveTvSportsTeamKey(competitor)
            if (key !in leagueByKey) leagueByKey[key] = event.league.id
        }
    }
    return teams.map { team ->
        if (team.leagueId == null) {
            leagueByKey[team.key]?.let { leagueId -> team.copy(leagueId = leagueId) } ?: team
        } else {
            team
        }
    }
}

// Mesmo estilo dos outros blobs do LiveTV: campos separados por
// \u001F, um time por linha (nome de time nao carrega separador). A
// liga e o terceiro campo, opcional: blob antigo (dois campos) le
// igual, com leagueId nulo ate o backfill.
internal fun encodeLiveTvFollowedTeams(teams: List<LiveTvFollowedTeam>): String =
    teams.joinToString("\n") { team ->
        val base = "${team.key}\u001F${team.name.replace("\u001F", " ").replace("\n", " ")}"
        val leagueId = team.leagueId?.takeIf(String::isNotBlank)
        if (leagueId == null) base else "$base\u001F$leagueId"
    }

internal fun decodeLiveTvFollowedTeams(blob: String): List<LiveTvFollowedTeam> =
    blob.lineSequence()
        .map(String::trim)
        .filter(String::isNotEmpty)
        .mapNotNull { line ->
            val fields = line.split('\u001F')
            val key = fields.firstOrNull()?.takeIf(String::isNotBlank)
                ?: return@mapNotNull null
            val name = fields.getOrNull(1)?.ifBlank { key } ?: key
            val leagueId = fields.getOrNull(2)?.trim()?.takeIf(String::isNotBlank)
            LiveTvFollowedTeam(key = key, name = name, leagueId = leagueId)
        }
        .distinctBy { it.key }
        .toList()

/**
 * Pedido pendente de abrir a aba de esportes (lembrete de jogo sem canal
 * casado). A tela do LiveTV consome e troca de secao.
 */
internal object LiveTvSportsSectionRequest {
    private val _pending = MutableStateFlow(false)
    val pending: StateFlow<Boolean> = _pending.asStateFlow()

    fun request() {
        _pending.value = true
    }

    fun consume() {
        _pending.value = false
    }
}
