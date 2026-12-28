@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.player

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.net.Uri
import android.view.Display
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SniffFailure
import androidx.media3.extractor.TrackOutput
import com.nuvio.app.core.logging.InAppLogger
import java.io.EOFException
import kotlin.math.max

// Dolby Vision perfil 7 -> 8.1 (2026-12-28, go do Davi, codigo 10107).
//
// O perfil 7 (remux de UHD Blu-ray) traz camada base HDR10, camada de
// aprimoramento (EL) e o RPU (metadados) num HEVC so. Muita TV/aparelho
// com Dolby Vision so decodifica o perfil 8.1: a mesma camada base com
// RPU e sem EL. Com o interruptor ligado (por perfil, padrao desligado)
// e so em fonte progressiva (MKV/MP4 pelo extractor), a faixa dvhe/dvh1
// perfil 7 e reetiquetada como perfil 8 no mesmo nivel e cada amostra
// Annex B e reescrita antes do decoder: a EL (NAL tipo 63) sai e o RPU
// (NAL tipo 62) vira RPU de 8.1. O video nunca e decodificado nem
// re-codificado aqui; mudam so algumas centenas de bytes por quadro.
//
// Adaptado do DvRpu/DvFallback do MKCinema (Dee Lavish,
// https://github.com/itbelikethatbruh/MKCinema), projeto sob a GNU
// General Public License v3 com termos adicionais da secao 7; este
// arquivo e baseado em parte nesse trabalho, reescrito em Kotlin e
// modificado em dezembro de 2026 (credito tambem no NOTICE.md). A
// reescrita do RPU segue a conversao "mode 2" do dovi_tool
// (https://github.com/quietvoid/dovi_tool, MIT License, Copyright (c)
// quietvoid): o cabecalho diz "sem residual", os parametros NLQ (da EL)
// saem, as matrizes de cor viram as do perfil 8.1 e, com EL completa
// (FEL), as curvas de reshaping viram identidade (foram feitas p/ base
// + EL juntas); EL minima (MEL) mantem as curvas. Os metadados de tela
// (L1, L2, L5, L6, niveis CM v4.0...) sao copiados bit a bit.
//
// Diferenca de desenho p/ o MKCinema: la a reescrita e no renderer
// (MediaCodecVideoRenderer); aqui e num wrapper de extractor, porque a
// factory de renderers do Advanced e compartilhada com libass/ASS e
// reconstruir o renderer de video perderia tunneling/mapDV7/etc.
//
// Gate honesto, decidido no formato da faixa:
// - tela mostra DV e decoder aceita perfil 7 no nivel: toca o DV real,
//   sem converter (converter perderia a FEL a toa);
// - tela mostra DV e decoder aceita perfil 8 no nivel: converte;
// - senao: cai p/ HEVC (mesmo rotulo do fallback DV7->HEVC), porque o
//   interruptor ligado pede p/ nao travar em aparelho sem DV8.
// Se um RPU nao converte (CRC errado, forma nao reconhecida, amostra
// nao Annex B), a EL nao e descartada no escuro: a faixa volta a HEVC
// no meio do fluxo (novo formato p/ o mesmo TrackOutput, o decoder
// reinicia na posicao) e as amostras seguintes passam intactas.

/** Estado da conversao da fonte atual, lido pela info de reproducao. */
internal class Dv81ConversionState {
    @Volatile var converting: Boolean = false
    @Volatile var fellBackToHevc: Boolean = false
    @Volatile var convertedSamples: Long = 0L
    @Volatile var droppedEnhancementLayers: Long = 0L
}

internal class Dv81ExtractorsFactory(
    private val delegate: ExtractorsFactory,
    private val context: Context,
    private val state: Dv81ConversionState,
) : ExtractorsFactory {
    override fun createExtractors(): Array<Extractor> = wrap(delegate.createExtractors())

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        wrap(delegate.createExtractors(uri, responseHeaders))

    private fun wrap(extractors: Array<Extractor>): Array<Extractor> =
        Array<Extractor>(extractors.size) { index ->
            Dv81Extractor(extractors[index], context, state)
        }
}

