package app.lumen.feature.home

import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class BrowseMotionTest {
    @Test fun shorterMovesFinishEarlierInEitherDirection() {
        assertEquals(420, browseDuration(1f))
        assertEquals(210, browseDuration(-0.25f))
        assertEquals(420, browseDuration(1.1f))
        assertEquals(0, browseDuration(0f))
    }

    private class Clock : MonotonicFrameClock {
        var ms = 0L
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            ms += 16
            return onFrame(ms * 1_000_000L)
        }
    }

    @Test fun reversingFinishesAtExactDockAndDoesNotReplay() {
        val clock = Clock()
        runBlocking(clock) {
            val motion = BrowseMotion(false)
            motion.position.floatValue = 0.25f
            motion.frost.floatValue = 0.25f
            motion.stage.floatValue = 0f
            motion.move(false)
            assertTrue(clock.ms in 210L..250L)
            assertFalse(motion.running)
            assertEquals(0f, motion.position.floatValue, 0f)
            assertEquals(0f, motion.frost.floatValue, 0f)
            assertEquals(1f, motion.stage.floatValue, 0f)
            val end = clock.ms
            motion.move(false)
            assertEquals(end, clock.ms)
            motion.move(true)
            assertEquals(1f, motion.position.floatValue, 0f)
            assertEquals(1f, motion.frost.floatValue, 0f)
            assertEquals(0f, motion.stage.floatValue, 0f)
        }
    }
}
