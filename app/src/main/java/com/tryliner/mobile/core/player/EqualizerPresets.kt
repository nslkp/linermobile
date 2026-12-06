package com.tryliner.mobile.core.player

import com.tryliner.mobile.core.model.RepeatMode
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.round

enum class EqPresetCategory(val label: String) {
    ENHANCE("Enhance"),
    GENRE("Genre"),
    ACCENT("Accent"),
}

data class EqPreset(
    val id: String,
    val label: String,
    val category: EqPresetCategory,
    val gains: List<Float>,
)

/**
 * Exact 1:1 port of `src/features/player/engine/equalizer.ts`, `volume.ts`, and `radioMode.ts`.
 */
object AudioMath {
    val EQ_BANDS_HZ = listOf(32, 64, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
    const val EQ_MIN_DB = -12f
    const val EQ_MAX_DB = 12f
    const val EQ_BAND_Q = 1.4
    const val EQ_MAX_CUSTOM_PRESETS = 12
    const val EQ_PRESET_NAME_MAX = 24
    val FLAT_EQ = List(10) { 0f }

    val EQ_PRESETS: List<EqPreset> = listOf(
        // Enhance
        EqPreset("hifi", "Hi-Fi", EqPresetCategory.ENHANCE, listOf(2f, 1.5f, 0.5f, 0f, -0.5f, 0f, 0.5f, 1.5f, 2f, 2.5f)),
        EqPreset("clarity", "Clarity", EqPresetCategory.ENHANCE, listOf(0f, 0f, -0.5f, -1.5f, -1f, 0f, 1.5f, 2f, 1.5f, 1f)),
        EqPreset("warmth", "Warmth", EqPresetCategory.ENHANCE, listOf(1.5f, 2f, 1.5f, 0.5f, 0f, 0f, -0.5f, -1f, -1f, -1.5f)),
        EqPreset("spacious", "Spacious", EqPresetCategory.ENHANCE, listOf(1f, 1f, 0f, -1f, -1.5f, -1f, 0f, 1f, 2f, 2.5f)),
        EqPreset("headphones", "Headphones", EqPresetCategory.ENHANCE, listOf(2.5f, 2f, 1f, 0f, -0.5f, 0f, 1f, 1.5f, 0.5f, -0.5f)),
        EqPreset("laptop", "Small Speakers", EqPresetCategory.ENHANCE, listOf(-4f, -1f, 2f, 2.5f, 1f, 0f, 1f, 1.5f, 1f, 0f)),
        EqPreset("night", "Late Night", EqPresetCategory.ENHANCE, listOf(-2f, -1.5f, -0.5f, 0f, 0.5f, 1f, 1f, 0f, -1f, -2f)),
        EqPreset("punch", "Punch", EqPresetCategory.ENHANCE, listOf(1f, 2f, 1.5f, 0f, -1.5f, -0.5f, 1f, 1.5f, 0.5f, 0f)),
        EqPreset("smooth", "Smooth", EqPresetCategory.ENHANCE, listOf(0.5f, 0.5f, 0.5f, 0f, 0f, 0f, -1f, -2f, -1f, 0f)),
        // Genre
        EqPreset("pop", "Pop", EqPresetCategory.GENRE, listOf(-1f, 0f, 1.5f, 2.5f, 2f, 0.5f, -0.5f, 0f, 1f, 1.5f)),
        EqPreset("rock", "Rock", EqPresetCategory.GENRE, listOf(3f, 2.5f, 1f, -0.5f, -1f, -0.5f, 1f, 2f, 2.5f, 2.5f)),
        EqPreset("hiphop", "Hip-Hop", EqPresetCategory.GENRE, listOf(4f, 3.5f, 1.5f, 0.5f, -0.5f, -0.5f, 0.5f, 0f, 1f, 1.5f)),
        EqPreset("electronic", "Electronic", EqPresetCategory.GENRE, listOf(3.5f, 3f, 1f, 0f, -1.5f, 0f, 1f, 1f, 2.5f, 3f)),
        EqPreset("jazz", "Jazz", EqPresetCategory.GENRE, listOf(2f, 1.5f, 0.5f, 1f, -1f, -1f, 0f, 1f, 1.5f, 2f)),
        EqPreset("classical", "Classical", EqPresetCategory.GENRE, listOf(2f, 1.5f, 1f, 0.5f, 0f, 0f, 0f, 1f, 1.5f, 2f)),
        EqPreset("acoustic", "Acoustic", EqPresetCategory.GENRE, listOf(1.5f, 1f, 1f, 1.5f, 0.5f, 0.5f, 1f, 1.5f, 1f, 0.5f)),
        EqPreset("rnb", "R&B", EqPresetCategory.GENRE, listOf(3f, 3f, 1.5f, 0f, -1f, 0f, 1f, 1f, 1.5f, 2f)),
        EqPreset("lofi", "Lo-Fi", EqPresetCategory.GENRE, listOf(1f, 1.5f, 2f, 1f, 0f, -0.5f, -1.5f, -2.5f, -4f, -6f)),
        // Accent
        EqPreset("bass", "Bass Boost", EqPresetCategory.ACCENT, listOf(6f, 5f, 4f, 2f, 0f, 0f, 0f, 0f, 0f, 0f)),
        EqPreset("deep_bass", "Deep Bass", EqPresetCategory.ACCENT, listOf(9f, 8f, 5f, 1f, -1f, 0f, 0f, 0f, 0f, 0f)),
        EqPreset("less_bass", "Less Bass", EqPresetCategory.ACCENT, listOf(-6f, -5f, -3f, -1f, 0f, 0f, 0f, 0f, 0f, 0f)),
        EqPreset("vocal", "Vocal Boost", EqPresetCategory.ACCENT, listOf(-2f, -2f, -1f, 0f, 2f, 4f, 4f, 2f, 0f, -1f)),
        EqPreset("treble", "Treble Boost", EqPresetCategory.ACCENT, listOf(0f, 0f, 0f, 0f, 0f, 0f, 2f, 4f, 5f, 6f)),
        EqPreset("loudness", "Loudness", EqPresetCategory.ACCENT, listOf(5f, 4f, 2f, 0f, -1f, 0f, 0f, 2f, 4f, 5f)),
    )

    fun clampEqGain(db: Float): Float = (round(db * 2f) / 2f).coerceIn(EQ_MIN_DB, EQ_MAX_DB)

    fun normalizeEqGains(gains: List<Float>): List<Float> =
        List(EQ_BANDS_HZ.size) { i -> clampEqGain(gains.getOrElse(i) { 0f }) }

    fun isEqFlat(gains: List<Float>): Boolean = gains.all { abs(it) < 0.01f }

    fun isEqActive(enabled: Boolean, gains: List<Float>): Boolean = enabled && !isEqFlat(gains)

    fun eqPreampDb(gains: List<Float>): Float = -(gains.maxOrNull()?.coerceAtLeast(0f) ?: 0f)

    fun formatEqFrequency(hz: Int): String = if (hz >= 1000) "${hz / 1000}k" else hz.toString()

    // Perceptual quadratic volume curve matching `volume.ts`
    private const val VOLUME_CURVE = 2.0

    fun toVolumeLevel(gain: Float): Float =
        gain.coerceIn(0f, 1f).toDouble().pow(1.0 / VOLUME_CURVE).toFloat()

    fun toVolumeGain(level: Float): Float =
        level.coerceIn(0f, 1f).toDouble().pow(VOLUME_CURVE).toFloat()

    // Pitch semitones to ExoPlayer PlaybackParameters pitch multiplier
    fun semitonesToPitchFactor(semitones: Float): Float =
        2.0.pow(semitones.toDouble() / 12.0).toFloat().coerceIn(0.5f, 2.0f)

    // Radio & Wave repeat rules matching `radioMode.ts`
    const val RADIO_CONTEXT_PREFIX = "radio:"
    const val WAVE_CONTEXT_PREFIX = "wave:"
    const val RADIO_REFILL_THRESHOLD = 1
    const val RADIO_REFILL_SIZE = 10
    const val RADIO_QUEUE_SIZE = 20

    fun isWaveContext(context: String?): Boolean = context?.startsWith(WAVE_CONTEXT_PREFIX) == true

    fun isRadioContext(context: String?): Boolean =
        context?.startsWith(RADIO_CONTEXT_PREFIX) == true || isWaveContext(context)

    fun nextRepeatMode(current: RepeatMode, isRadio: Boolean): RepeatMode = when {
        isRadio -> if (current == RepeatMode.OFF) RepeatMode.ONE else RepeatMode.OFF
        current == RepeatMode.OFF -> RepeatMode.ALL
        current == RepeatMode.ALL -> RepeatMode.ONE
        else -> RepeatMode.OFF
    }

    fun shouldRefillRadio(queueLength: Int, currentIndex: Int): Boolean {
        if (currentIndex < 0) return false
        return (queueLength - 1 - currentIndex) <= RADIO_REFILL_THRESHOLD
    }
}
