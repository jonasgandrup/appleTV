package app.lumen.core.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.MotionDurationScale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test

class TileFocusTest {
    @Test fun liftReleaseAndRapidReversalsMatchTheOriginalSpring() {
        for (rate in listOf(30, 50, 60, 120)) {
            for (scale in listOf(0f, 0.5f, 1f, 2f)) {
                val frames = TestFrames(scale)
                val old = OriginalFocus(frames.scope)
                val clock = TileFocusClock(frames.scope)
                val tile = TileFocus()
                val period = 1_000_000_000L / rate
                fun compare() = assertEquals("rate=$rate scale=$scale time=${frames.time}",
                    old.value, tile.progress.floatValue, 0.00001f)
                try {
                    var gained = false
                    for (ticks in listOf(rate, rate, 3, 2, 1, 0, 4, 6, 8, 2, 5, rate)) {
                        gained = !gained
                        old.change(gained)
                        assertTrue(clock.change(tile, gained))
                        assertFalse(clock.change(tile, gained))
                        compare()
                        repeat(ticks) {
                            frames.tick(period)
                            compare()
                        }
                    }
                    assertFalse(frames.clock.hasAwaiters)
                    assertEquals(0f, tile.progress.floatValue, 0f)
                } finally {
                    frames.scope.cancel()
                }
            }
        }
    }

    @Test fun severalTilesReversingOverDroppedFramesStayInSync() {
        val frames = TestFrames()
        val clock = TileFocusClock(frames.scope)
        val tiles = List(6) { TileFocus() }
        val original = List(6) { OriginalFocus(frames.scope) }
        val random = kotlin.random.Random(42)
        var selected = 0
        fun change(index: Int, gained: Boolean) {
            original[index].change(gained)
            clock.change(tiles[index], gained)
        }
        try {
            change(0, true)
            repeat(500) { tick ->
                repeat(random.nextInt(3)) {
                    change(selected, false)
                    selected = (selected + random.nextInt(1, tiles.size)) % tiles.size
                    change(selected, true)
                }
                frames.tick(if (tick % 17 == 0) 230_000_000L else random.nextLong(8_000_000L, 36_000_000L))
                for (i in tiles.indices) {
                    assertEquals("tick=$tick tile=$i", original[i].value, tiles[i].progress.floatValue, 0.00001f)
                }
            }
            repeat(2) { frames.tick(500_000_000L) }
            assertFalse(frames.clock.hasAwaiters)
            assertEquals(1f, tiles[selected].progress.floatValue, 0f)
        } finally {
            frames.scope.cancel()
        }
    }

    @Test fun returnBeforeTheNextFrameCannotTriggerAnOldEdgeNudge() {
        val frames = TestFrames()
        val clock = TileFocusClock(frames.scope)
        val tile = TileFocus()
        try {
            clock.change(tile, true)
            val token = tile.generation
            clock.change(tile, true)
            assertTrue(tile.stillFocused(token))
            clock.change(tile, false)
            assertFalse(tile.stillFocused(token))
            clock.change(tile, true)
            assertFalse(tile.stillFocused(token))
            assertTrue(tile.stillFocused(tile.generation))
        } finally {
            frames.scope.cancel()
        }
    }

    @Test fun rapidMovesUseOneSubscriptionAndStopAfterTheLastTileSettles() {
        val frames = TestFrames()
        val clock = TileFocusClock(frames.scope)
        val tiles = List(6) { TileFocus() }
        try {
            tiles.forEachIndexed { index, tile ->
                if (index > 0) clock.change(tiles[index - 1], false)
                clock.change(tile, true)
                frames.tick()
                assertEquals(1, frames.subscriptions)
            }
            frames.tick(500_000_000L)
            assertFalse(frames.clock.hasAwaiters)
            assertEquals(listOf(0f, 0f, 0f, 0f, 0f, 1f), tiles.map { it.progress.floatValue })
            clock.change(tiles.last(), false)
            assertTrue(frames.clock.hasAwaiters)
        } finally {
            frames.scope.cancel()
        }
        assertFalse(frames.clock.hasAwaiters)
    }
}

/** Round 3 input callback. Keep this independent of the shared implementation. */
internal class OriginalFocus(private val scope: CoroutineScope) {
    private val focus = Animatable(0f)
    val value get() = focus.value

    fun change(gained: Boolean) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (gained && focus.value == 0f) focus.snapTo(0.14f)
            focus.animateTo(if (gained) 1f else 0f, spec)
        }
    }

    private companion object {
        val spec = spring<Float>(dampingRatio = 0.85f, stiffness = 1350f, visibilityThreshold = 0.025f)
    }
}

internal class TestFrames(scale: Float = 1f) : MonotonicFrameClock {
    val clock = BroadcastFrameClock()
    val scope = CoroutineScope(Dispatchers.Unconfined + this + object : MotionDurationScale {
        override val scaleFactor = scale
    })
    var time = 0L
    var subscriptions = 0
    private var requested = 0

    override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
        requested++
        return clock.withFrameNanos(onFrame)
    }

    fun tick(period: Long = 16_666_667L) {
        subscriptions = requested
        requested = 0
        time += period
        clock.sendFrame(time)
    }
}
