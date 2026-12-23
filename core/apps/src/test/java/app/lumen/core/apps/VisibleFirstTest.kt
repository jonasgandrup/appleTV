package app.lumen.core.apps

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VisibleFirstTest {
    private val events = mutableListOf<String>()

    private fun row(count: Int, wanted: Boolean = true, failing: Set<Int> = emptySet()) = runBlocking {
        visibleFirst((1..count).toList(), 5, show = { first: List<Int> -> events.add("show $first"); wanted }) { some ->
            events.add("load $some")
            some.map { it.takeIf { it !in failing } }
        }
    }

    @Test fun whatFitsIsShownBeforeTheRestIsLoadedAndNothingIsLoadedTwice() {
        assertEquals((1..8).toList(), row(8))
        assertEquals(listOf("load [1, 2, 3, 4, 5]", "show [1, 2, 3, 4, 5]", "load [6, 7, 8]"), events)
    }

    @Test fun aRowThatFitsIsLoadedAtOnce() {
        assertEquals((1..5).toList(), row(5))
        assertEquals(listOf("load [1, 2, 3, 4, 5]"), events)
        events.clear()
        assertTrue(row(0)!!.isEmpty())
    }

    @Test fun missingPostersKeepTheirPlaceForTheRetry() {
        assertEquals(listOf(1, null, 3, 4, 5, 6, null), row(7, failing = setOf(2, 7)))
        assertEquals("show [1, 3, 4, 5]", events[1])
    }

    @Test fun aRowChangedMeanwhileStopsLoading() {
        assertNull(row(8, wanted = false))
        assertEquals(2, events.size)
    }
}
