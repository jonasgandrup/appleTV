package app.lumen.core.apps

import org.junit.Assert.assertSame
import org.junit.Test

class SharedArtworkTest {
    @Test fun identicalBannersSharePixelsButAnAccentCollisionDoesNotReplaceArt() {
        val index = SharedArtwork<ByteArray> { a, b -> a.contentEquals(b) }
        val original = byteArrayOf(1, 2, 3)
        val changed = byteArrayOf(1, 2, 4)
        assertSame(original, index.share(42, original))
        assertSame(changed, index.share(42, changed))
        assertSame(original, index.share(42, original.copyOf()))
    }

    @Test fun rescanMayReuseExistingArtButNeverSubstitutesStalePixels() {
        val index = SharedArtwork<ByteArray> { a, b -> a.contentEquals(b) }
        val previous = byteArrayOf(1)
        val updated = byteArrayOf(2)
        index.seed(7, previous)
        assertSame(previous, index.share(7, byteArrayOf(1)))
        assertSame(updated, index.share(7, updated))
    }
}
