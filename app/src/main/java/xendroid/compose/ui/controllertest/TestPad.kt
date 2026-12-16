package xendroid.compose.ui.controllertest

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import xendroid.compose.gamepad.AnalogTriggers
import xendroid.compose.gamepad.ControllerTestModel
import xendroid.compose.gamepad.TestedDevice
import xendroid.compose.ui.keymap.ButtonState
import xendroid.compose.ui.keymap.ControllerDrawing

/** The checklist name of each drawn button (the drawing's indices are the game's buttons). */
private val NAME_OF = mapOf(
    0 to ControllerTestModel.DPAD_LEFT, 1 to ControllerTestModel.DPAD_UP, 2 to ControllerTestModel.DPAD_RIGHT, 3 to ControllerTestModel.DPAD_DOWN,
    4 to "A", 5 to "B", 6 to "X", 7 to "Y", 8 to "Back", 9 to "Start", 10 to "LB", 11 to "RB", 12 to "L3", 13 to "R3", 14 to "LT", 15 to "RT",
)

/**
 * The controller test's drawing: the pad every page draws ([ControllerDrawing]), lit green by what
 * [device] has pressed now, edged green for what it has pressed once; the triggers read 0 to 255
 * and the d-pad lights from its keys and from a hat axis alike.
 */
@Composable
internal fun TestPad(device: TestedDevice, modifier: Modifier = Modifier) {
    val axes = device.axes
    fun down(name: String): Boolean = name in device.pressed || when (name) {
        ControllerTestModel.DPAD_LEFT -> axes.hatX < -0.5f
        ControllerTestModel.DPAD_RIGHT -> axes.hatX > 0.5f
        ControllerTestModel.DPAD_UP -> axes.hatY < -0.5f
        ControllerTestModel.DPAD_DOWN -> axes.hatY > 0.5f
        else -> false
    }
    fun stateOf(name: String): ButtonState = when {
        down(name) -> ButtonState.PRESSED
        name in device.seen -> ButtonState.SEEN
        else -> ButtonState.USUAL
    }
    // A trigger reads as its axis travel when it has one in use. Its key alone reads as fully pulled
    // (a digital trigger, or a pad switched to digital), but a pad that sends both (an analog pull
    // sends the L2/R2 key partway down) would jump to 255 at once, so while the axis is in use its
    // key is ignored until released.
    val axisOwns = remember(device.id) { BooleanArray(2) }
    fun pull(side: Int, axis: Float, key: Boolean): Float {
        val moving = axis.isFinite() && axis > AnalogTriggers.DEADZONE
        if (moving) axisOwns[side] = true else if (!key) axisOwns[side] = false
        return when {
            moving -> axis.coerceIn(0f, 1f)
            key && !axisOwns[side] -> 1f
            else -> 0f
        }
    }
    val lt = pull(0, axes.lt, "LT" in device.pressed)
    val rt = pull(1, axes.rt, "RT" in device.pressed)
    fun triggerState(name: String, pulled: Float): ButtonState = when {
        pulled >= 0.98f -> ButtonState.PRESSED
        name in device.seen -> ButtonState.SEEN
        else -> ButtonState.USUAL
    }
    ControllerDrawing(
        label = { NAME_OF.getValue(it) },
        binding = { NAME_OF.getValue(it) },
        state = { index ->
            when (index) {
                14 -> triggerState("LT", lt)
                15 -> triggerState("RT", rt)
                else -> stateOf(NAME_OF.getValue(index))
            }
        },
        onPick = null,
        stick = { index -> if (index == 12) Offset(axes.lx, axes.ly) else Offset(axes.rx, axes.ry) },
        trigger = { index -> if (index == 14) lt else rt },
        guide = stateOf("Guide"),
        modifier = modifier.alpha(if (device.connected) 1f else 0.45f),
    )
}
