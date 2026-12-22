package app.lumen.feature.home

import android.graphics.Bitmap
import android.os.Bundle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.lumen.core.apps.AppCategory
import app.lumen.core.apps.AppInfo
import app.lumen.core.apps.AppLauncher
import app.lumen.core.apps.ShelfArt
import app.lumen.core.apps.TopShelfRepository
import app.lumen.core.apps.UpNextItem
import app.lumen.core.designsystem.LumenDimens
import app.lumen.core.settings.AppFolder
import app.lumen.core.settings.SettingsRepository
import app.lumen.core.settings.WallpaperLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HomeViewModel(
    val state: StateFlow<HomeUiState>,
    private val launcher: AppLauncher,
    private val settings: SettingsRepository,
    private val wallpapers: WallpaperLibrary,
    private val topShelf: TopShelfRepository,
) : ViewModel() {

    fun launch(app: AppInfo, options: Bundle? = null) {
        if (launcher.launch(app, options)) viewModelScope.launch { settings.recordLaunch(app.packageName) }
    }

    // Read launch history only when requested. A launch never invalidates the home catalog.
    internal suspend fun recentPackages() = settings.settings.first().recents

    internal fun switchTo(app: AppInfo): Boolean {
        if (!launcher.launch(app, resumeTask = true)) return false
        viewModelScope.launch { settings.recordLaunch(app.packageName) }
        return true
    }

    suspend fun profilePicture(): Bitmap? = wallpapers.profilePicture()

    /** Artwork the app publishes to its TV channels, for the stage; null when it has none. */
    suspend fun shelfArt(app: AppInfo): ShelfArt? = topShelf.load(app.packageName)
    suspend fun awaitWarmShelf(app: AppInfo) = topShelf.awaitWarmUp(app.packageName)
    fun shelfPreviewKnown(app: AppInfo) = topShelf.previewKnown(app.packageName)
    suspend fun prefetchShelf(app: AppInfo) = topShelf.prefetch(app.packageName)
    fun cachedShelfArt(app: AppInfo): ShelfArt? = topShelf.peek(app.packageName)
    suspend fun refreshShelfArt(app: AppInfo): ShelfArt? = topShelf.refresh(app.packageName)
    fun shelfArtIncomplete(app: AppInfo): Boolean = topShelf.isIncomplete(app.packageName)
    fun expireShelfArt() = topShelf.expireAll()

    /** Moves when an app changes its Watch Next, as the TV provider tells it: when Continue Watching may have changed. */
    val watchNextChanges: StateFlow<Int> get() = topShelf.watchNextChanges
    /** Moves when an app changes anything it publishes: when an app's own row may have changed. */
    val programChanges: StateFlow<Int> get() = topShelf.programChanges
    /** Whether those can be relied on alone; see [TopShelfRepository.trustsChanges]. */
    val trustsWatchNext: Boolean get() = topShelf.trustsWatchNext
    val trustsProgramChanges: Boolean get() = topShelf.trustsChanges
    /** Whether programs can be read at all; a read without this found nothing and should be done again. */
    suspend fun canReadPrograms(): Boolean = withContext(Dispatchers.IO) { topShelf.hasPermission }

    internal val previewNeighbors get() = topShelf.previewNeighbors
    val continueWatching = topShelf.continueWatching
    suspend fun refreshContinueWatching(packageNames: List<String>) = topShelf.refreshContinueWatching(packageNames)

    fun setClickSounds(enabled: Boolean) = viewModelScope.launch { settings.setNavigationSounds(enabled) }

    fun removeProgram(item: UpNextItem) {
        topShelf.removeProgram(item)
        viewModelScope.launch { settings.setRemovedPrograms(topShelf.removedPrograms) }
    }

    /** Which tile had focus when the home screen was last left, so coming back lands there. */
    var lastFocusKey: String? = null

    /**
     * Moves [app] where tvOS's "Move to" menu says. The top row has a fixed size: when full, its last
     * app makes way. A folder emptied by this goes away. Returns the id of a folder made for it.
     */
    internal fun moveApp(app: AppInfo, target: MoveTarget): String? {
        val current = state.value
        val pkg = app.packageName
        val place = current.grid.indexOfFirst { it.key == pkg }
        var favorites = current.favorites.map { it.packageName } - pkg
        var grid = current.grid.map { it.key } - pkg
        var folders = current.settings.folders.map { it.copy(apps = it.apps - pkg) }
        var created: String? = null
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
                val id = System.currentTimeMillis().toString(36)
                created = id
                folders = folders + AppFolder(id, app.category.takeIf { it != AppCategory.Other }?.displayName ?: "New Folder", listOf(pkg))
                grid = grid.toMutableList().apply { add(if (place in 0..size) place else size, folderKey(id)) }
            }
            is MoveTarget.Folder -> folders = folders.map { if (it.id == target.id) it.copy(apps = it.apps + pkg) else it }
        }
        val emptied = folders.filter { it.apps.isEmpty() }.map { folderKey(it.id) }.toSet()
        viewModelScope.launch {
            settings.saveHome(favorites, grid - emptied, folders.filter { it.apps.isNotEmpty() })
        }
        return created
    }

    fun renameFolder(id: String, name: String) = viewModelScope.launch {
        val current = state.value
        settings.saveHome(
            current.favorites.map { it.packageName },
            current.grid.map { it.key },
            current.settings.folders.map { if (it.id == id) it.copy(name = name) else it },
        )
    }

    fun saveArrangement(favorites: List<HomeItem>, grid: List<HomeItem>) = viewModelScope.launch {
        settings.saveArrangement(favorites.map { it.key }, grid.map { it.key })
    }
    fun hide(app: AppInfo) = viewModelScope.launch { settings.setHidden(app.packageName, true) }

    companion object {
        fun factory(
            state: StateFlow<HomeUiState>,
            launcher: AppLauncher,
            settings: SettingsRepository,
            wallpapers: WallpaperLibrary,
            topShelf: TopShelfRepository,
        ): ViewModelProvider.Factory =
            viewModelFactory { initializer { HomeViewModel(state, launcher, settings, wallpapers, topShelf) } }
    }
}
