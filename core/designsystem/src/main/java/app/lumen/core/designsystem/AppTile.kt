package app.lumen.core.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * A tvOS-style app tile with a glass edge: lifts and grows on focus, is nudged by a press that can't move focus, and
 * reveals its label underneath. [art] is the app's 16:9 tile artwork. [badge] is said on the art itself, so it's
 * seen before focus arrives.
 */
@Composable
fun AppTile(
    label: String,
    art: ImageBitmap,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tileModifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onFocused: () -> Unit = {},
    /** The art lets the background through, so it gets no shadow, which would show through as a smudge. */
    translucent: Boolean = false,
    /** Picked up in Edit Home Screen. */
    lifted: Boolean = false,
    width: Dp = LumenDimens.TileWidth,
    height: Dp = LumenDimens.TileHeight,
    /** Off for tiles that say what they are some other way. */
    showLabel: Boolean = true,
    /** How much focus grows the tile: large tiles grow less, so they stay clear of their neighbors. */
    focusScale: Float = FOCUS_SCALE,
    /** A word or two on the art, like "New Episode", in the corner where a program's progress bar starts. */
    badge: String? = null,
    progress: Float? = null,
) {
    var focused by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    // -1..1 per axis; positive nudges right / down.
    val nudge = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val scope = rememberCoroutineScope()
    val settle = remember { spring<Offset>(dampingRatio = 0.6f, stiffness = 260f) }
    // Focus moving on in the middle of a nudge takes over from it.
    LaunchedEffect(focused) {
        if (!focused && (nudge.isRunning || nudge.value != Offset.Zero)) nudge.animateTo(Offset.Zero, settle)
    }
    // Wiggles for as long as the tile is lifted in Edit Home Screen, as on tvOS.
    val wiggle = remember { Animatable(0f) }
    LaunchedEffect(lifted) {
        if (!lifted) {
            if (wiggle.value != 0f) wiggle.animateTo(0f, tween(WIGGLE_MS))
            return@LaunchedEffect
        }
        while (true) {
            wiggle.animateTo(WIGGLE_DEGREES, tween(WIGGLE_MS))
            wiggle.animateTo(-WIGGLE_DEGREES, tween(WIGGLE_MS))
        }
    }
    val scale by animateFloatAsState(
        targetValue = when {
            lifted -> LIFTED_SCALE
            !focused || pressed -> 1f
            else -> focusScale
        },
        animationSpec = if (pressed) PressSpec else FocusSpring,
        label = "tileScale",
    )
    // Only the focused tile casts a shadow: across a whole screen of tiles they add up on the Chromecast.
    // Read only inside the layer below, so animating it doesn't recompose the tile every frame.
    val elevation = animateDpAsState(
        when {
            translucent -> 0.dp
            lifted -> 36.dp
            focused -> 24.dp
            else -> 0.dp
        },
        tween(250),
        label = "tileElevation",
    )
    val focusAlpha by animateFloatAsState(if (focused) 1f else 0f, tween(220), label = "tileFocus")
    val shape = RoundedCornerShape(LumenDimens.TileCorner)

    Column(modifier.width(width), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = tileModifier
                .size(width, height)
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) onFocused()
                }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val direction = when (event.key) {
                        Key.DirectionLeft -> Offset(-1f, 0f)
                        Key.DirectionRight -> Offset(1f, 0f)
                        Key.DirectionUp -> Offset(0f, -1f)
                        Key.DirectionDown -> Offset(0f, 1f)
                        else -> return@onPreviewKeyEvent false
                    }
                    // Nudged toward the press only if focus is still here a frame later, with nowhere to go.
                    if (event.nativeKeyEvent.repeatCount == 0) {
                        scope.launch {
                            withFrameNanos { }
                            if (!focused) return@launch
                            nudge.animateTo(direction * 0.6f, tween(90))
                            nudge.animateTo(Offset.Zero, settle)
                        }
                    }
                    false
                }
                .tvClickable(onLongClick = onLongClick, onPressedChange = { pressed = it }, onClick = onClick)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = nudge.value.x * NUDGE.toPx()
                    translationY = nudge.value.y * NUDGE.toPx()
                    rotationZ = wiggle.value
                    shadowElevation = elevation.value.toPx()
                    this.shape = shape
                    clip = true
                }
                .drawWithCache {
                    val rim = glassRimBrush(size)
                    val light = Brush.radialGradient(
                        listOf(Color.White.copy(alpha = 0.16f), Color.Transparent),
                        center = Offset(
                            size.width * (0.3f - nudge.value.x * 0.35f),
                            size.height * (-0.1f - nudge.value.y * 0.35f),
                        ),
                        radius = size.width * 0.75f,
                    )
                    // Focus changes only opacity. The gradients stay valid throughout the fade.
                    onDrawWithContent {
                        drawContent()
                        if (progress != null) drawPlaybackProgress(progress)
                        if (focusAlpha > 0f) drawRect(light, alpha = focusAlpha)
                        drawGlassRim(LumenDimens.TileCorner, 0.2f + 0.7f * focusAlpha, rim)
                    }
                },
        ) {
            Image(
                bitmap = art,
                contentDescription = label,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.High,
            )
            // Inside the tile's layer, so it grows with focus as if it were part of the art.
            badge?.let {
                val inset = width * BADGE_INSET
                TileBadge(it, Modifier.align(Alignment.BottomStart).padding(start = inset, bottom = inset))
            }
        }
        if (showLabel) {
            Spacer(Modifier.height(11.dp))
            LumenText(
                text = label,
                style = LumenType.Caption,
                modifier = Modifier.graphicsLayer {
                    alpha = focusAlpha
                    // Faded in place: a layer of its own would cost an offscreen pass on every frame of the fade.
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                },
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Keep the same proportions on low-resolution thumbnails, with a fine shadow over bright scenes. */
private fun DrawScope.drawPlaybackProgress(progress: Float) {
    val inset = size.width * BADGE_INSET
    val height = size.height * 0.024f
    val width = size.width - 2 * inset
    val start = Offset(inset, size.height - inset - height)
    val corner = CornerRadius(height / 2)
    val outline = 0.5.dp.toPx()
    drawRoundRect(
        Color(0x59000000), start - Offset(outline, outline),
        Size(width + 2 * outline, height + 2 * outline), CornerRadius(height / 2 + outline),
    )
    drawRoundRect(Color(0x66FFFFFF), start, Size(width, height), corner)
    // Keep a sliver of fill visible even in the opening seconds.
    drawRoundRect(Color.White, start, Size(width * progress.coerceIn(0.04f, 1f), height), corner)
}

/** A short label on a tile's art, in a dark capsule that stays readable on bright and dark art alike. */
@Composable
private fun TileBadge(text: String, modifier: Modifier) {
    LumenText(
        text,
        LumenType.Badge,
        modifier
            .background(BadgeFill, CircleShape)
            .border(0.5.dp, BadgeRim, CircleShape)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        maxLines = 1,
    )
}

/**
 * How far a tile slides toward a press that has nowhere to go, as at the end of a row, so the press
 * is still answered. When focus does move, nothing slides: one tile sinks as the next one grows, as
 * on tvOS, which sways a focused item only as a finger moves on the Siri Remote's touch surface.
 * Flat, as a 3D lean would make the Chromecast redraw the tile's rounded corners and shadow the slow
 * way on every frame.
 */
private val NUDGE = 5.dp

/** Scale of a focused tile. It stays at that size while focus rests on it, as on tvOS. */
private const val FOCUS_SCALE = 1.12f

/** A tile lifted in Edit Home Screen: a little larger than focus, wiggling as on tvOS. */
private const val LIFTED_SCALE = 1.2f
private const val WIGGLE_DEGREES = 1.6f
private const val WIGGLE_MS = 130

/** A tile's badge sits in from its corner by this share of its width, as a program's progress bar does. */
private const val BADGE_INSET = 0.05f
/** Dark enough to read on snow, with a faint rim to hold its shape on night scenes. */
private val BadgeFill = Color(0x9E000000)
private val BadgeRim = Color(0x24FFFFFF)
