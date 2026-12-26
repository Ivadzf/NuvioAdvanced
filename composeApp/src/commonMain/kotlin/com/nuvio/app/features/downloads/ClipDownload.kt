package com.nuvio.app.features.downloads

import kotlinx.serialization.Serializable

// Frente 1 (2026-12-26): baixar trecho do player VOD.
//
// Um trecho e um DownloadItem comum (mesma fila, lista, progresso,
// pausar/cancelar/apagar e gate de armazenamento dos downloads), com
// clipStartMs/clipEndMs preenchidos. O corte nunca re-encoda:
// - HLS: baixa so os segmentos que cobrem o intervalo e concatena
//   (init segment incluido quando a playlist declara EXT-X-MAP);
// - arquivo direto (MP4/MKV/...): copia as amostras entre os keyframes
//   mais proximos no Android (MediaExtractor + MediaMuxer).
// A precisao real e a do segmento/keyframe: o inicio pode cair alguns
// segundos antes do marcado e o fim alguns segundos depois. Os tempos
// reais ficam em clipActualStartMs/clipActualEndMs e aparecem na lista.
//
// Audio em faixa separada (EXT-X-MEDIA TYPE=AUDIO, ex. VinTV): baixa a
// variante de video e a rendition de audio e junta os dois num MP4 sem
// re-encodar (copia de amostras no Android), no trecho e no download
// completo. Codec que o MP4 nao copia (AC3/EAC3/DTS/Opus/VP9...) falha
// com aviso claro; se houver variante com audio embutido, ela e o
// reserva antes de desistir.
//
// Escolha de faixa (#547): quando o master oferece mais de uma rendition
// de audio separada e/ou renditions de legenda, a pessoa escolhe antes de
// baixar; a escolha viaja no item (grupo+nome+idioma+posicao no grupo) e
// o plano so aceita a faixa escolhida — se ela sumir da playlist, se o
// codec nao copiar ou se a legenda escolhida nao baixar, o download falha
// com aviso claro em vez de concluir mudo ou com outra faixa. Sem escolha
// (batch/Smart Downloads/trecho), o comportamento e o de sempre: rendition
// DEFAULT, senao AUTOSELECT, senao a primeira, com reserva muxada.
//
// Fora, com aviso claro no painel: torrent/P2P, DRM (ClearKey/Widevine,
// HLS cifrado EXT-X-KEY), DASH, audio de outra fonte (o trecho sairia
// com o audio errado) e TV ao vivo (frente separada).

/** Shortest clip the panel accepts; below this it is almost surely a mis-tap. */
internal const val CLIP_MIN_DURATION_MS = 1_000L

internal fun isValidClipRange(startMs: Long?, endMs: Long?): Boolean =
    startMs != null && endMs != null &&
        startMs >= 0L && endMs - startMs >= CLIP_MIN_DURATION_MS

/** "01:23:45" (or "23:45" under an hour) for labels and file names. */
internal fun formatClipTime(positionMs: Long): String {
    val totalSeconds = (positionMs / 1_000L).coerceAtLeast(0L)
    val seconds = totalSeconds % 60L
    val minutes = (totalSeconds / 60L) % 60L
    val hours = totalSeconds / 3_600L
    val mm = minutes.toString().padStart(2, '0')
    val ss = seconds.toString().padStart(2, '0')
    return if (hours > 0L) "$hours:$mm:$ss" else "$mm:$ss"
}

/** File-name-safe "01-23-45" form of [formatClipTime]. */
internal fun clipTimeForFileName(positionMs: Long): String =
    formatClipTime(positionMs).replace(':', '-')

enum class ClipSourceKind {
    Hls,
    DirectFile,
    Unsupported,
}

/**
 * What a clip download can do with [sourceUrl]. Extension-based on purpose:
 * the transfer sniffs the first bytes when the extension says nothing
 * (token URLs without .m3u8), so an unknown http(s) URL is DirectFile here
 * and only fails in the transfer if it turns out to be neither.
 */
