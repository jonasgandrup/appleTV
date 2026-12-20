package app.lumen.feature.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlin.math.roundToInt

internal const val STAGE_BLUR_WIDTH = 160
internal const val STAGE_BLUR_HEIGHT = 90

/**
 * Blend at source resolution and submit a single opaque image. Rotate the
 * scratch space so the next blend needn't rewrite the last submitted image.
 * Three 160 x 90 buffers cost under 170 KiB total, allocated only on demand.
 */
internal class StageBlend {
    private val buffers = arrayOfNulls<BlendBuffer>(3)
    private var next = 0

    fun clear() {
        // Recorded display lists may still own the pixels. Never recycle.
        buffers.fill(null)
        next = 0
    }

    fun frame(previous: ImageBitmap?, current: ImageBitmap, mix: Float, frost: ImageBitmap?, blur: Float): ImageBitmap {
        val buffer = buffers[next] ?: BlendBuffer().also { buffers[next] = it }
        next = (next + 1) % buffers.size
        return buffer.frame(previous, current, mix, frost, blur)
    }
}

internal fun snapshotStage(previous: ImageBitmap, current: ImageBitmap, mix: Float): ImageBitmap =
    BlendBuffer().frame(previous, current, mix, null, 0f)

private class BlendBuffer {
    private val pixels = Bitmap.createBitmap(STAGE_BLUR_WIDTH, STAGE_BLUR_HEIGHT, Bitmap.Config.ARGB_8888)
        .apply { setHasAlpha(false) }
    private val result = pixels.asImageBitmap()
    private val canvas = Canvas(pixels)
    private val bounds = android.graphics.Rect(0, 0, pixels.width, pixels.height)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    fun frame(previous: ImageBitmap?, current: ImageBitmap, mix: Float, frost: ImageBitmap?, blur: Float): ImageBitmap {
        canvas.drawBitmap((previous ?: current).asAndroidBitmap(), null, bounds, null)
        if (previous != null) overlay(current, mix)
        if (frost != null && blur > 0f) overlay(frost, blur)
        return result
    }

    private fun overlay(image: ImageBitmap, alpha: Float) {
        paint.alpha = (255 * alpha).roundToInt().coerceIn(0, 255)
        canvas.drawBitmap(image.asAndroidBitmap(), null, bounds, paint)
    }
}
