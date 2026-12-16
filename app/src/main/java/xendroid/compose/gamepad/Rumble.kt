package xendroid.compose.gamepad

import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.annotation.RequiresApi
import kotlin.math.roundToInt

/** U08/I04: how strongly a controller plays the guest's rumble; Off never vibrates. */
enum class RumbleIntensity(val label: String, val scale: Float) {
    OFF("Off", 0f), LOW("Low", 0.35f), MEDIUM("Medium", 0.7f), HIGH("High", 1f);

    fun next(): RumbleIntensity = entries[(ordinal + 1) % entries.size]

    companion object {
        fun parse(name: String?): RumbleIntensity = entries.firstOrNull { it.name == name } ?: MEDIUM
    }
}

/**
 * Android vibration amplitude (0 = stop, 1..255) for one slot's guest rumble [state]
 * (left motor shl 16 or right motor, 0..65535 each): one actuator, so the stronger
 * motor wins; any non-zero request stays perceptible (at least 1).
 */
fun rumbleAmplitude(state: Long, intensity: RumbleIntensity): Int {
    if (intensity == RumbleIntensity.OFF) return 0
    val left = (state shr 16) and 0xFFFF
    val right = state and 0xFFFF
    val strongest = maxOf(left, right)
    if (strongest == 0L) return 0
    return (strongest / 65535f * 255f * intensity.scale).roundToInt().coerceIn(1, 255)
}

/**
 * Dual-motor smooth rumble envelope for single-actuator Android vibrators:
 * - Decodes left (heavy low-frequency) and right (sharp high-frequency) 16-bit motor channels.
 * - Distinguishes motor character in waveform cadence (steady plateau for heavy left, crisp
 *   high-cadence pulse for sharp right, layered ripple when both run).
 * - Smooths attack and natural decay transitions across an ~18 ms window (`2 x 9 ms`) to avoid
 *   abrupt mechanical clicks on LRA motors, while cancelling immediately on pause/stop/disconnect.
 */
object RumbleEnvelope {
    const val RAMP_STEP_MS = 9L
    const val RAMP_WINDOW_MS = RAMP_STEP_MS * 2L
    const val SUSTAIN_STEP_MS = 16L
    const val SHARP_STEP_MS = 12L
    const val FALLBACK_SHOT_MS = 80L

