package app.lumen.core.designsystem

/** Three separable box blurs, with one scratch buffer for all six passes. */
internal fun blurPixels(pixels: IntArray, width: Int, height: Int, radius: Int) {
    // Premultiply so transparent pixels cannot bleed hidden colors into their neighbors.
    for (i in pixels.indices) pixels[i] = premultiply(pixels[i])
    val scratch = IntArray(pixels.size)
    repeat(3) {
        blurLines(pixels, scratch, width, height, step = 1, lineStep = width, radius)
        blurLines(scratch, pixels, height, width, step = width, lineStep = 1, radius)
    }
    for (i in pixels.indices) pixels[i] = unpremultiply(pixels[i])
}

/** Slide along a row or column, repeating edge pixels and rounding down after each pass. */
private fun blurLines(
    src: IntArray,
    dst: IntArray,
    length: Int,
    lines: Int,
    step: Int,
    lineStep: Int,
    radius: Int,
) {
    val count = 2 * radius + 1
    for (line in 0 until lines) {
        val start = line * lineStep
        var a = 0
        var r = 0
        var g = 0
        var b = 0
        for (k in -radius..radius) {
            val color = src[start + k.coerceIn(0, length - 1) * step]
            a += color ushr 24
            r += (color shr 16) and 0xFF
            g += (color shr 8) and 0xFF
            b += color and 0xFF
        }
        for (i in 0 until length) {
            dst[start + i * step] = ((a / count) shl 24) or ((r / count) shl 16) or
                ((g / count) shl 8) or (b / count)
            if (i == length - 1) break

            // All other samples are shared with the next pixel.
            val leaving = src[start + (i - radius).coerceAtLeast(0) * step]
            val entering = src[start + (i + radius + 1).coerceAtMost(length - 1) * step]
            a += (entering ushr 24) - (leaving ushr 24)
            r += ((entering shr 16) and 0xFF) - ((leaving shr 16) and 0xFF)
            g += ((entering shr 8) and 0xFF) - ((leaving shr 8) and 0xFF)
            b += (entering and 0xFF) - (leaving and 0xFF)
        }
    }
}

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
