package app.lumen.feature.home

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

// A quick start with a gentle landing. For short reversals keep part of the
// easing time, without replaying a full screen transition over a few pixels.
// Crossing the dock boundary is a single move in either direction. Avoid
// running its tail over a second Down that is already scrolling the grid.
// Keep longer, distance-based easing for the multi-row Continue return.
// About twelve refreshes on a 60 Hz display, leaving a frame for
// settling before the next tap. The focus spring runs independently.
private const val DOCK_MOVE_MS = 205
private const val GRID_SCROLL_MS = 420
private val BrowseEasing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)
internal fun browseDuration(distance: Float, fullDuration: Int = GRID_SCROLL_MS): Int =
    (fullDuration * sqrt(abs(distance).coerceAtMost(1f))).roundToInt()

/** One frame clock updates the rows, shelf and backdrop together. */
internal class BrowseMotion(below: Boolean) {
    val position = mutableFloatStateOf(if (below) 1f else 0f)
    val stage = mutableFloatStateOf(if (below) 0f else 1f)
    var running by mutableStateOf(false)
        private set

    suspend fun move(below: Boolean) {
        val target = if (below) 1f else 0f
        val from = position.floatValue
        val alpha = stage.floatValue
        val distance = abs(target - from)
        if (distance == 0f && alpha == 1f - target) return
        val duration = browseDuration(distance, DOCK_MOVE_MS).coerceAtLeast(90)
        val fadePortion = if (below) 0.34f else 0.65f
        running = true
        try {
            animate(0f, 1f, animationSpec = tween(duration, easing = LinearEasing)) { progress, _ ->
                val t = BrowseEasing.transform(progress)
                position.floatValue = from + (target - from) * t
                val fade = FastOutSlowInEasing.transform((progress / fadePortion).coerceAtMost(1f))
                stage.floatValue = alpha + (1f - target - alpha) * fade
            }
        } finally {
            running = false
        }
    }
}

/** React to focus as soon as the snapshot is applied. Register both animations
 * before the next frame and cancel both together on a direction reversal. */
internal suspend fun followBrowse(
    below: () -> Boolean,
    motion: BrowseMotion,
    returnToDock: suspend () -> Unit,
) {
    snapshotFlow(below).collectLatest { target ->
        coroutineScope {
            launch(start = CoroutineStart.UNDISPATCHED) { motion.move(target) }
            if (!target) launch(start = CoroutineStart.UNDISPATCHED) { returnToDock() }
        }
    }
}

/** Keep the scroll viewport fixed. Avoid re-placing every tile as focus scrolls the column. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.homeScroll(ui: HomeScreenState, hasContinue: Boolean): Modifier {
    val scroll = ui.scroll
    val platform = LocalBringIntoViewSpec.current
    // TV's pivot is right for the grid but leaves the dock partly scrolled
    // when coming back up. Only one animator should own the return.
    val policy = remember(ui, platform, hasContinue) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
                when {
                    ui.continueHasFocus -> 0f
                    hasContinue && scroll.value == 0f && fitsBelowContinue(offset, size, containerSize) -> 0f
                    else -> platform.calculateScrollDistance(offset, size, containerSize)
                }
        }
    }
    LaunchedEffect(ui) {
        snapshotFlow { ui.continueHasFocus }.collectLatest { focused ->
            if (focused) scroll.returnToContinue()
        }
    }
    return clipToBounds()
        .scrollable(
            scroll.state, Orientation.Vertical, overscrollEffect = null,
            reverseDirection = true, bringIntoViewSpec = policy,
        )
        .layout { measurable, constraints ->
            val rows = measurable.measure(constraints.copy(maxHeight = Constraints.Infinity))
            val height = constraints.maxHeight
            Snapshot.withoutReadObservation { scroll.resize(rows.height - height, height) }
            layout(rows.width, height) {
                rows.placeWithLayer(0, 0) { translationY = -scroll.value }
            }
        }
}

/**
 * Retain the measured shelf and clock on the way down. Once invisible, leave them
 * unplaced so the D-pad cannot focus them. Only the fade endpoints change placement.
 */
internal fun Modifier.stageVisibility(alpha: State<Float>, placed: State<Boolean>, hidden: Boolean = false) =
    layout { measurable, constraints ->
        val child = measurable.measure(constraints)
        layout(child.width, child.height) {
            if (!hidden && placed.value) child.place(0, 0)
        }
    }.graphicsLayer {
        this.alpha = alpha.value
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }

/** How the rows move between the top row and what's below it. Everything that moves then shares it, so it moves as one. */
private val BrowseSpec = tween<Float>(DOCK_MOVE_MS, easing = BrowseEasing)

/** The remote still uses Compose's TV focus scroll. Only the layer reads the offset each frame. */
@Stable
internal class HomeScroll(initial: Float = 0f) {
    var value by mutableFloatStateOf(initial)
        private set
    private var limit by mutableFloatStateOf(Float.MAX_VALUE)
    private var viewport by mutableIntStateOf(0)
    val state = ScrollableState { delta ->
        val before = value
        val requested = before + delta
        value = requested.coerceIn(0f, limit)
        // A rounded-off fraction of a pixel looks like a scroll boundary to
        // bringIntoView. Report the full delta unless we actually hit an edge.
        if (value == requested) delta else value - before
    }

    fun resize(overflow: Int, viewportHeight: Int = 0) {
        viewport = viewportHeight
        limit = overflow.coerceAtLeast(0).toFloat()
        if (value > limit) value = limit
    }

    fun gridRows(rows: Int, stride: Int, bottomPadding: Int): IntRange {
        if (viewport == 0 || limit == 0f || stride <= 0) return 0 until rows
        // The grid ends just above the bottom padding. Work back from the
        // scroll limit so changes to the dock or Continue Watching are automatic.
        val gridBottom = viewport + (limit - value) - bottomPadding
        return visibleGridRows(rows, stride, gridBottom, viewport)
    }

    suspend fun returnToContinue() {
        if (value == 0f) return
        val fraction = if (viewport > 0) value / viewport else 1f
        val duration = browseDuration(fraction).coerceIn(165, 360)
        state.animateScrollBy(-value, tween(duration, easing = BrowseEasing))
    }

    suspend fun toTop() {
        if (value != 0f) state.animateScrollBy(-value, BrowseSpec)
    }
}

/** At the top the first grid row often fits below Continue Watching. Leave
 * both in place on Down/Up, reserving half a tile for its label and shadow.
 * Narrow viewports and deeper rows still use the platform pivot. */
internal fun fitsBelowContinue(offset: Float, size: Float, viewport: Float): Boolean =
    size > 0f && offset >= viewport / 2f && offset + size * 1.5f <= viewport

/** Keep a spare row at either edge for shadows and fast direction reversals. */
internal fun visibleGridRows(count: Int, stride: Int, bottom: Float, viewport: Int): IntRange {
    val top = bottom - count * stride
    val first = ((-top / stride).toInt() - 1).coerceAtLeast(0)
    val last = (((viewport - top) / stride).toInt() + 1).coerceAtMost(count - 1)
    return first..last
}
