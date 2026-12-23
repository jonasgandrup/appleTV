package app.lumen.feature.settings

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lumen.core.apps.AppRepository
import app.lumen.core.settings.LauncherSettings
import app.lumen.core.settings.SettingsRepository
import app.lumen.core.settings.WallpaperLibrary
import app.lumen.core.system.HomeProfiler
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Walks the pages as the remote does: open, change something, and go back to where it was opened from. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w960dp-h540dp-land-television-xhdpi")
class SettingsScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var settings: SettingsRepository

    @Before fun open() {
        val context = compose.activity
        settings = SettingsRepository(File(context.filesDir, "test.preferences_pb"), CoroutineScope(Dispatchers.IO))
        val model = SettingsViewModel(settings, AppRepository(context, CoroutineScope(Dispatchers.Default)), WallpaperLibrary(context))
        compose.setContent { SettingsScreen(model, HomeProfiler(context)) }
    }

    private fun row(title: String) = compose.onNode(hasText(title) and hasClickAction())

    /** Saving hops between a background thread and this one, which has to be let run in between. */
    private fun waitFor(condition: () -> Boolean) = compose.waitUntil(5_000) {
        compose.waitForIdle()
        condition()
    }

    private fun saved(expected: (LauncherSettings) -> Boolean) = waitFor { runBlocking { expected(settings.settings.first()) } }

    private fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    @Test fun startsOnTheFirstTopic() {
        compose.waitForIdle()
        row("Appearance").assertIsFocused()
        compose.onNodeWithText("System").assertIsDisplayed()
    }

    @Test fun aSwitchSavesAndShowsItsNewValue() {
        row("Appearance").performClick()
        row("Clock").performClick()
        saved { !it.showClock }
        waitFor { compose.onAllNodes(hasText("Clock") and hasText("Off")).fetchSemanticsNodes().isNotEmpty() }
        row("Clock").performClick()
        saved { it.showClock }
    }

    @Test fun backReturnsToTheRowThatOpenedThePage() {
        for (topic in listOf("Apps", "Sound", "Remote and Home Button", "System")) {
            row(topic).performClick()
            compose.waitForIdle()
            back()
            compose.waitForIdle()
            row(topic).assertIsFocused()
        }
    }

    @Test fun everyDeeperPageOpens() {
        row("Appearance").performClick()
        row("Wallpaper").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("GRADIENTS", ignoreCase = true).assertIsDisplayed()
        back(); compose.waitForIdle()
        back(); compose.waitForIdle()
        row("Apps").performClick()
        row("Hidden Apps").performClick()
        compose.onNodeWithText("No hidden apps.").assertIsDisplayed()
        back(); compose.waitForIdle()
        back(); compose.waitForIdle()
        row("System").performClick()
        row("Performance").performClick()
        compose.waitForIdle()
        row("Performance Mode").assertIsDisplayed()
    }
}
