package app.lumen.feature.home

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composition
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Only compare scheduling here. There are no Android views, layout or rendering. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class BrowseStartTest {
    @Test fun changingRowsStartsTravelOneClockTickEarlier() {
        for (rate in listOf(30, 50, 60, 120)) checkStart(1_000_000_000L / rate)
    }

    private fun checkStart(periodNs: Long) = runTest {
        val clock = BroadcastFrameClock()
        val recomposer = Recomposer(coroutineContext + clock)
        val composition = Composition(object : AbstractApplier<Unit>(Unit) {
            override fun insertBottomUp(index: Int, instance: Unit) = Unit
            override fun insertTopDown(index: Int, instance: Unit) = Unit
            override fun move(from: Int, to: Int, count: Int) = Unit
            override fun remove(index: Int, count: Int) = Unit
            override fun onClear() = Unit
        }, recomposer)
        val runner = launch(clock) { recomposer.runRecomposeAndApplyChanges() }
        val below = mutableStateOf(false)
        val keyed = BrowseMotion(false)
        val observed = BrowseMotion(false)
        try {
            composition.setContent {
                // Both paths see the same focus change and use the same easing.
                val target = below.value
                LaunchedEffect(target) { keyed.move(target) }
                LaunchedEffect(Unit) { followBrowse({ below.value }, observed) {} }
            }
            runCurrent()
            fun tick(frame: Long) {
                clock.sendFrame(frame * periodNs)
                runCurrent()
            }
            tick(1)
            below.value = true
            Snapshot.sendApplyNotifications()
            runCurrent()
            tick(2)
            assertEquals(0f, observed.position.floatValue, 0f)
            tick(3)
            val first = observed.position.floatValue
            assertTrue(first > 0f)
            assertEquals(0f, keyed.position.floatValue, 0f)
            tick(4)
            assertEquals(first, keyed.position.floatValue, 0.0001f)
        } finally {
            composition.dispose()
            recomposer.cancel()
            runner.cancelAndJoin()
        }
    }
}
