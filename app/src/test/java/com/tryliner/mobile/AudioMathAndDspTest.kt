package com.tryliner.mobile

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.tryliner.mobile.core.model.RepeatMode
import com.tryliner.mobile.core.player.AudioMath
import com.tryliner.mobile.core.player.LinerDspAudioProcessor
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sin

class AudioMathAndDspTest {

    @Test
    fun equalizerPresetsAndMathParity() {
        assertEquals(24, AudioMath.EQ_PRESETS.size)
        for (preset in AudioMath.EQ_PRESETS) {
            assertEquals("Preset ${preset.id} must have 10 bands", 10, preset.gains.size)
            assertTrue(preset.gains.all { it in AudioMath.EQ_MIN_DB..AudioMath.EQ_MAX_DB })
        }

        assertEquals(12f, AudioMath.clampEqGain(25f), 1e-4f)
        assertEquals(-12f, AudioMath.clampEqGain(-30f), 1e-4f)
        assertEquals(2.5f, AudioMath.clampEqGain(2.4f), 1e-4f)

        val normalized = AudioMath.normalizeEqGains(listOf(15f, -15f))
        assertEquals(10, normalized.size)
        assertEquals(12f, normalized[0], 1e-4f)
        assertEquals(-12f, normalized[1], 1e-4f)
        assertEquals(0f, normalized[9], 1e-4f)

        assertTrue(AudioMath.isEqFlat(AudioMath.FLAT_EQ))
        assertFalse(AudioMath.isEqActive(true, AudioMath.FLAT_EQ))
        assertTrue(AudioMath.isEqActive(true, listOf(6f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)))
        assertEquals(-6f, AudioMath.eqPreampDb(listOf(6f, 2f, -3f)), 1e-4f)
        assertEquals(0f, AudioMath.eqPreampDb(listOf(-4f, -2f, 0f)), 1e-4f)

        // Volume curve round-trip
        for (v in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
            assertEquals(v, AudioMath.toVolumeLevel(AudioMath.toVolumeGain(v)), 1e-4f)
        }

        // Semitones to pitch factor
        assertEquals(1.0f, AudioMath.semitonesToPitchFactor(0f), 1e-4f)
        assertEquals(2.0f, AudioMath.semitonesToPitchFactor(12f), 1e-4f)
        assertEquals(0.5f, AudioMath.semitonesToPitchFactor(-12f), 1e-4f)

        // Radio & Wave repeat rules
        assertTrue(AudioMath.isWaveContext("wave:batch123"))
        assertTrue(AudioMath.isRadioContext("wave:batch123"))
        assertTrue(AudioMath.isRadioContext("radio:abc"))
        assertFalse(AudioMath.isRadioContext("album:abc"))

        assertEquals(RepeatMode.ONE, AudioMath.nextRepeatMode(RepeatMode.OFF, isRadio = true))
        assertEquals(RepeatMode.OFF, AudioMath.nextRepeatMode(RepeatMode.ONE, isRadio = true))
        assertEquals(RepeatMode.ALL, AudioMath.nextRepeatMode(RepeatMode.OFF, isRadio = false))
        assertEquals(RepeatMode.ONE, AudioMath.nextRepeatMode(RepeatMode.ALL, isRadio = false))
        assertEquals(RepeatMode.OFF, AudioMath.nextRepeatMode(RepeatMode.ONE, isRadio = false))

        assertTrue(AudioMath.shouldRefillRadio(queueLength = 5, currentIndex = 3))
        assertFalse(AudioMath.shouldRefillRadio(queueLength = 5, currentIndex = 2))
        assertFalse(AudioMath.shouldRefillRadio(queueLength = 5, currentIndex = -1))
    }

    @Test
    fun dspAudioProcessor_bypassAndActiveEqReverb() {
        val dsp = LinerDspAudioProcessor()
        val format = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)
        assertEquals(format, dsp.configure(format))
        dsp.flush()

        val unsupported = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT)
        val dsp2 = LinerDspAudioProcessor()
        assertEquals(AudioProcessor.AudioFormat.NOT_SET, dsp2.configure(unsupported))

        // Build stereo 1kHz sine PCM16 input
        val frames = 256
        val input = ByteBuffer.allocate(frames * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) {
            val s = (sin(2.0 * Math.PI * 1000.0 * i / 48_000.0) * 16_000.0).toInt().toShort()
            input.putShort(s)
            input.putShort(s)
        }
        input.flip()

        // Bypass mode should preserve samples bit-for-bit
        val bypassCopy = input.duplicate().order(ByteOrder.nativeOrder())
        dsp.queueInput(bypassCopy)
        val bypassOut = dsp.output
        assertEquals(frames * 4, bypassOut.remaining())
        for (i in 0 until frames * 2) {
            assertEquals(input.getShort(i * 2), bypassOut.short)
        }

        // Enable Bass Boost EQ + Reverb and verify non-silent, bounded output
        dsp.updateEqualizer(true, listOf(9f, 8f, 5f, 0f, 0f, 0f, 0f, 0f, 0f, 0f))
        dsp.updateReverb(true, 0.6f)
        val activeCopy = input.duplicate().order(ByteOrder.nativeOrder())
        dsp.queueInput(activeCopy)
        val activeOut = dsp.output
        assertEquals(frames * 4, activeOut.remaining())
        var energy = 0L
        while (activeOut.remaining() >= 2) {
            val sample = activeOut.short.toInt()
            energy += abs(sample)
        }
        assertTrue("Processed DSP output should contain audio energy", energy > 0L)

        // Concurrent UI-thread coefficient updates while audio thread processes PCM frames
        val errors = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val writer = Thread {
            try {
                repeat(200) { step ->
                    val boost = ((step % 25) - 12).toFloat()
                    dsp.updateEqualizer(true, List(10) { boost })
                }
            } catch (t: Throwable) {
                errors.add(t)
            }
        }
        writer.start()
        repeat(200) {
            val copy = input.duplicate().order(ByteOrder.nativeOrder())
            dsp.queueInput(copy)
            val out = dsp.output
            assertEquals(frames * 4, out.remaining())
        }
        writer.join()
        assertTrue("Concurrent EQ update + PCM processing must not throw: $errors", errors.isEmpty())
    }
}
