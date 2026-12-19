package app.lumen.core.system

/** Pair completed short presses using input timestamps, without postponing the first Home. */
internal class HomeTapPolicy {
    private var previousUp: Long? = null

    fun doubleTap(down: Long, up: Long): Boolean {
        val paired = previousUp?.let { down - it in 0L..350L } == true
        previousUp = if (paired) null else up
        return paired
    }

    fun reset() {
        previousUp = null
    }
}
