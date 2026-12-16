package xendroid.compose

import android.os.BatteryManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xendroid.compose.core.BatteryReadout
import xendroid.compose.ui.ingame.LaunchFailure
import xendroid.compose.ui.ingame.shouldShowClearShaderCache

class BatteryReadoutV052Test {
    @Test
    fun minutesToFullIsNullWhenZeroOrUnknown() {
        assertEquals(45, BatteryReadout.minutesToFull(45 * 60_000L))
        assertEquals(1, BatteryReadout.minutesToFull(20_000L))
        assertNull(BatteryReadout.minutesToFull(0L))
        assertNull(BatteryReadout.minutesToFull(-1L))
        assertNull(BatteryReadout.minutesToFull(null))
        // Even if 0 is passed directly to line(), "full in 0 min" is suppressed.
        assertEquals("PWR plugged in · BAT 100%", BatteryReadout.line(null, 100, pluggedIn = true, minutesLeft = null, minutesToFull = 0))
    }

    @Test
    fun batteryStatusFullOrNotChargingShowsPluggedIn() {
        assertTrue(isBatteryNotChargingStatus(BatteryManager.BATTERY_STATUS_FULL))
        assertTrue(isBatteryNotChargingStatus(BatteryManager.BATTERY_STATUS_NOT_CHARGING))
        assertFalse(isBatteryNotChargingStatus(BatteryManager.BATTERY_STATUS_CHARGING))
        assertFalse(isBatteryNotChargingStatus(BatteryManager.BATTERY_STATUS_DISCHARGING))
        assertFalse(isBatteryNotChargingStatus(BatteryManager.BATTERY_STATUS_UNKNOWN))
    }

    @Test
    fun submissionRateSamplerWaitsForFullOneSecondWindow() {
        var reads = 0
        val sampler = SubmissionRateSampler(previousCount = 100L, previousNs = 1_000_000_000L)

        // 250 ms, 500 ms, 999 ms: must not sample or emit jittery sub-second rates.
        assertNull(sampler.sample(1_250_000_000L) { reads++; 105L })
        assertNull(sampler.sample(1_500_000_000L) { reads++; 115L })
        assertNull(sampler.sample(1_999_999_999L) { reads++; 159L })
        assertEquals(0, reads)

        // At >= 1 s elapsed, samples once and computes exact per-second rate.
        val rate1 = sampler.sample(2_000_000_000L) { reads++; 160L }
        assertEquals(60.0, rate1!!, 1e-9)
        assertEquals(1, reads)

        // Holds rate during the next sub-second ticks until another >= 1 s window elapses.
        assertEquals(60.0, sampler.sample(2_250_000_000L) { reads++; 170L }!!, 1e-9)
        assertEquals(1, reads)

        val rate2 = sampler.sample(3_000_000_000L) { reads++; 190L }
        assertEquals(30.0, rate2!!, 1e-9)
        assertEquals(2, reads)
    }

    @Test
    fun launchFailureClearShaderCacheShownOnlyForCoreOrDriverWithNonZeroCacheAndCallback() {
        assertTrue(shouldShowClearShaderCache(LaunchFailure.Kind.CORE, 1024L, hasAction = true))
        assertTrue(shouldShowClearShaderCache(LaunchFailure.Kind.DRIVER, 4096L, hasAction = true))

        assertFalse(shouldShowClearShaderCache(LaunchFailure.Kind.CORE, 0L, hasAction = true))
        assertFalse(shouldShowClearShaderCache(LaunchFailure.Kind.DRIVER, -1L, hasAction = true))
        assertFalse(shouldShowClearShaderCache(LaunchFailure.Kind.CORE, 1024L, hasAction = false))
        assertFalse(shouldShowClearShaderCache(LaunchFailure.Kind.BUSY, 1024L, hasAction = true))
        assertFalse(shouldShowClearShaderCache(LaunchFailure.Kind.RECOVERY, 1024L, hasAction = true))
        assertFalse(shouldShowClearShaderCache(LaunchFailure.Kind.OTHER, 1024L, hasAction = true))
    }
}
