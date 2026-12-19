package app.lumen.feature.home

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeScrollTest {
    @Test fun restoredScrollClampsWhenRowsDisappear() {
        val scroll = HomeScroll(500f)
        scroll.resize(120)
        assertEquals(120f, scroll.value, 0f)
        scroll.resize(-10)
        assertEquals(0f, scroll.value, 0f)
        assertEquals(0f, scroll.state.dispatchRawDelta(10f), 0f)
    }

    @Test fun consumesOnlyTheAvailableDistanceAtEachEdge() {
        val scroll = HomeScroll(20f)
        scroll.resize(100)
        assertEquals(80f, scroll.state.dispatchRawDelta(90f), 0f)
        assertEquals(-100f, scroll.state.dispatchRawDelta(-180f), 0f)
        assertEquals(0f, scroll.value, 0f)
    }

    @Test fun subpixelMovesDoNotSignalAScrollBoundary() {
        val scroll = HomeScroll(1234f)
        scroll.resize(2000)
        assertEquals(0.01f, scroll.state.dispatchRawDelta(0.01f), 0f)
        assertEquals(-0.01f, scroll.state.dispatchRawDelta(-0.01f), 0f)
    }
}

class GridWindowTest {
    @Test fun smallCatalogAndUnmeasuredGridKeepAllRows() {
        val scroll = HomeScroll()
        assertEquals(0..8, scroll.gridRows(9, 0, 0))
        scroll.resize(-1, 1080)
        assertEquals(0..2, scroll.gridRows(3, 250, 96))
    }

    @Test fun everyRowInViewAndItsNeighborsStayDrawnDuringSubpixelScrolls() {
        for (height in listOf(720, 1080, 2160)) {
            val scroll = HomeScroll()
            val stride = height / 4
            val top = height / 2
            val count = 100
            val bottomPadding = height / 10
            val limit = count * stride + top + bottomPadding - height
            scroll.resize(limit, height)
            for (offset in 0..limit step 37) {
                scroll.state.dispatchRawDelta(offset + 0.125f - scroll.value)
                val range = scroll.gridRows(count, stride, bottomPadding)
                check(range.count() <= 8)
                for (i in 0 until count) {
                    val y = top + stride * i - scroll.value
                    if (y < height + stride && y + stride > -stride) check(i in range)
                }
            }
            scroll.state.dispatchRawDelta(limit.toFloat())
            assertEquals(99, scroll.gridRows(count, stride, bottomPadding).last)
        }
    }
}
