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
 * On TVs missing refreshes, blend the already blurred stage at sample
 * resolution. One texture upload replaces an offscreen render pass and
 * its GPU fence. The sharp rim is still drawn at the panel resolution.
 * Only opaque software stage images can enter this path.
 */
internal class CompactDock(val size: IntSize) {
    private val frames = arrayOfNulls<ImageBitmap>(3)
    private var next = 0
    private val canvas = Canvas()
    private val bounds = RectF(0f, 0f, size.width.toFloat(), size.height.toFloat())
    private val destination = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val inside = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
    private val atop = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
    private val dim = ((1f - (1f - CLEAR_GLASS_DIM) * (1f - LumenColors.GlassTintClear.alpha)) * 255).roundToInt()
    private val bounce = LinearGradient(
        0f, bounds.bottom * 0.6f, 0f, bounds.bottom,
        0x00FFFFFF, 0x12FFFFFF, Shader.TileMode.CLAMP,
    )
    private val highlight = RadialGradient(
        bounds.right * 0.15f, 0f, min(bounds.right * 0.5f, bounds.bottom * 3f),
        0x24FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP,
    )

    fun frame(
        current: ImageBitmap, previous: ImageBitmap?, fade: Float, origin: Offset,
        window: IntSize, dock: Size, radius: Float,
    ): ImageBitmap {
        // Rotate, as for the stage blend. Never mutate the last submitted frame.
        val image = frames[next] ?: Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
            .asImageBitmap().also { frames[next] = it }
        next = (next + 1) % frames.size
        canvas.setBitmap(image.asAndroidBitmap())
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        val sx = bounds.width() / dock.width
        val sy = bounds.height() / dock.height
        destination.set(-origin.x * sx, -origin.y * sy, (window.width - origin.x) * sx, (window.height - origin.y) * sy)
        paint.color = Color.WHITE
        canvas.drawRoundRect(bounds, radius * sx, radius * sy, paint)
        paint.xfermode = inside
        canvas.drawBitmap((previous ?: current).asAndroidBitmap(), null, destination, paint)
        paint.xfermode = atop
        if (previous != null) {
            paint.alpha = (fade * 255).roundToInt().coerceIn(0, 255)
            canvas.drawBitmap(current.asAndroidBitmap(), null, destination, paint)
        }
        paint.color = Color.argb(dim, 0, 0, 0)
        canvas.drawRect(bounds, paint)
        paint.color = Color.WHITE
        paint.shader = bounce
        canvas.drawRect(bounds, paint)
        paint.shader = highlight
        canvas.drawRect(bounds, paint)
        paint.shader = null
        paint.xfermode = null
        canvas.setBitmap(null)
        return image
    }
}
