package com.tryliner.mobile.core.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

data class EncodedUploadImage(
    val bytes: ByteArray,
    val contentType: String,
    val width: Int,
    val height: Int,
)

data class SquareCropBounds(
    val left: Int,
    val top: Int,
    val side: Int,
)

/**
 * 1:1 port of `src/features/library/lib/playlistCover.ts` + `saveMyProfile.ts` image encoding:
 * - Rejects animated GIFs (`image/gif`) and files > 40 MB
 * - Center-crops to a square (`min(width, height)`)
 * - Scales output side into `[200, 1024]` px
 * - Encodes to `image/webp` at quality 92
 */
object ImageUploadEncoder {
    const val COVER_OUTPUT_SIDE = 1024
    const val COVER_MIN_SIDE = 200
    const val MAX_PICK_BYTES = 40L * 1024L * 1024L

    fun centerCropBounds(width: Int, height: Int): SquareCropBounds {
        require(width > 0 && height > 0) { "Image dimensions must be positive" }
        val side = min(width, height)
        return SquareCropBounds(
            left = (width - side) / 2,
            top = (height - side) / 2,
            side = side,
        )
    }

    fun outputSideOf(cropSide: Int, maxSide: Int = COVER_OUTPUT_SIDE): Int {
        return max(COVER_MIN_SIDE, min(maxSide, cropSide))
    }

    fun computeSampleSize(width: Int, height: Int, targetMaxSide: Int = COVER_OUTPUT_SIDE * 2): Int {
        var sample = 1
        var w = width
        var h = height
        while (min(w, h) / 2 >= targetMaxSide) {
            w /= 2
            h /= 2
            sample *= 2
        }
        return sample
    }

    suspend fun encodeSquareWebpFromUri(
        context: Context,
        uri: Uri,
        maxSide: Int = COVER_OUTPUT_SIDE,
    ): EncodedUploadImage = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri)?.lowercase().orEmpty()
        if (mime == "image/gif") {
            throw IllegalArgumentException("Animated GIFs are not supported")
        }

        val rawSize = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        if (rawSize > MAX_PICK_BYTES) {
            throw IllegalArgumentException("Image file is too large (max 40 MB)")
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            ?: throw IllegalArgumentException("Could not open selected image")

        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IllegalArgumentException("Unsupported or corrupted image file")
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxSide * 2)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
            ?: throw IllegalArgumentException("Could not decode image")

        var cropped: Bitmap? = null
        var scaled: Bitmap? = null
        try {
            val crop = centerCropBounds(decoded.width, decoded.height)
            cropped = Bitmap.createBitmap(decoded, crop.left, crop.top, crop.side, crop.side)
            val targetSide = outputSideOf(crop.side, maxSide)
            scaled = if (cropped.width != targetSide || cropped.height != targetSide) {
                Bitmap.createScaledBitmap(cropped, targetSide, targetSide, true)
            } else {
                cropped
            }

            val out = ByteArrayOutputStream()
            @Suppress("DEPRECATION")
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                Bitmap.CompressFormat.WEBP
            }
            val ok = scaled.compress(format, 92, out)
            if (!ok || out.size() == 0) {
                throw IllegalStateException("Failed to encode image as WebP")
            }
            EncodedUploadImage(
                bytes = out.toByteArray(),
                contentType = "image/webp",
                width = targetSide,
                height = targetSide,
            )
        } finally {
            if (scaled != null && scaled !== cropped && scaled !== decoded) scaled.recycle()
            if (cropped != null && cropped !== decoded) cropped.recycle()
            decoded.recycle()
        }
    }
}
