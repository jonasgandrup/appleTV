package app.lumen.core.designsystem

import androidx.compose.animation.core.FloatSpringSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidedValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

internal val LocalTileFocusClock = staticCompositionLocalOf<TileFocusClock?> { null }

/** Share one frame subscription across the visible rows, scoped to this home screen. */
@Composable
fun provideTileFocusClock(): ProvidedValue<*> {
    val scope = rememberCoroutineScope()
    return LocalTileFocusClock provides remember(scope) { TileFocusClock(scope) }
}

private const val INITIAL_LIFT = 0.14f

/** Each clock owns its spring. The spec has mutable simulation state, so
 * only share it between tiles on this clock's UI thread. */
internal class FocusSpringTiming {
    val spec = FloatSpringSpec(dampingRatio = 0.85f, stiffness = 1350f, visibilityThreshold = 0.025f)
    private val lift = spec.getDurationNanos(INITIAL_LIFT, 1f, 0f)
    private val release = spec.getDurationNanos(1f, 0f, 0f)

    fun duration(from: Float, target: Float, velocity: Float): Long = when {
        velocity == 0f && from == INITIAL_LIFT && target == 1f -> lift
        velocity == 0f && from == 1f && target == 0f -> release
        else -> spec.getDurationNanos(from, target, velocity)
    }
}

/** Only the progress is observed, by layer properties and the caption. */
internal class TileFocus {
    val progress = mutableFloatStateOf(0f)
    var generation = 0
        private set
    private var target = 0f
    private var from = 0f
    private var velocity = 0f
    private var duration = 0L
    private var start = Long.MIN_VALUE
    private var elapsed = 0L
    private var lastFrame = 0L

    fun stillFocused(token: Int) = target == 1f && generation == token

    fun retarget(gained: Boolean, timing: FocusSpringTiming): Boolean {
        val next = if (gained) 1f else 0f
        if (next == target) return false
        // Keep the velocity at the last displayed position on a reversal.
        // Uninterrupted springs never need to evaluate the velocity.
        if (start != Long.MIN_VALUE) {
            velocity = timing.spec.getVelocityFromNanos(elapsed, from, target, velocity)
            start = lastFrame
        }
        target = next
        generation++
        if (gained && progress.floatValue == 0f) progress.floatValue = INITIAL_LIFT
        from = progress.floatValue
        elapsed = 0L
        duration = timing.duration(from, target, velocity)
        return true
    }

    fun advance(time: Long, scale: Float, spring: FloatSpringSpec): Boolean {
        if (start == Long.MIN_VALUE) start = time
        lastFrame = time
        elapsed = if (scale > 0f) ((time - start) / scale).toLong() else duration
        if (elapsed < duration) {
            progress.floatValue = spring.getValueFromNanos(elapsed, from, target, velocity)
            return true
        }
        progress.floatValue = target
        velocity = 0f
        start = Long.MIN_VALUE
        return false
    }
}

/** Main-thread only. The active list holds no views, artwork or tile callbacks. */
internal class TileFocusClock(private val scope: CoroutineScope) {
    private val timing = FocusSpringTiming()
    private val active = ArrayList<TileFocus>(4)
    private var running = false

    fun change(tile: TileFocus, gained: Boolean): Boolean {
        if (!tile.retarget(gained, timing)) return false
        if (tile !in active) active.add(tile)
        if (!running) {
            running = true
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                val durationScale = coroutineContext[MotionDurationScale]
                val advance: (Long) -> Unit = { time ->
                    val scale = durationScale?.scaleFactor ?: 1f
                    for (i in active.lastIndex downTo 0) {
                        if (!active[i].advance(time, scale, timing.spec)) active.removeAt(i)
                    }
                }
                try {
                    while (active.isNotEmpty()) withFrameNanos(advance)
                } finally {
                    active.clear()
                    running = false
                }
            }
        }
        return true
    }
}
