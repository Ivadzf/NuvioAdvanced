package com.nuvio.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.livetv.LiveTvChannel
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_multiview_title
import nuvio.composeapp.generated.resources.live_tv_zap_last_channel
import nuvio.composeapp.generated.resources.live_tv_zap_next_channel
import nuvio.composeapp.generated.resources.live_tv_zap_previous_channel
import org.jetbrains.compose.resources.stringResource

// Zap rapido (Quick Channels): ideia adaptada das forks IPTV analisadas
// (Lucid/One-M, GPL-3.0), reimplementada sobre o player do Advanced.
// Sobe/desce seguindo a ordem da lista/grupo de onde o canal foi aberto
// (canais ja agrupados: duplicado e uma posicao so, com failover), e
// volta ao canal anterior sem abrir o guia.

/**
 * Ordem do zap: a ordem capturada ao abrir o canal ([zapChannelIds]),
 * resolvida contra a lista atual. Se ela nao serve mais (canal fora da
 * lista, abertura por lembrete/painel), cai p/ o grupo do canal atual
 * ordenado como a tela ordena (nome), e por fim p/ a lista inteira.
 */
internal fun liveZapOrder(
    channels: List<LiveTvChannel>,
    currentChannelId: String?,
    zapChannelIds: List<String>,
): List<LiveTvChannel> {
    if (channels.isEmpty()) return emptyList()
    if (zapChannelIds.isNotEmpty() && currentChannelId in zapChannelIds) {
        val byId = channels.associateBy { it.id }
        val ordered = zapChannelIds.mapNotNull { byId[it] }.distinctBy { it.id }
        if (ordered.size > 1 && ordered.any { it.id == currentChannelId }) return ordered
    }
    val current = channels.firstOrNull { it.id == currentChannelId }
        ?: channels.firstOrNull { channel -> channel.alternates.any { it.id == currentChannelId } }
    val group = current?.group?.trim()?.takeIf(String::isNotBlank)
    if (group != null) {
        val sameGroup = channels
            .filter { it.group?.trim().equals(group, ignoreCase = true) }
            .sortedBy { it.name.lowercase() }
        if (sameGroup.size > 1) return sameGroup
    }
    return channels.sortedBy { it.name.lowercase() }
}

/** Canal [delta] posicoes a partir do atual na ordem, dando a volta. */
internal fun liveZapTarget(
    order: List<LiveTvChannel>,
    currentChannelId: String?,
    delta: Int,
): LiveTvChannel? {
    if (order.size < 2) return null
    val currentIndex = order.indexOfFirst { channel ->
        channel.id == currentChannelId || channel.alternates.any { it.id == currentChannelId }
    }
    if (currentIndex < 0) return if (delta >= 0) order.first() else order.last()
    val targetIndex = ((currentIndex + delta) % order.size + order.size) % order.size
    return order[targetIndex].takeIf { it.id != currentChannelId }
}

@Composable
internal fun LiveZapControls(
    onNextChannel: () -> Unit,
    onPreviousInList: () -> Unit,
    onLastChannel: () -> Unit,
    modifier: Modifier = Modifier,
    onMultiviewClick: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(99.dp))
            .background(Color.Black.copy(alpha = 0.45f))
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        LiveZapButton(
            icon = Icons.Rounded.KeyboardArrowUp,
            contentDescription = stringResource(Res.string.live_tv_zap_next_channel),
            onClick = onNextChannel,
        )
        LiveZapButton(
            icon = Icons.Rounded.History,
            contentDescription = stringResource(Res.string.live_tv_zap_last_channel),
            onClick = onLastChannel,
        )
        LiveZapButton(
            icon = Icons.Rounded.KeyboardArrowDown,
            contentDescription = stringResource(Res.string.live_tv_zap_previous_channel),
            onClick = onPreviousInList,
        )
        if (onMultiviewClick != null) {
            LiveZapButton(
                icon = Icons.Rounded.GridView,
                contentDescription = stringResource(Res.string.live_tv_multiview_title),
                onClick = onMultiviewClick,
            )
        }
    }
}

@Composable
private fun LiveZapButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(99.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(26.dp),
        )
    }
}

/** Nome do canal ao trocar (OSD curto, mesmo com os controles escondidos). */
@Composable
internal fun LiveZapOsd(
    channelName: String,
    subtitle: String?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black.copy(alpha = 0.65f))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = channelName,
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
