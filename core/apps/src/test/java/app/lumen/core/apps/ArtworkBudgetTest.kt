package app.lumen.core.apps

import org.junit.Assert.*
import org.junit.Test

class ArtworkBudgetTest {
    @Test fun smallHeapsAndLowRamDevicesUseTheCompactBudget() {
        assertEquals(ArtworkBudget.Compact, ArtworkBudget.forDevice(true, 256))
        assertEquals(ArtworkBudget.Compact, ArtworkBudget.forDevice(false, 128))
        assertEquals(ArtworkBudget.Normal, ArtworkBudget.forDevice(false, 192))
    }

    @Test fun bothBudgetsFitAFullShelfAndTheirSpeculativePreviews() {
        val poster = (782L * 440 + 192L * 108) * 4
        for (budget in ArtworkBudget.entries) {
            val rows = 1 + budget.neighbors
            assertTrue(budget.bytes >= (10 + 3 * budget.neighbors) * poster + rows * 1024L)
            assertTrue(budget.decodeSlots in 1..budget.loadSlots)
        }
    }
}
