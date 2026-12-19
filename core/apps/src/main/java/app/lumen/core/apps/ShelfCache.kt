package app.lumen.core.apps

/**
 * Keep a stale shelf visible during refresh. A provider notification invalidates all
 * rows in constant time, including reads already in flight on another thread.
 * Eviction drops references only. The UI can still be drawing any of these images.
 */
internal class ShelfCache<T : Any>(private val budget: Long, private val sizeOf: (T) -> Long) {
    private class Row<T>(val value: T, val generation: Long, val bytes: Long)
    private val rows = LinkedHashMap<String, Row<T>>(8, 0.75f, true)
    private var bytes = 0L
    private var generation = 0L

    @Synchronized fun stamp() = generation
    @Synchronized operator fun get(key: String) = rows[key]?.value
    @Synchronized fun fresh(key: String) = rows[key]?.takeIf { it.generation == generation }?.value

    fun put(key: String, value: T, stamp: Long) {
        val size = sizeOf(value)
        synchronized(this) {
            if (stamp != generation) return
            bytes -= rows.remove(key)?.bytes ?: 0L
            if (size > budget) return
            rows[key] = Row(value, generation, size)
            bytes += size
            val oldest = rows.values.iterator()
            while (bytes > budget) {
                bytes -= oldest.next().bytes
                oldest.remove()
            }
        }
    }

    @Synchronized fun expireAll() {
        generation++
    }

    @Synchronized fun clear() {
        generation++
        rows.clear()
        bytes = 0L
    }
}

/** A partial preview never substitutes for the full interactive row. */
internal fun <T> shelfPrograms(programs: List<T>, previewOnly: Boolean): List<T> =
    if (previewOnly) programs.take(3) else programs
