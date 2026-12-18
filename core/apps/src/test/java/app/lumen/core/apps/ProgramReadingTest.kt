package app.lumen.core.apps

import android.database.MatrixCursor
import android.media.tv.TvContract.PreviewPrograms
import android.media.tv.TvContract.WatchNextPrograms
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class ProgramReadingTest {
    private val cursor = MatrixCursor(
        arrayOf(PreviewPrograms.COLUMN_TITLE, PreviewPrograms.COLUMN_WEIGHT, PreviewPrograms.COLUMN_POSTER_ART_URI),
    )

    private fun add(title: String?, rank: Long?, art: String? = "content://art/poster") {
        cursor.addRow(arrayOf<Any?>(title, rank, art))
    }

    @Test
    fun combinedQueryPreservesPerAppLimitsRemovalsAndTieOrder() {
        val watch = MatrixCursor(
            arrayOf(
                WatchNextPrograms.COLUMN_PACKAGE_NAME, WatchNextPrograms.COLUMN_TITLE,
                WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS,
                WatchNextPrograms.COLUMN_POSTER_ART_URI, WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE,
            ),
        )
        fun add(app: String, title: String, rank: Int, type: Int = WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE) {
            watch.addRow(arrayOf<Any>(app, title, rank, "content://art/$title", type))
        }
        add("b", "Shared", 6)
        add("b", "Older", 2)
        add("a", "Shared", 12)
        add("a", "Hidden", 10, WatchNextPrograms.WATCH_NEXT_TYPE_WATCHLIST)
        add("a", "First", 6)
        add("a", "Second", 6)
        add("unlisted", "Private", 40)
        val seen = mutableSetOf<String>()
        val rows = watch.use {
            it.continuingByApp(listOf("a", "b"), perApp = 1) { app, title, _ ->
                seen += app
                app == "a" && title == "Shared"
            }
        }
        assertEquals(setOf("a", "b"), seen)
        assertEquals(listOf("a" to "First", "b" to "Shared"), pickContinuing(rows, 12).map { it.first to it.second.title })
    }

    @Test
    fun watchlistsCannotDisplaceEpisodesWhenOnlyContinuing() {
        val watch = MatrixCursor(
            arrayOf(
                WatchNextPrograms.COLUMN_TITLE, WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS,
                WatchNextPrograms.COLUMN_POSTER_ART_URI, WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE,
            ),
        )
        watch.addRow(arrayOf<Any>("Watchlist", 99, "content://art/a", WatchNextPrograms.WATCH_NEXT_TYPE_WATCHLIST))
        watch.addRow(arrayOf<Any>("Episode", 2, "content://art/b", WatchNextPrograms.WATCH_NEXT_TYPE_NEXT))
        val row = watch.use { it.bestPrograms(ProgramTable.WatchNext, 1, continuingOnly = true) { _, _ -> false } }
        assertEquals(listOf("Episode"), row.map { it.title })
    }

    @Test
    fun `ties keep provider order even when a later row displaces a tile`() {
        add("First", 2)
        add("Second", 2)
        add("Third", 2)
        add("Highest", 3)
        add("Fourth", 2)

        val row = cursor.use { it.bestPrograms(ProgramTable.Preview, 3) { _, _ -> false } }
        assertEquals(listOf("Highest", "First", "Second"), row.map { it.title })
    }

    @Test
    fun `hidden or unusable programs never take a slot`() {
        add("Hidden", 9)
        add(null, 8)
        add(" ", 7)
        add("No art", 6, null)
        add("Unranked", null)
        add("Watch", 2)
        add("Last", -1)

        val row = cursor.use { it.bestPrograms(ProgramTable.Preview, 2) { title, _ -> title == "Hidden" } }
        assertEquals(listOf("Watch", "Unranked"), row.map { it.title })
    }

    @Test
    fun `lower ranked rows only need their rank read after the row fills`() {
        repeat(1_000) { add("Program $it", 1000L - it) }
        var inspected = 0
        val row = cursor.use {
            it.bestPrograms(ProgramTable.Preview, 10) { _, _ ->
                inspected++
                false
            }
        }
        assertEquals(10, row.size)
        assertEquals(10, inspected)
    }
}
