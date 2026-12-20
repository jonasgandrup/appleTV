package app.lumen.feature.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationPolicyTest {
    @Test fun fixedDockRequiresRoomForEveryTileGapAndBothInsets() {
        assertTrue(dockFits(6, 1920, 260, 40, 80))
        assertFalse(dockFits(6, 1919, 260, 40, 80))
        assertTrue(dockFits(1, 420, 260, 40, 80))
        assertFalse(dockFits(7, 1920, 260, 40, 80))
        assertFalse(dockFits(0, 1920, 260, 40, 80))
    }

    @Test fun tapsAndReversalsAreImmediate() {
        val repeat = DirectionRepeat()
        assertTrue(repeat.accept(20, 0, 0, vertical = true))
        assertTrue(repeat.accept(20, 0, 30, vertical = true))
        assertTrue(repeat.accept(20, 1, 430, vertical = true))
        assertFalse(repeat.accept(20, 2, 480, vertical = true))
        assertTrue(repeat.accept(19, 3, 481, vertical = true))
        repeat.reset()
        assertTrue(repeat.accept(19, 4, 482, vertical = true))
    }

    @Test fun heldDirectionsAccelerateButVerticalMovesStaySlower() {
        fun accepted(vertical: Boolean): List<Int> {
            val repeat = DirectionRepeat()
            val code = if (vertical) 20 else 22
            return (0..1000 step 50).filterIndexed { i, ms ->
                repeat.accept(code, i + 1, ms.toLong(), vertical)
            }
        }
        assertEquals(listOf(0, 150, 250, 400, 500, 600, 700, 800, 900, 1000), accepted(true))
        assertEquals(listOf(0, 100, 200, 300, 350, 450, 500, 600, 650, 750, 800, 850, 900, 950, 1000), accepted(false))
    }

    @Test fun staleRepeatsDoNotReplayAfterAStallOrSuppressFreshTaps() {
        val repeat = DirectionRepeat()
        assertTrue(repeat.accept(20, 1, 0, true))
        assertFalse(repeat.accept(20, 2, 200, true, now = 400))
        assertTrue(repeat.accept(20, 3, 400, true, now = 405))
        assertFalse(repeat.accept(20, 4, 420, true, now = 425))
        assertTrue(repeat.accept(20, 0, 425, true, now = 800))
        repeat.reset()
        assertTrue(repeat.accept(20, 5, 430, true))
    }

    @Test fun prefetchPrioritizesTravelAndNeverWraps() {
        assertEquals(listOf(3, 1, 4, 0), shelfOrder(5, 2, 1))
        assertEquals(listOf(1, 3, 0, 4), shelfOrder(5, 2, -1))
        assertEquals(listOf(1, 2, 3), shelfOrder(4, 0, -1))
        assertEquals(emptyList<Int>(), shelfOrder(1, 0, 1))
    }
}
