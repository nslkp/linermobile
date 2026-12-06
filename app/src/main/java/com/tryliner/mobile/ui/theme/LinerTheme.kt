package com.tryliner.mobile.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tryliner.mobile.core.model.ThemeMode
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

val LINER_ACCENT_PRESETS = listOf(
    "mono",
    "#FAFF6E",
    "#9FFF57",
    "#DCF4CA",
    "#508BFF",
    "#FBCAFF",
    "#CAFFE9",
    "#FF4545",
    "#8D76FF",
)

@Immutable
data class LinerColors(
    val isDark: Boolean,
    val bgCanvas: Color,
    val bgSurface: Color,
    val bgPrimary: Color,
    val bgElevated: Color,
    val bgPanel: Color,
    val bgOverlay: Color,
    val bgToolbox: Color,
    val bgToolboxActive: Color,
    val bgGlass: Color,
    val surfaceGlass: Color,
    val borderPrimary: Color,
    val borderSecondary: Color,
    val borderTertiary: Color,
    val borderAlpha14: Color,
    val borderAlpha33: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val accentPrimary: Color,
    val accentSecondary: Color,
    val accentWarning: Color,
    val accentBrand: Color,
    val accentBrandText: Color,
    val btnPrimaryBg: Color,
    val btnPrimaryText: Color,
    val fillSubtle: Color,
    val fill: Color,
    val fillHover: Color,
    val fillStrong: Color,
    val loginBackdrop: Color,
    val loginGlow: Color,
    val loginGlowSecondary: Color,
)

@Immutable
data class LinerTypography(
    val heroLine1: TextStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 42.sp,
        lineHeight = 40.sp,
        letterSpacing = (-0.5).sp,
    ),
    val heroLine2: TextStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Black,
        fontSize = 68.sp,
        lineHeight = 64.sp,
        letterSpacing = (-1.0).sp,
    ),
    val heading: TextStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 18.sp,
        lineHeight = 23.sp,
        letterSpacing = (-0.2).sp,
    ),
    val title: TextStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 19.sp,
    ),
    val label: TextStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 18.sp,
    ),
    val body: TextStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 17.sp,
    ),
    val caption: TextStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 15.sp,
    ),
    val mono: TextStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
    ),
)

object LinerRadii {
    val Xs = 4.dp
    val Control = 8.dp
    val Lg = 10.dp
    val Item = 12.dp
    val Xl2 = 14.dp
    val Xl3 = 16.dp
    val Panel = 20.dp
}

/**
 * Exact 1:1 port of `src/features/settings/lib/accentTone.ts` & `accentStore.ts`
 * (OKLCH perceptual lightness clamping so light-mode accent fills remain crisp and readable).
 */
object LinerAccentMath {
    private const val DEEP_LIGHTNESS = 0.62
    private const val BRIGHT_LIGHTNESS = 0.76
    private const val LIGHT_MIN_CHROMA = 0.16
    private val DARK_INK = Color(0xFF10140D)
    private const val LEGACY_PISTACHIO = "#DCF4CA"

    data class AccentTone(val fill: Color, val text: Color, val ink: Color)

    fun computeAccentTone(accent: String, dark: Boolean): AccentTone {
        if (accent.equals("mono", ignoreCase = true)) {
            return if (dark) {
                AccentTone(Color.White, Color.White, Color(0xFF0A0A0A))
            } else {
                AccentTone(Color(0xFF111111), Color(0xFF111111), Color.White)
            }
        }
        val parsed = parseHexColor(accent) ?: Color(0xFFDCF4CA)
        if (dark) return AccentTone(parsed, parsed, DARK_INK)
        if (accent.equals(LEGACY_PISTACHIO, ignoreCase = true)) {
            return AccentTone(Color(0xFFC4E8A8), Color(0xFF86B864), DARK_INK)
        }
        return deepTone(accent)
    }

    fun parseHexColor(hex: String): Color? {
        val clean = hex.trim().removePrefix("#")
        if (clean.length != 6) return null
        val rgb = clean.toLongOrNull(16) ?: return null
        return Color(0xFF000000L or rgb)
    }

