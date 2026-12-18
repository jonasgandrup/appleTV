package app.lumen.feature.home

import android.app.ActivityOptions
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lumen.core.apps.UpNextItem
import app.lumen.core.apps.openUpNext
import app.lumen.core.designsystem.AppTile
import app.lumen.core.designsystem.LumenColors
import app.lumen.core.designsystem.LumenDimens
import app.lumen.core.designsystem.LumenText
import app.lumen.core.designsystem.LumenType

/**
 * A row of wide 16:9 program tiles under a small heading, running off the right edge when there are
 * more, modeled on Continue Watching in Apple's TV app. Tiles show how far along each program is,
 * and their title, episode and time left only while focused, after the name [appName] gives their
 * app when the row mixes apps. Holding select on a tile asks for [onOptions], with its bounds in the
 * window to anchor a menu to. [firstTile] takes focus when something enters the row for the first
 * time, or once the tile last focused there has gone. [onItemFocused] hears which tile has focus, and
 * [tileModifier] is added to each tile's own. [headingAlpha] is read while drawing, so it can animate
 * without recomposing the row.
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
    tileModifier: (UpNextItem) -> Modifier = { Modifier },
    headingAlpha: () -> Float = { 1f },
    tileWidth: Dp = LumenDimens.ProgramTileWidth,
    tileHeight: Dp = LumenDimens.ProgramTileHeight,
    focusScale: Float = PROGRAM_FOCUS_SCALE,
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
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                // Entering for the first time starts at the first tile, wherever focus came from.
                .focusRestorer(firstTile),
            contentPadding = PaddingValues(start = LumenDimens.SafeHorizontal, end = LumenDimens.SafeHorizontal, top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(LumenDimens.TileSpacing),
        ) {
            // Keyed by program, so focus stays on the one it was on when the row changes around it, as
            // when something new comes in at the front of Continue Watching.
            itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                UpNextTile(
                    item,
                    appName(item.packageName),
                    onOptions,
                    onItemFocused,
                    (if (index == 0) Modifier.focusRequester(firstTile) else Modifier).then(tileModifier(item)),
                    tileWidth,
                    tileHeight,
                    focusScale,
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
// Its one modifier goes to the tile inside, where focus lands, as AppTile's tileModifier does, not to the column around it.
@Suppress("ModifierParameter")
private fun UpNextTile(
    item: UpNextItem,
    appName: String?,
    onOptions: (UpNextItem, Rect) -> Unit,
    onFocused: (UpNextItem) -> Unit,
    tileModifier: Modifier,
    width: Dp,
    height: Dp,
    focusScale: Float,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val art = remember(item.thumbnail) { item.thumbnail.asImageBitmap() }
    val bounds = remember { TileBounds() }
    var focused by remember { mutableStateOf(false) }
    // Timed like a tile's own label, so the text arrives with the tile's growth.
    val labelAlpha by animateFloatAsState(if (focused) 1f else 0f, tween(220), label = "upNextLabel")
    Column(Modifier.width(width)) {
        AppTile(
            label = item.title,
            art = art,
            onClick = {
                val r = bounds.inWindow()
                // The program grows out of its tile, like an app from the dock.
                val zoom = ActivityOptions.makeScaleUpAnimation(view, r.left.toInt(), r.top.toInt(), r.width.toInt(), r.height.toInt())
                openUpNext(context, item, zoom.toBundle())
            },
            onLongClick = { onOptions(item, bounds.inWindow()) },
            width = width,
            height = height,
            showLabel = false,
            focusScale = focusScale,
            badge = item.badge,
            progress = item.progress,
            tileModifier = tileModifier
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) onFocused(item)
                }
                .then(bounds.modifier),
        )
        // Room for both lines is always kept, so the row doesn't jump as focus arrives. Clears the focused tile's growth.
        Column(
            Modifier.padding(top = 12.dp).height(ProgramLabelHeight).graphicsLayer {
                alpha = labelAlpha
                // The two lines don't overlap, so fading each in place looks the same, without an offscreen pass.
                compositingStrategy = CompositingStrategy.ModulateAlpha
            },
        ) {
            LumenText(item.title, LumenType.Body, maxLines = 1)
            listOfNotNull(appName, item.detail).joinToString(" · ").ifEmpty { null }?.let {
                LumenText(it, LumenType.Caption, color = LumenColors.TextSecondary, maxLines = 1)
            }
        }
    }
}

private const val PROGRAM_FOCUS_SCALE = 1.08f
private val ProgramLabelHeight = 36.dp
