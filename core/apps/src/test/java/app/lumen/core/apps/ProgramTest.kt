package app.lumen.core.apps

import android.media.tv.TvContract.WatchNextPrograms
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

    @Test fun artworkIdentityTracksProgressAndTitle() {
        assertNotEquals(program(null, 0.1f).key, program(null, 0.2f).key)
        assertNotEquals(program(null).key, program(null, title = "Other").key)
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
