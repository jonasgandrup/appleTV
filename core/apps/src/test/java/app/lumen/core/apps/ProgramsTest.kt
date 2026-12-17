package app.lumen.core.apps

import android.media.tv.TvContract.WatchNextPrograms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgramsTest {

    @Test
    fun whatCountsAsContinuing() {
        assertTrue(program(type = WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE).isContinuing)
        assertTrue(program(type = WatchNextPrograms.WATCH_NEXT_TYPE_NEXT).isContinuing)
        assertTrue(program(type = WatchNextPrograms.WATCH_NEXT_TYPE_NEW).isContinuing)
        // Saved for later isn't something the user is in the middle of.
        assertFalse(program(type = WatchNextPrograms.WATCH_NEXT_TYPE_WATCHLIST).isContinuing)
        // An app that doesn't say why counts only once it's been started.
        assertTrue(program(type = null, progress = 0.3f).isContinuing)
        assertFalse(program(type = null, progress = null).isContinuing)
    }

    @Test
    fun continueWatchingIsMostRecentFirstAcrossApps() {
        val picked = pickContinuing(
            listOf(
                NETFLIX to program("Wednesday", rank = 100),
                PLEX to program("Alien", rank = 300),
                NETFLIX to program("Saved for later", rank = 400, type = WatchNextPrograms.WATCH_NEXT_TYPE_WATCHLIST),
                PLEX to program("Severance", rank = 200),
            ),
            limit = 10,
        )
        assertEquals(listOf("Alien", "Severance", "Wednesday"), picked.map { it.second.title })
    }

    @Test
    fun aShowListedTwiceByOneAppShowsOnceAsItsMostRecent() {
        val picked = pickContinuing(
            listOf(
                NETFLIX to program("Wednesday", rank = 100, detail = "S1, E3 · 20 min left"),
                NETFLIX to program("Wednesday", rank = 150, detail = "Next Episode · S1, E4", type = WatchNextPrograms.WATCH_NEXT_TYPE_NEXT),
                // Another app's show of the same name is another tile.
                PLEX to program("Wednesday", rank = 50),
            ),
            limit = 10,
        )
        assertEquals(listOf(NETFLIX to "Next Episode · S1, E4", PLEX to null), picked.map { (app, program) -> app to program.detail })
    }

    @Test
    fun continueWatchingHoldsAtMostTheLimit() {
        val found = (1..20).map { NETFLIX to program("Show $it", rank = it.toLong()) }
        assertEquals((20 downTo 13).map { "Show $it" }, pickContinuing(found, limit = 8).map { it.second.title })
    }

    @Test
    fun aRemovedProgramStaysHiddenUntilTheUserMovesOnInIt() {
        val removed = mapOf(programKey(NETFLIX, "Wednesday") to placeOf("S1, E3", 600_000))
        assertTrue(removed.hides(NETFLIX, "Wednesday", placeOf("S1, E3", 600_000)))
        // Watched on, or a new episode is out.
        assertFalse(removed.hides(NETFLIX, "Wednesday", placeOf("S1, E3", 900_000)))
        assertFalse(removed.hides(NETFLIX, "Wednesday", placeOf("S1, E4", 0)))
        // The same title in another app wasn't removed.
        assertFalse(removed.hides(PLEX, "Wednesday", placeOf("S1, E3", 600_000)))
    }

    @Test
    fun anEpisodeUnderwaySaysHowMuchIsLeft() {
        val caption = caption(WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE, position = 10 * MIN, duration = 45 * MIN, episode = "S3, E4")
        assertEquals(Caption("S3, E4 · 35 min left", badge = null), caption)
    }

    @Test
    fun aNewEpisodeNotYetStartedSaysSoAndIsCalledOut() {
        val caption = caption(WatchNextPrograms.WATCH_NEXT_TYPE_NEW, position = 0, duration = 45 * MIN, episode = "S2, E1")
        assertEquals(Caption("New Episode · S2, E1", badge = "New Episode"), caption)
    }

    @Test
    fun theNextEpisodeSaysSoWithoutBeingCalledOut() {
        val caption = caption(WatchNextPrograms.WATCH_NEXT_TYPE_NEXT, position = 0, duration = 45 * MIN, episode = "S3, E5")
        assertEquals(Caption("Next Episode · S3, E5", badge = null), caption)
    }

    @Test
    fun theNextEpisodeOnceStartedIsLikeAnyOther() {
        val caption = caption(WatchNextPrograms.WATCH_NEXT_TYPE_NEXT, position = 5 * MIN, duration = 45 * MIN, episode = "S3, E5")
        assertEquals(Caption("S3, E5 · 40 min left", badge = null), caption)
    }

    @Test
    fun aFilmNotYetStartedSaysHowLongItIs() {
        assertEquals(Caption("2 hr", badge = null), caption(type = null, position = 0, duration = 120 * MIN, episode = null))
    }

    @Test
    fun withNothingToSayThereIsNoCaption() {
        assertEquals(Caption(null, null), caption(type = null, position = 0, duration = 0, episode = null))
    }

    @Test
    fun episodesAreLabelledAsAppleTvDoes() {
        assertEquals("S3, E4", episodeLabel("3", "4"))
        assertEquals("S3", episodeLabel("3", null))
        assertEquals("E12", episodeLabel(" ", "12"))
        // Display numbers can be words.
        assertEquals("Special, E1", episodeLabel(" Special ", "1"))
        assertNull(episodeLabel(null, ""))
    }

    @Test
    fun lengthsAreRoundedUpToTheMinute() {
        assertEquals("1 min", lengthLabel(30_000))
        assertEquals("23 min", lengthLabel(23 * MIN))
        assertEquals("2 hr", lengthLabel(120 * MIN))
        assertEquals("1 hr 5 min", lengthLabel(65 * MIN))
        assertNull(lengthLabel(0))
    }

    @Test
    fun onlyAProgramUnderwayHasTimeLeft() {
        assertNull(timeLeft(position = 0, duration = 45 * MIN))
        assertNull(timeLeft(position = 45 * MIN, duration = 45 * MIN))
        assertEquals("1 min left", timeLeft(position = 44 * MIN + 1, duration = 45 * MIN))
    }

    private fun program(
        title: String = "Show",
        rank: Long = 0,
        type: Int? = WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE,
        progress: Float? = 0.5f,
        detail: String? = null,
    ) = Program(title, emptyList(), rank, intentUri = null, progress, detail, badge = null, type, place = "")

    private companion object {
        const val NETFLIX = "com.netflix.ninja"
        const val PLEX = "com.plexapp.android"
        const val MIN = 60_000L
    }
}
