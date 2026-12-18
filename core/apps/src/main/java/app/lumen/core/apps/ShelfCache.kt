package app.lumen.core.apps

import android.os.SystemClock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** An empty shelf is a valid result. An incomplete one gets another chance sooner. */
internal class ShelfRead(val art: ShelfArt?, val complete: Boolean)

/** Focus and read-ahead share a read of the same app while different apps can load independently. */
internal class ShelfCache(private val now: () -> Long = SystemClock::elapsedRealtime) {
    private class Entry(val read: ShelfRead, val version: Int, val staleAt: Long)

    private class Row {
        val lock = Mutex()
        val version = AtomicInteger()

        @Volatile
        var entry: Entry? = null
    }

    private val rows = ConcurrentHashMap<String, Row>()

    fun peek(app: String): ShelfArt? = rows[app]?.entry?.read?.art

    fun isIncomplete(app: String) = rows[app]?.entry?.read?.complete == false

    suspend fun read(
        app: String,
        force: Boolean,
        trustsChanges: Boolean,
        load: suspend (previous: ShelfArt?) -> ShelfRead?,
    ): ShelfArt? {
        val row = rows.computeIfAbsent(app) { Row() }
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

    fun expire(app: String) {
        rows[app]?.version?.incrementAndGet()
    }

    fun expireAll() {
        rows.values.forEach { it.version.incrementAndGet() }
    }

    /** In-flight reads finish on their detached rows, so they can't refill a released cache. */
    fun clear() = rows.clear()

    private companion object {
        const val CACHE_MS = 15 * 60_000L
        const val RETRY_MS = 30_000L
    }
}
