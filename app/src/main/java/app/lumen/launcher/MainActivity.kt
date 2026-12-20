package app.lumen.launcher

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.PowerManager
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import app.lumen.core.apps.TopShelfRepository
import app.lumen.core.system.HomeOverride
import app.lumen.feature.home.HomePanel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

class MainActivity : ComponentActivity() {

    /** True when Home was pressed inside another app rather than on the home screen. */
    private val homePresses = MutableSharedFlow<Boolean>(extraBufferCapacity = 1)
    private val panelRequests = MutableSharedFlow<HomePanel>(replay = 1, extraBufferCapacity = 1)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Opened from Google TV's list of apps, Atrium lands in an ordinary task; brought back by Home, in a
        // home task. Android keeps one copy in each, so two whole home screens, with their artwork and
        // timers, would stay alive at once. Only the newest is wanted.
        live?.get()?.takeIf { it !== this && !it.isFinishing }?.finishAndRemoveTask()
        live = WeakReference(this)
        val services = (application as LumenApplication).container
        val container = services.value
        if (savedInstanceState == null) requestPanel(intent)
        // Keep the theme's black launch preview. Once Compose owns the
        // full screen, its opaque loading, wallpaper and stage layers cover
        // the window. Avoid another full-screen fill behind every frame.
        window.setBackgroundDrawable(null)
        if (container == null || (savedInstanceState == null && container.home.value.loading)) {
            // Let Android draw the existing mark while discovery runs. Defer
            // Compose initialization until both the first traversal and the
            // catalog are ready. Home still owns the fully-drawn signal.
            val mark = ImageView(this).apply {
                setBackgroundColor(Color.BLACK)
                scaleType = ImageView.ScaleType.CENTER
                setImageResource(R.drawable.ic_launcher_foreground)
            }
            setContentView(mark)
            mark.post {
                lifecycleScope.launch {
                    val ready = services.filterNotNull().first()
                    ready.home.first { !it.loading }
                    if (!isFinishing) showLauncher(ready)
                }
            }
        } else {
            showLauncher(container)
        }
        // For the apps' own artwork on the stage. Android stops asking after the user declines twice.
        if (checkSelfPermission(TopShelfRepository.PERMISSION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(TopShelfRepository.PERMISSION), 0)
        }
    }

    private fun showLauncher(container: AppContainer) {
        setContent { LumenApp(container, homePresses, panelRequests, window) }
    }

    override fun onStart() {
        super.onStart()
        (application as LumenApplication).container.value?.onShown()
    }

    override fun onStop() {
        super.onStop()
        // An older activity being replaced cannot release the new one's rows.
        if (live?.get() !== this) return
        // The screen going off stops this too, but then nothing else wants the memory.
        val asleep = !getSystemService(PowerManager::class.java).isInteractive
        (application as LumenApplication).container.value?.onHidden(asleep)
    }

    override fun onDestroy() {
        if (live?.get() === this) live = null
        super.onDestroy()
    }

    /** Home pressed (or the override service redirected) while Lumen is already running. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(HomeOverride.EXTRA_WAKE, false) || requestPanel(intent)) return
        if (intent.hasCategory(Intent.CATEGORY_HOME)) homePresses.tryEmit(intent.getBooleanExtra(HomeOverride.EXTRA_FROM_APP, false))
    }

    private fun requestPanel(intent: Intent): Boolean {
        val panel = when {
            intent.getBooleanExtra(HomeOverride.EXTRA_CONTROL_CENTER, false) -> HomePanel.ControlCenter
            else -> HomePanel.SwitchApps(intent.getStringArrayListExtra(HomeOverride.EXTRA_SWITCH_APPS) ?: return false)
        }
        return panelRequests.tryEmit(panel)
    }

    private companion object {
        /** The newest home screen. */
        var live: WeakReference<MainActivity>? = null
    }
}