private class Dv81Extractor(
    private val delegate: Extractor,
    private val context: Context,
    private val state: Dv81ConversionState,
) : RewrappableExtractor {
    override val wrappedExtractor: Extractor get() = delegate

    override fun rewrap(inner: Extractor): Extractor = Dv81Extractor(inner, context, state)

    private val trackOutputs = mutableListOf<Dv81TrackOutput>()

    override fun sniff(input: ExtractorInput): Boolean = delegate.sniff(input)

    override fun getSniffFailureDetails(): List<SniffFailure> = delegate.getSniffFailureDetails()

    override fun init(output: ExtractorOutput) {
        delegate.init(Dv81ExtractorOutput(output, context, state, trackOutputs))
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int =
        delegate.read(input, seekPosition)

    override fun seek(position: Long, timeUs: Long) {
        // Amostra parcial bufferizada e do ponto antigo; o extractor
        // recomeca a escrever do ponto novo.
        trackOutputs.forEach { trackOutput -> trackOutput.clearBuffered() }
        delegate.seek(position, timeUs)
    }

    override fun release() = delegate.release()

    override fun getUnderlyingImplementation(): Extractor = delegate.getUnderlyingImplementation()
}

private class Dv81ExtractorOutput(
    private val delegate: ExtractorOutput,
    private val context: Context,
    private val state: Dv81ConversionState,
    private val trackOutputs: MutableList<Dv81TrackOutput>,
) : ExtractorOutput {
    private val videoTracks = mutableMapOf<Int, TrackOutput>()

    override fun track(id: Int, type: Int): TrackOutput {
        val output = delegate.track(id, type)
        if (type != C.TRACK_TYPE_VIDEO) return output
        return videoTracks.getOrPut(id) {
            Dv81TrackOutput(output, context, state).also { trackOutput ->
                trackOutputs += trackOutput
            }
        }
    }

    override fun endTracks() = delegate.endTracks()

    override fun seekMap(seekMap: SeekMap) = delegate.seekMap(seekMap)
}

private enum class Dv81TrackMode { PASS, CONVERT, HEVC_FALLBACK }

private class Dv81TrackOutput(
    private val delegate: TrackOutput,
    private val context: Context,
    private val state: Dv81ConversionState,
) : TrackOutput {
    private var mode: Dv81TrackMode = Dv81TrackMode.PASS
    private var sourceFormat: Format? = null
    private var buffered = ByteArray(0)
    private var start = 0
    private var end = 0

    fun clearBuffered() {
        start = 0
        end = 0
    }

    override fun durationUs(durationUs: Long) = delegate.durationUs(durationUs)

    override fun format(format: Format) {
        sourceFormat = format
        if (mode == Dv81TrackMode.HEVC_FALLBACK) {
            // Ja caiu p/ HEVC nesta faixa (RPU nao converteu): seek ou
            // reinicio do extractor nao tenta converter de novo.
            delegate.format(hevcFallbackFormat(format))
            return
        }
        val convertedCodecs = dv7CodecsTo81(format.codecs)
        if (format.sampleMimeType != MimeTypes.VIDEO_DOLBY_VISION || convertedCodecs == null) {
            mode = Dv81TrackMode.PASS
            state.converting = false
            delegate.format(format)
            return
        }
        if (format.drmInitData != null) {
            // Amostra cifrada nao da p/ reescrever; caminho atual intacto.
            InAppLogger.info("Player/Android", "DV 7->8.1: faixa com DRM, sem converter")
            mode = Dv81TrackMode.PASS
            delegate.format(format)
            return
        }
        val levelId = dvLevelId(format.codecs)
        val screenDv = displaySupportsDolbyVision(context)
        when {
            screenDv && decoderSupportsDvProfile(
                profile = CodecProfileLevel.DolbyVisionProfileDvheDtb,
                levelId = levelId,
                width = format.width,
                height = format.height,
            ) -> {
                InAppLogger.info(
                    "Player/Android",
                    "DV 7->8.1: decoder aceita perfil 7 (${format.codecs}), DV real sem converter",
                )
                mode = Dv81TrackMode.PASS
                state.converting = false
                delegate.format(format)
            }
            screenDv && decoderSupportsDvProfile(
                profile = CodecProfileLevel.DolbyVisionProfileDvheSt,
                levelId = levelId,
                width = format.width,
                height = format.height,
            ) -> {
                InAppLogger.info(
                    "Player/Android",
                    "DV 7->8.1: convertendo ${format.codecs} -> $convertedCodecs",
                )
                mode = Dv81TrackMode.CONVERT
                state.converting = true
                delegate.format(format.buildUpon().setCodecs(convertedCodecs).build())
            }
            else -> {
                InAppLogger.info(
                    "Player/Android",
                    "DV 7->8.1: sem decoder/tela perfil 8 (telaDV=$screenDv ${format.codecs}), HEVC",
                )
                mode = Dv81TrackMode.HEVC_FALLBACK
                state.converting = false
                state.fellBackToHevc = true
                delegate.format(hevcFallbackFormat(format))
            }
        }
    }

    override fun sampleData(
        input: DataReader,
        length: Int,
        allowEndOfInput: Boolean,
        sampleDataPart: Int,
    ): Int {
        if (mode != Dv81TrackMode.CONVERT) {
            return delegate.sampleData(input, length, allowEndOfInput, sampleDataPart)
        }
        val bytes = ByteArray(length)
        val read = input.read(bytes, 0, length)
        if (read == C.RESULT_END_OF_INPUT) {
            return if (allowEndOfInput) C.RESULT_END_OF_INPUT else throw EOFException()
        }
        if (read > 0) append(bytes, 0, read)
        return read
    }

    override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
        if (mode != Dv81TrackMode.CONVERT) {
            delegate.sampleData(data, length, sampleDataPart)
            return
        }
        append(data.data, data.position, length)
        data.setPosition(data.position + length)
    }

    override fun sampleMetadata(
        timeUs: Long,
        flags: Int,
        size: Int,
        offset: Int,
        cryptoData: TrackOutput.CryptoData?,
    ) {
        if (mode != Dv81TrackMode.CONVERT) {
            delegate.sampleMetadata(timeUs, flags, size, offset, cryptoData)
            return
        }
        val sampleStart = end - offset - size
        if (size < 0 || offset < 0 || sampleStart != start || sampleStart + size > end) {
            // Buffer dessincronizado do extractor: nao inventa amostra.
            // Volta p/ HEVC com o que esta bufferizado, na ordem.
            fallBackToHevc("buffer dessincronizado size=$size offset=$offset buffered=${end - start}")
            flushBuffered()
            delegate.sampleMetadata(timeUs, flags, size, offset, cryptoData)
            return
        }
        val sample = buffered.copyOfRange(sampleStart, sampleStart + size)
        // Bytes depois da amostra sao da proxima; ficam retidos.
        val retainedStart = sampleStart + size
        val retained = end - retainedStart
        if (retained > 0) {
            buffered.copyInto(buffered, 0, retainedStart, end)
        }
        start = 0
        end = retained
        if (cryptoData != null) {
            fallBackToHevc("amostra cifrada")
            forwardSample(sample)
            flushBuffered()
            delegate.sampleMetadata(timeUs, flags, size, offset, cryptoData)
            return
        }
        when (val result = DvRpu81.rewriteSample(sample)) {
            is DvRpu81.SampleResult.Converted -> {
                state.convertedSamples += 1
                state.droppedEnhancementLayers += result.droppedEnhancementLayers
                forwardSample(result.bytes)
                delegate.sampleMetadata(timeUs, flags, result.bytes.size, 0, cryptoData)
            }
            DvRpu81.SampleResult.Passthrough -> {
                forwardSample(sample)
                delegate.sampleMetadata(timeUs, flags, size, 0, cryptoData)
            }
            is DvRpu81.SampleResult.Unconvertible -> {
                fallBackToHevc(result.reason)
                forwardSample(sample)
                flushBuffered()
                delegate.sampleMetadata(timeUs, flags, size, offset, cryptoData)
            }
        }
    }

    private fun fallBackToHevc(reason: String) {
        if (mode == Dv81TrackMode.HEVC_FALLBACK) return
        mode = Dv81TrackMode.HEVC_FALLBACK
        state.converting = false
        state.fellBackToHevc = true
        InAppLogger.info(
            "Player/Android",
            "DV 7->8.1: RPU nao converteu ($reason), faixa volta p/ HEVC " +
                "apos ${state.convertedSamples} amostras convertidas",
        )
        sourceFormat?.let { format -> delegate.format(hevcFallbackFormat(format)) }
    }

    private fun forwardSample(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        delegate.sampleData(ParsableByteArray(bytes), bytes.size, TrackOutput.SAMPLE_DATA_PART_MAIN)
    }

    private fun flushBuffered() {
        if (end > start) {
            val rest = buffered.copyOfRange(start, end)
            forwardSample(rest)
        }
        clearBuffered()
    }

    private fun append(data: ByteArray, offset: Int, length: Int) {
        if (length <= 0) return
        val retained = end - start
        val required = retained + length
        if (buffered.size - end < length) {
            buffered.copyInto(buffered, 0, start, end)
            start = 0
            end = retained
            if (buffered.size < required) {
                buffered = buffered.copyOf(max(required, max(buffered.size * 2, 256 * 1024)))
            }
        }
        data.copyInto(buffered, end, offset, offset + length)
        end += length
    }
}

