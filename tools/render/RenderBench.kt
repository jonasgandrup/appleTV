package app.lumen.core.designsystem

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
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

    private fun compare(name: String, count: Int, setup: () -> Unit = {}, run: (Boolean, Int) -> Unit) {
        val samples = listOf(mutableListOf<Long>(), mutableListOf<Long>())
        repeat(20) { pass ->
            for (method in samples.indices.shuffled(random)) {
                if (method == 1) setup()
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
            for (mode in listOf("fade", "move", "overlap", "prepared", "cold")) {
                var prepared = emptyList<CompactDock>()
                fun draw(candidate: Boolean, i: Int): ImageBitmap {
                    val n = i / 8 % art.size
                    val previous = if (mode == "move") null else art[(n + art.lastIndex) % art.size]
                    val y = if (mode == "move" || mode == "overlap") 650f - i % 8 * 80 else 650f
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
                        val lens = if (mode == "cold" || mode == "prepared") BaselineDock(size) else base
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
                    if (mode == "prepared") prepared = List(count) { CompactDock(size) }
                }) { candidate, i ->
                    draw(candidate, i)
                }
            }
        }
    }
}
