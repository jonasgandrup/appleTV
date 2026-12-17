package app.lumen.core.system

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * What the Home Button service does with what it's told: when the stock home comes to the front, and
 * when Home is pressed or held. Time is the main thread's, moved on by hand.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class HomeOverrideServiceTest {
    private lateinit var service: HomeOverrideService

    @Before
    fun start() {
        service = Robolectric.setupService(HomeOverrideService::class.java)
        // The clock starts near zero here, which on a TV it never is: past the first redirect's debounce.
        pass(1_000)
    }

    @After
    fun stop() {
        HomeOverride.resume()
    }

    @Test
    fun `the stock home coming to the front brings Atrium back`() {
        cameToFront(GOOGLE_TV)
        val intent = startedActivity()
        assertEquals(Intent.ACTION_MAIN, intent?.action)
        assertTrue(intent!!.hasCategory(Intent.CATEGORY_HOME))
        assertEquals(service.packageName, intent.`package`)
        assertFalse("Nothing else was in front", intent.getBooleanExtra(HomeOverride.EXTRA_FROM_APP, true))
    }

    @Test
    fun `says when Home was pressed inside an app`() {
        cameToFront(APP)
        cameToFront(GOOGLE_TV)
        assertTrue(startedActivity()!!.getBooleanExtra(HomeOverride.EXTRA_FROM_APP, false))
    }

    @Test
    fun `every stock launcher is redirected`() {
        StockLaunchers.packages.forEach { launcher ->
            pass(1_000)
            cameToFront(launcher)
            assertTrue(launcher, startedActivity() != null)
        }
    }

    @Test
    fun `the stock home soon after a redirect is redirected once the debounce is over, not dropped`() {
        cameToFront(GOOGLE_TV)
        assertTrue(startedActivity() != null)
        pass(200)
        cameToFront(GOOGLE_TV)
        assertNull("Too soon after the last", startedActivity())
        pass(549)
        assertNull(startedActivity())
        pass(1)
        assertTrue("Left on the stock home", startedActivity() != null)
    }

    @Test
    fun `an app coming to the front calls off a waiting redirect`() {
        cameToFront(GOOGLE_TV)
        startedActivity()
        pass(200)
        cameToFront(GOOGLE_TV)
        cameToFront(APP)
        pass(1_000)
        assertNull(startedActivity())
    }

    @Test
    fun `the stock home asked for stays until another app comes to the front`() {
        HomeOverride.suspend()
        cameToFront(GOOGLE_TV)
        assertNull(startedActivity())
        cameToFront(APP)
        pass(1_000)
        cameToFront(GOOGLE_TV)
        assertTrue("Redirecting again", startedActivity() != null)
    }

    @Test
    fun `system overlays over the stock home don't end its stay`() {
        HomeOverride.suspend()
        cameToFront("com.android.systemui")
        cameToFront(GOOGLE_TV)
        assertNull(startedActivity())
    }

    @Test
    fun `other kinds of event are ignored`() {
        val event = AccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED).apply { packageName = GOOGLE_TV }
        service.onAccessibilityEvent(event)
        idle()
        assertNull(startedActivity())
    }

    @Test
    fun `a quick press of Home is passed on as Home`() {
        assertTrue(service.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_HOME)))
        pass(100)
        assertTrue(service.onKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_HOME)))
        assertEquals(listOf(AccessibilityService.GLOBAL_ACTION_HOME), globalActions())
        assertNull(startedActivity())
    }

    @Test
    fun `holding Home opens Control Center and isn't passed on`() {
        service.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_HOME))
        pass(500)
        // The key repeats while held; that starts nothing more.
        service.onKeyEvent(KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_HOME, 1))
        service.onKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_HOME))
        assertTrue(startedActivity()!!.getBooleanExtra(HomeOverride.EXTRA_CONTROL_CENTER, false))
        assertNull(startedActivity())
        assertEquals(emptyList<Int>(), globalActions())
    }

    @Test
    fun `other keys are left alone`() {
        assertFalse(service.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER)))
        assertFalse(service.onKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK)))
    }

    private fun cameToFront(packageName: String) {
        service.onAccessibilityEvent(AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply { this.packageName = packageName })
        idle()
    }

    private fun startedActivity(): Intent? = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity

    private fun globalActions(): List<Int> = shadowOf(service).globalActionsPerformed

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private companion object {
        const val GOOGLE_TV = "com.google.android.apps.tv.launcherx"
        const val APP = "com.example.video"
    }
}
