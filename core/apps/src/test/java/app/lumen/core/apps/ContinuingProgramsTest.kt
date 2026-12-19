package app.lumen.core.apps

import android.media.tv.TvContract.WatchNextPrograms
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Test

class ContinuingProgramsTest {
    private fun item(rank: Long, type: Int = WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE) =
        Program("Show", emptyList(), rank, null, null, null, null, type, "S1@0")

    @Test fun duplicateEpisodesKeepLatestPositionAndRecoverTheSameContentLink() {
        val old = item(1).copy(contentId = "id", episode = "S2, E1", intentUri = "player://ep1")
        val fresh = old.copy(rank = 5, place = "S2, E1@500", intentUri = null)
        val next = old.copy(rank = 4, episode = "S2, E2", intentUri = "player://ep2")
        val rows = listOf("a" to old, "a" to next, "a" to fresh, "b" to old)
        assertEquals(listOf("a" to fresh.copy(intentUri = old.intentUri), "a" to next, "b" to old),
            uniquePrograms(rows, emptyMap()))
        assertEquals(listOf("a" to next, "b" to old),
            uniquePrograms(rows, mapOf(programKey("a", "Show") to fresh.place)))
    }

    @Test fun normalizeWhitespaceButKeepAmbiguousTitlesAndDifferentContent() {
        val show = item(1).copy(title = "The Show", episode = "E1")
        val copy = show.copy(title = " THE  SHOW ", rank = 2)
        val rows = listOf(show, copy, show.copy(contentId = "1"), show.copy(contentId = "2"), item(3), item(4))
        assertEquals(listOf(rows[5], rows[4], copy, rows[2], rows[3]),
            uniquePrograms(rows.map { "a" to it }, emptyMap()).map { it.second })
    }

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
        val fallback = continuingPrograms(apps, 2, { throw SecurityException() }, readPackage = { pkg ->
            rows.filter { it.first == pkg }.map { it.second }.sortedByDescending { it.rank }.take(2)
        })
        assertEquals(listOf(rows[5], rows[3], rows[0]), bulk)
        assertEquals(bulk, fallback)
    }

    @Test fun failedQueriesKeepOnlyTheAffectedAppsLastPrograms() {
        val result = continuingPrograms(
            listOf("missing", "empty", "fresh"), 8,
            readAll = { null },
            readPackage = { name ->
                when (name) {
                    "missing" -> error("no cursor")
                    "empty" -> emptyList()
                    else -> listOf(item(10))
                }
            },
            onFailure = { name ->
                assertEquals("missing", name)
                listOf(item(5))
            },
        )
        assertEquals(listOf("fresh" to item(10), "missing" to item(5)), result)
    }

    @Test(expected = CancellationException::class)
    fun cancellationNeverStartsMoreQueries() {
        continuingPrograms(listOf("a"), 8, { throw CancellationException() }, { emptyList() })
    }
}
