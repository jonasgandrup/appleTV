package app.lumen.launcher

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.os.PowerManager
import android.view.View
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
        val app = application as LumenApplication
        app.startDiscovery()
        val services = app.container
        val container = services.value
        if (savedInstanceState == null) requestPanel(intent)
        // Keep the theme's black launch preview. Once Compose owns the
        // full screen, its opaque loading, wallpaper and stage layers cover
        // the window. Avoid another full-screen fill behind every frame.
        window.setBackgroundDrawable(null)
        if (container == null || container.home.value.loading) {
            // Let Android draw the existing mark while discovery runs. Defer
            // Compose initialization until both the first traversal and the
            // catalog are ready. Home still owns the fully-drawn signal.
            // Keep the launch mark, but let the first hardware draw use
            // an opaque image instead of compiling a stroked circle shader.
            val mark = object : View(this) {
                private val logo = launchMark(resources.displayMetrics.density)

                override fun onDraw(canvas: Canvas) {
                    canvas.drawColor(Color.BLACK)
                    canvas.drawBitmap(logo, (width - logo.width) * 0.5f, (height - logo.height) * 0.5f, null)
                }
            }
            setContentView(mark)
            mark.post {
                app.onWindowLaidOut()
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

/** Same radius and stroke as ic_launcher_foreground, at the display density. */
private fun launchMark(dp: Float): Bitmap {
    val side = 2 * kotlin.math.ceil(20f * dp).toInt()
    val logo = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    logo.eraseColor(Color.BLACK)
    logo.setHasAlpha(false)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 5f * dp
    }
    Canvas(logo).drawCircle(side / 2f, side / 2f, 17f * dp, paint)
    return logo
}
