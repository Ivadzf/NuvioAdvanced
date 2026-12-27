@file:androidx.annotation.OptIn(UnstableApi::class)

package com.nuvio.app.features.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * Clear dialogue no ExoPlayer: dois biquads peaking por canal — presença
 * (+3/+6 dB em 3,2 kHz) e corte do grave embolado (-2/-3,5 dB em 220 Hz) —
 * com o mesmo [PeakLimiter] do Night Mode atrás. Espelha o filtro lavfi do
 * libmpv ([PlayerClearDialogue.mpvFilter]) p/ os dois motores soarem igual.
 *
 * Como o [NightModeAudioProcessor], fica ativo p/ PCM mesmo desligado (só
 * copia), p/ a troca de nível valer no próximo buffer sem reconfigurar o
 * sink. Passthrough codificado não é tocado.
 */
internal class ClearDialogueAudioProcessor(
    private val modeProvider: () -> ClearDialogueMode,
) : BaseAudioProcessor() {

    /** Biquad peaking (RBJ) com estado por canal. */
    private class PeakingBand {
        var b0 = 1f
        var b1 = 0f
        var b2 = 0f
        var a1 = 0f
        var a2 = 0f
        var x1 = FloatArray(0)
        var x2 = FloatArray(0)
        var y1 = FloatArray(0)
        var y2 = FloatArray(0)

        fun configure(sampleRate: Int, frequencyHz: Double, q: Double, gainDb: Double, channels: Int) {
            val rate = if (sampleRate > 0) sampleRate.toDouble() else DEFAULT_SAMPLE_RATE
            val amplitude = 10.0.pow(gainDb / 40.0)
            val omega = 2.0 * PI * frequencyHz / rate
            val alpha = sin(omega) / (2.0 * q)
            val cosOmega = cos(omega)
            val a0 = 1.0 + alpha / amplitude
            b0 = ((1.0 + alpha * amplitude) / a0).toFloat()
            b1 = ((-2.0 * cosOmega) / a0).toFloat()
            b2 = ((1.0 - alpha * amplitude) / a0).toFloat()
            a1 = ((-2.0 * cosOmega) / a0).toFloat()
            a2 = ((1.0 - alpha / amplitude) / a0).toFloat()
            if (x1.size != channels) {
                x1 = FloatArray(channels)
                x2 = FloatArray(channels)
                y1 = FloatArray(channels)
                y2 = FloatArray(channels)
            }
        }

        fun reset() {
            x1.fill(0f)
            x2.fill(0f)
            y1.fill(0f)
            y2.fill(0f)
        }

        fun process(channel: Int, input: Float): Float {
            val output = b0 * input + b1 * x1[channel] + b2 * x2[channel] -
                a1 * y1[channel] - a2 * y2[channel]
            x2[channel] = x1[channel]
            x1[channel] = input
            y2[channel] = y1[channel]
            y1[channel] = output
            return output
        }
    }

    private val mudBand = PeakingBand()
    private val presenceBand = PeakingBand()
    private val limiter = PeakLimiter()
    private var appliedMode = ClearDialogueMode.OFF
    private var configuredSampleRate = 0
    private var configuredChannels = 0
    private var frameScratch = FloatArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        return when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT,
            C.ENCODING_PCM_FLOAT -> inputAudioFormat
            else -> AudioProcessor.AudioFormat.NOT_SET
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return

        val mode = modeProvider()
        val outputBuffer = replaceOutputBuffer(inputBuffer.remaining())
        val channelCount = inputAudioFormat.channelCount
        if (mode == ClearDialogueMode.OFF || channelCount <= 0) {
            appliedMode = mode
            outputBuffer.put(inputBuffer)
            outputBuffer.flip()
            return
        }
        if (mode != appliedMode ||
            inputAudioFormat.sampleRate != configuredSampleRate ||
            channelCount != configuredChannels
        ) {
            configureFor(mode, inputAudioFormat.sampleRate, channelCount)
            appliedMode = mode
        }
        if (frameScratch.size != channelCount) {
            frameScratch = FloatArray(channelCount)
        }

        inputBuffer.order(ByteOrder.nativeOrder())
        outputBuffer.order(ByteOrder.nativeOrder())
        val isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val frameBytes = channelCount * if (isFloat) 4 else 2
        val frame = frameScratch

        while (inputBuffer.remaining() >= frameBytes) {
            var peak = 0f
            for (channel in 0 until channelCount) {
                var sample = if (isFloat) inputBuffer.float else inputBuffer.short / PCM16_SCALE
                if (!sample.isFinite()) sample = 0f
                val processed = presenceBand.process(channel, mudBand.process(channel, sample))
                frame[channel] = processed
                peak = max(peak, abs(processed))
            }
            val gain = limiter.gainFor(peak)
            for (channel in 0 until channelCount) {
                val processed = (frame[channel] * gain).coerceIn(-1f, 1f)
                if (isFloat) {
                    outputBuffer.putFloat(processed)
                } else {
                    outputBuffer.putShort(
                        (processed * PCM16_SCALE).toInt()
                            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                            .toShort()
                    )
                }
            }
        }

        if (inputBuffer.hasRemaining()) {
            outputBuffer.put(inputBuffer)
        }
        outputBuffer.flip()
    }

    override fun onFlush() {
        resetState()
    }

    override fun onReset() {
        resetState()
        configuredSampleRate = 0
        configuredChannels = 0
    }

    private fun resetState() {
        mudBand.reset()
        presenceBand.reset()
        limiter.reset()
    }

    private fun configureFor(mode: ClearDialogueMode, sampleRate: Int, channels: Int) {
        val presenceGainDb = when (mode) {
            ClearDialogueMode.OFF -> 0.0
            ClearDialogueMode.LIGHT -> 3.0
            ClearDialogueMode.STRONG -> 6.0
        }
        val mudGainDb = when (mode) {
            ClearDialogueMode.OFF -> 0.0
            ClearDialogueMode.LIGHT -> -2.0
            ClearDialogueMode.STRONG -> -3.5
        }
        mudBand.configure(sampleRate, MUD_FREQUENCY_HZ, MUD_Q, mudGainDb, channels)
        presenceBand.configure(sampleRate, PRESENCE_FREQUENCY_HZ, PRESENCE_Q, presenceGainDb, channels)
        limiter.configure(sampleRate)
        configuredSampleRate = sampleRate
        configuredChannels = channels
    }

    private companion object {
        const val PCM16_SCALE = 32768f
        const val DEFAULT_SAMPLE_RATE = 48000.0
        const val MUD_FREQUENCY_HZ = 220.0
        const val MUD_Q = 0.8
        const val PRESENCE_FREQUENCY_HZ = 3200.0
        const val PRESENCE_Q = 0.9
    }
}