internal fun clipSourceKind(sourceUrl: String?): ClipSourceKind {
    val url = sourceUrl?.trim().orEmpty()
    if (url.isBlank()) return ClipSourceKind.Unsupported
    val lower = url.lowercase()
    if (lower.startsWith("magnet:") || lower.endsWith(".torrent") || lower.contains(".torrent?")) {
        return ClipSourceKind.Unsupported
    }
    if (lower.endsWith(".mpd") || lower.contains(".mpd?")) return ClipSourceKind.Unsupported
    if (lower.endsWith(".m3u8") || lower.contains(".m3u8?") || lower.contains(".m3u8#")) {
        return ClipSourceKind.Hls
    }
    if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("file:")) {
        return ClipSourceKind.DirectFile
    }
    return ClipSourceKind.Unsupported
}

/** Extension of the saved clip file, from the source kind (never from the URL query). */
internal fun clipFileExtension(sourceUrl: String): String =
    if (clipSourceKind(sourceUrl) == ClipSourceKind.Hls) "ts" else "mp4"

// ---------------------------------------------------------------------------
// HLS playlist parsing (pure, so the segment choice is unit-testable).
// ---------------------------------------------------------------------------

internal data class HlsVariant(
    val uri: String,
    val bandwidth: Long,
    val audioGroupId: String?,
    /** SUBTITLES group of the variant, when the master declares one. */
    val subtitlesGroupId: String? = null,
    /** Declared RESOLUTION height in lines (1080 for 1920x1080); null when undeclared. */
    val height: Int? = null,
    /** Declared CODECS list, when the master carries one. */
    val codecs: String? = null,
)

/** One EXT-X-MEDIA TYPE=AUDIO rendition of a master playlist. */
internal data class HlsAudioRendition(
    val groupId: String,
    /** Playlist URI; null means the rendition is muxed into the variant itself. */
    val uri: String?,
    val name: String?,
    val language: String?,
    val isDefault: Boolean,
    val autoselect: Boolean,
)

/** One EXT-X-MEDIA TYPE=SUBTITLES rendition of a master playlist. */
internal data class HlsSubtitleRendition(
    val groupId: String,
    /** Playlist URI; null means there is no downloadable subtitle track. */
    val uri: String?,
    val name: String?,
    val language: String?,
    val isDefault: Boolean,
    val autoselect: Boolean,
    val forced: Boolean = false,
)

/**
 * The audio/subtitle rendition the person picked before downloading
 * (#547), stored on the item. Identity is group + name + language +
 * position inside the group — never the rendition URI, whose token
 * query can rotate between the probe and the transfer. A null selection
 * on the item is the old behavior (default rendition, no HLS subtitle).
 */
@Serializable
data class HlsTrackSelection(
    val groupId: String,
    val name: String? = null,
    val language: String? = null,
    val indexInGroup: Int = 0,
) {
    /** Label for the downloads list: the declared name, else the language. */
    val displayLabel: String
        get() = name?.takeIf { it.isNotBlank() }
            ?: language?.takeIf { it.isNotBlank() }?.uppercase()
            ?: groupId
}

internal data class HlsSegment(
    val uri: String,
    val startMs: Long,
    val durationMs: Long,
    /** EXT-X-MAP init segment in effect for this segment, if any. */
    val initUri: String?,
    val initByteRange: HlsByteRange?,
    val byteRange: HlsByteRange?,
) {
    val endMs: Long get() = startMs + durationMs
}

internal data class HlsByteRange(val length: Long, val offset: Long)

internal sealed interface HlsPlaylist {
    data class Master(
        val variants: List<HlsVariant>,
        val audioRenditions: List<HlsAudioRendition> = emptyList(),
        val subtitleRenditions: List<HlsSubtitleRendition> = emptyList(),
    ) : HlsPlaylist

    data class Media(
        val segments: List<HlsSegment>,
        val isLive: Boolean,
        val isEncrypted: Boolean,
        /** EXT-X-TARGETDURATION in ms; 0 when the playlist omits it. */
        val targetDurationMs: Long = 0L,
    ) : HlsPlaylist
}

