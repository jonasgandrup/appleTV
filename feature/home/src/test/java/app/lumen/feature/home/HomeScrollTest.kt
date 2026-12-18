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
