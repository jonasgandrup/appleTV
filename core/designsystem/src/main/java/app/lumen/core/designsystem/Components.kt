package app.lumen.core.designsystem

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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

/** Quick going down, so even a short click shows; focus's own spring brings it back up. */
internal val PressSpec = tween<Float>(70, easing = FastOutSlowInEasing)
internal val FocusSpring = spring<Float>(dampingRatio = 0.8f, stiffness = 480f)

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

private const val ROW_FOCUS_MS = 80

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
