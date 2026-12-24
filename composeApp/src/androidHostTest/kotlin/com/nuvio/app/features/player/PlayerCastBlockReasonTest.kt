package com.nuvio.app.features.player

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayerCastBlockReasonTest {

    private fun source(
        url: String = "https://cdn.example.com/movie/index.m3u8",
        audioUrl: String? = null,
        requestHeaders: Map<String, String> = emptyMap(),
        liveStream: Boolean = false,
        clearKeysPresent: Boolean = false,
    ) = PlayerCastSource(
        url = url,
        audioUrl = audioUrl,
        requestHeaders = requestHeaders,
        responseHeaders = emptyMap(),
        streamType = null,
        initialPositionMs = null,
        liveStream = liveStream,
        clearKeysPresent = clearKeysPresent,
    )

    @Test
    fun plainHttpsVodAndLiveAreCastable() {
        assertNull(playerCastBlockReason(source()))
        assertNull(playerCastBlockReason(source(liveStream = true)))
        assertNull(playerCastBlockReason(source(url = "http://192.168.0.10:8080/live/channel.ts")))
    }

    @Test
    fun headerGatedSourceIsBlockedWithItsOwnReason() {
        assertEquals(
            PlayerCastBlockReason.HEADER_REQUIRED,
            playerCastBlockReason(source(requestHeaders = mapOf("Referer" to "https://site.example/"))),
        )
        assertEquals(
            PlayerCastBlockReason.HEADER_REQUIRED,
            playerCastBlockReason(source(requestHeaders = mapOf("User-Agent" to "SomeApp/1.0"))),
        )
        // Blank header values do not block.
        assertNull(playerCastBlockReason(source(requestHeaders = mapOf("Referer" to " "))))
    }

    @Test
    fun separateAudioAndDrmAreBlocked() {
        assertEquals(
            PlayerCastBlockReason.SEPARATE_AUDIO,
            playerCastBlockReason(source(audioUrl = "https://cdn.example.com/audio.m4a")),
        )
        assertEquals(
            PlayerCastBlockReason.DRM,
            playerCastBlockReason(source(clearKeysPresent = true)),
        )
    }

    @Test
    fun urlsTheReceiverCannotFetchAreBlocked() {
        for (url in listOf(
            "file:///storage/emulated/0/movie.mkv",
            "http://127.0.0.1:8080/stream",
            "http://localhost:8080/stream",
            "magnet:?xt=urn:btih:abc",
            "",
        )) {
            assertEquals(
                PlayerCastBlockReason.UNSUPPORTED_URL,
                playerCastBlockReason(source(url = url)),
                url,
            )
        }
    }

    @Test
    fun onlyWebVttAndTtmlSubtitlesGoToTheReceiver() {
        assertEquals("text/vtt", playerCastSubtitleContentType("https://cdn.example.com/pt.vtt?token=x"))
        assertEquals(
            "application/ttml+xml",
            playerCastSubtitleContentType("https://cdn.example.com/pt.ttml"),
        )
        assertNull(playerCastSubtitleContentType("https://cdn.example.com/pt.srt"))
        assertNull(playerCastSubtitleContentType("https://cdn.example.com/pt.ass"))
    }
}
