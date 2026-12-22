package app.lumen.feature.home

internal enum class ShelfVisibility { Hidden, Arriving, Departing }

/** Evict the least recently shown preview without reordering retained Compose children. */
internal class ShelfPreviews<T : Any> {
    private val rows = linkedMapOf<String, T>()
    private val recent = linkedSetOf<String>()
    var visited: String? = null

    fun show(key: String?, value: T?, neighbors: Int): List<T> {
        require(neighbors >= 0 && (key == null) == (value == null))
        // A visited strip can have a saved scroll position. Drop it on departure.
        visited?.takeIf { it != key }?.let {
            rows.remove(it)
            recent.remove(it)
            visited = null
        }
        if (key != null && value != null) {
            rows[key] = value
            recent.remove(key)
            recent.add(key)
        }
        val limit = if (key == null) neighbors else neighbors + 1
        while (recent.size > limit) {
            val oldest = recent.first()
            rows.remove(oldest)
            recent.remove(oldest)
        }
        return rows.values.toList()
    }
}
