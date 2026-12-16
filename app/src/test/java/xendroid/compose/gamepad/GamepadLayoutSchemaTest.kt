package xendroid.compose.gamepad

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xendroid.compose.gamepad.ControlId
import xendroid.compose.gamepad.ControlLayoutDto
import xendroid.compose.gamepad.GamepadConfigDto
import xendroid.compose.gamepad.GamepadGlobalsDto
import xendroid.compose.gamepad.Kc
import xendroid.compose.gamepad.OnScreenControl
import xendroid.compose.gamepad.OrientationLayoutDto
import xendroid.compose.gamepad.applyTo
import xendroid.compose.gamepad.defaultLayout
import xendroid.compose.gamepad.toDto

class GamepadLayoutSchemaTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun defaultConfig_roundTrips() {
        val original = GamepadConfigDto()
        val text = json.encodeToString(GamepadConfigDto.serializer(), original)
        val decoded = json.decodeFromString<GamepadConfigDto>(text)
        assertEquals(original, decoded)
    }

    @Test
    fun populatedConfig_roundTrips() {
        val original = GamepadConfigDto(
            globals = GamepadGlobalsDto(
                enabled = false,
                opacity = 0.4f,
                autoHideSeconds = 0f,
                hapticsEnabled = true
            ),
            portrait = defaultLayout(false).toDto(),
            landscape = defaultLayout(true).toDto(),
        )
        val text = json.encodeToString(GamepadConfigDto.serializer(), original)
        val decoded = json.decodeFromString<GamepadConfigDto>(text)
        assertEquals(original, decoded)
    }

    @Test
    fun defaultLayout_toDto_applyTo_isIdentity() {
        val landscape = defaultLayout(true)
        assertEquals(landscape, landscape.toDto().applyTo(defaultLayout(true)))
        val portrait = defaultLayout(false)
        assertEquals(portrait, portrait.toDto().applyTo(defaultLayout(false)))
    }

    @Test
    fun defaultLayout_hasNineteenControls_fifteenVisibleAndFourHiddenMacros() {
        val landscape = defaultLayout(true)
        assertEquals(19, landscape.size)
        assertEquals(15, landscape.count { it.visible && !it.id.isMacro })
        assertEquals(4, landscape.count { !it.visible && it.id.isMacro })

        val portrait = defaultLayout(false)
        assertEquals(19, portrait.size)
        assertEquals(15, portrait.count { it.visible && !it.id.isMacro })
        assertEquals(4, portrait.count { !it.visible && it.id.isMacro })
    }

    @Test
    fun keepUnknownFields_coexistsWithMacroFields() {
        val raw = """{"controls":[{"id":"MACRO_1","x":0.4,"y":0.3,"visible":true,"comboCodes":[6,4],"customLabel":"Jump","futureField":42}]}"""
        val decoded = json.decodeFromString(OrientationLayoutDto.serializer(), raw)
        val macro = decoded.controls.single()
        assertEquals(listOf(Kc.X, Kc.A), macro.comboCodes)
        assertEquals("Jump", macro.customLabel)
        assertEquals(JsonPrimitive(42), macro.extra["futureField"])

        val reencoded = json.encodeToString(OrientationLayoutDto.serializer(), decoded)
        assertTrue(reencoded.contains("\"futureField\":42"))
        assertFalse(reencoded.contains("\"extra\""))
        assertEquals(decoded, json.decodeFromString(OrientationLayoutDto.serializer(), reencoded))
    }

    @Test
    fun applyTo_clampsScaleAndMergesOntoCodeFromDefaults() {
        // A persisted entry with an out-of-range scale should be clamped on apply.
        val dto = OrientationLayoutDto(
            listOf(
                ControlLayoutDto(
                    ControlId.A.name,
                    x = 0.5f,
                    y = 0.5f,
                    scale = 9f,
                    visible = false
                )
            )
        )
        val merged = dto.applyTo(defaultLayout(true))
        val a = merged.first { it.id == ControlId.A } as OnScreenControl.Button
        assertEquals(0.5f, a.xFraction)
        assertEquals(0.5f, a.yFraction)
        assertEquals(3f, a.scale)       // clamped to 3.0
        assertEquals(false, a.visible)
        // keyCode/label come from code (defaults), never disk.
        assertEquals(Kc.A, a.keyCode)
        assertEquals("A", a.label)
    }
}
