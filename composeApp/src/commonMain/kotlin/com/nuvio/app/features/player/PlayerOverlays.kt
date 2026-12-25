package com.nuvio.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.nuvioTypeScale
import com.nuvio.app.features.settings.rememberDiagnosticsReportText
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_player_episode_code_full
import nuvio.composeapp.generated.resources.compose_player_go_back
import nuvio.composeapp.generated.resources.compose_player_playback_error
import nuvio.composeapp.generated.resources.compose_player_youre_watching
import nuvio.composeapp.generated.resources.player_error_copy_device_report
import nuvio.composeapp.generated.resources.player_error_copy_log
import nuvio.composeapp.generated.resources.player_error_device_report_copied
import nuvio.composeapp.generated.resources.player_error_log_copied
import nuvio.composeapp.generated.resources.player_error_both_engines_failed
import nuvio.composeapp.generated.resources.player_error_try_other_engine
import nuvio.composeapp.generated.resources.player_error_why_addon_no_stream
import nuvio.composeapp.generated.resources.player_error_why_codec
import nuvio.composeapp.generated.resources.player_error_why_http_expired
import nuvio.composeapp.generated.resources.player_error_why_http_forbidden
import nuvio.composeapp.generated.resources.player_error_why_http_forbidden_headers
import nuvio.composeapp.generated.resources.player_error_why_http_not_found
import nuvio.composeapp.generated.resources.player_error_why_http_other
import nuvio.composeapp.generated.resources.player_error_why_http_rate_limited
import nuvio.composeapp.generated.resources.player_error_why_http_server
import nuvio.composeapp.generated.resources.player_error_why_invalid_content
import nuvio.composeapp.generated.resources.player_error_why_network
import nuvio.composeapp.generated.resources.player_error_why_protocol
import nuvio.composeapp.generated.resources.player_error_why_title
import nuvio.composeapp.generated.resources.player_error_why_unknown
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.max
import com.nuvio.app.core.ui.glass.ambientLiquidGlass
import com.nuvio.app.core.i18n.localizedEpisodeTitle

internal enum class GestureFeedbackIcon {
    Speed,
    Brightness,
    Volume,
    VolumeMuted,
    SeekForward,
    SeekBackward,
    VideoZoom,
}

internal data class GestureFeedbackState(
    val message: String? = null,
    val messageRes: StringResource? = null,
    val messageArgs: List<Any> = emptyList(),
    val icon: GestureFeedbackIcon = GestureFeedbackIcon.Speed,
    val isDanger: Boolean = false,
    val secondaryMessage: String? = null,
    val secondaryMessageRes: StringResource? = null,
    val secondaryMessageArgs: List<Any> = emptyList(),
    val secondaryMessageColor: Color? = null,
    val level: Float? = null,
)


