package app.lumen.core.system

import org.junit.Assert.*
import org.junit.Test

class HomeRedirectPolicyTest {
    @Test fun firstTapIsImmediateAndAHoldOrSleepBreaksThePair() {
        val taps = HomeTapPolicy()
        assertFalse(taps.doubleTap(10, 110))
        assertTrue(taps.doubleTap(460, 530))
        assertFalse(taps.doubleTap(600, 700))
        assertFalse(taps.doubleTap(1051, 1200))
        taps.reset()
        assertFalse(taps.doubleTap(1220, 1300))
    }

    private val policy = HomeRedirectPolicy()

    @Test fun onlyHomeOrStockCanArmOneWakeReturn() {
        policy.screenOff()
        assertFalse(policy.screenOn())
        policy.screenOff(homeVisible = true)
        assertTrue(policy.screenOn())
        assertFalse(policy.screenOn())
        policy.screenOff(homeVisible = true)
        policy.otherWindow()
        assertFalse(policy.screenOn())
        policy.screenOff()
        assertNull(policy.stockDelay(42))
        assertTrue(policy.screenOn())
        assertFalse(policy.screenOn())
    }

    @Test fun anotherForegroundAppCancelsWakeAndSleepClearsOldDebounce() {
        policy.redirected(1000, direct = false)
        policy.screenOff()
        assertNull(policy.stockDelay(1020))
        policy.otherWindow()
        assertFalse(policy.screenOn())
        assertEquals(0L, policy.stockDelay(1050))
    }

    @Test fun oneFastRecoveryAfterATapThenLimitRepeatRedirects() {
        policy.redirected(1000, direct = true)
        assertEquals(80L, policy.stockDelay(1040))
        assertEquals(0L, policy.stockDelay(1120))
        policy.redirected(1120, direct = false)
        assertEquals(740L, policy.stockDelay(1130))
        assertEquals(0L, policy.stockDelay(1870))
    }
}
