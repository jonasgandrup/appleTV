package app.lumen.core.apps

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.graphics.scale

/**
 * The tile for [program] in [packageName]'s row, or in Continue Watching: its [art] decoded.
 * [large] for a tile in an app's own row. Null for unusable artwork.
 */
internal fun programTile(packageName: String, program: Program, art: ByteArray, large: Boolean = false): UpNextItem? {
    val thumbnail = if (large) {
        decodeArt(art, LARGE_THUMB_WIDTH, LARGE_THUMB_HEIGHT, upscale = false, minWidth = MIN_THUMB_WIDTH)
    } else {
        decodeArt(art, THUMB_WIDTH, THUMB_HEIGHT, upscale = true, minWidth = MIN_THUMB_WIDTH)
    } ?: return null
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
