@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SniffFailure
import androidx.media3.extractor.TrackOutput
import java.util.Locale

/**
 * Toca AV1 cujo container traz configuracao Dolby Vision de outro codec.
 *
 * Alguns releases AV1 vem marcados como Dolby Vision profile 8, que e HEVC,
 * em vez de profile 10. O extractor confia nessa marca acima do codec da
 * faixa, entao as amostras AV1 vao pro decoder Dolby Vision baseado em
 * HEVC, que pode descartar todas sem erro e deixar o player em buffer pra
 * sempre. Uma faixa assim e reportada como o AV1 que ela e; a camada base
 * toca sem os metadados Dolby Vision.
 * Adaptado do Enhanced (PR #584, merge cb56588), sem cherry-pick.
 */
internal class MislabeledDolbyVisionExtractorsFactory(
    private val delegate: ExtractorsFactory,
) : ExtractorsFactory {
    override fun createExtractors(): Array<Extractor> = wrap(delegate.createExtractors())

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        wrap(delegate.createExtractors(uri, responseHeaders))

    private fun wrap(extractors: Array<Extractor>): Array<Extractor> =
        Array(extractors.size) { index -> MislabeledDolbyVisionExtractor(extractors[index]) }
}

private class MislabeledDolbyVisionExtractor(
    private val delegate: Extractor,
) : RewrappableExtractor {
    override val wrappedExtractor: Extractor get() = delegate
    override fun rewrap(inner: Extractor): Extractor = MislabeledDolbyVisionExtractor(inner)

    override fun sniff(input: ExtractorInput): Boolean = delegate.sniff(input)

    override fun getSniffFailureDetails(): List<SniffFailure> = delegate.sniffFailureDetails

    override fun init(output: ExtractorOutput) = delegate.init(
        object : ExtractorOutput by output {
            private val videoOutputs = HashMap<Int, TrackOutput>()

            override fun track(id: Int, type: Int): TrackOutput {
                val track = output.track(id, type)
                if (type != C.TRACK_TYPE_VIDEO) return track
                return videoOutputs.getOrPut(id) { MislabeledDolbyVisionTrackOutput(track) }
            }
        },
    )

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int = delegate.read(input, seekPosition)

    override fun seek(position: Long, timeUs: Long) = delegate.seek(position, timeUs)

    override fun release() = delegate.release()

    override fun getUnderlyingImplementation(): Extractor = delegate.underlyingImplementation
}

private class MislabeledDolbyVisionTrackOutput(
    private val delegate: TrackOutput,
) : TrackOutput by delegate {
    override fun format(format: Format) = delegate.format(format.withAv1InsteadOfMislabeledDolbyVision())
}

/** Este formato como AV1 quando ele alega Dolby Vision em outro codec mas esta montado com configuracao AV1. */
internal fun Format.withAv1InsteadOfMislabeledDolbyVision(): Format {
    if (sampleMimeType != MimeTypes.VIDEO_DOLBY_VISION) return this
    // Profile 10 e Dolby Vision sobre AV1, marcado corretamente.
    if (codecs?.startsWith("dav1", ignoreCase = true) == true) return this
    val av1Codecs = initializationData.firstOrNull()?.let(::av1CodecsFromConfiguration) ?: return this
    return buildUpon()
        .setSampleMimeType(MimeTypes.VIDEO_AV1)
        .setCodecs(av1Codecs)
        .build()
}

/**
 * A string de codecs `av01.P.LLT.DD` de um AV1CodecConfigurationRecord, ou
 * null pra qualquer outra coisa. Dados de inicializacao HEVC e AVC comecam
 * com byte zero (Annex B), nunca com o marcador 0x81.
 */
internal fun av1CodecsFromConfiguration(configuration: ByteArray): String? {
    if (configuration.size < AV1_CONFIGURATION_SIZE || configuration[0].toInt() and 0xFF != AV1_MARKER_AND_VERSION) {
        return null
    }
    val profileAndLevel = configuration[1].toInt() and 0xFF
    val flags = configuration[2].toInt() and 0xFF
    val profile = profileAndLevel shr 5
    val level = profileAndLevel and 0x1F
    val tier = if (flags and 0x80 != 0) 'H' else 'M'
    val highBitDepth = flags and 0x40 != 0
    val twelveBit = flags and 0x20 != 0
    val bitDepth = if (!highBitDepth) 8 else if (profile == 2 && twelveBit) 12 else 10
    return String.format(Locale.US, "av01.%d.%02d%c.%02d", profile, level, tier, bitDepth)
}

private const val AV1_CONFIGURATION_SIZE = 4
private const val AV1_MARKER_AND_VERSION = 0x81