/** Mesmo rotulo do fallback DV7->HEVC: HEVC sem codecs, o decoder le a cor do fluxo. */
private fun hevcFallbackFormat(format: Format): Format =
    format.buildUpon()
        .setSampleMimeType(MimeTypes.VIDEO_H265)
        .setCodecs(null)
        .build()

/** "dvhe.07.06" -> "dvhe.08.06" (mesmo nivel); null se nao e perfil 7. */
internal fun dv7CodecsTo81(codecs: String?): String? {
    if (codecs == null) return null
    val match = DV7_CODECS_REGEX.matchEntire(codecs.trim().lowercase()) ?: return null
    return "${match.groupValues[1]}.08.${match.groupValues[2]}"
}

/** Nivel do codecs "dvhe.07.LL" como id (1..12), ou null. */
internal fun dvLevelId(codecs: String?): Int? {
    if (codecs == null) return null
    val match = DV_CODECS_REGEX.matchEntire(codecs.trim().lowercase()) ?: return null
    return match.groupValues[2].toIntOrNull()
}

private val DV7_CODECS_REGEX = Regex("""(dvhe|dvh1)\.07\.(\d\d)""")
private val DV_CODECS_REGEX = Regex("""(dvhe|dvh1)\.(\d\d)\.(\d\d)""")

