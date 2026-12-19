package app.lumen.feature.home

import android.app.ActivityOptions
import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lumen.core.apps.UpNextItem
import app.lumen.core.apps.openUpNext
import app.lumen.core.designsystem.AppTile
import app.lumen.core.designsystem.LumenColors
import app.lumen.core.designsystem.LumenDimens
import app.lumen.core.designsystem.LumenText
import app.lumen.core.designsystem.LumenType
import kotlinx.coroutines.delay

/**
 * A row of wide 16:9 program tiles under a small heading, running off the right edge when there are
 * more, modeled on Continue Watching in Apple's TV app. Tiles show how far along each program is,
 * and their title, episode and time left only while focused, after the name [appName] gives their
 * app when the row mixes apps. Holding select on a tile asks for [onOptions], with its bounds in the
 * window to anchor a menu to. [firstTile] takes focus when something enters the row for the first
 * time, or when a tile goes away. [onItemFocused] hears which tile has focus. [headingAlpha] is read
 * while drawing, so it can animate without recomposing the row.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun UpNextRow(
    items: List<UpNextItem>,
    heading: String,
    firstTile: FocusRequester,
    onOptions: (UpNextItem, Rect) -> Unit,
    modifier: Modifier = Modifier,
    appName: (String) -> String? = { null },
    onItemFocused: (UpNextItem) -> Unit = {},
    headingAlpha: () -> Float = { 1f },
    tileWidth: Dp = LumenDimens.ProgramTileWidth,
    tileHeight: Dp = LumenDimens.ProgramTileHeight,
    focusScale: Float = PROGRAM_FOCUS_SCALE,
    cacheRow: Boolean = false,
    canFocus: (() -> Boolean)? = null,
    rowFocus: FocusRequester? = null,
    tileFocus: ((Int) -> FocusRequester)? = null,
) {
    Column(modifier) {
        LumenText(
            heading,
            LumenType.Section,
            Modifier.padding(start = LumenDimens.SafeHorizontal).graphicsLayer {
                alpha = headingAlpha()
                compositingStrategy = CompositingStrategy.ModulateAlpha
            },
            color = LumenColors.TextSecondary,
        )
        // The recommendation strip fades as a unit behind the moving dock. Keep
        // its heading separate and let the TV reuse one layer for visible artwork.
        // Release it while browsing the strip so focus shadows are never clipped.
        val artwork = if (cacheRow) {
            var active by remember { mutableStateOf(false) }
            Modifier.onFocusChanged { active = it.hasFocus }.graphicsLayer {
                compositingStrategy = if (active) CompositingStrategy.ModulateAlpha else CompositingStrategy.Offscreen
            }
        } else Modifier
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .then(artwork)
                .then(if (rowFocus != null) Modifier.focusRequester(rowFocus) else Modifier)
                // Entering for the first time starts at the first tile, wherever focus came from.
                .focusRestorer { firstTile },
            contentPadding = PaddingValues(start = LumenDimens.SafeHorizontal, end = LumenDimens.SafeHorizontal, top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(LumenDimens.TileSpacing),
        ) {
            itemsIndexed(items) { index, item ->
                val requester = if (index == 0) firstTile else tileFocus?.invoke(index)
                UpNextTile(
                    item,
                    appName(item.packageName),
                    onOptions,
                    onItemFocused,
                    (if (requester != null) Modifier.focusRequester(requester) else Modifier)
                        .then(if (canFocus == null) Modifier else Modifier.focusProperties { this.canFocus = canFocus() }),
                    tileWidth,
                    tileHeight,
                    focusScale,
                    cacheArtwork = !cacheRow,
                )
            }
        }
    }
}

/**
 * A program tile with its title under it while focused, and under that where the user is in it. A new
 * episode says so on the tile, as it has no progress to show.
 */