/** Parses a master or media playlist; null when the text is not HLS at all. */
internal fun parseHlsPlaylist(text: String): HlsPlaylist? {
    val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    if (lines.firstOrNull()?.startsWith("#EXTM3U") != true) return null

    val variants = mutableListOf<HlsVariant>()
    val audioRenditions = mutableListOf<HlsAudioRendition>()
    val subtitleRenditions = mutableListOf<HlsSubtitleRendition>()
    var pendingVariant: HlsVariant? = null
    val segments = mutableListOf<HlsSegment>()
    var cursorMs = 0L
    var pendingDurationMs: Long? = null
    var pendingByteRange: HlsByteRange? = null
    val lastByteRangeEndByUri = mutableMapOf<String, Long>()
    var currentInitUri: String? = null
    var currentInitByteRange: HlsByteRange? = null
    var hasEndList = false
    var isEncrypted = false
    var targetDurationMs = 0L

    for (line in lines.drop(1)) {
        when {
            line.startsWith("#EXT-X-STREAM-INF:") -> {
                val attrs = parseHlsAttributes(line.substringAfter(':'))
                pendingVariant = HlsVariant(
                    uri = "",
                    bandwidth = attrs["BANDWIDTH"]?.toLongOrNull() ?: 0L,
                    audioGroupId = attrs["AUDIO"]?.takeIf { it.isNotBlank() },
                    subtitlesGroupId = attrs["SUBTITLES"]?.takeIf { it.isNotBlank() },
                    height = attrs["RESOLUTION"]
                        ?.substringAfter('x', "")
                        ?.trim()
                        ?.toIntOrNull()
                        ?.takeIf { it > 0 },
                    codecs = attrs["CODECS"]?.takeIf { it.isNotBlank() },
                )
            }
            line.startsWith("#EXT-X-MEDIA:") -> {
                val attrs = parseHlsAttributes(line.substringAfter(':'))
                val groupId = attrs["GROUP-ID"]?.takeIf { it.isNotBlank() }
                if (groupId != null) {
                    when {
                        attrs["TYPE"]?.equals("AUDIO", ignoreCase = true) == true ->
                            audioRenditions += HlsAudioRendition(
                                groupId = groupId,
                                uri = attrs["URI"]?.takeIf { it.isNotBlank() },
                                name = attrs["NAME"]?.takeIf { it.isNotBlank() },
                                language = attrs["LANGUAGE"]?.takeIf { it.isNotBlank() },
                                isDefault = attrs["DEFAULT"]?.equals("YES", ignoreCase = true) == true,
                                autoselect = attrs["AUTOSELECT"]?.equals("YES", ignoreCase = true) == true,
                            )
                        attrs["TYPE"]?.equals("SUBTITLES", ignoreCase = true) == true ->
                            subtitleRenditions += HlsSubtitleRendition(
                                groupId = groupId,
                                uri = attrs["URI"]?.takeIf { it.isNotBlank() },
                                name = attrs["NAME"]?.takeIf { it.isNotBlank() },
                                language = attrs["LANGUAGE"]?.takeIf { it.isNotBlank() },
                                isDefault = attrs["DEFAULT"]?.equals("YES", ignoreCase = true) == true,
                                autoselect = attrs["AUTOSELECT"]?.equals("YES", ignoreCase = true) == true,
                                forced = attrs["FORCED"]?.equals("YES", ignoreCase = true) == true,
                            )
                    }
                }
            }
            line.startsWith("#EXT-X-MAP:") -> {
                val attrs = parseHlsAttributes(line.substringAfter(':'))
                currentInitUri = attrs["URI"]?.takeIf { it.isNotBlank() }
                currentInitByteRange = attrs["BYTERANGE"]?.let { parseHlsByteRange(it, previousEnd = 0L) }
            }
            line.startsWith("#EXT-X-KEY:") -> {
                val attrs = parseHlsAttributes(line.substringAfter(':'))
                val method = attrs["METHOD"]?.uppercase()
                if (method != null && method != "NONE") isEncrypted = true
            }
            line.startsWith("#EXT-X-BYTERANGE:") -> {
                // Offset may be omitted: it continues where the previous
                // segment of the same URI ended; resolved when the URI is known.
                val raw = line.substringAfter(':').trim()
                val length = raw.substringBefore('@').toLongOrNull()
                val offset = raw.substringAfter('@', "").toLongOrNull()
                pendingByteRange = if (length != null && length > 0L) {
                    HlsByteRange(length = length, offset = offset ?: -1L)
                } else {
                    null
                }
            }
            line.startsWith("#EXTINF:") -> {
                val seconds = line.substringAfter(':').substringBefore(',').trim().toDoubleOrNull()
                pendingDurationMs = seconds?.let { (it * 1_000.0).toLong().coerceAtLeast(0L) }
            }
            line.startsWith("#EXT-X-TARGETDURATION:") -> {
                val seconds = line.substringAfter(':').trim().toDoubleOrNull()
                if (seconds != null && seconds > 0.0) {
                    targetDurationMs = (seconds * 1_000.0).toLong()
                }
            }
            line.startsWith("#EXT-X-ENDLIST") -> hasEndList = true
            line.startsWith("#") -> Unit
            else -> {
                val variant = pendingVariant
                val durationMs = pendingDurationMs
                when {
                    variant != null -> {
                        variants += variant.copy(uri = line)
                        pendingVariant = null
                    }
                    durationMs != null -> {
                        val byteRange = pendingByteRange?.let { range ->
                            if (range.offset >= 0L) {
                                range
                            } else {
                                range.copy(offset = lastByteRangeEndByUri[line] ?: 0L)
                            }
                        }
                        if (byteRange != null) {
                            lastByteRangeEndByUri[line] = byteRange.offset + byteRange.length
                        }
                        segments += HlsSegment(
                            uri = line,
                            startMs = cursorMs,
                            durationMs = durationMs,
                            initUri = currentInitUri,
                            initByteRange = currentInitByteRange,
                            byteRange = byteRange,
                        )
                        cursorMs += durationMs
                        pendingDurationMs = null
                        pendingByteRange = null
                    }
                    else -> Unit
                }
            }
        }
    }

    return when {
        variants.isNotEmpty() -> HlsPlaylist.Master(variants, audioRenditions, subtitleRenditions)
        // A live window can momentarily list no segment; recording polls
        // again instead of treating the channel as unrecordable.
        segments.isEmpty() && targetDurationMs > 0L -> HlsPlaylist.Media(
            segments = segments,
            isLive = !hasEndList,
            isEncrypted = isEncrypted,
            targetDurationMs = targetDurationMs,
        )
        segments.isNotEmpty() -> HlsPlaylist.Media(
            segments = segments,
            isLive = !hasEndList,
            isEncrypted = isEncrypted,
            targetDurationMs = targetDurationMs,
        )
        else -> null
    }
}

