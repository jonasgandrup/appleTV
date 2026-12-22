package app.lumen.core.designsystem

import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test

/** Sample both implementations in lockstep for the first four moves of each benchmark. */
class FocusTrace {
    @Test fun trace() {
        for (gap in listOf(16, 5, 3)) {
            val before = TestFrames()
            val after = TestFrames()
            val previous = List(3) { OriginalFocus(before.scope) }
            val tiles = List(3) { TileFocus() }
            val clock = TileFocusClock(after.scope)
            fun change(index: Int, gained: Boolean) {
                previous[index].change(gained)
                clock.change(tiles[index], gained)
            }
            fun sample() {
                before.tick()
                after.tick()
                for (i in tiles.indices) assertEquals(previous[i].value, tiles[i].progress.floatValue, 0.00001f)
                println("TRACE,$gap,${before.subscriptions},${after.subscriptions}," +
                    previous.joinToString(",") { it.value.toString() } + "," +
                    tiles.joinToString(",") { it.progress.floatValue.toString() })
            }
            try {
                change(0, true)
                repeat(20) { before.tick(); after.tick() }
                var current = 0
                for (next in listOf(1, 2, 1, 0)) {
                    change(current, false)
                    change(next, true)
                    repeat(gap) { sample() }
                    current = next
                }
                repeat(12) { sample() }
                assertFalse(before.clock.hasAwaiters)
                assertFalse(after.clock.hasAwaiters)
            } finally {
                before.scope.cancel()
                after.scope.cancel()
            }
        }
    }
}
