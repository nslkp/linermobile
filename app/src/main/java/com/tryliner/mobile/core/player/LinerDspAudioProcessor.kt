package com.tryliner.mobile.core.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Custom ExoPlayer real-time 16-bit PCM DSP processor:
 * 1. Exact 10-band RBJ peaking IIR graphic equalizer (`32 Hz .. 16 kHz`, Q=1.4) + anti-clipping preamp.
 * 2. Stereo Schroeder algorithmic reverb (4 comb + 2 allpass filters per channel).
 */
class LinerDspAudioProcessor : BaseAudioProcessor() {

    private data class BiquadCoeffs(
        val b0: Double = 1.0,
        val b1: Double = 0.0,
        val b2: Double = 0.0,
        val a1: Double = 0.0,
        val a2: Double = 0.0,
    )

    private class BiquadFilter {
        @Volatile
        private var coeffs: BiquadCoeffs = IDENTITY

        private var z1 = 0.0
        private var z2 = 0.0

        fun setPeaking(sampleRate: Double, freqHz: Double, q: Double, gainDb: Double) {
            if (kotlin.math.abs(gainDb) < 0.01 || freqHz >= sampleRate * 0.49) {
                coeffs = IDENTITY
                return
            }
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * freqHz / sampleRate
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q)

            val nb0 = 1.0 + alpha * a
            val nb1 = -2.0 * cosW0
            val nb2 = 1.0 - alpha * a
            val na0 = 1.0 + alpha / a
            val na1 = -2.0 * cosW0
            val na2 = 1.0 - alpha / a

            coeffs = BiquadCoeffs(
                b0 = nb0 / na0,
                b1 = nb1 / na0,
                b2 = nb2 / na0,
                a1 = na1 / na0,
                a2 = na2 / na0,
            )
        }

        fun process(input: Double): Double {
            val c = coeffs
            val out = c.b0 * input + z1
            z1 = c.b1 * input - c.a1 * out + z2
            z2 = c.b2 * input - c.a2 * out
            return out
        }

        fun reset() {
            z1 = 0.0
            z2 = 0.0
        }

