package app.lumen.feature.home

import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Yield the first frame to input and drawing. Favor consecutive on-time frames,
 * but don't starve status updates or artwork when the TV is busy.
 * Called from lifecycle-bound coroutines on the main thread.
 */
internal suspend fun awaitHomeFrames(refreshHz: Float, required: Int = 1) {
    val budget = smoothFrameBudgetNs(refreshHz)
    var previous = awaitFrame()
    var smooth = 0
    repeat(MAX_FRAME_GAPS) {
        val frame = awaitFrame()
        smooth = if (frame - previous in 1..budget) smooth + 1 else 0
        if (smooth >= required) return
        previous = frame
    }
}

// Allow clock jitter, but never count a skipped refresh as a smooth frame.
internal fun smoothFrameBudgetNs(refreshHz: Float): Long {
    val hz = refreshHz.takeIf { it in 20f..240f } ?: 60f
    return (1_000_000_000.0 / hz).toLong() + 1_000_000L
}
private const val MAX_FRAME_GAPS = 8

/** Give a 500 ms dock transition room to finish, even if a refresh becomes due mid-scroll.
 * Holding the remote must not postpone updates indefinitely. */
internal suspend fun awaitNavigationIdle(
    timeoutMs: Long = 700L,
    quietInMs: () -> Long = { 0L },
    busy: () -> Boolean,
) {
    if (!busy() && quietInMs() <= 0) return
    withTimeoutOrNull(timeoutMs) {
        while (true) {
            snapshotFlow(busy).first { !it }
            val remaining = quietInMs()
            if (remaining <= 0) break
            delay(remaining)
        }
    }
}

/**
 * Sample only adjacent frames during real motion. A few late frames can
 * lower the cost of the next transition. Require sustained recovery so
 * alternating fast and slow frames don't keep resizing a GPU texture.
 */
internal class MotionPressure {
    private var score = 0
    var compact = false
        private set

    private var last = 0L
    private var budget = smoothFrameBudgetNs(60f)

    fun reset(frameBudget: Long) {
        last = 0L
        budget = frameBudget
        score = 0
        compact = false
    }

    /** Observe existing stage and dock draws. Zero ends a burst without counting
     * the idle interval or starting another frame callback. */
    fun onDraw(frame: Long): Boolean {
        if (last > 0L && frame > last) sample(frame - last, budget)
        last = frame
        return compact
    }

    fun sample(gapNs: Long, budgetNs: Long) {
        if (gapNs !in 1..250_000_000L) return
        score = if (gapNs > budgetNs) minOf(12, score + 3) else maxOf(0, score - 1)
        if (score == 12) compact = true
        if (score == 0) compact = false
    }
}