/**
 * Tela mostra Dolby Vision. Caps ausente (Android nao sabe dizer) vale
 * como sim, igual ao MKCinema; caps presente sem DV na lista e nao.
 */
internal fun displaySupportsDolbyVision(context: Context): Boolean = runCatching {
    val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
    val display = displayManager?.getDisplay(Display.DEFAULT_DISPLAY) ?: return@runCatching true
    @Suppress("DEPRECATION")
    val caps = display.hdrCapabilities ?: return@runCatching true
    caps.supportedHdrTypes.contains(Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION)
}.getOrDefault(true)

/**
 * Algum decoder de Dolby Vision declara [profile] em nivel >= [levelId]
 * (e aceita o tamanho, quando conhecido). Constantes de nivel do
 * Android em ordem crescente de id: 01 hd24 .. 06 uhd24 .. 09 uhd60.
 */
internal fun decoderSupportsDvProfile(
    profile: Int,
    levelId: Int?,
    width: Int,
    height: Int,
): Boolean = runCatching {
    val requiredLevel = levelId?.let { id -> DV_LEVEL_CONSTANTS.getOrNull(id - 1) }
    MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
        if (info.isEncoder) return@any false
        val type = info.supportedTypes.firstOrNull { supportedType ->
            supportedType.equals(MimeTypes.VIDEO_DOLBY_VISION, ignoreCase = true)
        } ?: return@any false
        val capabilities = runCatching { info.getCapabilitiesForType(type) }.getOrNull()
            ?: return@any false
        val profileOk = capabilities.profileLevels.any { profileLevel ->
            profileLevel.profile == profile &&
                (requiredLevel == null || profileLevel.level >= requiredLevel)
        }
        if (!profileOk) return@any false
        if (width <= 0 || height <= 0) return@any true
        val videoCapabilities = capabilities.videoCapabilities ?: return@any true
        runCatching { videoCapabilities.isSizeSupported(width, height) }.getOrDefault(true)
    }
}.getOrDefault(false)

private val DV_LEVEL_CONSTANTS = listOf(
    CodecProfileLevel.DolbyVisionLevelHd24,
    CodecProfileLevel.DolbyVisionLevelHd30,
    CodecProfileLevel.DolbyVisionLevelFhd24,
    CodecProfileLevel.DolbyVisionLevelFhd30,
    CodecProfileLevel.DolbyVisionLevelFhd60,
    CodecProfileLevel.DolbyVisionLevelUhd24,
    CodecProfileLevel.DolbyVisionLevelUhd30,
    CodecProfileLevel.DolbyVisionLevelUhd48,
    CodecProfileLevel.DolbyVisionLevelUhd60,
    CodecProfileLevel.DolbyVisionLevelUhd120,
    CodecProfileLevel.DolbyVisionLevel8k30,
    CodecProfileLevel.DolbyVisionLevel8k60,
)

/**
 * Reescrita do RPU perfil 7 -> 8.1, adaptada do DvRpu do MKCinema
 * (GPL-3.0 + secao 7, modificado em dezembro de 2026), que segue o
 * mode 2 do dovi_tool (MIT, quietvoid). Ver cabecalho do arquivo.
 */
internal object DvRpu81 {

    sealed interface SampleResult {
        class Converted(
            val bytes: ByteArray,
            val convertedRpus: Int,
            val droppedEnhancementLayers: Int,
        ) : SampleResult

        /** Sem NAL de DV na amostra: passa como esta. */
        data object Passthrough : SampleResult

        /** RPU presente mas nao reconhecido: quem chama volta p/ HEVC. */
        class Unconvertible(val reason: String) : SampleResult
    }

    sealed interface RpuResult {
        class Converted(val nal: ByteArray) : RpuResult

        /** RPU ja de camada unica (forma 8.x): mantem, so a EL sai. */
        data object AlreadySingleLayer : RpuResult

        class Unconvertible(val reason: String) : RpuResult
    }

