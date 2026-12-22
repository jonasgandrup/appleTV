package app.lumen.feature.home

import android.app.ActivityOptions
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.core.content.ContextCompat
import app.lumen.core.apps.AppInfo
import app.lumen.core.designsystem.AppTile
import app.lumen.core.designsystem.LumenColors
import app.lumen.core.designsystem.LumenDimens
import app.lumen.core.designsystem.liquidGlass
import kotlinx.coroutines.launch

/** Room above and below grid tiles for the focus scale and label, keeping tvOS's 50 dp between rows. */
private val RowVerticalPadding = 12.dp
internal val GridBottomPadding = 48.dp

internal class TileActions(
    /** Opens the app; the bundle carries the zoom-from-tile launch animation. */
    val onLaunch: (AppInfo, Bundle?) -> Unit,
    /** Hold on a tile; [Rect] is the tile's bounds in the window, for anchoring the menu beside it. */
    val onOptions: (AppInfo, Rect) -> Unit,
    val onFocused: (AppInfo) -> Unit,
    /** One requester per home screen item, so focus can follow one that moved in Edit Home Screen. */
    val focusFor: (String) -> FocusRequester,
    val onOpenFolder: (HomeItem.Folder) -> Unit = {},
    /** Hold on a folder; [Rect] is its bounds in the window. */
    val onFolderOptions: (HomeItem.Folder, Rect) -> Unit = { _, _ -> },
    val onFolderFocused: (HomeItem.Folder) -> Unit = {},
)

/** How far the dock's glass reaches past the tiles on each side. */
private val ShelfGlassOutset = 20.dp

/**
 * The dock: tvOS's top row on a sheet of clear glass, remembering its focused tile when you come back
 * to it. The tiles stay aligned with the grid below, and slide aside when an app is moved among
 * them. No names here, as on tvOS: the art says which app it is, and the stage above belongs to
 * what's in it.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun AppRow(
    apps: List<AppInfo>,
    actions: TileActions,
    performanceMode: Boolean,
    availableWidth: Int,
    rowFocus: FocusRequester,
    nextRow: FocusRequester?,
    modifier: Modifier = Modifier,
    lifted: AppInfo? = null,
    firstTileFocus: FocusRequester? = null,
) {
    // The glass is as wide as the tiles on it: a full row fills the screen's width, as on tvOS, and a short
    // one isn't left with a stretch of empty glass beside it. It follows as apps are moved in and out.
    val tiles = apps.size.coerceIn(1, LumenDimens.TilesPerRow)
    val fits = with(LocalDensity.current) {
        dockFits(
            apps.size, availableWidth, LumenDimens.TileWidth.roundToPx(),
            LumenDimens.TileSpacing.roundToPx(), LumenDimens.SafeHorizontal.roundToPx(),
        )
    }
    val glassWidth by animateDpAsState(
        LumenDimens.TileWidth * tiles + LumenDimens.TileSpacing * (tiles - 1) + ShelfGlassOutset * 2,
        spring(dampingRatio = 1f, stiffness = Spring.StiffnessMediumLow),
        label = "dockGlass",
    )
    Box(modifier.fillMaxWidth()) {
        // Separate from the row, which runs the full width of the screen so it can't cut off a focused tile's shadow.
        Spacer(
            Modifier
                .matchParentSize()
                .padding(horizontal = LumenDimens.SafeHorizontal - ShelfGlassOutset)
                .wrapContentWidth(Alignment.Start)
                .width(glassWidth)
                // The lens samples a new position during each move. Record
                // only the glass again, independently of the app row.
                .graphicsLayer()
                .then(if (performanceMode) {
                    val shape = RoundedCornerShape(LumenDimens.GlassCorner)
                    Modifier.background(Color.White.copy(alpha = 0.10f), shape)
                        .border(1.dp, Color.White.copy(alpha = 0.18f), shape)
                } else Modifier.liquidGlass(LumenDimens.GlassCorner, tint = LumenColors.GlassTintClear, clear = true)),
        )
        val inset = PaddingValues(horizontal = LumenDimens.SafeHorizontal, vertical = LumenDimens.DockInset)
        val spacing = Arrangement.spacedBy(LumenDimens.TileSpacing)
        // Cross the boundary through each group's restorer, even while the
        // rows are moving and their screen positions are changing.
        val row = Modifier.fillMaxWidth().focusRequester(rowFocus).focusRestorer()
        if (fits) {
            // A TV dock usually has all six tiles on screen. Avoid a lazy
            // subcomposition, prefetch and horizontal scrolling in that case.
            Row(row.focusGroup().padding(inset), horizontalArrangement = spacing) {
                apps.forEachIndexed { index, app ->
                    key(app.packageName) {
                        val tile = if (index == 0 && firstTileFocus != null) {
                            Modifier.focusRequester(firstTileFocus)
                        } else Modifier
                        LauncherTile(
                            app, actions, lifted?.packageName == app.packageName, TilePlacement,
                            tile.focusProperties {
                                if (nextRow != null) down = nextRow
                                apps.getOrNull(index - 1)?.let { start = actions.focusFor(it.packageName) }
                                apps.getOrNull(index + 1)?.let { end = actions.focusFor(it.packageName) }
                            },
                            showLabel = false,
                        )
                    }
                }
            }
        } else {
            // Keep lazy focus search when a neighbor may still be off screen.
            LazyRow(row, contentPadding = inset, horizontalArrangement = spacing) {
                itemsIndexed(apps, key = { _, app -> app.packageName }) { index, app ->
                    val tile = if (index == 0 && firstTileFocus != null) {
                        Modifier.focusRequester(firstTileFocus)
                    } else Modifier
                    LauncherTile(
                        app, actions, lifted?.packageName == app.packageName,
                        Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = TileSlide),
                        if (nextRow == null) tile else tile.focusProperties { down = nextRow },
                        showLabel = false,
                    )
                }
            }
        }
    }
}

/** Measure in pixels because Compose rounds each tile and gap separately. */
internal fun dockFits(count: Int, width: Int, tile: Int, gap: Int, inset: Int): Boolean =
    count > 0 && width >= count * tile + (count - 1) * gap + 2 * inset

