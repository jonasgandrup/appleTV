package app.lumen.core.designsystem

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * When scrolling, crop the already blurred stage at sample resolution.
 * One texture upload replaces an offscreen render pass and
 * its GPU fence. The sharp rim is still drawn at the panel resolution.
 * Only opaque software stage images can enter this path.
 */
internal class CompactDock(val size: IntSize) {
    private fun bitmap() = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)

    // Construction runs on the worker. Include every rotation slot so
    // the second and third frames of a scroll don't allocate on the UI thread.
    private val frames = Array(3) { bitmap().asImageBitmap() }
    // SRC_IN followed by SRC_ATOP with opaque stage images leaves each
    // slot's antialiased coverage intact. Reuse it across full-window crops.
    private val maskX = FloatArray(frames.size) { Float.NaN }
    private val maskY = FloatArray(frames.size)
    private var next = 0
    private val canvas = Canvas()
    private val bounds = RectF(0f, 0f, size.width.toFloat(), size.height.toFloat())
    private val destination = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val inside = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
    private val atop = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
    // The dimming and both reflections depend only on lens size. Combine
    // them once, then apply them inside the animated mask with SRC_ATOP.
    private val lighting = bitmap().apply {
        val dim = ((1f - (1f - CLEAR_GLASS_DIM) * (1f - LumenColors.GlassTintClear.alpha)) * 255).roundToInt()
        val bounce = LinearGradient(
            0f, bounds.bottom * 0.6f, 0f, bounds.bottom,
            0x00FFFFFF, 0x12FFFFFF, Shader.TileMode.CLAMP,
        )
        val highlight = RadialGradient(
            bounds.right * 0.15f, 0f, min(bounds.right * 0.5f, bounds.bottom * 3f),
            0x24FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP,
        )
        val overlay = Canvas(this)
        paint.color = Color.argb(dim, 0, 0, 0)
        overlay.drawRect(bounds, paint)
        paint.color = Color.WHITE
        paint.shader = bounce
        overlay.drawRect(bounds, paint)
        paint.shader = highlight
        overlay.drawRect(bounds, paint)
        paint.shader = null
    }

    // A stationary dock sits directly over the same opaque blend it would
    // sample. Only the lighting is missing. Mask it once on the worker.
    fun lightingOverlay(dock: Size, radius: Float): ImageBitmap {
        val overlay = bitmap()
        canvas.setBitmap(overlay)
        canvas.drawRoundRect(bounds, radius * size.width / dock.width, radius * size.height / dock.height, paint)
        paint.xfermode = inside
        canvas.drawBitmap(lighting, 0f, 0f, paint)
        paint.xfermode = null
        canvas.setBitmap(null)
        overlay.prepareToDraw()
        return overlay.asImageBitmap()
    }

    fun frame(
        current: ImageBitmap, previous: ImageBitmap?, fade: Float, origin: Offset,
        window: IntSize, dock: Size, radius: Float,
    ): ImageBitmap {
        // Rotate, as for the stage blend. Never mutate the last submitted frame.
        val slot = next
        val image = frames[slot]
        next = (next + 1) % frames.size
        val sx = bounds.width() / dock.width
        val sy = bounds.height() / dock.height
        destination.set(-origin.x * sx, -origin.y * sy, (window.width - origin.x) * sx, (window.height - origin.y) * sy)
        val rx = radius * sx
        val ry = radius * sy
        // A moving crop changes every frame. Draw straight into the
        // rotating output instead of caching and copying the outgoing crop.
        canvas.setBitmap(image.asAndroidBitmap())
        // An offscreen crop may leave part of the old color untouched.
        // Start clean in that case, and whenever the physical radius changes.
        val covered = destination.contains(bounds)
        if (!covered || maskX[slot] != rx || maskY[slot] != ry) {
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            canvas.drawRoundRect(bounds, rx, ry, paint)
            maskX[slot] = if (covered) rx else Float.NaN
            maskY[slot] = ry
        }
        paint.xfermode = inside
        canvas.drawBitmap((previous ?: current).asAndroidBitmap(), null, destination, paint)
        if (previous != null) {
            paint.xfermode = atop
            paint.alpha = (fade * 255).roundToInt().coerceIn(0, 255)
            canvas.drawBitmap(current.asAndroidBitmap(), null, destination, paint)
        }
        paint.xfermode = atop
        paint.color = Color.WHITE
        canvas.drawBitmap(lighting, 0f, 0f, paint)
        paint.xfermode = null
        canvas.setBitmap(null)
        return image
    }
}
