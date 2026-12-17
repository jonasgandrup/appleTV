package app.lumen.feature.home

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lumen.core.designsystem.LumenColors
import app.lumen.core.designsystem.LumenDimens
import app.lumen.core.designsystem.LumenText
import app.lumen.core.designsystem.LumenType
import app.lumen.core.designsystem.animatePressableScale
import app.lumen.core.designsystem.liquidGlass
import app.lumen.core.designsystem.tvClickable

/*
 * The glass tiles and buttons Control Center is made of, and how they take focus.
 */

/**
 * Darker than other glass: Control Center floats over whatever's on screen, often bright artwork, and
 * its small words have to read over all of it.
 */
internal val ControlTint = Color(0x59000000)

/** Measured from the picture in Apple's user guide, where these take about a tenth of the screen's width each. */
internal val TileWidth = 102.dp
internal val TileHeight = 54.dp
private val RoundButtonSize = 46.dp
internal val SmallRoundButtonSize = 42.dp
internal val TabSize = 28.dp

internal val TileCorner = 22.dp

/** A tab along the top: it shows its page as soon as focus reaches it, as tvOS's do. [content] gets the color to draw it in. */
@Composable
internal fun TabButton(
    selected: Boolean,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (Color) -> Unit,
) {
    val look = rememberFocusLook()
    Box(
        modifier
            .onFocusChanged {
                look.onFocus(it.isFocused)
                if (it.isFocused) onFocused()
            }
            .tvClickable(onPressedChange = look.onPressed, onClick = onClick)
            .graphicsLayer {
                val scale = look.scale()
                scaleX = scale
                scaleY = scale
            }
            .size(TabSize)
            .liquidGlass(
                LumenDimens.CapsuleCorner,
                tint = when {
                    look.focused -> LumenColors.GlassFocused
                    selected -> SelectedTabTint
                    else -> ControlTint
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        content(look.content)
    }
}

private val SelectedTabTint = Color(0x47FFFFFF)

/** Grows and turns white with focus, the way every Control Center button does. */
@Composable
internal fun rememberFocusLook(): FocusLook {
    var focused by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    val scale by animatePressableScale(focused, pressed, 1.06f, "controlScale")
    val content by animateColorAsState(if (focused) LumenColors.OnFocused else LumenColors.TextPrimary, tween(120), label = "controlContent")
    return FocusLook(focused, { scale }, content, { focused = it }, { pressed = it })
}

internal class FocusLook(
    val focused: Boolean,
    val scale: () -> Float,
    val content: Color,
    val onFocus: (Boolean) -> Unit,
    val onPressed: (Boolean) -> Unit,
)

@Composable
internal fun ControlTile(
    title: String,
    @DrawableRes icon: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = TileHeight,
    large: Boolean = false,
    caption: String? = null,
) {
    val look = rememberFocusLook()
    Box(
        modifier
            .onFocusChanged { look.onFocus(it.isFocused) }
            .tvClickable(onPressedChange = look.onPressed, onClick = onClick)
            .graphicsLayer {
                val scale = look.scale()
                scaleX = scale
                scaleY = scale
            }
            .size(TileWidth, height)
            .liquidGlass(TileCorner, tint = if (look.focused) LumenColors.GlassFocused else ControlTint),
    ) {
        if (large) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Image(painterResource(icon), null, Modifier.size(44.dp), colorFilter = ColorFilter.tint(look.content))
                LumenText(title, LumenType.Caption, Modifier.padding(top = 6.dp), color = look.content, maxLines = 1, textAlign = TextAlign.Center)
                if (caption != null) LumenText(caption, TileCaption, color = look.content.copy(alpha = 0.65f), maxLines = 1)
            }
        } else {
            Row(Modifier.align(Alignment.CenterStart).padding(start = 10.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(icon), null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(look.content))
                Column(Modifier.padding(start = 7.dp)) {
                    LumenText(title, TileTitle, color = look.content, maxLines = 2)
                    if (caption != null) LumenText(caption, TileCaption, color = look.content.copy(alpha = 0.65f), maxLines = 1)
                }
            }
        }
    }
}

/** A small round button with only a picture on it, as on tvOS. [content] gets the color to draw it in. */
@Composable
internal fun RoundButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = RoundButtonSize,
    content: @Composable (Color) -> Unit,
) {
    val look = rememberFocusLook()
    Box(
        modifier
            .onFocusChanged { look.onFocus(it.isFocused) }
            .tvClickable(onPressedChange = look.onPressed, onClick = onClick)
            .graphicsLayer {
                val scale = look.scale()
                scaleX = scale
                scaleY = scale
            }
            .size(size)
            .liquidGlass(LumenDimens.CapsuleCorner, tint = if (look.focused) LumenColors.GlassFocused else ControlTint),
        contentAlignment = Alignment.Center,
    ) {
        content(look.content)
    }
}

@Composable
internal fun RoundGlyph(description: String, @DrawableRes icon: Int, color: Color) {
    Image(painterResource(icon), description, Modifier.size(24.dp), colorFilter = ColorFilter.tint(color))
}

private val TileTitle = LumenType.Caption.copy(fontSize = 12.sp, lineHeight = 14.sp)
private val TileCaption = LumenType.Caption.copy(fontSize = 10.5.sp, lineHeight = 13.sp)
