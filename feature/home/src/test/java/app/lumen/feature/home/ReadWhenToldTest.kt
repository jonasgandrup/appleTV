package app.lumen.feature.home

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReadWhenToldTest {
    private val onScreen = MutableStateFlow(false)
    private val changes = MutableStateFlow(0)
    private var trusted = true
    private var readStands = true
    private var reads = 0

    private fun TestScope.start(readAt: Int = NOTHING_READ) {
        backgroundScope.launch {
            readWhenTold(onScreen, changes, { trusted }, RECHECK_MS, readAt) {
                reads++
                readStands
            }
        }
        runCurrent()
    }

    private fun TestScope.show() {
        onScreen.value = true
        runCurrent()
    }

    private fun TestScope.hide() {
        onScreen.value = false
        runCurrent()
    }

    @Test
    fun firstShowReadsOnceSettled() = runTest {
        start()
        show()
        pass(RESUME_SETTLE_MS - 1)
        assertEquals(0, reads)
        pass(1)
        assertEquals(1, reads)
        pass(A_LONG_WHILE)
        assertEquals(1, reads)
    }

    @Test
    fun leavingBeforeSettlingReadsNothing() = runTest {
        start()
        show()
        pass(RESUME_SETTLE_MS / 2)
        hide()
        pass(A_LONG_WHILE)
        assertEquals(0, reads)
    }

    @Test
    fun flickeringOnAndOffReadsOnceAfterTheLastShow() = runTest {
        start()
        repeat(3) {
            show()
            pass(RESUME_SETTLE_MS / 2)
            hide()
        }
        show()
        pass(RESUME_SETTLE_MS)
        assertEquals(1, reads)
    }

    @Test
    fun nothingIsReadWhileAway() = runTest {
        start()
        changes.value = 1
        changes.value = 2
        pass(A_LONG_WHILE)
        assertEquals(0, reads)
    }

    @Test
    fun aBurstOfChangesIsReadOnceAfterTheLast() = runTest {
        start()
        show()
        pass(RESUME_SETTLE_MS)
        assertEquals(1, reads)

        changes.value = 1
        pass(CHANGE_SETTLE_MS / 2)
        changes.value = 2
        pass(CHANGE_SETTLE_MS / 2)
        changes.value = 3
        pass(CHANGE_SETTLE_MS - 1)
        assertEquals(1, reads)
        pass(1)
        assertEquals(2, reads)
        pass(A_LONG_WHILE)
        assertEquals(2, reads)
    }

    @Test
    fun comingBackWithNothingNewReadsNothing() = runTest {
        start()
        show()
        pass(RESUME_SETTLE_MS)
        hide()
        pass(A_LONG_WHILE)
        show()
        pass(A_LONG_WHILE)
        assertEquals(1, reads)
    }

    @Test
    fun changesWhileAwayAreReadOnComingBack() = runTest {
        start()
        show()
        pass(RESUME_SETTLE_MS)
        hide()
        changes.value = 1
        changes.value = 2
        pass(A_LONG_WHILE)
        assertEquals(1, reads)

        show()
        pass(UPDATED_RETURN_MS - 1)
        assertEquals(1, reads)
        pass(1)
        assertEquals(2, reads)
        pass(A_LONG_WHILE)
        assertEquals(2, reads)
    }

    @Test
    fun untilTrustedEveryReturnReadsAndLooksOnceMore() = runTest {
        trusted = false
        start()
        show()
        pass(RESUME_SETTLE_MS)
        assertEquals(1, reads)
        pass(RECHECK_MS)
        assertEquals(2, reads)

        hide()
        show()
        pass(RESUME_SETTLE_MS)
        assertEquals(3, reads)
        pass(RECHECK_MS)
        assertEquals(4, reads)
        pass(A_LONG_WHILE)
        assertEquals(4, reads)
    }

    @Test
    fun aReadThatCannotStandIsDoneAgainOnComingBack() = runTest {
        readStands = false
        start()
        show()
        pass(RESUME_SETTLE_MS)
        assertEquals(1, reads)

        readStands = true
        hide()
        show()
        pass(RESUME_SETTLE_MS)
        assertEquals(2, reads)

        hide()
        show()
        pass(A_LONG_WHILE)
        assertEquals(2, reads)
    }

    @Test
    fun whatTheCallerAlreadyReadIsNotReadAgain() = runTest {
        changes.value = 5
        start(readAt = 5)
        show()
        pass(A_LONG_WHILE)
        assertEquals(0, reads)

        changes.value = 6
        pass(CHANGE_SETTLE_MS)
        assertEquals(1, reads)
    }

    @Test
    fun whatTheCallerReadIsReadAgainIfThingsMovedSince() = runTest {
        changes.value = 5
        start(readAt = 4)
        show()
        pass(RESUME_SETTLE_MS)
        assertEquals(1, reads)
    }

    private companion object {
        const val RECHECK_MS = 20_000L
        const val A_LONG_WHILE = 120_000L
    }
}

/** Lets [ms] of virtual time go by, running whatever falls due, including at the very end. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun TestScope.pass(ms: Long) {
    advanceTimeBy(ms)
    runCurrent()
}
