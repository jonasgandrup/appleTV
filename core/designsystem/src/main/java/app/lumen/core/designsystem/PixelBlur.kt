package app.lumen.core.designsystem

/** Keep straight-alpha RGB out of neighboring pixels. Return true for opaque input. */
internal fun blurPixels(pixels: IntArray, width: Int, height: Int, radius: Int): Boolean {
    val transparent = pixels.any { it ushr 24 != 255 }
    if (transparent) for (i in pixels.indices) pixels[i] = premultiply(pixels[i])
    val scratch = IntArray(pixels.size)
    val table = when (radius) {
        6 -> backgroundAverages
        7 -> windowAverages
        9 -> stageAverages
        else -> averages(radius)
    }
    if (!transparent && radius <= 128) {
        // Transpose on write so both directions read contiguous rows. The
        // second pass restores the original orientation without another copy.
        repeat(3) {
            blurOpaque(pixels, scratch, width, height, radius, table)
            blurOpaque(scratch, pixels, height, width, radius, table)
        }
        return true
    }
    repeat(3) {
        blurLines(pixels, scratch, width, height, radius, table = table, step = 1, lineStep = width)
        blurLines(scratch, pixels, height, width, radius, table = table, step = width, lineStep = 1)
    }
    if (transparent) for (i in pixels.indices) pixels[i] = unpremultiply(pixels[i])
    return !transparent
}

// Six passes over four channels. Reuse exact integer quotients for the
// three production radii (under 47 KiB total), including the all-white sum.
private fun averages(radius: Int): IntArray {
    val width = 2 * radius + 1
    return IntArray(255 * width + 1) { it / width }
}

private val backgroundAverages = averages(6)
private val windowAverages = averages(7)
private val stageAverages = averages(9)

private fun premultiply(c: Int): Int {
    val a = c ushr 24
    return (a shl 24) or
        (((c shr 16 and 0xFF) * a / 255) shl 16) or
        (((c shr 8 and 0xFF) * a / 255) shl 8) or
        ((c and 0xFF) * a / 255)
}

private fun unpremultiply(c: Int): Int {
    val a = c ushr 24
    if (a == 0) return 0
    return (a shl 24) or
        (((c shr 16 and 0xFF) * 255 / a).coerceAtMost(255) shl 16) or
        (((c shr 8 and 0xFF) * 255 / a).coerceAtMost(255) shl 8) or
        ((c and 0xFF) * 255 / a).coerceAtMost(255)
}

/** Clamp the edges and round down after each pass, just like a full box convolution. */
private fun blurLines(
    src: IntArray, dst: IntArray, length: Int, lines: Int, radius: Int, table: IntArray, step: Int, lineStep: Int,
) {
    for (line in 0 until lines) {
        val base = line * lineStep
        var a = 0
        var r = 0
        var g = 0
        var b = 0
        for (k in -radius..radius) {
            val c = src[base + k.coerceIn(0, length - 1) * step]
            a += c ushr 24
            r += c shr 16 and 255
            g += c shr 8 and 255
            b += c and 255
        }
        for (i in 0 until length) {
            dst[base + i * step] = (table[a] shl 24) or (table[r] shl 16) or (table[g] shl 8) or table[b]
            // Only the two ends of the window change when advancing one pixel.
            val left = src[base + (i - radius).coerceAtLeast(0) * step]
            val right = src[base + (i + radius + 1).coerceAtMost(length - 1) * step]
            a += (right ushr 24) - (left ushr 24)
            r += (right shr 16 and 255) - (left shr 16 and 255)
            g += (right shr 8 and 255) - (left shr 8 and 255)
            b += (right and 255) - (left and 255)
        }
    }
}

/**
 * Most stage and grid images are opaque. Alpha stays at 255, and the red
 * and blue sums fit in two halves of one Int (257 * 255 = 65535). Sliding
 * the window cannot borrow across the halves because the departing pixel
 * is part of the sum. Keep green in its original byte position until lookup.
 */
private fun blurOpaque(
    src: IntArray, dst: IntArray, length: Int, lines: Int, radius: Int, table: IntArray,
) {
    for (line in 0 until lines) {
        val base = line * length
        val first = src[base]
        var rb = (first and 0xff00ff) * (radius + 1)
        var g = (first and 0xff00) * (radius + 1)
        for (k in 1..radius) {
            val c = src[base + k.coerceAtMost(length - 1)]
            rb += c and 0xff00ff
            g += c and 0xff00
        }
        for (i in 0 until length) {
            dst[i * lines + line] = 0xff000000.toInt() or (table[rb ushr 16] shl 16) or
                (table[g ushr 8] shl 8) or table[rb and 0xffff]
            val left = src[base + (i - radius).coerceAtLeast(0)]
            val right = src[base + (i + radius + 1).coerceAtMost(length - 1)]
            rb += (right and 0xff00ff) - (left and 0xff00ff)
            g += (right and 0xff00) - (left and 0xff00)
        }
    }
}