/**
 * Highest-bandwidth variant whose audio is muxed in. Live recording
 * still takes only this (a recording cannot pause to mux two live
 * playlists); clip and full download use [pickHlsPlansForClip] /
 * [pickHlsPlansForDownload], which also join separate audio. Null
 * means every variant keeps audio separate.
 */
internal fun pickHlsVariantForClip(variants: List<HlsVariant>): HlsVariant? =
    variants.filter { it.audioGroupId == null }.maxByOrNull { it.bandwidth }

/**
 * Muxed-audio-only ranking kept for reference/tests; the full download
 * itself picks through [pickHlsPlansForDownload]. By default the
 * largest variant wins — the person
 * tapped that exact source. When [preferredHeight] is set (batch and
 * Smart Downloads, which already chose the source by the person's
 * preferred resolution), the smallest variant at or above it wins, else
 * the largest below it, mirroring how the batch selector picks a source;
 * variants without a declared height cannot be ranked by height, so a
 * master that declares none falls back to the largest by bandwidth.
 */
internal fun pickHlsVariantForDownload(
    variants: List<HlsVariant>,
    preferredHeight: Int?,
): HlsVariant? {
    val muxed = variants.filter { it.audioGroupId == null }
    if (muxed.isEmpty()) return null
    val preferred = preferredHeight?.takeIf { it > 0 } ?: return muxed.maxByOrNull { it.bandwidth }
    val withHeight = muxed.filter { it.height != null }
    if (withHeight.isEmpty()) return muxed.maxByOrNull { it.bandwidth }
    val atOrAbove = withHeight.filter { (it.height ?: 0) >= preferred }
    return if (atOrAbove.isNotEmpty()) {
        // Smallest height that meets the preference; bandwidth breaks ties
        // toward the better encode of that height.
        atOrAbove.minWithOrNull(
            compareBy<HlsVariant> { it.height ?: Int.MAX_VALUE }
                .thenByDescending { it.bandwidth },
        )
    } else {
        withHeight.maxWithOrNull(
            compareBy<HlsVariant> { it.height ?: 0 }
                .thenBy { it.bandwidth },
        )
    }
}

