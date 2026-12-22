package app.lumen.feature.home

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FloatTweenSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import kotlin.coroutines.coroutineContext

/**
 * A one-way tween with no velocity consumer. Sample Compose's scalar spec
 * on its frame clock and write the visible properties directly. Cancellation
 * leaves the last displayed fraction available to the next transition.
 */
internal suspend fun transitionFraction(
    durationMs: Int,
    easing: Easing = FastOutSlowInEasing,
    apply: (Float) -> Unit,
) {
    val spec = FloatTweenSpec(duration = durationMs, easing = easing)
    val end = durationMs * 1_000_000L
    val scale = coroutineContext[MotionDurationScale]
    var start = Long.MIN_VALUE
    val advance: (Long) -> Boolean = { now ->
        if (start == Long.MIN_VALUE) start = now
        val factor = scale?.scaleFactor ?: 1f
        val elapsed = if (factor > 0f) ((now - start) / factor).toLong() else end
        apply(if (elapsed >= end) 1f else spec.getValueFromNanos(elapsed, 0f, 1f, 0f))
        elapsed < end
    }
    while (withFrameNanos(advance)) {
        // Only request another tick while the transition is active.
    }
}
