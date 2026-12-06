package com.tryliner.mobile

import com.tryliner.mobile.core.lyrics.LyricsParser
import com.tryliner.mobile.core.lyrics.LyricsTimingEngine
import org.junit.Assert.*
import org.junit.Test

class LyricsAndTimingTest {

    @Test
    fun parsesRichsyncWordLevelLyrics() {
        val raw = """
            [
              {"ts":1.0,"te":3.0,"l":[{"c":"Hello","o":0.0},{"c":" ","o":0.5},{"c":"world","o":1.0}]},
              {"ts":3.5,"te":5.0,"l":[{"c":"Again","o":3.5}]}
            ]
        """.trimIndent()

        val parsed = LyricsParser.parse(raw)
        assertTrue(parsed.isSynced)
        assertTrue(parsed.hasWordTiming)
        assertEquals(2, parsed.syncedLines.size)
        assertEquals("Hello world", parsed.syncedLines[0].text)
        assertEquals(1000L, parsed.syncedLines[0].timeMs)
        assertEquals(2000L, parsed.syncedLines[0].durationMs)
        assertEquals(2, parsed.syncedLines[0].words.size)
        assertEquals(1000L, parsed.syncedLines[0].words[0].timeMs)
        assertEquals(2000L, parsed.syncedLines[0].words[1].timeMs)
        assertEquals(3000L, parsed.syncedLines[0].words[1].endMs)
    }

    @Test
    fun parsesTtmlWithWordSpansBackgroundVocalsAndEntities() {
        val ttml = """
            <tt>
              <body>
                <p begin="00:01.000" end="00:04.000">
                  <span begin="00:01.000" end="00:02.000">Rock &amp;</span>
                  <span begin="00:02.000" end="00:03.200">Roll</span>
                  <span begin="00:03.200" end="00:04.000" ttm:role="x-bg">(yeah)</span>
                </p>
              </body>
            </tt>
        """.trimIndent()

        val parsed = LyricsParser.parse(ttml)
        assertTrue(parsed.hasWordTiming)
        assertEquals(1, parsed.syncedLines.size)
        val line = parsed.syncedLines[0]
        assertEquals(1000L, line.timeMs)
        assertEquals(3000L, line.durationMs)
        assertEquals("Rock & Roll (yeah)", line.text)
        assertFalse(line.words[0].isBackground)
        assertTrue(line.words[2].isBackground)

        // Nested Apple Music TTML background vocal spans
        val nestedTtml = """
            <tt>
              <body>
                <p begin="1.0s" end="5.0s">
                  <span begin="1.0s" end="2.5s">Main</span>
                  <span ttm:role="x-bg">(<span begin="2.6s" end="3.4s">yeah</span> <span begin="3.4s" end="4.2s">ooh</span>)</span>
                </p>
              </body>
            </tt>
        """.trimIndent()
        val parsedNested = LyricsParser.parse(nestedTtml)
        assertEquals(1, parsedNested.syncedLines.size)
        val nestedLine = parsedNested.syncedLines[0]
        assertEquals(3, nestedLine.words.size)
        assertEquals("Main", nestedLine.words[0].text.trim())
        assertFalse(nestedLine.words[0].isBackground)
        assertEquals("yeah", nestedLine.words[1].text.trim())
        assertEquals(2600L, nestedLine.words[1].timeMs)
        assertTrue("Inner nested span must inherit x-bg", nestedLine.words[1].isBackground)
        assertEquals("ooh", nestedLine.words[2].text.trim())
        assertEquals(3400L, nestedLine.words[2].timeMs)
        assertTrue("Second inner nested span must inherit x-bg", nestedLine.words[2].isBackground)
    }

    @Test
    fun parsesEnhancedAndMultiTimestampLrcAndAppliesOffset() {
        val lrc = """
            [00:10.00][00:30.00]Chorus line
            [00:15.50]<00:15.50>Word <00:16.00>two
            [00:20.00]♪
        """.trimIndent()

        val parsed = LyricsParser.parse(lrc, songDurationMs = 40_000L)
        assertEquals(4, parsed.syncedLines.size)
        assertEquals(10_000L, parsed.syncedLines[0].timeMs)
        assertEquals(15_500L, parsed.syncedLines[1].timeMs)
        assertTrue(parsed.syncedLines[1].words.size == 2)
        assertTrue(parsed.syncedLines[2].isInstrumental)
        assertEquals(30_000L, parsed.syncedLines[3].timeMs)

        // Negative offset clamps cleanly at 0ms
        val shifted = LyricsParser.applyOffset(parsed, -12_000L)
        assertEquals(0L, shifted.syncedLines[0].timeMs)
        assertEquals(3_500L, shifted.syncedLines[1].timeMs)
    }

    @Test
    fun parsesQrcAndPlainAndEmpty() {
        val qrc = "[1000,2000]Hi(1000,600) there(1600,1400)"
        val parsedQrc = LyricsParser.parse(qrc)
        assertTrue(parsedQrc.hasWordTiming)
        assertEquals("Hi there", parsedQrc.syncedLines[0].text)
        assertEquals(2, parsedQrc.syncedLines[0].words.size)

        val plain = LyricsParser.parse("Line one\nLine two")
        assertFalse(plain.isSynced)
        assertEquals(2, plain.syncedLines.size)

        val empty = LyricsParser.parse("   ")
        assertTrue(empty.syncedLines.isEmpty())
        assertNull(empty.plainLyrics)
    }

    @Test
    fun timingEngine_cssEaseActiveLineAndSwipeHighlight() {
        assertEquals(0f, LyricsTimingEngine.cssEase(-1f), 1e-4f)
        assertEquals(0f, LyricsTimingEngine.cssEase(0f), 1e-4f)
        assertEquals(1f, LyricsTimingEngine.cssEase(1f), 1e-4f)
        assertEquals(1f, LyricsTimingEngine.cssEase(2f), 1e-4f)
        assertTrue(LyricsTimingEngine.cssEase(0.5f) > 0.7f)

        val parsed = LyricsParser.parse("[00:02.00]<00:02.00>Looooong <00:04.20>end\n[00:06.00]Next line")
        assertEquals(-1, LyricsTimingEngine.findActiveLineIndex(parsed.syncedLines, 500L))
        assertEquals(0, LyricsTimingEngine.findActiveLineIndex(parsed.syncedLines, 2_000L))
        assertEquals(1, LyricsTimingEngine.findActiveLineIndex(parsed.syncedLines, 6_500L))

        val line0 = parsed.syncedLines[0]
        val tokens = LyricsTimingEngine.tokenizeLine(line0)
        val firstWord = tokens.first { !it.space }

        // Before start -> null
        assertNull(LyricsTimingEngine.tokenHighlight(firstWord, line0, 1_500L))

        // Mid-word (>1500ms duration triggers glow)
        val mid = LyricsTimingEngine.tokenHighlight(firstWord, line0, 2_500L)
        assertNotNull(mid)
        assertEquals(1f, mid!!.opacity, 1e-4f)
        assertTrue(mid.glowRem > 0f)
        assertTrue(mid.clear > mid.solid)

        // Past exit + EXIT_FADE_MS -> null
        val exit = LyricsTimingEngine.lineExitMs(line0)
        assertNull(LyricsTimingEngine.tokenHighlight(firstWord, line0, exit + 500L))
    }
}
