package com.nuvio.app.features.player

import com.nuvio.app.core.playback.exoPlayerStreamSchemes
import com.nuvio.app.core.playback.libmpvOnlyStreamSchemes
import com.nuvio.app.core.playback.streamScheme
import com.nuvio.app.core.playback.unsupportedStreamProtocol

/**
 * Frente 3 (2026-12-24, go do Davi): "Por que falhou?" na tela de erro.
 *
 * A explicacao simples so afirma o que o app tem evidencia pra afirmar:
 * codigo/mensagem do motor, protocolo da fonte, status HTTP, header de
 * acesso declarado na fonte, codec sem decoder no aparelho (selo ou
 * marcador do motor), rede/timeout nomeados na mensagem, addon que
 * respondeu sem stream (protocols=none). Sem evidencia suficiente, o
 * resultado e [PlayerErrorCause.Unknown] e a tela diz que nao deu pra
 * identificar e aponta o copiar log — nunca inventa causa.
 *
 * A mensagem tecnica crua do motor continua na tela, abaixo da simples.
 */
internal enum class PlayerErrorCause {
    /** Servidor respondeu 403: fonte bloqueada/restrita. */
    HttpForbidden,

    /** 403 numa fonte que declara header de acesso: o header pode nao ter sido aceito. */
    HttpForbiddenWithHeaders,

    /** 404: link removido/morto. */
    HttpNotFound,

    /** 401/410: link expirado. */
    HttpExpired,

    /** 429: pedidos demais. */
    HttpRateLimited,

    /** 5xx: servidor da fonte fora. */
    HttpServerError,

    /** Outro status HTTP de erro, nomeado pelo codigo. */
    HttpOther,

    /** Formato/codec que o aparelho nao decodifica (prova do motor ou selo). */
    DeviceCodec,

    /** Protocolo que nenhum motor abre, nomeado. */
    UnsupportedProtocol,

    /** Addon respondeu sem stream tocavel (protocols=none ou placeholder nao resolvido). */
    AddonNoStream,

    /** Rede sem conexao/timeout nomeados na mensagem do motor. */
    Network,

    /** O servidor devolveu algo que nao e video (pagina de erro, formato nao reconhecido). */
    InvalidContent,

    /** Sem evidencia suficiente: nao inventar. */
    Unknown,
}

internal data class PlayerErrorExplanation(
    val cause: PlayerErrorCause,
    /** Status HTTP quando a evidencia e um status; senao null. */
    val httpStatus: Int? = null,
    /** Protocolo quando a evidencia e um protocolo; senao null. */
    val protocol: String? = null,
)

private val httpStatusRegex = Regex("""(?i)\bhttp(?:\s+error)?\s*[/ ]?\s*(\d{3})\b""")
private val addonProtocolsRegex = Regex("""(?i)protocols[:=]\s*([a-z0-9+., -]+)""")

private val networkMarkers = listOf(
    // ExoPlayer / Java
    "unknownhostexception",
    "unable to resolve host",
    "no address associated with hostname",
    "connectexception",
    "connection refused",
    "connection reset",
    "connection timed out",
    "sockettimeoutexception",
    "timed out",
    "timeout",
    "network is unreachable",
    "failed to connect",
    "error_code_io_network_connection_failed",
    "error_code_io_network_connection_timeout",
    // mpv / FFmpeg
    "connection to tcp",
    "name or service not known",
    "temporary failure in name resolution",
    "network is down",
    "no route to host",
    // Mensagens localizadas ja exibidas pelo app (abertura lenta, sem rede)
    "did not start within",
    "não abriu em",
    "nao abriu em",
    "sem conexão",
    "sem conexao",
    "no internet connection",
    "no connection",
)

private val invalidContentMarkers = listOf(
    "unrecognizedinputformatexception",
    "unrecognized file format",
    "invalid or unplayable content",
    "conteúdo inválido",
    "conteudo invalido",
    "no audio or video data played",
    "error_code_parsing_container_unsupported",
    "error_code_parsing_manifest_unsupported",
)

private val deviceCodecMarkers = listOf(
    "error_code_decoder",
    "decoding_format_unsupported",
    "decoding_format_exceeds_capabilities",
    "decoderinitialization",
    "decoder init",
    "no decoder",
    "could not open codec",
    "failed to initialize decoder",
    "hardware decoding",
    "format your device may not support",
    "formato que seu dispositivo pode não suportar",
    "formato que o teu dispositivo pode não suportar",
)

private val addonNoStreamMarkers = listOf(
    "did not return a playable stream",
    "não devolveu uma stream tocável",
    "nao devolveu uma stream tocavel",
    "returned no playable stream",
)