        companion object {
            private val IDENTITY = BiquadCoeffs()
        }
    }

    private class CombFilter(size: Int, private val feedback: Double, private val damp: Double) {
        private val buf = DoubleArray(size.coerceAtLeast(16))
        private var idx = 0
        private var filterStore = 0.0

        fun process(input: Double): Double {
            val output = buf[idx]
            filterStore = output * (1.0 - damp) + filterStore * damp
            buf[idx] = input + filterStore * feedback
            if (++idx >= buf.size) idx = 0
            return output
        }

        fun clear() {
            buf.fill(0.0)
            idx = 0
            filterStore = 0.0
        }
    }

    private class AllpassFilter(size: Int) {
        private val buf = DoubleArray(size.coerceAtLeast(8))
        private var idx = 0

        fun process(input: Double): Double {
            val bufOut = buf[idx]
            val out = -input + bufOut
            buf[idx] = input + bufOut * 0.5
            if (++idx >= buf.size) idx = 0
            return out
        }

        fun clear() {
            buf.fill(0.0)
            idx = 0
        }
    }

    private class ChannelReverb(sampleRate: Int, stereoSpread: Int) {
        private val scale = sampleRate / 44100.0
        private val combs = arrayOf(
            CombFilter(((1116 + stereoSpread) * scale).toInt(), 0.82, 0.22),
            CombFilter(((1188 + stereoSpread) * scale).toInt(), 0.82, 0.22),
            CombFilter(((1277 + stereoSpread) * scale).toInt(), 0.82, 0.22),
            CombFilter(((1356 + stereoSpread) * scale).toInt(), 0.82, 0.22),
        )
        private val allpasses = arrayOf(
            AllpassFilter(((556 + stereoSpread) * scale).toInt()),
            AllpassFilter(((441 + stereoSpread) * scale).toInt()),
        )

        fun process(input: Double): Double {
            var sum = 0.0
            for (c in combs) sum += c.process(input)
            var out = sum * 0.25
            for (ap in allpasses) out = ap.process(out)
            return out
        }

        fun clear() {
            combs.forEach { it.clear() }
            allpasses.forEach { it.clear() }
        }
    }

    @Volatile private var eqEnabled: Boolean = false
    @Volatile private var eqGains: List<Float> = AudioMath.FLAT_EQ
    @Volatile private var preampLinear: Double = 1.0
    @Volatile private var reverbEnabled: Boolean = false
    @Volatile private var reverbWet: Double = 0.0

    @Volatile private var currentSampleRate: Int = 48_000
    @Volatile private var currentChannels: Int = 2
    @Volatile private var filters: Array<Array<BiquadFilter>> = emptyArray()
    @Volatile private var reverbs: Array<ChannelReverb> = emptyArray()

    fun updateEqualizer(enabled: Boolean, gains: List<Float>) {
        val norm = AudioMath.normalizeEqGains(gains)
        eqEnabled = enabled && !AudioMath.isEqFlat(norm)
        eqGains = norm
        preampLinear = if (eqEnabled) 10.0.pow(AudioMath.eqPreampDb(norm) / 20.0) else 1.0
        recomputeCoefficients()
    }

    fun updateReverb(enabled: Boolean, level: Float) {
        reverbEnabled = enabled && level > 0.01f
        reverbWet = if (reverbEnabled) level.coerceIn(0f, 1f).toDouble() * 0.55 else 0.0
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        currentSampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8_000)
        currentChannels = inputAudioFormat.channelCount.coerceIn(1, 8)
        filters = Array(currentChannels) { Array(AudioMath.EQ_BANDS_HZ.size) { BiquadFilter() } }
        reverbs = Array(currentChannels) { ch -> ChannelReverb(currentSampleRate, ch * 23) }
        recomputeCoefficients()
        return inputAudioFormat
    }

    override fun onFlush() {
        filters.forEach { ch -> ch.forEach { it.reset() } }
        reverbs.forEach { it.clear() }
    }

    override fun onReset() {
        filters = emptyArray()
        reverbs = emptyArray()
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val out = replaceOutputBuffer(remaining)
        val doEq = eqEnabled && filters.size == currentChannels
        val doRev = reverbEnabled && reverbs.size == currentChannels

        if (!doEq && !doRev) {
            out.put(inputBuffer)
            out.flip()
            return
        }

        val wet = reverbWet
        val dry = 1.0 - wet * 0.35
        val pre = preampLinear
        val chCount = currentChannels

        var ch = 0
        while (inputBuffer.remaining() >= 2) {
            val rawShort = inputBuffer.short
            var sample = rawShort / 32768.0

            if (doEq) {
                sample *= pre
                val chFilters = filters[ch]
                for (band in chFilters.indices) {
                    sample = chFilters[band].process(sample)
                }
            }

            if (doRev) {
                val revSample = reverbs[ch].process(sample * 0.5)
                sample = sample * dry + revSample * wet
            }

            // Soft-clip limiter prevents harsh digital overflow
            val clamped = when {
                sample > 0.9999 -> 0.9999
                sample < -0.9999 -> -0.9999
                else -> sample
            }
            out.putShort((clamped * 32767.0).toInt().toShort())
            if (++ch >= chCount) ch = 0
        }
        out.flip()
    }

    private fun recomputeCoefficients() {
        val sr = currentSampleRate.toDouble()
        val gains = eqGains
        for (chFilters in filters) {
            for (i in chFilters.indices) {
                val freq = AudioMath.EQ_BANDS_HZ[i].toDouble()
                val gainDb = gains.getOrElse(i) { 0f }.toDouble()
                chFilters[i].setPeaking(sr, freq, AudioMath.EQ_BAND_Q, gainDb)
            }
        }
    }
}
