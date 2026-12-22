package app.lumen.core.designsystem

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** CPU cost only. Never convert these timings to display FPS. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class RenderBench {
    private val random = Random(72)

    private fun compare(name: String, count: Int, setup: (Boolean) -> Unit = {}, run: (Boolean, Int) -> Unit) {
        val samples = listOf(mutableListOf<Long>(), mutableListOf<Long>())
        repeat(20) { pass ->
            for (method in samples.indices.shuffled(random)) {
                setup(method == 1)
                val start = System.nanoTime()
                repeat(count) { run(method == 1, it) }
                if (pass >= 5) samples[method].add((System.nanoTime() - start) / count)
            }
        }
        println("$name median ns/op (base, candidate) ${samples.map { it.sorted()[7] }}")
    }

    private fun pixels(count: Int) = IntArray(count) { random.nextInt() or 0xff000000.toInt() }

    @Test fun artwork() {
        for ((w, h, radius) in listOf(Triple(160, 90, 9), Triple(96, 54, 6), Triple(192, 108, 7))) {
            val source = pixels(w * h)
            val a = source.clone()
            val b = source.clone()
            compare("Blur $w x $h", 36) { candidate, _ ->
                if (candidate) blurPixels(source.copyInto(b), w, h, radius)
                else baselineBlur(source.copyInto(a), w, h, radius)
            }
            check(a.contentEquals(b))
        }
    }

    @Test fun gridBackdrop() {
        for (opaque in listOf(true, false)) {
            val art = List(8) {
                val pixels = if (opaque) pixels(160 * 90) else IntArray(160 * 90) { random.nextInt() }
                Bitmap.createBitmap(pixels, 160, 90, Bitmap.Config.ARGB_8888).apply { setHasAlpha(!opaque) }
            }
            for (image in art) {
                val a = image.baselineBackgroundFrosted()
                val b = image.backgroundFrosted()
                check(a.sameAs(b) && a.hasAlpha() == b.hasAlpha())
            }
            compare("Grid backdrop opaque=$opaque", 32) { candidate, i ->
                val image = art[i % art.size]
                if (candidate) image.backgroundFrosted() else image.baselineBackgroundFrosted()
            }
        }
    }

    /** Include the final draw on both sides. A transparent overlay only
     * has meaning over the actual stage, so compare the composite pixels. */
    @Test fun stationaryDock() {
        val window = IntSize(1920, 1080)
        val origin = Offset(40f, 650f)
        val dock = Size(1840f, 208f)
        val size = movingLensSize(dock.width, dock.height)
        val overlay = CompactDock(size).lightingOverlay(dock, 56f)
        val base = BaselineDock(size)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val art = List(3) { n ->
            // Broad color changes and deep blur like the app backgrounds.
            val colors = pixels(160 * 90)
            for (i in colors.indices) {
                if ((i % 160 < 80) == (n == 1)) colors[i] = 0xff182339.toInt()
            }
            baselineBlur(colors, 160, 90, 9)
            Bitmap.createBitmap(colors, 160, 90, Bitmap.Config.ARGB_8888).asImageBitmap()
        }
        val viewport = Rect(-40, -650, window.width - 40, window.height - 650)
        val target = Bitmap.createBitmap(1840, 208, Bitmap.Config.ARGB_8888)
        val bounds = Rect(0, 0, target.width, target.height)
        val canvas = Canvas(target)
        val stage = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888)
        val blend = Canvas(stage)
        fun draw(candidate: Boolean, i: Int, background: Boolean) {
            val a = art[i / 8 % art.size]
            val b = art[(i / 8 + 1) % art.size]
            val mix = (i % 8 + 1) / 9f
            if (background) {
                blend.drawBitmap(a.asAndroidBitmap(), 0f, 0f, null)
                paint.alpha = (255 * mix).roundToInt()
                blend.drawBitmap(b.asAndroidBitmap(), 0f, 0f, paint)
                paint.alpha = 255
                canvas.drawBitmap(stage, null, viewport, paint)
            }
            val image = if (candidate) overlay else base.frame(b, a, mix, origin, window, dock, 56f)
            canvas.drawBitmap(image.asAndroidBitmap(), null, bounds, paint)
        }
        val a = IntArray(target.width * target.height)
        val b = a.clone()
        var peak = 0
        repeat(24) { i ->
            draw(false, i, true)
            target.asImageBitmap().readPixels(a)
            draw(true, i, true)
            target.asImageBitmap().readPixels(b)
            for (j in a.indices) for (shift in 0..24 step 8) {
                peak = maxOf(peak, abs((a[j] ushr shift and 255) - (b[j] ushr shift and 255)))
            }
        }
        check(peak <= 5) { "Stationary color difference $peak" }
        // Exclude the shared stage draw. Include the same full-size blit in both.
        compare("Dock composited fade peak=$peak", 24) { candidate, i -> draw(candidate, i, false) }
    }

    @Test fun movingMaskSurvivesClippingAndResizing() {
        val window = IntSize(1920, 1080)
        val art = List(3) {
            Bitmap.createBitmap(pixels(160 * 90), 160, 90, Bitmap.Config.ARGB_8888)
                .apply { setHasAlpha(false) }.asImageBitmap()
        }
        for (compact in listOf(false, true)) {
            val size = movingLensSize(1840f, 208f, compact)
            val base = BaselineDock(size)
            val next = CompactDock(size)
            val a = IntArray(size.width * size.height)
            val b = a.clone()
            repeat(96) { i ->
                val origin = when (i % 16) {
                    5 -> Offset(37f, -23.5f)
                    6 -> Offset(-10.2f, 900f)
                    7 -> Offset(100f, 80f)
                    else -> Offset(40f, 650.25f - (i % 8) * 70)
                }
                val dock = Size(1840f, if (i % 31 < 17) 208f else 210f)
                val radius = if (i % 23 < 12) 48f else 56f
                val current = art[(i / 4) % art.size]
                val previous = if (i % 5 == 0) null else art[(i / 4 + 1) % art.size]
                val fade = i % 11 / 10f
                base.frame(current, previous, fade, origin, window, dock, radius).readPixels(a)
                next.frame(current, previous, fade, origin, window, dock, radius).readPixels(b)
                check(a.contentEquals(b)) { "Stale mask at frame $i, size $size" }
            }
        }
    }

    @Test fun glass() {
        val art = List(6) {
            Bitmap.createBitmap(pixels(160 * 90), 160, 90, Bitmap.Config.ARGB_8888).asImageBitmap()
        }
        val window = IntSize(1920, 1080)
        val dock = Size(1840f, 208f)
        for (compact in listOf(false, true)) {
            val size = movingLensSize(dock.width, dock.height, compact)
            val base = BaselineDock(size)
            val next = CompactDock(size)
            val a = IntArray(size.width * size.height)
            val b = a.clone()
            // A real move keeps the radius. Also stress invalidation by
            // changing it on every frame of the historical overlap case.
            for (mode in listOf("move", "movingFade", "overlap", "prepared", "cold")) {
                var prepared = emptyList<CompactDock>()
                var originals = emptyList<BaselineDock>()
                fun draw(candidate: Boolean, i: Int): ImageBitmap {
                    val n = i / 8 % art.size
                    val previous = if (mode == "move") null else art[(n + art.lastIndex) % art.size]
                    val y = if (mode == "move" || mode == "movingFade" || mode == "overlap") 650f - i % 8 * 80 else 650f
                    val origin = Offset(40f, y)
                    val fade = (i % 8 + 1) / 9f
                    val radius = if (mode == "overlap" && i % 2 == 0) 48f else 56f
                    return if (candidate) {
                        val lens = when (mode) {
                            "cold" -> CompactDock(size)
                            "prepared" -> prepared.getOrNull(i) ?: CompactDock(size)
                            else -> next
                        }
                        lens.frame(art[n], previous, fade, origin, window, dock, radius)
                    } else {
                        val lens = when (mode) {
                            "cold" -> BaselineDock(size)
                            "prepared" -> originals.getOrNull(i) ?: BaselineDock(size)
                            else -> base
                        }
                        lens.frame(art[n], previous, fade, origin, window, dock, radius)
                    }
                }
                var peak = 0
                repeat(48) { i ->
                    draw(false, i).readPixels(a)
                    draw(true, i).readPixels(b)
                    for (j in a.indices) {
                        val alpha = a[j] ushr 24
                        check(alpha == b[j] ushr 24)
                        // Weight straight RGB by coverage at antialiased corners.
                        for (shift in 0..16 step 8) {
                            val delta = abs((a[j] ushr shift and 255) - (b[j] ushr shift and 255))
                            peak = maxOf(peak, (delta * alpha + 127) / 255)
                        }
                    }
                }
                check(peak <= 4) { "$mode color difference $peak" }
                val count = if (mode == "prepared" || mode == "cold") 12 else 144
                compare("Dock $size $mode peak=$peak", count, setup = {
                    if (mode == "prepared") {
                        if (it) prepared = List(count) { CompactDock(size) }
                        else originals = List(count) { BaselineDock(size) }
                    }
                }) { candidate, i ->
                    draw(candidate, i)
                }
            }
        }
    }
}
