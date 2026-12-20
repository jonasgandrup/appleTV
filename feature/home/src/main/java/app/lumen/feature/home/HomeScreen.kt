package app.lumen.feature.home

import android.graphics.Bitmap
import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lumen.core.apps.AppInfo
import app.lumen.core.apps.ShelfArt
import app.lumen.core.apps.UpNextItem
import app.lumen.core.designsystem.LiveFrost
import app.lumen.core.designsystem.LocalGlassBackdrop
import app.lumen.core.designsystem.LocalLiveFrost
import app.lumen.core.designsystem.LocalUiSounds
import app.lumen.core.designsystem.LumenColors
import app.lumen.core.designsystem.LumenDimens
import app.lumen.core.designsystem.LumenText
import app.lumen.core.designsystem.LumenType
import app.lumen.core.designsystem.liquidGlass
import app.lumen.core.designsystem.rememberFrostedWallpaper
import app.lumen.core.settings.Wallpaper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/** The dock, plus a peek of what's below it, as on tvOS, where the tops of the next row hint at more. */
private val ShelfAreaHeight = LumenDimens.TileHeight + LumenDimens.DockInset * 2 + 36.dp
/** Lifts Continue Watching at rest, into the room its heading leaves while hidden, so its tiles' tops show. */
private val ContinuePeekLift = 15.dp
/** Drops it a little once browsing, for air between the dock and its heading. */
private val ContinueBrowseDrop = 10.dp

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    homePresses: Flow<Unit>,
    panelRequests: MutableSharedFlow<HomePanel>,
    /** Given the Settings tile's bounds in the window, for Settings to grow out of. */
    onOpenSettings: (Rect) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val ui = rememberHomeScreenState()
    ReportDrawnWhen { ui.initialFocusDone }
    // Never compose a false empty shelf, grid or default wallpaper during the first scan.
    if (state.loading) {
        Box(Modifier.fillMaxSize().background(LumenColors.Background))
        return
    }
    val context = LocalContext.current
    val sounds = LocalUiSounds.current
    val editor = ui.editor
    val device = rememberDeviceSnapshot(context)
    val continueWatching by viewModel.continueWatching.collectAsStateWithLifecycle()

    // The hero follows focus, falling back to the first pinned app (and dropping apps that were
    // hidden or uninstalled since they were focused).
    val focused = remember {
        derivedStateOf {
            ui.focusedApp.value?.let { f -> state.appByPackage[f.packageName] }
                ?: state.favorites.firstOrNull()
                ?: state.allApps.firstOrNull()
        }
    }
    // A cached backdrop can start with the tile lift. Only cache misses
    // and provider reads need to wait for focus to settle.
    val shelfArt = rememberShelfArt(focused, state.settings.ambientBackdrop, state.settings.removedPrograms, viewModel, ui)
    // The focused app's own art, once it has arrived; the last app's stays out of it until then.
    val heroArt = remember { derivedStateOf { shelfArt.value?.takeIf { it.packageName == focused.value?.packageName } } }
    // An app with only thumbnails lights the stage with the one in focus, or else its first.
    val stageGlow = remember {
        derivedStateOf {
            val items = heroArt.value?.recommendations.orEmpty()
            (ui.focusedRecommendation.value?.takeIf { it in items } ?: items.firstOrNull())?.glow
        }
    }

    // While an app is being moved, the editor's arrangement shows instead of the saved one.
    val dock = if (editor.active) editor.dock.filterIsInstance<HomeItem.App>().map { it.app } else state.favorites
    val gridItems = if (editor.active) editor.grid else state.grid
    // One continuous grid below the shelf, ending with Settings, like tvOS.
    val gridTiles = remember(gridItems) {
        gridItems.map { item ->
            when (item) {
                is HomeItem.App -> GridTile.App(item)
                is HomeItem.Folder -> GridTile.Folder(item)
            }
        } + GridTile.Settings
    }
    val shelfDock = remember(state.favorites) { state.favorites.map(HomeItem::App) }
    val openFolder = ui.openFolderId?.let { id -> state.grid.filterIsInstance<HomeItem.Folder>().firstOrNull { it.folder.id == id } }

    // Only the dock lights the stage, as only the top row has a Top Shelf on tvOS; the grid
    // keeps it steady instead of flashing a new color on every tile.
    val dockActions = remember(viewModel) {
        TileActions(
            onLaunch = viewModel::launch,
            onOptions = { app, bounds -> ui.optionsFor = app to bounds },
            onFocused = {
                ui.focusedApp.value = it
                viewModel.lastFocusKey = it.packageName
            },
            focusFor = ui::focusFor,
        )
    }
    val gridActions = remember(dockActions) {
        TileActions(
            onLaunch = dockActions.onLaunch,
            onOptions = dockActions.onOptions,
            onFocused = { viewModel.lastFocusKey = it.packageName },
            focusFor = dockActions.focusFor,
            onOpenFolder = { ui.openFolderId = it.folder.id },
            onFolderOptions = { folder, bounds -> ui.folderOptionsFor = folder to bounds },
            onFolderFocused = { viewModel.lastFocusKey = it.key },
        )
    }
    // Inside a folder, opening an app also closes the folder.
    val folderActions = remember(dockActions) {
        TileActions(
            onLaunch = { app, options ->
                ui.openFolderId = null
                dockActions.onLaunch(app, options)
            },
            onOptions = dockActions.onOptions,
            onFocused = {},
            focusFor = dockActions.focusFor,
        )
    }

    fun dropLifted() {
        val (newDock, newGrid) = editor.drop()
        viewModel.saveArrangement(newDock, newGrid)
    }

    ContinueWatchingRefresh(viewModel, state.allApps, state.settings.removedPrograms, ui)
    ShelfPrefetch(viewModel, ui, state.favorites, enabled = state.settings.ambientBackdrop)
    HomeFocusEffects(
        ui = ui,
        state = state,
        viewModel = viewModel,
        shelfDock = shelfDock,
        folderIsOpen = openFolder != null,
        continueWatching = continueWatching,
        homePresses = homePresses,
        panelRequests = panelRequests,
        drop = ::dropLifted,
    )

    CompositionLocalProvider(
        LocalGlassBackdrop provides rememberFrostedWallpaper(state.settings.wallpaper),
        LocalLiveFrost provides ui.liveFrost,
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .onPreviewKeyEvent { event ->
                    ui.onKey(event, sounds = sounds, drop = ::dropLifted)
                },
        ) {
            // The stage above the dock, a fixed size: the rows slide up over it rather than it shrinking, so
            // nothing has to be laid out again on every frame of the move. Everything that moves with the rows
            // reads this one animation, so they all move as one.
            val availableWidth = constraints.maxWidth
            val stageHeight = maxHeight - ShelfAreaHeight - LumenDimens.SafeVertical
            val motion = ui.motion
            AnimateBrowse(ui)
            val below = motion.position
            val stageAlpha = motion.stage
            // Prepare the shelf as soon as focus returns, before the first visible
            // fade frame. On the way down it stays placed through the last frame.
            val placeStage = remember(ui) { derivedStateOf { !ui.browsingBelow || stageAlpha.value > 0f } }

            // The first Home frame needs every visible tile and a focus
            // target, but no grid labels or clock glass. In particular, avoid
            // compiling the clock's temporary edge shader over a blank stage.
            // Restore the full layout immediately on a return from Settings.
            val startOnDock = remember(ui) {
                dock.isNotEmpty() && !ui.browsingBelow && ui.openFolderId == null && viewModel.lastFocusKey == null
            }
            val details by produceState(!startOnDock, ui) {
                if (startOnDock) {
                    repeat(2) { withFrameNanos { } }
                    value = true
                }
            }

            StageBackdrop(
                hero = focused,
                wallpaper = state.settings.wallpaper,
                ambient = state.settings.ambientBackdrop && !state.settings.performanceMode,
                glow = stageGlow,
                below = below,
                frost = ui.liveFrost,
            )

            Box(Modifier.fillMaxSize()) {
                StageTitle(
                    focused = focused,
                    shelfArt = heroArt,
                    previewNeighbors = viewModel.previewNeighbors,
                    onProgramOptions = { item, bounds -> ui.programOptionsFor = ProgramOptions(item, bounds, removable = false) },
                    onRecommendationFocused = { ui.focusedRecommendation.value = it },
                    modifier = Modifier.fillMaxWidth().height(stageHeight)
                        .stageVisibility(stageAlpha, placeStage, hidden = editor.editing),
                )

                // Three sections, all already measured together on a TV. Keep the dock
                // and program row attached so scrolling never has to rebuild them.
                Column(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer { translationY = (1f - below.value) * stageHeight.toPx() }
                        .homeScroll(ui, hasContinue = continueWatching.isNotEmpty() && !editor.active)
                        .padding(top = LumenDimens.SafeVertical, bottom = GridBottomPadding),
                ) {
                    if (dock.isEmpty()) {
                        EmptyShelf()
                    } else {
                        AppRow(
                            apps = dock,
                            actions = dockActions,
                            performanceMode = state.settings.performanceMode,
                            availableWidth = availableWidth,
                            lifted = (editor.lifted as? HomeItem.App)?.app,
                            firstTileFocus = ui.firstFocus,
                            modifier = Modifier
                                .onFocusChanged {
                                    ui.dockHasFocus = it.hasFocus
                                    if (it.hasFocus) ui.browsingBelow = false
                                }
                                // Fades as it scrolls under the top edge, rather than leaving a strip of empty glass there.
                                // Each piece faded in place, sparing the GPU an offscreen copy of the whole row on every frame of a scroll.
                                .graphicsLayer {
                                    val hidden = (ui.scroll.value - LumenDimens.SafeVertical.toPx()) / size.height
                                    alpha = ((0.55f - hidden) / 0.35f).coerceIn(0f, 1f)
                                    compositingStrategy = CompositingStrategy.ModulateAlpha
                                },
                        )
                    }
                    if (continueWatching.isNotEmpty() && !editor.active) {
                        UpNextRow(
                            items = continueWatching,
                            heading = "Continue Watching",
                            firstTile = ui.continueTile(0),
                            tileFocus = ui::continueTile,
                            rowFocus = ui.continueRow,
                            onOptions = { item, bounds -> ui.programOptionsFor = ProgramOptions(item, bounds, removable = true) },
                            appName = { pkg -> state.appByPackage[pkg]?.label },
                            headingAlpha = { below.value },
                            modifier = Modifier
                                .graphicsLayer { translationY = below.value * ContinueBrowseDrop.toPx() - (1f - below.value) * ContinuePeekLift.toPx() }
                                .padding(top = 4.dp, bottom = 4.dp)
                                .onFocusChanged {
                                    ui.continueHasFocus = it.hasFocus
                                    if (it.hasFocus) ui.browsingBelow = true
                                },
                        )
                    }
                    AppGrid(
                        tiles = gridTiles,
                        above = ui.continueRow.takeIf { continueWatching.isNotEmpty() && !editor.active },
                        scroll = if (editor.active) null else ui.scroll,
                        actions = gridActions,
                        onOpenSettings = { tile ->
                            viewModel.lastFocusKey = SETTINGS_FOCUS_KEY
                            onOpenSettings(tile)
                        },
                        lifted = editor.lifted,
                        firstTileFocus = if (dock.isEmpty()) ui.firstFocus else null,
                        settingsFocus = ui.settingsFocus,
                        deferLowerRows = !details && dock.isNotEmpty() && !editor.active,
                        modifier = Modifier.onFocusChanged { if (it.hasFocus) ui.browsingBelow = true },
                    )
                }
            }

            // The top-right corner, on the stage only: the clock opens Control Center. Settings is a tile at the grid's end, as on tvOS.
            if (state.settings.showClock && details) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = LumenDimens.SafeVertical, end = LumenDimens.SafeHorizontal)
                        .stageVisibility(stageAlpha, placeStage)
                        .graphicsLayer { alpha = if (ui.controlCenterOpen) 0f else 1f },
                ) {
                    HomeClock(device, onClick = { ui.controlCenterOpen = true })
                }
            }

            if (editor.editing) {
                LumenText(
                    "Move the app with the remote, then press Select to save",
                    LumenType.Body,
                    // The stage has room at the top; over the grid, the dock is there instead.
                    modifier = Modifier
                        .align(if (ui.browsingBelow) Alignment.BottomCenter else Alignment.TopCenter)
                        .padding(vertical = LumenDimens.SafeVertical)
                        .liquidGlass(LumenDimens.CapsuleCorner, tint = LumenColors.GlassTintDim)
                        .padding(horizontal = 16.dp, vertical = 7.dp),
                )
            }

            HomeOverlays(ui, state, viewModel, device, openFolder, folderActions, shelfDock)
        }
    }
}

