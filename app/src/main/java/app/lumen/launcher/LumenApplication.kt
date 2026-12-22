package app.lumen.launcher

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import app.lumen.core.apps.AppLauncher
import app.lumen.core.apps.AppRepository
import app.lumen.core.apps.TopShelfRepository
import app.lumen.core.designsystem.UiSounds
import app.lumen.core.settings.SettingsRepository
import app.lumen.core.settings.WallpaperLibrary
import app.lumen.core.system.HomeProfiler
import app.lumen.feature.home.homeCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class LumenApplication : Application() {

    private val services = MutableStateFlow<AppContainer?>(null)
    val container = services.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        // PackageManager, DataStore and the TV provider can initialize while
        // Android creates the first window. Publish only a complete container.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch { services.value = AppContainer(this@LumenApplication, scope) }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Keep the quick-return grace period for UI_HIDDEN. If Android
        // needs memory now, drop cache ownership without recycling live art.
        @Suppress("DEPRECATION")
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        ) container.value?.topShelf?.releaseRows()
    }
}

/** Manual dependency wiring; process-wide singletons. */
class AppContainer(context: Context, private val scope: CoroutineScope) {
    val apps = AppRepository(context, scope)
    val settings = SettingsRepository(context)
    // Keep HandlerThread startup off the UI thread during the catalog scan.
    val profiler by lazy { HomeProfiler(context) }
    val launcher = AppLauncher(context)
    val topShelf = TopShelfRepository(context)
    val wallpapers = WallpaperLibrary(context)
    val home = homeCatalog(apps, settings, topShelf, scope)

    init {
        scope.launch(Dispatchers.IO) { profiler }
        scope.launch {
            val ready = home.first { !it.loading }
            topShelf.warmUp(
                first = ready.favorites.firstOrNull()?.packageName?.takeIf { ready.settings.ambientBackdrop },
                packageNames = ready.tvPackages,
                scope = this,
            )
        }
    }

    // SoundPool creation and WAV generation can both block. Build once on IO
    // and publish only the ready pool, respecting the user's sound preference.
    private val soundPool by lazy { UiSounds(context) }
    val sounds = home.map { !it.loading && it.settings.navigationSounds }
        .distinctUntilChanged()
        .map { enabled -> if (enabled) soundPool else null }
        .flowOn(Dispatchers.IO)
        .stateIn(scope, SharingStarted.Eagerly, null)

    private val power = context.getSystemService(android.os.PowerManager::class.java)
    private var releaseRows: Job? = null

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
        if (!asleep) releaseRows = releaseRowsLater()
    }

    private fun releaseRowsLater() = scope.launch {
        delay(ROWS_KEPT_WHILE_HIDDEN_MS)
        // Some TVs deliver onStop before PowerManager reports standby.
        if (power.isInteractive) topShelf.releaseRows()
    }

    init {
        // Android can restart this process for its Home Button service while a film plays, with no home
        // screen to follow. Set before anyone can see this container, so onShown always comes after it.
        releaseRows = releaseRowsLater()
    }

    fun onShown() {
        releaseRows?.cancel()
    }

    private companion object {
        const val ROWS_KEPT_WHILE_HIDDEN_MS = 60_000L
    }
}
