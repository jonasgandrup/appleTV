package app.lumen.core.system

import java.io.DataInput
import java.io.DataOutput
import java.io.IOException

/** Home only. Timings are in milliseconds. Null means no valid samples yet. */
data class PerformanceReport(
    val enabled: Boolean,
    val frames: Int = 0,
    val missed: Int = 0,
    val lostReports: Long = 0,
    val p95: Int? = null,
    val worst: Int? = null,
    val horizontal: Int? = null,
    val vertical: Int? = null,
    val response: Int? = null,
    val responses: Int = 0,
    val gpu: Int? = null,
    val draw: Int? = null,
    val medianResponse: Int? = null,
    val refreshHz: Float? = null,
    val heapUsedMiB: Long? = null,
    val heapLimitMiB: Long? = null,
)

/**
 * Fixed memory per process. Only relative durations and direction buckets
 * survive a session. No wall clock, raw key codes or app identifiers.
 */
internal class FrameHistory(private val capacity: Int = 1800) {
    private val total = IntArray(capacity)
    private val draw = IntArray(capacity)
    private val gpu = IntArray(capacity)
    private val response = IntArray(capacity)
    private val direction = IntArray(capacity)
    private val missed = IntArray(capacity)
    private val lost = IntArray(capacity)
    private val fields = arrayOf(total, draw, gpu, response, direction, missed, lost)
    private var size = 0
    private var next = 0

    // Events and frames can reach the listener in a different order. Never
    // attribute an already-started frame to a later remote press.
    private var dispatched = -1L
    private var event = -1L
    private var axis = 0

    fun resetInput() {
        dispatched = -1L
        event = -1L
    }

    fun key(vertical: Boolean, sentNs: Long, dispatchNs: Long, repeat: Boolean) {
        axis = if (vertical) 2 else 1
        dispatched = dispatchNs
        event = if (!repeat && sentNs in 0..dispatchNs) sentNs else -1L
    }

    fun frame(start: Long, duration: Long, budget: Long, drawNs: Long, gpuNs: Long, skipped: Int) {
        if (start <= 0 || !valid(duration) || duration == 0L || budget <= 0) return
        val afterKey = dispatched >= 0 && start >= dispatched
        val navigating = afterKey && start - dispatched < 500_000_000L
        total[next] = ms(duration)
        draw[next] = ms(drawNs)
        gpu[next] = ms(gpuNs)
        lost[next] = skipped.coerceAtLeast(0)
        missed[next] = if (duration > budget) 1 else 0
        direction[next] = if (navigating) axis else 0
        response[next] = if (afterKey && event >= 0 && start - dispatched < 1_000_000_000L) {
            ms(start - event + duration)
        } else -1
        if (afterKey) event = -1L
        next = (next + 1) % capacity
        if (size < capacity) size++
    }

    // Some vendor drivers return a pending fence or a negative duration.
    private fun valid(ns: Long) = ns in 0..60_000_000_000L
    private fun ms(ns: Long) = if (valid(ns)) ((ns + 500_000) / 1_000_000).toInt() else -1

    /** Sort on the worker only when a report is requested, never per frame. */
    fun report(enabled: Boolean): PerformanceReport {
        val scratch = IntArray(size)
        fun sortSamples(values: IntArray, axis: Int = 0): Int {
            var n = 0
            for (i in 0 until size) {
                if (values[i] >= 0 && (axis == 0 || direction[i] == axis)) scratch[n++] = values[i]
            }
            scratch.sort(0, n)
            return n
        }
        fun p95(values: IntArray, axis: Int = 0): Int? {
            val n = sortSamples(values, axis)
            return if (n == 0) null else scratch[(95 * n - 1) / 100]
        }
        // The same samples as response P95. Copy before the next percentile
        // reuses scratch. No additional frame data is stored or written.
        val count = sortSamples(response)
        val responseP95 = if (count == 0) null else scratch[(95 * count - 1) / 100]
        val median = if (count == 0) null else (scratch[(count - 1) / 2] + scratch[count / 2] + 1) / 2
        return PerformanceReport(
            enabled, size, missed.sum(), lost.sumOf { it.toLong() },
            p95(total), total.maxOrNull()?.takeIf { size > 0 },
            p95(total, 1), p95(total, 2), responseP95,
            count, p95(gpu), p95(draw), median,
        )
    }

    fun save(out: DataOutput) {
        out.writeInt(size)
        out.writeInt(next)
        for (field in fields) for (i in 0 until size) out.writeInt(field[i])
    }

    fun restore(input: DataInput) {
        size = input.readInt()
        next = input.readInt()
        if (size !in 0..capacity || next !in 0 until capacity || size < capacity && next != size) {
            throw IOException("Invalid frame history")
        }
        for (field in fields) for (i in 0 until size) field[i] = input.readInt()
        resetInput()
    }
}
