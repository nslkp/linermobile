package com.tryliner.mobile.core.lyrics

import com.tryliner.mobile.core.model.SyncedLine
import kotlin.math.abs

data class LyricToken(
    val text: String,
    val startMs: Long,
    val durationMs: Long,
    val background: Boolean,
    val space: Boolean,
)

data class TokenHighlight(
    val opacity: Float,
    val solid: Float,
    val clear: Float,
    val glowRem: Float,
)

/**
 * Exact 1:1 port of `src/features/lyrics/canvas/timing.ts`, `tokens.ts`, `easing.ts`, and `exitClock.ts`.
 */
object LyricsTimingEngine {
    const val SWIPE_LEAD_RATIO = 0.1f
    const val SWIPE_DURATION_RATIO = 1.6f
    const val SWIPE_START_FROM = -0.2f
    const val SWIPE_START_TO = 1.4f
    const val SWIPE_WIDTH = 0.1f
    const val FADE_IN_MS = 330f
    const val SETUP_EARLY_MS = 2000L
    const val LONG_WORD_MS = 1500L
    const val GLOW_RATIO = 1.2f
    const val GLOW_MIN_MS = 1200f
    const val GLOW_RADIUS_REM = 0.8f
    const val LINE_SYNCED_DELAY_MS = 50L
    const val EXIT_FADE_MS = 400f

    private val CHUNK_REGEX = Regex("""\s+|\S+""")

    /**
     * CSS `ease` cubic-bezier(0.25, 0.1, 0.25, 1.0) solved via Newton-Raphson.
     */
    fun cssEase(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        if (t <= 0f) return 0f
        if (t >= 1f) return 1f
        // Cubic bezier x(u) with P1x=0.25, P2x=0.25; y(u) with P1y=0.1, P2y=1.0
        var u = t
        repeat(6) {
            val inv = 1f - u
            val xu = 3f * inv * inv * u * 0.25f + 3f * inv * u * u * 0.25f + u * u * u
            val dx = 3f * inv * inv * 0.25f + 6f * inv * u * (0.25f - 0.25f) + 3f * u * u * 0.75f
            val err = xu - t
            if (abs(err) < 1e-5f || abs(dx) < 1e-6f) return@repeat
            u = (u - err / dx).coerceIn(0f, 1f)
        }
        val inv = 1f - u
        return (3f * inv * inv * u * 0.1f + 3f * inv * u * u * 1.0f + u * u * u).coerceIn(0f, 1f)
    }

    fun tokenizeLine(line: SyncedLine): List<LyricToken> {
        if (line.words.isNotEmpty()) {
            val out = mutableListOf<LyricToken>()
            for (word in line.words) {
                val chunks = CHUNK_REGEX.findAll(word.text).map { it.value }.toList()
                val letters = chunks.filter { it.isNotBlank() }.sumOf { it.length }.coerceAtLeast(1)
                val dur = (word.endMs - word.timeMs).coerceAtLeast(0L)
                var cursor = 0
                for (chunk in chunks) {
                    if (chunk.isBlank()) {
                        out.add(LyricToken(chunk, 0L, 0L, word.isBackground, space = true))
                    } else {
                        val s = word.timeMs + Math.round(dur.toDouble() * cursor / letters)
                        cursor += chunk.length
                        val e = word.timeMs + Math.round(dur.toDouble() * cursor / letters)
                        out.add(LyricToken(chunk, s, (e - s).coerceAtLeast(0L), word.isBackground, space = false))
                    }
                }
            }
            return out
        }

        // Line-synced stagger fallback (50ms per word, matching `lineSyncedParts`)
        var wordIdx = 0
        return CHUNK_REGEX.findAll(line.text).map { m ->
            val chunk = m.value
            val isSpace = chunk.isBlank()
            val token = LyricToken(
                text = chunk,
                startMs = line.timeMs + wordIdx * LINE_SYNCED_DELAY_MS,
                durationMs = 0L,
                background = false,
                space = isSpace,
            )
            if (!isSpace) wordIdx++
            token
        }.toList()
    }

    fun lineExitMs(line: SyncedLine): Long {
        val wordEnd = line.words.maxOfOrNull { it.endMs } ?: 0L
        val durEnd = if (line.durationMs > 0L) line.timeMs + line.durationMs else line.timeMs + 4_000L
        return maxOf(wordEnd, durEnd)
    }

    fun findActiveLineIndex(lines: List<SyncedLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var active = -1
        for (i in lines.indices) {
            if (positionMs >= lines[i].timeMs) {
                active = i
            } else {
                break
            }
        }
        return active
    }

    fun tokenHighlight(
        token: LyricToken,
        line: SyncedLine,
        timeMs: Long,
    ): TokenHighlight? {
        if (token.space) return null
        val exit = lineExitMs(line)
        if (timeMs < token.startMs || token.startMs > exit) return null
        val elapsed = (timeMs - token.startMs).toFloat()

        if (timeMs >= exit) {
            val pastExit = (timeMs - exit).toFloat()
            val opacity = (1f - pastExit / EXIT_FADE_MS).coerceIn(0f, 1f)
            if (opacity <= 0f) return null
            return TokenHighlight(opacity, SWIPE_START_TO, SWIPE_START_TO, 0f)
        }

        if (token.durationMs <= 0L) {
            val opacity = cssEase((elapsed / FADE_IN_MS).coerceIn(0f, 1f))
            return TokenHighlight(opacity, SWIPE_START_TO, SWIPE_START_TO, 0f)
        }

        val swipeMs = token.durationMs * SWIPE_DURATION_RATIO
        val swipeTime = minOf(elapsed + token.durationMs * SWIPE_LEAD_RATIO, swipeMs)
        val solid = SWIPE_START_FROM + ((SWIPE_START_TO - SWIPE_START_FROM) * swipeTime) / swipeMs
        val glow = if (token.durationMs > LONG_WORD_MS) {
            val glowMs = maxOf(token.durationMs * GLOW_RATIO, GLOW_MIN_MS)
            if (elapsed >= glowMs) 0f else GLOW_RADIUS_REM * (1f - cssEase(elapsed / glowMs))
        } else {
            0f
        }
        return TokenHighlight(
            opacity = 1f,
            solid = solid,
            clear = solid + SWIPE_WIDTH,
            glowRem = glow,
        )
    }
}
