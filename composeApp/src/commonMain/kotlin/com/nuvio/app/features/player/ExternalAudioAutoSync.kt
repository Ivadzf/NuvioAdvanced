package com.nuvio.app.features.player

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.features.autosync.EmbeddedSubtitleTimelineLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * Sincronia automática do som de outra fonte (Frente 2 do JOTV, 2026-12-24).
 *
 * Comportamento adaptado do JOTV (LucasR0cha/JOTV-Android, Apache-2.0): ao
 * escolher o som de outra fonte, primeiro tenta a legenda embutida dos dois
 * arquivos (mesma legenda = deslocamento sai dos horários das falas, sem
 * ouvir nada); senão ouve trechos dos dois áudios fora do playback e
 * correlaciona os envelopes de energia. Só devolve deslocamento com certeza:
 * legenda com casamento dominante, ou correlação forte com margem e duas
 * metades independentes concordando. Sem certeza devolve null e quem chamou
 * não mexe no atraso — nunca chuta.
 *
 * Convenção: [ExternalAudioSyncResult.shiftMs] é quanto os eventos do arquivo
 * de áudio estão deslocados em relação ao arquivo de vídeo (positivo = o som
 * acontece depois no arquivo dele). O atraso a aplicar no player é o inverso.
 */
internal data class ExternalAudioSyncResult(
    val shiftMs: Long,
    val viaEmbeddedSubtitles: Boolean,
)

/** Trecho de envelope de energia: RMS por quadro de [ENVELOPE_FRAME_MS]. */
internal data class AudioEnvelopeSegment(
    val startMs: Long,
    val frames: FloatArray,
) {
    override fun equals(other: Any?): Boolean =
        other is AudioEnvelopeSegment && startMs == other.startMs && frames.contentEquals(other.frames)

    override fun hashCode(): Int = 31 * startMs.hashCode() + frames.contentHashCode()
}

internal const val ENVELOPE_FRAME_MS = 32L

/**
 * Ouve os trechos [spotsMs] (cada um de [spotMs]) do áudio de [url] fora do
 * playback e devolve os envelopes. Null quando a plataforma não sabe ouvir
 * (iOS) ou a fonte não abre/seek não funciona. Cancelamento via coroutine:
 * a implementação Android consulta o job entre amostras.
 */
internal expect suspend fun sampleAudioEnvelopes(
    url: String,
    headers: Map<String, String>,
    spotsMs: List<Long>,
    spotMs: Long,
): List<AudioEnvelopeSegment>?

/**
 * Mede o deslocamento entre o arquivo de vídeo e o arquivo que fornece o som.
 * Roda em segundo plano; [positionMs]/[durationMs] só escolhem onde ouvir.
 */
internal suspend fun measureExternalAudioShift(
    videoUrl: String,
    videoHeaders: Map<String, String>,
    audioUrl: String,
    audioHeaders: Map<String, String>,
    positionMs: Long,
    durationMs: Long,
): ExternalAudioSyncResult? {
    // 1) Atalho da legenda embutida dos dois arquivos.
    val subtitleShift = runCatching {
        withTimeoutOrNull(SUBTITLE_SHORTCUT_TIMEOUT_MS) {
            coroutineScope {
                val videoTimeline = async { EmbeddedSubtitleTimelineLoader.load(videoUrl, videoHeaders) }
                val audioTimeline = async { EmbeddedSubtitleTimelineLoader.load(audioUrl, audioHeaders) }
                val videoTracks = videoTimeline.await()?.tracks.orEmpty()
                val audioTracks = audioTimeline.await()?.tracks.orEmpty()
                embeddedSubtitleShiftMs(
                    videoTracks.map { track -> track.cues.map { it.startTimeMs } },
                    audioTracks.map { track -> track.cues.map { it.startTimeMs } },
                )
            }
        }
    }.onFailure { if (it is CancellationException) throw it }.getOrNull()
    if (subtitleShift != null) {
        InAppLogger.info("Player/AudioSync", "embedded subtitles shiftMs=$subtitleShift")
        return ExternalAudioSyncResult(shiftMs = subtitleShift, viaEmbeddedSubtitles = true)
    }

    // 2) Ouvir os dois áudios e correlacionar os envelopes.
    val spots = envelopeSpotsMs(positionMs, durationMs)
    if (spots.size < 2) return null
    val envelopes = runCatching {
        withTimeoutOrNull(ENVELOPE_TIMEOUT_MS) {
            coroutineScope {
                val video = async { sampleAudioEnvelopes(videoUrl, videoHeaders, spots, ENVELOPE_SPOT_MS) }
                val audio = async { sampleAudioEnvelopes(audioUrl, audioHeaders, spots, ENVELOPE_SPOT_MS) }
                val videoSegments = video.await()
                val audioSegments = audio.await()
                if (videoSegments.isNullOrEmpty() || audioSegments.isNullOrEmpty()) {
                    null
                } else {
                    correlateEnvelopeShiftMs(videoSegments, audioSegments)
                }
            }
        }
    }.onFailure { if (it is CancellationException) throw it }.getOrNull()
    InAppLogger.info("Player/AudioSync", "envelope shiftMs=${envelopes ?: "uncertain"} spots=$spots")
    return envelopes?.let { ExternalAudioSyncResult(shiftMs = it, viaEmbeddedSubtitles = false) }
}

