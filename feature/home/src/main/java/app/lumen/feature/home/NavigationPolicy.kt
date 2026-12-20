package app.lumen.feature.home

/** Pace only native repeats. There is no timer that can move focus after key-up. */
internal class DirectionRepeat {
    private var key = -1
    private var start = 0L
    private var last = 0L
    private var due = 0L

    fun reset() { key = -1 }

    fun accept(code: Int, repeat: Int, time: Long, vertical: Boolean, now: Long = time): Boolean {
        // A busy renderer can deliver several old repeats together. Do not
        // replay a queued scroll after release. Never discard an actual tap.
        if (repeat > 0 && now - time > 160L) return false
        if (repeat <= 1 || code != key || time < last) {
            key = code
            start = time
            due = time
        }
        if (time < due) return false
        val interval = when {
            time - start < 300L -> if (vertical) 125L else 85L
            time - start < 700L -> if (vertical) 100L else 65L
            else -> if (vertical) 85L else 45L
        }
        // Carry a fraction of overshoot so 50 ms remotes can approximate a
        // 65 ms interval without rounding every step up to 100 ms. Never
        // accumulate debt over a stall or synthesize input after key-up.
        val credit = (time - due).coerceAtMost(interval / 3)
        due = time + interval - credit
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
