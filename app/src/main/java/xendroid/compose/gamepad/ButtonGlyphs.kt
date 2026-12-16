package xendroid.compose.gamepad

import android.content.Context
import androidx.core.content.edit

/** Visual glyph family for on-screen touch button labels. */
enum class ButtonGlyphStyle(val key: String) {
    XBOX("xbox"),
    PLAYSTATION("playstation");

    fun next(): ButtonGlyphStyle = entries[(ordinal + 1) % entries.size]

    companion object {
        fun parse(raw: String?): ButtonGlyphStyle =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
                ?: XBOX
    }
}

/**
 * Maps standard Xbox 360 button labels to PlayStation symbols (`✕/○/□/△`, `L1/R1/L2/R2`,
 * `Share/Options`) and persists the player's glyph preference.
 */
object ButtonGlyphs {
    const val PREFS = "button_glyphs"
    const val KEY_STYLE = "button_glyph_style"

    fun read(context: Context): ButtonGlyphStyle {
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_STYLE, null)
        return ButtonGlyphStyle.parse(raw)
    }

    fun write(context: Context, style: ButtonGlyphStyle) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit { putString(KEY_STYLE, style.key) }
    }

    /** Maps a single button label (e.g. `"A"`, `"LB"`, `"Back"`) into [style]. */
    fun mapLabel(label: String, style: ButtonGlyphStyle): String {
        if (style == ButtonGlyphStyle.XBOX) return label
        return when (label) {
            "A" -> "✕"
            "B" -> "○"
            "X" -> "□"
            "Y" -> "△"
            "LB" -> "L1"
            "RB" -> "R1"
            "LT" -> "L2"
            "RT" -> "R2"
            "Back" -> "Share"
            "Start" -> "Options"
            else -> label
        }
    }

    /** Returns the label to draw on [button] for [style], preserving custom labels. */
    fun controlLabel(button: OnScreenControl.Button, style: ButtonGlyphStyle): String {
        if (style == ButtonGlyphStyle.XBOX) return button.displayLabel()
        if (!button.customLabel.isNullOrBlank()) return button.customLabel
        if (button.id.isMacro && button.comboCodes.isNotEmpty()) {
            val formatted = MacroButtons.sanitizeCombo(button.comboCodes)
                .map { macroCodeLabel(it, style) }
                .filter { it.isNotEmpty() }
                .joinToString("+")
            if (formatted.isNotEmpty()) return formatted
        }
        return when (button.id) {
            ControlId.A -> "✕"
            ControlId.B -> "○"
            ControlId.X -> "□"
            ControlId.Y -> "△"
            ControlId.LB -> "L1"
            ControlId.RB -> "R1"
            ControlId.LT -> "L2"
            ControlId.RT -> "R2"
            ControlId.BACK -> "Share"
            ControlId.START -> "Options"
            ControlId.LS_CLICK -> "L3"
            ControlId.RS_CLICK -> "R3"
            else -> mapLabel(button.displayLabel(), style)
        }
    }

    /** Formats a digital [Kc] code for macro labels in [style]. */
    fun macroCodeLabel(code: Int, style: ButtonGlyphStyle): String =
        mapLabel(MacroButtons.labelOf(code), style)
}
