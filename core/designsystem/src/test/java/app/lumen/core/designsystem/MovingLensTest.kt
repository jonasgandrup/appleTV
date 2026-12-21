package app.lumen.core.designsystem

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class MovingLensTest {
    @Test fun stationaryLightingInvalidatesOnlyAtFadeBoundaries() {
        val frost = LiveFrost()
        val observer = SnapshotStateObserver { it() }
        var changes = 0
        val onChange: (LiveFrost) -> Unit = { changes++ }
        observer.start()
        try {
            for (weight in listOf(0f, 0.1f, 0.45f, 0.9f, 1f)) {
                frost.fade = weight
                Snapshot.sendApplyNotifications()
                observer.observeReads(frost, onChange) {
                    assertEquals(weight > 0f && weight < 1f, frost.blending)
                }
            }
            assertEquals(2, changes)
        } finally {
            observer.stop()
        }
    }

    @Test fun slowFramesReduceOnlyTheLargerMovingSamples() {
        assertEquals(IntSize(320, 36), movingLensSize(1840f, 208f, compact = true))
        assertEquals(IntSize(320, 36), movingLensSize(3680f, 416f, compact = true))
        assertEquals(IntSize(300, 48), movingLensSize(900f, 144f, compact = true))
    }

    @Test fun limitsMovingGlassCostAtNative4kWithoutStretching() {
        assertEquals(IntSize(480, 54), movingLensSize(3680f, 416f))
        assertEquals(IntSize(480, 54), movingLensSize(1840f, 208f))
        assertEquals(IntSize(300, 48), movingLensSize(900f, 144f))
        assertEquals(IntSize(1, 1), movingLensSize(0f, 0f))
    }
}
