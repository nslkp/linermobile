package com.tryliner.mobile.ui.icons

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 100% custom vector & Canvas iconography — ZERO Material Icons.
 * Includes the exact Liner SVG mark from `src/assets/logo.svg` (`viewBox="0 0 45 35"`).
 */
@Composable
fun LinerBrandLogo(
    tint: Color,
    modifier: Modifier = Modifier,
    width: Dp = 28.dp,
) {
    val height = width * (35f / 45f)
    Canvas(modifier = modifier.size(width, height)) {
        val sx = size.width / 45f
        val sy = size.height / 35f
        val path = PathParser().parsePathString(
            "M4 0C1.79086 0 0 1.79086 0 4V27.2081C0 30.2751 3.30951 32.201 5.97608 30.6859L13.9629 26.1478C16.6295 24.6327 19.939 26.5587 19.939 29.6256V31C19.939 33.2091 21.7298 35 23.939 35H41C43.2091 35 45 33.2091 45 31V27.5586C45 25.3494 43.2091 23.5586 41 23.5586H35.2783C33.0691 23.5586 31.2783 21.7677 31.2783 19.5586V10.0519C31.2783 6.98497 27.9688 5.05899 25.3022 6.57411L17.3153 11.1121C14.6488 12.6273 11.3393 10.7013 11.3393 7.63433V4C11.3393 1.79086 9.54843 0 7.33929 0H4Z",
        ).toPath()
        val matrix = androidx.compose.ui.graphics.Matrix().apply { scale(sx, sy) }
        path.transform(matrix)
        drawPath(path, color = tint, style = Fill)
    }
}

enum class LinerIcon {
    HOME,
    LIBRARY,
    SEARCH,
    SETTINGS,
    QUEUE,
    LYRICS,
    HEART_OUTLINE,
    HEART_FILLED,
    SKIP_NEXT,
    SKIP_PREV,
    SHUFFLE,
    REPEAT,
    REPEAT_ONE,
    EQUALIZER,
    SPEED,
    VOLUME_HIGH,
    VOLUME_LOW,
    VOLUME_MUTE,
    BACK,
    UP,
    DOWN,
    CLOSE,
    PLUS,
    CHECK,
    MORE,
    FRIENDS,
    PROFILE,
    BELL,
    DOWNLOAD,
    FOLDER,
    CACHE,
    RADIO,
    SHARE,
    TRASH,
    EDIT,
    IMAGE,
    REORDER,
    EYE,
    EYE_OFF,
    SPARKLES,
    ACTIVITY,
    GLOBE,
    LOCK,
}

/**
 * Smoothly morphs between Play triangle and Pause twin bars matching desktop `PlayerMorphIcon`.
 */
@Composable
fun PlayPauseMorphIcon(
    isPlaying: Boolean,
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    val progress by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = tween(durationMillis = 220),
        label = "playPauseMorph",
    )
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val pad = w * 0.14f
        if (progress < 0.5f) {
            val t = progress * 2f
            val path = Path().apply {
                moveTo(pad + w * 0.08f, pad)
                lineTo(w - pad - t * w * 0.12f, h * 0.5f - t * h * 0.3f)
                lineTo(w - pad - t * w * 0.12f, h * 0.5f + t * h * 0.3f)
                lineTo(pad + w * 0.08f, h - pad)
                close()
            }
            drawPath(path, tint)
        } else {
            val barW = w * 0.24f
            val barH = h * 0.72f
            val top = (h - barH) * 0.5f
            val radius = CornerRadius(barW * 0.38f, barW * 0.38f)
            drawRoundRect(tint, Offset(w * 0.20f, top), Size(barW, barH), radius)
            drawRoundRect(tint, Offset(w * 0.56f, top), Size(barW, barH), radius)
        }
    }
}