    /**
     * Uma amostra Annex B (start codes 00 00 01 / 00 00 00 01, como os
     * extractors MKV/MP4 do Media3 escrevem): EL (63) fora, RPU (62)
     * convertido, resto byte a byte.
     */
    fun rewriteSample(sample: ByteArray): SampleResult {
        val n = sample.size
        if (n < 6) return SampleResult.Passthrough
        // at[2k] = primeiro byte do cabecalho NAL, at[2k+1] = fim
        // (exclusivo, antes do proximo start code).
        val at = mutableListOf<Int>()
        var touch = false
        var i = 0
        var start = -1
        while (i + 2 < n) {
            if ((sample[i + 2].toInt() and 0xFF) > 1) {
                i += 3
                continue
            }
            if (sample[i].toInt() == 0 && sample[i + 1].toInt() == 0 && sample[i + 2].toInt() == 1) {
                if (start >= 0) {
                    at += start
                    at += if (i > 0 && sample[i - 1].toInt() == 0) i - 1 else i
                }
                start = i + 3
                i += 3
                if (start < n) {
                    val type = (sample[start].toInt() shr 1) and 0x3F
                    if (type == 62 || type == 63) touch = true
                }
            } else {
                i++
            }
        }
        if (start < 0) return SampleResult.Unconvertible("amostra nao Annex B")
        at += start
        at += n
        if (!touch) return SampleResult.Passthrough
        val out = ByteArray(n + 1024)
        var o = 0
        var converted = 0
        var dropped = 0
        var k = 0
        while (k < at.size) {
            val s = at[k]
            val e = at[k + 1]
            k += 2
            if (e <= s) continue
            val type = (sample[s].toInt() shr 1) and 0x3F
            if (type == 63) {
                dropped++
                continue
            }
            var nal: ByteArray? = null
            if (type == 62) {
                when (val result = convertRpuNal(sample, s, e)) {
                    is RpuResult.Converted -> {
                        nal = result.nal
                        converted++
                    }
                    RpuResult.AlreadySingleLayer -> converted++
                    is RpuResult.Unconvertible -> return SampleResult.Unconvertible(result.reason)
                }
            }
            val length = nal?.size ?: (e - s)
            if (o + 4 + length > out.size) {
                return SampleResult.Unconvertible("amostra convertida maior que o buffer")
            }
            out[o++] = 0
            out[o++] = 0
            out[o++] = 0
            out[o++] = 1
            if (nal != null) {
                nal.copyInto(out, o)
            } else {
                sample.copyInto(out, o, s, e)
            }
            o += length
        }
        return SampleResult.Converted(out.copyOf(o), converted, dropped)
    }

    /**
     * nal[s..e) e um NAL UNSPEC62 inteiro, com cabecalho de 2 bytes
     * (7C 01). Devolve o NAL 8.1 (cabecalho incluido, emulation
     * prevention recolocado), AlreadySingleLayer, ou o motivo de nao
     * converter. Nunca lanca.
     */
    fun convertRpuNal(nal: ByteArray, s: Int, e: Int): RpuResult {
        return try {
            if (e - s < 9 ||
                (nal[s].toInt() and 0xFF) != 0x7C ||
                (nal[s + 1].toInt() and 0xFF) != 0x01
            ) {
                return RpuResult.Unconvertible("cabecalho RPU nao 7C01")
            }
            val rbsp = unescape(nal, s + 2, e)
            var end = rbsp.size
            while (end > 0 && rbsp[end - 1].toInt() == 0) end--
            if (end < 7 || (rbsp[end - 1].toInt() and 0xFF) != 0x80 ||
                (rbsp[0].toInt() and 0xFF) != 25
            ) {
                return RpuResult.Unconvertible("RPU sem prefixo 0x19/trailer 0x80")
            }
            val crcAt = end - 5
            if (crc32(rbsp, 1, crcAt) != readU32(rbsp, crcAt)) {
                return RpuResult.Unconvertible("CRC do RPU nao confere")
            }
            when (val body = convertBody(rbsp, crcAt)) {
                is BodyResult.Converted -> {
                    val escaped = escape(body.bytes, 0, body.bytes.size)
                    val result = ByteArray(escaped.size + 2)
                    result[0] = 0x7C
                    result[1] = 0x01
                    escaped.copyInto(result, 2)
                    RpuResult.Converted(result)
                }
                BodyResult.AlreadySingleLayer -> RpuResult.AlreadySingleLayer
                is BodyResult.Unconvertible -> RpuResult.Unconvertible(body.reason)
            }
        } catch (error: RuntimeException) {
            RpuResult.Unconvertible("RPU nao reconhecido: ${error.message}")
        }
    }

    private sealed interface BodyResult {
        class Converted(val bytes: ByteArray) : BodyResult
        data object AlreadySingleLayer : BodyResult
        class Unconvertible(val reason: String) : BodyResult
    }