    private fun toLinear(channel: Int): Double {
        val c = channel / 255.0
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    private fun fromLinear(channel: Double): Int {
        val c = channel.coerceIn(0.0, 1.0)
        val v = if (c <= 0.0031308) 12.92 * c else 1.055 * c.pow(1.0 / 2.4) - 0.055
        return (v * 255.0).roundToInt().coerceIn(0, 255)
    }

    private fun deepTone(hex: String): AccentTone {
        val value = hex.trim().removePrefix("#").toIntOrNull(16) ?: 0xDCF4CA
        val r = toLinear((value ushr 16) and 255)
        val g = toLinear((value ushr 8) and 255)
        val b = toLinear(value and 255)
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        val a = 1.9779984951 * l - 2.428592205 * m + 0.4505937099 * s
        val bb = 0.0259040371 * l + 0.7827717662 * m - 0.808675766 * s
        val cInit = hypot(a, bb)
        val h = atan2(bb, a)

        val deg = ((h * 180.0) / PI + 360.0) % 360.0
        val bright = deg in 85.0..185.0
        val lightness = if (bright) BRIGHT_LIGHTNESS else DEEP_LIGHTNESS
        var chroma = maxOf(cInit, LIGHT_MIN_CHROMA)
        var rgb = oklchToLinear(lightness, chroma, h)
        while (!inGamut(rgb) && chroma > 0.01) {
            chroma -= 0.004
            rgb = oklchToLinear(lightness, chroma, h)
        }
        val color = Color(fromLinear(rgb[0]), fromLinear(rgb[1]), fromLinear(rgb[2]))
        return AccentTone(color, color, if (bright) DARK_INK else Color.White)
    }

    private fun oklchToLinear(lightness: Double, chroma: Double, hue: Double): DoubleArray {
        val a = chroma * cos(hue)
        val b = chroma * sin(hue)
        val l = (lightness + 0.3963377774 * a + 0.2158037573 * b).pow(3)
        val m = (lightness - 0.1055613458 * a - 0.0638541728 * b).pow(3)
        val s = (lightness - 0.0894841775 * a - 1.291485548 * b).pow(3)
        return doubleArrayOf(
            4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
            -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
            -0.0041960863 * l - 0.7034186147 * m + 1.707614701 * s,
        )
    }

    private fun inGamut(rgb: DoubleArray): Boolean = rgb.all { it in -0.0005..1.0005 }
}

fun buildLinerColors(dark: Boolean, accentHex: String): LinerColors {
    val tone = LinerAccentMath.computeAccentTone(accentHex, dark)
    return if (dark) {
        LinerColors(
            isDark = true,
            bgCanvas = Color(0xFF000000),
            bgSurface = Color(0xFF0A0A0A),
            bgPrimary = Color(0xFF0A0A0A),
            bgElevated = Color(0xFF141414),
            bgPanel = Color(0xFF1A1A1A),
            bgOverlay = Color(0xF50A0A0A),
            bgToolbox = Color(0x0AFFFFFF),
            bgToolboxActive = Color(0x17FFFFFF),
            bgGlass = Color(0x33464646),
            surfaceGlass = Color(0xE6161618),
            borderPrimary = Color(0xFF1A1A1A),
            borderSecondary = Color(0xFF1D1F23),
            borderTertiary = Color(0xFF1E2024),
            borderAlpha14 = Color(0x14FFFFFF),
            borderAlpha33 = Color(0x33FFFFFF),
            textPrimary = Color(0xFFFFFFFF),
            textSecondary = Color(0xB3FFFFFF),
            textTertiary = Color(0x73FFFFFF),
            accentPrimary = Color(0xFFFF4D4D),
            accentSecondary = Color(0xFFFF8A8A),
            accentWarning = Color(0xFFFFDE9E),
            accentBrand = tone.fill,
            accentBrandText = tone.text,
            btnPrimaryBg = tone.fill,
            btnPrimaryText = tone.ink,
            fillSubtle = Color(0x0AFFFFFF),
            fill = Color(0x12FFFFFF),
            fillHover = Color(0x1AFFFFFF),
            fillStrong = Color(0x24FFFFFF),
            loginBackdrop = Color(0xFF141417),
            loginGlow = Color(0xFF4B5272),
            loginGlowSecondary = Color(0xFF3F4560),
        )
    } else {
        LinerColors(
            isDark = false,
            bgCanvas = Color(0xFFE4E4E7),
            bgSurface = Color(0xFFFFFFFF),
            bgPrimary = Color(0xFFF5F5F7),
            bgElevated = Color(0xFFE6E6EB),
            bgPanel = Color(0xFFDEDEE3),
            bgOverlay = Color(0xF5F5F5F7),
            bgToolbox = Color(0x0A000000),
            bgToolboxActive = Color(0x14000000),
            bgGlass = Color(0x8CFFFFFF),
            surfaceGlass = Color(0xEBF5F5F7),
            borderPrimary = Color(0xFFE4E4E7),
            borderSecondary = Color(0xFFD4D4D8),
            borderTertiary = Color(0xFFA1A1AA),
            borderAlpha14 = Color(0x0F000000),
            borderAlpha33 = Color(0x24000000),
            textPrimary = Color(0xFF18181B),
            textSecondary = Color(0xA6000000),
            textTertiary = Color(0x73000000),
            accentPrimary = Color(0xFFFF3B3B),
            accentSecondary = Color(0xFFFF5C5C),
            accentWarning = Color(0xFFD97706),
            accentBrand = tone.fill,
            accentBrandText = tone.text,
            btnPrimaryBg = tone.fill,
            btnPrimaryText = tone.ink,
            fillSubtle = Color(0x08000000),
            fill = Color(0x0D000000),
            fillHover = Color(0x14000000),
            fillStrong = Color(0x1A000000),
            loginBackdrop = Color(0xFF141417),
            loginGlow = Color(0xFF4B5272),
            loginGlowSecondary = Color(0xFF3F4560),
        )
    }
}

val LocalLinerColors = staticCompositionLocalOf { buildLinerColors(dark = true, accentHex = "mono") }
val LocalLinerTypography = staticCompositionLocalOf { LinerTypography() }

object LinerTheme {
    val colors: LinerColors
        @Composable get() = LocalLinerColors.current

    val typography: LinerTypography
        @Composable get() = LocalLinerTypography.current
}

@Composable
fun LinerTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    accentColor: String = "mono",
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val colors = buildLinerColors(dark = dark, accentHex = accentColor)
    CompositionLocalProvider(
        LocalLinerColors provides colors,
        LocalLinerTypography provides LinerTypography(),
        content = content,
    )
}