    /** Planned waveform for one 50 ms rumble tick. */
    data class WaveformPlan(
        val timingsMs: LongArray,
        val amplitudes: IntArray,
        val trackedAmplitude: Int,
        val isCancel: Boolean = false,
        val isNoOp: Boolean = false,
    ) {
        val totalDurationMs: Long get() = timingsMs.sum()

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is WaveformPlan) return false
            return timingsMs.contentEquals(other.timingsMs) &&
                amplitudes.contentEquals(other.amplitudes) &&
                trackedAmplitude == other.trackedAmplitude &&
                isCancel == other.isCancel &&
                isNoOp == other.isNoOp
        }

        override fun hashCode(): Int {
            var result = timingsMs.contentHashCode()
            result = 31 * result + amplitudes.contentHashCode()
            result = 31 * result + trackedAmplitude
            result = 31 * result + isCancel.hashCode()
            result = 31 * result + isNoOp.hashCode()
            return result
        }
    }

    /** Per-actuator envelope state across ticks. */
    class Channel {
        var currentAmplitude: Int = 0
            private set

        fun step(state: Long, intensity: RumbleIntensity, hasAmplitudeControl: Boolean): WaveformPlan {
            val plan = plan(state, intensity, currentAmplitude, hasAmplitudeControl)
            currentAmplitude = plan.trackedAmplitude
            return plan
        }

        fun reset() {
            currentAmplitude = 0
        }
    }

    /** Extracts `(leftHeavy, rightSharp)` 0..65535 motor strengths from packed guest [state]. */
    fun decodeMotors(state: Long): Pair<Int, Int> {
        val left = ((state ushr 16) and 0xFFFFL).toInt()
        val right = (state and 0xFFFFL).toInt()
        return left to right
    }

    /** Scales a single 0..65535 motor strength by [intensity] into `0..255` (at least `1` when active). */
    fun motorAmplitude(raw: Int, intensity: RumbleIntensity): Int {
        if (intensity == RumbleIntensity.OFF || raw <= 0) return 0
        return (raw.coerceIn(0, 65535) / 65535f * 255f * intensity.scale).roundToInt().coerceIn(1, 255)
    }

    /** Computes a smooth, dual-motor [WaveformPlan] from [previousAmplitude] to [state]. */
    fun plan(
        state: Long,
        intensity: RumbleIntensity,
        previousAmplitude: Int,
        hasAmplitudeControl: Boolean,
    ): WaveformPlan {
        val prev = previousAmplitude.coerceIn(0, 255)
        if (intensity == RumbleIntensity.OFF) {
            return WaveformPlan(
                timingsMs = LongArray(0),
                amplitudes = IntArray(0),
                trackedAmplitude = 0,
                isCancel = prev > 0,
                isNoOp = prev == 0,
            )
        }
        val (leftRaw, rightRaw) = decodeMotors(state)
        val leftAmp = motorAmplitude(leftRaw, intensity)
        val rightAmp = motorAmplitude(rightRaw, intensity)
        val target = maxOf(leftAmp, rightAmp)

        if (target == 0) {
            if (prev == 0) {
                return WaveformPlan(LongArray(0), IntArray(0), trackedAmplitude = 0, isNoOp = true)
            }
            if (!hasAmplitudeControl) {
                return WaveformPlan(LongArray(0), IntArray(0), trackedAmplitude = 0, isCancel = true)
            }
            val d1 = (prev * 0.55f).roundToInt().coerceIn(1, 255)
            val d2 = (prev * 0.2f).roundToInt().coerceIn(0, 255)
            return WaveformPlan(
                timingsMs = longArrayOf(RAMP_STEP_MS, RAMP_STEP_MS, 2L),
                amplitudes = intArrayOf(d1, d2, 0),
                trackedAmplitude = 0,
            )
        }

        if (!hasAmplitudeControl) {
            return WaveformPlan(
                timingsMs = longArrayOf(FALLBACK_SHOT_MS),
                amplitudes = intArrayOf(255),
                trackedAmplitude = target,
            )
        }

        val timings = ArrayList<Long>(6)
        val amps = ArrayList<Int>(6)

        // ~18 ms smooth attack / transition ramp when amplitude changes between ticks.
        if (prev != target) {
            val step1 = (prev + (target - prev) * 0.4f).roundToInt().coerceIn(1, 255)
            val step2 = (prev + (target - prev) * 0.8f).roundToInt().coerceIn(1, 255)
            timings.add(RAMP_STEP_MS); amps.add(step1)
            timings.add(RAMP_STEP_MS); amps.add(step2)
        }

        // Dual-motor character cadence (~48 ms sustain overlapping the 50 ms loop).
        when {
            rightAmp > leftAmp -> {
                val dip = if (leftAmp > 0) {
                    maxOf((leftAmp * 0.8f).roundToInt(), (target * 0.45f).roundToInt()).coerceIn(1, target)
                } else {
                    (target * 0.42f).roundToInt().coerceIn(1, target)
                }
                timings.add(SHARP_STEP_MS); amps.add(target)
                timings.add(SHARP_STEP_MS); amps.add(dip)
                timings.add(SHARP_STEP_MS); amps.add(target)
                timings.add(SHARP_STEP_MS); amps.add(dip)
            }
            leftAmp > 0 && rightAmp > 0 -> {
                val floor = (target - rightAmp * 0.25f).roundToInt()
                    .coerceIn((leftAmp * 0.72f).roundToInt().coerceAtLeast(1), target)
                timings.add(SUSTAIN_STEP_MS); amps.add(target)
                timings.add(SUSTAIN_STEP_MS); amps.add(floor)
                timings.add(SUSTAIN_STEP_MS); amps.add(target)
            }
            else -> {
                // Heavy left motor only: steady low-frequency sustain.
                timings.add(SUSTAIN_STEP_MS); amps.add(target)
                timings.add(SUSTAIN_STEP_MS); amps.add(target)
                timings.add(SUSTAIN_STEP_MS); amps.add(target)
            }
        }

        return WaveformPlan(
            timingsMs = timings.toLongArray(),
            amplitudes = amps.toIntArray(),
            trackedAmplitude = target,
        )
    }

    @RequiresApi(33)
    private object Api33 {
        val mediaAttributes: VibrationAttributes by lazy {
            VibrationAttributes.createForUsage(VibrationAttributes.USAGE_MEDIA)
        }
    }

    private val legacyGameAudioAttributes: AudioAttributes by lazy {
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
    }

    /** Dispatches [plan] onto [vibrator] using media/game attributes for Android 13+ compatibility. */
    fun play(vibrator: Vibrator, plan: WaveformPlan, hasAmplitudeControl: Boolean) {
        if (plan.isNoOp) return
        if (plan.isCancel) {
            runCatching { vibrator.cancel() }
            return
        }
        val effect = if (hasAmplitudeControl && plan.timingsMs.isNotEmpty()) {
            VibrationEffect.createWaveform(plan.timingsMs, plan.amplitudes, -1)
        } else {
            val duration = plan.totalDurationMs.coerceAtLeast(1L)
            VibrationEffect.createOneShot(duration, VibrationEffect.DEFAULT_AMPLITUDE)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                vibrator.vibrate(effect, Api33.mediaAttributes)
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(effect, legacyGameAudioAttributes)
            }
        }
    }
}