/** Onde ouvir: trechos à frente da posição, sem passar do fim conhecido. */
internal fun envelopeSpotsMs(positionMs: Long, durationMs: Long): List<Long> {
    val first = (positionMs + ENVELOPE_FIRST_SPOT_AHEAD_MS).coerceAtLeast(0L)
    val spots = (0 until ENVELOPE_SPOT_COUNT).map { first + it * ENVELOPE_SPOT_GAP_MS }
    if (durationMs <= 0L) return spots
    val usable = spots.filter { it + ENVELOPE_SPOT_MS / 2 < durationMs }
    if (usable.size >= 2) return usable
    // Perto do fim: ouve trechos anteriores em vez de desistir.
    val back = (0 until ENVELOPE_SPOT_COUNT)
        .map { durationMs - ENVELOPE_SPOT_MS - it * ENVELOPE_SPOT_GAP_MS }
        .filter { it >= 0L }
        .sorted()
    return back.ifEmpty { usable }
}

/**
 * Deslocamento pela legenda embutida: para cada par de faixas, histograma das
 * diferenças de início de fala. Só aceita casamento dominante (a mesma
 * legenda nos dois arquivos): muitos pares no mesmo deslocamento, bem acima
 * do segundo melhor, resíduo pequeno. Devolve audioStart - videoStart.
 */
internal fun embeddedSubtitleShiftMs(
    videoTracks: List<List<Long>>,
    audioTracks: List<List<Long>>,
): Long? {
    var best: CueMatch? = null
    for (videoCues in videoTracks.take(MAX_SUBTITLE_TRACKS)) {
        if (videoCues.size < MIN_SUBTITLE_CUES) continue
        for (audioCues in audioTracks.take(MAX_SUBTITLE_TRACKS)) {
            if (audioCues.size < MIN_SUBTITLE_CUES) continue
            val match = matchCueStarts(videoCues, audioCues) ?: continue
            if (best == null || match.matched > best.matched) best = match
        }
    }
    return best?.shiftMs
}

private data class CueMatch(val shiftMs: Long, val matched: Int)

private fun matchCueStarts(videoCues: List<Long>, audioCues: List<Long>): CueMatch? {
    val video = videoCues.sorted().take(MAX_SUBTITLE_CUES)
    val audio = audioCues.sorted().take(MAX_SUBTITLE_CUES)
    // Histograma das diferenças dentro da janela de busca.
    val bins = HashMap<Long, Int>()
    var audioIndex = 0
    for (videoStart in video) {
        while (audioIndex < audio.size && audio[audioIndex] < videoStart - MAX_SHIFT_MS) audioIndex++
        var scan = audioIndex
        while (scan < audio.size && audio[scan] <= videoStart + MAX_SHIFT_MS) {
            val diff = audio[scan] - videoStart
            val bin = diff.floorDiv(CUE_BIN_MS)
            bins[bin] = (bins[bin] ?: 0) + 1
            scan++
        }
    }
    val ranked = bins.entries.sortedByDescending { it.value }
    val top = ranked.firstOrNull() ?: return null
    val second = ranked.firstOrNull { abs(it.key - top.key) * CUE_BIN_MS >= DISTINCT_SHIFT_MS }?.value ?: 0
    val needed = maxOf(MIN_MATCHED_CUES, (minOf(video.size, audio.size) * MIN_MATCHED_FRACTION).toInt())
    if (top.value < needed || top.value < second * 2) return null

    // Refina: mediana das diferenças perto do bin vencedor, com resíduo pequeno.
    val center = top.key * CUE_BIN_MS + CUE_BIN_MS / 2
    val diffs = ArrayList<Long>()
    audioIndex = 0
    for (videoStart in video) {
        while (audioIndex < audio.size && audio[audioIndex] < videoStart + center - CUE_REFINE_WINDOW_MS) {
            audioIndex++
        }
        var scan = audioIndex
        while (scan < audio.size && audio[scan] <= videoStart + center + CUE_REFINE_WINDOW_MS) {
            diffs += audio[scan] - videoStart
            scan++
        }
    }
    if (diffs.size < needed) return null
    val sorted = diffs.sorted()
    val median = sorted[sorted.size / 2]
    val residuals = sorted.map { abs(it - median) }.sorted()
    val medianResidual = residuals[residuals.size / 2]
    if (medianResidual > MAX_CUE_RESIDUAL_MS) return null
    return CueMatch(shiftMs = median, matched = diffs.size)
}

