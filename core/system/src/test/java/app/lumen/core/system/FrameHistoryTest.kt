package app.lumen.core.system

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class FrameHistoryTest {
    private val ms = 1_000_000L
    private fun FrameHistory.sample(at: Long, length: Long, skipped: Int = 0) =
        frame(at * ms, length * ms, 16 * ms, 3 * ms, -1, skipped)

    @Test fun remoteMedianUsesOnlyValidTapsAndSurvivesHistoryRestore() {
        val history = FrameHistory(4)
        assertNull(history.report(true).medianResponse)
        for ((i, duration) in listOf(70, 10, 30, 11).withIndex()) {
            val at = (i + 1L) * 100
            history.key(true, at * ms, at * ms, false)
            history.sample(at, duration.toLong())
        }
        assertEquals(21, history.report(true).medianResponse)
        assertEquals(70, history.report(true).response)
        history.sample(510, 100)
        val bytes = ByteArrayOutputStream()
        history.save(DataOutputStream(bytes))
        val copy = FrameHistory(4)
        copy.restore(DataInputStream(ByteArrayInputStream(bytes.toByteArray())))
        assertEquals(11, copy.report(true).medianResponse)
        assertEquals(30, copy.report(true).response)
    }

    @Test fun rollingWindowEvictsAllFieldsTogether() {
        val history = FrameHistory(2)
        history.key(false, 1 * ms, 2 * ms, false)
        history.sample(3, 82, 6)
        history.sample(700, 16)
        history.sample(800, 17, 2)
        val r = history.report(true)
        assertEquals(2, r.frames)
        assertEquals(1, r.missed)
        assertEquals(17, r.worst)
        assertEquals(2L, r.lostReports)
        assertNull(r.horizontal)
        assertNull(r.response)
        assertNull(r.gpu)
    }

    @Test fun nextFrameUsesKeyTimestampOnceAndExcludesEarlierDraws() {
        val history = FrameHistory()
        history.key(true, 90 * ms, 100 * ms, false)
        history.sample(98, 42)
        history.sample(110, 14)
        history.sample(140, 21)
        history.key(false, 180 * ms, 185 * ms, true)
        history.sample(190, 8)
        val r = history.report(false)
        assertEquals(1, r.responses)
        assertEquals(34, r.response)
        assertEquals(21, r.vertical)
        assertEquals(8, r.horizontal)
        assertEquals(2, r.missed)
    }

    @Test fun longIdlePausesAndBackgroundingNeverCountAsRemoteLatency() {
        val history = FrameHistory()
        history.key(true, 1, 2, false)
        history.sample(2000, 25)
        history.key(false, 2001 * ms, 2004 * ms, false)
        history.resetInput()
        history.sample(2010, 20)
        assertNull(history.report(true).response)
        assertNull(history.report(true).horizontal)
    }

    @Test fun percentilesAndDeadlineUseRealSamples() {
        val history = FrameHistory()
        repeat(20) { history.frame(10L, (it+1) * ms, 20 * ms, 0, 5 * ms, 0) }
        history.frame(10L, Long.MAX_VALUE, 20 * ms, 0, 0, 0)
        val r = history.report(true)
        assertEquals(19, r.p95)
        assertEquals(20, r.worst)
        assertEquals(5, r.gpu)
        assertEquals(0, r.missed)
    }

    @Test fun restoreKeepsRingOrderWithoutCarryingOverInput() {
        val history = FrameHistory(2)
        history.sample(90, 12)
        history.sample(110, 50)
        history.sample(130, 9)
        val bytes = ByteArrayOutputStream()
        history.save(DataOutputStream(bytes))
        val copy = FrameHistory(2)
        copy.restore(DataInputStream(ByteArrayInputStream(bytes.toByteArray())))
        assertEquals(history.report(true), copy.report(true))
        copy.sample(180, 11)
        assertEquals(11, copy.report(true).worst)
    }

    @Test(expected = IOException::class) fun invalidStorageIsRejected() {
        FrameHistory().restore(DataInputStream(ByteArrayInputStream(ByteArray(8) { -1 })))
    }
}
