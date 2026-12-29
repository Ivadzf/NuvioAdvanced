package com.nuvio.app.features.usenet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.nuvio
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.usenet_live_articles
import nuvio.composeapp.generated.resources.usenet_live_downloaded
import nuvio.composeapp.generated.resources.usenet_live_errors
import nuvio.composeapp.generated.resources.usenet_live_filled
import nuvio.composeapp.generated.resources.usenet_live_first_byte
import nuvio.composeapp.generated.resources.usenet_live_indexer
import nuvio.composeapp.generated.resources.usenet_live_missing
import nuvio.composeapp.generated.resources.usenet_live_speed
import nuvio.composeapp.generated.resources.usenet_live_state_ended
import nuvio.composeapp.generated.resources.usenet_live_state_live
import nuvio.composeapp.generated.resources.usenet_live_state
import org.jetbrains.compose.resources.stringResource

/**
 * The live monitor's rows, shared by the player's playback info and the statistics page: the
 * indexer that listed the release, the session state and speed, and one line per provider with
 * what it served. Only display names and counts — never a URL or credential.
 */
@Composable
internal fun UsenetLiveMonitorRows(
    monitor: UsenetLiveMonitor,
    labelColor: Color = MaterialTheme.nuvio.colors.textMuted,
    valueColor: Color = MaterialTheme.nuvio.colors.textPrimary,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        MonitorRow(
            label = stringResource(Res.string.usenet_live_state),
            value = stringResource(
                if (monitor.live) Res.string.usenet_live_state_live else Res.string.usenet_live_state_ended,
            ),
            labelColor = labelColor,
            valueColor = valueColor,
        )
        monitor.indexerName?.takeIf { it.isNotBlank() }?.let { indexer ->
            MonitorRow(
                label = stringResource(Res.string.usenet_live_indexer),
                value = indexer,
                labelColor = labelColor,
                valueColor = valueColor,
            )
        }
        if (monitor.live) {
            val speed = formatUsenetSpeed(monitor.bytesPerSecond)
            if (speed.isNotEmpty()) {
                MonitorRow(
                    label = stringResource(Res.string.usenet_live_speed),
                    value = speed,
                    labelColor = labelColor,
                    valueColor = valueColor,
                )
            }
        }
        if (monitor.totalBytes > 0) {
            MonitorRow(
                label = stringResource(Res.string.usenet_live_downloaded),
                value = formatUsenetBytes(monitor.totalBytes),
                labelColor = labelColor,
                valueColor = valueColor,
            )
        }
        if (monitor.filledArticles > 0) {
            MonitorRow(
                label = stringResource(Res.string.usenet_live_filled),
                value = monitor.filledArticles.toString(),
                labelColor = labelColor,
                valueColor = valueColor,
            )
        }
        monitor.providers.forEach { provider ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = provider.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = valueColor,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val parts = listOfNotNull(
                    stringResource(Res.string.usenet_live_articles, provider.articles.toInt()),
                    formatUsenetBytes(provider.bytes).takeIf { provider.bytes > 0 },
                    stringResource(Res.string.usenet_live_missing, provider.missing.toInt())
                        .takeIf { provider.missing > 0 },
                    stringResource(Res.string.usenet_live_errors, provider.errors.toInt())
                        .takeIf { provider.errors > 0 },
                    provider.firstByteMs?.let { stringResource(Res.string.usenet_live_first_byte, it.toInt()) },
                )
                Text(
                    text = parts.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = labelColor,
                )
            }
        }
    }
}

@Composable
private fun MonitorRow(label: String, value: String, labelColor: Color, valueColor: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = labelColor,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = valueColor,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
