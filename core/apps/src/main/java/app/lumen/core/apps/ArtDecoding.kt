package app.lumen.core.apps

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import kotlin.math.min
import kotlin.math.roundToInt

/** Inspect each header once, including when a poster and a thumbnail
 * compete for the same slot. A corrupt first choice can still fall back. */
internal fun decodeArt(images: List<ByteArray>, width: Int, height: Int, upscale: Boolean, minWidth: Int): Bitmap? {
    val candidates = images.mapNotNull { bytes ->
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth < minWidth || bounds.outHeight <= 0 || bounds.outWidth < bounds.outHeight) null
        else Landscape(bytes, bounds.outWidth, bounds.outHeight)
    }
    if (candidates.size == 1) return candidates[0].decode(width, height, upscale)
    return candidates.sortedByDescending { it.sourceW }.firstNotNullOfOrNull { it.decode(width, height, upscale) }
}

private class Landscape(val bytes: ByteArray, val sourceW: Int, val sourceH: Int)

/** Keep faces near the top of tall art and subsample large images before cropping. */
private fun Landscape.decode(width: Int, height: Int, upscale: Boolean): Bitmap? {
    val aspect = width.toFloat() / height
    val sample = artworkSample(sourceW, sourceH, width, height)
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: return null
    val s = decoded.width.toFloat() / sourceW

    // The largest region of the picture, inside any letterbox bars, with the target's shape.
    val bar = letterboxBar(decoded) / s
    val pictureH = sourceH - bar * 2
    val cropW = min(sourceW.toFloat(), pictureH * aspect)
    val cropH = cropW / aspect
    val scale = if (upscale) width / cropW else min(1f, width / cropW)
    val outW = (cropW * scale).roundToInt().coerceAtLeast(1)
    val outH = (cropH * scale).roundToInt().coerceAtLeast(1)
    val left = (sourceW - cropW) / 2 * s
    val top = (bar + (pictureH - cropH) * 0.2f) * s
    val crop = Rect(left.roundToInt(), top.roundToInt(), (left + cropW * s).roundToInt(), (top + cropH * s).roundToInt())
    // An opaque sRGB decode at the requested size needs no conversion or copy.
    if (decoded.width == outW && decoded.height == outH && crop.left == 0 && crop.top == 0 &&
        crop.right == outW && crop.bottom == outH && !decoded.hasAlpha() &&
        decoded.config == Bitmap.Config.ARGB_8888 && decoded.colorSpace?.isSrgb == true
    ) return decoded

    val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
    Canvas(out).drawBitmap(
        decoded,
        crop,
        Rect(0, 0, outW, outH),
        Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG),
    )
    decoded.recycle()
    out.setHasAlpha(false)
    return out
}

/**
 * The height of the black bars baked into the top and bottom of [bitmap], or 0. YouTube's 4:3
 * thumbnails carry them. Needs a bar of about the same size at both ends, so a dark scene isn't
 * mistaken for one.
 */
private fun letterboxBar(bitmap: Bitmap): Int {
    val width = bitmap.width
    // Fast rejection for an ordinary, unboxed image. For black bars read each
    // scanline once instead of crossing into native code for all 15 samples.
    fun dark(c: Int) = maxOf(Color.red(c), Color.green(c), Color.blue(c)) < BAR_MAX_BRIGHTNESS
    if (!dark(bitmap.getPixel(width / BAR_SAMPLES, 0))) return 0
    val row = IntArray(width)
    fun isBlack(y: Int): Boolean {
        bitmap.getPixels(row, 0, width, 0, y, width, 1)
        return (1 until BAR_SAMPLES).all { dark(row[width * it / BAR_SAMPLES]) }
    }
    val limit = (bitmap.height * BAR_MAX_SHARE).toInt()
    val top = (0 until limit).firstOrNull { !isBlack(it) } ?: return 0
    val bottom = (0 until limit).firstOrNull { !isBlack(bitmap.height - 1 - it) } ?: return 0
    val bar = min(top, bottom)
    // A couple of rows past the edge, where compression smears the bar into the picture.
    return if (bar >= bitmap.height * BAR_MIN_SHARE) bar + 2 else 0
}

private const val BAR_SAMPLES = 16
private const val BAR_MAX_BRIGHTNESS = 20
private const val BAR_MIN_SHARE = 0.04f
private const val BAR_MAX_SHARE = 0.25f
