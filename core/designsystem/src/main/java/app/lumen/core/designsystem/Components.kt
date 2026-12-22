package app.lumen.core.designsystem

import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Shader
import android.text.format.DateFormat
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LumenText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = LumenColors.TextPrimary,
    maxLines: Int = Int.MAX_VALUE,
    textAlign: TextAlign = TextAlign.Unspecified,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = style.copy(color = color, textAlign = textAlign),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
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
private val NudgeReturn = spring<Offset>(
    dampingRatio = 0.6f, stiffness = 260f, visibilityThreshold = Offset(0.01f, 0.01f),
)

/** Scale of a focused tile. It stays at that size while focus rests on it, as on tvOS. */
private const val FOCUS_SCALE = 1.12f

/** A tile lifted in Edit Home Screen: a little larger than focus, wiggling as on tvOS. */
private const val LIFTED_SCALE = 1.2f
private const val WIGGLE_DEGREES = 1.6f
private const val WIGGLE_MS = 130

private const val ROW_FOCUS_MS = 80

/** A tile's badge sits in from its corner by this share of its width, as a program's progress bar does. */
private const val BADGE_INSET = 0.05f
/** Dark enough to read on snow, with a faint rim to hold its shape on night scenes. */
private val BadgeFill = Color(0x9E000000)
private val BadgeRim = Color(0x24FFFFFF)

/** Quick going down, so even a short click shows; focus's own spring brings it back up. */
private val PressSpec = tween<Float>(70, easing = FastOutSlowInEasing)
private val TileFocusSpring = spring<Float>(dampingRatio = 0.85f, stiffness = 1350f, visibilityThreshold = 0.025f)
private val FocusSpring = spring<Float>(dampingRatio = 0.8f, stiffness = 480f)

/**
 * The scale of a control that grows to [focusedScale] with focus and sinks back to its resting size
 * while select is held, the instant answer tvOS gives a click. Read it in a layer block to stay out
 * of composition.
 */
