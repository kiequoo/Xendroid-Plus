package xendroid.compose.gamepad

import android.view.KeyEvent
import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xendroid.compose.gamepad.AnalogTriggers.AxisRange
import xendroid.compose.gamepad.SonyPadLayout.DeviceSignals

class SonyPadLayoutTest {
    @Test fun detectionIgnoresXboxOdinAndModernHidPlayStation() {
        // Xbox controller (vendor 0x045E): never remapped even with arbitrary ranges.
        val xbox = DeviceSignals(
            vendorId = 0x045E,
            hasButtonCOrZ = true,
            hasRxOrRy = true,
            hasStandardTriggers = false,
        )
        assertFalse(SonyPadLayout.needsButtonRemap(xbox))
        assertFalse(SonyPadLayout.needsTriggerRemap(xbox))
        assertFalse(SonyPadLayout.needsRemap(xbox))

        // AYN Odin built-in controller (non-Sony vendor): never remapped.
        val odin = DeviceSignals(
            vendorId = 0x1234,
            hasButtonCOrZ = false,
            hasRxOrRy = true,
            hasStandardTriggers = false,
            zIsUnsignedTrigger = true,
            rzIsUnsignedTrigger = true,
        )
        assertFalse(SonyPadLayout.needsRemap(odin))

        // Modern kernel with hid-playstation + vendor .kl: standard triggers and no BUTTON_C/Z.
        val modernSony = DeviceSignals(
            vendorId = SonyPadLayout.SONY_VENDOR_ID,
            hasButtonCOrZ = false,
            hasRxOrRy = true,
            hasStandardTriggers = true,
        )
        assertFalse(SonyPadLayout.needsRemap(modernSony))

        // Modern hid-playstation without .kl: unsigned 0..1 Z/RZ triggers + signed RX/RY right stick, no C/Z.
        val hidPlayStationGeneric = DeviceSignals(
            vendorId = SonyPadLayout.SONY_VENDOR_ID,
            hasButtonCOrZ = false,
            hasRxOrRy = true,
            hasStandardTriggers = false,
            zIsUnsignedTrigger = true,
            rzIsUnsignedTrigger = true,
        )
        assertFalse(SonyPadLayout.needsRemap(hidPlayStationGeneric))
    }

    @Test fun detectsBrokenSonyGenericKlByButtonsOrMissingTriggerAxes() {
        val brokenButtonsAndAxes = DeviceSignals(
            vendorId = SonyPadLayout.SONY_VENDOR_ID,
            hasButtonCOrZ = true,
            hasRxOrRy = true,
            hasStandardTriggers = false,
        )
        assertTrue(SonyPadLayout.needsButtonRemap(brokenButtonsAndAxes))
        assertTrue(SonyPadLayout.needsTriggerRemap(brokenButtonsAndAxes))
        assertTrue(SonyPadLayout.needsRemap(brokenButtonsAndAxes))

        val brokenAxesOnly = DeviceSignals(
            vendorId = SonyPadLayout.SONY_VENDOR_ID,
            hasButtonCOrZ = false,
            hasRxOrRy = true,
            hasStandardTriggers = false,
        )
        assertFalse(SonyPadLayout.needsButtonRemap(brokenAxesOnly))
        assertTrue(SonyPadLayout.needsTriggerRemap(brokenAxesOnly))
        assertTrue(SonyPadLayout.needsRemap(brokenAxesOnly))
    }

