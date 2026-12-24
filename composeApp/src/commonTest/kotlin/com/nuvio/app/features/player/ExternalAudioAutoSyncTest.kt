package com.nuvio.app.features.player

import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExternalAudioAutoSyncTest {

    @Test
    fun embeddedSubtitlesFindShift() {
        val random = Random(42)
        val videoCues = ArrayList<Long>()
        var cursor = 5_000L
        repeat(300) {
            videoCues += cursor
            cursor += random.nextLong(1_500L, 6_000L)
        }
        // Mesma legenda, 2,5 s depois no arquivo do som.
        val audioCues = videoCues.map { it + 2_500L }
        assertEquals(2_500L, embeddedSubtitleShiftMs(listOf(videoCues), listOf(audioCues)))
    }

    @Test
    fun embeddedSubtitlesRejectDifferentSubtitles() {
        val random = Random(7)
        fun cues(): List<Long> {
            val out = ArrayList<Long>()
            var cursor = 5_000L
            repeat(300) {
                out += cursor
                cursor += random.nextLong(1_500L, 6_000L)
            }
            return out
        }
        assertNull(embeddedSubtitleShiftMs(listOf(cues()), listOf(cues())))
    }

    @Test
    fun envelopeCorrelationFindsShift() {
        val shiftMs = 3_200L
        val video = syntheticSegments(shiftMs = 0L)
        val audio = syntheticSegments(shiftMs = shiftMs)
        val found = correlateEnvelopeShiftMs(video, audio)
        assertNotNull(found)
        assertTrue(abs(found - shiftMs) <= ENVELOPE_FRAME_MS, "found=$found")
    }

    @Test
    fun envelopeCorrelationRejectsUnrelatedAudio() {
        val video = syntheticSegments(shiftMs = 0L, seed = 1)
        val audio = syntheticSegments(shiftMs = 0L, seed = 99)
        assertNull(correlateEnvelopeShiftMs(video, audio))
    }

    @Test
    fun delayIsInverseOfShift() {
        assertEquals(-2_500, audioDelayForShiftMs(2_500L))
        assertEquals(1_200, audioDelayForShiftMs(-1_200L))
    }

    /** Envelope sintético: picos de fala/música determinísticos por tempo. */
    private fun syntheticSegments(shiftMs: Long, seed: Int = 1): List<AudioEnvelopeSegment> {
        val spots = listOf(10_000L, 70_000L, 130_000L, 190_000L)
        return spots.map { spotStart ->
            val frameCount = (20_000L / ENVELOPE_FRAME_MS).toInt()
            AudioEnvelopeSegment(
                startMs = spotStart,
                frames = FloatArray(frameCount) { index ->
                    val mediaMs = spotStart + index * ENVELOPE_FRAME_MS - shiftMs
                    envelopeAt(mediaMs, seed)
                },
            )
        }
    }

    private fun envelopeAt(mediaMs: Long, seed: Int): Float {
        if (mediaMs < 0L) return 0.001f
        // Picos pseudo-aleatórios estáveis por segundo + variação fina.
        val second = mediaMs / 1_000L
        val random = Random(seed * 1_000_003L + second)
        val peak = random.nextFloat()
        val within = (mediaMs % 1_000L) / 1_000.0
        val shape = (1.0 - abs(within - 0.3) * 2.0).coerceAtLeast(0.05)
        return (0.01 + peak * shape * (0.7 + 0.3 * sin(mediaMs / 90.0))).toFloat()
    }
}