/** A tile in the home grid: an app, a folder, or the Settings tile that ends the grid, as on tvOS. */
internal sealed interface GridTile {
    val key: Any

    data class App(val item: HomeItem.App) : GridTile {
        override val key get() = item.key
    }

    data class Folder(val item: HomeItem.Folder) : GridTile {
        override val key get() = item.key
    }

    data object Settings : GridTile {
        override val key get() = "settings"
    }
}

private fun GridTile.requester(actions: TileActions, settings: FocusRequester?): FocusRequester? =
    when (this) {
        is GridTile.App -> actions.focusFor(item.key)
        is GridTile.Folder -> actions.focusFor(item.key)
        GridTile.Settings -> settings
    }

/**
 * The grid below the dock, in rows of [LumenDimens.TilesPerRow]. One layout rather than a row per
 * line, so a tile keeps its identity when it moves to another line and can slide there.
 */
@Composable
internal fun AppGrid(
    tiles: List<GridTile>,
    actions: TileActions,
    /** Given the Settings tile's bounds in the window, for Settings to grow out of. */
    onOpenSettings: (Rect) -> Unit,
    modifier: Modifier = Modifier,
    lifted: HomeItem? = null,
    firstTileFocus: FocusRequester? = null,
    settingsFocus: FocusRequester? = null,
    deferLowerRows: Boolean = false,
    scroll: HomeScroll? = null,
    above: FocusRequester? = null,
) {
    // When launching on the dock only the first grid row can be visible or
    // receive the first Down. Leave the first focus frame to the dock
    // before composing the lower rows. Restored positions, folders and
    // launches into an empty dock need all rows at once.
    val visibleTiles = if (deferLowerRows) tiles.take(LumenDimens.TilesPerRow) else tiles
    val columns = LumenDimens.TilesPerRow
    val rows = (visibleTiles.size + columns - 1) / columns
    val bottom = with(LocalDensity.current) { GridBottomPadding.roundToPx() }
    var stride by remember { mutableIntStateOf(0) }
    // Preserve placement and focus even for distant tiles. Only invalidate
    // drawing when an entire row enters or leaves the buffered viewport.
    val drawnRows = remember(scroll, rows, bottom) {
        derivedStateOf(structuralEqualityPolicy()) { scroll?.gridRows(rows, stride, bottom) ?: (0 until rows) }
    }
    Layout(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = LumenDimens.SafeHorizontal, vertical = RowVerticalPadding),
        content = {
            visibleTiles.forEachIndexed { index, tile ->
                key(tile.key) {
                    // Return through the row's focus restorer, including when
                    // the most recently viewed program isn't the first one.
                    val entry = if (index == 0 && firstTileFocus != null) {
                        Modifier.focusRequester(firstTileFocus)
                    } else Modifier
                    // Avoid searching every placed tile when the neighbor
                    // is known. Grid columns are placed in physical X order.
                    // Let Compose handle short last rows, dock restoration
                    // and the editor, where tiles can be between positions.
                    val navigation = if (scroll != null) {
                        entry.focusProperties {
                            val column = index % columns
                            if (column > 0) {
                                visibleTiles[index - 1].requester(actions, settingsFocus)?.let { left = it }
                            }
                            if (column + 1 < columns) {
                                visibleTiles.getOrNull(index + 1)?.requester(actions, settingsFocus)?.let { right = it }
                            }
                            val upper = visibleTiles.getOrNull(index - columns)
                            val lower = visibleTiles.getOrNull(index + columns)
                            if (upper != null) {
                                upper.requester(actions, settingsFocus)?.let { up = it }
                            } else if (above != null) up = above
                            lower?.requester(actions, settingsFocus)?.let { down = it }
                        }
                    } else entry
                    val placement = if (scroll == null || rows <= 3) TilePlacement else {
                        TilePlacement.drawWithContent {
                            if (index / columns in drawnRows.value) drawContent()
                        }
                    }
                    when (tile) {
                        is GridTile.App -> LauncherTile(
                            app = tile.item.app,
                            actions = actions,
                            lifted = tile.key == lifted?.key,
                            modifier = placement,
                            tileModifier = navigation,
                            showLabel = !deferLowerRows,
                        )
                        is GridTile.Folder -> FolderTile(
                            folder = tile.item,
                            actions = actions,
                            lifted = tile.key == lifted?.key,
                            modifier = placement,
                            tileModifier = navigation,
                        )
                        GridTile.Settings -> SettingsTile(
                            onClick = onOpenSettings,
                            modifier = placement,
                            tileModifier = if (settingsFocus != null) navigation.focusRequester(settingsFocus) else navigation,
                        )
                    }
                }
            }
        },
    ) { measurables, constraints ->
        val step = (LumenDimens.TileWidth + LumenDimens.TileSpacing).roundToPx()
        val rowGap = (RowVerticalPadding * 2).roundToPx()
        val placeables = measurables.map { it.measure(Constraints()) }
        val cellHeight = placeables.maxOfOrNull { it.height } ?: 0
        stride = cellHeight + rowGap
        val height = (rows * cellHeight + (rows - 1) * rowGap).coerceAtLeast(0)
        layout(constraints.maxWidth, height) {
            placeables.forEachIndexed { i, placeable ->
                placeable.place((i % columns) * step, (i / columns) * (cellHeight + rowGap))
            }
        }
    }
}

