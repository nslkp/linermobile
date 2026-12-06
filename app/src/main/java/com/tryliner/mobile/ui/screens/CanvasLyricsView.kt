package com.tryliner.mobile.ui.screens

import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.tryliner.mobile.core.lyrics.LyricToken
import com.tryliner.mobile.core.lyrics.LyricsTimingEngine
import com.tryliner.mobile.core.model.ParsedLyrics
import com.tryliner.mobile.core.model.SyncedLine
import kotlinx.coroutines.isActive
import kotlin.math.abs

private data class WrappedWord(
    val token: LyricToken,
    val x: Float,
    val yOffset: Float,
    val width: Float,
)

private data class LaidOutLine(
    val index: Int,
    val line: SyncedLine,
    val topY: Float,
    val height: Float,
    val words: List<WrappedWord>,
)

/**
 * 100% custom Jetpack Compose `Canvas` word-level synced lyrics renderer —
 * 1:1 port of `src/features/lyrics/canvas` (`drawWord.ts`, `timing.ts`, `edgeFog.ts`, `scrollFollow.ts`).
 *
 * Features:
 * - Real-time 60fps per-word horizontal linear gradient sweep (`SWIPE_LEAD_RATIO`, `SWIPE_DURATION_RATIO`)
 * - Long-word (> 1500ms) soft luminous shadow glow
 * - Smooth spring-damped auto-scroll to active line + manual scroll override with auto-resume
 * - Tap any lyric line to seek directly to its timestamp
 * - Top & bottom translucent edge fog
 */
