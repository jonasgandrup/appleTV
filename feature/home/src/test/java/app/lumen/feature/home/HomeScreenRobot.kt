package app.lumen.feature.home

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import app.lumen.core.apps.AppLauncher
import app.lumen.core.apps.AppRepository
import app.lumen.core.settings.HomeLayout
import app.lumen.core.settings.SettingsRepository
import app.lumen.core.system.DeviceStatus
import app.lumen.core.wallpaper.WallpaperLibrary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.File
import java.time.Duration

internal typealias HomeRule = AndroidComposeTestRule<ActivityScenarioRule<ComponentActivity>, ComponentActivity>

/**
 * The real home screen, with its real repositories, over apps installed on Robolectric's package manager,
 * driven with the remote's keys as the TV would send them. Programs come from [programs] in place of the TV
 * provider, which Robolectric doesn't have.
 */
internal class HomeScreenRobot(private val compose: HomeRule, private val dir: File) {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = scope) { File(dir, "settings.preferences_pb") })
    val homePresses = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val programs = FakeProgramSource()
    lateinit var viewModel: HomeViewModel
        private set

    init {
        compose.mainClock.autoAdvance = false
        // AndroidX declares this in an app's manifest, for receivers that only the app can send to, but not
        // in a library's test manifest.
        shadowOf(context as Application).grantPermissions("${context.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        // Online, as a TV usually is. Offline, the clock shows an icon Robolectric can't draw.
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val online = ShadowNetworkCapabilities.newInstance().also {
            shadowOf(it).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
        shadowOf(connectivity).setNetworkCapabilities(connectivity.activeNetwork, online)
    }

    private val labels = mutableMapOf<String, String>()

    /** Installs TV apps, named by their labels; each one's package is its label in lower case. */
    fun install(vararg labels: String) = labels.forEach { label ->
        val pkg = packageOf(label)
        this.labels[pkg] = label
        val app = ApplicationInfo().apply {
            packageName = pkg
            nonLocalizedLabel = label
        }
        val activity = ActivityInfo().apply {
            packageName = pkg
            name = "$pkg.Main"
            nonLocalizedLabel = label
            applicationInfo = app
            exported = true
        }
        val pm = shadowOf(context.packageManager)
        pm.installPackage(
            PackageInfo().apply {
                packageName = pkg
                applicationInfo = app
            },
        )
        pm.addOrUpdateActivity(activity)
        pm.addIntentFilterForActivity(
            ComponentName(pkg, activity.name),
            IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER) },
        )
    }

    /** Arranges the home screen as if the user had, by label. */
    fun arrange(topRow: List<String>, grid: List<String> = emptyList()) = runBlocking {
        settings.editHome { HomeLayout(topRow.map(::packageOf), grid.map(::packageOf), emptyList()) }
    }

    fun show() {
        viewModel = HomeViewModel(
            apps = AppRepository(context, scope),
            launcher = AppLauncher(context),
            settings = settings,
            wallpapers = WallpaperLibrary(context),
            programs = programs,
            device = DeviceStatus(context),
        )
        leaveTouchMode()
        compose.setContent {
            HomeScreen(viewModel, homePresses, MutableSharedFlow(replay = 1), onOpenSettings = {})
        }
        waitUntil({ "The home screen didn't load" }) { !viewModel.state.value.loading }
        // As a person would, before pressing anything.
        waitUntil({ "Nothing took focus at start" }) { focused() != null }
    }

    /**
     * Out of touch mode, as a TV always is, having no touchscreen. Android hands focus on differently in touch
     * mode: when the view with it goes, nothing else is given it. Robolectric's window starts in touch mode, and
     * a key leaves it only when it comes through the window's own input queue, which these don't.
     */
    private fun leaveTouchMode() = compose.runOnUiThread {
        val decor = compose.activity.window.decorView
        val window = View::class.java.getMethod("getViewRootImpl").invoke(decor)
        window.javaClass.getDeclaredMethod("ensureTouchMode", Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }
            .invoke(window, false)
        check(!decor.isInTouchMode) { "Still in touch mode" }
    }

    /** The label of what has focus on the home screen itself, under anything open over it, or null. */
    fun focused(): String? = focusedLabel(isFocused() and !hasAnyAncestor(isDialog()))

    /** The label of what has focus in whatever is open over the home screen, a menu or folder, or null. */
    fun focusedOver(): String? = focusedLabel(isFocused() and hasAnyAncestor(isDialog()))

    private fun focusedLabel(matcher: SemanticsMatcher): String? =
        compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()?.label()

    private fun SemanticsNode.label(): String? =
        config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
            ?: config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
            ?: children.firstNotNullOfOrNull { it.label() }

    private fun somethingOpen() = compose.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty()

    /**
     * Waits until [condition], letting the screen run meanwhile, as long as the TV would: saving and reading
     * apps happen on other threads, in real time, so the screen's clock is kept in step with the wall's.
     */
    fun waitUntil(what: () -> String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError(what())
            Thread.sleep(FRAME_MS)
            settle()
        }
    }

    /**
     * Lets the screen run a moment, as a person pauses before pressing on: tiles that moved finish sliding into
     * place, and until they have, the remote moves focus by where they are on the way.
     */
    fun pause() {
        val end = System.currentTimeMillis() + PAUSE_MS
        waitUntil({ "Never got to the end of a pause" }) { System.currentTimeMillis() >= end }
    }

    private var clockAt = System.currentTimeMillis()

    /**
     * Moves the screen's clock on by as much time as has passed. It's never left to run by itself, which
     * would race ahead of what's happening on other threads, and never settle while something moves for
     * good, as the apps' wiggle in Edit Home Screen does.
     */
    private fun settle() {
        val now = System.currentTimeMillis()
        val step = (now - clockAt).coerceIn(FRAME_MS, MAX_STEP_MS)
        clockAt = now
        // Android's own clock, for the messages it posts to itself, and then the screen's.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(step))
        compose.mainClock.advanceTimeBy(step)
        // Runs whatever that let through, and what's waiting on the main thread, without moving the clock further.
        compose.waitForIdle()
    }

    /** Waits for focus to land on the tile labelled [label], with nothing open over the home screen. */
    fun assertFocusOn(label: String) = waitUntil({
        "Focus is on ${focused()}${focusedOver()?.let { ", under $it" }.orEmpty()}, not $label"
    }) { !somethingOpen() && focused() == label }

    /** Waits for focus to land on [label] in what's open over the home screen. */
    fun assertFocusOver(label: String) = waitUntil({ "Focus is on ${focusedOver()} over the home screen, not $label" }) {
        focusedOver() == label
    }

    /** Opens the menu of the tile with focus, as holding Select does. */
    fun openMenu() {
        hold(KeyEvent.KEYCODE_DPAD_CENTER)
        waitUntil({ "No menu opened" }) { focusedOver() != null }
    }

    /**
     * Goes down the open menu to each row in turn and selects it, as the remote would. The last closes the
     * menu, which this waits for, as a person would before pressing anything else.
     */
    fun choose(vararg rows: String) {
        val menu = ShadowDialog.getLatestDialog()
        rows.forEach(::select)
        waitUntil({ "The menu didn't close" }) { menu?.isShowing != true }
    }

    /** Goes down the open menu to [row] and selects it. */
    fun select(row: String) {
        waitUntil({ "No menu open" }) { focusedOver() != null }
        repeat(MENU_ROWS) {
            if (focusedOver() == row) {
                press(KeyEvent.KEYCODE_DPAD_CENTER)
                return
            }
            press(KeyEvent.KEYCODE_DPAD_DOWN)
        }
        throw AssertionError("No $row in the menu, only ${focusedOver()}")
    }

    /** Presses and lets go of a key, as one press of the remote's button. */
    fun press(keyCode: Int) {
        val down = SystemClock.uptimeMillis()
        send(KeyEvent(down, down, KeyEvent.ACTION_DOWN, keyCode, 0))
        send(KeyEvent(down, down + 50, KeyEvent.ACTION_UP, keyCode, 0))
    }

    /** Holds a key down until it repeats, as holding Select to open a tile's menu. */
    fun hold(keyCode: Int) {
        val down = SystemClock.uptimeMillis()
        send(KeyEvent(down, down, KeyEvent.ACTION_DOWN, keyCode, 0))
        send(KeyEvent(down, down + 500, KeyEvent.ACTION_DOWN, keyCode, 1))
        send(KeyEvent(down, down + 550, KeyEvent.ACTION_UP, keyCode, 0))
    }

    /** To the window in front, as Android sends keys: a menu or folder's when one is open. */
    private fun send(event: KeyEvent) {
        compose.runOnUiThread {
            val dialog = ShadowDialog.getShownDialogs().lastOrNull { it.isShowing }
            if (dialog != null) dialog.dispatchKeyEvent(event) else compose.activity.dispatchKeyEvent(event)
        }
        settle()
    }

    /** Takes an app away, as uninstalling it does. */
    fun uninstall(label: String) {
        val pkg = packageOf(label)
        val pm = shadowOf(context.packageManager)
        pm.removeActivity(ComponentName(pkg, "$pkg.Main"))
        pm.removePackage(pkg)
        context.sendBroadcast(Intent(Intent.ACTION_PACKAGE_REMOVED, Uri.fromParts("package", pkg, null)))
        waitUntil({ "$label is still on the home screen" }) { viewModel.state.value.allApps.none { it.packageName == pkg } }
    }

    /** Waits for Continue Watching to show [titles], in order. */
    fun assertContinueWatching(vararg titles: String) {
        waitUntil({ "Continue Watching shows ${viewModel.continueWatching.value.map { it.title }}, not ${titles.toList()}" }) {
            viewModel.continueWatching.value.map { it.title } == titles.toList()
        }
        settle()
    }

    /** What's saved of the home screen. */
    fun saved(): HomeLayout = runBlocking { settings.settings.first().home }

    /** The saved top row, by label, once it's [expected]: saving happens off the main thread. */
    fun assertSavedTopRow(vararg expected: String) = assertSaved(expected.toList()) { saved().favorites }

    /** The saved grid order, by label; folders by their key. */
    fun assertSavedGrid(vararg expected: String) = assertSaved(expected.toList()) { saved().gridOrder }

    private fun assertSaved(expected: List<String>, part: () -> List<String>) {
        val labels = { part().map { key -> labels[key] ?: key } }
        waitUntil({ "Saved ${labels()}, not $expected" }) { labels() == expected }
        // The saved arrangement comes back to the screen a moment later; until then it shows the old one.
        waitUntil({ "The screen doesn't show what's saved" }) {
            val home = saved()
            val state = viewModel.state.value
            state.favorites.map { it.packageName } == home.favorites && state.grid.map { it.key } == home.gridOrder
        }
        settle()
    }

    fun close() = scope.cancel()

    companion object {
        const val TIMEOUT_MS = 5_000L
        private const val PAUSE_MS = 600L
        private const val MENU_ROWS = 8
        private const val FRAME_MS = 16L
        /** The most the screen's clock moves at once, so a slow moment in the test doesn't skip an animation. */
        private const val MAX_STEP_MS = 100L
        fun packageOf(label: String) = "tv.${label.lowercase()}"
    }
}
