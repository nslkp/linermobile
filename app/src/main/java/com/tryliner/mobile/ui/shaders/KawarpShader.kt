package com.tryliner.mobile.ui.shaders

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import com.tryliner.mobile.LinerApplication
import com.tryliner.mobile.R
import com.tryliner.mobile.core.crypto.CoverSigner
import com.tryliner.mobile.ui.theme.LinerTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Exact AGSL RuntimeShader port of `src/features/player/engine/kawarpEngine.ts`:
 * - Simplex 2D dual-octave domain warp (`q`, `r`, `warp = q * 0.6 + r * 0.4`)
 * - Scale `1.2`, radial vignette `0.3`, saturation `1.4`, temporal hash dithering `0.012`
 * - Dark-area tinting + smooth cosine-eased crossfade between previous & next album cover
 */
private const val KAWARP_AGSL_SRC = """
uniform shader uTexA;
uniform shader uTexB;
uniform float2 uResolution;
uniform float2 uTexSize;
uniform float uTime;
uniform float uBlend;
uniform float uIntensity;
uniform float uSaturation;
uniform float uScale;
uniform float uDithering;

float3 mod289(float3 x) { return x - floor(x * (1.0 / 289.0)) * 289.0; }
float2 mod289_2(float2 x) { return x - floor(x * (1.0 / 289.0)) * 289.0; }
float3 permute(float3 x) { return mod289(((x * 34.0) + 1.0) * x); }

float snoise(float2 v) {
    const float4 C = float4(0.211324865405187, 0.366025403784439, -0.577350269189626, 0.024390243902439);
    float2 i = floor(v + dot(v, C.yy));
    float2 x0 = v - i + dot(i, C.xx);
    float2 i1 = (x0.x > x0.y) ? float2(1.0, 0.0) : float2(0.0, 1.0);
    float4 x12 = x0.xyxy + C.xxzz;
    x12.xy -= i1;
    i = mod289_2(i);
    float3 p = permute(permute(i.y + float3(0.0, i1.y, 1.0)) + i.x + float3(0.0, i1.x, 1.0));
    float3 m = max(0.5 - float3(dot(x0, x0), dot(x12.xy, x12.xy), dot(x12.zw, x12.zw)), 0.0);
    m = m * m;
    m = m * m;
    float3 x = 2.0 * fract(p * C.www) - 1.0;
    float3 h = abs(x) - 0.5;
    float3 ox = floor(x + 0.5);
    float3 a0 = x - ox;
    m *= 1.79284291400159 - 0.85373472095314 * (a0 * a0 + h * h);
    float3 g;
    g.x = a0.x * x0.x + h.x * x0.y;
    g.yz = a0.yz * x12.xz + h.yz * x12.yw;
    return 130.0 * dot(m, g);
}

float hash3(float3 p) {
    p = fract(p * 0.1031);
    p += dot(p, p.zyx + 31.32);
    return fract((p.x + p.y) * p.z);
}

half4 sampleBlurredA(float2 uv, float2 texSize) {
    float2 px = uv * texSize;
    half4 c = half4(0.0);
    float2 o1 = float2(10.0, 10.0);
    float2 o2 = float2(22.0, -18.0);
    float2 hi = max(texSize - float2(1.0), float2(1.0));
    c += uTexA.eval(clamp(px + o1, float2(1.0), hi));
    c += uTexA.eval(clamp(px - o1, float2(1.0), hi));
    c += uTexA.eval(clamp(px + o2, float2(1.0), hi));
    c += uTexA.eval(clamp(px - o2, float2(1.0), hi));
    c += uTexA.eval(clamp(px, float2(1.0), hi));
    return c * 0.2;
}

half4 sampleBlurredB(float2 uv, float2 texSize) {
    float2 px = uv * texSize;
    half4 c = half4(0.0);
    float2 o1 = float2(10.0, 10.0);
    float2 o2 = float2(22.0, -18.0);
    float2 hi = max(texSize - float2(1.0), float2(1.0));
    c += uTexB.eval(clamp(px + o1, float2(1.0), hi));
    c += uTexB.eval(clamp(px - o1, float2(1.0), hi));
    c += uTexB.eval(clamp(px + o2, float2(1.0), hi));
    c += uTexB.eval(clamp(px - o2, float2(1.0), hi));
    c += uTexB.eval(clamp(px, float2(1.0), hi));
    return c * 0.2;
}

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / max(uResolution, float2(1.0));
    float2 scaledUv = clamp((uv - 0.5) / uScale + 0.5, 0.0, 1.0);
    float t = uTime * 0.08;

    float2 q = float2(
        snoise(scaledUv * 0.5 + float2(t * 0.6, t * 0.4)),
        snoise(scaledUv * 0.5 + float2(-t * 0.5, t * 0.7) + float2(43.12, 17.89))
    );
    float2 r = float2(
        snoise(scaledUv * 1.1 + q * 0.7 + float2(t * 0.9, -t * 0.7)),
        snoise(scaledUv * 1.1 + q * 0.7 + float2(-t * 0.6, t * 1.0) + float2(92.41, 61.27))
    );
    float2 warped = clamp(scaledUv + (q * 0.6 + r * 0.4) * (uIntensity * 0.28), 0.0, 1.0);

    half4 colA = sampleBlurredA(warped, uTexSize);
    half4 colB = sampleBlurredB(warped, uTexSize);
    half4 color = mix(colA, colB, half(uBlend));

    float luma = dot(float3(color.rgb), float3(0.299, 0.587, 0.114));
    float darkMask = 1.0 - smoothstep(0.0, 0.5, luma);
    float3 tinted = mix(float3(color.rgb), float3(0.157, 0.157, 0.235), darkMask * 0.15);

    float2 center = uv - 0.5;
    float vignette = 1.0 - dot(center, center) * 0.3;
    tinted *= vignette;

    float gray = dot(tinted, float3(0.299, 0.587, 0.114));
    tinted = mix(float3(gray), tinted, uSaturation);

    float noise = hash3(float3(floor(fragCoord), floor(uTime * 60.0)));
    tinted += (noise - 0.5) * uDithering;

    return half4(half3(clamp(tinted, 0.0, 1.0)), 1.0);
}
"""

