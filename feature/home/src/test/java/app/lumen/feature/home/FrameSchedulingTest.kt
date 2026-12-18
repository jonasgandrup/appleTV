package app.lumen.feature.home

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameSchedulingTest {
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
