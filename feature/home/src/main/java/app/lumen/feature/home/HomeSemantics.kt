package app.lumen.feature.home

import android.accessibilityservice.AccessibilityServiceInfo
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.lumen.core.system.HomeOverride

/**
 * The Home shortcut observes window changes only. With it as the sole service,
 * Compose still walks every poster and grid tile whenever their bounds move.
 * Keep the full tree for all other configurations, including unknown services.
 */
@Composable
internal fun homeRowSemantics(): Modifier {
    return if (Build.VERSION.SDK_INT >= 33) observeHomeServices() else Modifier
}

@RequiresApi(33)
@Composable
private fun observeHomeServices(): Modifier {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(AccessibilityManager::class.java) }
        ?: return Modifier
    val home = remember(context) { HomeOverride.serviceComponent(context) }
    var windowOnly by remember(manager, home) { mutableStateOf(false) }
    DisposableEffect(manager, home) {
        fun refresh() {
            windowOnly = try {
                manager.onlyHomeShortcut(home)
            } catch (_: SecurityException) {
                false
            }
        }
        val services = AccessibilityManager.AccessibilityServicesStateChangeListener { refresh() }
        val touch = AccessibilityManager.TouchExplorationStateChangeListener { refresh() }
        manager.addAccessibilityServicesStateChangeListener(services)
        manager.addTouchExplorationStateChangeListener(touch)
        refresh()
        onDispose {
            manager.removeAccessibilityServicesStateChangeListener(services)
            manager.removeTouchExplorationStateChangeListener(touch)
        }
    }
    return if (windowOnly) Modifier.clearAndSetSemantics {} else Modifier
}

@RequiresApi(33)
private fun AccessibilityManager.onlyHomeShortcut(home: String): Boolean {
    if (!isEnabled) return false
    val service = getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        .singleOrNull() ?: return false
    return canSkipRowDetails(
        home, service.id, isTouchExplorationEnabled, service.eventTypes, service.capabilities,
    )
}

// Even our own service must get full semantics if its permissions or event types ever change.
internal fun canSkipRowDetails(
    home: String,
    soleService: String?,
    touchExploration: Boolean,
    eventTypes: Int,
    capabilities: Int,
): Boolean = !touchExploration && soleService == home &&
    eventTypes == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
    capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT == 0
