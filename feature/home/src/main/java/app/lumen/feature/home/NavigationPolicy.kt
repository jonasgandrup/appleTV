package app.lumen.feature.home

/** Pace only native repeats. There is no timer that can move focus after key-up. */
internal class DirectionRepeat {
    private var key = -1
    private var start = 0L
    private var last = 0L

    fun reset() { key = -1 }

    fun accept(code: Int, repeat: Int, time: Long, vertical: Boolean): Boolean {
        if (repeat <= 1 || code != key || time < last) {
            key = code
            start = time
        } else {
            // An entire row moves further than a tile. Leave time to see the landing
            // before advancing again, even at the fastest vertical repeat rate.
            val interval = when {
                time - start < 320L -> if (vertical) 150L else 100L
                time - start < 760L -> if (vertical) 120L else 80L
                else -> if (vertical) 95L else 45L
            }
            if (time - last < interval) return false
        }
        last = time
        return true
    }
}

/** Nearest neighbours first, breaking ties in the direction of travel. Dock ends do not wrap. */
internal fun shelfOrder(size: Int, focus: Int, direction: Int): List<Int> = buildList {
    for (distance in 1 until size) {
        val ahead = focus + distance * direction
        val behind = focus - distance * direction
        if (ahead in 0 until size) add(ahead)
        if (behind in 0 until size) add(behind)
    }
}
