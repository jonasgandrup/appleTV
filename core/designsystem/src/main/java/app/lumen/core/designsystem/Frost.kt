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
    if (!hasAlpha()) out.setHasAlpha(false)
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
