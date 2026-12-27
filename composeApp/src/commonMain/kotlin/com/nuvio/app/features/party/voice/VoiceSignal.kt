package com.nuvio.app.features.party.voice

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlin.random.Random

/**
 * Sinalização da voz no evento novo `voice` do canal Supabase que a
 * sessão já usa. Cliente antigo/fork não assina esse evento e ignora
 * por construção (provado no desenho): nunca estender enum existente
 * nem pendurar sinalização em status/state.
 *
 * Payload versionado: {v, kind, from, to, session, sdp, muted, listen_only}.
 * Sem trickle ICE na fase 1: oferta/resposta levam o SDP completo
 * (2 mensagens por par, quota do Realtime agradece).
 */
internal enum class VoiceSignalKind(val wire: String) {
    Hello("hello"),
    Bye("bye"),
    Offer("offer"),
    Answer("answer"),
    MuteState("mute-state"),
    ;

    companion object {
        fun fromWire(value: String?): VoiceSignalKind? =
            entries.firstOrNull { kind -> kind.wire == value }
    }
}

internal data class VoiceSignal(
    val kind: VoiceSignalKind,
    val from: String,
    val to: String?,
    val session: String,
    val sdp: String? = null,
    val muted: Boolean = true,
    val listenOnly: Boolean = false,
    /** Contador de tentativa do par (retry): hello novo > antigo reseta. */
    val attempt: Int = 0,
)

internal const val VOICE_SIGNAL_VERSION = 1
internal const val VOICE_SDP_MAX_CHARS = 16 * 1024
internal const val VOICE_SESSION_MAX_CHARS = 64
internal const val VOICE_RATE_LIMIT_PER_MINUTE = 30

internal fun newVoiceSessionNonce(): String {
    val high = Random.nextLong().toULong().toString(16)
    val low = Random.nextLong().toULong().toString(16)
    return "$high-$low"
}

internal fun VoiceSignal.encode(): JsonObject = buildJsonObject {
    put("v", VOICE_SIGNAL_VERSION)
    put("kind", kind.wire)
    put("from", from)
    to?.let { target -> put("to", target) }
    put("session", session)
    sdp?.let { description -> put("sdp", description) }
    put("muted", muted)
    put("listen_only", listenOnly)
    if (attempt > 0) put("attempt", attempt)
}

/**
 * Decode tolerante no formato, estrito nos limites: versão maior que a
 * conhecida, kind desconhecido, SDP acima do teto ou sessão absurda
 * viram null e são descartados sem tocar na sessão.
 */
internal fun decodeVoiceSignal(payload: JsonObject): VoiceSignal? {
    val version = (payload["v"] as? JsonPrimitive)?.intOrNull ?: return null
    if (version > VOICE_SIGNAL_VERSION) return null
    val kind = VoiceSignalKind.fromWire(payload.voiceString("kind")) ?: return null
    val from = payload.voiceString("from")?.takeIf { it.isNotBlank() } ?: return null
    val session = payload.voiceString("session")
        ?.takeIf { it.isNotBlank() && it.length <= VOICE_SESSION_MAX_CHARS }
        ?: return null
    val sdp = payload.voiceString("sdp")
    if (sdp != null && sdp.length > VOICE_SDP_MAX_CHARS) return null
    val needsSdp = when (kind) {
        VoiceSignalKind.Offer, VoiceSignalKind.Answer -> true
        VoiceSignalKind.Hello, VoiceSignalKind.Bye, VoiceSignalKind.MuteState -> false
    }
    if (needsSdp && sdp.isNullOrBlank()) return null
    return VoiceSignal(
        kind = kind,
        from = from,
        to = payload.voiceString("to"),
        session = session,
        sdp = sdp,
        muted = (payload["muted"] as? JsonPrimitive)?.booleanOrNull ?: true,
        listenOnly = (payload["listen_only"] as? JsonPrimitive)?.booleanOrNull ?: false,
        attempt = ((payload["attempt"] as? JsonPrimitive)?.intOrNull ?: 0).coerceIn(0, 10_000),
    )
}

private fun JsonObject.voiceString(key: String): String? =
    (get(key) as? JsonPrimitive)?.contentOrNull

