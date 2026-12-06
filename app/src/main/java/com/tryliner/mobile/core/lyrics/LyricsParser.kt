package com.tryliner.mobile.core.lyrics

import com.tryliner.mobile.core.model.ParsedLyrics
import com.tryliner.mobile.core.model.SyncedLine
import com.tryliner.mobile.core.model.WordData
import kotlinx.serialization.json.*

/**
 * 1:1 port of `src/features/lyrics/engine/lyricsParser.ts` plus native Kotlin parsers
 * for Musixmatch Richsync, Musixmatch Subtitles, TTML (word/syllable/line/untimed),
 * Enhanced LRC, Standard LRC, QRC, and Plain lyrics.
 */
object LyricsParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val LRC_LINE_REGEX = Regex("""((?:\[\d{1,3}:\d{2}(?:[.:]\d{1,3})?])+)\s*(.*)""")
    private val LRC_TAG_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val ENHANCED_WORD_REGEX = Regex("""<(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?>([^<]*)""")
    private val QRC_LINE_REGEX = Regex("""\[(\d+),(\d+)](.*)""")
    private val QRC_WORD_REGEX = Regex("""([^(]*)\((\d+),(\d+)\)""")
    private val TTML_ROOT = Regex("""<tt\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val TTML_BODY = Regex("""<body\b[^>]*>([\s\S]*)</body>""", RegexOption.IGNORE_CASE)
    private val TTML_P = Regex("""<p\b([^>]*)>([\s\S]*?)</p>""", RegexOption.IGNORE_CASE)
    private val TTML_SPAN_TAG = Regex("""<(/?)span\b([^>]*)>""", RegexOption.IGNORE_CASE)
    private val ATTR_REGEX = Regex("""([\w:.-]+)\s*=\s*"([^"]*)"""")

    private val NAMED_ENTITIES = mapOf(
        "amp" to "&",
        "lt" to "<",
        "gt" to ">",
        "quot" to "\"",
        "apos" to "'",
        "nbsp" to " ",
    )

    fun parse(raw: String?, format: String? = null, songDurationMs: Long? = null): ParsedLyrics {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return ParsedLyrics(emptyList(), null)

        val lines = tryParseRichsync(trimmed)
            ?: tryParseMxmSubtitles(trimmed)
            ?: tryParseTtml(trimmed)
            ?: tryParseQrc(trimmed)
            ?: tryParseLrc(trimmed, songDurationMs)

        if (lines != null && lines.isNotEmpty()) {
            val normalized = fillMissingDurations(lines, songDurationMs)
            val plain = normalized.joinToString("\n") { it.text }.trim().ifEmpty { null }
            return ParsedLyrics(normalized, plain)
        }

        // Plain untimed lyrics
        val plainLines = trimmed.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val synced = plainLines.map { SyncedLine(timeMs = 0L, durationMs = 0L, text = it) }
        return ParsedLyrics(synced, trimmed)
    }

    fun applyOffset(parsed: ParsedLyrics, offsetMs: Long): ParsedLyrics {
        if (offsetMs == 0L) return parsed
        return parsed.copy(
            syncedLines = parsed.syncedLines.map { line ->
                line.copy(
                    timeMs = (line.timeMs + offsetMs).coerceAtLeast(0L),
                    words = line.words.map { w ->
                        w.copy(
                            timeMs = (w.timeMs + offsetMs).coerceAtLeast(0L),
                            endMs = (w.endMs + offsetMs).coerceAtLeast(0L),
                        )
                    },
                )
            },
        )
    }

    private fun tryParseRichsync(raw: String): List<SyncedLine>? {
        if (!raw.startsWith("[")) return null
        val arr = runCatching { json.decodeFromString<JsonArray>(raw) }.getOrNull() ?: return null
        if (arr.isEmpty()) return null
        val first = arr.first() as? JsonObject ?: return null
        if (first["ts"]?.jsonPrimitive?.doubleOrNull == null) return null

        return arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val ts = obj["ts"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            val te = obj["te"]?.jsonPrimitive?.doubleOrNull ?: ts
            val startMs = Math.round(ts * 1000.0)
            val endMs = Math.round(te * 1000.0)
            val durationMs = (endMs - startMs).coerceAtLeast(0L)

            val rawWords = obj["l"] as? JsonArray ?: JsonArray(emptyList())
            val merged = mutableListOf<Pair<String, Double?>>()
            for (w in rawWords) {
                val wo = w as? JsonObject ?: continue
                val c = wo["c"]?.jsonPrimitive?.contentOrNull ?: continue
                val o = wo["o"]?.jsonPrimitive?.doubleOrNull
                if (c.isBlank()) {
                    if (merged.isNotEmpty()) {
                        val last = merged.removeAt(merged.lastIndex)
                        merged.add((last.first + c) to last.second)
                    }
                } else {
                    merged.add(c to o)
                }
            }

            val text = merged.joinToString("") { it.first }
            val firstOffsetMs = merged.firstOrNull()?.second?.let { Math.round(it * 1000.0) } ?: 0L
            val isAbsoluteLine = startMs > 0L && firstOffsetMs >= startMs
            val words = merged.mapIndexed { i, (wText, oSec) ->
                val rawOff = Math.round((oSec ?: 0.0) * 1000.0)
                val wordStart = if (isAbsoluteLine) rawOff else startMs + rawOff
                val nextO = merged.getOrNull(i + 1)?.second
                val nextStart = if (nextO != null) {
                    val nr = Math.round(nextO * 1000.0)
                    if (isAbsoluteLine) nr else startMs + nr
                } else {
                    endMs
                }
                WordData(
                    timeMs = wordStart,
                    endMs = nextStart.coerceAtLeast(wordStart),
                    text = wText,
                )
            }

            SyncedLine(
                timeMs = startMs,
                durationMs = durationMs,
                text = text,
                words = words,
            )
        }
    }

    private fun tryParseMxmSubtitles(raw: String): List<SyncedLine>? {
        if (!raw.startsWith("[")) return null
        val arr = runCatching { json.decodeFromString<JsonArray>(raw) }.getOrNull() ?: return null
        if (arr.isEmpty()) return null
        val first = arr.first() as? JsonObject ?: return null
        if (first["time"]?.jsonObject?.get("total")?.jsonPrimitive?.doubleOrNull == null) return null

        return arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val text = obj["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (text.isEmpty()) return@mapNotNull null
            val sec = obj["time"]?.jsonObject?.get("total")?.jsonPrimitive?.doubleOrNull ?: 0.0
            SyncedLine(timeMs = Math.round(sec * 1000.0), durationMs = 0L, text = text)
        }
    }

    private fun tryParseTtml(raw: String): List<SyncedLine>? {
        if (!TTML_ROOT.containsMatchIn(raw)) return null
        val body = TTML_BODY.find(raw)?.groupValues?.get(1) ?: raw
        val result = mutableListOf<SyncedLine>()

        for (pMatch in TTML_P.findAll(body)) {
            val attrs = parseXmlAttrs(pMatch.groupValues[1])
            val inner = pMatch.groupValues[2]
            val pBegin = attrs["begin"]?.let(::parseTtmlTimeMs)
            val pEnd = attrs["end"]?.let(::parseTtmlTimeMs)

            val timedWords = parseTtmlTimedSpans(inner)

            if (timedWords.isNotEmpty()) {
                val startMs = pBegin ?: timedWords.first().timeMs
                val endMs = pEnd ?: timedWords.last().endMs
                val combinedText = buildString {
                    timedWords.forEachIndexed { idx, w ->
                        append(w.text)
                        if (idx < timedWords.lastIndex && !w.text.endsWith(" ") && !timedWords[idx + 1].text.startsWith(" ")) {
                            append(' ')
                        }
                    }
                }.trim()
                val spacedWords = timedWords.mapIndexed { idx, w ->
                    val needsSpace = idx < timedWords.lastIndex &&
                        !w.text.endsWith(" ") &&
                        !timedWords[idx + 1].text.startsWith(" ")
                    if (needsSpace) w.copy(text = w.text + " ") else w
                }
                result.add(
                    SyncedLine(
                        timeMs = startMs,
                        durationMs = (endMs - startMs).coerceAtLeast(0L),
                        text = combinedText,
                        words = spacedWords,
                    ),
                )
            } else {
                val clean = decodeXmlEntities(
                    inner.replace(Regex("\\s+"), " ")
                        .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
                        .replace(Regex("<[^>]*>"), ""),
                )
                for (sub in clean.split("\n")) {
                    val text = sub.trim()
                    if (text.isNotEmpty()) {
                        val startMs = pBegin ?: 0L
                        val durMs = if (pBegin != null && pEnd != null) (pEnd - pBegin).coerceAtLeast(0L) else 0L
                        result.add(SyncedLine(timeMs = startMs, durationMs = durMs, text = text))
                    }
                }
            }
        }
        return result.takeIf { it.isNotEmpty() }
    }

    /**
     * Parses both flat TTML `<span begin="..." end="...">` and Apple Music nested
     * background vocal spans `<span ttm:role="x-bg">(<span begin="..." end="...">yeah</span>)</span>`.
     */
    private fun parseTtmlTimedSpans(inner: String): List<WordData> {
        data class OpenSpan(
            val beginMs: Long?,
            val endMs: Long?,
            val isBg: Boolean,
            val contentStart: Int,
            var hasTimedChild: Boolean = false,
        )

        val stack = ArrayDeque<OpenSpan>()
        val words = mutableListOf<WordData>()

        for (match in TTML_SPAN_TAG.findAll(inner)) {
            val isClosing = match.groupValues[1] == "/"
            if (!isClosing) {
                val attrs = parseXmlAttrs(match.groupValues[2])
                val beginMs = attrs["begin"]?.let(::parseTtmlTimeMs)
                val endMs = attrs["end"]?.let(::parseTtmlTimeMs)
                val role = attrs["ttm:role"] ?: attrs["role"]
                val inheritedBg = stack.lastOrNull()?.isBg == true
                val isBg = inheritedBg || role == "x-bg"
                if (beginMs != null) {
                    stack.lastOrNull()?.hasTimedChild = true
                }
                val isSelfClosing = match.groupValues[2].trimEnd().endsWith("/")
                if (!isSelfClosing) {
                    stack.addLast(
                        OpenSpan(
                            beginMs = beginMs,
                            endMs = endMs,
                            isBg = isBg,
                            contentStart = match.range.last + 1,
                        ),
                    )
                }
            } else if (stack.isNotEmpty()) {
                val closed = stack.removeLast()
                if (closed.beginMs != null && !closed.hasTimedChild) {
                    val rawInner = inner.substring(closed.contentStart, match.range.first)
                    val spanText = decodeXmlEntities(rawInner.replace(Regex("<[^>]*>"), ""))
                    if (spanText.isNotEmpty()) {
                        val sEnd = closed.endMs ?: (closed.beginMs + 300L)
                        words.add(
                            WordData(
                                timeMs = closed.beginMs,
                                endMs = sEnd.coerceAtLeast(closed.beginMs),
                                text = spanText,
                                isBackground = closed.isBg,
                            ),
                        )
                    }
                }
                if (closed.hasTimedChild || closed.beginMs != null) {
                    stack.lastOrNull()?.hasTimedChild = true
                }
            }
        }
        return words
    }

    private fun tryParseQrc(raw: String): List<SyncedLine>? {
        val out = mutableListOf<SyncedLine>()
        for (line in raw.lines()) {
            val m = QRC_LINE_REGEX.matchEntire(line.trim()) ?: continue
            val startMs = m.groupValues[1].toLongOrNull() ?: continue
            val durMs = m.groupValues[2].toLongOrNull() ?: 0L
            val content = m.groupValues[3]
            val words = QRC_WORD_REGEX.findAll(content).mapNotNull { wm ->
                val text = wm.groupValues[1]
                val ws = wm.groupValues[2].toLongOrNull() ?: return@mapNotNull null
                val wd = wm.groupValues[3].toLongOrNull() ?: 0L
                if (text.isEmpty()) return@mapNotNull null
                WordData(ws, ws + wd, text)
            }.toList()
            val fullText = if (words.isNotEmpty()) words.joinToString("") { it.text } else content.trim()
            if (fullText.isNotBlank()) {
                out.add(SyncedLine(startMs, durMs, fullText, words = words))
            }
        }
        return out.takeIf { it.isNotEmpty() }
    }

    private fun tryParseLrc(raw: String, songDurationMs: Long?): List<SyncedLine>? {
        val out = mutableListOf<SyncedLine>()
        for (rawLine in raw.lines()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue
            val match = LRC_LINE_REGEX.matchEntire(trimmed) ?: continue
            val tagsPart = match.groupValues[1]
            val rest = match.groupValues[2].trim()

            val timestamps = LRC_TAG_REGEX.findAll(tagsPart).map { m ->
                parseMinutesSecondsMs(m.groupValues[1], m.groupValues[2], m.groupValues[3])
            }.toList()
            if (timestamps.isEmpty()) continue

            val enhancedMatches = ENHANCED_WORD_REGEX.findAll(rest).toList()
            if (enhancedMatches.isNotEmpty()) {
                val words = enhancedMatches.mapIndexed { idx, wm ->
                    val ws = parseMinutesSecondsMs(wm.groupValues[1], wm.groupValues[2], wm.groupValues[3])
                    val nextWs = enhancedMatches.getOrNull(idx + 1)?.let { n ->
                        parseMinutesSecondsMs(n.groupValues[1], n.groupValues[2], n.groupValues[3])
                    } ?: (ws + 450L)
                    WordData(ws, nextWs.coerceAtLeast(ws), wm.groupValues[4])
                }.filter { it.text.isNotEmpty() }
                val text = words.joinToString("") { it.text }.trim()
                for (ts in timestamps) {
                    val dur = words.lastOrNull()?.let { (it.endMs - ts).coerceAtLeast(0L) } ?: 0L
                    out.add(SyncedLine(timeMs = ts, durationMs = dur, text = text, words = words))
                }
            } else {
                val isInstrumental = rest.isEmpty() || rest == "♪" || rest == "♫" || rest == "..."
                for (ts in timestamps) {
                    out.add(
                        SyncedLine(
                            timeMs = ts,
                            durationMs = 0L,
                            text = if (isInstrumental) "" else rest,
                            isInstrumental = isInstrumental,
                        ),
                    )
                }
            }
        }
        if (out.isEmpty()) return null
        return out.sortedBy { it.timeMs }
    }

    private fun fillMissingDurations(lines: List<SyncedLine>, songDurationMs: Long?): List<SyncedLine> {
        return lines.mapIndexed { idx, line ->
            if (line.durationMs > 0L) return@mapIndexed line
            val next = lines.getOrNull(idx + 1)
            val inferred = when {
                next != null && next.timeMs > line.timeMs -> next.timeMs - line.timeMs
                songDurationMs != null && songDurationMs > line.timeMs -> (songDurationMs - line.timeMs).coerceAtMost(8_000L)
                else -> 4_000L
            }
            line.copy(durationMs = inferred.coerceAtLeast(500L))
        }
    }

    private fun parseMinutesSecondsMs(minStr: String, secStr: String, fracStr: String): Long {
        val m = minStr.toLongOrNull() ?: 0L
        val s = secStr.toLongOrNull() ?: 0L
        val ms = when (fracStr.length) {
            0 -> 0L
            1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
            2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
            else -> fracStr.take(3).toLongOrNull() ?: 0L
        }
        return (m * 60L + s) * 1000L + ms
    }

    fun parseTtmlTimeMs(raw: String): Long? {
        val v = raw.trim()
        if (v.endsWith("ms")) return v.dropLast(2).toDoubleOrNull()?.let { Math.round(it) }
        if (v.endsWith("s")) return v.dropLast(1).toDoubleOrNull()?.let { Math.round(it * 1000.0) }
        val parts = v.split(":")
        return when (parts.size) {
            1 -> parts[0].toDoubleOrNull()?.let { Math.round(it * 1000.0) }
            2 -> {
                val m = parts[0].toLongOrNull() ?: return null
                val s = parts[1].toDoubleOrNull() ?: return null
                m * 60_000L + Math.round(s * 1000.0)
            }
            3 -> {
                val h = parts[0].toLongOrNull() ?: return null
                val m = parts[1].toLongOrNull() ?: return null
                val s = parts[2].toDoubleOrNull() ?: return null
                h * 3_600_000L + m * 60_000L + Math.round(s * 1000.0)
            }
            else -> null
        }
    }

    private fun parseXmlAttrs(raw: String): Map<String, String> =
        ATTR_REGEX.findAll(raw).associate { it.groupValues[1] to it.groupValues[2] }

    fun decodeXmlEntities(text: String): String {
        return Regex("&(#x[0-9a-f]+|#\\d+|[a-z]+);", RegexOption.IGNORE_CASE).replace(text) { m ->
            val entity = m.groupValues[1].lowercase()
            when {
                entity.startsWith("#x") -> entity.drop(2).toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value
                entity.startsWith("#") -> entity.drop(1).toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value
                else -> NAMED_ENTITIES[entity] ?: m.value
            }
        }
    }
}
