package com.nuvio.app.core.playback

// Classificacao de protocolo de stream, num lugar so: canal de addon, lista
// IPTV e VOD podem trazer esquemas alem de http(s). O ExoPlayer toca
// http(s) (HLS/DASH/SmoothStreaming/progressivo, .ts cru incluido) e rtsp
// (modulo media3-exoplayer-rtsp ja no build); rtmp/udp/rtp/mms quem toca e
// o libmpv/FFmpeg. Esquema fora dessas listas nao toca em motor nenhum e o
// erro tem que dizer o protocolo, nunca um generico "nao suportado".

/** Esquemas que o ExoPlayer abre direto. */
internal val exoPlayerStreamSchemes = setOf(
    "http", "https", "rtsp",
    "file", "content", "asset", "android.resource", "data",
)

/** Esquemas que so o libmpv/FFmpeg abre; forcamos o motor certo. */
internal val libmpvOnlyStreamSchemes = setOf(
    "rtmp", "rtmps", "rtmpe", "rtmpte",
    "udp", "rtp",
    "mms", "mmsh", "mmst",
)

internal val playableStreamSchemes: Set<String> = exoPlayerStreamSchemes + libmpvOnlyStreamSchemes

private val streamSchemeRegex = Regex("""^([A-Za-z][A-Za-z0-9+.-]*):""")

/** Esquema (protocolo) da URL em minusculas, ou null se nao houver. */
internal fun streamScheme(url: String?): String? =
    url?.trim()?.let { streamSchemeRegex.find(it)?.groupValues?.get(1)?.lowercase() }

/**
 * Normaliza URL de stream vinda de addon/lista: protocol-relative
 * (`//host/...`) e host sem esquema (`host/...`) ganham https. O resto
 * volta como veio (quem classifica e [streamScheme]).
 */
internal fun normalizeStreamUrl(raw: String): String {
    val url = raw.trim()
    if (url.startsWith("//")) return "https:$url"
    if (streamScheme(url) != null) return url
    val authority = url.substringBefore('/').substringBefore('?').substringBefore('#')
    val looksLikeHost = authority.contains('.') && !authority.contains(' ') &&
        authority.none { it == '<' || it == '>' }
    return if (looksLikeHost) "https://$url" else url
}

internal fun isPlayableStreamUrl(url: String?): Boolean =
    streamScheme(url) in playableStreamSchemes

/** True quando o protocolo exige libmpv (ExoPlayer nao abre). */
internal fun streamRequiresLibmpv(url: String?): Boolean =
    streamScheme(url) in libmpvOnlyStreamSchemes

/**
 * Protocolo nao tocavel da URL, p/ erro honesto; null quando toca (ou
 * quando nao ha URL). O placeholder interno de canal de addon
 * (`addon://...`) conta como nao tocavel: ele so existe antes da
 * resolucao e nunca pode chegar ao motor.
 */
internal fun unsupportedStreamProtocol(url: String?): String? {
    if (url.isNullOrBlank()) return null
    val scheme = streamScheme(normalizeStreamUrl(url)) ?: return "sem protocolo"
    return scheme.takeIf { it !in playableStreamSchemes }
}

/** Preferencia entre candidatos do mesmo canal: http(s) > rtsp > libmpv. */
internal fun streamProtocolRank(url: String): Int = when (streamScheme(url)) {
    "https" -> 0
    "http" -> 1
    "rtsp" -> 2
    in libmpvOnlyStreamSchemes -> 3
    else -> 4
}