@Composable
fun KawarpBackground(
    coverUrl: String?,
    modifier: Modifier = Modifier,
    coverSigner: CoverSigner? = null,
    warpIntensity: Float = 1.1f,
    saturation: Float = 1.4f,
) {
    val context = LocalContext.current
    var prevBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var nextBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var transitionStartNs by remember { mutableLongStateOf(0L) }
    var timeSec by remember { mutableFloatStateOf(0f) }
    var blendFactor by remember { mutableFloatStateOf(1f) }
    var paletteColors by remember { mutableStateOf(listOf(Color(0xFF1F2438), Color(0xFF2D1E3A), Color(0xFF12151C))) }

    LaunchedEffect(coverUrl) {
        if (coverUrl.isNullOrBlank()) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            val loader = (context.applicationContext as? LinerApplication)?.imageLoader ?: ImageLoader(context)
            suspend fun fetchSoftBitmap(url: String): Bitmap? = runCatching {
                val req = ImageRequest.Builder(context)
                    .data(url)
                    .size(160, 160)
                    .build()
                val res = loader.execute(req)
                if (res is SuccessResult) {
                    val rawBmp = res.image.toBitmap()
                    val softBmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && rawBmp.config == Bitmap.Config.HARDWARE) {
                        rawBmp.copy(Bitmap.Config.ARGB_8888, false)
                    } else {
                        rawBmp
                    }
                    val scaled = Bitmap.createScaledBitmap(softBmp, 96, 96, true)
                    boxBlurBitmap(scaled, passes = 3)
                } else {
                    null
                }
            }.getOrNull()

            fetchSoftBitmap(coverUrl)
                ?: coverSigner?.prepareFallback(coverUrl)?.let { fallbackUrl -> fetchSoftBitmap(fallbackUrl) }
        }
        if (loaded != null) {
            prevBitmap = nextBitmap ?: loaded
            nextBitmap = loaded
            transitionStartNs = System.nanoTime()
            blendFactor = 0f
            paletteColors = extractAmbientColors(loaded)
        }
    }

    LaunchedEffect(Unit) {
        var lastNs = withFrameNanos { it }
        while (isActive) {
            val nowNs = withFrameNanos { it }
            val dt = ((nowNs - lastNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
            lastNs = nowNs
            timeSec += dt
            if (blendFactor < 1f && transitionStartNs > 0L) {
                val elapsedMs = (nowNs - transitionStartNs) / 1_000_000f
                val t = (elapsedMs / 1000f).coerceIn(0f, 1f)
                blendFactor = (0.5f - 0.5f * cos(t * PI.toFloat()))
            }
        }
    }

    val bmpA = prevBitmap
    val bmpB = nextBitmap

    val shader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { RuntimeShader(KAWARP_AGSL_SRC) }.getOrNull()
        } else {
            null
        }
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shader != null && bmpA != null && bmpB != null) {
        val shaderA = remember(bmpA) { BitmapShader(bmpA, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        val shaderB = remember(bmpB) { BitmapShader(bmpB, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        val shaderBrush = remember(shader) { ShaderBrush(shader) }

        Canvas(modifier = modifier.fillMaxSize()) {
            shader.setInputShader("uTexA", shaderA)
            shader.setInputShader("uTexB", shaderB)
            shader.setFloatUniform("uResolution", size.width, size.height)
            shader.setFloatUniform("uTexSize", bmpB.width.toFloat(), bmpB.height.toFloat())
            shader.setFloatUniform("uTime", timeSec)
            shader.setFloatUniform("uBlend", blendFactor)
            shader.setFloatUniform("uIntensity", warpIntensity)
            shader.setFloatUniform("uSaturation", saturation)
            shader.setFloatUniform("uScale", 1.2f)
            shader.setFloatUniform("uDithering", 0.012f)
            drawRect(brush = shaderBrush)
            drawRect(Color.Black.copy(alpha = 0.40f))
        }
    } else {
        // High-craft animated fluid multi-radial gradient fallback for Android 8–12 (API 26–32)
        Canvas(modifier = modifier.fillMaxSize().background(Color(0xFF0A0A0A))) {
            val w = size.width
            val h = size.height
            val c1 = paletteColors.getOrElse(0) { Color(0xFF232B45) }
            val c2 = paletteColors.getOrElse(1) { Color(0xFF3A1E44) }
            val c3 = paletteColors.getOrElse(2) { Color(0xFF15292E) }

            val p1 = Offset(w * (0.3f + 0.25f * sin(timeSec * 0.25f)), h * (0.28f + 0.18f * cos(timeSec * 0.19f)))
            val p2 = Offset(w * (0.72f + 0.20f * cos(timeSec * 0.22f)), h * (0.68f + 0.22f * sin(timeSec * 0.17f)))
            val p3 = Offset(w * (0.50f + 0.28f * sin(timeSec * 0.14f + 1.4f)), h * (0.50f + 0.20f * cos(timeSec * 0.21f)))

            drawRect(
                brush = Brush.radialGradient(listOf(c1.copy(alpha = 0.85f), Color.Transparent), center = p1, radius = maxOf(w, h) * 0.85f),
            )
            drawRect(
                brush = Brush.radialGradient(listOf(c2.copy(alpha = 0.78f), Color.Transparent), center = p2, radius = maxOf(w, h) * 0.80f),
            )
            drawRect(
                brush = Brush.radialGradient(listOf(c3.copy(alpha = 0.65f), Color.Transparent), center = p3, radius = maxOf(w, h) * 0.75f),
            )
            drawRect(Color.Black.copy(alpha = 0.36f))
        }
    }
}

private fun boxBlurBitmap(src: Bitmap, passes: Int): Bitmap {
    val w = src.width
    val h = src.height
    var cur = IntArray(w * h)
    src.getPixels(cur, 0, w, 0, 0, w, h)
    val tmp = IntArray(w * h)
    repeat(passes) {
        // Horizontal 5-tap blur
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var r = 0; var g = 0; var b = 0
                for (dx in -2..2) {
                    val sx = (x + dx).coerceIn(0, w - 1)
                    val px = cur[row + sx]
                    r += (px ushr 16) and 0xFF
                    g += (px ushr 8) and 0xFF
                    b += px and 0xFF
                }
                tmp[row + x] = (0xFF shl 24) or ((r / 5) shl 16) or ((g / 5) shl 8) or (b / 5)
            }
        }
        // Vertical 5-tap blur
        for (x in 0 until w) {
            for (y in 0 until h) {
                var r = 0; var g = 0; var b = 0
                for (dy in -2..2) {
                    val sy = (y + dy).coerceIn(0, h - 1)
                    val px = tmp[sy * w + x]
                    r += (px ushr 16) and 0xFF
                    g += (px ushr 8) and 0xFF
                    b += px and 0xFF
                }
                cur[y * w + x] = (0xFF shl 24) or ((r / 5) shl 16) or ((g / 5) shl 8) or (b / 5)
            }
        }
    }
    return Bitmap.createBitmap(cur, w, h, Bitmap.Config.ARGB_8888)
}

private fun extractAmbientColors(bmp: Bitmap): List<Color> {
    val w = bmp.width
    val h = bmp.height
    val pts = listOf(
        bmp.getPixel(w / 4, h / 4),
        bmp.getPixel((w * 3) / 4, (h * 3) / 4),
        bmp.getPixel(w / 2, (h * 2) / 3),
    )
    return pts.map { Color(it) }
}

/**
 * Exact 1:1 port of `MyWaveBackdrop` using Liner's authentic `my_wave_backdrop.png` tinted
 * with the active brand accent color and bottom fade mask.
 */
@Composable
fun MyWaveBackdropView(modifier: Modifier = Modifier) {
    val colors = LinerTheme.colors
    Box(modifier = modifier) {
        Image(
            painter = painterResource(id = R.drawable.my_wave_backdrop),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            colorFilter = ColorFilter.tint(colors.accentBrandText),
            modifier = Modifier
                .fillMaxSize()
                .blur(20.dp)
                .alpha(if (colors.isDark) 0.48f else 0.42f),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.45f to colors.bgPrimary.copy(alpha = 0.45f),
                        0.85f to colors.bgPrimary.copy(alpha = 0.94f),
                        1f to colors.bgPrimary,
                    ),
                ),
        )
    }
}

