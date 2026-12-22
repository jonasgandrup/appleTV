package app.lumen.core.designsystem

import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.ObserverModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.observeReads
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * Liquid glass, tuned for the Chromecast's GPU: a live blur is too heavy while tiles animate, so
 * nothing here blurs per frame. Glass gets its frost from images blurred once on the CPU. Its liquid
 * look comes from what's drawn over that: at the edge, where real glass bends light, a shader bends
 * the frost in one smooth curve and catches a little light; a faint rim; a soft highlight; and a
 * bounce of light along the bottom edge. Without shaders, on older systems, the frost stays flat.
 */

/**
 * A blurred copy of what's behind glass, stretched over the whole window. Glass draws its own
 * slice of it, so sharp content behind the glass turns to frost. Null when the background is
 * already smooth, like a gradient, and the glass's tint is enough.
 *
 * Not a static local: glass is a modifier node that has to hear when this changes, as when a
 * screen's frosted capture arrives a moment after Control Center opens, and only a plain
 * composition local's changes reach a node watching it.
 */
val LocalGlassBackdrop = compositionLocalOf<ImageBitmap?> { null }

/**
 * Frost of a backdrop that changes while the glass stays put, like the home screen's stage. Read
 * only while drawing, so a new image repaints glass without recomposing anything.
 */
@Stable
class LiveFrost(
    internal val compactAt: (Long) -> Boolean = { false },
    internal val dockMoving: () -> Boolean = { false },
    /** The unobscured stage behind the dock already contains this exact crossfade. */
    internal val overStage: () -> Boolean = { false },
) {
    var image by mutableStateOf<ImageBitmap?>(null)
    var previous by mutableStateOf<ImageBitmap?>(null)
    /** How far [image] has faded in over [previous], 0..1. */
    var fade by mutableFloatStateOf(1f)
    // A dock showing just its lighting needs to know only when to switch
    // from and back to the full lens, not the weight of each frame.
    internal val blending by derivedStateOf(structuralEqualityPolicy()) { fade > 0f && fade < 1f }
    /** A much softer, darker copy for filling the screen behind tiles. See [backgroundFrosted]. */
    var background by mutableStateOf<ImageBitmap?>(null)
}

/** Takes over from [LocalGlassBackdrop] whenever it has an image. */
val LocalLiveFrost = compositionLocalOf<LiveFrost?> { null }

/**
 * A floating sheet of glass behind this element's content. Draws outside its bounds for its shadow.
 * With [clear], it's tvOS's clear glass for controls that carry pictures: what's behind stays bright
 * and the edge nearly disappears, with no shadow. Text on it wouldn't stay readable.
 *
 * The glass is drawn once into a layer of its own and reused from there, being drawn again only when
 * what it shows changes: its size or place, the frost behind it, or a fade between two frosts. The
 * Chromecast repaints the whole screen on every frame of any animation, and drawing all of the glass
 * afresh each time held a move along the top row to about 40 frames a second. The content stays out
 * of the layer, so text on glass that grows with focus is drawn sharp at its new size.
 */
fun Modifier.liquidGlass(corner: Dp, tint: Color = LumenColors.GlassTint, clear: Boolean = false): Modifier =
    this.then(LiquidGlassElement(corner, tint, clear))

private data class LiquidGlassElement(val corner: Dp, val tint: Color, val clear: Boolean) : ModifierNodeElement<LiquidGlassNode>() {
    override fun create() = LiquidGlassNode(corner, tint, clear)

    override fun update(node: LiquidGlassNode) = node.update(corner, tint, clear)
}

