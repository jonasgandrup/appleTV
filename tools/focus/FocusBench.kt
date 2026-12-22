package app.lumen.core.designsystem

import kotlinx.coroutines.cancel
import org.junit.Test

/**
 * Host JVM only. Simulate 12 moves, not 12 complete animations. Both versions
 * get identical display ticks, including the same idle ticks after settling.
 * Includes scheduling and state updates. Excludes view rendering and input dispatch.
 */
class FocusBench {
    // The Android compile classpath omits JDK management APIs. Query only
    // between batches on the Gradle test JVM, outside the timed interval.
    private val bean = Class.forName("java.lang.management.ManagementFactory")
        .getMethod("getThreadMXBean").invoke(null)
    private val readBytes = Class.forName("com.sun.management.ThreadMXBean")
        .getMethod("getCurrentThreadAllocatedBytes")
    private fun allocated() = readBytes.invoke(bean) as Long

    private class Row(val shared: Boolean) {
        val frames = TestFrames()
        val clock = TileFocusClock(frames.scope)
        val tiles = List(6) { TileFocus() }
        val original = List(6) { OriginalFocus(frames.scope) }
        private val route = intArrayOf(1, 2, 1, 0, 1, 2, 1, 0, 1, 2, 1, 0)
        var checksum = 0f

        init {
            change(0, true)
            repeat(20) { frames.tick() }
        }

        private fun change(index: Int, gained: Boolean) {
            if (shared) clock.change(tiles[index], gained) else original[index].change(gained)
        }

        fun burst(gap: Int): Int {
            var callbacks = 0
            var previous = 0
            for (next in route) {
                change(previous, false)
                change(next, true)
                repeat(gap) {
                    frames.tick()
                    callbacks += frames.subscriptions
                    checksum += if (shared) tiles[next].progress.floatValue else original[next].value
                }
                previous = next
            }
            repeat(15) {
                frames.tick()
                callbacks += frames.subscriptions
            }
            check(!frames.clock.hasAwaiters)
            return callbacks
        }
    }

    @Test fun focus() {
        check(allocated() >= 0L)
        for (gap in listOf(16, 5, 3)) {
            val rows = listOf(Row(false), Row(true))
            val batch = 40
            try {
                repeat(32) { trial ->
                    for (i in 0..1) {
                        val row = rows[(i + trial) % 2]
                        var callbacks = 0
                        val before = allocated()
                        val start = System.nanoTime()
                        repeat(batch) { callbacks += row.burst(gap) }
                        val ns = (System.nanoTime() - start) / batch
                        val bytes = (allocated() - before) / batch
                        if (trial >= 12) {
                            println("FOCUS,$gap,$trial,${row.shared},$ns,$bytes,${callbacks / batch}")
                        }
                    }
                    check(rows.first().checksum == rows.last().checksum) { "Different positions after $trial" }
                }
            } finally {
                rows.forEach { it.frames.scope.cancel() }
            }
        }
    }
}
