package app.lumen.feature.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.MotionDurationScale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test

class TransitionFractionTest {
    @Test fun travelAndFadeMatchComposeOnEveryTick() {
        for (rate in listOf(30, 50, 60, 120)) {
            for (scale in listOf(0f, 0.5f, 1f, 2f)) {
                compare(rate, scale, fade = true)
                compare(rate, scale, fade = false)
            }
        }
    }

    private fun compare(rate: Int, scale: Float, fade: Boolean) {
        val clock = BroadcastFrameClock()
        val scope = CoroutineScope(Dispatchers.Unconfined + clock + object : MotionDurationScale {
            override val scaleFactor = scale
        })
        val original = Animatable(1f)
        val period = 1_000_000_000L / rate
        var now = 0L
        try {
            for (duration in if (fade) listOf(90, 110, 145, 175, 200) else listOf(90, 137, 205)) {
                // Restart the fade from a new snapshot, including before its first tick.
                for (limit in listOf(0, 3, 1, 200)) {
                    var before = 0f
                    var after = 0f
                    val baseline = scope.launch {
                        if (fade) {
                            original.snapTo(0f)
                            original.animateTo(1f, tween(duration)) { before = value }
                        } else {
                            animate(0f, 1f, animationSpec = tween(duration, easing = LinearEasing)) { f, _ -> before = f }
                        }
                    }
                    val candidate = scope.launch {
                        transitionFraction(duration, if (fade) FastOutSlowInEasing else LinearEasing) { after = it }
                    }
                    var ticks = 0
                    while (clock.hasAwaiters && ticks++ < limit) {
                        now += if (ticks % 7 == 0) period * 3 else period
                        clock.sendFrame(now)
                        val message = "rate=$rate scale=$scale fade=$fade duration=$duration tick=$ticks"
                        assertEquals(message, before, after, 0f)
                        assertEquals(message, baseline.isActive, candidate.isActive)
                    }
                    if (limit == 200) {
                        assertEquals(1f, after, 0f)
                        assertFalse(clock.hasAwaiters)
                    }
                    baseline.cancel()
                    candidate.cancel()
                }
            }
        } finally {
            scope.cancel()
        }
    }
}