private val TileSlide = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow, visibilityThreshold = IntOffset.VisibilityThreshold)

/**
 * Slides this element from where it was last placed to where it's placed now, so tiles glide into
 * their new spots when the grid is rearranged instead of jumping.
 */
private object TilePlacement : ModifierNodeElement<TilePlacementNode>() {
    override fun create() = TilePlacementNode()
    override fun update(node: TilePlacementNode) = Unit
    override fun equals(other: Any?) = this === other
    override fun hashCode() = javaClass.hashCode()
}

private class TilePlacementNode : Modifier.Node(), LayoutModifierNode, LayoutAwareModifierNode {
    private var target: IntOffset? = null
    // A scroll moves the entire grid. Only an actual reorder needs an animation.
    private var slide by mutableStateOf<Animatable<IntOffset, AnimationVector2D>?>(null)

    override fun onPlaced(coordinates: LayoutCoordinates) {
        val placed = coordinates.positionInParent().round()
        val previous = target
        target = placed
        if (previous == null || previous == placed) return
        val motion = slide ?: Animatable(IntOffset.Zero, IntOffset.VectorConverter).also { slide = it }
        coroutineScope.launch {
            motion.snapTo(previous - placed + motion.value)
            motion.animateTo(IntOffset.Zero, TileSlide)
        }
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints) =
        measurable.measure(constraints).let { child ->
            layout(child.width, child.height) {
                child.placeRelative(slide?.value ?: IntOffset.Zero)
            }
        }

    override fun onDetach() {
        target = null
        slide = null
    }
}

@Composable
private fun FolderTile(folder: HomeItem.Folder, actions: TileActions, lifted: Boolean, modifier: Modifier, tileModifier: Modifier) {
    val art = remember(folder.apps) { folderArt(folder.apps) }
    val bounds = remember { TileBounds() }
    AppTile(
        label = folder.folder.name,
        art = art,
        onClick = { actions.onOpenFolder(folder) },
        onLongClick = { actions.onFolderOptions(folder, bounds.inWindow()) },
        onFocused = { actions.onFolderFocused(folder) },
        translucent = true,
        lifted = lifted,
        modifier = modifier,
        tileModifier = tileModifier
            .focusRequester(actions.focusFor(folder.key))
            .then(bounds.modifier),
    )
}

