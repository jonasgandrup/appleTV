package app.lumen.feature.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShelfPreviewsTest {
    private val cache = ShelfPreviews<String>()

    @Test fun revisitingDoesNotReorderPlacedRowsButProtectsMostRecent() {
        cache.show("a", "A", 2)
        cache.show("b", "B", 2)
        val rows = cache.show("c", "C", 2)
        assertEquals(rows, cache.show("a", "A", 2))
        assertEquals(listOf("A", "C", "D"), cache.show("d", "D", 2))
    }

    @Test fun leavingAfterScrollingDropsTheOldRowAndItsFocus() {
        cache.show("a", "A", 1)
        cache.visited = "a"
        assertEquals(listOf("updated"), cache.show("a", "updated", 1))
        assertEquals("a", cache.visited)
        assertEquals(listOf("B"), cache.show("b", "B", 1))
        assertNull(cache.visited)
        assertEquals(listOf("B", "A"), cache.show("a", "A", 1))
    }

    @Test fun crossingAnEmptyShelfRetainsOnlyUnvisitedNeighborsWithinBudget() {
        cache.show("a", "A", 1)
        cache.show("b", "B", 1)
        assertEquals(listOf("B"), cache.show(null, null, 1))
        cache.show("b", "B", 1)
        cache.visited = "b"
        assertEquals(emptyList<String>(), cache.show(null, null, 1))
    }
}
