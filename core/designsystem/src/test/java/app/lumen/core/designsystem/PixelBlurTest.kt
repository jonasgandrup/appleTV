package app.lumen.core.designsystem

import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Test

class PixelBlurTest {
    @Test fun matchesFullConvolution() {
        val random = Random(107)
        for ((w, h) in listOf(1 to 1, 1 to 11, 12 to 1, 23 to 19)) {
            for (radius in listOf(0, 1, 6, 7, 9)) {
                for (opaque in listOf(true, false)) {
                    val pixels = IntArray(w * h) { random.nextInt() or if (opaque) 0xff000000.toInt() else 0 }
                    val expected = reference(pixels, w, h, radius)
                    blurPixels(pixels, w, h, radius)
                    assertArrayEquals("size=$w x $h radius=$radius opaque=$opaque", expected, pixels)
                }
            }
        }
    }

    @Test fun packedChannelsStayIndependentAtTheLargestWindow() {
        val mixed = intArrayOf(-1, 0xff00ff00.toInt(), 0xffff00ff.toInt(), 0xff0000ff.toInt(), -1, -1)
        for (radius in listOf(9, 128, 129)) {
            for (source in listOf(mixed, IntArray(6) { -1 })) {
                val actual = source.clone()
                blurPixels(actual, 3, 2, radius)
                assertArrayEquals(reference(source, 3, 2, radius), actual)
            }
        }
    }

    @Test fun transparentColorDoesNotBleed() {
        val pixels = intArrayOf(0x00ff0000, 0xff0000ff.toInt(), 0x00ff0000)
        blurPixels(pixels, 3, 1, 1)
        assertArrayEquals(IntArray(3) { 0x550000ff }, pixels)
    }

    private fun reference(input: IntArray, w: Int, h: Int, radius: Int): IntArray {
        val result = IntArray(input.size)
        for (shift in listOf(24, 16, 8, 0)) {
            var values = IntArray(input.size) { i ->
                val alpha = input[i] ushr 24
                if (shift == 24) alpha else (input[i] ushr shift and 255) * alpha / 255
            }
            repeat(3) {
                values = IntArray(input.size) { i ->
                    (-radius..radius).sumOf { dx ->
                        values[i / w * w + (i % w + dx).coerceIn(0, w - 1)]
                    } / (2 * radius + 1)
                }
                values = IntArray(input.size) { i ->
                    (-radius..radius).sumOf { dy ->
                        values[(i / w + dy).coerceIn(0, h - 1) * w + i % w]
                    } / (2 * radius + 1)
                }
            }
            for (i in input.indices) {
                val alpha = result[i] ushr 24
                val value = when {
                    shift == 24 -> values[i]
                    alpha == 0 -> 0
                    else -> values[i] * 255 / alpha
                }
                result[i] = result[i] or (value shl shift)
            }
        }
        return result
    }
}
