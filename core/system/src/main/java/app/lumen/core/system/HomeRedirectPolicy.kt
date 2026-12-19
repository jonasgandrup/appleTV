package app.lumen.core.system

/** Restore our own home on wake, or recover from a stock launcher window. */
internal class HomeRedirectPolicy {
    private var asleep = false
    private var pendingHome = false
    private var retryAt = 0L

    fun screenOff(homeVisible: Boolean = false) {
        asleep = true
        pendingHome = homeVisible
        retryAt = 0L
    }

    fun screenOn(): Boolean {
        asleep = false
        val pending = pendingHome
        pendingHome = false
        return pending
    }

    fun otherWindow() {
        pendingHome = false
    }

    fun stockDelay(now: Long): Long? {
        if (asleep) {
            pendingHome = true
            return null
        }
        return (retryAt - now).coerceAtLeast(0L)
    }

    fun redirected(now: Long, direct: Boolean) {
        // A tap has already intercepted Home. If the stock window still wins
        // the race, recover quickly once, then rate-limit system redirects.
        retryAt = now + if (direct) 120L else 750L
        pendingHome = false
    }
}
