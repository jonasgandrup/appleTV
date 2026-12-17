package app.lumen.feature.home

import app.lumen.core.designsystem.LumenDimens
import app.lumen.core.settings.AppFolder
import app.lumen.core.settings.HomeLayout

/** How many apps the top row holds. It has a fixed size, as on tvOS. */
internal const val TOP_ROW_SIZE = LumenDimens.TilesPerRow

/** A folder on the home screen: as saved, and the apps in it that are shown, in order. */
internal class ShownFolder(val folder: AppFolder, val apps: List<String>)

/**
 * The home screen worked out from what's saved and which apps are shown: the top row, then the grid of
 * everything else, apps and folders. Each app is in one place, the top row winning over a folder and a
 * folder over the grid.
 *
 * Edits are made to it as the user sees it, and come back as the [HomeLayout] to save. That keeps the
 * places of installed apps that aren't shown (hidden ones, or phone apps while those are off), so they come
 * back where they were, and lets go of apps that are no longer installed. A folder left empty goes.
 *
 * Everything is by package name, and by [folderKey] for folders in the grid.
 */
internal class HomeArrangement(
    private val saved: HomeLayout,
    /** The apps on the home screen, in the order they take in the grid where [saved] doesn't say. */
    shown: List<String>,
    /** Every app installed, shown or not. */
    private val installed: Set<String>,
) {
    private val isShown = shown.toHashSet()

    /** The top row: the pinned apps that are shown, as many as it has room for. */
    val dock: List<String>

    /** Below the top row, in the saved order: apps and folders, led by pinned apps the top row has no room for. */
    val grid: List<String>

    /** The folders in [grid], by their key. A folder with nothing in it shown isn't there. */
    val folders: Map<String, ShownFolder>

    init {
        val pinned = saved.favorites.filter { it in isShown }.distinct()
        dock = pinned.take(TOP_ROW_SIZE)
        val placed = pinned.toHashSet()
        folders = saved.folders
            .mapNotNull { folder ->
                // add() is false for an app already placed, which keeps each app to its first place.
                val apps = folder.apps.filter { it in isShown && placed.add(it) }
                if (apps.isEmpty()) null else folderKey(folder.id) to ShownFolder(folder, apps)
            }
            .toMap()
        val order = HashMap<String, Int>(saved.gridOrder.size)
        saved.gridOrder.forEachIndexed { index, key -> order.putIfAbsent(key, index) }
        val loose = shown.filter { it !in placed } + folders.keys
        // A stable sort: what the saved order doesn't name keeps the order it came in, after the rest.
        grid = pinned.drop(TOP_ROW_SIZE) + loose.sortedBy { order[it] ?: Int.MAX_VALUE }
    }

    /**
     * [app] moved where tvOS's "Move to" menu says. A full top row hands its last app to the front of the
     * grid to make room. [newFolder] is the folder to make for [MoveTarget.NewFolder], which takes the
     * app's place in the grid.
     */
    fun moved(app: String, target: MoveTarget, newFolder: AppFolder? = null): HomeLayout {
        val place = grid.indexOf(app)
        var dock = dock - app
        val grid = (grid - app).toMutableList()
        var folders = saved.folders.map { it.copy(apps = it.apps - app) }
        when (target) {
            MoveTarget.TopRow -> {
                if (dock.size >= TOP_ROW_SIZE) {
                    grid.add(0, dock.last())
                    dock = dock.dropLast(1)
                }
                dock = dock + app
            }
            MoveTarget.HomeScreen -> grid += app
            MoveTarget.NewFolder -> {
                val folder = checkNotNull(newFolder) { "Moving to a new folder needs the folder" }
                folders = folders + folder.copy(apps = listOf(app))
                grid.add(if (place >= 0) place else grid.size, folderKey(folder.id))
            }
            is MoveTarget.Folder -> folders = folders.map { if (it.id == target.id) it.copy(apps = it.apps + app) else it }
        }
        return layout(dock, grid, folders)
    }

    /**
     * The top row and grid as Edit Home Screen left them, from what was on screen when it began. Anything on
     * screen now that they don't have, like an app installed meanwhile, takes its usual place.
     */
    fun rearranged(dock: List<String>, grid: List<String>): HomeLayout {
        val onScreen = (this.dock + this.grid).toHashSet()
        return layout(dock.filter { it in onScreen }, grid.filter { it in onScreen }, saved.folders)
    }

    fun renamed(folderId: String, name: String): HomeLayout =
        layout(dock, grid, saved.folders.map { if (it.id == folderId) it.copy(name = name) else it })

    /** What to save for this [dock], [grid] and [folders], with what isn't shown put back where it was. */
    private fun layout(dock: List<String>, grid: List<String>, folders: List<AppFolder>): HomeLayout {
        val onScreen = (this.dock + this.grid).toHashSet()
        val favorites = keepPlaces(saved.favorites, dock) { it in installed && it !in isShown }.distinct()
        val inFavorites = favorites.toHashSet()
        val inFolders = HashSet<String>()
        val keptFolders = folders
            .map { folder -> folder.copy(apps = folder.apps.filter { it in installed && it !in inFavorites && inFolders.add(it) }) }
            .filter { it.apps.isNotEmpty() }
        val folderKeys = keptFolders.mapTo(HashSet()) { folderKey(it.id) }
        val gridOrder = keepPlaces(saved.gridOrder, grid) { key ->
            // A folder with nothing in it shown, or an app that isn't.
            if (key in folderKeys) key !in onScreen else key in installed && key !in isShown
        }.filter { key -> if (key in folderKeys) true else key in installed && key !in inFavorites && key !in inFolders }
        return HomeLayout(favorites, gridOrder, keptFolders)
    }
}

/**
 * [arranged], with each of [saved]'s entries that [keep] says to put back at the place it had there. What
 * the user moved is where they put it; what they couldn't see keeps its slot.
 */
private fun keepPlaces(saved: List<String>, arranged: List<String>, keep: (String) -> Boolean): List<String> {
    val result = arranged.toMutableList()
    val present = arranged.toHashSet()
    saved.forEachIndexed { index, key ->
        if (key !in present && keep(key)) {
            result.add(index.coerceAtMost(result.size), key)
            present += key
        }
    }
    return result
}
