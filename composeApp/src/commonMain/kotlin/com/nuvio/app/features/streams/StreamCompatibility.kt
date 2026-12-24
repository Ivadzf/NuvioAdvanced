package com.nuvio.app.features.streams

import com.nuvio.app.features.diagnostics.CodecSupportState
import com.nuvio.app.features.diagnostics.DiagVideoCodec
import com.nuvio.app.features.diagnostics.VideoCodecSupport
import com.nuvio.app.features.diagnostics.readVideoCodecSupport

// Selo de compatibilidade no card da fonte (ideia do AOTV que o Davi
// lembrou, com a base de codecs da aba de diagnostico): marca quando a
// fonte declaradamente nao roda bem neste aparelho. Selo so com prova dos
// dois lados — codec/resolucao declarados no cartao E suporte real medido
// do decoder. Sem declaracao ou sem medicao, sem selo (nada de chutar).

internal enum class StreamCompatibility {
    /** Sem prova de problema: nenhum selo. */
    NONE,

    /** Roda, mas pesado: so software ou acima do teto de hardware. */
    HEAVY,

    /** Codec declarado sem decoder no aparelho. */
    WONT_PLAY,
}

internal object DeviceCodecSupportCache {
    val support: List<VideoCodecSupport> by lazy {
        runCatching { readVideoCodecSupport() }.getOrDefault(emptyList())
    }
}

internal fun StreamItem.compatibility(
    info: SmartStreamInfo = SmartStreamQuality.cached(this),
    support: List<VideoCodecSupport> = DeviceCodecSupportCache.support,
): StreamCompatibility {
    if (support.isEmpty()) return StreamCompatibility.NONE
    val text = listOfNotNull(name, title, description)
        .plus(badges.map { it.name })
        .joinToString(" ")
        .lowercase()
    return evaluateCompatibility(info, text, support)
}

internal fun evaluateCompatibility(
    info: SmartStreamInfo,
    declaredText: String,
    support: List<VideoCodecSupport>,
): StreamCompatibility {
    val text = declaredText.lowercase()
    val lines = info.effectiveLines
    val tenBit = TEN_BIT.containsMatchIn(text)

    var result = StreamCompatibility.NONE
    fun raise(candidate: StreamCompatibility) {
        if (candidate.ordinal > result.ordinal) result = candidate
    }

    // Dolby Vision sem decoder: costuma cair pra base HDR10 ou cores
    // erradas (perfil 5), nao e "nao roda" — e "vai pesar/estranhar".
    if (info.hdr == SmartHdr.DOLBY_VISION) {
        val dv = support.firstOrNull { it.codec == DiagVideoCodec.DOLBY_VISION }
        if (dv != null && dv.state == CodecSupportState.UNSUPPORTED) {
            raise(StreamCompatibility.HEAVY)
        }
    }

    val declaredCodec = when {
        info.codec == SmartCodec.HEVC ->
            if (tenBit || info.hdr != null) DiagVideoCodec.HEVC10 else DiagVideoCodec.HEVC
        info.codec == SmartCodec.AV1 ->
            if (tenBit || info.hdr != null) DiagVideoCodec.AV1_10 else DiagVideoCodec.AV1
        info.codec == SmartCodec.H264 -> DiagVideoCodec.H264
        VP9.containsMatchIn(text) ->
            if (tenBit || info.hdr != null) DiagVideoCodec.VP9_10 else DiagVideoCodec.VP9
        MPEG2.containsMatchIn(text) -> DiagVideoCodec.MPEG2
        VC1.containsMatchIn(text) -> DiagVideoCodec.VC1
        else -> null
    } ?: return result

    val codecSupport = support.firstOrNull { it.codec == declaredCodec }
        ?: return result
    when (codecSupport.state) {
        CodecSupportState.UNSUPPORTED -> raise(StreamCompatibility.WONT_PLAY)
        CodecSupportState.SOFTWARE -> {
            // H.264 por software em SD/720p e tranquilo; o resto pesa.
            if (declaredCodec != DiagVideoCodec.H264 || (lines ?: 0) >= 1080) {
                raise(StreamCompatibility.HEAVY)
            }
        }
        CodecSupportState.HARDWARE -> {
            val ceiling = codecSupport.maxLines
            if (lines != null && ceiling != null && lines > ceiling) {
                raise(StreamCompatibility.HEAVY)
            }
        }
        CodecSupportState.UNKNOWN -> Unit
    }
    return result
}

private val TEN_BIT = Regex("""(?<![a-z0-9])(10[ -]?bit|main ?10)(?![a-z0-9])""")
private val VP9 = Regex("""(?<![a-z0-9])vp9(?![a-z0-9])""")
private val MPEG2 = Regex("""(?<![a-z0-9])(mpeg[ -]?2|mp2v)(?![a-z0-9])""")
private val VC1 = Regex("""(?<![a-z0-9])(vc[ -]?1|wmv3)(?![a-z0-9])""")