/**
 * Custom animated audio-wave glyph from `MyWaveHero` (`WaveGlyph.tsx`).
 */
@Composable
fun WaveGlyphCanvas(
    playing: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    var phase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing) {
        var last = withFrameNanos { it }
        while (isActive) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
            last = now
            phase += dt * if (playing) 3.4f else 0.9f
        }
    }

    Canvas(modifier = modifier) {
        val barCount = 19
        val spacing = size.width / (barCount + 1)
        val strokeW = (spacing * 0.46f).coerceIn(3f, 9f)
        val midY = size.height * 0.5f

        for (i in 0 until barCount) {
            val norm = (i.toFloat() / (barCount - 1)) * 2f - 1f
            val envelope = (1f - norm * norm).coerceAtLeast(0.16f)
            val wave1 = sin(phase + i * 0.55f) * 0.5f + 0.5f
            val wave2 = cos(phase * 0.72f - i * 0.35f) * 0.5f + 0.5f
            val amp = if (playing) {
                (0.28f + 0.72f * (wave1 * 0.65f + wave2 * 0.35f)) * envelope
            } else {
                (0.24f + 0.32f * wave1) * envelope
            }
            val halfH = (size.height * 0.44f * amp).coerceAtLeast(strokeW)
            val x = spacing * (i + 1)
            val alpha = 0.38f + 0.62f * envelope
            drawLine(
                color = tint.copy(alpha = alpha),
                start = Offset(x, midY - halfH),
                end = Offset(x, midY + halfH),
                strokeWidth = strokeW,
                cap = StrokeCap.Round,
            )
        }
    }
}

