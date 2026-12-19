package app.lumen.core.apps

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable

/** Used by the serial package collector only. Rasterize directly at the
 * resolution needed for color analysis and reuse the scratch storage. */
internal class IconSampler {
    private val bitmap = Bitmap.createBitmap(SAMPLE, SAMPLE, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    private val pixels = IntArray(SAMPLE * SAMPLE)
    private val hsv = FloatArray(3)

    fun sample(icon: Drawable): Int {
        bitmap.eraseColor(Color.TRANSPARENT)
        val bounds = icon.copyBounds()
        val save = canvas.save()
        try {
            icon.setBounds(0, 0, SAMPLE, SAMPLE)
            icon.draw(canvas)
        } finally {
            canvas.restoreToCount(save)
            icon.bounds = bounds
        }
        bitmap.getPixels(pixels, 0, SAMPLE, 0, 0, SAMPLE, SAMPLE)
        return accentColor()
    }

    /** Saturation-weighted average of the icon, clamped dark enough for white text on top. */
    private fun accentColor(): Int {
        var r = 0.0
        var g = 0.0
        var b = 0.0
        var total = 0.0
        for (c in pixels) {
            if (Color.alpha(c) < 200) continue
            Color.colorToHSV(c, hsv)
            val weight = hsv[1] * hsv[2] + 0.02
            r += Color.red(c) * weight
            g += Color.green(c) * weight
            b += Color.blue(c) * weight
            total += weight
        }
        if (total == 0.0) return DEFAULT_ACCENT
        Color.colorToHSV(Color.rgb((r / total).toInt(), (g / total).toInt(), (b / total).toInt()), hsv)
        hsv[2] = hsv[2].coerceIn(0.22f, 0.5f)
        return Color.HSVToColor(hsv)
    }

    private companion object {
        const val SAMPLE = 24
        val DEFAULT_ACCENT = Color.rgb(44, 44, 52)
    }
}