/**
 * One way to save a master playlist as a file: the video [variant] plus,
 * when its audio lives in a separate rendition, the audio rendition to
 * download and mux in. A null [audioRendition] means the audio is muxed
 * into the variant segments and plain concatenation is enough. A non-null
 * [subtitleRendition] is the subtitle track the person chose (#547): it
 * downloads alongside as a sidecar, and failing to fetch it fails the
 * download instead of completing without the chosen track.
 */
internal data class HlsDownloadPlan(
    val variant: HlsVariant,
    val audioRendition: HlsAudioRendition?,
    val subtitleRendition: HlsSubtitleRendition? = null,
) {
    val hasSeparateAudio: Boolean get() = audioRendition != null
}

/**
 * Plans for a clip, best first: the highest-bandwidth usable variant
 * (muxed or separate-audio — the quality the player would show), then
 * the best muxed variant as a fallback for when the separate audio
 * cannot be copied into an MP4 (codec) or its playlist is encrypted.
 * Empty means no variant can be saved (every variant points at an
 * audio group the master never declares) — or, with an explicit track
 * choice, that the chosen track is no longer in the playlist.
 */
internal fun pickHlsPlansForClip(
    master: HlsPlaylist.Master,
    audioSelection: HlsTrackSelection? = null,
    subtitleSelection: HlsTrackSelection? = null,
): List<HlsDownloadPlan> {
    val plans = master.usablePlans(audioSelection, subtitleSelection)
    val primary = plans.maxByOrNull { it.variant.bandwidth } ?: return emptyList()
    return listOf(primary) + muxedFallback(plans, primary, audioSelection)
}

/**
 * Plans for a full-title download, best first. Same ranking as
 * [pickHlsVariantForDownload] (largest by default; smallest at or above
 * [preferredHeight] for batch/Smart Downloads), but separate-audio
 * variants compete too, with the best muxed variant as fallback. An
 * explicit [audioSelection] restricts the plans to variants carrying
 * that exact rendition and drops the muxed fallback: falling back would
 * silently change the audio the person picked.
 */
internal fun pickHlsPlansForDownload(
    master: HlsPlaylist.Master,
    preferredHeight: Int?,
    audioSelection: HlsTrackSelection? = null,
    subtitleSelection: HlsTrackSelection? = null,
): List<HlsDownloadPlan> {
    val plans = master.usablePlans(audioSelection, subtitleSelection)
    if (plans.isEmpty()) return emptyList()
    val primary = pickPlanByHeight(plans, preferredHeight) ?: return emptyList()
    return listOf(primary) + muxedFallback(plans, primary, audioSelection)
}

private fun muxedFallback(
    plans: List<HlsDownloadPlan>,
    primary: HlsDownloadPlan,
    audioSelection: HlsTrackSelection?,
): List<HlsDownloadPlan> {
    if (audioSelection != null) return emptyList()
    if (!primary.hasSeparateAudio) return emptyList()
    val fallback = plans
        .filter { !it.hasSeparateAudio }
        .maxByOrNull { it.variant.bandwidth }
        ?: return emptyList()
    return listOf(fallback)
}