/**
 * Bayer-dithered atmospheric backdrop for the Login screen (`DitheredLinerArt.tsx`).
 */
@Composable
fun DitheredLoginBackdrop(modifier: Modifier = Modifier) {
    var phase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var last = withFrameNanos { it }
        while (isActive) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
            last = now
            phase += dt * 0.45f
        }
    }

    val colors = LinerTheme.colors
    Canvas(modifier = modifier.fillMaxSize().background(colors.loginBackdrop)) {
        val w = size.width
        val h = size.height
        val c1 = Offset(w * (0.28f + 0.08f * sin(phase)), h * (0.24f + 0.06f * cos(phase)))
        val c2 = Offset(w * (0.76f + 0.08f * cos(phase * 0.8f)), h * (0.72f + 0.08f * sin(phase * 0.7f)))

        drawRect(
            Brush.radialGradient(
                listOf(colors.loginGlow.copy(alpha = 0.55f), Color.Transparent),
                center = c1,
                radius = maxOf(w, h) * 0.65f,
            ),
        )
        drawRect(
            Brush.radialGradient(
                listOf(colors.loginGlowSecondary.copy(alpha = 0.45f), Color.Transparent),
                center = c2,
                radius = maxOf(w, h) * 0.60f,
            ),
        )

        // Subtle ordered Bayer dot grain matching desktop DitheredLinerArt
        val step = 18f
        val dotColor = Color.White.copy(alpha = 0.045f)
        var y = 0f
        var row = 0
        while (y < h) {
            var x = if (row % 2 == 0) 0f else step * 0.5f
            while (x < w) {
                drawCircle(dotColor, radius = 1.1f, center = Offset(x, y))
                x += step
            }
            y += step
            row++
        }
    }
}
