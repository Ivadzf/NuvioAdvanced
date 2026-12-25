package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlayerErrorExplanationTest {

    @Test
    fun httpStatusesAreNamedFromEngineEvidence() {
        assertEquals(
            PlayerErrorCause.HttpForbidden,
            explainPlaybackError("HTTP 403 Forbidden [ERROR_CODE_IO_BAD_HTTP_STATUS]", "https://x/v.m3u8").cause,
        )
        assertEquals(
            PlayerErrorCause.HttpNotFound,
            explainPlaybackError("[ffmpeg] HTTP error 404 Not Found", "https://x/v.m3u8").cause,
        )
        val expired = explainPlaybackError("HTTP 410 Gone", "https://x/v.mp4")
        assertEquals(PlayerErrorCause.HttpExpired, expired.cause)
        assertEquals(410, expired.httpStatus)
        assertEquals(
            PlayerErrorCause.HttpRateLimited,
            explainPlaybackError("HTTP error 429 Too Many Requests", "https://x/v.mp4").cause,
        )
        assertEquals(
            PlayerErrorCause.HttpServerError,
            explainPlaybackError("HTTP 503 Service Unavailable", "https://x/v.mp4").cause,
        )
        assertEquals(
            PlayerErrorCause.HttpOther,
            explainPlaybackError("HTTP 416 Range Not Satisfiable", "https://x/v.mp4").cause,
        )
    }

    @Test
    fun forbiddenWithDeclaredHeadersNamesTheHeaderAsPossibility() {
        assertEquals(
            PlayerErrorCause.HttpForbiddenWithHeaders,
            explainPlaybackError(
                "HTTP 403 Forbidden",
                "https://x/v.m3u8",
                hasRequestHeaders = true,
            ).cause,
        )
    }

    @Test
    fun addonWithoutStreamIsOnlyClaimedWithEmptyAnswerEvidence() {
        assertEquals(
            PlayerErrorCause.AddonNoStream,
            explainPlaybackError(
                "Addon returned no playable stream for channel X (protocols: none)",
                "addon://channel/x",
            ).cause,
        )
        val unsupported = explainPlaybackError(
            "Addon returned no playable stream for channel X (protocols: acestream)",
            "addon://channel/x",
        )
        assertEquals(PlayerErrorCause.UnsupportedProtocol, unsupported.cause)
        assertEquals("acestream", unsupported.protocol)
        assertEquals(
            PlayerErrorCause.AddonNoStream,
            explainPlaybackError("O addon não devolveu uma stream tocável para este canal.", "addon://c").cause,
        )
    }

    @Test
    fun unsupportedProtocolComesFromTheSourceScheme() {
        val explanation = explainPlaybackError("qualquer erro", "acestream://abc")
        assertEquals(PlayerErrorCause.UnsupportedProtocol, explanation.cause)
        assertEquals("acestream", explanation.protocol)
    }

    @Test
    fun codecNetworkAndInvalidContentNeedMarkers() {
        assertEquals(
            PlayerErrorCause.DeviceCodec,
            explainPlaybackError("Decoder init failed [ERROR_CODE_DECODER_INIT_FAILED]", "https://x/v.mkv").cause,
        )
        assertEquals(
            PlayerErrorCause.DeviceCodec,
            explainPlaybackError("erro generico", "https://x/v.mkv", deviceCodec = true).cause,
        )
        assertEquals(
            PlayerErrorCause.Network,
            explainPlaybackError("Unable to resolve host: example.invalid", "https://x/v.m3u8").cause,
        )
        assertEquals(
            PlayerErrorCause.InvalidContent,
            explainPlaybackError("unrecognized file format", "https://x/v.mp4").cause,
        )
    }

    @Test
    fun noEvidenceMeansUnknownNeverInvented() {
        assertEquals(
            PlayerErrorCause.Unknown,
            explainPlaybackError("loading failed", "https://x/v.m3u8").cause,
        )
        assertEquals(
            PlayerErrorCause.Unknown,
            explainPlaybackError(null, "https://x/v.m3u8").cause,
        )
        assertEquals(
            PlayerErrorCause.Unknown,
            explainPlaybackError("something happened", null).cause,
        )
    }

    @Test
    fun otherEngineOnlyOfferedWhenItCanOpenTheSource() {
        assertTrue(otherEngineCanOpenSource(AndroidPlaybackEngine.Libmpv, "https://x/v.m3u8", false))
        assertTrue(otherEngineCanOpenSource(AndroidPlaybackEngine.ExoPlayer, "https://x/v.m3u8", false))
        assertTrue(otherEngineCanOpenSource(AndroidPlaybackEngine.ExoPlayer, "rtsp://x/live", false))
        // rtmp/udp/mms so o libmpv abre: trocar pro Exo nao e oferecido.
        assertFalse(otherEngineCanOpenSource(AndroidPlaybackEngine.ExoPlayer, "rtmp://x/live", false))
        assertTrue(otherEngineCanOpenSource(AndroidPlaybackEngine.Libmpv, "rtmp://x/live", false))
        // Protocolo que nenhum abre nao ganha botao em nenhum sentido.
        assertFalse(otherEngineCanOpenSource(AndroidPlaybackEngine.Libmpv, "acestream://abc", false))
        assertFalse(otherEngineCanOpenSource(AndroidPlaybackEngine.ExoPlayer, "addon://channel/x", false))
        // HLS ClearKey fica no Exo.
        assertFalse(
            otherEngineCanOpenSource(
                AndroidPlaybackEngine.Libmpv,
                "https://x/v.m3u8",
                clearKeyHlsNeedsExoPlayer = true,
            ),
        )
    }
}
