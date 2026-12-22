package app.lumen.feature.home

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class BrowseMotionTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun rapidReversalCancelsReturnWithoutAnExtraComposition() = runTest {
        val clock = BroadcastFrameClock()
        val below = mutableStateOf(true)
        val motion = BrowseMotion(true)
        val scroll = HomeScroll(380f)
        var returns = 0
        val collector = launch(clock) {
            followBrowse({ below.value }, motion) {
                scroll.toTop()
                returns++
            }
        }
        runCurrent()
        fun target(value: Boolean) {
            below.value = value
            Snapshot.sendApplyNotifications()
            runCurrent()
        }
        fun frame(ms: Long) {
            clock.sendFrame(ms * 1_000_000L)
            runCurrent()
        }
        target(false)
        assertTrue(motion.running)
        frame(16)
        frame(80)
        val midway = motion.position.floatValue
        assertTrue(midway > 0f && midway < 1f)
        assertEquals(midway, scroll.value / 380f, 0.001f)
        target(true)
        frame(96)
        frame(340)
        assertEquals(1f, motion.position.floatValue, 0f)
        assertEquals(0f, motion.stage.floatValue, 0f)
        assertFalse(motion.running)
        assertEquals(0, returns)
        assertFalse(clock.hasAwaiters)
        target(false)
        frame(360)
        frame(600)
        assertEquals(1, returns)
        assertEquals(0f, scroll.value, 0.001f)
        assertEquals(1f, motion.stage.floatValue, 0f)
        assertFalse(clock.hasAwaiters)
        collector.cancelAndJoin()
    }

    @Test fun firstGridRowStaysPutOnlyWithRoomForItsLabel() {
        assertTrue(fitsBelowContinue(694f, 156f, 1080f))
        assertFalse(fitsBelowContinue(694f, 156f, 920f))
        assertFalse(fitsBelowContinue(950f, 156f, 1080f))
        assertFalse(fitsBelowContinue(60f, 156f, 1080f))
    }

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

    @Test fun returningFromGridLandsAtTopOnceAndStops() {
        val clock = Clock()
        runBlocking(clock) {
            val scroll = HomeScroll(380f)
            scroll.resize(500, 1080)
            scroll.returnToContinue()
            assertEquals(0f, scroll.value, 0.001f)
            assertTrue(clock.ms in 235L..310L)
            val finished = clock.ms
            scroll.returnToContinue()
            assertEquals(finished, clock.ms)
        }
    }

    @Test fun movingDownAndBackTakesTheSameTimeAndLeavesNoFadeRunning() {
        val clock = Clock()
        runBlocking(clock) {
            val motion = BrowseMotion(false)
            motion.move(true)
            val down = clock.ms
            assertEquals(1f, motion.position.floatValue, 0f)
            assertEquals(0f, motion.stage.floatValue, 0f)
            assertFalse(motion.running)
            motion.move(false)
            assertEquals(down, clock.ms - down)
            assertEquals(1f, motion.stage.floatValue, 0f)
        }
    }

    @Test fun fullReturnFinishesWithTheScrollAndRestoresTheStage() {
        val clock = Clock()
        runBlocking(clock) {
            val motion = BrowseMotion(true)
            motion.move(false)
            val elapsed = clock.ms
            assertTrue(elapsed in 205L..237L)
            assertFalse(motion.running)
            assertEquals(0f, motion.position.floatValue, 0f)
            assertEquals(1f, motion.stage.floatValue, 0f)

            val scroll = HomeScroll(380f)
            scroll.resize(500, 1080)
            scroll.toTop()
            assertEquals(0f, scroll.value, 0.001f)
            assertEquals(elapsed, clock.ms - elapsed)
        }
    }

    @Test fun reversingFinishesAtExactDockAndDoesNotReplay() {
        val clock = Clock()
        runBlocking(clock) {
            val motion = BrowseMotion(false)
            motion.position.floatValue = 0.25f
            motion.stage.floatValue = 0f
            motion.move(false)
            assertTrue(clock.ms in 103L..135L)
            assertFalse(motion.running)
            assertEquals(0f, motion.position.floatValue, 0f)
            assertEquals(1f, motion.stage.floatValue, 0f)
            val end = clock.ms
            motion.move(false)
            assertEquals(end, clock.ms)
            motion.move(true)
            assertEquals(1f, motion.position.floatValue, 0f)
            assertEquals(0f, motion.stage.floatValue, 0f)
        }
    }
}