    /** rbsp[0..crcAt) e o RPU do prefixo 0x19 ate o CRC. */
    private fun convertBody(rbsp: ByteArray, crcAt: Int): BodyResult {
        val r = Bits(rbsp, crcAt + 5)
        val w = Writer()
        if (r.u(8) != 25) return BodyResult.Unconvertible("prefixo RPU nao 0x19")
        w.u(25, 8)

        // ---- rpu_data_header ----
        val rpuType = r.u(6)
        if (rpuType != 2) return BodyResult.Unconvertible("rpu_type=$rpuType")
        val rpuFormat = r.u(11)
        val vdrRpuProfile = r.u(4)
        val vdrRpuLevel = r.u(4)
        val seqInfo = r.bit()
        if (!seqInfo || (rpuFormat and 0x700) != 0 || vdrRpuProfile != 1 || vdrRpuLevel != 0) {
            return BodyResult.Unconvertible(
                "cabecalho RPU fora do perfil 7/8 (format=$rpuFormat profile=$vdrRpuProfile)",
            )
        }
        val chromaExplicit = r.bit()
        val coefType = r.u(2)
        val log2Denom = if (coefType == 0) r.ue() else 0L
        if (coefType != 0 || log2Denom > 23) {
            // So coeficientes fixed-point (o que todo disco usa).
            return BodyResult.Unconvertible("coef_type=$coefType log2_denom=$log2Denom")
        }
        val denomLen = log2Denom.toInt()
        val normIdc = r.u(2)
        val blFull = r.bit()
        val blDepthM8 = r.ue()
        val elDepthRaw = r.ue()
        val vdrDepthM8 = r.ue()
        val spatial = r.bit()
        val reserved3 = r.u(3)
        val elSpatial = r.bit()
        val disableResidual = r.bit()
        val dmPresent = r.bit()
        val usePrev = r.bit()
        val prevId = if (usePrev) r.ue() else 0L
        // Perfil 7 = EL com residual e VDR de 12 bits (get_dovi_profile
        // do dovi_tool). Ja camada unica (8.x) mantem o RPU como esta.
        if (!elSpatial && disableResidual && vdrDepthM8 == 4L &&
            blDepthM8 == 2L && (elDepthRaw and 0xFF) == 2L
        ) {
            return BodyResult.AlreadySingleLayer
        }
        if (!(elSpatial && !disableResidual && vdrDepthM8 == 4L)) {
            return BodyResult.Unconvertible(
                "flags RPU el_spatial=$elSpatial disable_residual=$disableResidual vdr_depth=${vdrDepthM8 + 8}",
            )
        }
        if (blDepthM8 != 2L || (elDepthRaw and 0xFF) != 2L) {
            return BodyResult.Unconvertible(
                "profundidades RPU bl=${blDepthM8 + 8} el=${(elDepthRaw and 0xFF) + 8}",
            )
        }
        val blDepth = blDepthM8.toInt() + 8
        val elDepth = (elDepthRaw and 0xFF).toInt() + 8

        w.u(rpuType.toLong(), 6)
        w.u(rpuFormat.toLong(), 11)
        w.u(vdrRpuProfile.toLong(), 4)
        w.u(vdrRpuLevel.toLong(), 4)
        w.bit(true)
        w.bit(chromaExplicit)
        w.u(coefType.toLong(), 2)
        w.ue(log2Denom)
        w.u(normIdc.toLong(), 2)
        w.bit(blFull)
        w.ue(blDepthM8)
        w.ue(elDepthRaw)
        w.ue(vdrDepthM8)
        w.bit(spatial)
        w.u(reserved3.toLong(), 3)
        // el_spatial_resampling_filter_flag = 0, disable_residual_flag = 1: perfil 8.1
        w.bit(false)
        w.bit(true)
        w.bit(dmPresent)
        w.bit(usePrev)
        if (usePrev) w.ue(prevId)

        // ---- rpu_data_mapping ----
        if (!usePrev) {
            val rpuId = r.ue()
            val mapCs = r.ue()
            val mapChroma = r.ue()
            val pivStart = r.pos
            val pieces = IntArray(3)
            for (c in 0 until 3) {
                val numPivots = r.ue()
                if (numPivots >= 8) return BodyResult.Unconvertible("num_pivots=$numPivots")
                pieces[c] = numPivots.toInt() + 1
                r.skip((numPivots.toInt() + 2) * blDepth)
            }
            val pivEnd = r.pos
            r.u(3)
            r.skip(2 * blDepth)
            r.ue()
            r.ue()
            val parStart = r.pos
            for (c in 0 until 3) {
                for (p in 0 until pieces[c]) {
                    when (val idc = r.ue()) {
                        0L -> {
                            val order = r.ue()
                            if (order > 1) return BodyResult.Unconvertible("poly_order=$order")
                            if (order == 0L && r.bit()) {
                                return BodyResult.Unconvertible("interpolacao linear no RPU")
                            }
                            for (j in 0 until order.toInt() + 2) {
                                r.se()
                                r.skip(denomLen)
                            }
                        }
                        1L -> {
                            val order = r.u(2)
                            if (order > 2) return BodyResult.Unconvertible("mmr_order=$order")
                            r.se()
                            r.skip(denomLen)
                            for (j in 0 until (order + 1) * 7) {
                                r.se()
                                r.skip(denomLen)
                            }
                        }
                        else -> return BodyResult.Unconvertible("mapping_idc=$idc")
                    }
                }
            }
            val parEnd = r.pos
            // rpu_data_nlq: MEL (tudo neutro) mantem as curvas, FEL
            // ganha curvas identidade.
            var mel = true
            for (c in 0 until 3) {
                if (r.u(elDepth) != 0) mel = false
                if (r.ue() != 1L) mel = false
                if (r.varBits(denomLen) != 0L) mel = false
                if (r.ue() != 0L) mel = false
                if (r.varBits(denomLen) != 0L) mel = false
                if (r.ue() != 0L) mel = false
                if (r.varBits(denomLen) != 0L) mel = false
            }
            w.ue(rpuId)
            w.ue(mapCs)
            w.ue(mapChroma)
            if (mel) {
                w.copy(r, pivStart, pivEnd)
            } else {
                for (c in 0 until 3) {
                    w.ue(0)
                    w.u(0, blDepth)
                    w.u(((1 shl blDepth) - 1).toLong(), blDepth)
                }
            }
            // Sem NLQ no 8.1: so num_x/y_partitions_minus1 = 0.
            w.ue(0)
            w.ue(0)
            if (mel) {
                w.copy(r, parStart, parEnd)
            } else {
                for (c in 0 until 3) {
                    // y = 0 + 1 * x
                    w.ue(0)
                    w.ue(0)
                    w.bit(false)
                    w.se(0)
                    w.u(0, denomLen)
                    w.se(1)
                    w.u(0, denomLen)
                }
            }
        }

        // ---- vdr_dm_data ----
        if (dmPresent) {
            val compressed = reserved3 == 1
            w.ue(r.ue())
            w.ue(r.ue())
            w.ue(r.ue())
            if (!compressed) {
                r.skip(9 * 16 + 3 * 32 + 9 * 16)
                for (v in YCC_TO_RGB) w.u((v and 0xFFFF).toLong(), 16)
                for (v in YCC_OFFSETS) w.u(v, 32)
                for (v in RGB_TO_LMS) w.u((v and 0xFFFF).toLong(), 16)
                var a = r.pos
                r.skip(16 + 16 + 16 + 32 + 5)
                w.copy(r, a, r.pos)
                r.u(2)
                w.u(0, 2)
                a = r.pos
                r.skip(2 + 2 + 12 + 12 + 10)
                w.copy(r, a, r.pos)
            }
            dmBlocks(r, w)
            if (r.left() >= 56) dmBlocks(r, w)
        }
        r.align()
        w.align()
        val a = r.pos
        val b = crcAt * 8
        if (b < a) return BodyResult.Unconvertible("metadados passam do CRC")
        w.copy(r, a, b)
        w.align()
        val body = w.bytes()
        val crc = crc32(body, 1, body.size)
        val out = ByteArray(body.size + 5)
        body.copyInto(out, 0)
        out[body.size] = (crc ushr 24).toByte()
        out[body.size + 1] = (crc ushr 16).toByte()
        out[body.size + 2] = (crc ushr 8).toByte()
        out[body.size + 3] = crc.toByte()
        out[body.size + 4] = 0x80.toByte()
        return BodyResult.Converted(out)
    }

