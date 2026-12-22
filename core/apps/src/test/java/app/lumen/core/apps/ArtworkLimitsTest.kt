package app.lumen.core.apps

import java.io.ByteArrayInputStream
import org.junit.Assert.*
import org.junit.Test

class ArtworkLimitsTest {
    @Test fun exactLimitWorksEvenOnShortReads() {
        val bytes = ByteArray(16385) { it.toByte() }
        val stream = object : ByteArrayInputStream(bytes) {
            override fun available() = Int.MAX_VALUE
            override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(len, 7))
        }
        assertArrayEquals(bytes, stream.readArtwork(bytes.size))
    }

    @Test fun rejectsEmptyAndStopsAtFirstExcessByte() {
        assertNull(byteArrayOf().inputStream().readArtwork())
        val stream = ByteArray(100).inputStream()
        assertNull(stream.readArtwork(32))
        assertEquals(67, stream.available())
    }

    @Test fun joinsChunksAndChecksOneByteBeyondTheCap() {
        for (size in listOf(8191, 8192, 8193, 24576, 57344, 122881, MAX_ART_BYTES)) {
            val bytes = ByteArray(size) { (it * 31 + it / 257).toByte() }
            assertArrayEquals(bytes, bytes.inputStream().readArtwork())
            assertArrayEquals(bytes, bytes.inputStream().readArtwork(size))
            assertNull(bytes.inputStream().readArtwork(size - 1))
        }
    }

    @Test fun rejectsStalledReads() {
        val stalled = object : ByteArrayInputStream(byteArrayOf(1)) {
            override fun read(b: ByteArray, off: Int, len: Int) = 0
        }
        assertNull(stalled.readArtwork())
    }

    @Test fun samplingPreservesOrdinaryArtAndBoundsExtremeDimensions() {
        assertEquals(1, artworkSample(1280, 720, 782, 440))
        assertEquals(4, artworkSample(3840, 2160, 782, 440))
        assertEquals(8, artworkSample(3840, 2160, 448, 252))
        for ((w, h) in listOf(16000 to 900, 6000 to 6000, Int.MAX_VALUE to Int.MAX_VALUE)) {
            val sample = artworkSample(w, h, 782, 440)
            val columns = (w - 1L) / sample + 1
            val rows = (h - 1L) / sample + 1
            assertTrue(columns <= 4096 && columns * rows <= 2_500_000)
        }
    }
}