@Composable
fun CanvasLyricsView(
    parsed: ParsedLyrics,
    positionMs: Long,
    onSeekTo: (Long) -> Unit,
    fontScale: Float = 1.0f,
    isPlaying: Boolean = true,
    playbackRate: Float = 1.0f,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var userScrollOffset by remember { mutableFloatStateOf(0f) }
    var manualScrollActive by remember { mutableStateOf(false) }
    var lastManualTouchMs by remember { mutableLongStateOf(0L) }

    // Smooth 60fps+ frame interpolation between 100ms ExoPlayer ticks for silky word sweeps
    var smoothPositionMs by remember { mutableLongStateOf(positionMs) }
    val latestBasePos by rememberUpdatedState(positionMs)
    val latestRate by rememberUpdatedState(playbackRate)
    var anchorTimeNs by remember { mutableLongStateOf(System.nanoTime()) }
    var anchorPosMs by remember { mutableLongStateOf(positionMs) }

    LaunchedEffect(positionMs) {
        anchorPosMs = positionMs
        anchorTimeNs = System.nanoTime()
        smoothPositionMs = positionMs
    }

    LaunchedEffect(isPlaying) {
        if (!isPlaying) {
            smoothPositionMs = latestBasePos
            return@LaunchedEffect
        }
        while (isActive) {
            val nowNs = withFrameNanos { it }
            val elapsedMs = ((nowNs - anchorTimeNs) / 1_000_000.0 * latestRate).toLong().coerceIn(0L, 250L)
            smoothPositionMs = anchorPosMs + elapsedMs
        }
    }

    val baseTextPx = with(density) { (26f * fontScale).dp.toPx() }
    val bgTextPx = baseTextPx * 0.78f
    val lineHeightPx = baseTextPx * 1.32f
    val lineGapPx = with(density) { 24.dp.toPx() }
    val horizontalPadPx = with(density) { 20.dp.toPx() }

    val basePaint = remember(baseTextPx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = baseTextPx
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            isSubpixelText = true
        }
    }
    val highlightPaint = remember(baseTextPx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = baseTextPx
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            isSubpixelText = true
        }
    }

    val laidOutLines = remember(parsed.syncedLines, canvasSize.width, baseTextPx) {
        val availWidth = (canvasSize.width - horizontalPadPx * 2f).coerceAtLeast(120f)
        var cursorY = 0f
        parsed.syncedLines.mapIndexed { idx, line ->
            val tokens = LyricsTimingEngine.tokenizeLine(line)
            val wrapped = mutableListOf<WrappedWord>()
            var curX = 0f
            var curRowY = baseTextPx

            for (tok in tokens) {
                basePaint.textSize = if (tok.background) bgTextPx else baseTextPx
                val w = basePaint.measureText(tok.text)
                if (!tok.space && curX > 0f && curX + w > availWidth) {
                    curX = 0f
                    curRowY += lineHeightPx
                }
                if (!tok.space) {
                    wrapped.add(WrappedWord(tok, curX, curRowY, w))
                }
                curX += w
            }

            val totalH = (curRowY + baseTextPx * 0.35f).coerceAtLeast(lineHeightPx)
            val laid = LaidOutLine(
                index = idx,
                line = line,
                topY = cursorY,
                height = totalH,
                words = wrapped,
            )
            cursorY += totalH + lineGapPx
            laid
        }
    }

    val activeIdx = remember(parsed.syncedLines, smoothPositionMs) {
        LyricsTimingEngine.findActiveLineIndex(parsed.syncedLines, smoothPositionMs)
    }

    // Resume auto-scroll 4 seconds after manual drag
    LaunchedEffect(lastManualTouchMs) {
        if (manualScrollActive) {
            kotlinx.coroutines.delay(4_000L)
            manualScrollActive = false
        }
    }

    val targetScrollY = remember(activeIdx, laidOutLines, canvasSize.height) {
        val focusY = canvasSize.height * 0.34f
        val activeLine = laidOutLines.getOrNull(activeIdx)
        if (activeLine != null) {
            (activeLine.topY - focusY).coerceAtLeast(0f)
        } else {
            0f
        }
    }

    val animatedAutoScroll by animateFloatAsState(
        targetValue = targetScrollY,
        animationSpec = tween(durationMillis = 480, easing = androidx.compose.animation.core.CubicBezierEasing(0.22f, 1f, 0.36f, 1f)),
        label = "lyrics_auto_scroll",
    )

    val maxScroll = remember(laidOutLines, canvasSize.height) {
        val last = laidOutLines.lastOrNull()
        if (last != null) (last.topY + last.height - canvasSize.height * 0.45f).coerceAtLeast(0f) else 0f
    }

    LaunchedEffect(manualScrollActive, animatedAutoScroll) {
        if (!manualScrollActive) {
            userScrollOffset = animatedAutoScroll
        }
    }

    val currentScrollY = if (manualScrollActive) userScrollOffset.coerceIn(0f, maxScroll) else animatedAutoScroll
    val latestScrollY by rememberUpdatedState(currentScrollY)
    val latestMaxScroll by rememberUpdatedState(maxScroll)
    val latestOnSeekTo by rememberUpdatedState(onSeekTo)

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { canvasSize = it }
            .pointerInput(laidOutLines) {
                detectTapGestures { tapOffset ->
                    val contentY = tapOffset.y + latestScrollY
                    val hit = laidOutLines.firstOrNull { contentY >= it.topY - 12f && contentY <= it.topY + it.height + 12f }
                    if (hit != null && hit.line.timeMs >= 0L) {
                        manualScrollActive = false
                        latestOnSeekTo(hit.line.timeMs)
                    }
                }
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = {
                        manualScrollActive = true
                        userScrollOffset = latestScrollY
                        lastManualTouchMs = System.currentTimeMillis()
                    },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        userScrollOffset = (userScrollOffset - dragAmount).coerceIn(0f, latestMaxScroll)
                        lastManualTouchMs = System.currentTimeMillis()
                    },
                )
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val viewH = size.height
            val fogTop = viewH * 0.14f
            val fogBottom = viewH * 0.84f

            drawIntoCanvas { canvas ->
                val native = canvas.nativeCanvas

                for (item in laidOutLines) {
                    val lineTop = item.topY - currentScrollY
                    val lineBottom = lineTop + item.height
                    if (lineBottom < -60f || lineTop > viewH + 60f) continue

                    val isActive = item.index == activeIdx
                    val isPast = activeIdx >= 0 && item.index < activeIdx
                    val dist = if (activeIdx >= 0) abs(item.index - activeIdx) else item.index

                    // Edge fog alpha multiplier
                    val centerY = (lineTop + lineBottom) * 0.5f
                    val edgeAlpha = when {
                        centerY < fogTop -> (centerY / fogTop.coerceAtLeast(1f)).coerceIn(0f, 1f)
                        centerY > fogBottom -> ((viewH - centerY) / (viewH - fogBottom).coerceAtLeast(1f)).coerceIn(0f, 1f)
                        else -> 1f
                    }

                    val baseAlpha = when {
                        !parsed.isSynced -> 0.88f
                        isActive -> 0.34f
                        isPast -> 0.24f
                        dist == 1 -> 0.42f
                        else -> 0.28f
                    } * edgeAlpha

                    for (w in item.words) {
                        val drawX = horizontalPadPx + w.x
                        val drawY = lineTop + w.yOffset
                        val tSize = if (w.token.background) bgTextPx else baseTextPx

                        // 1. Base muted text pass
                        basePaint.textSize = tSize
                        basePaint.shader = null
                        basePaint.clearShadowLayer()
                        basePaint.color = android.graphics.Color.argb(
                            (baseAlpha * 255f).toInt().coerceIn(0, 255),
                            255,
                            255,
                            255,
                        )
                        native.drawText(w.token.text, drawX, drawY, basePaint)

                        // 2. Active word-level sweep highlight pass
                        if (parsed.isSynced) {
                            val hl = LyricsTimingEngine.tokenHighlight(w.token, item.line, smoothPositionMs)
                            if (hl != null && hl.opacity > 0.01f && hl.clear > 0f) {
                                val finalOpacity = (hl.opacity * edgeAlpha).coerceIn(0f, 1f)
                                highlightPaint.textSize = tSize
                                if (hl.glowRem > 0.01f) {
                                    highlightPaint.setShadowLayer(
                                        hl.glowRem * 16f,
                                        0f,
                                        0f,
                                        android.graphics.Color.argb((finalOpacity * 210).toInt(), 255, 255, 255),
                                    )
                                } else {
                                    highlightPaint.clearShadowLayer()
                                }

                                if (hl.solid >= 0.998f) {
                                    highlightPaint.shader = null
                                    highlightPaint.color = android.graphics.Color.argb(
                                        (finalOpacity * 255f).toInt().coerceIn(0, 255),
                                        255,
                                        255,
                                        255,
                                    )
                                } else {
                                    val wPx = w.width.coerceAtLeast(1f)
                                    val sStop = hl.solid.coerceIn(0f, 0.998f)
                                    val cStop = (hl.clear + 1f / wPx).coerceIn(sStop + 0.001f, 1f)
                                    val fullWhite = android.graphics.Color.argb(
                                        (finalOpacity * 255f).toInt().coerceIn(0, 255),
                                        255,
                                        255,
                                        255,
                                    )
                                    val clearWhite = android.graphics.Color.argb(0, 255, 255, 255)
                                    highlightPaint.color = android.graphics.Color.WHITE
                                    highlightPaint.shader = LinearGradient(
                                        drawX,
                                        drawY,
                                        drawX + wPx,
                                        drawY,
                                        intArrayOf(fullWhite, fullWhite, clearWhite, clearWhite),
                                        floatArrayOf(0f, sStop, cStop, 1f),
                                        Shader.TileMode.CLAMP,
                                    )
                                }
                                native.drawText(w.token.text, drawX, drawY, highlightPaint)
                            }
                        }
                    }
                }
            }
        }
    }
}
