package app.lumen.feature.home

import app.lumen.core.apps.AppCategory
import app.lumen.core.apps.AppInfo
import app.lumen.core.apps.AppRepository
import app.lumen.core.apps.TopShelfRepository
import app.lumen.core.designsystem.LumenDimens
import app.lumen.core.settings.AppFolder
import app.lumen.core.settings.HomeLayout
import app.lumen.core.settings.LauncherSettings
import app.lumen.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Something that takes a place in the home screen's arrangement. */
sealed interface HomeItem {
    val key: String

    data class App(val app: AppInfo) : HomeItem {
        override val key get() = app.packageName
    }

    data class Folder(val folder: AppFolder, val apps: List<AppInfo>) : HomeItem {
        override val key get() = folderKey(folder.id)
    }
}

/** Can't clash with a package name, which never has a colon. */
internal fun folderKey(id: String) = "folder:$id"

data class HomeUiState(
    val loading: Boolean = true,
    val favorites: List<AppInfo> = emptyList(),
    val allApps: List<AppInfo> = emptyList(),
    /** Everything not pinned to the Top Shelf, for the grid below it: apps, and folders holding the rest. */
    val grid: List<HomeItem> = emptyList(),
    val settings: LauncherSettings = LauncherSettings(),
    internal val appByPackage: Map<String, AppInfo> = allApps.associateBy { it.packageName },
) {
    /** The apps that can publish programs, for Continue Watching. */
    val tvPackages: List<String> get() = allApps.filter { it.isTvApp }.map { it.packageName }

    fun folderOf(app: AppInfo): HomeItem.Folder? =
        grid.filterIsInstance<HomeItem.Folder>().firstOrNull { folder -> folder.apps.any { it.packageName == app.packageName } }
}

/**
 * One process-wide catalog. Scan packages and collect preferences in parallel with
 * activity creation. The home screen can then use the latest complete arrangement
 * immediately, including when Android replaces the activity during a Home redirect.
 */
fun homeCatalog(
    apps: AppRepository,
    settings: SettingsRepository,
    topShelf: TopShelfRepository,
    scope: CoroutineScope,
): StateFlow<HomeUiState> {
    val preferences = settings.settings.map { it.copy(recents = emptyList()) }.distinctUntilChanged()
    var restored = false
    return combine(apps.apps.filterNotNull(), preferences) { installed, prefs ->
        if (!prefs.favoritesInitialized) {
            val packages = installed.filter { it.isTvApp }.map { it.packageName }
            val favorites = initialFavorites(packages)
            if (settings.initializeFavorites(favorites)) return@combine HomeUiState()
            // Nothing was saved, so nothing will come back. Show the apps anyway.
            return@combine arrangeHome(installed, prefs.copy(favorites = favorites))
        }
        // After the initial restore the in-memory removal list leads the saved value.
        if (!restored) {
            topShelf.removedPrograms = prefs.removedPrograms
            restored = true
        }
        arrangeHome(installed, prefs)
    }.stateIn(scope, SharingStarted.Eagerly, HomeUiState())
}

internal fun arrangeHome(list: List<AppInfo>, prefs: LauncherSettings): HomeUiState {
    val visible = list.filter {
        (it.isTvApp || prefs.showPhoneApps) && it.packageName !in prefs.hidden && it.packageName != ANDROID_SETTINGS_PACKAGE
    }
    val byPackage = visible.associateBy { it.packageName }
    val favorites = prefs.favorites.mapNotNull(byPackage::get)
    // A folder whose apps are all hidden or gone has nothing to show.
    val folders = prefs.folders.mapNotNull { folder ->
        folder.apps.mapNotNull(byPackage::get).takeIf { it.isNotEmpty() }?.let { HomeItem.Folder(folder, it) }
    }
    val elsewhere = favorites.toSet() + folders.flatMap { it.apps }
    val items = (visible - elsewhere).map(HomeItem::App) + folders
    return HomeUiState(
        loading = false,
        favorites = favorites,
        allApps = visible,
        appByPackage = byPackage,
        grid = items.inSavedOrder(prefs.gridOrder) { it.key },
        settings = prefs,
    )
}

/**
 * Where everything goes once [app] has moved where tvOS's "Move to" menu says. The top row has a fixed
 * size: when full, its last app makes way. A folder emptied by this goes away. [newFolder] is the id to
 * give one made for it.
 */
internal fun HomeUiState.moving(app: AppInfo, target: MoveTarget, newFolder: String): HomeLayout {
    val pkg = app.packageName
    val place = grid.indexOfFirst { it.key == pkg }
    var favorites = favorites.map { it.packageName } - pkg
    var grid = grid.map { it.key } - pkg
    var folders = settings.folders.map { it.copy(apps = it.apps - pkg) }
    when (target) {
        MoveTarget.TopRow -> {
            if (favorites.size >= LumenDimens.TilesPerRow) {
                grid = listOf(favorites.last()) + grid
                favorites = favorites.dropLast(1)
            }
            favorites = favorites + pkg
        }
        MoveTarget.HomeScreen -> grid = grid + pkg
        MoveTarget.NewFolder -> {
            val name = app.category.takeIf { it != AppCategory.Other }?.displayName ?: "New Folder"
            folders = folders + AppFolder(newFolder, name, listOf(pkg))
            grid = grid.toMutableList().apply { add(if (place in 0..size) place else size, folderKey(newFolder)) }
        }
        is MoveTarget.Folder -> folders = folders.map { if (it.id == target.id) it.copy(apps = it.apps + pkg) else it }
    }
    val emptied = folders.filter { it.apps.isEmpty() }.map { folderKey(it.id) }.toSet()
    return HomeLayout(favorites, grid - emptied, folders.filter { it.apps.isNotEmpty() })
}

internal fun initialFavorites(tvPackages: List<String>): List<String> {
    val eligible = tvPackages.filterNot { it == ANDROID_SETTINGS_PACKAGE }
    return (PREFERRED_PACKAGES.filter { it in eligible } + eligible).distinct().take(LumenDimens.TilesPerRow)
}

/** Missing or newly installed entries follow the saved items in their original order. */
internal fun <T> List<T>.inSavedOrder(order: List<String>, key: (T) -> String): List<T> {
    if (order.isEmpty()) return this
    val positions = HashMap<String, Int>(order.size)
    order.forEachIndexed { index, id -> positions.putIfAbsent(id, index) }
    return sortedBy { positions[key(it)] ?: Int.MAX_VALUE }
}

/** Left off the home screen: the Settings tile ends the grid, and Lumen's Settings links to it. */
private const val ANDROID_SETTINGS_PACKAGE = "com.android.tv.settings"

private val PREFERRED_PACKAGES = listOf(
    "com.google.android.youtube.tv",
    "com.netflix.ninja",
    "com.disney.disneyplus",
    "com.amazon.amazonvideo.livingroom",
    "com.apple.atve.androidtv.appletv",
    "com.wbd.stream",
    "com.spotify.tv.android",
    "com.plexapp.android",
    "com.google.android.youtube.tvmusic",
)
