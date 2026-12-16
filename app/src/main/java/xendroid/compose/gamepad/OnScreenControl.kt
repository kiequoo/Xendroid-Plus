package xendroid.compose.gamepad

import androidx.compose.runtime.Immutable

object Kc {
    const val DPAD_LEFT = 0; const val DPAD_UP = 1; const val DPAD_RIGHT = 2; const val DPAD_DOWN = 3
    const val A = 4; const val B = 5; const val X = 6; const val Y = 7
    const val BACK = 8; const val START = 9
    const val SHOULDER_L = 10; const val SHOULDER_R = 11
    const val LB = SHOULDER_L; const val RB = SHOULDER_R
    const val THUMB_PRESS_L = 12; const val THUMB_PRESS_R = 13
    const val LS = THUMB_PRESS_L; const val RS = THUMB_PRESS_R
    const val TRIGGER_L = 14; const val TRIGGER_R = 15
    const val LT = TRIGGER_L; const val RT = TRIGGER_R
    const val LTHUMB_LEFT = 16; const val LTHUMB_UP = 17; const val LTHUMB_RIGHT = 18; const val LTHUMB_DOWN = 19
    const val RTHUMB_LEFT = 20; const val RTHUMB_UP = 21; const val RTHUMB_RIGHT = 22; const val RTHUMB_DOWN = 23
    const val VALUE_UNUSED = -1
}

enum class ControlId {
    DPAD, A, B, X, Y, BACK, START, LB, RB, LT, RT, LS_CLICK, RS_CLICK, LEFT_STICK, RIGHT_STICK,
    MACRO_1, MACRO_2, MACRO_3, MACRO_4,
}

val ControlId.isMacro: Boolean
    get() = this == ControlId.MACRO_1 || this == ControlId.MACRO_2 || this == ControlId.MACRO_3 || this == ControlId.MACRO_4

/** #173: selectable digital Xbox 360 buttons, sanitization, label formatting, and quick presets for touch macros. */
object MacroButtons {
    const val MAX_COMBO = 4
    const val MAX_LABEL_LEN = 12

    data class Preset(val label: String, val codes: List<Int>)

    val SELECTABLE_CODES: List<Int> = listOf(
        Kc.A, Kc.B, Kc.X, Kc.Y,
        Kc.LB, Kc.RB, Kc.LT, Kc.RT,
        Kc.LS, Kc.RS, Kc.START, Kc.BACK,
        Kc.DPAD_UP, Kc.DPAD_DOWN, Kc.DPAD_LEFT, Kc.DPAD_RIGHT,
    )
    private val ALLOWED_SET: Set<Int> = SELECTABLE_CODES.toSet()

    val PRESET_X_A: List<Int> = listOf(Kc.X, Kc.A)
    val PRESET_Y_B: List<Int> = listOf(Kc.Y, Kc.B)
    val PRESET_LB_RB: List<Int> = listOf(Kc.LB, Kc.RB)
    val PRESET_LT_RT: List<Int> = listOf(Kc.LT, Kc.RT)

    val QUICK_PRESETS: List<Preset> = listOf(
        Preset("X+A", PRESET_X_A),
        Preset("Y+B", PRESET_Y_B),
        Preset("LB+RB", PRESET_LB_RB),
        Preset("LT+RT", PRESET_LT_RT),
    )

    fun labelOf(code: Int): String = when (code) {
        Kc.A -> "A"
        Kc.B -> "B"
        Kc.X -> "X"
        Kc.Y -> "Y"
        Kc.LB -> "LB"
        Kc.RB -> "RB"
        Kc.LT -> "LT"
        Kc.RT -> "RT"
        Kc.LS -> "L3"
        Kc.RS -> "R3"
        Kc.START -> "Start"
        Kc.BACK -> "Back"
        Kc.DPAD_UP -> "↑"
        Kc.DPAD_DOWN -> "↓"
        Kc.DPAD_LEFT -> "←"
        Kc.DPAD_RIGHT -> "→"
        else -> ""
    }

    /** Up to [MAX_COMBO] distinct allowed digital [Kc] codes, preserving order. */
    fun sanitizeCombo(codes: List<Int>): List<Int> =
        codes.filter { it in ALLOWED_SET }.distinct().take(MAX_COMBO)

    /** Trimmed single-line custom label capped at [MAX_LABEL_LEN] chars, or null when blank. */
    fun sanitizeCustomLabel(raw: String?): String? =
        raw?.filterNot(Char::isISOControl)?.trim()?.take(MAX_LABEL_LEN)?.trim()?.takeIf { it.isNotEmpty() }

    /** Auto-generated combo label such as `"X+A"` or `"LB+RB"`. */
    fun formatLabel(codes: List<Int>): String =
        sanitizeCombo(codes).map(::labelOf).filter { it.isNotEmpty() }.joinToString("+")