/** A modifier node rather than a composed modifier, so glass costs no composition of its own. */
private class LiquidGlassNode(
    private var corner: Dp,
    private var tint: Color,
    private var clear: Boolean,
) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode, CompositionLocalConsumerModifierNode, ObserverModifierNode {
    private var fixedBackdrop: ImageBitmap? = null
    private var liveFrost: LiveFrost? = null
    private var origin = Offset.Zero
    private var window = IntSize.Zero
    private var layer: GlassLayer? = null
    private var movingLens: GraphicsLayer? = null
    private var dock: DockBuffers? = null
    private var warming = false
    private var outsideWindow = false
    private var fadingLayer: GlassLayer? = null
    private var olderDock: GlassLayer? = null

    /** Store the inputs alongside each recording so reversing a fade can reuse both layers. */
    private inner class GlassLayer {
        val graphics = requireGraphicsContext().createGraphicsLayer().apply {
            compositingStrategy = CompositingStrategy.Offscreen
        }
        private var recordedShape: GlassShape? = null
        private var image: ImageBitmap? = null
        private var hasShadow = false
        private var recordedOrigin = Offset.Zero
        private var recordedWindow = IntSize.Zero

        fun matches(shape: GlassShape, image: ImageBitmap?, shadow: Boolean = !clear) =
            recordedShape === shape && this.image === image && hasShadow == shadow &&
                (image == null || (recordedOrigin == origin && recordedWindow == window))

        fun canKeepDock(shape: GlassShape) = image != null && recordedShape === shape &&
            recordedOrigin == origin && recordedWindow == window && !hasShadow

        fun record(scope: ContentDrawScope, shape: GlassShape, image: ImageBitmap?, shadow: Boolean = !clear) {
            if (matches(shape, image, shadow)) return
            scope.recordGlass(graphics, shape, image, shadow)
            recordedShape = shape
            this.image = image
            hasShadow = shadow
            recordedOrigin = origin
            recordedWindow = window
        }
    }

    private var shape: GlassShape? = null

    fun update(corner: Dp, tint: Color, clear: Boolean) {
        if (corner == this.corner && tint == this.tint && clear == this.clear) return
        this.corner = corner
        this.tint = tint
        this.clear = clear
        shape = null
        outsideWindow = false
        invalidateDraw()
    }

    override fun onAttach() {
        layer = GlassLayer()
        readLocals()
    }

    override fun onDetach() {
        val graphics = requireGraphicsContext()
        layer?.graphics?.let(graphics::releaseGraphicsLayer)
        fadingLayer?.graphics?.let(graphics::releaseGraphicsLayer)
        olderDock?.graphics?.let(graphics::releaseGraphicsLayer)
        olderDock = null
        movingLens?.let(graphics::releaseGraphicsLayer)
        movingLens = null
        dock = null
        warming = false
        layer = null
        fadingLayer = null
    }

    // The frost behind can change, as when a screen's capture arrives, so these are watched rather than read once.
    override fun onObservedReadsChanged() {
        readLocals()
        invalidateDraw()
    }

    private fun readLocals() = observeReads {
        fixedBackdrop = currentValueOf(LocalGlassBackdrop)
        liveFrost = currentValueOf(LocalLiveFrost)
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val newOrigin = coordinates.positionInRoot()
        val newWindow = coordinates.findRootCoordinates().size
        if (newOrigin == origin && newWindow == window) return
        // The glass moved, as the dock does when the home screen scrolls, so the frost has to slide under it.
        origin = newOrigin
        window = newWindow
        // The dock remains focusable above the viewport. Stop recording its
        // lens as other rows scroll and refresh it once on the way back.
        val outside = clear && tint == LumenColors.GlassTintClear &&
            (origin.y + coordinates.size.height <= 0f || origin.y >= window.height)
        if (outside && outsideWindow) return
        outsideWindow = outside
        invalidateDraw()
    }

    override fun ContentDrawScope.draw() {
        if (outsideWindow) return drawContent()
        val layer = layer ?: return drawContent()
        val shape = shape?.takeIf { it.size == size && it.density.density == density && it.density.fontScale == fontScale } ?: GlassShape(this, corner, tint, clear).also {
            shape = it
        }
        val frost = liveFrost
        val live = frost?.image
        val backdrop = (live ?: fixedBackdrop)?.takeIf { window != IntSize.Zero }
        val isDock = clear && tint == LumenColors.GlassTintClear
        val opaqueDock = isDock && live != null && !live.hasAlpha && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        if (opaqueDock) prepareDock(shape)
        val buffers = if (opaqueDock) dock?.takeIf { it.matches(shape) } else null
        // The visible stage already carries the blend. Avoid subscribing the
        // dock's display list to each fade tick. A vertical move immediately
        // switches back to sampling, since the rows slide over darker frost.
        if (buffers != null && backdrop != null && frost != null && frost.previous?.hasAlpha == false &&
            !frost.dockMoving() && frost.overStage() && frost.blending
        ) {
            drawDockFrame(shape, buffers.lighting)
            drawContent()
            return
        }
        val fade = if (live != null && backdrop != null) frost.fade else 1f
        val previous = frost?.previous?.takeIf { fade < 1f && backdrop != null }
        if (isDock && backdrop != null && frost != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            (previous != null || frost.dockMoving())
        ) {
            // Android's frame timestamp stays constant across repeated
            // recordings in one traversal. Never request a frame to sample it.
            val reduced = frost.compactAt(currentValueOf(LocalView).drawingTime * 1_000_000L)
            // Use the prepared lens from the first vertical frame too. Waiting
            // for several missed refreshes would put an extra offscreen pass
            // on the busiest frames. Pressure only changes the sample size.
            if (previous != null && fade == 0f && !frost.dockMoving() && layer.matches(shape, previous)) {
                layer.graphics.alpha = 1f
                drawLayer(layer.graphics)
            } else if (buffers != null && previous?.hasAlpha != true) {
                val lens = if (reduced) buffers.compact else buffers.regular
                drawDockFrame(shape, lens.frame(backdrop, previous, fade, origin, window, size, shape.radius))
            } else {
                drawAnimatedDock(shape, backdrop, previous, fade)
            }
            drawContent()
            return
        }
        if (clear) frost?.compactAt?.invoke(0L)
        if (previous != null) {
            // Keep the shadow on the bottom layer only. The clock can then
            // fade between cached endpoints without redrawing five shadow
            // rings, two lenses and the rim on every frame. At rest the
            // normal recording includes its own shadow again.
            val other = fadingLayer ?: GlassLayer().also { fadingLayer = it }
            // Keep each texture at a constant size. With equal sizes we
            // can also keep the incoming layer for a reversed fade.
            val keepFirst = !clear || layer.matches(shape, previous)
            val outgoing = if (keepFirst) layer else other
            val current = if (keepFirst) other else layer
            if (clear && keepFirst) {
                fadingLayer = outgoing
                this@LiquidGlassNode.layer = current
            }
            outgoing.record(this, shape, previous)
            current.record(this, shape, backdrop, shadow = false)
            outgoing.graphics.alpha = 1f
            drawLayer(outgoing.graphics)
            current.graphics.alpha = fade
            drawLayer(current.graphics)
        } else {
            val resting = if (opaqueDock && backdrop != null) {
                restingDock(layer, shape, backdrop)
            } else layer
            resting.record(this, shape, backdrop)
            resting.graphics.alpha = 1f
            drawLayer(resting.graphics)
        }
        drawContent()
    }

    // A stationary dock on Android 13+ uses a full-resolution lens. Keep
    // both neighbors so a reversal can reuse the exact recorded shader and
    // rim. Leave large surfaces on the single-layer path (at most two extra
    // 2 MiB RGBA buffers). Never retain a scrolling position as a new entry.
    private fun restingDock(current: GlassLayer, shape: GlassShape, image: ImageBitmap): GlassLayer {
        if (current.matches(shape, image) || !current.canKeepDock(shape) ||
            shape.size.width * shape.size.height > 512 * 1024
        ) return current
        val recent = fadingLayer
        val next = when {
            recent == null -> GlassLayer()
            recent.matches(shape, image) -> recent
            else -> (olderDock ?: GlassLayer()).also { olderDock = recent }
        }
        fadingLayer = current
        layer = next
        return next
    }

    private fun DrawScope.drawDockFrame(shape: GlassShape, image: ImageBitmap) {
        drawImage(image, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
        drawGlassRim(corner, CLEAR_RIM_STRENGTH, shape.rim)
    }

    // Build both lens sizes on a worker. Until they arrive, the existing
    // animated shader can handle a key press without blocking on allocation.
    // Keep the buffers across pressure changes, but never across detach.
    private fun prepareDock(shape: GlassShape) {
        if (warming || dock?.matches(shape) == true) return
        warming = true
        coroutineScope.launch {
            dock = withContext(Dispatchers.Default) { DockBuffers(shape) }
            warming = false
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun DrawScope.drawAnimatedDock(shape: GlassShape, backdrop: ImageBitmap, previous: ImageBitmap?, fade: Float) {
        val lens = movingLens ?: requireGraphicsContext().createGraphicsLayer().apply {
            compositingStrategy = CompositingStrategy.Offscreen
            pivotOffset = Offset.Zero
            movingLens = this
        }
        val small = shape.lensSize
        lens.scaleX = size.width / small.width
        lens.scaleY = size.height / small.height
        lens.record(shape.density, layoutDirection, small) {
            scale(1f / lens.scaleX, 1f / lens.scaleY, Offset.Zero) {
                // Refract, light and cover each pixel once, even if the
                // user moves down while the stage is crossfading.
                drawDockFrost(shape, backdrop, previous, fade)
            }
        }
        drawLayer(lens)
        drawGlassRim(corner, CLEAR_RIM_STRENGTH, shape.rim)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun DrawScope.drawDockFrost(
        shape: GlassShape, image: ImageBitmap, previous: ImageBitmap? = null, fade: Float = 1f,
    ) {
        val brush = GlassLens.bent(
            image, window, origin, shape.size, shape.radius, shape.bend,
            dock = true, previous = previous, fade = if (previous == null) 1f else fade,
        )
        drawRoundRect(brush, size = shape.size, cornerRadius = shape.corners)
    }

    private fun ContentDrawScope.recordGlass(layer: GraphicsLayer, shape: GlassShape, backdrop: ImageBitmap?, shadow: Boolean) {
        val margin = if (shadow) shape.margin else 0f
        layer.topLeft = IntOffset(-margin.roundToInt(), -margin.roundToInt())
        // Its own Density: handed this scope, the recording would ask it for its density, which asks the recording.
        layer.record(shape.density, layoutDirection, IntSize((size.width + margin * 2).roundToInt(), (size.height + margin * 2).roundToInt())) {
            translate(margin, margin) {
                // The glass's own size, not the layer's, for everything measured from its edges.
                withSize(shape.size) { drawGlass(shape, backdrop, shadow) }
            }
        }
    }

    /** [image] sliced for this glass, where there are no shaders to bend it. */
    private fun flatBrush(image: ImageBitmap): ShaderBrush {
        val shader = BitmapShader(image.asAndroidBitmap(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        shader.setLocalMatrix(
            Matrix().apply {
                setScale(window.width.toFloat() / image.width, window.height.toFloat() / image.height)
                postTranslate(-origin.x, -origin.y)
            },
        )
        return ShaderBrush(shader)
    }

    private fun DrawScope.drawGlass(shape: GlassShape, backdrop: ImageBitmap?, shadow: Boolean) {
        val corners = shape.corners
        if (shadow) drawGlassShadow(shape.radius)
        // The dock slides over a new slice of the stage every frame. Fold its tint,
        // bounce and highlight into the same pass as the lens, leaving the rim sharp.
        if (clear && tint == LumenColors.GlassTintClear && backdrop != null &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        ) {
            drawDockFrost(shape, backdrop)
            drawGlassRim(corner, CLEAR_RIM_STRENGTH, shape.rim)
            return
        }
        if (backdrop != null) {
            val lens = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                GlassLens.bent(backdrop, window, origin, size, shape.radius, shape.bend)
            } else {
                flatBrush(backdrop)
            }
            drawRoundRect(lens, cornerRadius = corners)
            // The window's scrims don't reach the frost, so it would glow without this.
            drawRoundRect(Color.Black.copy(alpha = if (clear) CLEAR_GLASS_DIM else GLASS_DIM), cornerRadius = corners)
        }
        drawRoundRect(shape.fill, cornerRadius = corners)
        drawRoundRect(shape.highlight, cornerRadius = corners)
        // With no frost to bend, as over a moving video, its edge still catches the light.
        // The clear dock briefly has no backdrop on cold start. Its
        // highlight and rim suffice until the first frosted image arrives.
        if (backdrop == null && !(clear && tint == LumenColors.GlassTintClear && liveFrost != null) &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        ) {
            drawRoundRect(GlassLens.edgeLight(size, shape.radius, shape.bend), cornerRadius = corners)
        }
        drawGlassRim(corner, if (clear) CLEAR_RIM_STRENGTH else GLASS_RIM_STRENGTH, shape.rim)
    }
}

/** The mask depends on the physical corner and aspect ratio, even when
 * rounding results in the same sampling dimensions. */
private class DockBuffers(shape: GlassShape) {
    private val size = shape.size
    private val radius = shape.radius
    val regular = CompactDock(shape.lensSize)
    val compact = if (shape.compactSize == regular.size) regular else CompactDock(shape.compactSize)
    val lighting = regular.lightingOverlay(size, radius)

    fun matches(shape: GlassShape) = shape.size == size && shape.radius == radius
}

/** What a sheet of glass of one size looks like, worked out once rather than on every draw. */
private class GlassShape(scope: DrawScope, corner: Dp, tint: Color, clear: Boolean) {
    val size = scope.size
    val density = Density(scope.density, scope.fontScale)
    val radius = min(with(scope) { corner.toPx() }, size.minDimension / 2)
    val corners = CornerRadius(radius)
    val rim = glassRimBrush(size)
    val lensSize = movingLensSize(size.width, size.height)
    val compactSize = movingLensSize(size.width, size.height, compact = true)
    val highlight = Brush.radialGradient(
        listOf(Color.White.copy(alpha = HIGHLIGHT_ALPHA), Color.Transparent),
        center = Offset(size.width * 0.15f, 0f),
        radius = min(size.width * 0.5f, size.height * 3f),
    )
    // Bends at most as wide as the corners, so the two straight edges' bends can't meet in a visible seam.
    val bend = minOf(with(scope) { LENS_BEND.toPx() }, radius, size.minDimension * LENS_MAX_SHARE).coerceAtLeast(1f)
    // The tint, plus a light bounce along the bottom edge: one pass over the glass, not two.
    val fill = Brush.verticalGradient(
        0.6f to tint,
        1f to Color.White.copy(alpha = 0.07f).compositeOver(tint),
    )
    /** Room in the layer around the glass for its shadow. */
    val margin = if (clear) 0f else with(scope) { SHADOW_STEP.toPx() } * SHADOW_RINGS
}

/** Runs [block] with [size] standing in for this scope's size, for drawing that measures from its own edges. */
private inline fun DrawScope.withSize(size: Size, crossinline block: DrawScope.() -> Unit) {
    val scope = this
    drawContext.size.let { previous ->
        drawContext.size = size
        try {
            scope.block()
        } finally {
            drawContext.size = previous
        }
    }
}

// The blurred stage is 160 pixels wide. Sampling it more than three times
// per texel in motion adds fragment work, particularly on native 4K TVs.
// Preserve the aspect ratio and leave the rim and resting lens full size.
internal fun movingLensSize(width: Float, height: Float, compact: Boolean = false): IntSize {
    val step = maxOf(3f, width / if (compact) 320f else 480f)
    return IntSize((width / step).roundToInt().coerceAtLeast(1), (height / step).roundToInt().coerceAtLeast(1))
}
private val LENS_BEND = 18.dp
private const val LENS_MAX_SHARE = 0.3f
private const val GLASS_DIM = 0.2f
private const val GLASS_RIM_STRENGTH = 0.6f
private const val CLEAR_RIM_STRENGTH = 0.4f

/**
 * The lit edge that makes a shape read as glass: brightest where the light lands at the top left,
 * catching again at the bottom right. Drawn just inside the bounds so a clip can't cut it.
 */
fun DrawScope.drawGlassRim(corner: Dp, strength: Float = 1f) =
    drawGlassRim(corner, strength, glassRimBrush(size))

internal fun glassRimBrush(size: Size) = Brush.linearGradient(
    0f to Color.White.copy(alpha = 0.5f),
    0.35f to Color.White.copy(alpha = 0.1f),
    0.65f to Color.White.copy(alpha = 0.05f),
    1f to Color.White.copy(alpha = 0.26f),
    start = Offset.Zero,
    end = Offset(size.width, size.height),
)

internal fun DrawScope.drawGlassRim(corner: Dp, strength: Float, rim: Brush) {
    val width = 1.dp.toPx()
    val radius = min(corner.toPx(), size.minDimension / 2)
    drawRoundRect(
        rim,
        alpha = strength,
        topLeft = Offset(width / 2, width / 2),
        size = Size(size.width - width, size.height - width),
        cornerRadius = CornerRadius(radius - width / 2),
        style = Stroke(width),
    )
}

/**
 * A soft shadow around the glass. Elevation shadows show through translucent shapes as a dark
 * smudge, so this only paints outside the outline.
 */
private fun DrawScope.drawGlassShadow(radius: Float) {
    val step = SHADOW_STEP.toPx()
    repeat(SHADOW_RINGS) { ring ->
        val spread = step * (ring + 0.5f)
        drawRoundRect(
            Color.Black.copy(alpha = SHADOW_ALPHA * (SHADOW_RINGS - ring) / SHADOW_RINGS),
            topLeft = Offset(-spread, -spread),
            size = Size(size.width + spread * 2, size.height + spread * 2),
            cornerRadius = CornerRadius(radius + spread),
            style = Stroke(step),
        )
    }
}

private const val SHADOW_RINGS = 5
private val SHADOW_STEP = 3.dp
private const val SHADOW_ALPHA = 0.09f