private fun pickPlanByHeight(
    plans: List<HlsDownloadPlan>,
    preferredHeight: Int?,
): HlsDownloadPlan? {
    val preferred = preferredHeight?.takeIf { it > 0 }
        ?: return plans.maxByOrNull { it.variant.bandwidth }
    val withHeight = plans.filter { it.variant.height != null }
    if (withHeight.isEmpty()) return plans.maxByOrNull { it.variant.bandwidth }
    val atOrAbove = withHeight.filter { (it.variant.height ?: 0) >= preferred }
    return if (atOrAbove.isNotEmpty()) {
        atOrAbove.minWithOrNull(
            compareBy<HlsDownloadPlan> { it.variant.height ?: Int.MAX_VALUE }
                .thenByDescending { it.variant.bandwidth },
        )
    } else {
        withHeight.maxWithOrNull(
            compareBy<HlsDownloadPlan> { it.variant.height ?: 0 }
                .thenBy { it.variant.bandwidth },
        )
    }
}

/** The rendition playback starts with: DEFAULT, else AUTOSELECT, else first. */
internal fun defaultHlsAudioRendition(
    renditions: List<HlsAudioRendition>,
): HlsAudioRendition? =
    renditions.firstOrNull { it.isDefault }
        ?: renditions.firstOrNull { it.autoselect }
        ?: renditions.firstOrNull()

/** Selection identity of an audio rendition inside its group. */
internal fun HlsAudioRendition.toTrackSelection(
    indexInGroup: Int,
): HlsTrackSelection = HlsTrackSelection(
    groupId = groupId,
    name = name,
    language = language,
    indexInGroup = indexInGroup,
)

/** Selection identity of a subtitle rendition inside its group. */
internal fun HlsSubtitleRendition.toTrackSelection(
    indexInGroup: Int,
): HlsTrackSelection = HlsTrackSelection(
    groupId = groupId,
    name = name,
    language = language,
    indexInGroup = indexInGroup,
)

private fun trackIdentityMatches(
    selection: HlsTrackSelection,
    name: String?,
    language: String?,
): Boolean {
    val nameMatches = selection.name == null || name == null ||
        selection.name.equals(name, ignoreCase = true)
    val languageMatches = selection.language == null || language == null ||
        selection.language.equals(language, ignoreCase = true)
    // At least one declared field must actually agree; a selection with
    // neither name nor language only matches by position (handled by
    // the caller through indexInGroup).
    val anyDeclared = selection.name != null || selection.language != null
    return nameMatches && languageMatches && anyDeclared
}

/**
 * Finds the rendition a [selection] points at inside one group: the
 * declared position first when its name/language still agree, else the
 * first rendition with the same name/language. Null when the chosen
 * track is gone — the caller fails clearly instead of substituting.
 */
internal fun matchHlsAudioSelection(
    groupRenditions: List<HlsAudioRendition>,
    selection: HlsTrackSelection,
): HlsAudioRendition? {
    val atIndex = groupRenditions.getOrNull(selection.indexInGroup)
    if (atIndex != null && atIndex.uri != null &&
        (trackIdentityMatches(selection, atIndex.name, atIndex.language) ||
            (selection.name == null && selection.language == null))
    ) {
        return atIndex
    }
    return groupRenditions.firstOrNull {
        it.uri != null && trackIdentityMatches(selection, it.name, it.language)
    }
}

/** Subtitle twin of [matchHlsAudioSelection]. */
internal fun matchHlsSubtitleSelection(
    groupRenditions: List<HlsSubtitleRendition>,
    selection: HlsTrackSelection,
): HlsSubtitleRendition? {
    val atIndex = groupRenditions.getOrNull(selection.indexInGroup)
    if (atIndex != null && atIndex.uri != null &&
        (trackIdentityMatches(selection, atIndex.name, atIndex.language) ||
            (selection.name == null && selection.language == null))
    ) {
        return atIndex
    }
    return groupRenditions.firstOrNull {
        it.uri != null && trackIdentityMatches(selection, it.name, it.language)
    }
}

