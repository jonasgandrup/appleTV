package app.lumen.launcher

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PerformanceHintManager
import android.os.Process
import android.view.FrameMetrics
import android.view.Window
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.LifecycleResumeEffect

/** Report UI work from completed frames only. No polling and no idle frame requests. */
@Composable
internal fun FrameHints(window: Window) {
    if (Build.VERSION.SDK_INT < 31) return
    LifecycleResumeEffect(window) {
        val stop = watchFrames(window)
        onPauseOrDispose { stop?.invoke() }
    }
}

@RequiresApi(31)
private fun watchFrames(window: Window): (() -> Unit)? {
    val manager = window.context.getSystemService(PerformanceHintManager::class.java) ?: return null
    val hz = window.decorView.display?.refreshRate?.takeIf { it in 20f..240f } ?: return null
    // Allow a quarter refresh for input through display-list recording.
    // The remaining time belongs to RenderThread and the GPU.
    val budget = (250_000_000.0 / hz).toLong()
    val session = manager.createHintSession(intArrayOf(Process.myTid()), budget) ?: return null
    var closed = false
    val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
        val ui = metrics.getMetric(FrameMetrics.INPUT_HANDLING_DURATION) +
            metrics.getMetric(FrameMetrics.ANIMATION_DURATION) +
            metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) +
            metrics.getMetric(FrameMetrics.DRAW_DURATION)
        if (!closed && ui > 0) session.reportActualWorkDuration(ui)
    }
    window.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper()))
    return {
        closed = true
        window.removeOnFrameMetricsAvailableListener(listener)
        session.close()
    }
}
