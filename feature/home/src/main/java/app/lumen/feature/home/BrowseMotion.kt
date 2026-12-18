package app.lumen.feature.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.launch

/** Browsing changes only these animations. Keep the focus change out of the grid's composition. */
internal class BrowseMotion(below: Boolean) {
    val position = Animatable(if (below) 1f else 0f)
    val stage = Animatable(if (below) 0f else 1f)
    val frost = Animatable(if (below) 1f else 0f)
}

@Composable
internal fun AnimateBrowse(ui: HomeScreenState) {
    val motion = ui.motion
    val below = ui.browsingBelow
    LaunchedEffect(below) {
        val target = if (below) 1f else 0f
        if (motion.position.value == target && motion.stage.value == 1f - target && motion.frost.value == target) return@LaunchedEffect
        launch { motion.position.animateTo(target, BrowseSpec) }
        launch { motion.stage.animateTo(1f - target, tween(if (below) 150 else 300)) }
        motion.frost.animateTo(target, tween(450))
    }
}

/** Keep the scroll viewport fixed. Avoid re-placing every tile as focus scrolls the column. */
internal fun Modifier.homeScroll(scroll: HomeScroll) =
    clipToBounds()
        .scrollable(scroll.state, Orientation.Vertical, reverseDirection = true)
        .layout { measurable, constraints ->
            val rows = measurable.measure(constraints.copy(maxHeight = Constraints.Infinity))
            val height = constraints.maxHeight
            Snapshot.withoutReadObservation { scroll.resize(rows.height - height) }
            layout(rows.width, height) {
                rows.placeWithLayer(0, 0) { translationY = -scroll.value }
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
internal val BrowseSpec = tween<Float>(500, easing = FastOutSlowInEasing)

/** The remote still uses Compose's TV focus scroll. Only the layer reads the offset each frame. */
@Stable
internal class HomeScroll(initial: Float = 0f) {
    var value by mutableFloatStateOf(initial)
        private set
    private var limit = Float.MAX_VALUE
    val state = ScrollableState { delta ->
        val before = value
        val requested = before + delta
        value = requested.coerceIn(0f, limit)
        // A rounded-off fraction of a pixel looks like a scroll boundary to
        // bringIntoView. Report the full delta unless we actually hit an edge.
        if (value == requested) delta else value - before
    }

    fun resize(overflow: Int) {
        limit = overflow.coerceAtLeast(0).toFloat()
        if (value > limit) value = limit
    }

    suspend fun toTop() {
        if (value != 0f) state.animateScrollBy(-value, BrowseSpec)
    }
}
