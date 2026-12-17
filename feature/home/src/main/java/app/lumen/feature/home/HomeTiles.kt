package app.lumen.feature.home

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import app.lumen.core.designsystem.tryRequestFocus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Where on the home screen a tile is. An app moved from the top row to the grid is a new tile in a new place. */
internal enum class TilePlace { TopRow, Grid, Folder, ContinueWatching }

/** A tile where it is: an app's package, a folder's key or a program's id, and its place. */
internal data class TileSpot(val key: String, val place: TilePlace)

/** The Settings tile that ends the grid. */
internal val SettingsSpot = TileSpot(SETTINGS_FOCUS_KEY, TilePlace.Grid)

/**
 * The home screen's tiles as they come and go. Each tile says when it's on screen, so focus can be sent to
 * one the moment it arrives, such as a moved app's tile in its new place, rather than after some number of
 * frames that's usually enough.
 */
@Stable
internal class HomeTiles {
    // Kept for every tile that has been shown, as a tile that comes back is given the same one; there are only
    // ever as many as there are apps, folders and programs.
    private val requesters = HashMap<TileSpot, FocusRequester>()
    private val shown = mutableStateSetOf<TileSpot>()

    fun focusFor(spot: TileSpot): FocusRequester = requesters.getOrPut(spot) { FocusRequester() }

    /**
     * Waits for [spot]'s tile to be on screen, then moves focus to it. False if it didn't arrive within
     * [timeoutMs], as when the app was uninstalled on its way there.
     */
    suspend fun focusWhenShown(spot: TileSpot, timeoutMs: Long): Boolean {
        val arrived = withTimeoutOrNull(timeoutMs) { snapshotFlow { spot in shown }.first { it } } != null
        return arrived && focusFor(spot).focusTile()
    }

    fun attached(spot: TileSpot) {
        shown += spot
    }

    fun detached(spot: TileSpot) {
        shown -= spot
    }
}

/**
 * Moves focus to this requester's tile, even in a row that remembers its focus: such a row hands focus
 * coming into it to the tile last focused there, which is right for the remote but not for focus sent to
 * a tile, so it's asked again once focus is inside. False if the tile isn't on screen.
 */
internal fun FocusRequester.focusTile(): Boolean = tryRequestFocus() && tryRequestFocus()

/** Makes this the tile at [spot]: focus can be sent to it, and [tiles] knows while it's on screen to take it. */
internal fun Modifier.homeTile(tiles: HomeTiles, spot: TileSpot): Modifier =
    focusRequester(tiles.focusFor(spot)) then HomeTileElement(tiles, spot)

private data class HomeTileElement(val tiles: HomeTiles, val spot: TileSpot) : ModifierNodeElement<HomeTileNode>() {
    override fun create() = HomeTileNode(tiles, spot)
    override fun update(node: HomeTileNode) = node.update(tiles, spot)
    override fun InspectorInfo.inspectableProperties() {
        name = "homeTile"
        properties["spot"] = spot
    }
}

/** Attached once the tile is in the layout, when a focus request can reach it, and detached as it leaves. */
private class HomeTileNode(private var tiles: HomeTiles, private var spot: TileSpot) : Modifier.Node() {
    override fun onAttach() = tiles.attached(spot)
    override fun onDetach() = tiles.detached(spot)

    fun update(tiles: HomeTiles, spot: TileSpot) {
        if (isAttached) this.tiles.detached(this.spot)
        this.tiles = tiles
        this.spot = spot
        if (isAttached) tiles.attached(spot)
    }
}
