package xendroid.compose.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xendroid.compose.ui.settings.MapSettingsEditing
import xendroid.compose.ui.settings.activePowerPreset
import xendroid.compose.ui.settings.applyPowerPreset
import xendroid.compose.ui.settings.restorePowerPreset

class PowerPresetsTest {

    private val expectedKeys = setOf(
        "GPU|framerate_limit",
        "Vulkan|adrenotools_force_max_clocks",
        "GPU|draw_resolution_scale_x",
        "GPU|draw_resolution_scale_y",
        "Vulkan|zerofg_mode",
    )

    @Test
    fun everyPresetKeyExistsInSettingsSchemaAndEveryValueIsValid() {
        assertEquals(expectedKeys, PowerPresets.managedKeys)
        assertNull("ZeroFG lives under Vulkan|zerofg_mode, never Display|zerofg_mode", SettingsSchema.byKey["Display|zerofg_mode"])

        for (preset in PowerPreset.entries) {
            assertEquals("Preset ${preset.name} must manage the exact 5 power/thermal keys", expectedKeys, preset.values.keys)
            for ((key, rawValue) in preset.values) {
                val setting = SettingsSchema.byKey[key]
                assertNotNull("Preset ${preset.name} references unknown schema key: $key", setting)
                assertTrue(
                    "Preset ${preset.name} sets invalid value '$rawValue' for ${setting!!.key}",
                    PowerPresets.isValidValue(setting, rawValue),
                )
            }
        }

        assertEquals("30", PowerPreset.ECONOMY.values["GPU|framerate_limit"])
        assertEquals("false", PowerPreset.ECONOMY.values["Vulkan|adrenotools_force_max_clocks"])
        assertEquals("60", PowerPreset.BALANCED.values["GPU|framerate_limit"])
        assertEquals("false", PowerPreset.BALANCED.values["Vulkan|adrenotools_force_max_clocks"])
        assertEquals("0", PowerPreset.PERFORMANCE.values["GPU|framerate_limit"])
        assertEquals("true", PowerPreset.PERFORMANCE.values["Vulkan|adrenotools_force_max_clocks"])
    }

    @Test
    fun transactionalApplyAndRestoreRestoresSparseAndDenseStoresIdentically() {
        // Sparse map: some keys set to custom values, others absent (unset).
        val sparse = linkedMapOf(
            "GPU|framerate_limit" to "45",
            "GPU|draw_resolution_scale_x" to "2",
            "Console|widescreen" to "false",
        )
        val initialCopy = LinkedHashMap(sparse)

        val before = PowerPresets.apply(
            preset = PowerPreset.PERFORMANCE,
            readRaw = sparse::get,
            writeRaw = { k, v -> sparse[k] = v },
        )
        assertEquals(PowerPreset.PERFORMANCE, PowerPresets.activePreset(sparse::get))
        assertEquals("0", sparse["GPU|framerate_limit"])
        assertEquals("true", sparse["Vulkan|adrenotools_force_max_clocks"])
        assertEquals("1", sparse["GPU|draw_resolution_scale_x"])
        assertEquals("false", sparse["Console|widescreen"])

        PowerPresets.restore(
            before = before,
            writeRaw = { k, v -> sparse[k] = v },
            clearKey = { k -> sparse.remove(k) },
        )
        assertEquals(initialCopy, sparse)

        // Dense store without clearKey: unset entries restore cleanly to SettingsSchema defaults.
        val dense = linkedMapOf("GPU|framerate_limit" to "90")
        val denseBefore = PowerPresets.apply(
            preset = PowerPreset.ECONOMY,
            readRaw = dense::get,
            writeRaw = { k, v -> dense[k] = v },
        )
        assertEquals(PowerPreset.ECONOMY, PowerPresets.activePreset(dense::get))

        PowerPresets.restore(
            before = denseBefore,
            writeRaw = { k, v -> dense[k] = v },
        )
        assertEquals("90", dense["GPU|framerate_limit"])
        assertEquals("false", dense["Vulkan|adrenotools_force_max_clocks"])
        assertEquals("1", dense["GPU|draw_resolution_scale_x"])
        assertEquals("1", dense["GPU|draw_resolution_scale_y"])
        assertEquals("off", dense["Vulkan|zerofg_mode"])
    }

