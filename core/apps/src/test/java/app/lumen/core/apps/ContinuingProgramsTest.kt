package app.lumen.core.apps

import android.media.tv.TvContract.WatchNextPrograms
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Test

class ContinuingProgramsTest {
    private fun item(rank: Long, type: Int = WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE) =
        Program("Show", emptyList(), rank, null, null, null, null, type, "S1@0")

    @Test fun oneReadEvenForLargeOrEmptyCatalogs() {
        var queries = 0
        var fallbacks = 0
        val apps = List(100) { "app$it" }
        for (packages in listOf(apps, emptyList())) {
            val items = continuingPrograms(packages, 8, { queries++; emptyList() }, { fallbacks++; emptyList() })
            assertEquals(0, items.size)
        }
        assertEquals(1, queries)
        assertEquals(0, fallbacks)
    }

    @Test fun bulkAndPerAppQueriesAgreeOnTiesWatchlistAndLimits() {
        val rows = listOf(
            "b" to item(2), "a" to item(1), "hidden" to item(10), "a" to item(2),
            "a" to item(3, WatchNextPrograms.WATCH_NEXT_TYPE_WATCHLIST), "b" to item(7),
        )
        val apps = listOf("a", "b")
        val bulk = continuingPrograms(apps, 2, { rows }, { error("unexpected fallback") })
        val fallback = continuingPrograms(apps, 2, { throw SecurityException() }) { pkg ->
            rows.filter { it.first == pkg }.map { it.second }.sortedByDescending { it.rank }.take(2)
        }
        assertEquals(listOf(rows[5], rows[3], rows[0]), bulk)
        assertEquals(bulk, fallback)
    }

    @Test(expected = CancellationException::class)
    fun cancellationNeverStartsMoreQueries() {
        continuingPrograms(listOf("a"), 8, { throw CancellationException() }, { emptyList() })
    }
}
