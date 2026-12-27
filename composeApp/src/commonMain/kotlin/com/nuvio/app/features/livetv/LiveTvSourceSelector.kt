package com.nuvio.app.features.livetv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.dismissNuvioBottomSheet
import com.nuvio.app.core.ui.nuvio
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_category_channel_count
import nuvio.composeapp.generated.resources.live_tv_source_kind_addon
import nuvio.composeapp.generated.resources.live_tv_source_kind_playlist
import nuvio.composeapp.generated.resources.live_tv_source_kind_provider
import nuvio.composeapp.generated.resources.live_tv_source_selector_action
import nuvio.composeapp.generated.resources.live_tv_source_selector_all
import nuvio.composeapp.generated.resources.live_tv_source_selector_hint
import nuvio.composeapp.generated.resources.live_tv_source_selector_title
import nuvio.composeapp.generated.resources.live_tv_source_unknown
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

// Seletor de fonte de canais (sugestao de usuario, 2026-12-27): botao
// de tres linhas na TV ao vivo abre a folha de addons/listas com
// canais; com uma fonte escolhida, os chips de categoria do topo sao
// so os dela e o guia/lista/busca/zap ficam nela. "Todas as fontes"
// volta ao guia misturado de sempre. A escolha e do perfil (chave
// estavel abaixo, nunca URL: o playlistId de addon carrega a URL do
// manifesto, que pode ter config/token -- aqui so o hash, igual ao
// organizador de canais).

internal enum class LiveTvChannelSourceKind {
    Addon,
    Playlist,
    Provider,
}

internal data class LiveTvChannelSource(
    val key: String,
    val name: String,
    val kind: LiveTvChannelSourceKind,
    val channelCount: Int,
)

/** Canal antigo sem playlistId (cache legado): fonte propria. */
internal const val LIVE_TV_LEGACY_SOURCE_KEY = "playlist:legacy"

/**
 * Chave estavel da fonte de UMA copia do canal. Addon: hash do
 * manifesto (sem URL/token). Lista do usuario: o playlistId ja e
 * hash+indice. Xtream/Stalker: "provider:..." fixo.
 */
internal fun liveTvChannelSourceKey(channel: LiveTvChannel): String = when {
    channel.isAddonChannel ->
        "addon:${liveTvStableHash(channel.addonManifestUrl.orEmpty())}"
    !channel.playlistId.isNullOrBlank() -> channel.playlistId
    else -> LIVE_TV_LEGACY_SOURCE_KEY
}

internal fun liveTvChannelSourceKind(channel: LiveTvChannel): LiveTvChannelSourceKind = when {
    channel.isAddonChannel -> LiveTvChannelSourceKind.Addon
    channel.playlistId?.startsWith("provider:") == true -> LiveTvChannelSourceKind.Provider
    else -> LiveTvChannelSourceKind.Playlist
}

/** Fontes do canal agrupado: representante + copias reserva. */
internal fun liveTvChannelSourceKeys(channel: LiveTvChannel): Set<String> =
    (listOf(channel) + channel.alternates).mapTo(linkedSetOf()) { liveTvChannelSourceKey(it) }

/** Null = todas as fontes (guia atual). */
internal fun liveTvChannelMatchesSource(channel: LiveTvChannel, sourceKey: String?): Boolean =
    sourceKey == null || sourceKey in liveTvChannelSourceKeys(channel)

internal fun liveTvChannelsForSource(
    channels: List<LiveTvChannel>,
    sourceKey: String?,
): List<LiveTvChannel> =
    if (sourceKey == null) channels else channels.filter { liveTvChannelMatchesSource(it, sourceKey) }

/**
 * Categoria que vale p/ o canal na fonte escolhida: categoria propria
 * do organizador manda (nao quebra o organizador); senao o grupo da
 * copia daquela fonte (a categoria do addon/lista selecionado, mesmo
 * quando o representante do duplicado agrupado veio de outra fonte);
 * sem copia com grupo, o grupo do representante.
 */
internal fun liveTvChannelGroupForSource(
    channel: LiveTvChannel,
    sourceKey: String?,
    customCategoryName: String? = null,
): String? {
    customCategoryName?.trim()?.takeIf(String::isNotBlank)?.let { return it }
    if (sourceKey != null) {
        val copy = (listOf(channel) + channel.alternates)
            .firstOrNull { liveTvChannelSourceKey(it) == sourceKey }
        copy?.group?.trim()?.takeIf(String::isNotBlank)?.let { return it }
    }
    return channel.group?.trim()?.takeIf(String::isNotBlank)
}

/**
 * Fontes com canais, na ordem de primeira aparicao (listas antes de
 * addons, como os canais ja chegam). Canal agrupado conta uma vez em
 * cada fonte que tem copia dele -- a soma pode passar do total do
 * guia, e e o numero que a pessoa ve ao entrar naquela fonte.
 * [unknownSourceName] nomeia a fonte legada sem playlistId/nome.
 */
internal fun buildLiveTvChannelSources(
    channels: List<LiveTvChannel>,
    unknownSourceName: String,
): List<LiveTvChannelSource> {
    val byKey = LinkedHashMap<String, LiveTvChannelSource>()
    for (channel in channels) {
        val seenInChannel = HashSet<String>()
        for (copy in listOf(channel) + channel.alternates) {
            val key = liveTvChannelSourceKey(copy)
            if (!seenInChannel.add(key)) continue
            val existing = byKey[key]
            byKey[key] = if (existing == null) {
                LiveTvChannelSource(
                    key = key,
                    name = copy.playlistName?.trim()?.takeIf(String::isNotBlank)
                        ?: unknownSourceName,
                    kind = liveTvChannelSourceKind(copy),
                    channelCount = 1,
                )
            } else {
                existing.copy(channelCount = existing.channelCount + 1)
            }
        }
    }
    return byKey.values.toList()
}

