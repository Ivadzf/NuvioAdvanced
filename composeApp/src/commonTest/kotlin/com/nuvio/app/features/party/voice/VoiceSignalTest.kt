package com.nuvio.app.features.party.voice

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoiceSignalTest {

    @Test
    fun encodeDecodeRoundTrip() {
        val signal = VoiceSignal(
            kind = VoiceSignalKind.Offer,
            from = "member-a",
            to = "member-b",
            session = "nonce-1",
            sdp = "v=0\r\n",
            muted = false,
            listenOnly = false,
        )
        assertEquals(signal, decodeVoiceSignal(signal.encode()))
    }

    @Test
    fun futureVersionAndUnknownKindAreIgnored() {
        val future = buildJsonObject {
            put("v", VOICE_SIGNAL_VERSION + 1)
            put("kind", "hello")
            put("from", "member-a")
            put("session", "nonce")
        }
        assertNull(decodeVoiceSignal(future))
        val unknown = buildJsonObject {
            put("v", VOICE_SIGNAL_VERSION)
            put("kind", "video")
            put("from", "member-a")
            put("session", "nonce")
        }
        assertNull(decodeVoiceSignal(unknown))
    }

    @Test
    fun oversizedSdpAndOfferWithoutSdpAreDropped() {
        val big = VoiceSignal(
            kind = VoiceSignalKind.Offer,
            from = "member-a",
            to = "member-b",
            session = "nonce",
            sdp = "x".repeat(VOICE_SDP_MAX_CHARS + 1),
        )
        assertNull(decodeVoiceSignal(big.encode()))
        val empty = VoiceSignal(
            kind = VoiceSignalKind.Answer,
            from = "member-a",
            to = "member-b",
            session = "nonce",
            sdp = null,
        )
        assertNull(decodeVoiceSignal(empty.encode()))
    }

    @Test
    fun receiverValidation() {
        val signal = VoiceSignal(
            kind = VoiceSignalKind.Hello,
            from = "member-a",
            to = null,
            session = "nonce",
        )
        assertTrue(
            isVoiceSignalAcceptable(signal, "member-b", voiceJoined = true) { it == "member-a" },
        )
        // Voz desligada descarta tudo.
        assertFalse(
            isVoiceSignalAcceptable(signal, "member-b", voiceJoined = false) { true },
        )
        // Remetente fora da sala descarta.
        assertFalse(
            isVoiceSignalAcceptable(signal, "member-b", voiceJoined = true) { false },
        )
        // Endereçado a outro membro descarta; para si mesmo também.
        assertFalse(
            isVoiceSignalAcceptable(
                signal.copy(to = "member-c"),
                "member-b",
                voiceJoined = true,
            ) { true },
        )
        assertFalse(
            isVoiceSignalAcceptable(signal, "member-a", voiceJoined = true) { true },
        )
    }

    @Test
    fun rateLimitPerSender() {
        val limiter = VoiceSignalRateLimiter(maxPerMinute = 3)
        assertTrue(limiter.allow("a", nowMs = 0L))
        assertTrue(limiter.allow("a", nowMs = 1_000L))
        assertTrue(limiter.allow("a", nowMs = 2_000L))
        assertFalse(limiter.allow("a", nowMs = 3_000L))
        assertTrue(limiter.allow("b", nowMs = 3_000L))
        assertTrue(limiter.allow("a", nowMs = 61_000L))
    }

    @Test
    fun hostCandidatesAreFilteredSrflxStays() {
        val sdp = listOf(
            "v=0",
            "a=candidate:1 1 udp 2122260223 192.168.0.10 54321 typ host generation 0",
            "a=candidate:2 1 udp 1686052607 203.0.113.7 54322 typ srflx raddr 192.168.0.10 rport 54321 generation 0",
            "a=end-of-candidates",
        ).joinToString(separator = "\r\n") + "\r\n"
        val filtered = filterHostCandidates(sdp)
        assertFalse(filtered.contains("typ host"))
        assertTrue(filtered.contains("typ srflx"))
        assertTrue(filtered.contains("a=end-of-candidates"))
    }

    @Test
    fun opusFmtpGetsDtxFecAndBitrateCap() {
        val sdp = listOf(
            "v=0",
            "m=audio 9 UDP/TLS/RTP/SAVPF 111",
            "a=rtpmap:111 opus/48000/2",
            "a=fmtp:111 minptime=10;useinbandfec=1",
        ).joinToString(separator = "\r\n") + "\r\n"
        val tuned = tuneOpusSdp(sdp)
        assertTrue(tuned.contains("usedtx=1"))
        assertTrue(tuned.contains("maxaveragebitrate=24000"))
        // Idempotente: não duplica parâmetros.
        assertEquals(tuned, tuneOpusSdp(tuned))
        assertNotNull(tuned)
    }

    @Test
    fun duckingPriorityVoiceOverNarrationOverFilm() {
        VoiceAudioSession.setVoiceSpeaking(false)
        VoiceAudioSession.setNarrationSpeaking(false, duckFraction = 0.3f)
        assertEquals(1f, VoiceAudioSession.filmDuckFraction.value)
        VoiceAudioSession.setNarrationSpeaking(true, duckFraction = 0.3f)
        assertEquals(0.3f, VoiceAudioSession.filmDuckFraction.value)
        VoiceAudioSession.setVoiceSpeaking(true)
        assertEquals(
            VoiceAudioSession.VOICE_DUCK_FRACTION,
            VoiceAudioSession.filmDuckFraction.value,
        )
        VoiceAudioSession.setVoiceSpeaking(false)
        assertEquals(0.3f, VoiceAudioSession.filmDuckFraction.value)
        VoiceAudioSession.setNarrationSpeaking(false, duckFraction = 0.3f)
        assertEquals(1f, VoiceAudioSession.filmDuckFraction.value)
    }
}
