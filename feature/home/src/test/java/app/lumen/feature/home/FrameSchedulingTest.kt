package app.lumen.feature.home

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameSchedulingTest {
    @Test fun adaptiveLensIgnoresIdleGapsAndNeedsSustainedRecovery() {
        val pressure = MotionPressure()
        val budget = smoothFrameBudgetNs(60f)
        repeat(3) { pressure.sample(33_333_333, budget) }
        pressure.sample(800_000_000, budget)
        assertFalse(pressure.compact)
        pressure.sample(33_333_333, budget)
        repeat(11) { pressure.sample(16_666_667, budget) }
        assertTrue(pressure.compact)
        pressure.sample(16_666_667, budget)
        assertFalse(pressure.compact)
        repeat(50) { pressure.sample(33_333_333, smoothFrameBudgetNs(30f)) }
        assertFalse(pressure.compact)
    }

    @Test fun drawObserverIgnoresIdleAndResetsAfterWake() {
        val pressure = MotionPressure()
        repeat(10) {
            assertFalse(pressure.onDraw(1_000_000L + it * 100_000_000L))
            pressure.onDraw(0)
        }
        repeat(5) { pressure.onDraw(1_000_000_000L + it * 33_333_333L) }
        assertTrue(pressure.compact)
        pressure.reset(smoothFrameBudgetNs(30f))
        repeat(10) { assertFalse(pressure.onDraw(1_000_000L + it * 33_333_333L)) }
    }

    @Test fun smoothFramesFollowTheActualDisplayPeriod() {
        for (rate in listOf(24f, 30f, 50f, 59.94f, 60f, 120f)) {
            val budget = smoothFrameBudgetNs(rate)
            val oneRefresh = (1_000_000_000.0 / rate).toLong()
            assertTrue(budget >= oneRefresh)
            assertTrue(budget < 2 * oneRefresh)
        }
        assertEquals(smoothFrameBudgetNs(60f), smoothFrameBudgetNs(Float.NaN))
        assertEquals(smoothFrameBudgetNs(60f), smoothFrameBudgetNs(0f))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun anotherPressExtendsTheQuietPeriodButCannotStarveWork() = runTest {
        var until = 100L
        launch {
            delay(50)
            until = 200L
        }
        awaitNavigationIdle(quietInMs = { until - testScheduler.currentTime }) { false }
        assertEquals(200L, testScheduler.currentTime)
        awaitNavigationIdle(timeoutMs = 700, quietInMs = { 180L }) { false }
        assertEquals(900L, testScheduler.currentTime)
    }

    @Test fun idleRefreshDoesNotSubscribe() = runBlocking {
        var checks = 0
        awaitNavigationIdle { checks++; false }
        assertEquals(1, checks)
    }

    @Test fun refreshResumesWhenMotionEnds() = runBlocking {
        val busy = mutableStateOf(true)
        var refreshed = false
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            awaitNavigationIdle(5_000L) { busy.value }
            refreshed = true
        }
        assertFalse(refreshed)
        busy.value = false
        Snapshot.sendApplyNotifications()
        withTimeout(1_000L) { job.join() }
        assertTrue(refreshed)
    }

    @Test fun continuousMotionCannotStarveRefresh() = runBlocking {
        withTimeout(2_000L) { awaitNavigationIdle(25L) { true } }
    }

    @Test fun leavingHomeCancelsPendingRefresh() = runBlocking {
        var refreshed = false
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            awaitNavigationIdle { true }
            refreshed = true
        }
        job.cancelAndJoin()
        assertFalse(refreshed)
    }
}
