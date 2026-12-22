package app.lumen.feature.home

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import app.lumen.core.apps.AppInfo
import app.lumen.core.apps.UpNextItem
import app.lumen.core.designsystem.LiveFrost
import app.lumen.core.designsystem.UiSounds
import app.lumen.core.settings.AppFolder

/**
 * Everything the home screen remembers about what the user is doing on it: where focus is, what's
 * open over it, and how the remote moves things. The screen's composables read and set it, and the
 * rules for Back, Up and moving an app live here, apart from how things are drawn.
 */
@Stable
internal class HomeScreenState(browsingBelow: Boolean, openFolderId: String?, val scroll: HomeScroll) {
    /** Held as State and read only by the stage, so moving along the dock recomposes the stage rather than the whole screen. */
    val focusedApp = mutableStateOf<AppInfo?>(null)
    /** Held as State and read only by the stage, like [focusedApp]. */
    val focusedRecommendation = mutableStateOf<UpNextItem?>(null)

    /** Focus is below the top row, so the stage gives way to the rows under it. */
    var browsingBelow by mutableStateOf(browsingBelow)
    var openFolderId by mutableStateOf(openFolderId)
    var optionsFor by mutableStateOf<Pair<AppInfo, Rect>?>(null)
    var folderOptionsFor by mutableStateOf<Pair<HomeItem.Folder, Rect>?>(null)
    var programOptionsFor by mutableStateOf<ProgramOptions?>(null)
    var renaming by mutableStateOf<AppFolder?>(null)
    var switchApps by mutableStateOf<HomePanel.SwitchApps?>(null)
    var controlCenterOpen by mutableStateOf(false)

    var initialFocusDone by mutableStateOf(false)
    var dockHasFocus by mutableStateOf(false)
    var continueHasFocus by mutableStateOf(false)
    /** Where focus goes after a program leaves a row, since it was on that program's tile. */
    var removedIndex by mutableStateOf<Int?>(null)
    /** A tile that should take focus as soon as it exists: where an app just moved to, say. */
    var pendingFocus by mutableStateOf<String?>(null)
    /** Focus was asked for while the dock was scrolled away, so it goes there once the dock is back. */
    var dockFocusOwed by mutableStateOf<DockFocus?>(null)
    /** Back's press began here, so its release is ours to act on. Read only when keys arrive. */
    private var backPressed = false
    private val repeats = DirectionRepeat()

    val firstFocus = FocusRequester()
    val settingsFocus = FocusRequester()
    // Continue Watching keeps at most twelve slots. A removal keeps the
    // next tile in reach, even when the start of the row is off screen.
    private val programFocus = mutableMapOf<Int, FocusRequester>()
    fun continueTile(index: Int) = programFocus.getOrPut(index) { FocusRequester() }
    val dockRow = FocusRequester()
    val continueRow = FocusRequester()
    private val tileFocus = mutableMapOf<String, FocusRequester>()

    val editor = HomeEditor()
    val motion = BrowseMotion(browsingBelow)
    private val navigating get() = motion.running || scroll.state.isScrollInProgress
    // Horizontal focus can start a bring-into-view operation with no
    // vertical displacement. Keep the cached glass in that case.
    val motionPressure = MotionPressure()
    val liveFrost = LiveFrost(
        compactAt = motionPressure::onDraw,
        overStage = { motion.position.floatValue == 0f && scroll.value == 0f },
        dockMoving = { motion.running || (scroll.state.isScrollInProgress && scroll.value > 0f) },
    )

    // Horizontal moves may not scroll at all. Give the lift and backdrop
    // priority over provider and prefetch work, without a timer per press.
    private var quietAt = 0L
    suspend fun awaitIdleForRefresh() = awaitNavigationIdle(
        quietInMs = { quietAt - SystemClock.uptimeMillis() },
    ) { navigating }

    /** One requester per home screen item, so focus can follow one that moved in Edit Home Screen. */
    fun focusFor(key: String): FocusRequester = tileFocus.getOrPut(key) { FocusRequester() }

    /** The requester for [key] if its tile has ever been shown. */
    fun knownFocus(key: String): FocusRequester? = tileFocus[key]

    fun resetRemote() {
        repeats.reset()
        backPressed = false
        quietAt = 0L
    }

    /** Removed apps must not retain requesters for the life of the launcher. */
    fun retainFocusTargets(items: Set<String>, packages: Set<String>) {
        tileFocus.keys.removeAll { it !in items && it !in packages }
    }

