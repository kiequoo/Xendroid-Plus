package xendroid.compose.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xendroid.compose.R
import xendroid.compose.settings.PowerPreset
import xendroid.compose.settings.PowerPresets
import xendroid.compose.settings.SettingsSchema
import xendroid.compose.ui.design.LocalXdToast
import xendroid.compose.ui.design.Xd
import xendroid.compose.ui.design.XdCard
import xendroid.compose.ui.design.XdIcons
import xendroid.compose.ui.design.XdSize
import xendroid.compose.ui.design.XdText
import xendroid.compose.ui.design.focusRing

internal fun activePowerPreset(editing: SettingsEditing): PowerPreset? =
    PowerPresets.activePreset { key -> SettingsSchema.byKey[key]?.let(editing::raw) }

internal fun applyPowerPreset(preset: PowerPreset, editing: SettingsEditing): Map<String, String> =
    PowerPresets.apply(
        preset = preset,
        readRaw = { key ->
            val setting = SettingsSchema.byKey[key]
            if (setting != null && editing.changed(setting)) editing.raw(setting) else null
        },
        writeRaw = { key, value ->
            SettingsSchema.byKey[key]?.let { editing.set(it, value) }
        },
    )

internal fun restorePowerPreset(before: Map<String, String>, editing: SettingsEditing) {
    PowerPresets.restore(
        before = before,
        writeRaw = { key, value ->
            SettingsSchema.byKey[key]?.let { editing.set(it, value) }
        },
        clearKey = { key ->
            SettingsSchema.byKey[key]?.let(editing::reset)
        },
    )
}

@Composable
fun PowerProfilesCard(
    editing: SettingsEditing,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val toast = LocalXdToast.current
    val c = Xd.colors
    val active = activePowerPreset(editing)

    val onSelectPreset: (PowerPreset) -> Unit = { preset ->
        if (active != preset) {
            val before = applyPowerPreset(preset, editing)
            val label = context.getString(preset.titleRes())
            toast.show(
                context.getString(R.string.xd_power_applied, label),
                context.getString(R.string.xd_undo),
            ) {
                restorePowerPreset(before, editing)
            }
        }
    }

    XdCard(
        modifier = modifier.fillMaxWidth(),
        title = stringResource(R.string.xd_power_card_title),
        icon = XdIcons.bolt,
        trailing = active?.let { stringResource(it.titleRes()) } ?: stringResource(R.string.xd_power_custom),
    ) {
        Text(stringResource(R.string.xd_power_card_sub), style = XdText.note, color = c.fg3)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 520.dp
            if (wide) {
                Row(
                    Modifier.fillMaxWidth().selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (preset in PowerPreset.entries) {
                        PowerPresetPill(
                            preset = preset,
                            selected = active == preset,
                            onClick = { onSelectPreset(preset) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxWidth().selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (preset in PowerPreset.entries) {
                        PowerPresetPill(
                            preset = preset,
                            selected = active == preset,
                            onClick = { onSelectPreset(preset) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PowerPresetPill(
    preset: PowerPreset,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Xd.colors
    val shape = RoundedCornerShape(12.dp)
    val bg = if (selected) c.acc.copy(alpha = 0.16f).compositeOver(c.solid(c.s2)) else c.s2
    val borderColor = if (selected) c.acc.copy(alpha = 0.55f) else c.line

    Column(
        modifier
            .focusRing(shape)
            .heightIn(min = XdSize.touchMin)
            .clip(shape)
            .background(bg)
            .border(1.dp, borderColor, shape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                preset.icon(),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = if (selected) c.acc else c.fg2,
            )
            Text(
                stringResource(preset.titleRes()),
                style = XdText.label,
                color = if (selected) c.fg else c.fg2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (selected) {
                Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                    Icon(XdIcons.check, contentDescription = null, modifier = Modifier.size(14.dp), tint = c.acc)
                }
            }
        }
        Text(
            stringResource(preset.subtitleRes()),
            style = XdText.tiny,
            color = if (selected) c.fg2 else c.fg3,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun PowerPreset.titleRes(): Int = when (this) {
    PowerPreset.ECONOMY -> R.string.xd_power_economy
    PowerPreset.BALANCED -> R.string.xd_power_balanced
    PowerPreset.PERFORMANCE -> R.string.xd_power_performance
}

private fun PowerPreset.subtitleRes(): Int = when (this) {
    PowerPreset.ECONOMY -> R.string.xd_power_economy_sub
    PowerPreset.BALANCED -> R.string.xd_power_balanced_sub
    PowerPreset.PERFORMANCE -> R.string.xd_power_performance_sub
}

private fun PowerPreset.icon(): ImageVector = when (this) {
    PowerPreset.ECONOMY -> XdIcons.battery
    PowerPreset.BALANCED -> XdIcons.thermo
    PowerPreset.PERFORMANCE -> XdIcons.bolt
}
