package app.lumen.core.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.lumen.core.wallpaper.Wallpaper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

// Top-level delegate: one DataStore per process, shared by the activity and the accessibility service.
private val Context.launcherDataStore: DataStore<Preferences> by preferencesDataStore(name = "launcher_settings")

/** The launcher's settings, kept in [store]: the app's own, or one of a test's. */
class SettingsRepository(private val store: DataStore<Preferences>) {

    /** The one store the app and its Home Button service share. */
    constructor(context: Context) : this(context.applicationContext.launcherDataStore)

    private val preferences: Flow<Preferences> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }

    val settings: Flow<LauncherSettings> = preferences
        .map { it.toSettings() }
        .distinctUntilChanged()

    /**
     * Programs removed from Up Next and Continue Watching, and where the user was in each when they did.
     * Apps' own lists are read-only, so this hides them until that place changes. Kept apart from
     * [settings]: only the program rows read it, once, and saving it shouldn't touch the rest of the screen.
     */
    suspend fun removedPrograms(): Map<String, String> = preferences.first()[Keys.RemovedPrograms].decodeRemoved()

    /** The first run's top row. Only once: if it's been set already, by this or another screen, that stands. */
    suspend fun initializeFavorites(packages: List<String>) {
        store.edit {
            if (it[Keys.FavoritesInitialized] == true) return@edit
            it[Keys.Favorites] = packages.encodeList()
            it[Keys.FavoritesInitialized] = true
        }
    }

    /**
     * Changes the home screen's arrangement. [change] is given the settings as they are at that moment, inside
     * the save, so edits made one after another each build on the last rather than on what was on screen.
     */
    suspend fun editHome(change: (LauncherSettings) -> HomeLayout) {
        store.edit {
            val layout = change(it.toSettings())
            it[Keys.Favorites] = layout.favorites.encodeList()
            it[Keys.FavoritesInitialized] = true
            it[Keys.GridOrder] = layout.gridOrder.encodeList()
            it[Keys.Folders] = layout.folders.encodeFolders()
        }
    }

    suspend fun setHidden(packageName: String, hidden: Boolean) {
        store.edit {
            val current = it[Keys.Hidden].orEmpty()
            it[Keys.Hidden] = if (hidden) current + packageName else current - packageName
        }
    }

    suspend fun setRemovedPrograms(programs: Map<String, String>) {
        store.edit { it[Keys.RemovedPrograms] = programs.encodeRemoved() }
    }

    suspend fun setWallpaper(wallpaper: Wallpaper) = set(Keys.Wallpaper, wallpaper.encode())
    suspend fun setAmbientBackdrop(enabled: Boolean) = set(Keys.AmbientBackdrop, enabled)
    suspend fun setUpNextOnly(enabled: Boolean) = set(Keys.UpNextOnly, enabled)
    suspend fun setShowClock(enabled: Boolean) = set(Keys.ShowClock, enabled)
    suspend fun setShowPhoneApps(enabled: Boolean) = set(Keys.ShowPhoneApps, enabled)
    suspend fun setHomeOverride(enabled: Boolean) = set(Keys.HomeOverride, enabled)
    suspend fun setNavigationSounds(enabled: Boolean) = set(Keys.NavigationSounds, enabled)
    suspend fun setProfileName(name: String) = set(Keys.ProfileName, name)

    private suspend fun <T> set(key: Preferences.Key<T>, value: T) {
        store.edit { it[key] = value }
    }

    private fun Preferences.toSettings(): LauncherSettings {
        val defaults = LauncherSettings()
        return LauncherSettings(
            favorites = this[Keys.Favorites].decodeList(),
            favoritesInitialized = this[Keys.FavoritesInitialized] ?: false,
            gridOrder = this[Keys.GridOrder].decodeList(),
            folders = this[Keys.Folders].decodeFolders(),
            profileName = this[Keys.ProfileName].orEmpty(),
            hidden = this[Keys.Hidden].orEmpty(),
            wallpaper = this[Keys.Wallpaper].decodeWallpaper(),
            ambientBackdrop = this[Keys.AmbientBackdrop] ?: defaults.ambientBackdrop,
            upNextOnly = this[Keys.UpNextOnly] ?: defaults.upNextOnly,
            showClock = this[Keys.ShowClock] ?: defaults.showClock,
            showPhoneApps = this[Keys.ShowPhoneApps] ?: defaults.showPhoneApps,
            homeOverride = this[Keys.HomeOverride] ?: defaults.homeOverride,
            navigationSounds = this[Keys.NavigationSounds] ?: defaults.navigationSounds,
        )
    }

    private object Keys {
        val Favorites = stringPreferencesKey("favorites")
        val FavoritesInitialized = booleanPreferencesKey("favorites_initialized")
        val GridOrder = stringPreferencesKey("grid_order")
        val Folders = stringPreferencesKey("folders")
        val ProfileName = stringPreferencesKey("profile_name")
        val Hidden = stringSetPreferencesKey("hidden")
        val RemovedPrograms = stringPreferencesKey("removed_programs")
        val Wallpaper = stringPreferencesKey("wallpaper")
        val AmbientBackdrop = booleanPreferencesKey("ambient_backdrop")
        val UpNextOnly = booleanPreferencesKey("up_next_only")
        val ShowClock = booleanPreferencesKey("show_clock")
        val ShowPhoneApps = booleanPreferencesKey("show_phone_apps")
        val HomeOverride = booleanPreferencesKey("home_override")
        val NavigationSounds = booleanPreferencesKey("navigation_sounds")
    }
}
