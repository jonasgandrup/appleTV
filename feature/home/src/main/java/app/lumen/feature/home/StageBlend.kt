package app.lumen.feature.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val STAGE_BLUR_WIDTH = 160
internal const val STAGE_BLUR_HEIGHT = 90

/**
 * A normal Down and Up at 60 Hz each produce about twelve intermediate frames.
 * Keep just one pair of immutable stage images. Key by the exact alpha Canvas
 * consumes, without changing the animation clock or rounding its position.
 */
private const val BROWSE_FRAMES = 24

internal class StageBlend {
    private val buffers = arrayOfNulls<BlendBuffer>(3)
    private var next = 0
    private var browse: BrowseFrames? = null

    suspend fun prepareBrowse() {
        if (browse == null) browse = withContext(Dispatchers.Default) { BrowseFrames() }
    }

    fun clear() {
        // Recorded display lists may still own the pixels. Never recycle.
        buffers.fill(null)
        next = 0
        browse = null
    }

    fun frame(previous: ImageBitmap?, current: ImageBitmap, mix: Float, frost: ImageBitmap?, blur: Float): ImageBitmap {
        // Three-way blends and horizontal fades keep using the small ring.
        // Never block a draw on preparing the vertical cache.
        if (previous == null && frost != null && blur > 0f) {
            browse?.frame(current, frost, blur)?.let { return it }
        }
        val buffer = buffers[next] ?: BlendBuffer().also { buffers[next] = it }
        next = (next + 1) % buffers.size
        return buffer.frame(previous, current, mix, frost, blur)
    }
}

private class BrowseFrames {
    // 1.32 MiB of pixels, allocated off the UI thread after the first descent.
    private val slots = Array(BROWSE_FRAMES) { BlendBuffer() }
    private val weights = IntArray(slots.size) { -1 }
    private val used = LongArray(slots.size)
    private var tick = 0L
    private var stage: ImageBitmap? = null
    private var background: ImageBitmap? = null

    fun frame(image: ImageBitmap, frost: ImageBitmap, blur: Float): ImageBitmap? {
        if (stage !== image || background !== frost) {
            stage = image
            background = frost
            weights.fill(-1)
            // Preserve recency even across a source change. The most recent
            // two submissions must never be overwritten by the next draw.
        }
        val alpha = stageAlpha(blur)
        var oldest = 0
        for (i in slots.indices) {
            if (weights[i] == alpha) {
                used[i] = ++tick
                return slots[i].result
            }
            if (used[i] < used[oldest]) oldest = i
        }
        // A 120 Hz pass can exceed the cache. Evicting on each miss would
        // discard frames just before they repeat. Let the ring draw overflow.
        if (weights[oldest] != -1) return null
        used[oldest] = ++tick
        weights[oldest] = alpha
        return slots[oldest].frame(null, image, 1f, frost, blur)
    }
}

private fun stageAlpha(value: Float) = (255 * value).roundToInt().coerceIn(0, 255)

internal fun snapshotStage(previous: ImageBitmap, current: ImageBitmap, mix: Float): ImageBitmap =
    BlendBuffer().frame(previous, current, mix, null, 0f)

private class BlendBuffer {
    private val pixels = Bitmap.createBitmap(STAGE_BLUR_WIDTH, STAGE_BLUR_HEIGHT, Bitmap.Config.ARGB_8888)
        .apply { setHasAlpha(false) }
    val result = pixels.asImageBitmap()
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
        paint.alpha = stageAlpha(alpha)
        canvas.drawBitmap(image.asAndroidBitmap(), null, bounds, paint)
    }
}
