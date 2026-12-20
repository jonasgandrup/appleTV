package app.lumen.feature.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.roundToInt

/**
 * While a slow TV is moving, let the rasterizer interpolate the colors of the
 * already blurred stage. No texture fetch for each of the panel's pixels and
 * no upload of a new texture on each fade. Only used for opaque software art.
 */
internal class StageMesh {
    private val grid = StageGrid()
    private val samples = Bitmap.createBitmap(grid.columns, grid.rows, Bitmap.Config.ARGB_8888)
    private val sampler = Canvas(samples)
    private val filter = Paint(Paint.FILTER_BITMAP_FLAG)
    // Fill every sample, including the final row and column.
    private val bounds = RectF(0f, 0f, grid.columns.toFloat(), grid.rows.toFloat())
    private val fill = Paint().apply { color = android.graphics.Color.WHITE }
    // Canvas validates the color buffer against the number of coordinates.
    private val colors = IntArray(grid.positions.size)

    // The rasterizer only sees vertex colors. Sample the opaque endpoints
    // directly into that grid instead of blending a 160 x 90 intermediate
    // and immediately shrinking it. Never write into a submitted texture.
    fun draw(
        scope: DrawScope, image: ImageBitmap, previous: ImageBitmap? = null,
        mix: Float = 1f, frost: ImageBitmap? = null, blur: Float = 0f,
    ) {
        val canvas = scope.drawContext.canvas.nativeCanvas
        sample(previous ?: image, 1f)
        if (previous != null) sample(image, mix)
        if (frost != null && blur > 0f) sample(frost, blur)
        samples.getPixels(colors, 0, grid.columns, 0, 0, grid.columns, grid.rows)
        grid.resize(scope.size.width, scope.size.height)
        canvas.drawVertices(
            Canvas.VertexMode.TRIANGLES, grid.positions.size, grid.positions, 0,
            null, 0, colors, 0, grid.indices, 0, grid.indices.size, fill,
        )
    }

    private fun sample(image: ImageBitmap, alpha: Float) {
        filter.alpha = (alpha * 255).roundToInt().coerceIn(0, 255)
        sampler.drawBitmap(image.asAndroidBitmap(), null, bounds, filter)
    }
}

/** One color every four texels of the stage blur, including both edges. */
internal class StageGrid {
    val columns = STAGE_BLUR_WIDTH / 4 + 1
    val rows = (STAGE_BLUR_HEIGHT + 3) / 4 + 1
    val positions = FloatArray(columns * rows * 2)
    val indices = ShortArray((columns - 1) * (rows - 1) * 6).apply {
        var i = 0
        for (y in 0 until rows - 1) for (x in 0 until columns - 1) {
            val a = y * columns + x
            val b = a + columns
            this[i++] = a.toShort()
            this[i++] = (a + 1).toShort()
            this[i++] = b.toShort()
            this[i++] = b.toShort()
            this[i++] = (a + 1).toShort()
            this[i++] = (b + 1).toShort()
        }
    }

    fun resize(width: Float, height: Float) {
        if (positions[positions.lastIndex - 1] == width && positions.last() == height) return
        var i = 0
        for (y in 0 until rows) for (x in 0 until columns) {
            positions[i++] = x * width / (columns - 1)
            positions[i++] = y * height / (rows - 1)
        }
    }
}
