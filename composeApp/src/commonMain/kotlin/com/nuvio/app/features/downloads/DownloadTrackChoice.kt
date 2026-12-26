package com.nuvio.app.features.downloads

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.nuvio.app.core.ui.NuvioBottomSheetActionRow
import com.nuvio.app.core.ui.NuvioBottomSheetDivider
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.dismissNuvioBottomSheet
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.addons.httpGetTextWithHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.downloads_track_audio_title
import nuvio.composeapp.generated.resources.downloads_track_choice_title
import nuvio.composeapp.generated.resources.downloads_track_default
import nuvio.composeapp.generated.resources.downloads_track_download
import nuvio.composeapp.generated.resources.downloads_track_subtitle_none
import nuvio.composeapp.generated.resources.downloads_track_subtitle_note
import nuvio.composeapp.generated.resources.downloads_track_subtitles_title
import org.jetbrains.compose.resources.stringResource

// #547: escolher audio/legenda antes de baixar.
//
// So fonte HLS declarada (.m3u8) e sondada, com os headers da propria
// fonte, antes de enfileirar. Se o master oferece mais de uma rendition
// de audio separada e/ou renditions de legenda, abre a folha de escolha
// com o padrao de hoje pre-selecionado (rendition DEFAULT de audio,
// nenhuma legenda HLS — legenda da fonte/addon continua baixando como
// sempre). Sem o que escolher, baixa direto, sem toque extra. Sonda que
// falha nao trava o download: avisa e baixa com o audio padrao, como
// hoje. A escolha viaja no item e a transferencia so aceita a faixa
// escolhida (ver ClipDownload.kt).

/** Outcome of reading a master playlist before enqueueing a download. */
internal sealed interface HlsTrackProbeResult {
    /** There is a real choice to offer. */
    data class Choice(val options: HlsDownloadTrackOptions) : HlsTrackProbeResult

    /** Nothing to decide: enqueue exactly as before. */
    data object NoChoice : HlsTrackProbeResult

    /** The playlist could not be read: warn, then enqueue as before. */
    data object Failed : HlsTrackProbeResult
}

/**
 * Reads the master playlist of an HLS source and reports whether it
 * offers an audio/subtitle choice. A media playlist (no master), a
 * single audio rendition and no subtitle rendition is [NoChoice].
 */
