package app.lumen.core.apps

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.graphics.scale

/**
 * The tile for [program] in [packageName]'s row, or in Continue Watching: its [art] decoded, with the
 * progress bar drawn in. [large] for a tile in an app's own row. Null for unusable artwork.
 */
internal fun programTile(packageName: String, program: Program, art: ByteArray, large: Boolean = false): UpNextItem? {
    val thumbnail = if (large) {
        decodeArt(art, LARGE_THUMB_WIDTH, LARGE_THUMB_HEIGHT, upscale = false, minWidth = MIN_THUMB_WIDTH)
    } else {
        decodeArt(art, THUMB_WIDTH, THUMB_HEIGHT, upscale = true, minWidth = MIN_THUMB_WIDTH)
    } ?: return null
    program.progress?.let { drawProgress(thumbnail, it) }
    return program.finishTile(packageName, thumbnail, large)
}

internal fun Program.finishTile(packageName: String, thumbnail: Bitmap, large: Boolean): UpNextItem {
    val glow = if (large) thumbnail.scale(GLOW_WIDTH, GLOW_HEIGHT) else null
    // Scaling to the same size can return the source. Keep that bitmap readable for the backdrop.
    val display = if (glow === thumbnail) thumbnail else thumbnail.onGraphicsChip()
    return tile(packageName, display, glow)
}

internal fun Program.tile(packageName: String, thumbnail: Bitmap, glow: Bitmap?) =
    UpNextItem(packageName, title, thumbnail, glow, detail, badge, intentUri, place, art, progress)

/** The image's width if it's landscape, else null. Reads only its header. */
internal fun landscapeWidth(bytes: ByteArray): Int? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    return bounds.outWidth.takeIf { it > 0 && it >= bounds.outHeight }
}

/**
 * This bitmap moved to the graphics chip, where it's drawn from, rather than kept in ordinary memory and
 * copied there as well: a row of large tiles is over 10 MB in each place. Falls back to this one when
 * the chip won't take it.
 */
private fun Bitmap.onGraphicsChip(): Bitmap {
    val moved = runCatching { copy(Bitmap.Config.HARDWARE, false) }.getOrNull() ?: return this
    recycle()
    return moved
}

/** tvOS's thin progress bar along the bottom of the tile: a white fill on a translucent track. */
private fun drawProgress(thumbnail: Bitmap, progress: Float) {
    val canvas = Canvas(thumbnail)
    val w = thumbnail.width.toFloat()
    val h = thumbnail.height.toFloat()
    val inset = w * PROGRESS_INSET
    val bar = h * PROGRESS_HEIGHT
    val bottom = h - inset
    val track = RectF(inset, bottom - bar, w - inset, bottom)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    // A soft shade under the bar keeps it visible on bright art.
    paint.color = 0x59000000
    canvas.drawRoundRect(RectF(track.left - 1, track.top - 1, track.right + 1, track.bottom + 1), bar, bar, paint)
    paint.color = 0x66FFFFFF
    canvas.drawRoundRect(track, bar / 2, bar / 2, paint)
    paint.color = 0xFFFFFFFF.toInt()
    val fill = RectF(track.left, track.top, track.left + track.width() * progress.coerceAtLeast(PROGRESS_MIN), track.bottom)
    canvas.drawRoundRect(fill, bar / 2, bar / 2, paint)
}

/** Continue Watching's tiles are 16:9, unlike the dock's; this is their focused size in pixels. */
private const val THUMB_WIDTH = 448
private const val THUMB_HEIGHT = 252

/** The most a tile in an app's own row decodes, its size on screen; smaller art keeps its own size. */
private const val LARGE_THUMB_WIDTH = 782
private const val LARGE_THUMB_HEIGHT = 440
private const val MIN_THUMB_WIDTH = 200

/** Plenty for a picture that's only ever blurred into the stage's colors. */
private const val GLOW_WIDTH = 192
private const val GLOW_HEIGHT = 108

private const val PROGRESS_INSET = 0.05f
private const val PROGRESS_HEIGHT = 0.024f
/** A sliver of fill even at the very start, so the bar reads as progress rather than a line. */
private const val PROGRESS_MIN = 0.04f