@Composable
fun animatePressableScale(focused: Boolean, pressed: Boolean, focusedScale: Float, label: String = "pressableScale"): State<Float> =
    animateFloatAsState(
        targetValue = if (focused && !pressed) focusedScale else 1f,
        animationSpec = if (pressed) PressSpec else FocusSpring,
        label = label,
    )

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
    /** Disable when the parent caches the entire strip, to avoid keeping two copies. */
    cacheArtwork: Boolean = true,
    playbackProgress: Float? = null,
    /** A custom caption can follow the same spring as the tile without another animation. */
    caption: (@Composable (State<Float>) -> Unit)? = null,
) {
    var focused by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    // Most tiles never hit a navigation boundary or enter edit mode. Create
    // these animations on demand, and read their values only in draw/layer code.
    var nudge by remember { mutableStateOf<Animatable<Offset, AnimationVector2D>?>(null) }
    var wiggle by remember { mutableStateOf<Animatable<Float, AnimationVector1D>?>(null) }
    val scope = rememberCoroutineScope()
    if (lifted || wiggle != null) {
        LaunchedEffect(lifted) {
            val rotation = wiggle ?: Animatable(0f).also { wiggle = it }
            if (!lifted) {
                rotation.animateTo(0f, tween(WIGGLE_MS))
                wiggle = null
                return@LaunchedEffect
            }
            while (true) {
                rotation.animateTo(WIGGLE_DEGREES, tween(WIGGLE_MS))
                rotation.animateTo(-WIGGLE_DEGREES, tween(WIGGLE_MS))
            }
        }
    }
    // Start focus motion in the input callback. The layer can draw it in
    // this frame, without first recomposing the tile or changing its painter.
    val focus = remember { Animatable(0f) }
    // Most tiles are never pressed. Avoid starting an animation collector
    // per tile during launch. Keep the same spring through interrupted presses.
    var press by remember { mutableStateOf<Animatable<Float, AnimationVector1D>?>(null) }
    if (pressed || lifted || press != null) {
        LaunchedEffect(pressed, lifted, focusScale) {
            val motion = press ?: Animatable(1f).also { press = it }
            val target = when {
                lifted -> LIFTED_SCALE / focusScale
                pressed -> 1f / focusScale
                else -> 1f
            }
            motion.animateTo(target, if (pressed) PressSpec else FocusSpring)
            if (!pressed && !lifted) press = null
        }
    }
    val shape = RoundedCornerShape(LumenDimens.TileCorner)

    Column(modifier.width(width), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = tileModifier
                .size(width, height)
                .onFocusChanged {
                    if (focused == it.isFocused) return@onFocusChanged
                    focused = it.isFocused
                    val gained = it.isFocused
                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        if (gained && focus.value == 0f) focus.snapTo(0.14f)
                        focus.animateTo(if (gained) 1f else 0f, TileFocusSpring)
                    }
                    if (gained) {
                        onFocused()
                    } else {
                        val motion = nudge
                        if (motion != null && (motion.isRunning || motion.value != Offset.Zero)) {
                            scope.launch { motion.animateTo(Offset.Zero, NudgeReturn) }
                        }
                    }
                }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown || event.nativeKeyEvent.repeatCount != 0) {
                        return@onPreviewKeyEvent false
                    }
                    val delta = when (event.key) {
                        Key.DirectionLeft -> Offset(-0.6f, 0f)
                        Key.DirectionRight -> Offset(0.6f, 0f)
                        Key.DirectionUp -> Offset(0f, -0.6f)
                        Key.DirectionDown -> Offset(0f, 0.6f)
                        else -> return@onPreviewKeyEvent false
                    }
                    // Nudge only if focus stayed here because it had nowhere to go.
                    scope.launch {
                        if (!focused) return@launch
                        withFrameNanos { }
                        if (!focused) return@launch
                        val motion = nudge ?: Animatable(Offset.Zero, Offset.VectorConverter).also { nudge = it }
                        motion.animateTo(delta, tween(90))
                        motion.animateTo(Offset.Zero, NudgeReturn)
                    }
                    false
                }
                .tvClickable(onLongClick = onLongClick, onPressedChange = { pressed = it }, onClick = onClick)
                .graphicsLayer {
                    val focusAlpha = focus.value.coerceIn(0f, 1f)
                    val scale = (1f + (focusScale - 1f) * focus.value) * (press?.value ?: 1f)
                    scaleX = scale
                    scaleY = scale
                    val shift = nudge?.value ?: Offset.Zero
                    translationX = shift.x * NUDGE.toPx()
                    translationY = shift.y * NUDGE.toPx()
                    rotationZ = wiggle?.value ?: 0f
                    shadowElevation = when {
                        translucent -> 0f
                        lifted -> 36.dp.toPx()
                        else -> 24.dp.toPx() * focusAlpha
                    }
                    this.shape = shape
                },
        ) {
            // Keep the poster and resting rim cached through focus changes.
            // Sample the crop through the rounded rectangle in one draw so
            // moving a cached tile needs no additional clip. The outer layer
            // owns the shadow and scale.
            Spacer(
                Modifier.fillMaxSize()
                    .semantics {
                        contentDescription = label
                        role = Role.Image
                    }
                    .graphicsLayer {
                        compositingStrategy = if (cacheArtwork) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                    }
                    .drawWithCache {
                        val crop = tileCrop(art.width, art.height, size.width, size.height)
                        val shader = BitmapShader(art.asAndroidBitmap(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                        shader.setLocalMatrix(Matrix().apply {
                            setScale(crop.scale, crop.scale)
                            postTranslate(crop.left, crop.top)
                        })
                        val image = ShaderBrush(shader)
                        val corner = CornerRadius(LumenDimens.TileCorner.toPx())
                        val rim = glassRimBrush(size)
                        onDrawBehind {
                            drawRoundRect(image, cornerRadius = corner)
                            playbackProgress?.let { drawPlaybackProgress(it) }
                            drawGlassRim(LumenDimens.TileCorner, 0.2f, rim)
                        }
                    },
            )
            // Inside the tile's layer, so it grows with focus as if it were part of the art.
            badge?.let {
                val inset = width * BADGE_INSET
                TileBadge(it, Modifier.align(Alignment.BottomStart).padding(start = inset, bottom = inset))
            }
            // Fade the two highlights as layer properties. Focus changes no
            // longer invalidate the tile's display list on every spring tick.
            // ModulateAlpha applies the same intensity to each draw as before.
            Spacer(
                Modifier.matchParentSize()
                    .graphicsLayer {
                        alpha = focus.value.coerceIn(0f, 1f)
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    }
                    .drawWithCache {
                        val shift = nudge?.value ?: Offset.Zero
                        val corner = CornerRadius(LumenDimens.TileCorner.toPx())
                        val rim = glassRimBrush(size)
                        val light = Brush.radialGradient(
                            listOf(Color.White.copy(alpha = 0.16f), Color.Transparent),
                            center = Offset(
                                size.width * (0.3f - shift.x * 0.35f),
                                size.height * (-0.1f - shift.y * 0.35f),
                            ),
                            radius = size.width * 0.75f,
                        )
                        onDrawBehind {
                            drawRoundRect(light, cornerRadius = corner)
                            drawGlassRim(LumenDimens.TileCorner, 0.7f, rim)
                        }
                    },
            )
        }
        if (caption != null) {
            caption(focus.asState())
        } else if (showLabel) {
            Spacer(Modifier.height(11.dp))
            LumenText(
                text = label,
                style = LumenType.Caption,
                modifier = Modifier.graphicsLayer {
                    alpha = focus.value.coerceIn(0f, 1f)
                    // Faded in place: a layer of its own would cost an offscreen pass on every frame of the fade.
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                },
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Draw once in the cached poster layer. A changed position needs no new bitmap. */
private fun DrawScope.drawPlaybackProgress(progress: Float) {
    val inset = size.width * BADGE_INSET
    val height = size.height * 0.024f
    val width = size.width - 2 * inset
    val track = Offset(inset, size.height - inset - height)
    val radius = CornerRadius(height / 2)
    // A dark edge keeps a white track legible against bright scenes.
    drawRoundRect(Color(0x59000000), track - Offset(1f, 1f), Size(width + 2, height + 2), CornerRadius(height))
    drawRoundRect(Color(0x66FFFFFF), track, Size(width, height), radius)
    drawRoundRect(Color.White, track, Size(width * progress.coerceIn(0.04f, 1f), height), radius)
}

internal data class TileCrop(val scale: Float, val left: Float, val top: Float)

/** Same center crop as the original Image, including non-16:9 provider artwork. */
internal fun tileCrop(width: Int, height: Int, targetWidth: Float, targetHeight: Float): TileCrop {
    val scale = maxOf(targetWidth / width, targetHeight / height)
    return TileCrop(scale, (targetWidth - width * scale) / 2f, (targetHeight - height * scale) / 2f)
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
 * A full-width list row in the style of tvOS Settings: flat at rest, white and lifted when focused.
 * The white switches almost at once, so moving down a list never shows two half-lit rows, and it
 * casts no shadow, which on glass reads as a smudge.
 */
@Composable
fun MenuRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    /** Leads to another page, shown as tvOS's chevron after the value. */
    chevron: Boolean = false,
    /** A selected choice in a list, shown as tvOS's checkmark. */
    checked: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    onFocused: () -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    val background by animateColorAsState(if (focused) LumenColors.Focused else Color.Transparent, tween(ROW_FOCUS_MS), label = "rowBg")
    val content by animateColorAsState(if (focused) LumenColors.OnFocused else LumenColors.TextPrimary, tween(ROW_FOCUS_MS), label = "rowFg")
    val secondary = if (focused) LumenColors.OnFocused.copy(alpha = 0.6f) else LumenColors.TextSecondary
    val scale by animatePressableScale(focused, pressed, 1.02f, "rowScale")
    val shape = RoundedCornerShape(percent = 50)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .tvClickable(onPressedChange = { pressed = it }, onClick = onClick)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(background, shape)
            .padding(horizontal = 20.dp, vertical = 8.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        leading?.invoke()
        LumenText(title, LumenType.Row, Modifier.weight(1f), color = content, maxLines = 1)
        if (value != null) LumenText(value, LumenType.Row, color = secondary, maxLines = 1)
        if (checked) Image(painterResource(R.drawable.ic_row_check), null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(content))
        if (chevron) Image(painterResource(R.drawable.ic_row_chevron), null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(secondary))
    }
}

/** The current time and date, updated on the minute. */
@Composable
fun rememberClockText(): Pair<String, String> {
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(60_000 - now % 60_000)
        }
    }
    val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm"
    val time = remember(now, pattern) { SimpleDateFormat(pattern, Locale.getDefault()).format(Date(now)) }
    val date = remember(now) {
        SimpleDateFormat(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM"), Locale.getDefault()).format(Date(now))
    }
    return time to date
}

/**
 * tvOS's profile picture: [picture] when the user has added one, else the initial of [name], else a
 * generic person. The signed-in Google account's photo isn't available to other apps.
 */
@Composable
fun Avatar(name: String, modifier: Modifier = Modifier, picture: ImageBitmap? = null, size: Dp = 22.dp) {
    val initial = name.trim().firstOrNull()?.uppercase()
    Box(modifier.size(size).clip(CircleShape).background(AvatarColor), contentAlignment = Alignment.Center) {
        if (picture != null) {
            Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, filterQuality = FilterQuality.High)
        } else if (initial != null) {
            LumenText(initial, LumenType.Caption.copy(fontSize = (size.value * 0.56f).sp, lineHeight = (size.value * 0.7f).sp), color = LumenColors.TextPrimary)
        } else {
            Image(painterResource(R.drawable.ic_person), null, Modifier.size(size * 0.7f))
        }
    }
}

private val AvatarColor = Color(0xFF636366)

/**
 * The small glass pill in the corner of the home screen, as on tvOS: just the time, with status icons
 * before it. The user's picture is in Control Center, where tvOS keeps who's watching. Press Up to
 * reach it; it opens Control Center.
 */
@Composable
fun Clock(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Status icons before the time, as on tvOS, given the color to draw them in. */
    status: @Composable (Color) -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    val scale by animatePressableScale(focused, pressed, 1.12f, "clockScale")
    val content by animateColorAsState(if (focused) LumenColors.OnFocused else LumenColors.TextPrimary, tween(160), label = "clockText")
    Row(
        modifier
            .onFocusChanged { focused = it.isFocused }
            .tvClickable(onPressedChange = { pressed = it }, onClick = onClick)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .liquidGlass(LumenDimens.CapsuleCorner, tint = if (focused) LumenColors.GlassFocused else LumenColors.GlassTintDim)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        status(content)
        LumenText(rememberClockText().first, LumenType.Body, color = content)
    }
}

/** Section heading inside scrolling screens. The default [inset] lines it up with [MenuRow] text. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, inset: Dp = 20.dp) {
    LumenText(
        text = text,
        style = LumenType.Section,
        color = LumenColors.TextSecondary,
        modifier = modifier.fillMaxWidth().padding(start = inset, top = 14.dp, bottom = 2.dp),
    )
}