@Composable
internal fun GestureFeedbackPill(
    feedback: GestureFeedbackState,
    modifier: Modifier = Modifier,
) {
    val backgroundColor = if (feedback.isDanger) {
        Color(0xFF5D1F1F).copy(alpha = 0.88f)
    } else {
        Color.Black.copy(alpha = 0.75f)
    }
    val iconBackgroundColor = if (feedback.isDanger) {
        Color(0xFFFF8A80).copy(alpha = 0.22f)
    } else {
        Color.White.copy(alpha = 0.15f)
    }
    val icon = when (feedback.icon) {
        GestureFeedbackIcon.Speed -> Icons.Rounded.Speed
        GestureFeedbackIcon.Brightness -> Icons.Rounded.Brightness6
        GestureFeedbackIcon.Volume -> Icons.AutoMirrored.Rounded.VolumeUp
        GestureFeedbackIcon.VolumeMuted -> Icons.AutoMirrored.Rounded.VolumeOff
        GestureFeedbackIcon.SeekForward -> Icons.Rounded.FastForward
        GestureFeedbackIcon.SeekBackward -> Icons.Rounded.FastRewind
        GestureFeedbackIcon.VideoZoom -> Icons.Rounded.ZoomOutMap
    }
    val iconTint = if (feedback.isDanger) Color(0xFFFFC1C1) else Color.White
    val messageText = feedback.messageRes?.let { resource ->
        stringResource(resource, *feedback.messageArgs.toTypedArray())
    } ?: feedback.message.orEmpty()
    val secondaryMessageText = feedback.secondaryMessageRes?.let { resource ->
        stringResource(resource, *feedback.secondaryMessageArgs.toTypedArray())
    } ?: feedback.secondaryMessage

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .ambientLiquidGlass(
                shape = RoundedCornerShape(24.dp),
                tint = backgroundColor.copy(alpha = backgroundColor.alpha * 0.7f),
                fallback = backgroundColor,
                blurRadius = 16.dp,
                refractionHeight = 10.dp,
                refractionAmount = 14.dp,
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(iconBackgroundColor),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = messageText,
            style = MaterialTheme.nuvioTypeScale.bodyLg.copy(fontWeight = FontWeight.SemiBold),
            color = Color.White,
        )
        secondaryMessageText?.let { secondaryMessage ->
            Text(
                text = secondaryMessage,
                style = MaterialTheme.nuvioTypeScale.bodyMd.copy(fontWeight = FontWeight.SemiBold),
                color = feedback.secondaryMessageColor ?: Color.White.copy(alpha = 0.92f),
            )
        }
    }
}

@Composable
internal fun PauseMetadataOverlay(
    title: String,
    logo: String?,
    isEpisode: Boolean,
    seasonNumber: Int?,
    episodeNumber: Int?,
    episodeTitle: String?,
    pauseDescription: String?,
    providerName: String,
    metrics: PlayerLayoutMetrics,
    horizontalSafePadding: Dp,
    modifier: Modifier = Modifier,
) {
    var logoLoadError by remember(logo) { mutableStateOf(false) }
    val logoUrl = logo?.takeIf { it.isNotBlank() }

    BoxWithConstraints(
        modifier = modifier
            .background(
                Brush.horizontalGradient(
                    colors = listOf(
                        Color.Black.copy(alpha = 0.85f),
                        Color.Black.copy(alpha = 0.45f),
                        Color.Transparent,
                    ),
                ),
            ),
    ) {
        val compactHeight = maxHeight < 420.dp
        val veryCompactHeight = maxHeight < 340.dp
        val topPadding = if (compactHeight) 24.dp else 40.dp
        val bottomPadding = when {
            veryCompactHeight -> 24.dp
            compactHeight -> 40.dp
            else -> 120.dp
        }
        val logoHeight = when {
            veryCompactHeight -> 48.dp
            compactHeight -> 64.dp
            else -> 96.dp
        }
        val titleFontScale = if (compactHeight) 1.35f else 1.8f
        val descriptionStyle = if (compactHeight) {
            MaterialTheme.nuvioTypeScale.bodyMd.copy(lineHeight = 20.sp)
        } else {
            MaterialTheme.nuvioTypeScale.bodyLg.copy(lineHeight = 24.sp)
        }
        val descriptionMaxLines = if (compactHeight) 2 else 3
        val descriptionWidthFraction = if (compactHeight) 0.82f else 0.62f

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = horizontalSafePadding + metrics.horizontalPadding,
                    end = horizontalSafePadding + metrics.horizontalPadding,
                    top = topPadding,
                    bottom = bottomPadding,
                ),
            verticalArrangement = Arrangement.Bottom,
        ) {
            Text(
                text = stringResource(Res.string.compose_player_youre_watching),
                style = MaterialTheme.nuvioTypeScale.bodyLg,
                color = Color(0xFFB8B8B8),
            )
            androidx.compose.foundation.layout.Spacer(modifier = Modifier.height(if (compactHeight) 8.dp else 12.dp))

            if (logoUrl != null && !logoLoadError) {
                AsyncImage(
                    model = logoUrl,
                    contentDescription = title,
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.BottomStart,
                    modifier = Modifier.height(logoHeight),
                    onError = { logoLoadError = true },
                )
            } else {
                Text(
                    text = title,
                    style = MaterialTheme.nuvioTypeScale.displayMd.copy(
                        fontSize = max(metrics.titleSize.value * titleFontScale, 32f).sp,
                        fontWeight = FontWeight.ExtraBold,
                    ),
                    color = Color.White,
                    maxLines = if (compactHeight) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            val episodeInfo = if (isEpisode && seasonNumber != null && episodeNumber != null) {
                stringResource(Res.string.compose_player_episode_code_full, seasonNumber, episodeNumber)
            } else {
                providerName
            }

            Text(
                text = episodeInfo,
                style = MaterialTheme.nuvioTypeScale.bodyLg,
                color = Color(0xFFCCCCCC),
                modifier = Modifier.padding(top = if (compactHeight) 6.dp else 8.dp),
            )

            if (!episodeTitle.isNullOrBlank()) {
                Text(
                    text = localizedEpisodeTitle(episodeTitle, episodeNumber) ?: episodeTitle,
                    style = MaterialTheme.nuvioTypeScale.titleLg,
                    color = Color.White,
                    maxLines = if (compactHeight) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = if (compactHeight) 8.dp else 12.dp),
                )
            }

            if (!pauseDescription.isNullOrBlank()) {
                Text(
                    text = pauseDescription,
                    style = descriptionStyle,
                    color = Color(0xFFD6D6D6),
                    softWrap = true,
                    textAlign = TextAlign.Start,
                    maxLines = descriptionMaxLines,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(top = if (compactHeight) 10.dp else 16.dp)
                        .fillMaxWidth(descriptionWidthFraction),
                )
            }
        }
    }
}

