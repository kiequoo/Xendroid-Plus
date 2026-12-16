package xendroid.compose.gamepad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RumbleEnvelopeTest {
    private fun motors(left: Int, right: Int): Long = ((left.toLong() and 0xFFFFL) shl 16) or (right.toLong() and 0xFFFFL)

    @Test fun decodesAndScalesLeftHeavyVsRightSharpChannels() {
        assertEquals(65535 to 12345, RumbleEnvelope.decodeMotors(motors(65535, 12345)))
        assertEquals(255, RumbleEnvelope.motorAmplitude(65535, RumbleIntensity.HIGH))
        assertEquals(179, RumbleEnvelope.motorAmplitude(65535, RumbleIntensity.MEDIUM))
        assertEquals(1, RumbleEnvelope.motorAmplitude(1, RumbleIntensity.LOW))
        assertEquals(0, RumbleEnvelope.motorAmplitude(0, RumbleIntensity.HIGH))
        assertEquals(0, RumbleEnvelope.motorAmplitude(65535, RumbleIntensity.OFF))
    }

    @Test fun distinguishesHeavyLeftSteadyPlateauFromSharpRightCadence() {
        // Steady state (previous == target) to isolate sustain cadence.
        val heavyLeft = RumbleEnvelope.plan(
            state = motors(65535, 0),
            intensity = RumbleIntensity.HIGH,
            previousAmplitude = 255,
            hasAmplitudeControl = true,
        )
        assertFalse(heavyLeft.isCancel)
        assertFalse(heavyLeft.isNoOp)
        assertEquals(listOf(255, 255, 255), heavyLeft.amplitudes.toList())
        assertEquals(listOf(16L, 16L, 16L), heavyLeft.timingsMs.toList())

        val sharpRight = RumbleEnvelope.plan(
            state = motors(0, 65535),
            intensity = RumbleIntensity.HIGH,
            previousAmplitude = 255,
            hasAmplitudeControl = true,
        )
        assertFalse(sharpRight.isCancel)
        assertFalse(sharpRight.isNoOp)
        assertEquals(4, sharpRight.amplitudes.size)
        assertEquals(listOf(12L, 12L, 12L, 12L), sharpRight.timingsMs.toList())
        assertEquals(255, sharpRight.amplitudes[0])
        assertTrue(sharpRight.amplitudes[1] < sharpRight.amplitudes[0])
        assertEquals(255, sharpRight.amplitudes[2])
        assertEquals(sharpRight.amplitudes[1], sharpRight.amplitudes[3])
    }

    @Test fun smoothsAttackAndNaturalDecayInEighteenMillisecondWindow() {
        val channel = RumbleEnvelope.Channel()

        // Attack from 0 -> 255 starts with two 9 ms ramp steps (18 ms) strictly rising to target.
        val attack = channel.step(motors(65535, 0), RumbleIntensity.HIGH, hasAmplitudeControl = true)
        assertEquals(18L, attack.timingsMs.take(2).sum())
        assertTrue(attack.amplitudes[0] in 1 until 255)
        assertTrue(attack.amplitudes[1] in (attack.amplitudes[0] + 1) until 255)
        assertEquals(255, attack.amplitudes[2])
        assertEquals(255, channel.currentAmplitude)

        // Natural stop (target == 0) emits an ~18 ms decay tail ending at 0 instead of hard clipping.
        val decay = channel.step(0L, RumbleIntensity.HIGH, hasAmplitudeControl = true)
        assertFalse(decay.isCancel)
        assertFalse(decay.isNoOp)
        assertEquals(0, decay.trackedAmplitude)
        assertEquals(0, channel.currentAmplitude)
        assertEquals(0, decay.amplitudes.last())
        assertTrue(decay.amplitudes[0] > decay.amplitudes[1])
        assertEquals(RumbleEnvelope.RAMP_WINDOW_MS, decay.timingsMs.take(2).sum())

        // Subsequent idle tick is a no-op.
        val idle = channel.step(0L, RumbleIntensity.HIGH, hasAmplitudeControl = true)
        assertTrue(idle.isNoOp)
    }

    @Test fun cancelsCleanlyWhenTurnedOffOrWithoutAmplitudeControl() {
        val channel = RumbleEnvelope.Channel()
        channel.step(motors(65535, 0), RumbleIntensity.HIGH, hasAmplitudeControl = false)
        assertEquals(255, channel.currentAmplitude)

        // Without amplitude control, stopping cancels immediately.
        val cancelNoAmp = channel.step(0L, RumbleIntensity.HIGH, hasAmplitudeControl = false)
        assertTrue(cancelNoAmp.isCancel)
        assertEquals(0, channel.currentAmplitude)

        // Switching intensity to OFF cancels immediately even with amplitude control.
        channel.step(motors(65535, 0), RumbleIntensity.MEDIUM, hasAmplitudeControl = true)
        assertTrue(channel.currentAmplitude > 0)
        val cancelOff = channel.step(motors(65535, 0), RumbleIntensity.OFF, hasAmplitudeControl = true)
        assertTrue(cancelOff.isCancel)
        assertEquals(0, channel.currentAmplitude)
    }
}