/** A pane of tinted glass with miniatures of the folder's first apps on it, as on tvOS. */
private fun folderArt(apps: List<AppInfo>): ImageBitmap {
    val bitmap = Bitmap.createBitmap(SETTINGS_ART_WIDTH, SETTINGS_ART_HEIGHT, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    paint.shader = LinearGradient(0f, 0f, 0f, SETTINGS_ART_HEIGHT.toFloat(), 0x59FFFFFF, 0x1FFFFFFF, Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, SETTINGS_ART_WIDTH.toFloat(), SETTINGS_ART_HEIGHT.toFloat(), paint)
    paint.shader = null
    val gap = SETTINGS_ART_WIDTH * 0.05f
    val width = (SETTINGS_ART_WIDTH - gap * (FOLDER_COLUMNS + 1)) / FOLDER_COLUMNS
    val height = width * LumenDimens.TileHeight.value / LumenDimens.TileWidth.value
    val top = (SETTINGS_ART_HEIGHT - height * FOLDER_ROWS - gap * (FOLDER_ROWS - 1)) / 2
    val corner = width * 0.11f
    apps.take(FOLDER_COLUMNS * FOLDER_ROWS).forEachIndexed { i, app ->
        val left = gap + (i % FOLDER_COLUMNS) * (width + gap)
        val y = top + (i / FOLDER_COLUMNS) * (height + gap)
        val rect = RectF(left, y, left + width, y + height)
        paint.shader = BitmapShader(app.art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(
                Matrix().apply {
                    setScale(width / app.art.width, height / app.art.height)
                    postTranslate(left, y)
                },
            )
        }
        canvas.drawRoundRect(rect, corner, corner, paint)
    }
    return bitmap.asImageBitmap()
}

private const val FOLDER_COLUMNS = 3
private const val FOLDER_ROWS = 2

@Composable
private fun SettingsTile(onClick: (Rect) -> Unit, modifier: Modifier, tileModifier: Modifier) {
    val context = LocalContext.current
    val art = remember { settingsArt(context) }
    val bounds = remember { TileBounds() }
    AppTile(
        label = "Settings",
        art = art,
        onClick = { onClick(bounds.inWindow()) },
        modifier = modifier,
        tileModifier = tileModifier.then(bounds.modifier),
    )
}

/** A dark gear on brushed silver, as tvOS's Settings icon is, at the same size as app tile art. */
private fun settingsArt(context: Context): ImageBitmap {
    val bitmap = Bitmap.createBitmap(SETTINGS_ART_WIDTH, SETTINGS_ART_HEIGHT, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint().apply {
        shader = LinearGradient(0f, 0f, 0f, SETTINGS_ART_HEIGHT.toFloat(), 0xFFDADADF.toInt(), 0xFF9C9CA3.toInt(), Shader.TileMode.CLAMP)
    }
    canvas.drawRect(0f, 0f, SETTINGS_ART_WIDTH.toFloat(), SETTINGS_ART_HEIGHT.toFloat(), paint)
    val gear = checkNotNull(ContextCompat.getDrawable(context, R.drawable.ic_settings_gear)).mutate()
    gear.setTint(0xFF5A5A61.toInt())
    val size = SETTINGS_ART_HEIGHT * 5 / 8
    val left = (SETTINGS_ART_WIDTH - size) / 2
    val top = (SETTINGS_ART_HEIGHT - size) / 2
    gear.setBounds(left, top, left + size, top + size)
    gear.draw(canvas)
    return bitmap.asImageBitmap()
}

private const val SETTINGS_ART_WIDTH = 480
private const val SETTINGS_ART_HEIGHT = 270

@Composable
private fun LauncherTile(app: AppInfo, actions: TileActions, lifted: Boolean, modifier: Modifier, tileModifier: Modifier, showLabel: Boolean = true) {
    val art = remember(app.art) { app.art.asImageBitmap() }
    val view = LocalView.current
    val bounds = remember { TileBounds() }
    AppTile(
        label = app.label,
        art = art,
        onClick = {
            val r = bounds.inWindow()
            // The app's window grows out of the tile, as on tvOS.
            val zoom = ActivityOptions.makeScaleUpAnimation(view, r.left.toInt(), r.top.toInt(), r.width.toInt(), r.height.toInt())
            actions.onLaunch(app, zoom.toBundle())
        },
        onLongClick = { actions.onOptions(app, bounds.inWindow()) },
        onFocused = { actions.onFocused(app) },
        lifted = lifted,
        showLabel = showLabel,
        modifier = modifier,
        tileModifier = tileModifier
            .focusRequester(actions.focusFor(app.packageName))
            .then(bounds.modifier),
    )
}

/**
 * Where a tile is in the window, worked out only when asked, on a click or a hold. A position callback
 * would run for every tile on the screen on every frame of a scroll, for a value that's rarely read.
 */
internal class TileBounds {
    private var coordinates: LayoutCoordinates? = null
    val modifier = Modifier.onPlaced { coordinates = it }

    fun inWindow(): Rect = coordinates?.takeIf { it.isAttached }?.boundsInRoot() ?: Rect.Zero
}
