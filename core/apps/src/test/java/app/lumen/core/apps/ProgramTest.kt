package app.lumen.core.apps

import android.media.tv.TvContract.WatchNextPrograms
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ProgramTest {
    private fun program(type: Int?, progress: Float? = null, title: String = "Show") =
        Program(title, emptyList(), 10, null, progress, null, null, type, "S1@0")

    @Test fun continueWatchingIncludesNewAndNextEpisodesBeforePlayback() {
        assertTrue(program(WatchNextPrograms.WATCH_NEXT_TYPE_NEXT).isContinuing)
        assertTrue(program(WatchNextPrograms.WATCH_NEXT_TYPE_NEW).isContinuing)
        assertTrue(program(WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE).isContinuing)
        assertFalse(program(WatchNextPrograms.WATCH_NEXT_TYPE_WATCHLIST).isContinuing)
    }

    @Test fun untypedProgramsNeedProgress() {
        assertFalse(program(null).isContinuing)
        assertTrue(program(null, 0.4f).isContinuing)
    }

    @Test fun twelvePlaybackUpdatesNeedNoDownloadsAndKeepNewOrder() = runBlocking {
        val old = List(12) { "app" to program(null, 0.1f, "Show $it") }
        val newer = old.reversed().map { (pkg, item) ->
            pkg to item.copy(progress = 0.2f, place = "S1@20", intentUri = "player://new", detail = "5 min left")
        }
        val row = programRow(newer, old, { index, item -> index to item.progress }) {
            error("Metadata-only update started a download")
        }
        assertEquals((11 downTo 0).map { it to 0.2f }, row)
    }

    @Test fun fetchOnlyChangedArtAndLeaveFailuresInPlace() = runBlocking {
        val old = program(null, 0.1f)
        val changed = listOf("other" to old, "app" to old.copy(title = "Other"),
            "app" to old.copy(episode = "E2"), "app" to old.copy(contentId = "id"))
        val row = programRow(changed + ("app" to old), listOf("app" to old), { _, _ -> 0 }) {
            assertEquals(changed, it)
            listOf(1, null, 2, 3)
        }
        assertEquals(listOf(1, null, 2, 3, 0), row)
    }

    @Test fun sharedPostersAreDecodedOnceEvenWhenTheyFail() = runBlocking {
        val shared = listOf("poster", "backup")
        val missing = listOf("poster", "other")
        val keys = listOf(shared, missing, shared, missing, shared)
        var decoded = 0
        val row = loadDistinctArtwork(keys) { candidates ->
            candidates.map { decoded++; if (it == missing) null else Any() }
        }
        assertEquals(2, decoded)
        assertSame(row[0], row[2])
        assertSame(row[2], row[4])
        assertNotNull(row[0])
        assertNull(row[1])
        assertNull(row[3])
    }

    @Test fun removingOneAppsProgramLeavesTheOtherAlone() {
        assertNotEquals(programKey("app.one", "Show"), programKey("app.two", "Show"))
    }

    @Test fun episodeNumbersAndSpecials() {
        assertEquals("S2, E7", episodeLabel(" 2 ", "7"))
        assertEquals("Special", episodeLabel(null, "Special"))
        assertEquals("S3", episodeLabel("3", " "))
        assertNull(episodeLabel(" ", null))
    }

    @Test fun normalizesPrefixedNumbersAndFallsBackToEpisodeNames() {
        assertEquals("S2, E3", episodeLabel("Season 02", "Ep. 003", "Pilot"))
        assertEquals("S1, Pilot", episodeLabel("S01", null, " Pilot "))
        assertEquals("E0", episodeLabel(null, "000"))
        assertEquals("S02, E03@2400", legacyPlace("02", "03", 2400))
    }

    @Test fun roundsUpPartialMinutesWithoutOverflow() {
        assertEquals("1 min", lengthLabel(1L))
        assertEquals("1 hr", lengthLabel(3_600_000L))
        assertEquals("1 hr 1 min", lengthLabel(3_600_001L))
        assertNull(lengthLabel(0L))
        assertFalse(lengthLabel(Long.MAX_VALUE)!!.startsWith("-"))
    }

    @Test fun hidesTimeRemainingAtAndBeyondTheEnd() {
        assertEquals("1 min left", timeLeft(10_000, 70_000))
        assertNull(timeLeft(0, 70_000))
        assertNull(timeLeft(70_000, 70_000))
        assertNull(timeLeft(80_000, 70_000))
    }
}
