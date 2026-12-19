package app.lumen.core.system

import android.accessibilityservice.AccessibilityService
import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat
import app.lumen.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Google TV hard-wires the remote's Home button to its own launcher and offers no way to pick
 * a different default home. This service watches for the stock launcher's window coming to the
 * foreground (after Home, boot, or leaving an app) and immediately brings Lumen back on top.
 *
 * It reads only the package name of foreground windows; it never reads screen content.
 * Being bound by the system also exempts us from background-activity-start restrictions.
 *
 * It also opens recent apps on double-press and Control Center on hold. Apps can't
 * see the Home key themselves, so this is the only place that can tell a hold from a press. Of all
 * keys it sees it takes only Home, and sends a quick press straight to Atrium.
 */
class HomeOverrideService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var enabled = true
    private val redirects = HomeRedirectPolicy()
    /** The last app in front, excluding transient overlays and the stock home. */
    private var lastApp: String? = null
    private val handler = Handler(Looper.getMainLooper())
    /** The stock home appeared again too soon after a redirect, as a second quick press of Home makes it do. */
    private val redirectLater = Runnable { if (enabled && !HomeOverride.isSuspended()) redirect() }
    private val taps = HomeTapPolicy()
    // Only apps explicitly left with Home, held in memory for this service session.
    private val returnedFrom = mutableListOf<String>()
    private var homeDeadline: Long? = null
    private var homeHeld = false
    private val onHomeHeld = Runnable {
        if (homeDeadline == null || homeHeld || !enabled) return@Runnable
        homeHeld = true
        taps.reset()
        handler.removeCallbacks(redirectLater)
        runCatching { startActivity(HomeOverride.lumenHomeIntent(this).putExtra(HomeOverride.EXTRA_CONTROL_CENTER, true)) }
    }

    /** A Sleep Timer has nothing left to do once the TV sleeps by itself. */
    private val screenPower = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_ON) {
                if (redirects.screenOn() && enabled && !HomeOverride.isSuspended()) redirect(wake = true)
                return
            }
            redirects.screenOff(homeVisible = lastApp == packageName && enabled && !HomeOverride.isSuspended())
            taps.reset()
            SleepTimer.cancel()
            cancelHomePress()
            handler.removeCallbacks(redirectLater)
        }
    }

    override fun onServiceConnected() {
        instance = this
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON) }
        ContextCompat.registerReceiver(this, screenPower, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        scope.launch {
            SettingsRepository(this@HomeOverrideService).settings
                .map { it.homeOverride }
                .distinctUntilChanged()
                .collect {
                    enabled = it
                    if (!it) {
                        taps.reset()
                        returnedFrom.clear()
                        cancelHomePress()
                        redirects.otherWindow()
                        handler.removeCallbacks(redirectLater)
                    }
                }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return

        if (pkg !in StockLaunchers.packages) {
            // The user moved on from the stock home they asked for; resume redirecting.
            if (pkg !in TRANSIENT_PACKAGES) {
                redirects.otherWindow()
                HomeOverride.resume()
                lastApp = pkg
                handler.removeCallbacks(redirectLater)
            }
            return
        }
        if (!enabled || HomeOverride.isSuspended()) return

        val wait = redirects.stockDelay(SystemClock.elapsedRealtime()) ?: return
        if (wait > 0) {
            // Dropped, this would strand the user on the stock home. Whatever comes to the front next cancels it.
            handler.removeCallbacks(redirectLater)
            handler.postDelayed(redirectLater, wait)
            return
        }
        redirect()
    }

    private fun redirect(direct: Boolean = false, switchApps: Boolean = false, wake: Boolean = false): Boolean {
        handler.removeCallbacks(redirectLater)
        val fromApp = lastApp != null && lastApp != packageName
        if (direct && fromApp) lastApp?.let {
            returnedFrom.remove(it)
            returnedFrom.add(0, it)
            if (returnedFrom.size > 6) returnedFrom.removeAt(returnedFrom.lastIndex)
        }
        val home = HomeOverride.lumenHomeIntent(this).putExtra(HomeOverride.EXTRA_FROM_APP, fromApp)
        if (switchApps) home.putStringArrayListExtra(HomeOverride.EXTRA_SWITCH_APPS, ArrayList(returnedFrom))
        if (wake) home.putExtra(HomeOverride.EXTRA_WAKE, true)
        return runCatching {
            // Keep the native tile zoom on launch. On return, skip the intermediate
            // Google TV window and let Android scale and fade the existing windows.
            val options = if (direct && fromApp) {
                ActivityOptions.makeCustomAnimation(this, R.anim.return_home, R.anim.leave_app).toBundle()
            } else {
                // A fallback or wake must not crossfade through Google TV.
                home.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
                null
            }
            startActivity(home, options)
            redirects.redirected(SystemClock.elapsedRealtime(), direct || wake)
        }.isSuccess
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_HOME || !enabled) return false
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                // Use the remote's clock. A busy main thread can deliver both events together.
                if (homeDeadline == null || (event.repeatCount == 0 && !event.isLongPress)) {
                    cancelHomePress()
                    val deadline = event.downTime + ViewConfiguration.getLongPressTimeout()
                    homeDeadline = deadline
                    handler.postAtTime(onHomeHeld, deadline)
                }
                if (event.isLongPress) onHomeHeld.run()
            }
            KeyEvent.ACTION_UP -> {
                val deadline = homeDeadline ?: return true
                if (!event.isCanceled) {
                    if (event.eventTime >= deadline) onHomeHeld.run()
                    if (!homeHeld) {
                        val switch = taps.doubleTap(event.downTime, event.eventTime)
                        if (HomeOverride.isSuspended() || !redirect(direct = true, switchApps = switch)) {
                            taps.reset()
                            performGlobalAction(GLOBAL_ACTION_HOME)
                        }
                    }
                } else taps.reset()
                cancelHomePress()
            }
        }
        return true
    }

    private fun cancelHomePress() {
        handler.removeCallbacks(onHomeHeld)
        homeDeadline = null
        homeHeld = false
    }

    override fun onInterrupt() {
        taps.reset()
        cancelHomePress()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        runCatching { unregisterReceiver(screenPower) }
        handler.removeCallbacks(onHomeHeld)
        handler.removeCallbacks(redirectLater)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        /** The running service, while it's turned on. */
        @Volatile
        private var instance: HomeOverrideService? = null

        /** Puts the TV to sleep; false when the service isn't turned on. */
        internal fun sleep(): Boolean = instance?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) ?: false

        /** Overlays that appear on top of other apps and shouldn't end a suspension. */
        private val TRANSIENT_PACKAGES = setOf("com.android.systemui", "android")
    }
}
