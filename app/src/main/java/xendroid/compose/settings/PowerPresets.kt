package xendroid.compose.settings

import java.util.Locale

enum class PowerPreset(val values: Map<String, String>) {
    ECONOMY(
        linkedMapOf(
            "GPU|framerate_limit" to "30",
            "Vulkan|adrenotools_force_max_clocks" to "false",
            "GPU|draw_resolution_scale_x" to "1",
            "GPU|draw_resolution_scale_y" to "1",
            "Vulkan|zerofg_mode" to "off",
        ),
    ),
    BALANCED(
        linkedMapOf(
            "GPU|framerate_limit" to "60",
            "Vulkan|adrenotools_force_max_clocks" to "false",
            "GPU|draw_resolution_scale_x" to "1",
            "GPU|draw_resolution_scale_y" to "1",
            "Vulkan|zerofg_mode" to "off",
        ),
    ),
    PERFORMANCE(
        linkedMapOf(
            "GPU|framerate_limit" to "0",
            "Vulkan|adrenotools_force_max_clocks" to "true",
            "GPU|draw_resolution_scale_x" to "1",
            "GPU|draw_resolution_scale_y" to "1",
            "Vulkan|zerofg_mode" to "off",
        ),
    ),
}

/**
 * Pure transactional helpers for applying and undoing thermal/power presets against any
 * raw key-value backing store (`SettingsEditing`, `SettingsViewModel`, or an in-memory map).
 */
object PowerPresets {
    /** Sentinel stored in the undo snapshot when `readRaw(key)` returned `null` before [apply]. */
    const val UNSET = "<UNSET>"

    val managedKeys: Set<String> = PowerPreset.entries.flatMap { it.values.keys }.toCollection(LinkedHashSet())

    /**
     * Captures the previous raw value of every key touched by [preset] (`readRaw(key) ?: UNSET`)
     * before writing any new value, then writes all [preset] entries via [writeRaw].
     */
    fun apply(
        preset: PowerPreset,
        readRaw: (String) -> String?,
        writeRaw: (String, String) -> Unit,
    ): Map<String, String> {
        val before = LinkedHashMap<String, String>(preset.values.size)
        for (key in preset.values.keys) {
            before[key] = readRaw(key) ?: UNSET
        }
        for ((key, nextValue) in preset.values) {
            writeRaw(key, nextValue)
        }
        return before
    }

    /**
     * Restores a snapshot returned by [apply]. Keys that were [UNSET] before [apply] are cleared
     * via [clearKey] when provided (sparse/override stores), or reset to their [SettingsSchema]
     * default via [writeRaw] when [clearKey] is null (dense global stores).
     */
    fun restore(
        before: Map<String, String>,
        writeRaw: (String, String) -> Unit,
        clearKey: ((String) -> Unit)? = null,
    ) {
        for ((key, previous) in before) {
            if (previous == UNSET) {
                if (clearKey != null) {
                    clearKey(key)
                } else {
                    defaultRaw(key)?.let { writeRaw(key, it) }
                }
            } else {
                writeRaw(key, previous)
            }
        }
    }

    /**
     * Returns the [PowerPreset] whose key-value pairs all match the current configuration read
     * via [readRaw] (falling back to each setting's [SettingsSchema] default when `readRaw`
     * returns `null`), or `null` if the current values represent a custom mix.
     */
    fun activePreset(readRaw: (String) -> String?): PowerPreset? =
        PowerPreset.entries.firstOrNull { preset ->
            preset.values.all { (key, expected) ->
                effectiveRaw(key, readRaw(key)) == expected
            }
        }

    fun defaultRaw(key: String): String? = SettingsSchema.byKey[key]?.let(::defaultRaw)

    fun defaultRaw(setting: Setting): String = when (setting) {
        is Setting.Bool -> ConfigValueShape.bool(setting.default)
        is Setting.IntRange -> ConfigValueShape.int(setting.default)
        is Setting.ListChoice -> setting.default
        is Setting.Text -> setting.default
        is Setting.Action -> setting.default
    }

    fun isValidValue(setting: Setting, raw: String): Boolean = when (setting) {
        is Setting.Bool -> raw == "true" || raw == "false"
        is Setting.ListChoice -> setting.options.any { it.value == raw }
        is Setting.IntRange -> raw.toIntOrNull()?.let { it in setting.min..setting.max } == true
        is Setting.Text -> true
        is Setting.Action -> true
    }

    private fun effectiveRaw(key: String, raw: String?): String? {
        val setting = SettingsSchema.byKey[key]
        if (raw == null) return setting?.let(::defaultRaw)
        val trimmed = raw.trim()
        return when (setting) {
            is Setting.ListChoice -> ConfigValueShape.listOption(setting.options.map { it.value }, trimmed)
            is Setting.Bool -> when (trimmed.lowercase(Locale.ROOT)) {
                "true" -> "true"
                "false" -> "false"
                else -> trimmed
            }
            is Setting.IntRange -> trimmed.toIntOrNull()?.toString()
                ?: trimmed.toDoubleOrNull()?.toInt()?.toString()
                ?: trimmed
            else -> trimmed
        }
    }
}
