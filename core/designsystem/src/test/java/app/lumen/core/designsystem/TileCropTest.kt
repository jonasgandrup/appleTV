package app.lumen.core.designsystem

import org.junit.Assert.assertEquals
import org.junit.Test

class TileCropTest {
    @Test fun matchingPosterFillsTheTile() {
        assertEquals(TileCrop(0.5f, 0f, 0f), tileCrop(800, 450, 400f, 225f))
    }

    @Test fun widerArtworkLosesTheSameAmountOnBothSides() {
        assertEquals(TileCrop(0.5f, -10f, 0f), tileCrop(560, 312, 260f, 156f))
    }

    @Test fun portraitArtworkIsCenteredWhenEnlarged() {
        assertEquals(TileCrop(2f, 0f, -122f), tileCrop(130, 200, 260f, 156f))
    }
}
