package xendroid.compose.gamepad

import org.junit.Assert.assertEquals
import org.junit.Test

class ButtonGlyphsTest {
    @Test fun defaultsToXboxAndParsesKeysSafely() {
        assertEquals(ButtonGlyphStyle.XBOX, ButtonGlyphStyle.parse(null))
        assertEquals(ButtonGlyphStyle.XBOX, ButtonGlyphStyle.parse("unknown"))
        assertEquals(ButtonGlyphStyle.PLAYSTATION, ButtonGlyphStyle.parse("playstation"))
        assertEquals(ButtonGlyphStyle.PLAYSTATION, ButtonGlyphStyle.parse("PLAYSTATION"))
        assertEquals(ButtonGlyphStyle.PLAYSTATION, ButtonGlyphStyle.XBOX.next())
        assertEquals(ButtonGlyphStyle.XBOX, ButtonGlyphStyle.PLAYSTATION.next())
    }

    @Test fun mapsAllStandardLabelsToPlayStationAndLeavesXboxUnchanged() {
        val expected = mapOf(
            "A" to "✕",
            "B" to "○",
            "X" to "□",
            "Y" to "△",
            "LB" to "L1",
            "RB" to "R1",
            "LT" to "L2",
            "RT" to "R2",
            "Back" to "Share",
            "Start" to "Options",
            "L3" to "L3",
            "R3" to "R3",
        )
        expected.forEach { (xbox, ps) ->
            assertEquals(xbox, ButtonGlyphs.mapLabel(xbox, ButtonGlyphStyle.XBOX))
            assertEquals(ps, ButtonGlyphs.mapLabel(xbox, ButtonGlyphStyle.PLAYSTATION))
        }
    }

    @Test fun controlLabelRespectsDefaultArrowLabelsAndCustomMacroLabels() {
        val back = OnScreenControl.Button(ControlId.BACK, Kc.BACK, "◀", 0.36f, 0.9f)
        val start = OnScreenControl.Button(ControlId.START, Kc.START, "▶", 0.64f, 0.9f)
        val aBtn = OnScreenControl.Button(ControlId.A, Kc.A, "A", 0.88f, 0.55f)
        val macroAuto = OnScreenControl.Button(
            ControlId.MACRO_1, 0, "X+A", 0.75f, 0.32f, comboCodes = listOf(Kc.X, Kc.A),
        )
        val macroCustom = OnScreenControl.Button(
            ControlId.MACRO_2, 0, "Y+B", 0.75f, 0.15f, comboCodes = listOf(Kc.Y, Kc.B), customLabel = "Jump",
        )

        // XBOX preserves existing touch overlay labels 100% identically.
        assertEquals("◀", ButtonGlyphs.controlLabel(back, ButtonGlyphStyle.XBOX))
        assertEquals("▶", ButtonGlyphs.controlLabel(start, ButtonGlyphStyle.XBOX))
        assertEquals("A", ButtonGlyphs.controlLabel(aBtn, ButtonGlyphStyle.XBOX))
        assertEquals("X+A", ButtonGlyphs.controlLabel(macroAuto, ButtonGlyphStyle.XBOX))
        assertEquals("Jump", ButtonGlyphs.controlLabel(macroCustom, ButtonGlyphStyle.XBOX))

        // PLAYSTATION maps buttons & auto-macros while honoring explicit custom labels.
        assertEquals("Share", ButtonGlyphs.controlLabel(back, ButtonGlyphStyle.PLAYSTATION))
        assertEquals("Options", ButtonGlyphs.controlLabel(start, ButtonGlyphStyle.PLAYSTATION))
        assertEquals("✕", ButtonGlyphs.controlLabel(aBtn, ButtonGlyphStyle.PLAYSTATION))
        assertEquals("□+✕", ButtonGlyphs.controlLabel(macroAuto, ButtonGlyphStyle.PLAYSTATION))
        assertEquals("Jump", ButtonGlyphs.controlLabel(macroCustom, ButtonGlyphStyle.PLAYSTATION))
    }
}
