package app.lumen.core.apps

import android.graphics.Bitmap
import android.util.AtomicFile
import android.util.Log
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.ReadableByteChannel
import java.nio.channels.WritableByteChannel
import java.util.IdentityHashMap
import java.util.zip.CRC32

/** One app as it was last drawn. [stamp] changes whenever its package or launcher entry does. */
internal data class StoredTile(
    val packageName: String,
    val activityName: String,
    val label: String,
    val accentColor: Int,
    val category: String,
    val isTvApp: Boolean,
    val stamp: String,
    /** Position among the stored images. Apps with identical cards share one. */
    val image: Int,
)

/**
 * Everything about the stored tiles but their pixels. [key] names what every tile depends on, such as
 * the language and the system build, so a change to any of it discards the lot.
 */
internal class TileIndex(val key: String, val tiles: List<StoredTile>) {
    val images get() = (tiles.maxOfOrNull { it.image } ?: -1) + 1

    fun encode(): ByteArray {
        val body = ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { out ->
                out.writeUTF(key)
                out.writeInt(tiles.size)
                for (tile in tiles) {
                    out.writeUTF(tile.packageName)
                    out.writeUTF(tile.activityName)
                    out.writeUTF(tile.label)
                    out.writeInt(tile.accentColor)
                    out.writeUTF(tile.category)
                    out.writeBoolean(tile.isTvApp)
                    out.writeUTF(tile.stamp)
                    out.writeInt(tile.image)
                }
            }
        }.toByteArray()
        return ByteBuffer.allocate(HEADER_BYTES + body.size)
            .putInt(MAGIC).putInt(body.size).putLong(checksum(body)).put(body).array()
    }

    companion object {
        private const val MAGIC = 0x41545231 // "ATR1"
        private const val HEADER_BYTES = 16
        // A few hundred apps fit in a fraction of this. Never allocate from a damaged length.
        private const val MAX_BODY_BYTES = 1024 * 1024

        /** Reads up to the first pixel. Throws [IOException] for anything not written whole by [encode]. */
        fun read(input: ReadableByteChannel): TileIndex {
            val header = ByteBuffer.allocate(HEADER_BYTES)
            input.readFully(header)
            if (header.getInt() != MAGIC) throw IOException("Not a tile store")
            val size = header.getInt()
            val sum = header.getLong()
            if (size !in 1..MAX_BODY_BYTES) throw IOException("Damaged tile store")
            val body = ByteBuffer.allocate(size)
            input.readFully(body)
            if (checksum(body.array()) != sum) throw IOException("Damaged tile store")
            val data = DataInputStream(ByteArrayInputStream(body.array()))
            val key = data.readUTF()
            val tiles = List(data.readInt()) {
                StoredTile(
                    packageName = data.readUTF(),
                    activityName = data.readUTF(),
                    label = data.readUTF(),
                    accentColor = data.readInt(),
                    category = data.readUTF(),
                    isTvApp = data.readBoolean(),
                    stamp = data.readUTF(),
                    image = data.readInt(),
                )
            }
            return TileIndex(key, tiles)
        }

        private fun checksum(bytes: ByteArray) = CRC32().apply { update(bytes) }.value
    }
}

internal fun ReadableByteChannel.readFully(buffer: ByteBuffer) {
    while (buffer.hasRemaining()) if (read(buffer) < 0) throw EOFException()
    buffer.flip()
}

/**
 * The finished tiles from the last scan. Drawing them again means opening every installed app's
 * package for its icon, banner and name, which is most of what a cold start used to wait for. This is
 * one file of raw pixels, read straight into bitmaps. It lives in the cache directory: Android may
 * delete it at any time, and the next start then scans as if for the first time. Blocking.
 */
internal class TileStore(file: File) {
    private val file = AtomicFile(file)

    class Restored(val app: AppInfo, val stamp: String)

    /** The stored tiles in the order they were saved, or null when there are none that match [key]. */
    fun read(key: String, width: Int, height: Int): List<Restored>? = try {
        file.openRead().use { stream ->
            val input = stream.channel
            val index = TileIndex.read(input)
            val bytes = width * height * BYTES_PER_PIXEL
            when {
                index.key != key || index.tiles.isEmpty() -> null
                // Checked before any bitmap is made, so a short file costs nothing.
                input.size() - input.position() != index.images.toLong() * bytes -> throw EOFException()
                else -> {
                    val pixels = ByteBuffer.allocateDirect(bytes)
                    val images = List(index.images) {
                        pixels.clear()
                        input.readFully(pixels)
                        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(pixels) }
                    }
                    index.tiles.map { tile ->
                        Restored(
                            AppInfo(
                                packageName = tile.packageName,
                                activityName = tile.activityName,
                                label = tile.label,
                                art = images[tile.image],
                                accentColor = tile.accentColor,
                                category = AppCategory.valueOf(tile.category),
                                isTvApp = tile.isTvApp,
                            ),
                            tile.stamp,
                        )
                    }
                }
            }
        }
    } catch (_: FileNotFoundException) {
        null
    } catch (e: IOException) {
        discard(e)
    } catch (e: RuntimeException) {
        // A category or an image number that this version doesn't have.
        discard(e)
    }

    private fun discard(cause: Exception): List<Restored>? {
        Log.w(TAG, "Discarding stored tiles", cause)
        file.delete()
        return null
    }

    /** Replaces what's stored in one step, so a power cut leaves either the old tiles or the new ones. */
    fun write(key: String, apps: List<AppInfo>, stamps: Map<String, String>) {
        val positions = IdentityHashMap<Bitmap, Int>()
        val images = mutableListOf<Bitmap>()
        val tiles = apps.map { app ->
            StoredTile(
                app.packageName, app.activityName, app.label, app.accentColor, app.category.name, app.isTvApp,
                stamps.getValue(app.packageName),
                positions.getOrPut(app.art) { images.size.also { images.add(app.art) } },
            )
        }
        try {
            val stream = file.startWrite()
            try {
                val out = stream.channel
                out.writeFully(ByteBuffer.wrap(TileIndex(key, tiles).encode()))
                val pixels = ByteBuffer.allocateDirect(images.maxOfOrNull { it.byteCount } ?: 0)
                for (image in images) {
                    pixels.clear()
                    image.copyPixelsToBuffer(pixels)
                    pixels.flip()
                    out.writeFully(pixels)
                }
                file.finishWrite(stream)
            } catch (e: Exception) {
                file.failWrite(stream)
                throw e
            }
        } catch (e: IOException) {
            // Home works the same with a full disk. The next start only takes longer.
            Log.w(TAG, "Cannot store tiles", e)
        }
    }

    private fun WritableByteChannel.writeFully(buffer: ByteBuffer) {
        while (buffer.hasRemaining()) write(buffer)
    }

    private companion object {
        const val TAG = "TileStore"
        const val BYTES_PER_PIXEL = 4
    }
}
