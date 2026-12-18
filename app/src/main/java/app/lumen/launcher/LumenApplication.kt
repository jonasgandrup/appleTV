package app.lumen.launcher

import android.app.Application
import android.content.Context
import android.net.http.HttpResponseCache
import android.util.Log
import app.lumen.core.apps.AppLauncher
import app.lumen.core.apps.AppRepository
import app.lumen.core.apps.RemovedProgramsStore
import app.lumen.core.apps.TopShelfRepository
import app.lumen.core.designsystem.UiSounds
import app.lumen.core.settings.SettingsRepository
import app.lumen.core.system.DeviceStatus
import app.lumen.core.wallpaper.WallpaperLibrary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File

class LumenApplication : Application() {

    // Android can start just the Home Button or media service. Leave launcher resources, app
    // discovery and provider observers untouched until the first activity actually needs them.
    val container by lazy { AppContainer(this) }
}

/** Manual dependency wiring; process-wide singletons. */
class AppContainer(context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val settings = SettingsRepository(context)
    val apps = AppRepository(context, scope)
    val launcher = AppLauncher(context)
    val topShelf = TopShelfRepository(context, scope, removals = object : RemovedProgramsStore {
        override suspend fun load() = settings.removedPrograms()
        override suspend fun save(removed: Map<String, String>) = settings.setRemovedPrograms(removed)
    })
    val wallpapers = WallpaperLibrary(context)
    val device = DeviceStatus(context)
    private val sounds by lazy { UiSounds(context) }

    // SoundPool setup and creating the WAV files can block. Wait for the saved preference first.
    val navigationSounds = settings.settings.map { it.navigationSounds }
        .distinctUntilChanged()
        .map { enabled -> if (enabled) sounds else null }
        .flowOn(Dispatchers.IO)

    private var releaseRows: Job? = null

    init {
        // Apps' artwork kept on disk, which HttpURLConnection uses by itself: reading the rows again after
        // they were let go of (see onHidden) finds the same pictures here instead of downloading them all.
        // Off the main thread, as it opens its files.
        scope.launch(Dispatchers.IO) {
            runCatching { HttpResponseCache.install(File(context.cacheDir, HTTP_CACHE_DIR), HTTP_CACHE_BYTES) }
                .onFailure { Log.w(TAG, "No artwork cache: pictures are downloaded every time", it) }
        }
    }

    /**
     * Another app has the screen. Rows are let go of after a while, as this process stays alive behind that
     * app and they'd otherwise come out of the memory it, and whatever is paused behind it, could use. Not
     * at once, so a quick trip to an app doesn't mean reading them all again.
     *
     * Called when the activity stops rather than from onTrimMemory: with the Home Button service bound,
     * Android counts this process as in the foreground, so it wouldn't be told its UI is hidden.
     *
     * Not when the TV went to sleep: no app is using the screen then, and reading every row again on
     * waking, while Google TV's own home and services start up too, kept the remote from answering.
     */
    fun onHidden(asleep: Boolean) {
        releaseRows?.cancel()
        // The cache's index is written lazily, and the process can be ended at any time from here on.
        scope.launch(Dispatchers.IO) {
            runCatching { HttpResponseCache.getInstalled()?.flush() }.onFailure { Log.w(TAG, "Couldn't save the artwork cache's index", it) }
        }
        if (asleep) return
        releaseRows = scope.launch {
            delay(ROWS_KEPT_WHILE_HIDDEN_MS)
            topShelf.releaseRows()
        }
    }

    fun onShown() {
        releaseRows?.cancel()
    }

    private companion object {
        const val TAG = "Atrium"
        const val ROWS_KEPT_WHILE_HIDDEN_MS = 60_000L
        const val HTTP_CACHE_DIR = "http"
        /** The top row's pictures and Continue Watching's at the sizes apps usually publish; the oldest go first. */
        const val HTTP_CACHE_BYTES = 48L * 1024 * 1024
    }
}
