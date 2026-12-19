package app.lumen.core.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShelfCacheTest {
    private val rows = ShelfCache<Long>(10) { it }

    @Test fun previewCoversVisibleArtWithoutTruncatingTheInteractiveRow() {
        val programs = (1..10).toList()
        assertEquals(listOf(1, 2, 3), shelfPrograms(programs, previewOnly = true))
        assertEquals(programs, shelfPrograms(programs, previewOnly = false))
        assertEquals(listOf(1), shelfPrograms(listOf(1), previewOnly = true))
        assertEquals(emptyList<Int>(), shelfPrograms(emptyList<Int>(), previewOnly = true))
    }

    @Test fun recentAccessProtectsAnOlderRowAndReplacementReturnsItsBudget() {
        rows.put("a", 5, rows.stamp())
        rows.put("b", 5, rows.stamp())
        assertEquals(5L, rows.fresh("a"))
        rows.put("c", 2, rows.stamp())
        assertNull(rows["b"])
        rows.put("c", 5, rows.stamp())
        assertEquals(5L, rows["a"])
        rows.put("d", 11, rows.stamp())
        assertNull(rows["d"])
        assertEquals(5L, rows["c"])
    }

    @Test fun invalidatedRowsStayVisibleButAnOlderReadCannotMakeThemFresh() {
        val start = rows.stamp()
        rows.put("a", 4, start)
        rows.expireAll()
        rows.put("a", 5, start)
        assertEquals(4L, rows["a"])
        assertNull(rows.fresh("a"))
        rows.put("a", 6, rows.stamp())
        assertEquals(6L, rows.fresh("a"))
    }

    @Test fun lateDownloadCannotRefillCacheAfterLeavingHome() {
        val start = rows.stamp()
        rows.put("a", 6, start)
        rows.clear()
        rows.put("a", 6, start)
        assertNull(rows["a"])
        rows.put("b", 10, rows.stamp())
        assertEquals(10L, rows.fresh("b"))
    }
}
