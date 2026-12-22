package app.lumen.feature.home

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeSemanticsTest {
    private val window = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
    private val keys = AccessibilityServiceInfo.CAPABILITY_CAN_REQUEST_FILTER_KEY_EVENTS

    @Test fun onlyTheWindowShortcutQualifies() {
        assertTrue(canSkipRowDetails("home", "home", false, window, keys))
        assertFalse(canSkipRowDetails("home", null, false, window, keys))
        assertFalse(canSkipRowDetails("home", "other", false, window, keys))
        assertFalse(canSkipRowDetails("home", "home", true, window, keys))
    }

    @Test fun changedServiceContractsKeepTheCompleteTree() {
        val content = AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        val read = AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT
        assertFalse(canSkipRowDetails("home", "home", false, window or content, keys))
        assertFalse(canSkipRowDetails("home", "home", false, window, keys or read))
    }
}
