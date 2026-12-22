package app.lumen.feature.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.lang.ref.WeakReference
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val STAGE_BLUR_WIDTH = 160
internal const val STAGE_BLUR_HEIGHT = 90

// Down and Up at 60 Hz each produce about twelve intermediate frames.
// Share that same pixel budget between four directed dock transitions.
private const val FRAME_COUNT = 24
private const val DOCK_PAIR_LIMIT = FRAME_COUNT / 4

internal class StageBlend {
    private val buffers = arrayOfNulls<BlendBuffer>(3)
    private var next = 0
    private var cache: StageFrames? = null

    suspend fun prepareFrames() {
        if (cache == null) cache = withContext(Dispatchers.Default) { StageFrames() }
    }

    fun clear() {
        // Recorded display lists may still own the pixels. Never recycle.
        buffers.fill(null)
        next = 0
        cache = null
    }

    fun frame(previous: ImageBitmap?, current: ImageBitmap, mix: Float, frost: ImageBitmap?, blur: Float): ImageBitmap {
        // Both two-image paths use the same opaque base and Canvas overlay.
        // Leave three-way blends and cache overflow to the rotating buffers.
        if (previous == null && frost != null && blur > 0f) {
            cache?.frame(current, frost, blur, FRAME_COUNT)?.let { return it }
        } else if (previous != null && blur == 0f) {
            cache?.frame(previous, current, mix, DOCK_PAIR_LIMIT)?.let { return it }
        }
        val buffer = buffers[next] ?: BlendBuffer().also { buffers[next] = it }
        next = (next + 1) % buffers.size
        return buffer.frame(previous, current, mix, frost, blur)
    }
}

// Do not extend the lifetime of an evicted stage or an interrupted fade's snapshot.
private class Sources(base: ImageBitmap, overlay: ImageBitmap) {
    private val first = WeakReference(base)
    private val second = WeakReference(overlay)

    fun matches(base: ImageBitmap, overlay: ImageBitmap) = first.get() === base && second.get() === overlay
}

private class StageFrames {
    // 1.32 MiB of pixels allocated off the UI thread on first motion.
    private val slots = Array(FRAME_COUNT) { BlendBuffer() }
    private val sources = arrayOfNulls<Sources>(slots.size)
    private val weights = IntArray(slots.size)
    private val used = LongArray(slots.size)
    private var tick = 0L

    fun frame(base: ImageBitmap, overlay: ImageBitmap, mix: Float, limit: Int): ImageBitmap? {
        val alpha = stageAlpha(mix)
        var oldest = 0
        var pair: Sources? = null
        var count = 0
        for (i in slots.indices) {
            val source = sources[i]
            if (source != null && (source === pair || pair == null && source.matches(base, overlay))) {
                if (weights[i] == alpha) {
                    used[i] = ++tick
                    return slots[i].result
                }
                pair = source
                count++
            }
            if (used[i] < used[oldest]) oldest = i
        }
        // Keep the first weights when a high refresh rate exceeds the budget.
        // Replacing the least recently used slot across all pairs also protects
        // the last two submissions when direction or artwork changes.
        if (count >= limit) return null
        sources[oldest] = pair ?: Sources(base, overlay)
        used[oldest] = ++tick
        weights[oldest] = alpha
        return slots[oldest].frame(null, base, 1f, overlay, mix)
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
