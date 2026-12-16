package xendroid.compose.ui.x360

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class X360FocusTest {
    private val room = 9.5f

    @Test fun anOrdinaryTileGrowsTheUsualEightPercent() {
        assertEquals(0.08f, x360FocusGrow(194f, 146f, room), 1e-6f)
        assertEquals(0.08f, x360FocusGrow(234f, 166f, room), 1e-6f)
    }

    @Test fun aBigTileNeverGrowsPastTheRoomRoundIt() {
        for ((w, h) in listOf(806f to 458f, 398f to 302f, 602f to 146f)) {
            val grow = x360FocusGrow(w, h, room)
            assertTrue("$w x $h grew by $grow", grow <= 0.08f)
            assertTrue("$w x $h: ${w * grow / 2f} a side", w * grow / 2f <= room + 1e-3f && h * grow / 2f <= room + 1e-3f)
        }
        assertTrue(x360FocusGrow(806f, 458f, room) < 0.03f)
    }

    @Test fun aTileNotYetMeasuredGrowsTheUsualAmount() {
        assertEquals(0.08f, x360FocusGrow(0f, 0f, room), 1e-6f)
    }
}
