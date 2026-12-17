package app.lumen.feature.home

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first

private const val SETTLE_TIMEOUT_MS = 1_000L
/** How long focus waits for the tile it was sent to: a moved app's comes once the move is saved, well within this. */
private const val ARRIVAL_TIMEOUT_MS = 2_000L
internal const val SETTINGS_FOCUS_KEY = "settings"

/**
 * Where focus goes when the screen changes under it: at start, after an app moves or a program leaves a
 * row, when the tile with focus goes, back to the dock, and on Home. Also opens Control Center when Home is held.
 */
@Composable
internal fun HomeFocusEffects(
    ui: HomeScreenState,
    state: HomeUiState,
    viewModel: HomeViewModel,
    shelfDock: List<HomeItem>,
    folderIsOpen: Boolean,
    homePresses: Flow<Unit>,
    controlCenterRequests: MutableSharedFlow<Unit>,
    drop: () -> Unit,
) {
    val windowInfo = LocalWindowInfo.current
    val editor = ui.editor
    // Hand back to the saved arrangement once it matches what was dropped; give up after a moment
    // in case it never will (an app was uninstalled meanwhile, say).
    LaunchedEffect(editor.settling, shelfDock, state.grid) {
        if (!editor.settling) return@LaunchedEffect
        if (editor.matches(shelfDock, state.grid)) editor.settled() else {
            delay(SETTLE_TIMEOUT_MS)
            editor.settled()
        }
    }

    // Focus starts back where the user left off, as on returning from Settings, or else on the first tile.
    var startedFocus by remember { mutableStateOf(false) }
    LaunchedEffect(state.loading) {
        if (state.loading || startedFocus) return@LaunchedEffect
        startedFocus = true
        ui.pendingFocus = startingSpot(viewModel.lastFocusKey, shelfDock, state.grid)
    }

    // Focus goes to the tile it was sent to as soon as that's on screen. It waits for an open folder to
    // close first, as the folder's window would otherwise take focus back.
    LaunchedEffect(ui.pendingFocus, folderIsOpen) {
        val spot = ui.pendingFocus?.takeUnless { folderIsOpen } ?: return@LaunchedEffect
        // Scrolled far enough away, the dock has to come back to take focus.
        if (spot.place == TilePlace.TopRow) ui.browsingBelow = false
        val arrived = ui.tiles.focusWhenShown(spot, ARRIVAL_TIMEOUT_MS)
        ui.pendingFocus = null
        if (!arrived) ui.returnToDock()
    }

    // The tile with focus went (an app uninstalled, the last program in a row finished) and took focus
    // with it. Back to the top row, unless focus is already on its way somewhere.
    var hadFocus by remember { mutableStateOf(false) }
    LaunchedEffect(ui.hasFocus) {
        if (ui.hasFocus) hadFocus = true else if (hadFocus && ui.pendingFocus == null) ui.returnToDock()
    }

    // Home pressed while already home: back to the top, like tvOS. Anything open closes first, as each has
    // a window of its own that would keep Atrium's from getting focus back.
    LaunchedEffect(homePresses) {
        homePresses.collect {
            if (ui.closeForHome(drop)) return@collect
            awaitWindowFocus(windowInfo)
            ui.focusFirstApp()
        }
    }

    // Home held down, through the Home Button service. Replayed to whichever home screen comes next, so it's cleared once seen.
    LaunchedEffect(controlCenterRequests) {
        controlCenterRequests.collect {
            ui.controlCenterOpen = true
            @OptIn(ExperimentalCoroutinesApi::class)
            controlCenterRequests.resetReplayCache()
        }
    }

    LaunchedEffect(ui.browsingBelow) {
        if (ui.browsingBelow) return@LaunchedEffect
        // In step with the rows sliding down, where it can be: a scroll of its own pace would have the dock overshoot and settle.
        val list = ui.listState
        if (list.firstVisibleItemIndex == 0) list.animateScrollBy(-list.firstVisibleItemScrollOffset.toFloat(), BrowseSpec) else list.animateScrollToItem(0)
        val owed = ui.dockFocusOwed ?: return@LaunchedEffect
        ui.dockFocusOwed = null
        awaitWindowFocus(windowInfo)
        when (owed) {
            DockFocus.FirstApp -> ui.focusFirstApp()
            DockFocus.LastApp -> ui.focusDock()
        }
    }
}

/** Where focus starts: on the tile [lastFocusKey] names if it's still there, or else the first. */
private fun startingSpot(lastFocusKey: String?, dock: List<HomeItem>, grid: List<HomeItem>): TileSpot {
    if (lastFocusKey == SETTINGS_FOCUS_KEY) return SettingsSpot
    if (lastFocusKey != null) {
        if (dock.any { it.key == lastFocusKey }) return TileSpot(lastFocusKey, TilePlace.TopRow)
        if (grid.any { it.key == lastFocusKey }) return TileSpot(lastFocusKey, TilePlace.Grid)
    }
    return dock.firstOrNull()?.let { TileSpot(it.key, TilePlace.TopRow) }
        ?: grid.firstOrNull()?.let { TileSpot(it.key, TilePlace.Grid) }
        ?: SettingsSpot
}

/**
 * Waits until Atrium's window has focus, and a frame more. Home passes through Google TV's home for a
 * moment, and once the window has focus back Android returns focus to where it was in it, which would undo
 * a move made before then.
 */
private suspend fun awaitWindowFocus(windowInfo: WindowInfo) {
    snapshotFlow { windowInfo.isWindowFocused }.first { it }
    withFrameNanos { }
}
