package xendroid.compose.gamepad

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import java.util.concurrent.ConcurrentHashMap

/**
 * Normalizes Sony DualShock 4 / DualSense (`vendorId == 0x054C`) controllers when Android
 * falls back to `Generic.kl` (older kernels without `hid-playstation` / vendor `.kl`).
 *
 * Xbox, AYN Odin, and modern kernels with `hid-playstation` (`AXIS_LTRIGGER`/`AXIS_RTRIGGER`,
 * no `KEYCODE_BUTTON_C`/`KEYCODE_BUTTON_Z`) pass through untouched.
 */
object SonyPadLayout {
    const val SONY_VENDOR_ID = 0x054C

    private val INSPECTED_AXES = intArrayOf(
        MotionEvent.AXIS_Z,
        MotionEvent.AXIS_RZ,
        MotionEvent.AXIS_RX,
        MotionEvent.AXIS_RY,
        MotionEvent.AXIS_LTRIGGER,
        MotionEvent.AXIS_RTRIGGER,
        MotionEvent.AXIS_BRAKE,
        MotionEvent.AXIS_GAS,
    )

    /** Pure device capabilities inspected for JVM unit tests and runtime caching. */
    data class DeviceSignals(
        val vendorId: Int,
        val hasButtonCOrZ: Boolean,
        val hasRxOrRy: Boolean,
        val hasStandardTriggers: Boolean,
        val zIsUnsignedTrigger: Boolean = false,
        val rzIsUnsignedTrigger: Boolean = false,
    )

    private data class CachedDevice(val descriptor: String?, val signals: DeviceSignals)

    private val deviceCache = ConcurrentHashMap<Int, CachedDevice>()

    /** True when the Sony device exposes the broken `Generic.kl` button map (`BUTTON_C`/`BUTTON_Z`). */
    fun needsButtonRemap(signals: DeviceSignals): Boolean =
        signals.vendorId == SONY_VENDOR_ID && signals.hasButtonCOrZ

    /**
     * True when the Sony device maps L2/R2 to `AXIS_RX`/`AXIS_RY` without standard trigger axes
     * (`LTRIGGER`/`RTRIGGER`/`BRAKE`/`GAS`) and without `hid-playstation` unsigned `Z`/`RZ` triggers.
     */
    fun needsTriggerRemap(signals: DeviceSignals): Boolean =
        signals.vendorId == SONY_VENDOR_ID &&
            !signals.hasStandardTriggers &&
            signals.hasRxOrRy &&
            !(signals.zIsUnsignedTrigger && signals.rzIsUnsignedTrigger)

    fun needsRemap(signals: DeviceSignals): Boolean =
        needsButtonRemap(signals) || needsTriggerRemap(signals)

    /**
     * Remaps `Generic.kl` Sony HID buttons to standard Android Xbox-compatible keycodes:
     * - Square (`BUTTON_A`) -> `BUTTON_X`
     * - Cross (`BUTTON_B`) -> `BUTTON_A`
     * - Circle (`BUTTON_C`) -> `BUTTON_B`
     * - Triangle (`BUTTON_X`) -> `BUTTON_Y`
     * - L1 (`BUTTON_Y`) -> `BUTTON_L1`
     * - R1 (`BUTTON_Z`) -> `BUTTON_R1`
     * - L2 (`BUTTON_L1`) -> `BUTTON_L2`
     * - R2 (`BUTTON_R1`) -> `BUTTON_R2`
     * - Share (`BUTTON_L2`) -> `BUTTON_SELECT`
     * - Options (`BUTTON_R2`) -> `BUTTON_START`
     * - L3 (`BUTTON_SELECT`) -> `BUTTON_THUMBL`
     * - R3 (`BUTTON_START`) -> `BUTTON_THUMBR`
     */
    fun remapKeyCode(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_A -> KeyEvent.KEYCODE_BUTTON_X
        KeyEvent.KEYCODE_BUTTON_B -> KeyEvent.KEYCODE_BUTTON_A
        KeyEvent.KEYCODE_BUTTON_C -> KeyEvent.KEYCODE_BUTTON_B
        KeyEvent.KEYCODE_BUTTON_X -> KeyEvent.KEYCODE_BUTTON_Y
        KeyEvent.KEYCODE_BUTTON_Y -> KeyEvent.KEYCODE_BUTTON_L1
        KeyEvent.KEYCODE_BUTTON_Z -> KeyEvent.KEYCODE_BUTTON_R1
        KeyEvent.KEYCODE_BUTTON_L1 -> KeyEvent.KEYCODE_BUTTON_L2
        KeyEvent.KEYCODE_BUTTON_R1 -> KeyEvent.KEYCODE_BUTTON_R2
        KeyEvent.KEYCODE_BUTTON_L2 -> KeyEvent.KEYCODE_BUTTON_SELECT
        KeyEvent.KEYCODE_BUTTON_R2 -> KeyEvent.KEYCODE_BUTTON_START
        KeyEvent.KEYCODE_BUTTON_SELECT -> KeyEvent.KEYCODE_BUTTON_THUMBL
        KeyEvent.KEYCODE_BUTTON_START -> KeyEvent.KEYCODE_BUTTON_THUMBR
        else -> keyCode
    }

    /** Normalizes a trigger axis value within [range] (`-1..1` or `0..1`) to `0f..1f`. */
    fun normalizeTrigger(value: Float, range: AnalogTriggers.AxisRange?): Float {
        if (range == null || !value.isFinite()) return 0f
        val span = range.max - range.min
        if (!span.isFinite() || span <= 0f) return 0f
        return ((value - range.min) / span).coerceIn(0f, 1f)
    }