/**
 * Botao de tres linhas + nome da fonte atual, fixo a esquerda dos
 * chips de categoria. Tocar abre a folha de fontes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiveTvSourceSelectorButton(
    sources: List<LiveTvChannelSource>,
    selectedSourceKey: String?,
    totalChannelCount: Int,
    onSourceSelected: (String?) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    var isSheetVisible by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val coroutineScope = rememberCoroutineScope()
    val selectedSource = sources.firstOrNull { it.key == selectedSourceKey }
    val selected = selectedSource != null
    val shape = tokens.shapes.chip
    val allLabel = stringResource(Res.string.live_tv_source_selector_all)

    Row(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) tokens.colors.overlaySelected else tokens.colors.surface)
            .border(
                width = if (selected) 0.dp else NuvioTokens.Border.thin,
                color = if (selected) Color.Transparent else tokens.colors.borderSubtle,
                shape = shape,
            )
            .clickable { isSheetVisible = true }
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Menu,
            contentDescription = stringResource(Res.string.live_tv_source_selector_action),
            modifier = Modifier.size(NuvioTokens.Icon.sm + NuvioTokens.Space.s2),
            tint = if (selected) tokens.colors.accent else tokens.colors.textSecondary,
        )
        Text(
            text = selectedSource?.name ?: allLabel,
            modifier = Modifier.widthIn(max = 140.dp),
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) tokens.colors.accent else tokens.colors.textSecondary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }

    if (isSheetVisible) {
        val dismiss: () -> Unit = {
            coroutineScope.launch {
                dismissNuvioBottomSheet(
                    sheetState = sheetState,
                    onDismiss = { isSheetVisible = false },
                )
            }
        }
        LiveTvSourceSelectorSheet(
            sources = sources,
            selectedSourceKey = selectedSourceKey,
            totalChannelCount = totalChannelCount,
            sheetState = sheetState,
            onDismiss = dismiss,
            onSourceSelected = { key ->
                onSourceSelected(key)
                dismiss()
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LiveTvSourceSelectorSheet(
    sources: List<LiveTvChannelSource>,
    selectedSourceKey: String?,
    totalChannelCount: Int,
    sheetState: SheetState,
    onDismiss: () -> Unit,
    onSourceSelected: (String?) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    NuvioModalBottomSheet(
        scrollContent = false,
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        // Mesmo desenho da folha de categorias: conteudo com largura
        // maxima centrada e uma LazyColumn so (paisagem nao corta).
        LazyColumn(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .widthIn(max = tokens.components.sheetMaxWidth)
                .fillMaxWidth(),
            contentPadding = PaddingValues(bottom = tokens.spacing.screenHorizontal),
        ) {
            item(key = "live_tv_source_title") {
                Column(
                    modifier = Modifier.padding(
                        horizontal = tokens.spacing.screenHorizontal,
                        vertical = NuvioTokens.Space.s14,
                    ),
                    verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6),
                ) {
                    Text(
                        text = stringResource(Res.string.live_tv_source_selector_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = tokens.colors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(Res.string.live_tv_source_selector_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textMuted,
                    )
                }
                LiveTvSourceSheetDivider()
            }
            item(key = "live_tv_source_all") {
                LiveTvSourceSheetRow(
                    title = stringResource(Res.string.live_tv_source_selector_all),
                    subtitle = pluralStringResource(
                        Res.plurals.live_tv_category_channel_count,
                        totalChannelCount,
                        totalChannelCount,
                    ),
                    selected = selectedSourceKey == null,
                    showTvIcon = true,
                    onClick = { onSourceSelected(null) },
                )
                LiveTvSourceSheetDivider()
            }
            items(
                items = sources,
                key = { source -> source.key },
            ) { source ->
                val kindLabel = stringResource(
                    when (source.kind) {
                        LiveTvChannelSourceKind.Addon -> Res.string.live_tv_source_kind_addon
                        LiveTvChannelSourceKind.Playlist -> Res.string.live_tv_source_kind_playlist
                        LiveTvChannelSourceKind.Provider -> Res.string.live_tv_source_kind_provider
                    },
                )
                LiveTvSourceSheetRow(
                    title = source.name,
                    subtitle = kindLabel + " · " + pluralStringResource(
                        Res.plurals.live_tv_category_channel_count,
                        source.channelCount,
                        source.channelCount,
                    ),
                    selected = source.key == selectedSourceKey,
                    showTvIcon = false,
                    onClick = { onSourceSelected(source.key) },
                )
                if (source.key != sources.lastOrNull()?.key) {
                    LiveTvSourceSheetDivider()
                }
            }
        }
    }
}

@Composable
private fun LiveTvSourceSheetRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    showTvIcon: Boolean,
    onClick: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = tokens.spacing.screenHorizontal, vertical = NuvioTokens.Space.s12),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
    ) {
        if (showTvIcon) {
            Icon(
                imageVector = Icons.Rounded.Tv,
                contentDescription = null,
                modifier = Modifier.size(NuvioTokens.Icon.md),
                tint = tokens.colors.textSecondary,
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = tokens.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (selected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                modifier = Modifier.size(NuvioTokens.Icon.md),
                tint = tokens.colors.accent,
            )
        }
    }
}

@Composable
private fun LiveTvSourceSheetDivider() {
    HorizontalDivider(color = MaterialTheme.nuvio.colors.borderSubtle.copy(alpha = 0.7f))
}
