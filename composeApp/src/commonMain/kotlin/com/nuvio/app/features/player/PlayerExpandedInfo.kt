package com.nuvio.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.p2p.P2pStreamingEngine
import com.nuvio.app.features.streams.ConnectionSpeedStore
import com.nuvio.app.features.streams.StreamTransport
import com.nuvio.app.features.streams.StreamTransportKind
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.player_expanded_info_declared_seeds
import nuvio.composeapp.generated.resources.player_expanded_info_download_speed
import nuvio.composeapp.generated.resources.player_torrent_peer_info
import nuvio.composeapp.generated.resources.streams_transport_debrid
import nuvio.composeapp.generated.resources.streams_transport_debrid_download
import nuvio.composeapp.generated.resources.streams_transport_debrid_ready
import nuvio.composeapp.generated.resources.streams_transport_external
import org.jetbrains.compose.resources.stringResource

/**
 * What the expanded-controls info row needs. Built by the runtime only
 * while the controls are up, so nothing polls (or recomposes) while they
 * are hidden. Multiview secondary windows never get one: only the main
 * window has the controls shell.
 */
internal data class PlayerExpandedInfoInput(
    val controller: PlayerEngineController?,
    val sourceKey: String?,
    val transport: StreamTransport?,
    val isP2p: Boolean,
    val hideTorrentStats: Boolean,
    val isCasting: Boolean,
)

/**
 * Transport badge (same classification and colours as the source card)
 * plus the live download speed and, for P2P, the engine's real connected
 * peers/seeds. Polls once a second inside this row only, so the rest of
 * the controls do not recompose with every tick. No measured traffic, no
 * speed chip; seeds the addon merely declared are labelled as declared
 * and only shown while the engine has no live count of its own.
 */
@Composable
internal fun PlayerExpandedInfoRow(
    input: PlayerExpandedInfoInput,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
) {
    val snapshot by produceState(
        initialValue = PlayerExpandedInfoSnapshot(),
        input.controller,
        input.sourceKey,
        input.isP2p,
        input.hideTorrentStats,
        input.isCasting,
    ) {
        value = PlayerExpandedInfoSnapshot()
        while (true) {
            val next = playerExpandedInfoSnapshot(
                isP2p = input.isP2p,
                p2pState = P2pStreamingEngine.state.value,
                engineDownloadBytesPerSecond = if (input.isP2p) {
                    null
                } else {
                    input.controller?.networkSpeedBytesPerSecond()
                },
                hideTorrentStats = input.hideTorrentStats,
                isCasting = input.isCasting,
            )
            // Frente 4: a taxa real que o player mediu alimenta a medição
            // da conexão do autoplay (pico fresco; P2P/cast fora — snapshot
            // já zera cast e P2P é taxa do engine, não da fonte direta).
            if (!input.isP2p && !input.isCasting) {
                next.downloadBytesPerSecond?.let { bytesPerSecond ->
                    ConnectionSpeedStore.recordPlaybackBytesPerSecond(bytesPerSecond)
                }
            }
            value = next
            delay(1_000L)
        }
    }
    val transport = input.transport
    val download = snapshot.downloadBytesPerSecond
    if (transport == null && download == null && snapshot.connectedPeers == null) return

    val languageTag = Locale.current.toLanguageTag()
    val decimalSeparator = remember(languageTag) { decimalSeparatorFor(languageTag) }
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (transport != null) {
            val livePeers = snapshot.connectedPeers
            val label = when {
                transport.kind == StreamTransportKind.P2P && livePeers == null &&
                    transport.seeds != null && !input.hideTorrentStats ->
                    stringResource(Res.string.player_expanded_info_declared_seeds, transport.seeds)
                else -> transportLabel(transport)
            }
            ExpandedInfoChip(
                text = label,
                color = transportColor(transport.kind),
                fontSize = fontSize,
            )
        }
        if (download != null) {
            val speed = formatNetworkSpeed(download, decimalSeparator)
            val upload = snapshot.uploadBytesPerSecond
            val text = if (upload != null) {
                "↓ $speed · ↑ ${formatNetworkSpeed(upload, decimalSeparator)}"
            } else {
                speed
            }
            val description = stringResource(Res.string.player_expanded_info_download_speed, speed)
            ExpandedInfoChip(
                text = text,
                color = Color.White,
                fontSize = fontSize,
                modifier = Modifier.semantics { contentDescription = description },
            )
        }
        val peers = snapshot.connectedPeers
        val seeds = snapshot.connectedSeeds
        if (peers != null && seeds != null) {
            ExpandedInfoChip(
                text = stringResource(Res.string.player_torrent_peer_info, seeds, peers),
                color = Color(0xFFC4B5FD),
                fontSize = fontSize,
            )
        }
    }
}

@Composable
private fun transportLabel(transport: StreamTransport): String = when (transport.kind) {
    StreamTransportKind.HTTPS -> "HTTPS"
    StreamTransportKind.HTTP -> "HTTP"
    StreamTransportKind.P2P -> "P2P"
    StreamTransportKind.DEBRID_READY -> listOfNotNull(
        stringResource(Res.string.streams_transport_debrid),
        transport.providerLabel,
        stringResource(Res.string.streams_transport_debrid_ready),
    ).joinToString(" · ")
    StreamTransportKind.DEBRID_DOWNLOAD -> listOfNotNull(
        stringResource(Res.string.streams_transport_debrid),
        transport.providerLabel,
        stringResource(Res.string.streams_transport_debrid_download),
    ).joinToString(" · ")
    StreamTransportKind.DEBRID -> listOfNotNull(
        stringResource(Res.string.streams_transport_debrid),
        transport.providerLabel,
    ).joinToString(" · ")
    StreamTransportKind.USENET -> "Usenet"
    StreamTransportKind.NNTP -> "NNTP"
    StreamTransportKind.YOUTUBE -> "YouTube"
    StreamTransportKind.EXTERNAL -> stringResource(Res.string.streams_transport_external)
}

// Same tones as the source card's transport badge (StreamCard).
private fun transportColor(kind: StreamTransportKind): Color = when (kind) {
    StreamTransportKind.DEBRID_READY, StreamTransportKind.DEBRID -> Color(0xFF4ADE80)
    StreamTransportKind.DEBRID_DOWNLOAD -> Color(0xFFFBBF24)
    StreamTransportKind.P2P -> Color(0xFFC4B5FD)
    StreamTransportKind.USENET, StreamTransportKind.NNTP -> Color(0xFF5EEAD4)
    StreamTransportKind.HTTPS, StreamTransportKind.HTTP -> Color(0xFF93C5FD)
    StreamTransportKind.YOUTUBE -> Color(0xFFFCA5A5)
    StreamTransportKind.EXTERNAL -> Color(0xFFD1D5DB)
}

@Composable
private fun ExpandedInfoChip(
    text: String,
    color: Color,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = 0.45f))
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            color = color,
            fontSize = fontSize,
            fontWeight = FontWeight.Bold,
            letterSpacing = fontSize * 0.03f,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