internal suspend fun probeHlsDownloadTracks(
    sourceUrl: String,
    sourceHeaders: Map<String, String>?,
): HlsTrackProbeResult {
    val text = try {
        withTimeoutOrNull(15_000L) {
            httpGetTextWithHeaders(
                sourceUrl.trim(),
                sanitizeRequestHeaders(sourceHeaders),
            )
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        return HlsTrackProbeResult.Failed
    } ?: return HlsTrackProbeResult.Failed
    val master = parseHlsPlaylist(text) as? HlsPlaylist.Master
        ?: return HlsTrackProbeResult.NoChoice
    val options = hlsDownloadTrackOptions(master)
    return if (options.needsChoice) {
        HlsTrackProbeResult.Choice(options)
    } else {
        HlsTrackProbeResult.NoChoice
    }
}

/** Label of one rendition: declared name, else language, never invented. */
internal fun hlsTrackLabel(name: String?, language: String?): String {
    val declaredName = name?.takeIf { it.isNotBlank() }
    val declaredLanguage = language?.takeIf { it.isNotBlank() }
    return when {
        declaredName != null && declaredLanguage != null &&
            !declaredName.contains(declaredLanguage, ignoreCase = true) ->
            "$declaredName (${declaredLanguage.uppercase()})"
        declaredName != null -> declaredName
        declaredLanguage != null -> declaredLanguage.uppercase()
        else -> "—"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadTrackChoiceSheet(
    streamLabel: String,
    options: HlsDownloadTrackOptions,
    onDismiss: () -> Unit,
    onConfirm: (audio: HlsTrackSelection?, subtitle: HlsTrackSelection?) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val coroutineScope = rememberCoroutineScope()
    // Pre-selected = today's behavior: the DEFAULT audio rendition and
    // no HLS subtitle. Confirming without touching anything downloads
    // exactly what the old flow downloaded.
    var audioIndex by remember(options) { mutableStateOf(options.defaultAudioIndex) }
    var subtitleIndex by remember(options) { mutableStateOf(-1) }
    var confirmed by remember(options) { mutableStateOf(false) }

    fun dismiss() {
        coroutineScope.launch {
            dismissNuvioBottomSheet(sheetState = sheetState, onDismiss = onDismiss)
        }
    }

    NuvioModalBottomSheet(
        onDismissRequest = { dismiss() },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = nuvioSafeBottomPadding(tokens.spacing.screenHorizontal)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = tokens.spacing.screenHorizontal,
                        vertical = NuvioTokens.Space.s14,
                    ),
                verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4),
            ) {
                Text(
                    text = stringResource(Res.string.downloads_track_choice_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = tokens.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = streamLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (options.audioRenditions.size > 1) {
                NuvioBottomSheetDivider()
                TrackChoiceSectionTitle(
                    stringResource(Res.string.downloads_track_audio_title),
                )
                options.audioRenditions.forEachIndexed { index, rendition ->
                    val label = hlsTrackLabel(rendition.name, rendition.language)
                    NuvioBottomSheetActionRow(
                        title = if (index == options.defaultAudioIndex) {
                            stringResource(Res.string.downloads_track_default, label)
                        } else {
                            label
                        },
                        selected = index == audioIndex,
                        trailingContent = if (index == audioIndex) {
                            {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = tokens.colors.accent,
                                )
                            }
                        } else {
                            null
                        },
                        onClick = { audioIndex = index },
                    )
                }
            }

            if (options.subtitleRenditions.isNotEmpty()) {
                NuvioBottomSheetDivider()
                TrackChoiceSectionTitle(
                    stringResource(Res.string.downloads_track_subtitles_title),
                )
                NuvioBottomSheetActionRow(
                    title = stringResource(Res.string.downloads_track_subtitle_none),
                    selected = subtitleIndex < 0,
                    trailingContent = if (subtitleIndex < 0) {
                        {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = tokens.colors.accent,
                            )
                        }
                    } else {
                        null
                    },
                    onClick = { subtitleIndex = -1 },
                )
                options.subtitleRenditions.forEachIndexed { index, rendition ->
                    NuvioBottomSheetActionRow(
                        title = hlsTrackLabel(rendition.name, rendition.language),
                        selected = index == subtitleIndex,
                        trailingContent = if (index == subtitleIndex) {
                            {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = tokens.colors.accent,
                                )
                            }
                        } else {
                            null
                        },
                        onClick = { subtitleIndex = index },
                    )
                }
                Text(
                    text = stringResource(Res.string.downloads_track_subtitle_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.textMuted,
                    modifier = Modifier.padding(
                        horizontal = tokens.spacing.screenHorizontal,
                        vertical = NuvioTokens.Space.s8,
                    ),
                )
            }

            NuvioBottomSheetDivider()
            NuvioBottomSheetActionRow(
                icon = Icons.Rounded.Download,
                title = stringResource(Res.string.downloads_track_download),
                onClick = {
                    if (confirmed) return@NuvioBottomSheetActionRow
                    confirmed = true
                    onConfirm(
                        // Confirming the pre-selected default audio
                        // stores no selection at all: the download
                        // keeps today's exact behavior, muxed fallback
                        // included. Only a different audio pins a track.
                        options.audioSelections.getOrNull(audioIndex)
                            ?.takeIf {
                                options.audioRenditions.size > 1 &&
                                    audioIndex != options.defaultAudioIndex
                            },
                        options.subtitleSelections.getOrNull(subtitleIndex),
                    )
                    dismiss()
                },
            )
        }
    }
}

@Composable
private fun TrackChoiceSectionTitle(title: String) {
    val tokens = MaterialTheme.nuvio
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = tokens.colors.textSecondary,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(
            horizontal = tokens.spacing.screenHorizontal,
            vertical = NuvioTokens.Space.s8,
        ),
    )
}
