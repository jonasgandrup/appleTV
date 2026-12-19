package app.lumen.feature.home

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProgramRefreshTest {
    private class Home : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply {
            currentState = Lifecycle.State.RESUMED
        }
    }

    @Test fun realChangesInterruptPosterBackoffAndCoalesce() = runTest {
        val home = Home()
        val updates = MutableStateFlow(1)
        val reads = mutableListOf<Int>()
        backgroundScope.launch {
            readWhenTold(home.lifecycle, updates, { true }, 20_000, readAt = 1, incomplete = true) {
                reads.add(updates.value)
                true
            }
        }
        advanceTimeBy(2_000)
        assertEquals(emptyList<Int>(), reads)
        updates.value = 2
        advanceTimeBy(500)
        updates.value = 3
        advanceTimeBy(30_000)
        assertEquals(listOf(3), reads)
    }

    @Test fun transientFailureGetsOneRetryEvenWithoutAnotherNotification() = runTest {
        val home = Home()
        var attempts = 0
        backgroundScope.launch {
            readWhenTold(home.lifecycle, MutableStateFlow(1), { true }, 20_000) {
                attempts++
                false
            }
        }
        advanceTimeBy(120_000)
        assertEquals(2, attempts)
        home.lifecycle.currentState = Lifecycle.State.STARTED
        runCurrent()
        home.lifecycle.currentState = Lifecycle.State.RESUMED
        advanceTimeBy(2_000)
        assertEquals(3, attempts)
    }

    @Test fun leavingHomeCancelsRetryAndDefersProviderWorkUntilReturn() = runTest {
        val home = Home()
        val changes = MutableStateFlow(0)
        val reads = mutableListOf<Int>()
        backgroundScope.launch {
            readWhenTold(home.lifecycle, changes, { true }, 20_000) {
                reads.add(changes.value)
                changes.value > 0
            }
        }
        advanceTimeBy(2_000)
        home.lifecycle.currentState = Lifecycle.State.STARTED
        runCurrent()
        changes.value = 1
        advanceTimeBy(60_000)
        assertEquals(listOf(0), reads)
        home.lifecycle.currentState = Lifecycle.State.RESUMED
        advanceTimeBy(30_000)
        assertEquals(listOf(0, 1), reads)
    }
}
