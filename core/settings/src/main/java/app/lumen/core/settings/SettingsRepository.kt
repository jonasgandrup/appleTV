package app.lumen.core.settings

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.lumen.core.settings.Wallpaper.Companion.encode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * A file damaged by a power cut or a failing disk can't be read again. This is the home screen: starting
 * over with the defaults beats failing on every start until someone uninstalls it over ADB.
 */
internal val startOver = ReplaceFileCorruptionHandler { e ->
    Log.e(TAG, "The settings file is damaged; starting over", e)
    emptyPreferences()
}

private const val TAG = "Settings"

// Top-level delegate: one DataStore per process, shared by the activity and the accessibility service.
private val Context.launcherDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "launcher_settings", corruptionHandler = startOver)

class SettingsRepository internal constructor(private val store: DataStore<Preferences>) {

    constructor(context: Context) : this(context.applicationContext.launcherDataStore)

    /** Settings in a [file] of their own, for tests. It must end in .preferences_pb. */
    constructor(file: File, scope: CoroutineScope) : this(PreferenceDataStoreFactory.create(startOver, scope = scope) { file })

    /** A disk that can't be read right now gives the defaults, then the saved settings once it can. */
    val settings: Flow<LauncherSettings> = store.data
        .retryWhen { e, attempt ->
            if (e !is IOException) return@retryWhen false
            Log.w(TAG, "Cannot read the settings", e)
            if (attempt == 0L) emit(emptyPreferences())
            delay(RETRY_MS shl attempt.coerceAtMost(MAX_BACKOFF).toInt())
            true
        }
        .map { it.toSettings() }
        .distinctUntilChanged()

    /** Leaves an existing arrangement alone. False when nothing could be saved. */
    suspend fun initializeFavorites(packages: List<String>): Boolean = edit {
        if (it[Keys.FavoritesInitialized] == true) return@edit
        it[Keys.Favorites] = packages.encodeList()
        it[Keys.FavoritesInitialized] = true
    }

    /** Saves a whole home screen arrangement at once, as tvOS does when an app is dropped in Edit Home Screen. */
    suspend fun saveArrangement(favorites: List<String>, grid: List<String>) {
        edit {
            it[Keys.Favorites] = favorites.encodeList()
            it[Keys.FavoritesInitialized] = true
            it[Keys.GridOrder] = grid.encodeList()
        }
    }

    /**
     * Changes the arrangement together with its folders, as moving an app in or out of one changes both.
     * [change] gets what's saved by then, including every change asked for before this one. What's on
     * screen can still be behind that, and saving it back would undo them.
     */
    suspend fun updateHome(change: (LauncherSettings) -> HomeLayout) {
        edit {
            val home = change(it.toSettings())
            it[Keys.Favorites] = home.favorites.encodeList()
            it[Keys.FavoritesInitialized] = true
            it[Keys.GridOrder] = home.grid.encodeList()
            it[Keys.Folders] = home.folders.encodeFolders()
        }
    }

    suspend fun renameFolder(id: String, name: String) {
        edit { prefs ->
            val folders = prefs[Keys.Folders].decodeFolders()
            prefs[Keys.Folders] = folders.map { if (it.id == id) it.copy(name = name) else it }.encodeFolders()
        }
    }

    suspend fun setHidden(packageName: String, hidden: Boolean) {
        edit {
            val current = it[Keys.Hidden].orEmpty()
            it[Keys.Hidden] = if (hidden) current + packageName else current - packageName
        }
    }

    suspend fun setRemovedPrograms(programs: Map<String, String>) {
        edit { it[Keys.RemovedPrograms] = programs.encodeRemoved() }
    }

    suspend fun recordLaunch(packageName: String) {
        edit {
            val recents = it[Keys.Recents].decodeList()
            it[Keys.Recents] = (listOf(packageName) + (recents - packageName)).take(MAX_RECENTS).encodeList()
        }
    }