@Composable
fun LinerVectorIcon(
    icon: LinerIcon,
    tint: Color,
    size: Dp = 20.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = w * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val thinStroke = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)

        when (icon) {
            LinerIcon.HOME -> {
                val p = Path().apply {
                    moveTo(w * 0.14f, h * 0.48f)
                    lineTo(w * 0.50f, h * 0.16f)
                    lineTo(w * 0.86f, h * 0.48f)
                    moveTo(w * 0.23f, h * 0.44f)
                    lineTo(w * 0.23f, h * 0.84f)
                    lineTo(w * 0.77f, h * 0.84f)
                    lineTo(w * 0.77f, h * 0.44f)
                }
                drawPath(p, tint, style = stroke)
            }
            LinerIcon.LIBRARY -> {
                drawLine(tint, Offset(w * 0.22f, h * 0.20f), Offset(w * 0.22f, h * 0.82f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.48f, h * 0.20f), Offset(w * 0.48f, h * 0.82f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.72f, h * 0.22f), Offset(w * 0.84f, h * 0.80f), stroke.width, StrokeCap.Round)
            }
            LinerIcon.SEARCH -> {
                drawCircle(tint, radius = w * 0.29f, center = Offset(w * 0.44f, h * 0.44f), style = stroke)
                drawLine(tint, Offset(w * 0.66f, h * 0.66f), Offset(w * 0.86f, h * 0.86f), stroke.width, StrokeCap.Round)
            }
            LinerIcon.SETTINGS -> {
                drawCircle(tint, radius = w * 0.16f, center = Offset(w * 0.5f, h * 0.5f), style = stroke)
                drawCircle(tint, radius = w * 0.34f, center = Offset(w * 0.5f, h * 0.5f), style = thinStroke)
                for (i in 0 until 6) {
                    val ang = i * Math.PI / 3.0
                    val x1 = w * 0.5f + kotlin.math.cos(ang).toFloat() * w * 0.34f
                    val y1 = h * 0.5f + kotlin.math.sin(ang).toFloat() * h * 0.34f
                    val x2 = w * 0.5f + kotlin.math.cos(ang).toFloat() * w * 0.44f
                    val y2 = h * 0.5f + kotlin.math.sin(ang).toFloat() * h * 0.44f
                    drawLine(tint, Offset(x1, y1), Offset(x2, y2), stroke.width, StrokeCap.Round)
                }
            }
            LinerIcon.QUEUE -> {
                drawLine(tint, Offset(w * 0.16f, h * 0.26f), Offset(w * 0.84f, h * 0.26f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.16f, h * 0.50f), Offset(w * 0.84f, h * 0.50f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.16f, h * 0.74f), Offset(w * 0.56f, h * 0.74f), stroke.width, StrokeCap.Round)
            }
            LinerIcon.LYRICS -> {
                drawRoundRect(tint, Offset(w * 0.16f, h * 0.16f), Size(w * 0.68f, h * 0.54f), CornerRadius(w * 0.14f), style = stroke)
                drawLine(tint, Offset(w * 0.32f, h * 0.36f), Offset(w * 0.68f, h * 0.36f), thinStroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.32f, h * 0.52f), Offset(w * 0.56f, h * 0.52f), thinStroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.36f, h * 0.70f), Offset(w * 0.26f, h * 0.84f), stroke.width, StrokeCap.Round)
            }
            LinerIcon.HEART_OUTLINE, LinerIcon.HEART_FILLED -> {
                val p = heartPath(w, h)
                drawPath(p, tint, style = if (icon == LinerIcon.HEART_FILLED) Fill else stroke)
            }
            LinerIcon.SKIP_NEXT -> {
                val p = Path().apply {
                    moveTo(w * 0.18f, h * 0.22f)
                    lineTo(w * 0.64f, h * 0.50f)
                    lineTo(w * 0.18f, h * 0.78f)
                    close()
                }
                drawPath(p, tint, style = Fill)
                drawRoundRect(tint, Offset(w * 0.70f, h * 0.22f), Size(w * 0.13f, h * 0.56f), CornerRadius(w * 0.05f))
            }
            LinerIcon.SKIP_PREV -> {
                val p = Path().apply {
                    moveTo(w * 0.82f, h * 0.22f)
                    lineTo(w * 0.36f, h * 0.50f)
                    lineTo(w * 0.82f, h * 0.78f)
                    close()
                }
                drawPath(p, tint, style = Fill)
                drawRoundRect(tint, Offset(w * 0.17f, h * 0.22f), Size(w * 0.13f, h * 0.56f), CornerRadius(w * 0.05f))
            }
            LinerIcon.SHUFFLE -> {
                val p1 = Path().apply {
                    moveTo(w * 0.14f, h * 0.30f)
                    lineTo(w * 0.34f, h * 0.30f)
                    lineTo(w * 0.64f, h * 0.70f)
                    lineTo(w * 0.84f, h * 0.70f)
                }
                val p2 = Path().apply {
                    moveTo(w * 0.14f, h * 0.70f)
                    lineTo(w * 0.34f, h * 0.70f)
                    lineTo(w * 0.64f, h * 0.30f)
                    lineTo(w * 0.84f, h * 0.30f)
                }
                drawPath(p1, tint, style = stroke)
                drawPath(p2, tint, style = stroke)
                drawArrowTip(tint, Offset(w * 0.84f, h * 0.30f), w * 0.11f, stroke)
                drawArrowTip(tint, Offset(w * 0.84f, h * 0.70f), w * 0.11f, stroke)
            }
            LinerIcon.REPEAT, LinerIcon.REPEAT_ONE -> {
                val p = Path().apply {
                    moveTo(w * 0.18f, h * 0.44f)
                    lineTo(w * 0.18f, h * 0.30f)
                    lineTo(w * 0.82f, h * 0.30f)
                    moveTo(w * 0.82f, h * 0.56f)
                    lineTo(w * 0.82f, h * 0.70f)
                    lineTo(w * 0.18f, h * 0.70f)
                }
                drawPath(p, tint, style = stroke)
                drawArrowTip(tint, Offset(w * 0.82f, h * 0.30f), w * 0.10f, stroke)
                if (icon == LinerIcon.REPEAT_ONE) {
                    drawCircle(tint, radius = w * 0.10f, center = Offset(w * 0.5f, h * 0.5f))
                }
            }
            LinerIcon.EQUALIZER -> {
                drawLine(tint, Offset(w * 0.24f, h * 0.20f), Offset(w * 0.24f, h * 0.80f), thinStroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.50f, h * 0.20f), Offset(w * 0.50f, h * 0.80f), thinStroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.76f, h * 0.20f), Offset(w * 0.76f, h * 0.80f), thinStroke.width, StrokeCap.Round)
                drawCircle(tint, w * 0.09f, Offset(w * 0.24f, h * 0.62f))
                drawCircle(tint, w * 0.09f, Offset(w * 0.50f, h * 0.36f))
                drawCircle(tint, w * 0.09f, Offset(w * 0.76f, h * 0.54f))
            }
            LinerIcon.SPEED -> {
                drawCircle(tint, w * 0.36f, Offset(w * 0.5f, h * 0.5f), style = stroke)
                drawLine(tint, Offset(w * 0.5f, h * 0.5f), Offset(w * 0.70f, h * 0.32f), stroke.width, StrokeCap.Round)
                drawCircle(tint, w * 0.06f, Offset(w * 0.5f, h * 0.5f))
            }
            LinerIcon.VOLUME_HIGH, LinerIcon.VOLUME_LOW, LinerIcon.VOLUME_MUTE -> {
                val p = Path().apply {
                    moveTo(w * 0.16f, h * 0.38f)
                    lineTo(w * 0.34f, h * 0.38f)
                    lineTo(w * 0.54f, h * 0.20f)
                    lineTo(w * 0.54f, h * 0.80f)
                    lineTo(w * 0.34f, h * 0.62f)
                    lineTo(w * 0.16f, h * 0.62f)
                    close()
                }
                drawPath(p, tint, style = stroke)
                if (icon == LinerIcon.VOLUME_MUTE) {
                    drawLine(tint, Offset(w * 0.68f, h * 0.38f), Offset(w * 0.88f, h * 0.62f), stroke.width, StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.88f, h * 0.38f), Offset(w * 0.68f, h * 0.62f), stroke.width, StrokeCap.Round)
                } else {
                    drawArc(tint, -45f, 90f, false, Offset(w * 0.52f, h * 0.32f), Size(w * 0.22f, h * 0.36f), style = thinStroke)
                    if (icon == LinerIcon.VOLUME_HIGH) {
                        drawArc(tint, -45f, 90f, false, Offset(w * 0.54f, h * 0.20f), Size(w * 0.36f, h * 0.60f), style = thinStroke)
                    }
                }
            }
            LinerIcon.BACK -> {
                val p = Path().apply {
                    moveTo(w * 0.62f, h * 0.20f)
                    lineTo(w * 0.32f, h * 0.50f)
                    lineTo(w * 0.62f, h * 0.80f)
                }
                drawPath(p, tint, style = stroke)
            }
            LinerIcon.UP -> {
                val p = Path().apply {
                    moveTo(w * 0.20f, h * 0.64f)
                    lineTo(w * 0.50f, h * 0.34f)
                    lineTo(w * 0.80f, h * 0.64f)
                }
                drawPath(p, tint, style = stroke)
            }
            LinerIcon.DOWN -> {
                val p = Path().apply {
                    moveTo(w * 0.20f, h * 0.36f)
                    lineTo(w * 0.50f, h * 0.66f)
                    lineTo(w * 0.80f, h * 0.36f)
                }
                drawPath(p, tint, style = stroke)
            }
            LinerIcon.CLOSE -> {
                drawLine(tint, Offset(w * 0.24f, h * 0.24f), Offset(w * 0.76f, h * 0.76f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.76f, h * 0.24f), Offset(w * 0.24f, h * 0.76f), stroke.width, StrokeCap.Round)
            }
            LinerIcon.PLUS -> {
                drawLine(tint, Offset(w * 0.50f, h * 0.20f), Offset(w * 0.50f, h * 0.80f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.20f, h * 0.50f), Offset(w * 0.80f, h * 0.50f), stroke.width, StrokeCap.Round)
            }
            LinerIcon.CHECK -> {
                val p = Path().apply {
                    moveTo(w * 0.20f, h * 0.52f)
                    lineTo(w * 0.42f, h * 0.74f)
                    lineTo(w * 0.82f, h * 0.28f)
                }
                drawPath(p, tint, style = stroke)
            }
            LinerIcon.MORE -> {
                val r = w * 0.08f
                drawCircle(tint, r, Offset(w * 0.24f, h * 0.50f))
                drawCircle(tint, r, Offset(w * 0.50f, h * 0.50f))
                drawCircle(tint, r, Offset(w * 0.76f, h * 0.50f))
            }
            LinerIcon.PROFILE -> {
                drawCircle(tint, w * 0.18f, Offset(w * 0.50f, h * 0.32f), style = stroke)
                drawArc(tint, 180f, 180f, false, Offset(w * 0.18f, h * 0.56f), Size(w * 0.64f, h * 0.48f), style = stroke)
            }
            LinerIcon.FRIENDS -> {
                drawCircle(tint, w * 0.14f, Offset(w * 0.36f, h * 0.34f), style = stroke)
                drawCircle(tint, w * 0.12f, Offset(w * 0.68f, h * 0.38f), style = thinStroke)
                drawArc(tint, 180f, 180f, false, Offset(w * 0.12f, h * 0.56f), Size(w * 0.48f, h * 0.40f), style = stroke)
                drawArc(tint, 200f, 140f, false, Offset(w * 0.50f, h * 0.60f), Size(w * 0.38f, h * 0.32f), style = thinStroke)
            }
            LinerIcon.BELL -> {
                val p = Path().apply {
                    moveTo(w * 0.24f, h * 0.66f)
                    lineTo(w * 0.28f, h * 0.42f)
                    quadraticTo(w * 0.50f, h * 0.08f, w * 0.72f, h * 0.42f)
                    lineTo(w * 0.76f, h * 0.66f)
                    close()
                }
                drawPath(p, tint, style = stroke)
                drawLine(tint, Offset(w * 0.42f, h * 0.80f), Offset(w * 0.58f, h * 0.80f), stroke.width, StrokeCap.Round)
            }
            LinerIcon.DOWNLOAD -> {
                drawLine(tint, Offset(w * 0.50f, h * 0.18f), Offset(w * 0.50f, h * 0.64f), stroke.width, StrokeCap.Round)
                val p = Path().apply {
                    moveTo(w * 0.32f, h * 0.48f)
                    lineTo(w * 0.50f, h * 0.66f)
                    lineTo(w * 0.68f, h * 0.48f)
                }
                drawPath(p, tint, style = stroke)
                drawLine(tint, Offset(w * 0.22f, h * 0.82f), Offset(w * 0.78f, h * 0.82f), stroke.width, StrokeCap.Round)
            }
            LinerIcon.FOLDER -> {
                val p = Path().apply {
                    moveTo(w * 0.14f, h * 0.28f)
                    lineTo(w * 0.42f, h * 0.28f)
                    lineTo(w * 0.50f, h * 0.38f)
                    lineTo(w * 0.86f, h * 0.38f)
                    lineTo(w * 0.86f, h * 0.78f)
                    lineTo(w * 0.14f, h * 0.78f)
                    close()
                }
                drawPath(p, tint, style = stroke)
            }
            LinerIcon.CACHE -> {
                drawOval(tint, Offset(w * 0.20f, h * 0.18f), Size(w * 0.60f, h * 0.22f), style = stroke)
                drawLine(tint, Offset(w * 0.20f, h * 0.29f), Offset(w * 0.20f, h * 0.72f), stroke.width)
                drawLine(tint, Offset(w * 0.80f, h * 0.29f), Offset(w * 0.80f, h * 0.72f), stroke.width)
                drawArc(tint, 0f, 180f, false, Offset(w * 0.20f, h * 0.61f), Size(w * 0.60f, h * 0.22f), style = stroke)
            }
            LinerIcon.RADIO -> {
                drawCircle(tint, w * 0.08f, Offset(w * 0.50f, h * 0.50f))
                drawArc(tint, -40f, 80f, false, Offset(w * 0.34f, h * 0.34f), Size(w * 0.32f, h * 0.32f), style = thinStroke)
                drawArc(tint, 140f, 80f, false, Offset(w * 0.34f, h * 0.34f), Size(w * 0.32f, h * 0.32f), style = thinStroke)
                drawArc(tint, -45f, 90f, false, Offset(w * 0.18f, h * 0.18f), Size(w * 0.64f, h * 0.64f), style = thinStroke)
                drawArc(tint, 135f, 90f, false, Offset(w * 0.18f, h * 0.18f), Size(w * 0.64f, h * 0.64f), style = thinStroke)
            }
            LinerIcon.SHARE -> {
                drawLine(tint, Offset(w * 0.50f, h * 0.60f), Offset(w * 0.50f, h * 0.18f), stroke.width, StrokeCap.Round)
                val p = Path().apply {
                    moveTo(w * 0.34f, h * 0.34f)
                    lineTo(w * 0.50f, h * 0.18f)
                    lineTo(w * 0.66f, h * 0.34f)
                }
                drawPath(p, tint, style = stroke)
                drawRoundRect(tint, Offset(w * 0.20f, h * 0.48f), Size(w * 0.60f, h * 0.34f), CornerRadius(w * 0.08f), style = stroke)
            }
            LinerIcon.TRASH -> {
                drawLine(tint, Offset(w * 0.20f, h * 0.28f), Offset(w * 0.80f, h * 0.28f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.38f, h * 0.18f), Offset(w * 0.62f, h * 0.18f), stroke.width, StrokeCap.Round)
                drawRoundRect(tint, Offset(w * 0.26f, h * 0.28f), Size(w * 0.48f, h * 0.54f), CornerRadius(w * 0.06f), style = stroke)
            }
            LinerIcon.EDIT -> {
                val p = Path().apply {
                    moveTo(w * 0.22f, h * 0.78f)
                    lineTo(w * 0.28f, h * 0.58f)
                    lineTo(w * 0.68f, h * 0.18f)
                    lineTo(w * 0.82f, h * 0.32f)
                    lineTo(w * 0.42f, h * 0.72f)
                    close()
                }
                drawPath(p, tint, style = stroke)
            }
            LinerIcon.IMAGE -> {
                drawRoundRect(
                    tint,
                    Offset(w * 0.14f, h * 0.18f),
                    Size(w * 0.72f, h * 0.64f),
                    CornerRadius(w * 0.10f),
                    style = stroke,
                )
                drawCircle(tint, w * 0.07f, Offset(w * 0.34f, h * 0.38f))
                val p = Path().apply {
                    moveTo(w * 0.20f, h * 0.74f)
                    lineTo(w * 0.46f, h * 0.50f)
                    lineTo(w * 0.60f, h * 0.64f)
                    lineTo(w * 0.70f, h * 0.54f)
                    lineTo(w * 0.82f, h * 0.74f)
                }
                drawPath(p, tint, style = thinStroke)
            }
            LinerIcon.REORDER -> {
                drawLine(tint, Offset(w * 0.18f, h * 0.30f), Offset(w * 0.56f, h * 0.30f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.18f, h * 0.52f), Offset(w * 0.56f, h * 0.52f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.18f, h * 0.74f), Offset(w * 0.44f, h * 0.74f), stroke.width, StrokeCap.Round)
                val up = Path().apply {
                    moveTo(w * 0.64f, h * 0.40f)
                    lineTo(w * 0.76f, h * 0.24f)
                    lineTo(w * 0.88f, h * 0.40f)
                }
                val down = Path().apply {
                    moveTo(w * 0.64f, h * 0.62f)
                    lineTo(w * 0.76f, h * 0.78f)
                    lineTo(w * 0.88f, h * 0.62f)
                }
                drawPath(up, tint, style = thinStroke)
                drawPath(down, tint, style = thinStroke)
            }
            LinerIcon.EYE, LinerIcon.EYE_OFF -> {
                val p = Path().apply {
                    moveTo(w * 0.12f, h * 0.50f)
                    quadraticTo(w * 0.50f, h * 0.14f, w * 0.88f, h * 0.50f)
                    quadraticTo(w * 0.50f, h * 0.86f, w * 0.12f, h * 0.50f)
                }
                drawPath(p, tint, style = stroke)
                drawCircle(tint, w * 0.11f, Offset(w * 0.50f, h * 0.50f))
                if (icon == LinerIcon.EYE_OFF) {
                    drawLine(tint, Offset(w * 0.20f, h * 0.20f), Offset(w * 0.80f, h * 0.80f), stroke.width, StrokeCap.Round)
                }
            }
            LinerIcon.SPARKLES -> {
                val p = Path().apply {
                    moveTo(w * 0.50f, h * 0.12f)
                    quadraticTo(w * 0.52f, h * 0.48f, w * 0.88f, h * 0.50f)
                    quadraticTo(w * 0.52f, h * 0.52f, w * 0.50f, h * 0.88f)
                    quadraticTo(w * 0.48f, h * 0.52f, w * 0.12f, h * 0.50f)
                    quadraticTo(w * 0.48f, h * 0.48f, w * 0.50f, h * 0.12f)
                    close()
                }
                drawPath(p, tint, style = Fill)
            }
            LinerIcon.ACTIVITY -> {
                val p = Path().apply {
                    moveTo(w * 0.12f, h * 0.54f)
                    lineTo(w * 0.30f, h * 0.54f)
                    lineTo(w * 0.42f, h * 0.24f)
                    lineTo(w * 0.58f, h * 0.78f)
                    lineTo(w * 0.70f, h * 0.48f)
                    lineTo(w * 0.88f, h * 0.48f)
                }
                drawPath(p, tint, style = stroke)
            }
            LinerIcon.GLOBE -> {
                drawCircle(tint, w * 0.36f, Offset(w * 0.5f, h * 0.5f), style = stroke)
                drawOval(tint, Offset(w * 0.32f, h * 0.14f), Size(w * 0.36f, h * 0.72f), style = thinStroke)
                drawLine(tint, Offset(w * 0.14f, h * 0.50f), Offset(w * 0.86f, h * 0.50f), thinStroke.width)
            }
            LinerIcon.LOCK -> {
                drawRoundRect(tint, Offset(w * 0.22f, h * 0.44f), Size(w * 0.56f, h * 0.38f), CornerRadius(w * 0.08f), style = stroke)
                drawArc(tint, 180f, 180f, false, Offset(w * 0.32f, h * 0.18f), Size(w * 0.36f, h * 0.44f), style = stroke)
            }
        }
    }
}

