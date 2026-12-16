package xendroid.compose.gamepad

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import kotlin.math.hypot
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MacroButtonTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val density = Density(density = 1f, fontScale = 1f)
    private val screen = IntSize(1600, 720)

    private data class KeyEv(val code: Int, val pressed: Boolean, val value: Int)

    @Test
    fun controlId_isMacro_identifiesOnlyFourMacroControls() {
        val macros = ControlId.entries.filter { it.isMacro }
        assertEquals(
            listOf(ControlId.MACRO_1, ControlId.MACRO_2, ControlId.MACRO_3, ControlId.MACRO_4),
            macros,
        )
        assertEquals(15, ControlId.entries.count { !it.isMacro })
    }

    @Test
    fun effectiveCodes_handlesSingleButtonsCombosAndUnassignedMacros() {
        val singleA = OnScreenControl.Button(ControlId.A, Kc.A, "A", 0.5f, 0.5f)
        assertEquals(listOf(Kc.A), singleA.effectiveCodes())

        val macroXA = OnScreenControl.Button(
            ControlId.MACRO_1, keyCode = 0, label = "X+A",
            xFraction = 0.5f, yFraction = 0.5f, comboCodes = listOf(Kc.X, Kc.A),
        )
        assertEquals(listOf(Kc.X, Kc.A), macroXA.effectiveCodes())

        // Unassigned macro with keyCode = 0 emits no codes.
        val emptyMacro = OnScreenControl.Button(ControlId.MACRO_1, keyCode = 0, label = "M1", xFraction = 0.5f, yFraction = 0.5f)
        assertEquals(emptyList<Int>(), emptyMacro.effectiveCodes())

        // Kc.DPAD_LEFT == 0 inside comboCodes must still be emitted!
        val dpadLeftCombo = emptyMacro.withMacro(listOf(Kc.DPAD_LEFT, Kc.A))
        assertEquals(listOf(Kc.DPAD_LEFT, Kc.A), dpadLeftCombo.effectiveCodes())
        assertEquals("←+A", dpadLeftCombo.displayLabel())
    }

    @Test
    fun displayLabel_prefersCustomLabelAndFallsBackToAutoLabel() {
        val base = OnScreenControl.Button(
            ControlId.MACRO_1, keyCode = 0, label = "X+A",
            xFraction = 0.5f, yFraction = 0.5f, comboCodes = listOf(Kc.X, Kc.A),
        )
        assertEquals("X+A", base.displayLabel())
        assertEquals("X+A", base.copy(customLabel = "   ").displayLabel())
        assertEquals("Dash", base.withMacro(listOf(Kc.X, Kc.A), customLabel = "  Dash  ").displayLabel())

        // Custom label is trimmed and capped at 12 characters.
        val longLabeled = base.withMacro(listOf(Kc.LB, Kc.RB), customLabel = "  SuperCombo123456  ")
        assertEquals("SuperCombo12", longLabeled.customLabel)
        assertEquals("SuperCombo12", longLabeled.displayLabel())

        // Clearing custom label falls back to updated combo format label.
        val cleared = longLabeled.withMacro(listOf(Kc.LB, Kc.RB), customLabel = "   ")
        assertNull(cleared.customLabel)
        assertEquals("LB+RB", cleared.displayLabel())
    }

    @Test
    fun macroButtons_sanitizesFormatsAndTogglesUpToFourDigitalCodes() {
        assertEquals(16, MacroButtons.SELECTABLE_CODES.size)
        assertTrue(MacroButtons.SELECTABLE_CODES.none { it >= Kc.LTHUMB_LEFT || it < 0 })

        // Filters analog/invalid codes, deduplicates preserving order, caps at 4.
        val raw = listOf(Kc.X, Kc.LTHUMB_UP, Kc.A, Kc.X, 999, Kc.LB, Kc.RT, Kc.B, Kc.START)
        val sanitized = MacroButtons.sanitizeCombo(raw)
        assertEquals(listOf(Kc.X, Kc.A, Kc.LB, Kc.RT), sanitized)
        assertEquals("X+A+LB+RT", MacroButtons.formatLabel(raw))

        // Quick presets cover X+A, Y+B, LB+RB, LT+RT.
        assertEquals(listOf("X+A", "Y+B", "LB+RB", "LT+RT"), MacroButtons.QUICK_PRESETS.map { it.label })

        // Toggle adds up to 4, removes down to 1, and ignores invalid codes.
        var combo = listOf(Kc.X)
        assertEquals(listOf(Kc.X), MacroButtons.toggleCode(combo, Kc.X)) // keeps at least 1
        combo = MacroButtons.toggleCode(combo, Kc.A)
        combo = MacroButtons.toggleCode(combo, Kc.B)
        combo = MacroButtons.toggleCode(combo, Kc.Y)
        assertEquals(listOf(Kc.X, Kc.A, Kc.B, Kc.Y), combo)
        assertEquals(combo, MacroButtons.toggleCode(combo, Kc.LB))       // capped at 4
        assertEquals(listOf(Kc.X, Kc.B, Kc.Y), MacroButtons.toggleCode(combo, Kc.A))
    }

    @Test
    fun defaultLayouts_includeFourHiddenNonOverlappingMacrosInBothOrientations() {
        for (landscape in listOf(true, false)) {
            val controls = defaultLayout(landscape)
            val macros = controls.filter { it.id.isMacro }.map { it as OnScreenControl.Button }
            assertEquals(4, macros.size)
            assertTrue(macros.all { !it.visible && it.keyCode == 0 && it.baseSizeDp == 58f })
            assertEquals(
                listOf(MacroButtons.PRESET_X_A, MacroButtons.PRESET_Y_B, MacroButtons.PRESET_LB_RB, MacroButtons.PRESET_LT_RT),
                macros.map { it.comboCodes },
            )
            // Every control sits inside safe screen bounds and no two controls share coordinates.
            assertTrue(controls.all { it.xFraction in 0.02f..0.98f && it.yFraction in 0.02f..0.98f })
            for (i in controls.indices) {
                for (j in i + 1 until controls.size) {
                    val dist = hypot(controls[i].xFraction - controls[j].xFraction, controls[i].yFraction - controls[j].yFraction)
                    assertTrue("Overlap between ${controls[i].id} and ${controls[j].id} (landscape=$landscape)", dist > 0.04f)
                }
            }
        }
    }

    @Test
    fun schemaJson_backwardCompatibilityAndMacroRoundTrip() {
        // Legacy pre-macro JSON: no comboCodes, no customLabel, no MACRO_1..4 entries.
        val legacyJson = """{"version":2,"landscape":{"controls":[
            {"id":"A","x":0.85,"y":0.60,"scale":1.2,"visible":true},
            {"id":"B","x":0.92,"y":0.48,"scale":1.0,"visible":true}
        ]}}"""
        val legacyCfg = json.decodeFromString(GamepadConfigDto.serializer(), legacyJson)
        val mergedLegacy = legacyCfg.landscape.applyTo(defaultLayout(true))
        assertEquals(19, mergedLegacy.size)
        val mergedA = mergedLegacy.single { it.id == ControlId.A } as OnScreenControl.Button
        assertEquals(0.85f, mergedA.xFraction, 1e-5f)
        assertEquals(listOf(Kc.A), mergedA.effectiveCodes())
        val defaultMacro1 = mergedLegacy.single { it.id == ControlId.MACRO_1 } as OnScreenControl.Button
        assertFalse(defaultMacro1.visible)
        assertEquals(listOf(Kc.X, Kc.A), defaultMacro1.effectiveCodes())

        // Customized macro round-trip through DTO, JSON, and LayoutPresets file export/import.
        val editedLayout = defaultLayout(true).map { c ->
            if (c.id == ControlId.MACRO_1 && c is OnScreenControl.Button) {
                c.withLayout(x = 0.68f, y = 0.28f, s = 1.1f, vis = true)
                    .let { (it as OnScreenControl.Button).withMacro(listOf(Kc.LB, Kc.RB, Kc.A), "  Parry  ") }
            } else c
        }
        val dto = editedLayout.toDto()
        // Standard buttons emit null comboCodes & customLabel so their DTO stays lean.
        val aDto = dto.controls.single { it.id == ControlId.A.name }
        assertNull(aDto.comboCodes)
        assertNull(aDto.customLabel)

        val m1Dto = dto.controls.single { it.id == ControlId.MACRO_1.name }
        assertEquals(listOf(Kc.LB, Kc.RB, Kc.A), m1Dto.comboCodes)
        assertEquals("Parry", m1Dto.customLabel)

        val encoded = json.encodeToString(OrientationLayoutDto.serializer(), dto)
        val roundTripped = json.decodeFromString(OrientationLayoutDto.serializer(), encoded).applyTo(defaultLayout(true))
        assertEquals(editedLayout, roundTripped)

        // Export & import as a LayoutPreset file preserves macro fields and diff detects macro changes.
        val preset = LayoutPresetDto("Fighter", landscape = dto, savedAt = 100L)
        val exported = LayoutPresets.encodeFile(preset)
        val imported = (LayoutPresets.decodeFile(exported) as LayoutPresets.Decoded.Ok).preset
        assertEquals(preset, imported)
        val diff = LayoutPresets.diff(defaultLayout(true).toDto(), imported.landscape!!, defaultLayout(true))
        assertFalse(diff.isEmpty)
        assertEquals(1, diff.shown)
        assertEquals(1, diff.macrosChanged)
    }

    @Test
    fun multiTouchRelease_holdingAWhileReleasingXAMacro_keepsAPressedAndReleasesX() {
        val btnA = OnScreenControl.Button(ControlId.A, Kc.A, "A", 0.88f, 0.55f)
        val btnB = OnScreenControl.Button(ControlId.B, Kc.B, "B", 0.93f, 0.45f)
        val macroXA = OnScreenControl.Button(
            ControlId.MACRO_1, keyCode = 0, label = "X+A",
            xFraction = 0.75f, yFraction = 0.32f, visible = true,
            comboCodes = listOf(Kc.X, Kc.A),
        )
        val macroAB = OnScreenControl.Button(
            ControlId.MACRO_2, keyCode = 0, label = "A+B",
            xFraction = 0.75f, yFraction = 0.15f, visible = true,
            comboCodes = listOf(Kc.A, Kc.B),
        )
        val layout = listOf(btnA, btnB, macroXA, macroAB)

        val events = mutableListOf<KeyEv>()
        val emitter = GamepadEmitter { code, pressed, value -> events.add(KeyEv(code, pressed, value)) }
        val dpadState = mutableMapOf<ControlId, Set<Int>>()
        val claims = linkedMapOf<Long, ControlId>()

        // Finger 1 presses A.
        claims[1L] = ControlId.A
        dispatchDown(emitter, btnA, Offset.Zero, screen, density, dpadState)
        assertEquals(listOf(KeyEv(Kc.A, true, Kc.VALUE_UNUSED)), events)
        events.clear()

        // Finger 2 presses MACRO_1 (X+A).
        claims[2L] = ControlId.MACRO_1
        dispatchDown(emitter, macroXA, Offset.Zero, screen, density, dpadState)
        assertEquals(
            listOf(KeyEv(Kc.X, true, Kc.VALUE_UNUSED), KeyEv(Kc.A, true, Kc.VALUE_UNUSED)),
            events,
        )
        events.clear()

        // Finger 2 lifts from MACRO_1 while Finger 1 still holds A:
        // Kc.A MUST stay held, and ONLY Kc.X is released!
        claims.remove(2L)
        val stillHeldAfterMacroUp = computeStillHeldCodes(layout, claims.values, dpadState)
        assertEquals(setOf(Kc.A), stillHeldAfterMacroUp)
        dispatchUp(emitter, macroXA, dpadState, stillHeldAfterMacroUp)
        assertEquals(listOf(KeyEv(Kc.X, false, Kc.VALUE_UNUSED)), events)
        events.clear()

        // Now Finger 1 lifts from A: Kc.A is finally released.
        claims.remove(1L)
        val stillHeldAfterAUp = computeStillHeldCodes(layout, claims.values, dpadState)
        assertEquals(emptySet<Int>(), stillHeldAfterAUp)
        dispatchUp(emitter, btnA, dpadState, stillHeldAfterAUp)
        assertEquals(listOf(KeyEv(Kc.A, false, Kc.VALUE_UNUSED)), events)
        events.clear()

        // Overlapping macros: hold MACRO_1 (X+A) and MACRO_2 (A+B), then release MACRO_1 -> only X releases.
        claims[10L] = ControlId.MACRO_1
        claims[11L] = ControlId.MACRO_2
        dispatchDown(emitter, macroXA, Offset.Zero, screen, density, dpadState)
        dispatchDown(emitter, macroAB, Offset.Zero, screen, density, dpadState)
        events.clear()

        claims.remove(10L)
        val stillHeldByMacro2 = computeStillHeldCodes(layout, claims.values, dpadState)
        assertEquals(setOf(Kc.A, Kc.B), stillHeldByMacro2)
        dispatchUp(emitter, macroXA, dpadState, stillHeldByMacro2)
        assertEquals(listOf(KeyEv(Kc.X, false, Kc.VALUE_UNUSED)), events)
    }
}