/**
 * Deslocamento pela correlação dos envelopes de energia (ataques em log).
 * Exige pico forte, margem sobre o segundo pico distante e as duas metades
 * dos trechos concordando — o "duas respostas iguais" do JOTV. Devolve o lag
 * do áudio em relação ao vídeo (audio[t] ≈ video[t - lag]).
 */
internal fun correlateEnvelopeShiftMs(
    videoSegments: List<AudioEnvelopeSegment>,
    audioSegments: List<AudioEnvelopeSegment>,
): Long? {
    val video = onsetEnvelope(videoSegments)
    val audio = onsetEnvelope(audioSegments)
    if (video.isEmpty() || audio.isEmpty()) return null
    val overall = bestCorrelationLag(video, audio) ?: return null
    if (overall.correlation < MIN_CORRELATION) return null
    if (overall.correlation - overall.secondCorrelation < MIN_CORRELATION_MARGIN) return null

    // Duas metades independentes (trechos pares/ímpares) têm que concordar.
    val videoHalves = splitSegments(videoSegments)
    val audioHalves = splitSegments(audioSegments)
    if (videoHalves.size < 2 || audioHalves.size < 2) return null
    for (half in 0..1) {
        val halfBest = bestCorrelationLag(onsetEnvelope(videoHalves[half]), onsetEnvelope(audioHalves[half]))
            ?: return null
        if (halfBest.correlation < MIN_HALF_CORRELATION) return null
        if (abs(halfBest.lagFrames - overall.lagFrames) * ENVELOPE_FRAME_MS > MAX_HALF_DISAGREEMENT_MS) {
            return null
        }
    }
    return overall.lagFrames * ENVELOPE_FRAME_MS
}

private fun splitSegments(segments: List<AudioEnvelopeSegment>): List<List<AudioEnvelopeSegment>> {
    if (segments.size < 2) return listOf(segments)
    val sorted = segments.sortedBy { it.startMs }
    return listOf(
        sorted.filterIndexed { index, _ -> index % 2 == 0 },
        sorted.filterIndexed { index, _ -> index % 2 == 1 },
    )
}

/** Envelope de ataques indexado por quadro absoluto: log-RMS e sua subida. */
private fun onsetEnvelope(segments: List<AudioEnvelopeSegment>): Map<Int, Float> {
    val out = HashMap<Int, Float>()
    for (segment in segments) {
        val startFrame = (segment.startMs / ENVELOPE_FRAME_MS).toInt()
        var previous = Float.NaN
        for ((index, rms) in segment.frames.withIndex()) {
            if (rms.isNaN() || rms < 0f) {
                previous = Float.NaN
                continue
            }
            val level = ln(1f + rms * ENVELOPE_GAIN)
            val onset = if (previous.isNaN()) level else maxOf(0f, level - previous) + level * LEVEL_WEIGHT
            out[startFrame + index] = onset
            previous = level
        }
    }
    return out
}

private data class LagResult(val lagFrames: Int, val correlation: Double, val secondCorrelation: Double)

