package xendroid.compose.ui.x360

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class X360SignInTest {
    private val t = X360SignInTimeline

    @Test fun theRingSlidesUpOpensHoldsClosesAndSlidesDown() {
        assertEquals(0f, t.rise(0f), 0f)
        assertEquals(1f, t.rise(t.RISE_MS), 1e-4f)
        // closed while it comes up, open for the hold, closed again before it goes
        assertEquals(0f, t.open(t.RISE_MS), 0f)
        assertEquals(0f, t.open(t.OPEN_START), 0f)
        assertEquals(1f, t.open(t.OPEN_START + t.OPEN_MS), 1e-4f)
        assertEquals(1f, t.open(t.HOLD_END), 1e-4f)
        assertEquals(0f, t.open(t.CLOSE_START + t.CLOSE_MS), 1e-4f)
        assertEquals(0f, t.open(t.LEAVE_START), 1e-4f)
        assertEquals(0f, t.leave(t.LEAVE_START), 0f)
        assertEquals(1f, t.leave(t.TOTAL_MS), 0f)
        assertTrue("held ${t.HOLD_END - (t.OPEN_START + t.OPEN_MS)} ms", t.HOLD_END - (t.OPEN_START + t.OPEN_MS) >= 2500f)
    }

    @Test fun theNameArrivesOnceThePillIsOpeningAndGoesBeforeItCloses() {
        assertEquals(0f, t.text(0f), 0f)
        assertEquals(0f, t.text(t.TEXT_START), 0f)
        assertEquals(1f, t.text(t.TEXT_START + t.TEXT_MS), 1e-4f)
        assertEquals(1f, t.text(t.HOLD_END), 1e-4f)
        assertEquals(0f, t.text(t.HOLD_END + t.TEXT_OUT_MS), 1e-4f)
        assertTrue(t.TEXT_START >= t.OPEN_START)
        assertTrue(t.HOLD_END + t.TEXT_OUT_MS <= t.CLOSE_START + t.CLOSE_MS / 2f)
        assertTrue(t.CLOSE_START + t.CLOSE_MS <= t.LEAVE_START)
    }

    @Test fun theRingDrawsAroundSettlesAndTheFlashIsBrief() {
        var last = 0f
        for (ms in 0..t.TOTAL_MS.toInt() step 20) {
            val ring = t.ring(ms.toFloat())
            assertTrue("ring runs backwards at $ms", ring >= last)
            last = ring
        }
        assertEquals(1f, t.ring(t.RING_START + t.RING_MS), 1e-4f)
        assertEquals(0f, t.settle(t.RING_START + t.RING_MS), 0f)
        assertEquals(1f, t.settle(t.TOTAL_MS), 0f)
        assertEquals(0f, t.flash(0f), 1e-4f)
        assertTrue(t.flash(t.RING_START + t.RING_MS + 180f) > 0.9f)
        assertEquals(0f, t.flash(t.TOTAL_MS), 1e-4f)
    }
}
