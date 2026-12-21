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
    val out = Bitmap.createScaledBitmap(this, BACKGROUND_FROST_WIDTH, BACKGROUND_FROST_HEIGHT, true)
        .tonedBlur(
            radius = BACKGROUND_FROST_RADIUS, saturation = BACKGROUND_FROST_SATURATION,
            targetLuminance = BACKGROUND_FROST_MAX_LUMINANCE, minGain = 0f, maxGain = BACKGROUND_FROST_BRIGHTNESS,
        )
    if (!hasAlpha()) out.setHasAlpha(false)
    return out
}

/**
 * Shared by the stage and its darker grid backdrop. Compute brightness from
 * the blur buffer while it is still available, avoiding a second pixel array
 * and bitmap readback. Only translucent images require Android's round trip
 * through premultiplied pixels to match the colors seen by the filter.
 */
fun Bitmap.tonedBlur(radius: Int, saturation: Float, targetLuminance: Float, minGain: Float, maxGain: Float): Bitmap {
    val w = width
    val h = height
    val pixels = IntArray(w * h)
    getPixels(pixels, 0, w, 0, 0, w, h)
    val opaque = blurPixels(pixels, w, h, radius)
    val soft = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    if (!opaque) soft.getPixels(pixels, 0, w, 0, 0, w, h)
    var red = 0L
    var green = 0L
    var blue = 0L
    for (c in pixels) {
        red += c ushr 16 and 255
        green += c ushr 8 and 255
        blue += c and 255
    }
    val luminance = (0.2126 * red + 0.7152 * green + 0.0722 * blue) / (255.0 * pixels.size)
    val gain = (targetLuminance / luminance.toFloat().coerceAtLeast(0.01f)).coerceIn(minGain, maxGain)
    val matrix = ColorMatrix().apply {
        setSaturation(saturation)
        postConcat(ColorMatrix().apply { setScale(gain, gain, gain, 1f) })
    }
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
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
    blurPixels(pixels, width, height, radius)
    return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
}