    @Test fun remapsSonyGenericKlButtonsToStandardXboxKeyCodes() {
        // Face buttons: Square/Cross/Circle/Triangle
        assertEquals(KeyEvent.KEYCODE_BUTTON_X, SonyPadLayout.remapKeyCode(KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(KeyEvent.KEYCODE_BUTTON_A, SonyPadLayout.remapKeyCode(KeyEvent.KEYCODE_BUTTON_B))
        assertEquals(KeyEvent.KEYCODE_BUTTON_B, SonyPadLayout.remapKeyCode(KeyEvent.KEYCODE_BUTTON_C))
        assertEquals(KeyEvent.KEYCODE_BUTTON_Y, SonyPadLayout.remapKeyCode(KeyEvent.KEYCODE_BUTTON_X))

        // Bumpers & digital triggers
        assertEquals(KeyEvent.KEYCODE_BUTTON_L1, SonyPadLayout.remapKeyCode(KeyEvent.KEYCODE_BUTTON_Y))
        assertEquals(KeyEvent.KEYCODE_BUTTON_R1, SonyPadLayout.remapKeyCode(KeyEvent.KEYCODE_BUTTON_Z))
        assertEquals(KeyEvent.KEYCODE_BUTTON_L2, SonyPadLayout.remapKeyCode(KeyEvent.KEYCODE_BUTTON_L1))
        assertEquals(KeyEvent.KEYCODE_BUTTON_R2, SonyPadLayout.remapKeyCode(KeyEvent.KEYCODE_BUTTON_R1))

        // Share / Options / L3 / R3
        assertEquals(KeyEvent.KEYCODE_BUTTON_SELECT, SonyPadLayout.remapKeyCode(KeyEvent.KEYCODE_BUTTON_L2))
        assertEquals(KeyEvent.KEYCODE_BUTTON_START, SonyPadLayout.remapKeyCode(KeyEvent.KEYCODE_BUTTON_R2))
        assertEquals(KeyEvent.KEYCODE_BUTTON_THUMBL, SonyPadLayout.remapKeyCode(KeyEvent.KEYCODE_BUTTON_SELECT))
        assertEquals(KeyEvent.KEYCODE_BUTTON_THUMBR, SonyPadLayout.remapKeyCode(KeyEvent.KEYCODE_BUTTON_START))

        // Unmapped / D-pad / PS Mode pass through untouched
        assertEquals(KeyEvent.KEYCODE_BUTTON_MODE, SonyPadLayout.remapKeyCode(KeyEvent.KEYCODE_BUTTON_MODE))
        assertEquals(KeyEvent.KEYCODE_DPAD_UP, SonyPadLayout.remapKeyCode(KeyEvent.KEYCODE_DPAD_UP))
    }

    @Test fun normalizesSonyRxRyTriggersAndPreservesRightStickOnZAndRz() {
        val signals = DeviceSignals(
            vendorId = SonyPadLayout.SONY_VENDOR_ID,
            hasButtonCOrZ = true,
            hasRxOrRy = true,
            hasStandardTriggers = false,
        )
        val ranges = mapOf(
            MotionEvent.AXIS_Z to AxisRange(-1f, 1f),
            MotionEvent.AXIS_RZ to AxisRange(-1f, 1f),
            MotionEvent.AXIS_RX to AxisRange(-1f, 1f),
            MotionEvent.AXIS_RY to AxisRange(-1f, 1f),
        )
        // Resting triggers report -1f -> 0f; half-pulled RX reports 0f -> 0.5f; full RT reports 1f -> 1f.
        val values = mapOf(
            MotionEvent.AXIS_X to 0.25f,
            MotionEvent.AXIS_Y to -0.5f,
            MotionEvent.AXIS_Z to 0.7f,
            MotionEvent.AXIS_RZ to -0.3f,
            MotionEvent.AXIS_RX to 0f,
            MotionEvent.AXIS_RY to 1f,
        )
        val axes = SonyPadLayout.resolvePadAxes(signals, ranges) { values[it] ?: 0f }
        assertEquals(0.25f, axes.lx, 0.001f)
        assertEquals(-0.5f, axes.ly, 0.001f)
        assertEquals(0.7f, axes.rx, 0.001f)
        assertEquals(-0.3f, axes.ry, 0.001f)
        assertEquals(0.5f, axes.lt, 0.001f)
        assertEquals(1.0f, axes.rt, 0.001f)

        // At rest (-1f on both RX/RY) -> 0f triggers
        val rest = SonyPadLayout.resolvePadAxes(
            signals,
            ranges,
        ) { axis -> if (axis == MotionEvent.AXIS_RX || axis == MotionEvent.AXIS_RY) -1f else 0f }
        assertEquals(0f, rest.lt, 0.001f)
        assertEquals(0f, rest.rt, 0.001f)

        // Unsigned 0..1 RX/RY also normalize cleanly
        assertEquals(0.4f, SonyPadLayout.normalizeTrigger(0.4f, AxisRange(0f, 1f)), 0.001f)
        assertEquals(0f, SonyPadLayout.normalizeTrigger(Float.NaN, AxisRange(-1f, 1f)), 0.001f)
    }
}