    fun defaultShortLabel(id: ControlId): String = when (id) {
        ControlId.MACRO_1 -> "M1"
        ControlId.MACRO_2 -> "M2"
        ControlId.MACRO_3 -> "M3"
        ControlId.MACRO_4 -> "M4"
        else -> id.name
    }

    /** Toggles [code] in [current]: removes if present (keeping at least 1), appends if under [MAX_COMBO]. */
    fun toggleCode(current: List<Int>, code: Int): List<Int> {
        if (code !in ALLOWED_SET) return sanitizeCombo(current)
        val clean = sanitizeCombo(current)
        return when {
            code in clean -> if (clean.size > 1) clean - code else clean
            clean.size < MAX_COMBO -> clean + code
            else -> clean
        }
    }
}

@Immutable
sealed interface OnScreenControl {
    val id: ControlId
    val xFraction: Float
    val yFraction: Float
    val scale: Float
    val visible: Boolean
    /** base diameter/size in dp at scale=1 (used for hit-test radius + draw). */
    val baseSizeDp: Float

    data class Button(
        override val id: ControlId, val keyCode: Int, val label: String,
        override val xFraction: Float, override val yFraction: Float,
        override val scale: Float = 1f, override val visible: Boolean = true,
        override val baseSizeDp: Float = 64f,
        val comboCodes: List<Int> = emptyList(),
        val customLabel: String? = null,
    ) : OnScreenControl {        // also used for LT/RT/LB/RB/LS_CLICK/RS_CLICK and MACRO_1..4 (all digital)
        fun effectiveCodes(): List<Int> = comboCodes.ifEmpty {
            if (keyCode != 0 && keyCode != Kc.VALUE_UNUSED) listOf(keyCode) else emptyList()
        }

        fun displayLabel(): String = customLabel?.takeIf { it.isNotBlank() } ?: label

        fun withMacro(comboCodes: List<Int>, customLabel: String? = this.customLabel): Button {
            val cleanCodes = MacroButtons.sanitizeCombo(comboCodes)
            val cleanLabel = MacroButtons.sanitizeCustomLabel(customLabel)
            val nextLabel = if (id.isMacro) {
                MacroButtons.formatLabel(cleanCodes).ifEmpty { MacroButtons.defaultShortLabel(id) }
            } else {
                label
            }
            return copy(label = nextLabel, comboCodes = cleanCodes, customLabel = cleanLabel)
        }
    }

    data class Dpad(
        override val id: ControlId,
        override val xFraction: Float, override val yFraction: Float,
        override val scale: Float = 1f, override val visible: Boolean = true,
        override val baseSizeDp: Float = 144f,
        /** 15f: the neutral middle, as a fraction of the pad's half-width (the third of the 3x3 grid). */
        val deadZone: Float = DEFAULT_DEAD_ZONE,
    ) : OnScreenControl {        // emits codes 0..3 with the 3x3 grid
        companion object {
            const val DEFAULT_DEAD_ZONE = 1f / 3f
            val DEAD_ZONES = 0.15f..0.6f
        }
    }

    data class AnalogStick(
        override val id: ControlId, val isLeft: Boolean,
        override val xFraction: Float, override val yFraction: Float,
        override val scale: Float = 1f, override val visible: Boolean = true,
        override val baseSizeDp: Float = 132f,
        /** 15f: travel that moves nothing, as a fraction of the ring; 0 = none (the game's own applies). */
        val deadZone: Float = 0f,
    ) : OnScreenControl {        // emits 16..19 (left) or 20..23 (right)
        companion object {
            val DEAD_ZONES = 0f..0.5f
        }
    }
}

/** 15f: a d-pad's or stick's dead zone; null for a button, which has none. */
val OnScreenControl.deadZoneOrNull: Float?
    get() = when (this) {
        is OnScreenControl.Dpad -> deadZone
        is OnScreenControl.AnalogStick -> deadZone
        is OnScreenControl.Button -> null
    }

fun OnScreenControl.withLayout(
    x: Float = xFraction, y: Float = yFraction, s: Float = scale, vis: Boolean = visible,
    deadZone: Float? = null,
): OnScreenControl = when (this) {
    is OnScreenControl.Button -> copy(xFraction = x, yFraction = y, scale = s, visible = vis)
    is OnScreenControl.Dpad -> copy(xFraction = x, yFraction = y, scale = s, visible = vis,
        deadZone = deadZone?.coerceIn(OnScreenControl.Dpad.DEAD_ZONES) ?: this.deadZone)
    is OnScreenControl.AnalogStick -> copy(xFraction = x, yFraction = y, scale = s, visible = vis,
        deadZone = deadZone?.coerceIn(OnScreenControl.AnalogStick.DEAD_ZONES) ?: this.deadZone)
}
