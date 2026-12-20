package app.lumen.core.system

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.AtomicFile
import android.view.FrameMetrics
import android.view.KeyEvent
import android.view.Window
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One process-wide worker owns the history. No per-frame Compose updates, logging or disk writes. */
class HomeProfiler(context: Context) {
    private val worker = Handler(HandlerThread("Atrium frames", android.os.Process.THREAD_PRIORITY_BACKGROUND)
        .apply { start() }.looper)
    private val state = MutableStateFlow<PerformanceReport?>(null)
    val report = state.asStateFlow()

    private lateinit var file: AtomicFile
    private var history = FrameHistory()
    private var enabled = true
    private var refreshHz: Float? = null
    @Volatile private var active: Window.OnFrameMetricsAvailableListener? = null

    init {
        worker.post {
            file = AtomicFile(File(context.noBackupFilesDir, "home-frames-v1"))
            try {
                DataInputStream(file.openRead().buffered()).use { input ->
                    enabled = input.readBoolean()
                    history.restore(input)
                }
            } catch (_: IOException) {
                history = FrameHistory()
            }
            state.value = history.report(enabled)
        }
    }

    /** Called only while Home is resumed. FrameMetrics reuses its object between callbacks. */
    fun start(window: Window): () -> Unit {
        val hz = window.decorView.display?.refreshRate?.takeIf { it in 1f..500f } ?: 60f
        val period = (1_000_000_000.0 / hz).toLong()
        val listener = object : Window.OnFrameMetricsAvailableListener {
            override fun onFrameMetricsAvailable(window: Window, m: FrameMetrics, skipped: Int) {
                if (active !== this || !enabled) return
                val deadline = if (Build.VERSION.SDK_INT >= 31) m.getMetric(FrameMetrics.DEADLINE) else -1
                val gpu = if (Build.VERSION.SDK_INT >= 31) m.getMetric(FrameMetrics.GPU_DURATION) else -1
                history.frame(
                    m.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP),
                    m.getMetric(FrameMetrics.TOTAL_DURATION),
                    if (deadline > 0) deadline else period,
                    m.getMetric(FrameMetrics.DRAW_DURATION), gpu, skipped,
                )
            }
        }
        worker.post {
            refreshHz = hz
            history.resetInput()
        }
        active = listener
        window.addOnFrameMetricsAvailableListener(listener, worker)
        // Android can briefly have two launcher windows. Detach exactly the
        // listener installed on this window, even if a newer one took over.
        return {
            window.removeOnFrameMetricsAvailableListener(listener)
            if (active === listener) {
                active = null
                worker.post {
                    history.resetInput()
                    checkpoint()
                }
            }
        }
    }

    fun onKey(key: KeyEvent) {
        if (key.action != KeyEvent.ACTION_DOWN) return
        val listener = active ?: return
        val vertical = when (key.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> true
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> false
            else -> return
        }
        val dispatch = System.nanoTime()
        val sent = key.eventTime * 1_000_000L
        val repeat = key.repeatCount != 0
        worker.post {
            if (active === listener) history.key(vertical, sent, dispatch, repeat)
        }
    }

    fun toggle() {
        worker.post {
            enabled = !enabled
            checkpoint()
        }
    }

    fun clear() {
        worker.post {
            history = FrameHistory()
            checkpoint()
        }
    }

    private fun checkpoint() {
        // Snapshot when leaving Home. No per-frame memory queries or disk
        // persistence of device characteristics.
        val runtime = Runtime.getRuntime()
        state.value = history.report(enabled).copy(
            refreshHz = refreshHz,
            heapUsedMiB = (runtime.totalMemory() - runtime.freeMemory()) / 1_048_576,
            heapLimitMiB = runtime.maxMemory() / 1_048_576,
        )
        try {
            val stream = file.startWrite()
            try {
                val out = DataOutputStream(stream.buffered())
                out.writeBoolean(enabled)
                history.save(out)
                out.flush()
                file.finishWrite(stream)
            } catch (e: IOException) {
                file.failWrite(stream)
                throw e
            }
        } catch (_: IOException) {
            // Home still works with a full disk. Keep the report in memory.
        }
    }
}