    @Test
    fun settingsEditingBridgeRestoresGlobalAndPerGameOverridesIdentically() {
        val fps = SettingsSchema.byKey.getValue("GPU|framerate_limit")
        val clocks = SettingsSchema.byKey.getValue("Vulkan|adrenotools_force_max_clocks")
        val scaleX = SettingsSchema.byKey.getValue("GPU|draw_resolution_scale_x")
        val zeroFg = SettingsSchema.byKey.getValue("Vulkan|zerofg_mode")

        // Global scope: custom 45 FPS + ZeroFG on; others at default.
        val globalEditing = MapSettingsEditing(
            forGame = false,
            global = mutableMapOf(
                fps.key to "45",
                zeroFg.key to "reallyzero",
            ),
        )
        assertNull(activePowerPreset(globalEditing))

        val globalSnapshot = applyPowerPreset(PowerPreset.ECONOMY, globalEditing)
        assertEquals(PowerPreset.ECONOMY, activePowerPreset(globalEditing))
        assertEquals("30", globalEditing.raw(fps))
        assertEquals("off", globalEditing.raw(zeroFg))

        restorePowerPreset(globalSnapshot, globalEditing)
        assertEquals("45", globalEditing.raw(fps))
        assertEquals("reallyzero", globalEditing.raw(zeroFg))
        assertTrue(globalEditing.changed(fps))
        assertTrue(globalEditing.changed(zeroFg))
        assertFalse(globalEditing.changed(clocks))
        assertFalse(globalEditing.changed(scaleX))

        // Per-game scope: global has 2x scale, game only overrides FPS to 40.
        val gameEditing = MapSettingsEditing(
            forGame = true,
            global = mutableMapOf(scaleX.key to "2"),
            own = mutableMapOf(fps.key to "40"),
        )
        assertEquals(1, gameEditing.changedCount)
        assertNull(activePowerPreset(gameEditing))

        val gameSnapshot = applyPowerPreset(PowerPreset.PERFORMANCE, gameEditing)
        assertEquals(PowerPreset.PERFORMANCE, activePowerPreset(gameEditing))
        assertEquals(5, gameEditing.changedCount)

        restorePowerPreset(gameSnapshot, gameEditing)
        assertEquals(1, gameEditing.changedCount)
        assertEquals("40", gameEditing.raw(fps))
        assertEquals("2", gameEditing.raw(scaleX))
        assertTrue(gameEditing.changed(fps))
        assertFalse(gameEditing.changed(scaleX))
    }

    @Test
    fun activePresetMatchesExactPresetsAndReturnsNullForCustomMixes() {
        val store = LinkedHashMap<String, String>()
        // Schema defaults match BALANCED (60 FPS, force_max_clocks=false, 1x1, zerofg=off).
        assertEquals(PowerPreset.BALANCED, PowerPresets.activePreset(store::get))

        for (preset in PowerPreset.entries) {
            store.clear()
            PowerPresets.apply(preset, store::get) { k, v -> store[k] = v }
            assertEquals(preset, PowerPresets.activePreset(store::get))
        }

        // Diverging on any single key makes activePreset return null.
        store.clear()
        PowerPresets.apply(PowerPreset.ECONOMY, store::get) { k, v -> store[k] = v }
        store["Vulkan|zerofg_mode"] = "reallyzero"
        assertNull(PowerPresets.activePreset(store::get))

        store.clear()
        PowerPresets.apply(PowerPreset.BALANCED, store::get) { k, v -> store[k] = v }
        store["GPU|draw_resolution_scale_y"] = "2"
        assertNull(PowerPresets.activePreset(store::get))

        store.clear()
        PowerPresets.apply(PowerPreset.BALANCED, store::get) { k, v -> store[k] = v }
        store["Vulkan|adrenotools_force_max_clocks"] = "true"
        assertNull(PowerPresets.activePreset(store::get))

        store.clear()
        PowerPresets.apply(PowerPreset.PERFORMANCE, store::get) { k, v -> store[k] = v }
        store["GPU|framerate_limit"] = "120"
        assertNull(PowerPresets.activePreset(store::get))
    }
}