    /**
     * Resolves sticks and triggers for [signals], preserving [AnalogTriggers.resolvePadAxes] for
     * every other controller and remapping `AXIS_RX`/`AXIS_RY` to `lt`/`rt` (with `AXIS_Z`/`AXIS_RZ`
     * kept as right stick) when [needsTriggerRemap] holds.
     */
    fun resolvePadAxes(
        signals: DeviceSignals?,
        ranges: Map<Int, AnalogTriggers.AxisRange>,
        axis: (Int) -> Float,
    ): PadAxes {
        val base = AnalogTriggers.resolvePadAxes(ranges, axis)
        if (signals == null || !needsTriggerRemap(signals)) return base
        val rightX = if (ranges[MotionEvent.AXIS_Z]?.isSignedStick == true) axis(MotionEvent.AXIS_Z) else 0f
        val rightY = if (ranges[MotionEvent.AXIS_RZ]?.isSignedStick == true) axis(MotionEvent.AXIS_RZ) else 0f
        val lt = normalizeTrigger(axis(MotionEvent.AXIS_RX), ranges[MotionEvent.AXIS_RX])
        val rt = normalizeTrigger(axis(MotionEvent.AXIS_RY), ranges[MotionEvent.AXIS_RY])
        return base.copy(rx = rightX, ry = rightY, lt = lt, rt = rt)
    }

    fun invalidateDevice(deviceId: Int) {
        deviceCache.remove(deviceId)
    }

    fun clearCache() {
        deviceCache.clear()
    }

    private fun cachedSignals(device: InputDevice, motionSource: Int = InputDevice.SOURCE_JOYSTICK): DeviceSignals? {
        if (device.vendorId != SONY_VENDOR_ID) return null
        val descriptor = device.descriptor
        val cached = deviceCache[device.id]
        if (cached != null && cached.descriptor == descriptor) return cached.signals
        val signals = inspectDevice(device, motionSource)
        deviceCache[device.id] = CachedDevice(descriptor, signals)
        return signals
    }

    private fun inspectDevice(device: InputDevice, motionSource: Int): DeviceSignals {
        fun range(axis: Int) = device.getMotionRange(axis, motionSource) ?: device.getMotionRange(axis)
        val hasButtonCOrZ = runCatching {
            device.hasKeys(KeyEvent.KEYCODE_BUTTON_C, KeyEvent.KEYCODE_BUTTON_Z).any { it }
        }.getOrDefault(false)
        val hasStandardTriggers =
            range(MotionEvent.AXIS_LTRIGGER) != null ||
                range(MotionEvent.AXIS_RTRIGGER) != null ||
                range(MotionEvent.AXIS_BRAKE) != null ||
                range(MotionEvent.AXIS_GAS) != null
        val hasRxOrRy = range(MotionEvent.AXIS_RX) != null || range(MotionEvent.AXIS_RY) != null
        val zUnsigned = range(MotionEvent.AXIS_Z)?.let {
            AnalogTriggers.AxisRange(it.min, it.max).isUnsignedTrigger
        } == true
        val rzUnsigned = range(MotionEvent.AXIS_RZ)?.let {
            AnalogTriggers.AxisRange(it.min, it.max).isUnsignedTrigger
        } == true
        return DeviceSignals(
            vendorId = device.vendorId,
            hasButtonCOrZ = hasButtonCOrZ,
            hasRxOrRy = hasRxOrRy,
            hasStandardTriggers = hasStandardTriggers,
            zIsUnsignedTrigger = zUnsigned,
            rzIsUnsignedTrigger = rzUnsigned,
        )
    }

    /** Remaps [event] when it comes from a Sony pad with broken `Generic.kl` button mappings. */
    fun remapKeyEvent(event: KeyEvent): KeyEvent {
        val device = event.device ?: return event
        if (device.vendorId != SONY_VENDOR_ID) return event
        val signals = cachedSignals(device) ?: return event
        if (!needsButtonRemap(signals)) return event
        val remappedCode = remapKeyCode(event.keyCode)
        if (remappedCode == event.keyCode) return event
        return KeyEvent(
            event.downTime,
            event.eventTime,
            event.action,
            remappedCode,
            event.repeatCount,
            event.metaState,
            event.deviceId,
            event.scanCode,
            event.flags,
            event.source,
        )
    }

    /** Reads normalized [PadAxes] from [event], normalizing broken Sony `Generic.kl` triggers when detected. */
    fun readPadAxes(event: MotionEvent): PadAxes {
        val device = event.device ?: return AnalogTriggers.readPadAxes(event)
        if (device.vendorId != SONY_VENDOR_ID) return AnalogTriggers.readPadAxes(event)
        val signals = cachedSignals(device, event.source) ?: return AnalogTriggers.readPadAxes(event)
        if (!needsTriggerRemap(signals)) return AnalogTriggers.readPadAxes(event)
        val ranges = buildMap(INSPECTED_AXES.size) {
            for (axis in INSPECTED_AXES) {
                val r = device.getMotionRange(axis, event.source) ?: device.getMotionRange(axis)
                if (r != null) put(axis, AnalogTriggers.AxisRange(r.min, r.max))
            }
        }
        return resolvePadAxes(signals, ranges) { event.getAxisValue(it) }
    }
}