/** [Backdrop] lit by the [hero]; reading it here keeps focus changes from recomposing the screen. */
@Composable
private fun StageBackdrop(
    hero: State<AppInfo?>,
    wallpaper: Wallpaper,
    ambient: Boolean,
    glow: State<Bitmap?>,
    below: State<Float>,
    frost: LiveFrost,
) {
    Backdrop(
        wallpaper = wallpaper,
        app = if (ambient) hero.value else null,
        glow = if (ambient) glow.value else null,
        below = below,
        frost = frost,
    )
}

@Composable
private fun StageTitle(
    focused: State<AppInfo?>,
    shelfArt: State<ShelfArt?>,
    previewNeighbors: Int,
    onProgramOptions: (UpNextItem, Rect) -> Unit,
    onRecommendationFocused: (UpNextItem) -> Unit,
    modifier: Modifier,
) {
    Hero(
        focused = focused,
        shelfArt = shelfArt.value,
        previewNeighbors = previewNeighbors,
        onProgramOptions = onProgramOptions,
        onRecommendationFocused = onRecommendationFocused,
        modifier = modifier,
    )
}

@Composable
private fun EmptyShelf() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(120.dp)
            .padding(horizontal = LumenDimens.SafeHorizontal),
        contentAlignment = Alignment.CenterStart,
    ) {
        LumenText(
            "Your top row is empty. Hold Select on an app below, then choose Move to and Top Row.",
            LumenType.Body,
            color = LumenColors.TextSecondary,
        )
    }
}