    /** Lista de blocos DM (num_ext_blocks, alinhamento, blocos), copiada. */
    private fun dmBlocks(r: Bits, w: Writer) {
        val numBlocks = r.ue()
        if (numBlocks > 64) throw IllegalStateException("blocks")
        w.ue(numBlocks)
        r.align()
        w.align()
        for (k in 0 until numBlocks) {
            val length = r.ue()
            if (length > 4096) throw IllegalStateException("block")
            val level = r.u(8)
            w.ue(length)
            w.u(level.toLong(), 8)
            val a = r.pos
            r.skip(length.toInt() * 8)
            w.copy(r, a, r.pos)
        }
    }

    private val YCC_TO_RGB = intArrayOf(9574, 0, 13802, 9574, -1540, -5348, 9574, 17610, 0)
    private val YCC_OFFSETS = longArrayOf(16777216L, 134217728L, 134217728L)
    private val RGB_TO_LMS = intArrayOf(7222, 8771, 390, 2654, 12430, 1300, 0, 422, 15962)

    private class Bits(private val data: ByteArray, bytes: Int) {
        private val limit: Int = bytes * 8
        var pos: Int = 0
            private set

        fun bit(): Boolean {
            if (pos >= limit) throw IllegalStateException("eof")
            val b = ((data[pos shr 3].toInt() shr (7 - (pos and 7))) and 1) != 0
            pos++
            return b
        }

