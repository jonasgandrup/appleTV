package app.lumen.feature.home

import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Yield the first frame to input and drawing. Favor consecutive on-time frames,
 * but don't starve status updates or artwork when the TV is busy.
 * Called from lifecycle-bound coroutines on the main thread.
 */
internal suspend fun awaitHomeFrames(required: Int = 1) {
    var previous = awaitFrame()
    var smooth = 0
    repeat(MAX_FRAME_GAPS) {
        val frame = awaitFrame()
        smooth = if (frame - previous <= FRAME_BUDGET_NS) smooth + 1 else 0
        if (smooth >= required) return
        previous = frame
    }
}

private const val FRAME_BUDGET_NS = 21_000_000L // tolerates both 50 and 60 Hz
private const val MAX_FRAME_GAPS = 8

/** Give a 500 ms dock transition room to finish, even if a refresh becomes due mid-scroll.
 * Holding the remote must not postpone updates indefinitely. */
internal suspend fun awaitNavigationIdle(timeoutMs: Long = 700L, busy: () -> Boolean) {
    if (!busy()) return
    withTimeoutOrNull(timeoutMs) { snapshotFlow(busy).first { !it } }
}
