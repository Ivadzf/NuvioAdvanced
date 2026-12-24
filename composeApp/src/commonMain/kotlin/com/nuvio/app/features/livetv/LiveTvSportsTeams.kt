package com.nuvio.app.features.livetv

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// Seguir time: ideia adaptada das forks IPTV analisadas
// (NuvioPlusIPTV/One-M/Lucid, GPL-3.0), reimplementada enxuta --
// estrela no time/lutador, filtro "Meus times" e jogo de time seguido
// em destaque. Persistido por perfil (ProfileScopedKey no storage).

/** Time/lutador seguido. [key] e a chave estavel do casamento. */
internal data class LiveTvFollowedTeam(
    val key: String,
    val name: String,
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

    /** Liga/desliga o seguir; devolve true se passou a seguir. */
    fun toggle(competitor: LiveTvSportsCompetitor): Boolean {
        ensureLoaded()
        val key = liveTvSportsTeamKey(competitor)
        val current = _teams.value
        val updated = if (current.any { it.key == key }) {
            current.filterNot { it.key == key }
        } else {
            current + LiveTvFollowedTeam(key = key, name = competitor.name)
        }
        _teams.value = updated
        LiveTvStorage.saveSportsFollowedTeamsBlob(encodeLiveTvFollowedTeams(updated))
        return updated.any { it.key == key }
    }
}

// Mesmo estilo dos outros blobs do LiveTV: chave e nome separados por
// \u001F, um time por linha (nome de time nao carrega separador).
internal fun encodeLiveTvFollowedTeams(teams: List<LiveTvFollowedTeam>): String =
    teams.joinToString("\n") { team ->
        "${team.key}\u001F${team.name.replace("\u001F", " ").replace("\n", " ")}"
    }

internal fun decodeLiveTvFollowedTeams(blob: String): List<LiveTvFollowedTeam> =
    blob.lineSequence()
        .map(String::trim)
        .filter(String::isNotEmpty)
        .mapNotNull { line ->
            val key = line.substringBefore('\u001F').takeIf(String::isNotBlank)
                ?: return@mapNotNull null
            val name = line.substringAfter('\u001F', "").ifBlank { key }
            LiveTvFollowedTeam(key = key, name = name)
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