        fun u(count: Int): Int {
            var value = 0
            for (i in 0 until count) value = (value shl 1) or if (bit()) 1 else 0
            return value
        }

        fun varBits(count: Int): Long {
            var value = 0L
            for (i in 0 until count) value = (value shl 1) or if (bit()) 1L else 0L
            return value
        }

        fun ue(): Long {
            var zeros = 0
            while (!bit()) {
                zeros++
                if (zeros > 31) throw IllegalStateException("ue")
            }
            return ((1L shl zeros) - 1) + varBits(zeros)
        }

        fun se(): Long {
            val k = ue()
            return if ((k and 1L) != 0L) (k + 1) / 2 else -(k / 2)
        }

        fun skip(count: Int) {
            if (count < 0 || pos + count > limit) throw IllegalStateException("eof")
            pos += count
        }

        fun align() {
            while ((pos and 7) != 0) {
                if (bit()) throw IllegalStateException("align")
            }
        }

        fun left(): Int = limit - pos

        fun bitAt(position: Int): Boolean =
            ((data[position shr 3].toInt() shr (7 - (position and 7))) and 1) != 0
    }

    private class Writer {
        private var data = ByteArray(512)
        private var pos = 0

        fun bit(b: Boolean) {
            if ((pos shr 3) >= data.size) data = data.copyOf(data.size * 2)
            if (b) data[pos shr 3] = (data[pos shr 3].toInt() or (1 shl (7 - (pos and 7)))).toByte()
            pos++
        }

        fun u(value: Long, count: Int) {
            for (i in count - 1 downTo 0) bit(((value ushr i) and 1L) != 0L)
        }

        fun ue(value: Long) {
            val x = value + 1
            val length = 63 - java.lang.Long.numberOfLeadingZeros(x)
            for (i in 0 until length) bit(false)
            u(x, length + 1)
        }

        fun se(value: Long) = ue(if (value > 0) 2 * value - 1 else -2 * value)

        fun align() {
            while ((pos and 7) != 0) bit(false)
        }

        fun copy(r: Bits, from: Int, to: Int) {
            for (p in from until to) bit(r.bitAt(p))
        }

        fun bytes(): ByteArray = data.copyOf(pos shr 3)
    }

    private fun unescape(data: ByteArray, s: Int, e: Int): ByteArray {
        val out = ByteArray(e - s)
        var n = 0
        var zeros = 0
        for (i in s until e) {
            val b = data[i].toInt() and 0xFF
            if (zeros >= 2 && b == 3) {
                zeros = 0
                continue
            }
            out[n++] = b.toByte()
            zeros = if (b == 0) zeros + 1 else 0
        }
        return out.copyOf(n)
    }

    private fun escape(data: ByteArray, s: Int, e: Int): ByteArray {
        val out = ByteArray((e - s) * 3 / 2 + 4)
        var n = 0
        var zeros = 0
        for (i in s until e) {
            val b = data[i].toInt() and 0xFF
            if (zeros >= 2 && b <= 3) {
                out[n++] = 3
                zeros = 0
            }
            out[n++] = b.toByte()
            zeros = if (b == 0) zeros + 1 else 0
        }
        return out.copyOf(n)
    }

    private fun readU32(data: ByteArray, i: Int): Int =
        ((data[i].toInt() and 0xFF) shl 24) or
            ((data[i + 1].toInt() and 0xFF) shl 16) or
            ((data[i + 2].toInt() and 0xFF) shl 8) or
            (data[i + 3].toInt() and 0xFF)

    /** CRC-32/MPEG-2 (poly 0x04C11DB7, init tudo um, sem reflexao/xor final). */
    private val CRC_TABLE = IntArray(256) { i ->
        var c = i shl 24
        for (k in 0 until 8) {
            c = if ((c and Int.MIN_VALUE) != 0) (c shl 1) xor 0x04C11DB7 else c shl 1
        }
        c
    }

    private fun crc32(data: ByteArray, s: Int, e: Int): Int {
        var c = -1
        for (i in s until e) {
            c = (c shl 8) xor CRC_TABLE[((c ushr 24) xor data[i].toInt()) and 0xFF]
        }
        return c
    }
}
