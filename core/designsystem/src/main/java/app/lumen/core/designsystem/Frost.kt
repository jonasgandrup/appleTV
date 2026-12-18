package app.lumen.core.designsystem

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalView
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * A frosted copy of the current window, for glass that floats over a whole screen. Captured once,
 * so call it from the window underneath the glass rather than from inside a dialog. Null until the
 * capture is ready, and stays null if the window can't be captured.
 */
@Composable
fun rememberFrostedWindow(): ImageBitmap? {
    val view = LocalView.current
    val image by produceState<ImageBitmap?>(null, view) {
        val window = view.context.findActivity()?.window ?: return@produceState
        val capture = Bitmap.createBitmap(FROST_WIDTH, FROST_HEIGHT, Bitmap.Config.ARGB_8888)
        val copied = suspendCancellableCoroutine { continuation ->
            runCatching {
                PixelCopy.request(
                    window,
                    capture,
                    { result -> continuation.resume(result == PixelCopy.SUCCESS) },
                    Handler(Looper.getMainLooper()),
                )
            }.onFailure { continuation.resume(false) }
        }
        if (copied) value = withContext(Dispatchers.Default) { capture.frosted().asImageBitmap() }
    }
    return image
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private const val FROST_WIDTH = 192
private const val FROST_HEIGHT = 108
private const val FROST_RADIUS = 7

/** This image, shrunk and blurred into frost. Blocking. */
fun Bitmap.frosted(): Bitmap =
    Bitmap.createScaledBitmap(this, FROST_WIDTH, FROST_HEIGHT, true).blurred(FROST_RADIUS)

/**
 * Frost for a whole screen behind tiles, as tvOS's home screen has below the top row: blurred until
 * no shape can be made out, richer in color and darker, so tiles stand out on it. All of that is
 * baked in rather than drawn over it, sparing the GPU a full-screen pass. Blocking.
 */
fun Bitmap.backgroundFrosted(): Bitmap {
    val soft = Bitmap.createScaledBitmap(this, BACKGROUND_FROST_WIDTH, BACKGROUND_FROST_HEIGHT, true).blurred(BACKGROUND_FROST_RADIUS)
    val out = Bitmap.createBitmap(BACKGROUND_FROST_WIDTH, BACKGROUND_FROST_HEIGHT, Bitmap.Config.ARGB_8888)
    // Bright art is held down further, so white art doesn't leave a grey that white tiles get lost on.
    val pixels = IntArray(BACKGROUND_FROST_WIDTH * BACKGROUND_FROST_HEIGHT).also { soft.getPixels(it, 0, BACKGROUND_FROST_WIDTH, 0, 0, BACKGROUND_FROST_WIDTH, BACKGROUND_FROST_HEIGHT) }
    val luminance = pixels.sumOf { (0.2126 * (it shr 16 and 0xFF) + 0.7152 * (it shr 8 and 0xFF) + 0.0722 * (it and 0xFF)) / 255.0 } / pixels.size
    val brightness = minOf(BACKGROUND_FROST_BRIGHTNESS, BACKGROUND_FROST_MAX_LUMINANCE / luminance.toFloat().coerceAtLeast(0.01f))
    val matrix = ColorMatrix().apply {
        setSaturation(BACKGROUND_FROST_SATURATION)
        postConcat(ColorMatrix().apply { setScale(brightness, brightness, brightness, 1f) })
    }
    Canvas(out).drawBitmap(soft, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(matrix) })
    return out
}

private const val BACKGROUND_FROST_WIDTH = 96
private const val BACKGROUND_FROST_HEIGHT = 54
private const val BACKGROUND_FROST_RADIUS = 6
private const val BACKGROUND_FROST_SATURATION = 1.5f
private const val BACKGROUND_FROST_BRIGHTNESS = 0.55f
private const val BACKGROUND_FROST_MAX_LUMINANCE = 0.2f

/**
 * A blurred copy of this bitmap: three box-blur passes, which approximate a Gaussian. Blocking, and
 * meant for small images; everything larger gets scaled down first.
 */
fun Bitmap.blurred(radius: Int): Bitmap {
    val pixels = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
    // Blurred premultiplied, so a transparent pixel's hidden color can't bleed into its neighbors.
    for (i in pixels.indices) pixels[i] = premultiply(pixels[i])
    repeat(3) { boxBlur(pixels, width, height, radius) }
    for (i in pixels.indices) pixels[i] = unpremultiply(pixels[i])
    return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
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

/** One separable box-blur pass, in place. */
private fun boxBlur(pixels: IntArray, width: Int, height: Int, radius: Int) {
    val out = IntArray(pixels.size)
    fun pass(src: IntArray, dst: IntArray, length: Int, lines: Int, step: Int, lineStep: Int) {
        for (line in 0 until lines) {
            for (i in 0 until length) {
                var a = 0
                var r = 0
                var g = 0
                var b = 0
                for (k in -radius..radius) {
                    val c = src[line * lineStep + i.plus(k).coerceIn(0, length - 1) * step]
                    a += c ushr 24
                    r += (c shr 16) and 0xFF
                    g += (c shr 8) and 0xFF
                    b += c and 0xFF
                }
                val n = 2 * radius + 1
                dst[line * lineStep + i * step] = ((a / n) shl 24) or ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
            }
        }
    }
    pass(pixels, out, width, height, step = 1, lineStep = width)
    pass(out, pixels, height, width, step = width, lineStep = 1)
}