/**
 * Validação do receptor: voz local desligada descarta tudo (custo ~zero),
 * `from` precisa ser membro atual da sala, `to` precisa ser eu ou nulo
 * (broadcast vai para todos; o endereçamento é filtro, não segredo) e
 * ninguém sinaliza para si mesmo.
 */
internal fun isVoiceSignalAcceptable(
    signal: VoiceSignal,
    selfMemberId: String,
    voiceJoined: Boolean,
    isMember: (String) -> Boolean,
): Boolean {
    if (!voiceJoined) return false
    if (signal.from == selfMemberId) return false
    if (signal.to != null && signal.to != selfMemberId) return false
    return isMember(signal.from)
}

/** Rate-limit por remetente: acima do teto, o sinal é ignorado. */
internal class VoiceSignalRateLimiter(
    private val maxPerMinute: Int = VOICE_RATE_LIMIT_PER_MINUTE,
) {
    private val hits = mutableMapOf<String, ArrayDeque<Long>>()

    fun allow(from: String, nowMs: Long): Boolean {
        val deque = hits.getOrPut(from) { ArrayDeque() }
        while (deque.isNotEmpty() && nowMs - deque.first() >= WINDOW_MS) {
            deque.removeFirst()
        }
        if (deque.size >= maxPerMinute) return false
        deque.addLast(nowMs)
        return true
    }

    fun forget(from: String) {
        hits.remove(from)
    }

    private companion object {
        const val WINDOW_MS = 60_000L
    }
}

/**
 * Remove candidatos host (IP de LAN) do SDP antes de enviar: o broadcast
 * vai para a sala inteira, então só srflx/relay viajam. Perde a conexão
 * direta na mesma LAN em alguns casos; ganho de privacidade decidido no
 * desenho. Linhas `a=candidate:... typ host ...` e o fim-de-candidatos
 * correspondente saem; o resto do SDP fica byte a byte.
 */
internal fun filterHostCandidates(sdp: String): String {
    val lines = sdp.split("\r\n", "\n")
    val kept = lines.filterNot { line ->
        line.startsWith("a=candidate:") && line.contains(" typ host")
    }
    return kept.joinToString(separator = "\r\n")
}

/**
 * Opus mono enxuto: DTX (silêncio ≈ 0 banda), FEC (perda em rede móvel)
 * e teto de bitrate médio no fmtp do Opus, se ainda não estiver lá.
 * SDP sem Opus volta intacto.
 */
internal fun tuneOpusSdp(sdp: String, maxAverageBitrateBps: Int = 24_000): String {
    val lines = sdp.split("\r\n", "\n").toMutableList()
    val opusPayload = lines.firstNotNullOfOrNull { line ->
        OPUS_RTPMAP.find(line)?.groupValues?.get(1)
    } ?: return sdp
    val fmtpPrefix = "a=fmtp:$opusPayload "
    val index = lines.indexOfFirst { line -> line.startsWith(fmtpPrefix) }
    if (index < 0) {
        val rtpmapIndex = lines.indexOfFirst { line -> OPUS_RTPMAP.containsMatchIn(line) }
        if (rtpmapIndex < 0) return sdp
        lines.add(
            rtpmapIndex + 1,
            fmtpPrefix + "minptime=10;useinbandfec=1;usedtx=1;maxaveragebitrate=$maxAverageBitrateBps",
        )
        return lines.joinToString(separator = "\r\n")
    }
    var fmtp = lines[index]
    if (!fmtp.contains("usedtx=")) fmtp += ";usedtx=1"
    if (!fmtp.contains("useinbandfec=")) fmtp += ";useinbandfec=1"
    if (!fmtp.contains("maxaveragebitrate=")) fmtp += ";maxaveragebitrate=$maxAverageBitrateBps"
    lines[index] = fmtp
    return lines.joinToString(separator = "\r\n")
}

private val OPUS_RTPMAP = Regex("""^a=rtpmap:(\d+) opus/48000""", RegexOption.IGNORE_CASE)

/** SDP que sai daqui: sem host LAN, Opus enxuto. */
internal fun prepareOutgoingSdp(sdp: String): String =
    tuneOpusSdp(filterHostCandidates(sdp))