/**
 * Every variant that can be saved, with its audio resolved:
 * - no AUDIO group, or a group whose renditions carry no URI (the
 *   rendition is muxed into the variant, per RFC 8216): concatenation;
 * - a group with URI renditions: separate audio, taking the DEFAULT
 *   rendition (the one playback starts with), else AUTOSELECT, else
 *   the first declared;
 * - an AUDIO group the master never declares: unusable — saving it
 *   could silently produce a video with no sound.
 *
 * With an explicit [audioSelection], only variants of that group whose
 * chosen rendition still exists (with a URI) are usable. With an
 * explicit [subtitleSelection], the chosen subtitle rendition must
 * exist with a URI and belong to the variant's SUBTITLES group when
 * the variant declares one; some masters omit the attribute, and then
 * the declared rendition is accepted as-is.
 */
private fun HlsPlaylist.Master.usablePlans(
    audioSelection: HlsTrackSelection?,
    subtitleSelection: HlsTrackSelection?,
): List<HlsDownloadPlan> {
    val chosenSubtitle = subtitleSelection?.let { selection ->
        matchHlsSubtitleSelection(
            subtitleRenditions.filter { it.groupId == selection.groupId },
            selection,
        )?.takeIf { it.uri != null }
    }
    if (subtitleSelection != null && chosenSubtitle == null) return emptyList()
    return variants.mapNotNull { variant ->
        if (chosenSubtitle != null &&
            variant.subtitlesGroupId != null &&
            variant.subtitlesGroupId != chosenSubtitle.groupId
        ) {
            return@mapNotNull null
        }
        val groupId = variant.audioGroupId
        if (audioSelection != null) {
            if (groupId != audioSelection.groupId) return@mapNotNull null
            val chosen = matchHlsAudioSelection(
                audioRenditions.filter { it.groupId == groupId },
                audioSelection,
            )?.takeIf { it.uri != null } ?: return@mapNotNull null
            return@mapNotNull HlsDownloadPlan(variant, chosen, chosenSubtitle)
        }
        if (groupId == null) {
            return@mapNotNull HlsDownloadPlan(variant, null, chosenSubtitle)
        }
        val renditions = audioRenditions.filter { it.groupId == groupId }
        if (renditions.isEmpty()) return@mapNotNull null
        val separate = renditions.filter { it.uri != null }
        if (separate.isEmpty()) {
            HlsDownloadPlan(variant, null, chosenSubtitle)
        } else {
            HlsDownloadPlan(variant, defaultHlsAudioRendition(separate), chosenSubtitle)
        }
    }
}

/**
 * What the pre-download picker can offer for this master (#547): the
 * separate audio renditions of the variant a manual download would
 * take, and the downloadable subtitle renditions of its SUBTITLES
 * group (or of the master's only subtitle group when the variant
 * declares none). [needsChoice] is false when there is nothing to
 * decide — one audio track and no subtitle rendition — and the
 * download then starts exactly as before, with no extra tap.
 */
internal data class HlsDownloadTrackOptions(
    val audioRenditions: List<HlsAudioRendition>,
    /** Selection identity per [audioRenditions] entry, same order. */
    val audioSelections: List<HlsTrackSelection>,
    /** Index into [audioRenditions] of the current default behavior. */
    val defaultAudioIndex: Int,
    val subtitleRenditions: List<HlsSubtitleRendition>,
    /** Selection identity per [subtitleRenditions] entry, same order. */
    val subtitleSelections: List<HlsTrackSelection>,
) {
    val needsChoice: Boolean
        get() = audioRenditions.size > 1 || subtitleRenditions.isNotEmpty()
}

