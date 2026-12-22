package app.lumen.core.apps

import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.Channels
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TileStoreTest {
    private val tiles = listOf(
        StoredTile("com.example.a", "com.example.a.Main", "Ærø & 日本 📺", -0x123456, "Video", true, "/data/app/~~x==/a|1|2", 0),
        StoredTile("com.example.b", "com.example.b.Main", "", 7, "Other", false, "/system/b|0|0", 1),
        StoredTile("com.example.c", "com.example.c.Main", "Same card as a", -0x123456, "Video", true, "/data/app/~~y==/c", 0),
    )

    private fun channel(bytes: ByteArray) = Channels.newChannel(ByteArrayInputStream(bytes))

    @Test fun indexRoundTripsAndLeavesTheChannelAtTheFirstPixel() {
        val input = channel(TileIndex("build|en-US", tiles).encode() + byteArrayOf(1, 2, 3))
        val read = TileIndex.read(input)
        assertEquals("build|en-US", read.key)
        assertEquals(tiles, read.tiles)
        assertEquals(2, read.images)
        val pixels = ByteBuffer.allocate(3)
        input.readFully(pixels)
        assertArrayEquals(byteArrayOf(1, 2, 3), pixels.array())
    }

    @Test fun anEmptyIndexHasNoImages() {
        assertEquals(0, TileIndex.read(channel(TileIndex("k", emptyList()).encode())).images)
    }

    @Test fun everyDamagedByteAndEveryTruncationIsRejected() {
        val whole = TileIndex("build|en-US", tiles).encode()
        for (i in whole.indices) {
            val damaged = whole.copyOf().also { it[i] = (it[i] + 1).toByte() }
            assertThrows("byte $i", IOException::class.java) { TileIndex.read(channel(damaged)) }
            assertThrows("length $i", IOException::class.java) { TileIndex.read(channel(whole.copyOf(i))) }
        }
    }
}
