package app.lumen.feature.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StageGridTest {
    @Test fun trianglesCoverThePanelAfterResize() {
        val grid = StageGrid()
        for ((width, height) in listOf(1920f to 1080f, 3840f to 2160f, 1279f to 719f)) {
            grid.resize(width, height)
            val points = grid.positions
            var twiceArea = 0.0
            for (i in grid.indices.indices step 3) {
                val a = 2 * grid.indices[i]
                val b = 2 * grid.indices[i + 1]
                val c = 2 * grid.indices[i + 2]
                val cross = (points[b] - points[a]) * (points[c + 1] - points[a + 1]) -
                    (points[b + 1] - points[a + 1]) * (points[c] - points[a])
                assertTrue(cross > 0f)
                twiceArea += cross
            }
            assertEquals(width.toDouble() * height, twiceArea / 2, 1.0)
            assertEquals(width, points[points.lastIndex - 1], 0f)
            assertEquals(height, points.last(), 0f)
        }
    }
}