private fun bestCorrelationLag(video: Map<Int, Float>, audio: Map<Int, Float>): LagResult? {
    if (video.size < MIN_ENVELOPE_FRAMES || audio.size < MIN_ENVELOPE_FRAMES) return null
    val maxLagFrames = (MAX_SHIFT_MS / ENVELOPE_FRAME_MS).toInt()
    val correlations = DoubleArray(2 * maxLagFrames + 1) { Double.NaN }
    for (lag in -maxLagFrames..maxLagFrames) {
        correlations[lag + maxLagFrames] = pearsonAtLag(video, audio, lag)
    }
    var bestLag = 0
    var best = Double.NEGATIVE_INFINITY
    for ((index, correlation) in correlations.withIndex()) {
        if (!correlation.isNaN() && correlation > best) {
            best = correlation
            bestLag = index - maxLagFrames
        }
    }
    if (best == Double.NEGATIVE_INFINITY) return null
    val distinctFrames = (DISTINCT_SHIFT_MS / ENVELOPE_FRAME_MS).toInt()
    var second = 0.0
    for ((index, correlation) in correlations.withIndex()) {
        val lag = index - maxLagFrames
        if (abs(lag - bestLag) >= distinctFrames && !correlation.isNaN() && correlation > second) {
            second = correlation
        }
    }
    return LagResult(lagFrames = bestLag, correlation = best, secondCorrelation = second)
}

/** Correlação de Pearson entre video[t] e audio[t + lag] nos quadros comuns. */
private fun pearsonAtLag(video: Map<Int, Float>, audio: Map<Int, Float>, lagFrames: Int): Double {
    var count = 0
    var sumVideo = 0.0
    var sumAudio = 0.0
    var sumVideoSq = 0.0
    var sumAudioSq = 0.0
    var sumProduct = 0.0
    // Itera pelo mapa menor.
    if (video.size <= audio.size) {
        for ((frame, value) in video) {
            val other = audio[frame + lagFrames] ?: continue
            count++
            sumVideo += value
            sumAudio += other
            sumVideoSq += value * value
            sumAudioSq += other * other
            sumProduct += value * other
        }
    } else {
        for ((frame, value) in audio) {
            val other = video[frame - lagFrames] ?: continue
            count++
            sumVideo += other
            sumAudio += value
            sumVideoSq += other * other
            sumAudioSq += value * value
            sumProduct += other * value
        }
    }
    if (count < MIN_OVERLAP_FRAMES) return Double.NaN
    val numerator = count * sumProduct - sumVideo * sumAudio
    val denominator = sqrt(
        (count * sumVideoSq - sumVideo * sumVideo) * (count * sumAudioSq - sumAudio * sumAudio),
    )
    if (denominator <= 0.0 || denominator.isNaN()) return Double.NaN
    return numerator / denominator
}

private const val SUBTITLE_SHORTCUT_TIMEOUT_MS = 20_000L
private const val ENVELOPE_TIMEOUT_MS = 180_000L
private const val ENVELOPE_SPOT_MS = 20_000L
private const val ENVELOPE_SPOT_COUNT = 4
private const val ENVELOPE_SPOT_GAP_MS = 60_000L
private const val ENVELOPE_FIRST_SPOT_AHEAD_MS = 10_000L

/** Maior deslocamento que a sincronia tenta corrigir (logo de abertura etc.). */
private const val MAX_SHIFT_MS = 60_000L
private const val DISTINCT_SHIFT_MS = 1_000L

private const val MAX_SUBTITLE_TRACKS = 8
private const val MIN_SUBTITLE_CUES = 20
private const val MAX_SUBTITLE_CUES = 4_000
private const val CUE_BIN_MS = 50L
private const val CUE_REFINE_WINDOW_MS = 150L
private const val MIN_MATCHED_CUES = 12
private const val MIN_MATCHED_FRACTION = 0.35
private const val MAX_CUE_RESIDUAL_MS = 60L

private const val ENVELOPE_GAIN = 40f
private const val LEVEL_WEIGHT = 0.25f
private const val MIN_ENVELOPE_FRAMES = 300
private const val MIN_OVERLAP_FRAMES = 300
private const val MIN_CORRELATION = 0.5
private const val MIN_HALF_CORRELATION = 0.45
private const val MIN_CORRELATION_MARGIN = 0.08
private const val MAX_HALF_DISAGREEMENT_MS = 64L

/** Atraso a aplicar a partir do deslocamento medido, arredondado p/ 10 ms. */
internal fun audioDelayForShiftMs(shiftMs: Long): Int =
    (-shiftMs / 10.0).roundToLong().times(10L)
        .coerceIn(AUDIO_DELAY_MIN_MS.toLong(), AUDIO_DELAY_MAX_MS.toLong())
        .toInt()
