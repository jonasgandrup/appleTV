package app.lumen.core.designsystem

import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class MovingLensTest {
    @Test fun endpointCacheIsBoundedToOneExtraHdDock() {
        assertEquals(true, cacheDockEndpoint(1840f, 208f))
        assertEquals(false, cacheDockEndpoint(3680f, 416f))
        assertEquals(false, cacheDockEndpoint(0f, 0f))
    }

    @Test fun limitsMovingGlassCostAtNative4kWithoutStretching() {
        assertEquals(IntSize(480, 54), movingLensSize(3680f, 416f))
        assertEquals(IntSize(480, 54), movingLensSize(1840f, 208f))
        assertEquals(IntSize(300, 48), movingLensSize(900f, 144f))
        assertEquals(IntSize(1, 1), movingLensSize(0f, 0f))
    }
}
