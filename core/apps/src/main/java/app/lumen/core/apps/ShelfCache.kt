package app.lumen.core.apps

import android.os.SystemClock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicInteger

/** An empty shelf is a valid result. An incomplete one gets another chance sooner. */
internal class ShelfRead(val art: ShelfArt?, val complete: Boolean)

/** Focus and read-ahead share a read of the same app while different apps can load independently. */
internal class ShelfCache(
    private val capacity: Int = 6,
    private val now: () -> Long = SystemClock::elapsedRealtime,
) {
    private class Entry(val read: ShelfRead, val version: Int, val staleAt: Long)

    private class Row {
        val lock = Mutex()
        val version = AtomicInteger()

        @Volatile
        var entry: Entry? = null
    }

    // Only the access-ordered map needs this monitor. Provider reads and decoding never hold it.
    private val rows = LinkedHashMap<ShelfKey, Row>(capacity, 0.75f, true)

    private fun entry(key: ShelfKey) = synchronized(rows) { rows[key]?.entry }

    fun peek(key: ShelfKey): ShelfArt? = entry(key)?.read?.art

    fun isIncomplete(key: ShelfKey) = entry(key)?.read?.complete == false

    suspend fun read(
        key: ShelfKey,
        force: Boolean,
        trustsChanges: Boolean,
        load: suspend (previous: ShelfArt?) -> ShelfRead?,
    ): ShelfArt? {
        val row = synchronized(rows) {
            rows.getOrPut(key) { Row() }.also {
                if (rows.size > capacity) rows.remove(rows.keys.first())
            }
        }
        return row.lock.withLock {
            // Invalidation never waits for I/O. A change during load leaves the result one version behind.
            val version = row.version.get()
            val entry = row.entry
            if (!force && entry != null && entry.version == version && now() < entry.staleAt) {
                return@withLock entry.read.art
            }
            val result = load(entry?.read?.art) ?: return@withLock null
            val staleAt = when {
                !result.complete -> now() + RETRY_MS
                trustsChanges -> Long.MAX_VALUE
                else -> now() + CACHE_MS
            }
            row.entry = Entry(result, version, staleAt)
            result.art
        }
    }

    fun expire(app: String) = synchronized(rows) {
        rows.forEach { (key, row) -> if (key.packageName == app) row.version.incrementAndGet() }
    }

    fun expireAll(includeUpNextOnly: Boolean = true) = synchronized(rows) {
        rows.forEach { (key, row) -> if (includeUpNextOnly || !key.upNextOnly) row.version.incrementAndGet() }
    }

    /** In-flight reads finish on their detached rows, so they can't refill a released cache. */
    fun clear() = synchronized(rows) { rows.clear() }

    private companion object {
        const val CACHE_MS = 15 * 60_000L
        const val RETRY_MS = 30_000L
    }
}