internal fun hlsDownloadTrackOptions(
    master: HlsPlaylist.Master,
): HlsDownloadTrackOptions {
    val primary = pickHlsPlansForDownload(master, preferredHeight = null)
        .firstOrNull()
    val variant = primary?.variant
    // Selections carry the position inside the whole group (muxed
    // renditions included), matching how the transfer re-resolves them.
    val audioGroup = variant?.audioGroupId?.let { groupId ->
        master.audioRenditions.filter { it.groupId == groupId }
    }.orEmpty()
    val audio = audioGroup.filter { it.uri != null }
    val defaultAudio = defaultHlsAudioRendition(audio)
    val subtitleGroupId = variant?.subtitlesGroupId
        ?: master.subtitleRenditions.firstOrNull { it.uri != null }?.groupId
    val subtitleGroup = subtitleGroupId?.let { groupId ->
        master.subtitleRenditions.filter { it.groupId == groupId }
    }.orEmpty()
    val subtitles = subtitleGroup.filter { it.uri != null }
    return HlsDownloadTrackOptions(
        audioRenditions = audio,
        audioSelections = audio.map { it.toTrackSelection(audioGroup.indexOf(it)) },
        defaultAudioIndex = audio.indexOf(defaultAudio).coerceAtLeast(0),
        subtitleRenditions = subtitles,
        subtitleSelections = subtitles.map {
            it.toTrackSelection(subtitleGroup.indexOf(it))
        },
    )
}

/**
 * True when the variant's declared CODECS include one the MP4 muxer
 * cannot copy without re-encoding (AC3/EAC3/DTS/Opus/Vorbis/FLAC/VP8/
 * VP9...), so a separate-audio plan can fail — or fall back — before
 * downloading gigabytes. A denylist on purpose: an unknown codec is
 * left for the muxer itself to accept or refuse at copy time.
 */
internal fun hlsCodecsNotCopyableToMp4(codecs: String?): Boolean {
    if (codecs.isNullOrBlank()) return false
    return codecs.split(',').any { raw ->
        val codec = raw.trim().lowercase()
        codec.startsWith("ac-3") || codec.startsWith("ec-3") ||
            codec.startsWith("dts") || codec.startsWith("opus") ||
            codec.startsWith("vorbis") || codec.startsWith("flac") ||
            codec.startsWith("vp08") || codec.startsWith("vp09") ||
            codec.startsWith("theora") || codec.startsWith("mp4a.6")
    }
}

/**
 * Final file name for a separate-audio download/clip: the joined file
 * is an MP4, so the saved name (born .ts for HLS) swaps its extension
 * — playback mime, export name and export mime all follow the name.
 */
internal fun hlsMuxedFileName(fileName: String): String {
    val base = fileName.substringBeforeLast('.', fileName)
    return if (base.isBlank()) "$fileName.mp4" else "$base.mp4"
}

/** Total declared duration of a media playlist, for the saved item. */
internal val HlsPlaylist.Media.totalDurationMs: Long
    get() = segments.maxOfOrNull { it.endMs } ?: 0L

/** Segments overlapping [startMs, endMs), in playlist order. */
internal fun selectHlsSegmentsForClip(
    segments: List<HlsSegment>,
    startMs: Long,
    endMs: Long,
): List<HlsSegment> = segments.filter { segment ->
    segment.endMs > startMs && segment.startMs < endMs
}

private fun parseHlsByteRange(raw: String, previousEnd: Long): HlsByteRange? {
    val length = raw.substringBefore('@').trim().toLongOrNull() ?: return null
    if (length <= 0L) return null
    val offset = raw.substringAfter('@', "").trim().toLongOrNull() ?: previousEnd
    return HlsByteRange(length = length, offset = offset)
}

/** Attribute list of an HLS tag: KEY=value,KEY="quoted,value". */
internal fun parseHlsAttributes(raw: String): Map<String, String> {
    val attrs = mutableMapOf<String, String>()
    var index = 0
    while (index < raw.length) {
        val equals = raw.indexOf('=', index)
        if (equals < 0) break
        val key = raw.substring(index, equals).trim().uppercase()
        var valueEnd: Int
        val value: String
        if (equals + 1 < raw.length && raw[equals + 1] == '"') {
            val closing = raw.indexOf('"', equals + 2)
            valueEnd = if (closing < 0) raw.length else closing
            value = raw.substring(equals + 2, valueEnd)
            index = valueEnd + 1
            if (index < raw.length && raw[index] == ',') index += 1
        } else {
            val comma = raw.indexOf(',', equals + 1)
            valueEnd = if (comma < 0) raw.length else comma
            value = raw.substring(equals + 1, valueEnd).trim()
            index = valueEnd + 1
        }
        if (key.isNotEmpty()) attrs[key] = value
    }
    return attrs
}
