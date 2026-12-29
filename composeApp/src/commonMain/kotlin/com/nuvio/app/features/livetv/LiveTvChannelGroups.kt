package com.nuvio.app.features.livetv

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.tvFocusRing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_category_channel_count
import org.jetbrains.compose.resources.pluralStringResource

// Grupos de canais recolhiveis (10129, lote 2 Enhanced adaptado):
// na visao Todos sem busca, a lista de canais vira secoes -- fileira
// de recentes no topo, grupo Favoritos e um grupo por categoria
// (organizador/seletor de fonte mandam no nome do grupo, igual aos
// chips), cada grupo recolhivel com o estado lembrado por perfil e
// por fonte escolhida. Canal aparece no grupo dele e tambem em
// recentes/favoritos quando cabe (duplicar entre secoes e o desenho,
// igual ao Enhanced); busca, filtro especifico e modo organizar
// seguem na lista plana de antes, sem nada escondido atras de grupo
// recolhido. Grupo recolhido nao compoe canal nenhum: com lista de
// dezenas de milhares, recolher categoria e navegacao de verdade.

internal enum class LiveTvChannelGroupKind {
    Recents,
    Favorites,
    Category,
}

internal data class LiveTvChannelGroupSection(
    /** Chave estavel p/ lembrar recolhido: fonte + tipo + nome. */
    val key: String,
    val kind: LiveTvChannelGroupKind,
    val title: String,
    val channels: List<LiveTvChannel>,
)

internal const val LIVE_TV_CHANNEL_GROUP_RECENTS_KEY = "__recents__"
internal const val LIVE_TV_CHANNEL_GROUP_FAVORITES_KEY = "__favorites__"

/**
 * Chave do grupo dentro da fonte escolhida: recolher "Esportes" numa
 * lista nao recolhe "Esportes" de outra fonte nem o de Todas.
 */
internal fun liveTvChannelGroupKey(sourceKey: String?, groupName: String): String =
    (sourceKey?.trim()?.takeIf(String::isNotBlank) ?: "*") +
        "\u001F" + groupName.trim().lowercase()

/**
 * Monta as secoes da visao Todos a partir dos canais ja filtrados
 * pela fonte/organizador/kids (a ordem de entrada, numero/nome, e
 * preservada dentro de cada grupo). Recentes mantem a ordem de uso;
 * favoritos e categorias vem antes das categorias comuns, com
 * "sem categoria" por ultimo. Secao vazia nao aparece.
 */
internal fun buildLiveTvChannelGroupSections(
    channels: List<LiveTvChannel>,
    sourceKey: String?,
    favoriteChannelIds: Set<String>,
    recentChannelIds: List<String>,
    recentsLabel: String,
    favoritesLabel: String,
    uncategorizedLabel: String,
    groupForChannel: (LiveTvChannel) -> String?,
): List<LiveTvChannelGroupSection> {
    if (channels.isEmpty()) return emptyList()
    val byId = channels.associateBy { it.id }
    val sections = mutableListOf<LiveTvChannelGroupSection>()

    val recents = recentChannelIds.mapNotNull { byId[it] }.distinctBy { it.id }
    if (recents.isNotEmpty()) {
        sections += LiveTvChannelGroupSection(
            key = liveTvChannelGroupKey(sourceKey, LIVE_TV_CHANNEL_GROUP_RECENTS_KEY),
            kind = LiveTvChannelGroupKind.Recents,
            title = recentsLabel,
            channels = recents,
        )
    }

    val favorites = channels.filter { it.id in favoriteChannelIds }
    if (favorites.isNotEmpty()) {
        sections += LiveTvChannelGroupSection(
            key = liveTvChannelGroupKey(sourceKey, LIVE_TV_CHANNEL_GROUP_FAVORITES_KEY),
            kind = LiveTvChannelGroupKind.Favorites,
            title = favoritesLabel,
            channels = favorites,
        )
    }

    // Categoria propria do organizador ja vem resolvida em
    // groupForChannel; nome igual so muda caixa = mesmo grupo,
    // exibindo a primeira grafia encontrada.
    val byCategory = LinkedHashMap<String, Pair<String, MutableList<LiveTvChannel>>>()
    channels.forEach { channel ->
        val name = groupForChannel(channel)?.trim()?.takeIf(String::isNotBlank)
            ?: uncategorizedLabel
        val entry = byCategory.getOrPut(name.lowercase()) { name to mutableListOf() }
        entry.second += channel
    }
    val categories = byCategory.values.sortedWith(
        compareBy<Pair<String, List<LiveTvChannel>>> {
            if (it.first.equals(uncategorizedLabel, ignoreCase = true)) 1 else 0
        }.thenBy { it.first.lowercase() },
    )
    categories.forEach { (name, groupChannels) ->
        sections += LiveTvChannelGroupSection(
            key = liveTvChannelGroupKey(sourceKey, name),
            kind = LiveTvChannelGroupKind.Category,
            title = name,
            channels = groupChannels,
        )
    }
    return sections
}

// ---------------------------------------------------------------------------------------------
// Estado recolhido lembrado (por perfil, fora da copia de config)
// ---------------------------------------------------------------------------------------------

internal fun encodeLiveTvCollapsedChannelGroups(keys: Set<String>): String =
    keys.sorted().joinToString(separator = "\n") { key ->
        key.replace("%", "%25").replace("\n", "%0A").replace("\r", "%0D")
    }

internal fun decodeLiveTvCollapsedChannelGroups(blob: String): Set<String> =
    blob.lineSequence()
        .map { line ->
            line.trim()
                .replace("%0A", "\n")
                .replace("%0D", "\r")
                .replace("%25", "%")
        }
        .filter(String::isNotBlank)
        .toSet()

internal object LiveTvChannelGroupsRepository {
    private val _collapsedKeys = MutableStateFlow<Set<String>>(emptySet())
    val collapsedKeys: StateFlow<Set<String>> = _collapsedKeys.asStateFlow()
    private var hasLoaded = false

    fun ensureLoaded() {
        if (hasLoaded) return
        hasLoaded = true
        _collapsedKeys.value = decodeLiveTvCollapsedChannelGroups(
            LiveTvStorage.loadCollapsedChannelGroupsBlob().orEmpty(),
        )
    }

    fun toggleCollapsed(groupKey: String) {
        ensureLoaded()
        _collapsedKeys.value = if (groupKey in _collapsedKeys.value) {
            _collapsedKeys.value - groupKey
        } else {
            _collapsedKeys.value + groupKey
        }
        LiveTvStorage.saveCollapsedChannelGroupsBlob(
            encodeLiveTvCollapsedChannelGroups(_collapsedKeys.value),
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Cabecalho do grupo (mesmo gesto visual das ligas do SportsHub)
// ---------------------------------------------------------------------------------------------

@Composable
internal fun LiveTvChannelGroupHeader(
    section: LiveTvChannelGroupSection,
    isCollapsed: Boolean,
    onToggleCollapsed: () -> Unit,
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
        if (section.kind == LiveTvChannelGroupKind.Favorites) {
            Icon(
                imageVector = Icons.Rounded.Star,
                contentDescription = null,
                tint = tokens.colors.warning,
                modifier = Modifier.size(18.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = section.title,
                style = MaterialTheme.typography.titleSmall,
                color = tokens.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = pluralStringResource(
                    Res.plurals.live_tv_category_channel_count,
                    section.channels.size,
                    section.channels.size,
                ),
                style = MaterialTheme.typography.labelMedium,
                color = tokens.colors.textMuted,
                maxLines = 1,
            )
        }
    }
}
