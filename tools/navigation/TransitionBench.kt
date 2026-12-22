package app.lumen.feature.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.mutableFloatStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Test

/** Only the transition driver and its state writes. Excludes view rendering. */
class TransitionBench {
    private val bean = Class.forName("java.lang.management.ManagementFactory")
        .getMethod("getThreadMXBean").invoke(null)
    private val readBytes = Class.forName("com.sun.management.ThreadMXBean")
        .getMethod("getCurrentThreadAllocatedBytes")
    private fun allocated() = readBytes.invoke(bean) as Long

    private class Driver(val optimized: Boolean) {
        val clock = BroadcastFrameClock()
        val scope = CoroutineScope(Dispatchers.Unconfined + clock)
        val old = Animatable(1f)
        val visible = mutableFloatStateOf(1f)
        var checksum = 0f
        var now = 0L

        fun play(fade: Boolean) {
            scope.launch {
                if (fade) {
                    visible.floatValue = 0f
                    if (optimized) {
                        transitionFraction(145) { visible.floatValue = it }
                    } else {
                        old.snapTo(0f)
                        old.animateTo(1f, tween(145)) { visible.floatValue = value }
                    }
                } else if (optimized) {
                    transitionFraction(205, LinearEasing) { visible.floatValue = it }
                } else {
                    animate(0f, 1f, animationSpec = tween(205, easing = LinearEasing)) { f, _ ->
                        visible.floatValue = f
                    }
                }
            }
            while (clock.hasAwaiters) {
                now += 16_666_667L
                clock.sendFrame(now)
                checksum += visible.floatValue
            }
        }
    }

    @Test fun compare() {
        check(allocated() >= 0L)
        for (fade in listOf(false, true)) {
            val drivers = listOf(Driver(false), Driver(true))
            val batch = 100
            try {
                repeat(36) { trial ->
                    for (i in 0..1) {
                        val driver = drivers[(trial + i) % 2]
                        val before = allocated()
                        val start = System.nanoTime()
                        repeat(batch) { driver.play(fade) }
                        val ns = (System.nanoTime() - start) / batch
                        val bytes = (allocated() - before) / batch
                        if (trial >= 16) println("TWEEN,$fade,$trial,${driver.optimized},$ns,$bytes")
                    }
                    check(drivers[0].checksum == drivers[1].checksum)
                }
            } finally {
                drivers.forEach { it.scope.cancel() }
            }
        }
    }
}
