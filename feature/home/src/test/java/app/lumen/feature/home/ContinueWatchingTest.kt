package app.lumen.feature.home

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class ContinueWatchingTest {
    private val source = FakeProgramSource()
    private val apps = MutableStateFlow(listOf("a", "b"))
    private val first = program("a", "First")
    private val second = program("b", "Second")

    private fun TestScope.show(): ProgramRows {
        source.watching = listOf(first, second)
        val rows = ProgramRows(source, backgroundScope, flowOf(null), flowOf(emptyList()), apps, flowOf(true), flowOf(false))
        pass(RESUME_SETTLE_MS)
        assertEquals(source.watching, rows.continueWatching.value)
        return rows
    }

    @Test
    fun `hiding an app removes its tiles immediately even for the last app`() = runTest {
        val rows = show()
        apps.value = listOf("b")
        runCurrent()
        assertEquals(listOf(second), rows.continueWatching.value)
        apps.value = emptyList()
        pass(RESUME_SETTLE_MS)
        assertTrue(rows.continueWatching.value.isEmpty())
        assertEquals(1, source.continueWatchingReads)
    }

    @Test
    fun `an older read cannot undo a removal`() = runTest {
        val rows = show()
        source.duringContinueWatchingRead = {
            source.duringContinueWatchingRead = {}
            rows.remove(first)
        }
        source.watchNextChanges.value++
        pass(CHANGE_SETTLE_MS)
        assertEquals(listOf(second), rows.continueWatching.value)
        pass(CHANGE_SETTLE_MS)
        assertEquals(listOf(second), rows.continueWatching.value)
        assertEquals(3, source.continueWatchingReads)
    }
}
