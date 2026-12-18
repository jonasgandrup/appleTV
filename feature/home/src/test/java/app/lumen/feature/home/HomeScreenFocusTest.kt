package app.lumen.feature.home

import android.view.KeyEvent.KEYCODE_BACK
import android.view.KeyEvent.KEYCODE_DPAD_CENTER
import android.view.KeyEvent.KEYCODE_DPAD_DOWN
import android.view.KeyEvent.KEYCODE_DPAD_LEFT
import android.view.KeyEvent.KEYCODE_DPAD_RIGHT
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Where focus goes on the real home screen as the remote is used, and as the screen changes under it.
 * Android 12, so the glass is drawn without the shaders Robolectric can't run; focus works the same
 * either way.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [32], qualifiers = "w960dp-h540dp-land-xhdpi")
class HomeScreenFocusTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var home: HomeScreenRobot

    @Before
    fun setUp() {
        home = HomeScreenRobot(compose, folder.root)
        home.install("Alpha", "Bravo", "Charlie", "Delta", "Echo")
        home.arrange(topRow = listOf("Alpha", "Bravo"), grid = listOf("Charlie", "Delta", "Echo"))
    }

    @After
    fun tearDown() = home.close()

    /** Presses [key] and waits for focus to land on [label], as a person would before pressing on. */
    private fun step(key: Int, label: String) {
        home.press(key)
        home.assertFocusOn(label)
    }

    @Test
    fun aProgressRefreshKeepsFocusOnTheSameProgram() {
        val first = program("tv.alpha", "First")
        home.programs.watching = listOf(first, program("tv.bravo", "Second", progress = 0.1f))
        home.show()
        home.assertContinueWatching("First", "Second")
        step(KEYCODE_DPAD_DOWN, "First")
        step(KEYCODE_DPAD_RIGHT, "Second")
        val updated = program("tv.bravo", "Second", progress = 0.6f)
        home.programs.watching = listOf(first, updated)
        home.programs.watchNextChanges.value++
        home.waitUntil({ "Updated progress was never shown" }) {
            home.viewModel.continueWatching.value.lastOrNull() === updated
        }
        home.pause()
        home.assertFocusOn("Second")
    }

    @Test
    fun `focus starts on the first app in the top row`() {
        home.show()
        home.assertFocusOn("Alpha")
    }

    @Test
    fun `back from the grid goes to the app last focused in the top row`() {
        home.show()
        step(KEYCODE_DPAD_RIGHT, "Bravo")
        step(KEYCODE_DPAD_DOWN, "Delta")
        home.press(KEYCODE_BACK)
        home.assertFocusOn("Bravo")
    }

    @Test
    fun `an app moved to the top row takes focus with it`() {
        home.show()
        step(KEYCODE_DPAD_DOWN, "Charlie")
        step(KEYCODE_DPAD_RIGHT, "Delta")
        home.openMenu()
        home.choose("Move to", "Top Row")
        home.assertSavedTopRow("Alpha", "Bravo", "Delta")
        home.assertFocusOn("Delta")
        home.pause()
        // Along the top row, where it now is.
        step(KEYCODE_DPAD_LEFT, "Bravo")
    }

    @Test
    fun `an app moved from the top row to the home screen takes focus to the end of the grid`() {
        home.show()
        home.openMenu()
        home.choose("Move to", "Home Screen")
        home.assertSavedGrid("Charlie", "Delta", "Echo", "Alpha")
        home.assertFocusOn("Alpha")
        home.pause()
        // Next to it, the Settings tile that ends the grid.
        step(KEYCODE_DPAD_RIGHT, "Settings")
    }

    @Test
    fun `a new folder opens to be named, and closing it lands on the folder`() {
        home.show()
        step(KEYCODE_DPAD_DOWN, "Charlie")
        home.openMenu()
        home.choose("Move to", "New Folder")
        home.assertFocusOver("Charlie")
        home.press(KEYCODE_BACK)
        home.assertFocusOn("New Folder")
    }

    @Test
    fun `hiding an app sends focus to the first other app in the top row`() {
        home.show()
        home.openMenu()
        home.choose("Hide App")
        home.assertFocusOn("Bravo")
    }

    @Test
    fun `in Edit Home Screen focus follows the app being moved, and Select keeps where it's left`() {
        home.show()
        home.openMenu()
        home.choose("Edit Home Screen")
        step(KEYCODE_DPAD_RIGHT, "Alpha")
        // Down into the grid, under the column it left.
        step(KEYCODE_DPAD_DOWN, "Alpha")
        home.press(KEYCODE_DPAD_CENTER)
        home.assertSavedTopRow("Bravo")
        home.assertSavedGrid("Charlie", "Alpha", "Delta", "Echo")
        home.assertFocusOn("Alpha")
    }

    @Test
    fun `back from the Move to list returns to Move to`() {
        home.show()
        home.openMenu()
        home.select("Move to")
        home.assertFocusOver("Home Screen")
        home.press(KEYCODE_BACK)
        home.assertFocusOver("Move to")
    }

    @Test
    fun `home brings focus back to the first app from the grid, not the one last focused in the top row`() {
        home.show()
        step(KEYCODE_DPAD_RIGHT, "Bravo")
        step(KEYCODE_DPAD_DOWN, "Delta")
        step(KEYCODE_DPAD_RIGHT, "Echo")
        home.homePresses.tryEmit(Unit)
        home.assertFocusOn("Alpha")
    }

    @Test
    fun `home brings focus back to the first app from along the top row`() {
        home.show()
        step(KEYCODE_DPAD_RIGHT, "Bravo")
        home.homePresses.tryEmit(Unit)
        home.assertFocusOn("Alpha")
    }

    @Test
    fun `an app uninstalled from the top row while it has focus sends focus to the first app`() {
        home.show()
        step(KEYCODE_DPAD_RIGHT, "Bravo")
        home.uninstall("Bravo")
        home.assertFocusOn("Alpha")
    }

    @Test
    fun `an app uninstalled from the grid while it has focus sends focus back to the top row`() {
        home.show()
        step(KEYCODE_DPAD_RIGHT, "Bravo")
        step(KEYCODE_DPAD_DOWN, "Delta")
        home.uninstall("Delta")
        home.assertFocusOn("Bravo")
    }

    @Test
    fun `a program removed from Continue Watching hands focus to the one that takes its place`() {
        home.programs.watching = listOf(program("tv.alpha", "First"), program("tv.bravo", "Second"), program("tv.charlie", "Third"))
        home.show()
        home.assertContinueWatching("First", "Second", "Third")
        step(KEYCODE_DPAD_DOWN, "First")
        step(KEYCODE_DPAD_RIGHT, "Second")
        home.openMenu()
        home.choose("Remove from Continue Watching")
        home.assertContinueWatching("First", "Third")
        home.assertFocusOn("Third")
    }

    @Test
    fun `the last program removed from Continue Watching sends focus back to the top row`() {
        home.programs.watching = listOf(program("tv.alpha", "Only"))
        home.show()
        home.assertContinueWatching("Only")
        step(KEYCODE_DPAD_RIGHT, "Bravo")
        step(KEYCODE_DPAD_DOWN, "Only")
        home.openMenu()
        home.choose("Remove from Continue Watching")
        home.assertContinueWatching()
        home.assertFocusOn("Bravo")
    }
}
