package app.lumen.core.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class AccentWeightTest {
    @Test fun matchesSaturationTimesValueIncludingBlackAndGreys() {
        val levels = listOf(0, 1, 50, 127, 191, 254, 255)
        for (r in levels) for (g in levels) for (b in levels) {
            val peak = maxOf(r, g, b)
            val v = peak / 255f
            val saturation = if (peak == 0) 0f else 1f - minOf(r, g, b).toFloat() / peak
            assertEquals(saturation * v + 0.02, accentWeight(r, g, b), 1e-7)
        }
    }
}
