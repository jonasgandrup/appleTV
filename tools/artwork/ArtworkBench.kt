package app.lumen.core.apps

import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream
import kotlin.random.Random
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Opt-in comparison against the same source revision as RenderBench. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ArtworkBench {
    private fun poster(w: Int, h: Int, alpha: Boolean = false, inset: Int = 0): ByteArray {
        val pixels = IntArray(w * h) { i ->
            when (i / w) {
                in inset until h - inset -> Color.argb(if (alpha) 128 else 255, 190, i % w % 256, i / w % 256)
                else -> Color.BLACK
            }
        }
        val bitmap = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().use {
            check(bitmap.compress(if (alpha) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 95, it))
            it.toByteArray()
        }
    }

    @Test fun postersAndGlows() {
        val small = poster(448, 252)
        val large = poster(782, 440)
        val bad = byteArrayOf(1, 2, 3)
        val portrait = poster(600, 800)
        for (art in listOf(small, large, poster(448, 252, alpha = true), poster(640, 480, inset = 60), poster(1600, 900))) {
            for (shelf in listOf(true, false)) {
                val w = if (shelf) 782 else 448
                val h = if (shelf) 440 else 252
                val old = checkNotNull(baselineDecodeArt(art, w, h, !shelf, 200))
                val next = checkNotNull(decodeArt(listOf(bad, portrait, art), w, h, !shelf, 200))
                check(old.sameAs(next) && !next.hasAlpha())
                val item = checkNotNull(decodePoster(listOf(art), shelf))
                check(!item.thumbnail.isRecycled)
                if (shelf) check(Bitmap.createScaledBitmap(old, 192, 108, true).sameAs(item.glow))
                else check(item.glow == null)
            }
        }
        val best = baselineDecodeArt(large, 782, 440, false, 200)!!
        check(best.sameAs(decodeArt(listOf(small, large), 782, 440, false, 200)))
        check(decodePoster(listOf(bad, portrait, poster(190, 100)), true) == null)
    }

    @Test fun reads() {
        val random = Random(21)
        for (size in listOf(48, 256, 3072)) {
            val bytes = random.nextBytes(size * 1024)
            val runs = if (size == 3072) 3 else 32
            val samples = listOf(mutableListOf<Long>(), mutableListOf<Long>())
            repeat(20) { pass ->
                for (method in samples.indices.shuffled(random)) {
                    var output: ByteArray? = null
                    val start = System.nanoTime()
                    repeat(runs) {
                        val stream = bytes.inputStream()
                        output = if (method == 0) stream.baselineReadArtwork() else stream.readArtwork()
                    }
                    val time = System.nanoTime() - start
                    check(bytes.contentEquals(output))
                    if (pass >= 5) samples[method].add(time / runs)
                }
            }
            println("Read $size KiB median ns/op (base, candidate) ${samples.map { it.sorted()[7] }}")
        }
    }
}