/**
 * Classifica a causa provavel so com a evidencia disponivel.
 *
 * [deviceCodec] e a prova que ja existe fora da mensagem (selo
 * "Nao roda aqui" da fonte, via classifySourceFallbackError).
 * [hasRequestHeaders] diz se a fonte declara header de acesso
 * (Referer/User-Agent/cookie via proxyHeaders): num 403 isso vira
 * possibilidade nomeada, nunca afirmacao.
 */
internal fun explainPlaybackError(
    message: String?,
    sourceUrl: String?,
    hasRequestHeaders: Boolean = false,
    deviceCodec: Boolean = false,
): PlayerErrorExplanation {
    val text = message.orEmpty()
    val lower = text.lowercase()

    // Addon de canal que respondeu sem stream: a resolucao loga/mostra
    // protocols=none (resposta vazia) ou so protocolo nao tocavel.
    addonProtocolsRegex.find(lower)?.let { match ->
        val seen = match.groupValues[1].trim().trimEnd(')', '.', ' ')
        if (seen.isBlank() || seen == "none") {
            return PlayerErrorExplanation(PlayerErrorCause.AddonNoStream)
        }
        return PlayerErrorExplanation(
            PlayerErrorCause.UnsupportedProtocol,
            protocol = seen.substringBefore(',').trim(),
        )
    }
    if (addonNoStreamMarkers.any { it in lower }) {
        return PlayerErrorExplanation(PlayerErrorCause.AddonNoStream)
    }

    // Placeholder de canal de addon nunca resolvido, ou protocolo que
    // nenhum motor abre: o esquema da propria fonte e a evidencia.
    when (val unsupported = unsupportedStreamProtocol(sourceUrl)) {
        null -> Unit
        "addon" -> return PlayerErrorExplanation(PlayerErrorCause.AddonNoStream)
        else -> return PlayerErrorExplanation(
            PlayerErrorCause.UnsupportedProtocol,
            protocol = unsupported,
        )
    }

    // Status HTTP nomeado pelo motor (Exo "HTTP 403 ...", mpv "HTTP error 403").
    httpStatusRegex.find(text)?.groupValues?.get(1)?.toIntOrNull()?.let { code ->
        return when (code) {
            403 -> PlayerErrorExplanation(
                if (hasRequestHeaders) {
                    PlayerErrorCause.HttpForbiddenWithHeaders
                } else {
                    PlayerErrorCause.HttpForbidden
                },
                httpStatus = code,
            )
            404 -> PlayerErrorExplanation(PlayerErrorCause.HttpNotFound, httpStatus = code)
            401, 410 -> PlayerErrorExplanation(PlayerErrorCause.HttpExpired, httpStatus = code)
            429 -> PlayerErrorExplanation(PlayerErrorCause.HttpRateLimited, httpStatus = code)
            in 500..599 -> PlayerErrorExplanation(PlayerErrorCause.HttpServerError, httpStatus = code)
            in 400..499 -> PlayerErrorExplanation(PlayerErrorCause.HttpOther, httpStatus = code)
            else -> PlayerErrorExplanation(PlayerErrorCause.Unknown)
        }
    }

    if (deviceCodec || deviceCodecMarkers.any { it in lower }) {
        return PlayerErrorExplanation(PlayerErrorCause.DeviceCodec)
    }
    if (invalidContentMarkers.any { it in lower }) {
        return PlayerErrorExplanation(PlayerErrorCause.InvalidContent)
    }
    if (networkMarkers.any { it in lower }) {
        return PlayerErrorExplanation(PlayerErrorCause.Network)
    }
    return PlayerErrorExplanation(PlayerErrorCause.Unknown)
}

/**
 * O outro motor pode abrir esta fonte? Exo abre http(s)/rtsp/arquivo;
 * libmpv abre esses e os protocolos so dele (rtmp/udp/mms). Protocolo
 * que nenhum abre, ou so o motor atual abre, nao ganha botao de troca:
 * oferecer seria prometer o que nao toca. HLS cifrado com ClearKey fica
 * no Exo (FFmpeg nao descriptografa), igual a troca manual do menu.
 */
internal fun otherEngineCanOpenSource(
    target: AndroidPlaybackEngine,
    sourceUrl: String?,
    clearKeyHlsNeedsExoPlayer: Boolean,
): Boolean {
    val scheme = streamScheme(sourceUrl) ?: return false
    return when (target) {
        AndroidPlaybackEngine.ExoPlayer -> scheme in exoPlayerStreamSchemes
        AndroidPlaybackEngine.Libmpv ->
            !clearKeyHlsNeedsExoPlayer &&
                (scheme in exoPlayerStreamSchemes || scheme in libmpvOnlyStreamSchemes)
        AndroidPlaybackEngine.Auto -> false
    }
}
