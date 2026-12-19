package app.lumen.core.system

/** Only a stock launcher window can arm a wake redirect. Never wake over an app. */
internal class HomeRedirectPolicy {
    private var asleep = false
    private var pendingStock = false
    private var retryAt = 0L

    fun screenOff() {
        asleep = true
        pendingStock = false
        retryAt = 0L
    }

    fun screenOn(): Boolean {
        asleep = false
        val pending = pendingStock
        pendingStock = false
        return pending
    }

    fun otherWindow() {
        pendingStock = false
    }

    fun stockDelay(now: Long): Long? {
        if (asleep) {
            pendingStock = true
            return null
        }
        return (retryAt - now).coerceAtLeast(0L)
    }

    fun redirected(now: Long, direct: Boolean) {
        // A tap has already intercepted Home. If the stock window still wins
        // the race, recover quickly once, then rate-limit system redirects.
        retryAt = now + if (direct) 120L else 750L
        pendingStock = false
    }
}