@Composable
private fun UpNextTile(
    item: UpNextItem,
    appName: String?,
    onOptions: (UpNextItem, Rect) -> Unit,
    onFocused: (UpNextItem) -> Unit,
    focusModifier: Modifier,
    width: Dp,
    height: Dp,
    focusScale: Float,
    cacheArtwork: Boolean,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val art = remember(item.thumbnail) { item.thumbnail.asImageBitmap() }
    val bounds = remember { TileBounds() }
    var focused by remember { mutableStateOf(false) }
    // A provider can replace the focused slot without a new focus event.
    // Keep the stage in sync with what Select will open.
    if (focused) LaunchedEffect(item) { onFocused(item) }
    // Clear the outgoing caption quickly so only one title reads as selected.
    // The incoming text settles with the tile, without changing row height.
    val labelAlpha by animateFloatAsState(
        if (focused) 1f else 0f,
        tween(if (focused) 175 else 95),
        label = "upNextLabel",
    )
    // Keep the measured title while this item remains in the lazy row. Moving
    // back up from the grid can then reveal it without rebuilding two text nodes.
    var wasFocused by remember(item.thumbnail, item.title) { mutableStateOf(false) }
    Column(Modifier.width(width)) {
        AppTile(
            label = remember(item, appName) {
                listOfNotNull(item.title, appName, item.detail).joinToString(", ")
            },
            playbackProgress = item.progress,
            art = art,
            onClick = {
                val r = bounds.inWindow()
                // The program grows out of its tile, like an app from the dock.
                val zoom = ActivityOptions.makeScaleUpAnimation(view, r.left.toInt(), r.top.toInt(), r.width.toInt(), r.height.toInt())
                if (!openUpNext(context, item, zoom.toBundle())) {
                    Toast.makeText(context, "Couldn’t open this program", Toast.LENGTH_SHORT).show()
                }
            },
            onLongClick = { onOptions(item, bounds.inWindow()) },
            width = width,
            height = height,
            showLabel = false,
            cacheArtwork = cacheArtwork,
            focusScale = focusScale,
            badge = item.badge,
            tileModifier = focusModifier
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) wasFocused = true
                }
                .then(bounds.modifier),
        )
        // Room for both lines is always kept, so the row doesn't jump as focus arrives. Clears the focused tile's growth.
        Column(
            Modifier.padding(top = 12.dp).height(ProgramLabelHeight)
                .then(if (focused) Modifier else Modifier.clearAndSetSemantics {})
                .graphicsLayer {
                    alpha = labelAlpha
                    translationY = (1f - labelAlpha) * 3.dp.toPx()
                    // The two lines don't overlap, so the fade needs no offscreen pass.
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                },
        ) {
            if (wasFocused || focused) {
                // Keep the measured, ellipsized caption through quick moves. Only a settled
                // tile installs the marquee, which scrolls only when the text overflows.
                var clipped by remember(item.title, width) { mutableStateOf(false) }
                var reveal by remember(item.title, width, focused) { mutableStateOf(false) }
                if (focused && clipped) LaunchedEffect(item.title, width) {
                    delay(1100)
                    reveal = true
                }
                BasicText(
                    text = item.title,
                    style = LumenType.Body.copy(color = LumenColors.TextPrimary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { if (!reveal) clipped = it.isLineEllipsized(0) },
                    modifier = if (reveal) Modifier.basicMarquee(
                        iterations = 2, initialDelayMillis = 0, velocity = 34.dp,
                    ) else Modifier,
                )
                ProgramDetail(appName, item.detail, width)
            }
        }
    }
}

/** Give episode and remaining time priority over an unusually long app name. */
@Composable
private fun ProgramDetail(appName: String?, detail: String?, width: Dp) {
    if (appName == null || detail == null) {
        val text = detail ?: appName ?: return
        LumenText(text, LumenType.Caption, color = LumenColors.TextSecondary, maxLines = 1)
        return
    }
    Row {
        LumenText(appName, LumenType.Caption, Modifier.weight(1f, fill = false), LumenColors.TextSecondary, maxLines = 1)
        LumenText(
            " · $detail", LumenType.Caption, Modifier.widthIn(max = width * 0.8f),
            color = LumenColors.TextSecondary, maxLines = 1,
        )
    }
}

private const val PROGRAM_FOCUS_SCALE = 1.08f
private val ProgramLabelHeight = 36.dp