    suspend fun setWallpaper(wallpaper: Wallpaper) = set(Keys.Wallpaper, wallpaper.encode())
    suspend fun setPerformanceMode(enabled: Boolean) = set(Keys.PerformanceMode, enabled)
    suspend fun setAmbientBackdrop(enabled: Boolean) = set(Keys.AmbientBackdrop, enabled)
    suspend fun setShowClock(enabled: Boolean) = set(Keys.ShowClock, enabled)
    suspend fun setShowPhoneApps(enabled: Boolean) = set(Keys.ShowPhoneApps, enabled)
    suspend fun setHomeOverride(enabled: Boolean) = set(Keys.HomeOverride, enabled)
    suspend fun setNavigationSounds(enabled: Boolean) = set(Keys.NavigationSounds, enabled)
    suspend fun setProfileName(name: String) = set(Keys.ProfileName, name)

    private suspend fun <T> set(key: Preferences.Key<T>, value: T) {
        edit { it[key] = value }
    }

    /** A full or failing disk loses this one change, not the home screen. */
    private suspend fun edit(change: (MutablePreferences) -> Unit): Boolean = try {
        store.edit { change(it) }
        true
    } catch (e: IOException) {
        Log.e(TAG, "Cannot save the settings", e)
        false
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
            removedPrograms = this[Keys.RemovedPrograms].decodeRemoved(),
            recents = this[Keys.Recents].decodeList(),
            wallpaper = Wallpaper.decode(this[Keys.Wallpaper]),
            performanceMode = this[Keys.PerformanceMode] ?: defaults.performanceMode,
            ambientBackdrop = this[Keys.AmbientBackdrop] ?: defaults.ambientBackdrop,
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
        val Recents = stringPreferencesKey("recents")
        val Wallpaper = stringPreferencesKey("wallpaper")
        val PerformanceMode = booleanPreferencesKey("performance_mode")
        val AmbientBackdrop = booleanPreferencesKey("ambient_backdrop")
        val ShowClock = booleanPreferencesKey("show_clock")
        val ShowPhoneApps = booleanPreferencesKey("show_phone_apps")
        val HomeOverride = booleanPreferencesKey("home_override")
        val NavigationSounds = booleanPreferencesKey("navigation_sounds")
    }

    private companion object {
        const val MAX_RECENTS = 10
        const val MAX_REMOVED_PROGRAMS = 200
        const val RETRY_MS = 1_000L
        /** Doublings of [RETRY_MS]: about a minute between tries at most. */
        const val MAX_BACKOFF = 6L

        // Package names never contain newlines, so a newline-joined string keeps order cheaply.
        fun String?.decodeList(): List<String> = this?.split('\n')?.filter { it.isNotBlank() }.orEmpty()
        fun List<String>.encodeList(): String = joinToString("\n")

        // Newest last, so the oldest are the ones dropped once there are too many to be worth keeping.
        fun Map<String, String>.encodeRemoved(): String = JSONObject().also { json ->
            entries.toList().takeLast(MAX_REMOVED_PROGRAMS).forEach { (key, place) -> json.put(key, place) }
        }.toString()

        fun String?.decodeRemoved(): Map<String, String> {
            if (this == null) return emptyMap()
            val json = runCatching { JSONObject(this) }.getOrNull() ?: return emptyMap()
            return buildMap { json.keys().forEach { key -> put(key, json.optString(key)) } }
        }

        // JSON, since a folder's name can hold any character.
        fun List<AppFolder>.encodeFolders(): String = JSONArray().also { array ->
            forEach { folder ->
                array.put(
                    JSONObject()
                        .put("id", folder.id)
                        .put("name", folder.name)
                        .put("apps", JSONArray(folder.apps)),
                )
            }
        }.toString()

        fun String?.decodeFolders(): List<AppFolder> {
            if (this == null) return emptyList()
            val array = runCatching { JSONArray(this) }.getOrNull() ?: return emptyList()
            // One that can't be read is left out. Its apps go back to the grid.
            return (0 until array.length()).mapNotNull { i ->
                runCatching {
                    val folder = array.getJSONObject(i)
                    val apps = folder.getJSONArray("apps")
                    AppFolder(folder.getString("id"), folder.getString("name"), List(apps.length()) { apps.getString(it) })
                }.getOrNull()
            }
        }
    }
}
