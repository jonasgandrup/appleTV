package app.lumen.feature.home

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProgramRowsTest {
    private val source = FakeProgramSource()
    private val stageApp = MutableStateFlow<String?>(null)
    private val readAhead = MutableStateFlow<List<String>>(emptyList())
    private val watchNextApps = MutableStateFlow<List<String>>(emptyList())
    private val only = MutableStateFlow(false)
    private val onScreen = MutableStateFlow(true)

    private fun TestScope.rows() =
        ProgramRows(source, backgroundScope, stageApp, readAhead, watchNextApps, onScreen, only).also { runCurrent() }

    @Test
    fun upNextOnlyDropsCachedSuggestionsAndIgnoresPreviewUpdates() = runTest {
        stageApp.value = "a"
        source.know("a", "Recommended")
        val rows = rows()
        assertEquals("Recommended", rows.shelfArt.value?.heading)
        only.value = true
        runCurrent()
        assertNull(rows.shelfArt.value)
        pass(STAGE_ROW_SETTLE_MS + RESUME_SETTLE_MS)
        assertEquals(true, rows.shelfArt.value?.key?.upNextOnly)
        source.programChanges.value++
        pass(CHANGE_SETTLE_MS)
        assertEquals(listOf("a"), source.reads)
        source.watchNextChanges.value++
        pass(CHANGE_SETTLE_MS)
        assertEquals(listOf("a", "a"), source.reads)
    }

    @Test
    fun smallCachesOnlyWarmTheClosestNeighbors() = runTest {
        source.shelfLimit = 3
        stageApp.value = "c"
        readAhead.value = listOf("a", "b", "c", "d", "e", "f")
        rows()
        pass(READ_AHEAD_DELAY_MS)
        assertEquals(listOf("c", "d", "b"), source.reads)
        stageApp.value = "f"
        pass(READ_AHEAD_DELAY_MS)
        assertEquals(listOf("c", "d", "b", "f", "e"), source.reads)
    }

    @Test
    fun theStageShowsWhatIsKnownAtOnceAndReadsOnceFocusRests() = runTest {
        source.know("a", "known", fresh = false)
        val rows = rows()

        stageApp.value = "a"
        runCurrent()
        assertEquals("known", rows.shelfArt.value?.heading)
        assertEquals(emptyList<String>(), source.reads)

        pass(STAGE_ROW_SETTLE_MS)
        assertEquals(listOf("a"), source.reads)
        assertEquals("read 1", rows.shelfArt.value?.heading)
    }

    @Test
    fun aRowThatStillStandsIsNotReadAgain() = runTest {
        source.know("a", "known")
        val rows = rows()
        stageApp.value = "a"
        pass(A_LONG_WHILE)
        assertEquals(emptyList<String>(), source.reads)
        assertEquals("known", rows.shelfArt.value?.heading)
    }

    @Test
    fun glidingAlongTheTopRowReadsOnlyWhereFocusRests() = runTest {
        rows()
        for (app in listOf("a", "b", "c")) {
            stageApp.value = app
            pass(STAGE_ROW_SETTLE_MS / 2)
        }
        pass(STAGE_ROW_SETTLE_MS)
        assertEquals(listOf("c"), source.reads)
    }

    @Test
    fun leavingTheStageShowsNothingAndReadsNothingMore() = runTest {
        val rows = rows()
        stageApp.value = "a"
        pass(STAGE_ROW_SETTLE_MS)
        stageApp.value = null
        runCurrent()
        assertNull(rows.shelfArt.value)

        source.programChanges.value++
        pass(A_LONG_WHILE)
        assertEquals(listOf("a"), source.reads)
    }

    @Test
    fun nothingIsReadWhileAway() = runTest {
        onScreen.value = false
        rows()
        stageApp.value = "a"
        watchNextApps.value = listOf("a")
        readAhead.value = listOf("b")
        source.programChanges.value++
        source.watchNextChanges.value++
        pass(A_LONG_WHILE)
        assertEquals(emptyList<String>(), source.reads)
        assertEquals(0, source.continueWatchingReads)

        onScreen.value = true
        pass(A_LONG_WHILE)
        assertEquals(listOf("a", "b"), source.reads)
        assertEquals(1, source.continueWatchingReads)
    }

    @Test
    fun anAppPublishingAgainRereadsTheStageRow() = runTest {
        val rows = rows()
        stageApp.value = "a"
        pass(STAGE_ROW_SETTLE_MS + RESUME_SETTLE_MS)
        assertEquals(listOf("a"), source.reads)

        source.programChanges.value++
        pass(CHANGE_SETTLE_MS)
        assertEquals(listOf("a", "a"), source.reads)
        assertEquals("read 2", rows.shelfArt.value?.heading)
    }

    @Test
    fun aChangeWhileTheRowIsBeingReadIsReadAgain() = runTest {
        source.duringRead = { if (source.reads.size == 1) source.programChanges.value++ }
        rows()
        stageApp.value = "a"
        pass(STAGE_ROW_SETTLE_MS + RESUME_SETTLE_MS)
        assertEquals(listOf("a", "a"), source.reads)
        pass(A_LONG_WHILE)
        assertEquals(listOf("a", "a"), source.reads)
    }

    @Test
    fun untilTheProviderIsTrustedComingBackRereadsWhatMayBeOutOfDate() = runTest {
        source.trustsChanges = false
        rows()
        stageApp.value = "a"
        pass(A_LONG_WHILE)
        assertEquals(listOf("a"), source.reads)

        onScreen.value = false
        runCurrent()
        onScreen.value = true
        pass(RESUME_SETTLE_MS)
        assertEquals(listOf("a", "a"), source.reads)
        assertEquals(1, source.expiredAll)
    }

    @Test
    fun anIncompleteRowIsTriedThreeMoreTimes() = runTest {
        source.incomplete += "a"
        rows()
        stageApp.value = "a"
        pass(STAGE_ROW_SETTLE_MS)
        assertEquals(1, source.reads.size)
        repeat(STAGE_ROW_RETRIES) { pass(STAGE_ROW_RETRY_MS) }
        assertEquals(1 + STAGE_ROW_RETRIES, source.reads.size)
        pass(A_LONG_WHILE)
        assertEquals(1 + STAGE_ROW_RETRIES, source.reads.size)
    }

    @Test
    fun aProviderUpdateDoesNotWaitBehindArtworkRetries() = runTest {
        source.incomplete += "a"
        rows()
        stageApp.value = "a"
        pass(STAGE_ROW_SETTLE_MS)
        source.incomplete.clear()
        source.programChanges.value++
        pass(RESUME_SETTLE_MS)
        assertEquals(listOf("a", "a"), source.reads)
        pass(A_LONG_WHILE)
        assertEquals(2, source.reads.size)
    }

    @Test
    fun aRowThatComesInWholeIsNotTriedAgain() = runTest {
        source.incomplete += "a"
        rows()
        stageApp.value = "a"
        pass(STAGE_ROW_SETTLE_MS)
        source.incomplete.clear()
        pass(A_LONG_WHILE)
        assertEquals(2, source.reads.size)
    }

    @Test
    fun continueWatchingIsReadAtFirstAndWhenWatchNextChanges() = runTest {
        rows()
        watchNextApps.value = listOf("a", "b")
        pass(RESUME_SETTLE_MS)
        assertEquals(1, source.continueWatchingReads)

        // A change to an app's own row alone leaves Continue Watching as it is.
        source.programChanges.value++
        pass(A_LONG_WHILE)
        assertEquals(1, source.continueWatchingReads)

        source.watchNextChanges.value++
        pass(CHANGE_SETTLE_MS)
        assertEquals(2, source.continueWatchingReads)
    }

    @Test
    fun withoutTvAppsContinueWatchingIsNotRead() = runTest {
        rows()
        source.watchNextChanges.value++
        pass(A_LONG_WHILE)
        assertEquals(0, source.continueWatchingReads)
    }

    @Test
    fun readingAheadReadsOnlyRowsNotYetRead() = runTest {
        source.know("a", "known")
        rows()
        readAhead.value = listOf("a", "b", "c")
        pass(READ_AHEAD_DELAY_MS - 1)
        assertEquals(emptyList<String>(), source.reads)
        pass(1)
        assertEquals(listOf("b", "c"), source.reads)
    }

    private companion object {
        const val A_LONG_WHILE = 120_000L
    }
}
