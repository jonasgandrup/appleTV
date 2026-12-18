package app.lumen.core.designsystem

import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Test

class PixelBlurTest {
    @Test
    fun matchesDirectSamplingForEveryBackdropSize() {
        checkBlur(160, 90, 9)
        checkBlur(96, 54, 6)
        checkBlur(192, 108, 7)
    }

    @Test
    fun repeatsEdgePixelsEvenWhenTheWindowIsWiderThanTheImage() {
        checkBlur(1, 1, 9)
        checkBlur(1, 13, 7)
        checkBlur(11, 1, 6)
        checkBlur(5, 3, 0)
        checkBlur(7, 5, 1)
        checkBlur(4, 3, 9)
    }

    @Test
    fun opaquePicturesAndBothSidesOfTheDivisionCutoffMatchDirectSampling() {
        for (radius in listOf(0, 1, 6, 7, 9, 63, 64)) {
            val random = Random(radius)
            val pixels = IntArray(13 * 8) { random.nextInt() or 0xFF000000.toInt() }
            val expected = reference(pixels, 13, 8, radius)
            blurPixels(pixels, 13, 8, radius)
            assertArrayEquals("radius $radius", expected, pixels)
        }
    }

    @Test
    fun transparentColorsCannotTintTheResult() {
        val pixels = intArrayOf(0x00FF0000, 0xFF0000FF.toInt(), 0x0000FF00)
        blurPixels(pixels, 3, 1, 1)
        assertArrayEquals(IntArray(3) { 0x550000FF }, pixels)
    }

    private fun checkBlur(width: Int, height: Int, radius: Int) {
        val random = Random(42)
        val pixels = IntArray(width * height) { random.nextInt() }
        val expected = reference(pixels, width, height, radius)
        blurPixels(pixels, width, height, radius)
        assertArrayEquals("${width}x$height radius $radius", expected, pixels)
    }

    // Average each channel independently from scratch. Rounding after each direction is visible.
    private fun reference(input: IntArray, width: Int, height: Int, radius: Int): IntArray {
        fun average(values: IntArray, horizontal: Boolean) = IntArray(input.size) { i ->
            val x = i % width
            val y = i / width
            var sum = 0
            for (offset in -radius..radius) {
                val column = if (horizontal) (x + offset).coerceIn(0, width - 1) else x
                val row = if (horizontal) y else (y + offset).coerceIn(0, height - 1)
                sum += values[row * width + column]
            }
            sum / (2 * radius + 1)
        }

        fun channel(values: IntArray): IntArray {
            var result = values
            repeat(3) { result = average(average(result, true), false) }
            return result
        }

        val alpha = channel(IntArray(input.size) { input[it] ushr 24 })
        val result = IntArray(input.size) { alpha[it] shl 24 }
        for (shift in listOf(16, 8, 0)) {
            val color = channel(IntArray(input.size) { i ->
                ((input[i] ushr shift) and 255) * (input[i] ushr 24) / 255
            })
            for (i in input.indices) {
                if (alpha[i] == 0) continue
                val value = (color[i] * 255 / alpha[i]).coerceAtMost(255)
                result[i] = result[i] or (value shl shift)
            }
        }
        return result
    }
}