private fun DrawScope.drawArrowTip(tint: Color, tip: Offset, size: Float, stroke: Stroke) {
    val p = Path().apply {
        moveTo(tip.x - size, tip.y - size * 0.75f)
        lineTo(tip.x, tip.y)
        lineTo(tip.x - size, tip.y + size * 0.75f)
    }
    drawPath(p, tint, style = stroke)
}

private fun heartPath(w: Float, h: Float): Path = Path().apply {
    moveTo(w * 0.50f, h * 0.82f)
    cubicTo(w * 0.14f, h * 0.58f, w * 0.12f, h * 0.24f, w * 0.32f, h * 0.20f)
    cubicTo(w * 0.42f, h * 0.18f, w * 0.48f, h * 0.26f, w * 0.50f, h * 0.32f)
    cubicTo(w * 0.52f, h * 0.26f, w * 0.58f, h * 0.18f, w * 0.68f, h * 0.20f)
    cubicTo(w * 0.88f, h * 0.24f, w * 0.86f, h * 0.58f, w * 0.50f, h * 0.82f)
    close()
}

@Composable
fun ExplicitBadge(
    background: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(14.dp)
            .background(background, RoundedCornerShape(3.dp)),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = "E",
            style = TextStyle(
                color = contentColor,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
            ),
        )
    }
}