    /** Closes whatever is open over the home screen. */
    fun closeOverlays() {
        optionsFor = null
        folderOptionsFor = null
        programOptionsFor = null
        renaming = null
        openFolderId = null
        controlCenterOpen = false
        switchApps = null
    }

    /**
     * Home pressed while already home: everything closes, and focus is to go to the first app, as on tvOS.
     * True when it was below the top row, where focus waits for the scroll back up that leaving those rows
     * starts, as a second scroll would cancel that one. Otherwise focus is the caller's to move.
     */
    fun closeForHome(drop: () -> Unit): Boolean {
        if (editor.editing) drop()
        val wasBelow = browsingBelow
        closeOverlays()
        browsingBelow = false
        if (wasBelow) dockFocusOwed = DockFocus.FirstApp
        return wasBelow
    }

    /**
     * The dock hands focus arriving from outside it to the tile last focused there, which is right for Up
     * and Back but not for Home, so a second request, once focus is inside, moves it on to the first app.
     */
    suspend fun focusFirstApp() {
        repeat(2) {
            runCatching { firstFocus.requestFocus() }
            withFrameNanos { }
        }
    }

    /** Restore focus after scrolling so the automatic focus scroll doesn't fight the return animation. */
    fun returnToDock() {
        if (scroll.value == 0f || !browsingBelow) focusDock() else dockFocusOwed = DockFocus.LastApp
        browsingBelow = false
    }

    /** Focus back to the top row, on the app last focused there if it's still around. */
    fun focusDock() {
        // The app last focused there can be gone by now, which leaves its requester unattached.
        val previous = focusedApp.value?.let { knownFocus(it.packageName) }
        if (previous == null || runCatching { previous.requestFocus() }.isFailure) {
            runCatching { firstFocus.requestFocus() }
        }
    }

    /**
     * Back climbs to the top row from anywhere, to the app last focused there. While moving an app, it
     * drops the app, keeping the new arrangement.
     */
    private fun back(drop: () -> Unit) {
        when {
            editor.editing -> drop()
            !dockHasFocus -> returnToDock()
        }
    }

    /** The home screen's own answer to a key, ahead of Compose's focus handling; true when it's taken. */
    fun onKey(event: KeyEvent, sounds: UiSounds?, drop: () -> Unit): Boolean {
        // Taken here, ahead of Compose, which would otherwise treat Back as a focus move of its own and
        // send focus somewhere unexpected. Acts on a press that began here, not on the release of one
        // that closed an app or a menu.
        if (event.key == Key.Back) {
            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) backPressed = true
            if (event.type == KeyEventType.KeyUp && backPressed) {
                backPressed = false
                if (!event.nativeKeyEvent.isCanceled) back(drop)
            }
            return true
        }
        // In Edit Home Screen the D-pad moves the lifted app rather than focus, and Select drops it.
        if (!editor.editing) {
            if (event.type != KeyEventType.KeyDown) {
                repeats.reset()
                return false
            }
            return when (event.key) {
                Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown -> {
                    val now = SystemClock.uptimeMillis()
                    quietAt = now + 180L
                    val key = event.nativeKeyEvent
                    val vertical = event.key == Key.DirectionUp || event.key == Key.DirectionDown
                    !repeats.accept(key.keyCode, key.repeatCount, key.eventTime, vertical, now)
                }
                else -> false
            }
        }
        val direction = when (event.key) {
            Key.DirectionLeft -> HomeEditor.Direction.Left
            Key.DirectionRight -> HomeEditor.Direction.Right
            Key.DirectionUp -> HomeEditor.Direction.Up
            Key.DirectionDown -> HomeEditor.Direction.Down
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                if (event.type == KeyEventType.KeyUp) drop()
                return true
            }
            else -> return false
        }
        if (event.type == KeyEventType.KeyDown && editor.move(direction)) sounds?.move()
        return true
    }
}

/** Kept across a trip to Settings and back: whether the user was below the top row, and which folder was open. */
@Composable
internal fun rememberHomeScreenState(): HomeScreenState {
    return rememberSaveable(
        saver = listSaver(
            save = { listOf(it.browsingBelow, it.openFolderId, it.scroll.value) },
            restore = { HomeScreenState(it[0] as Boolean, it[1] as String?, HomeScroll(it[2] as Float)) },
        ),
    ) { HomeScreenState(browsingBelow = false, openFolderId = null, scroll = HomeScroll()) }
}

/** Where focus goes in the dock once it's scrolled back into view. */
internal enum class DockFocus { FirstApp, LastApp }

/** A program held down in a row, for [ProgramOptionsDialog]. */
internal class ProgramOptions(
    val item: UpNextItem,
    val bounds: Rect,
    val removable: Boolean,
)