@Composable
internal fun ErrorModal(
    message: String,
    explanation: PlayerErrorExplanation? = null,
    retryEngine: AndroidPlaybackEngine? = null,
    bothEnginesFailed: Boolean = false,
    onRetryOtherEngine: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.9f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 32.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(Res.string.compose_player_playback_error),
                style = MaterialTheme.nuvioTypeScale.displaySm.copy(fontWeight = FontWeight.Bold),
                color = Color.White,
                textAlign = TextAlign.Center,
            )
            // Frente 3: primeira leitura e a simples ("Por que falhou?"),
            // so com evidencia; a mensagem tecnica crua do motor vem
            // depois, menor, sem sumir.
            if (explanation != null) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(Res.string.player_error_why_title),
                        style = MaterialTheme.nuvioTypeScale.bodyLg.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = playerErrorExplanationText(explanation),
                        style = MaterialTheme.nuvioTypeScale.bodyLg.copy(lineHeight = 24.sp),
                        color = Color.White.copy(alpha = 0.88f),
                        textAlign = TextAlign.Center,
                    )
                    if (bothEnginesFailed) {
                        Text(
                            text = stringResource(Res.string.player_error_both_engines_failed),
                            style = MaterialTheme.nuvioTypeScale.bodyLg.copy(lineHeight = 24.sp),
                            color = Color.White.copy(alpha = 0.88f),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            Text(
                text = message,
                style = MaterialTheme.nuvioTypeScale.bodyMd.copy(lineHeight = 20.sp),
                color = Color.White.copy(alpha = 0.55f),
                textAlign = TextAlign.Center,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            val diagnosticsReport = rememberDiagnosticsReportText()
            val clipboardManager = LocalClipboardManager.current
            val reportCopiedMessage = stringResource(Res.string.player_error_device_report_copied)
            val logsCopiedMessage = stringResource(Res.string.player_error_log_copied)
            // Troca manual de motor na mesma fonte/posicao, quando o outro
            // motor pode abrir e ainda nao falhou nela. Sem botao em cast,
            // protocolo que o outro nao abre ou os dois ja falhados.
            if (retryEngine != null) {
                Surface(
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .widthIn(min = 180.dp, max = 300.dp)
                        .clickable(onClick = onRetryOtherEngine),
                    color = MaterialTheme.colorScheme.primary,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(
                        text = stringResource(
                            Res.string.player_error_try_other_engine,
                            retryEngine.label,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp, horizontal = 16.dp),
                        style = MaterialTheme.nuvioTypeScale.bodyLg.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onPrimary,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            // Copiar log do erro em destaque (recorte redigido ao redor
            // do ultimo erro + o erro exibido no fim, cabendo numa
            // mensagem; o completo fica nas configuracoes); relatorio
            // do aparelho depois, discreto.
            Surface(
                modifier = Modifier
                    .padding(top = 4.dp)
                    .widthIn(min = 180.dp, max = 260.dp)
                    .clickable {
                        clipboardManager.setText(
                            AnnotatedString(
                                InAppLogger.dumpForError() +
                                    "\n[Erro exibido] " + InAppLogger.redact(message) + "\n",
                            ),
                        )
                        NuvioToastController.show(logsCopiedMessage)
                    },
                color = if (retryEngine != null) {
                    Color.White.copy(alpha = 0.14f)
                } else {
                    MaterialTheme.colorScheme.primary
                },
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(
                    text = stringResource(Res.string.player_error_copy_log),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    style = MaterialTheme.nuvioTypeScale.bodyLg.copy(fontWeight = FontWeight.Bold),
                    color = if (retryEngine != null) {
                        Color.White
                    } else {
                        MaterialTheme.colorScheme.onPrimary
                    },
                    textAlign = TextAlign.Center,
                )
            }
            if (diagnosticsReport != null) {
                Surface(
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .widthIn(min = 180.dp, max = 260.dp)
                        .clickable {
                            clipboardManager.setText(AnnotatedString(diagnosticsReport))
                            NuvioToastController.show(reportCopiedMessage)
                        },
                    color = Color.White.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(
                        text = stringResource(Res.string.player_error_copy_device_report),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        style = MaterialTheme.nuvioTypeScale.bodyLg.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            Surface(
                modifier = Modifier
                    .padding(top = 4.dp)
                    .widthIn(min = 180.dp, max = 260.dp)
                    .clickable(onClick = onDismiss),
                color = Color.White.copy(alpha = 0.14f),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(
                    text = stringResource(Res.string.compose_player_go_back),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    style = MaterialTheme.nuvioTypeScale.bodyLg.copy(fontWeight = FontWeight.Bold),
                    color = Color.White,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** Texto simples da causa, so com a evidencia que a classificacao achou. */
@Composable
private fun playerErrorExplanationText(explanation: PlayerErrorExplanation): String =
    when (explanation.cause) {
        PlayerErrorCause.HttpForbidden ->
            stringResource(Res.string.player_error_why_http_forbidden)
        PlayerErrorCause.HttpForbiddenWithHeaders ->
            stringResource(Res.string.player_error_why_http_forbidden_headers)
        PlayerErrorCause.HttpNotFound ->
            stringResource(Res.string.player_error_why_http_not_found)
        PlayerErrorCause.HttpExpired ->
            stringResource(Res.string.player_error_why_http_expired, explanation.httpStatus ?: 401)
        PlayerErrorCause.HttpRateLimited ->
            stringResource(Res.string.player_error_why_http_rate_limited)
        PlayerErrorCause.HttpServerError ->
            stringResource(Res.string.player_error_why_http_server, explanation.httpStatus ?: 500)
        PlayerErrorCause.HttpOther ->
            stringResource(Res.string.player_error_why_http_other, explanation.httpStatus ?: 400)
        PlayerErrorCause.DeviceCodec ->
            stringResource(Res.string.player_error_why_codec)
        PlayerErrorCause.UnsupportedProtocol ->
            stringResource(Res.string.player_error_why_protocol, explanation.protocol.orEmpty())
        PlayerErrorCause.AddonNoStream ->
            stringResource(Res.string.player_error_why_addon_no_stream)
        PlayerErrorCause.Network ->
            stringResource(Res.string.player_error_why_network)
        PlayerErrorCause.InvalidContent ->
            stringResource(Res.string.player_error_why_invalid_content)
        PlayerErrorCause.Unknown ->
            stringResource(Res.string.player_error_why_unknown)
    }
