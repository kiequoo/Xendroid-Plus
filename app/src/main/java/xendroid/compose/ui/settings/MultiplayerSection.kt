package xendroid.compose.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import xendroid.compose.R
import xendroid.compose.core.RelayProbe
import xendroid.compose.core.SystemLink
import xendroid.compose.settings.ConfigValueShape
import xendroid.compose.settings.Setting
import xendroid.compose.settings.SettingsSchema
import xendroid.compose.ui.design.LocalXdNavigator
import xendroid.compose.ui.design.LocalXdToast
import xendroid.compose.ui.design.NoteTone
import xendroid.compose.ui.design.Xd
import xendroid.compose.ui.design.XdArea
import xendroid.compose.ui.design.XdButton
import xendroid.compose.ui.design.XdButtonKind
import xendroid.compose.ui.design.XdButtonSize
import xendroid.compose.ui.design.XdCard
import xendroid.compose.ui.design.XdIcons
import xendroid.compose.ui.design.XdListRow
import xendroid.compose.ui.design.XdNote
import xendroid.compose.ui.design.XdSegmented
import xendroid.compose.ui.design.XdStepper
import xendroid.compose.ui.design.XdSwitch
import xendroid.compose.ui.design.XdText
import xendroid.compose.ui.design.XdTextInput
import xendroid.compose.ui.design.xdRound

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MultiplayerSection(editing: SettingsEditing) {
    val context = LocalContext.current
    val toast = LocalXdToast.current
    val nav = LocalXdNavigator.current
    val scope = rememberCoroutineScope()

    val kernelNetSetting = SettingsSchema.byKey["Kernel|network_enabled"] as? Setting.Bool
    val liveModeSetting = SettingsSchema.byKey["Live|network_mode"] as? Setting.ListChoice
    val liveApiSetting = SettingsSchema.byKey["Live|api_address"] as? Setting.Text
    val liveUpnpSetting = SettingsSchema.byKey["Live|upnp"] as? Setting.Bool

    val enabledSetting = SettingsSchema.byKey["Network|systemlink"] as? Setting.Bool ?: return
    val modeSetting = SettingsSchema.byKey["Network|systemlink_mode"] as? Setting.ListChoice
    val upnpSetting = SettingsSchema.byKey["Network|systemlink_upnp"] as? Setting.Bool
    val portOffsetSetting = SettingsSchema.byKey["Network|systemlink_port_offset"] as? Setting.IntRange
    val peersSetting = SettingsSchema.byKey["Network|systemlink_peers"] as? Setting.Text ?: return
    val relaySetting = SettingsSchema.byKey["Network|systemlink_relay"] as? Setting.Text ?: return
    val roomSetting = SettingsSchema.byKey["Network|systemlink_room"] as? Setting.Text ?: return

    val liveModeRaw = liveModeSetting?.let { editing.raw(it).trim().trim('"') } ?: "0"
    val liveOn = liveModeRaw == "2"
    val liveUpnp = liveUpnpSetting?.let { ConfigValueShape.parseBool(editing.raw(it), it.default) } ?: true
    val liveApiRaw = liveApiSetting?.let { editing.raw(it).trim().trim('"') }.orEmpty()

    val enabled = ConfigValueShape.parseBool(editing.raw(enabledSetting), enabledSetting.default)
    val slModeRaw = modeSetting?.let { editing.raw(it).trim().trim('"').ifBlank { "auto" } } ?: "auto"
    val slUpnp = upnpSetting?.let { ConfigValueShape.parseBool(editing.raw(it), it.default) } ?: true
    val portOffset = portOffsetSetting?.let {
        ConfigValueShape.parseInt(editing.raw(it), it.default).coerceIn(it.min, it.max)
    } ?: 0
    val relayRaw = editing.raw(relaySetting)
    val roomRaw = editing.raw(roomSetting)
    val peersRaw = editing.raw(peersSetting)

    var apiInput by remember(liveApiRaw) { mutableStateOf(liveApiRaw.ifBlank { SystemLink.DEFAULT_API_ADDRESS }) }
    var relayInput by remember(relayRaw) { mutableStateOf(relayRaw) }
    var roomInput by remember(roomRaw) { mutableStateOf(roomRaw) }
    var peersInput by remember(peersRaw) { mutableStateOf(peersRaw) }
    var relayExpanded by rememberSaveable { mutableStateOf(slModeRaw.equals("relay", ignoreCase = true)) }
    var pinging by remember { mutableStateOf(false) }
    var pingStatus by remember { mutableStateOf<Pair<NoteTone, String>?>(null) }

    val activeModeLabel = when {
        liveOn -> stringResource(R.string.mp_tab_live)
        enabled && slModeRaw == "relay" -> "System Link · Relay"
        enabled && slModeRaw == "lan" -> "System Link · LAN"
        enabled -> stringResource(R.string.mp_tab_p2p)
        else -> "Offline"
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        XdCard(title = stringResource(R.string.mp_settings_open_hub), icon = XdIcons.wifi) {
            Text(stringResource(R.string.mp_settings_summary, activeModeLabel), style = XdText.labelSm, color = Xd.colors.fg)
            Text(stringResource(R.string.mp_settings_open_hub_sub), style = XdText.small, color = Xd.colors.fg2)
            XdButton(
                text = stringResource(R.string.mp_settings_open_hub),
                icon = XdIcons.wifi,
                kind = XdButtonKind.PRIMARY,
                size = XdButtonSize.SM,
                onClick = { nav.area(XdArea.MULTIPLAYER) },
            )
        }

        if (liveModeSetting != null) {
            XdCard(title = stringResource(R.string.mp_live_card), icon = XdIcons.globe) {
                XdListRow(
                    title = stringResource(R.string.mp_live_enable),
                    subtitle = stringResource(R.string.mp_live_enable_sub),
                    divider = liveUpnpSetting != null || liveApiSetting != null,
                    actions = {
                        XdSwitch(
                            checked = liveOn,
                            onCheckedChange = { on ->
                                editing.set(liveModeSetting, if (on) "2" else "0")
                                if (on && kernelNetSetting != null) {
                                    editing.set(kernelNetSetting, ConfigValueShape.bool(true))
                                }
                            },
                        )
                    },
                )
                if (liveUpnpSetting != null) {
                    XdListRow(
                        title = stringResource(R.string.mp_live_upnp),
                        subtitle = stringResource(R.string.mp_live_upnp_sub),
                        divider = liveApiSetting != null,
                        actions = {
                            XdSwitch(
                                checked = liveUpnp,
                                onCheckedChange = { editing.set(liveUpnpSetting, ConfigValueShape.bool(it)) },
                            )
                        },
                    )
                }
                if (liveApiSetting != null) {
                    Text(stringResource(R.string.mp_live_api_label), style = XdText.small, color = Xd.colors.fg2)
                    XdTextInput(
                        value = apiInput,
                        onValueChange = { value ->
                            apiInput = value
                            editing.set(liveApiSetting, value.trim())
                        },
                        placeholder = SystemLink.DEFAULT_API_ADDRESS,
                        modifier = Modifier.fillMaxWidth(),
                        width = 480.dp,
                    )
                }
            }
        }

        XdCard(title = stringResource(R.string.mp_p2p_card), icon = XdIcons.wifi) {
            Text(stringResource(R.string.mp_subtitle), style = XdText.small, color = Xd.colors.fg2)
            XdListRow(
                title = stringResource(R.string.mp_enable_title),
                subtitle = stringResource(R.string.mp_enable_desc),
                actions = {
                    XdSwitch(
                        checked = enabled,
                        onCheckedChange = { on ->
                            editing.set(enabledSetting, ConfigValueShape.bool(on))
                            if (on) {
                                kernelNetSetting?.let { editing.set(it, ConfigValueShape.bool(true)) }
                                if (liveModeSetting != null && liveModeRaw == "0") {
                                    editing.set(liveModeSetting, "1")
                                }
                            }
                        },
                    )
                },
            )
            if (modeSetting != null) {
                XdSegmented(
                    options = listOf(
                        "auto" to "Auto",
                        "p2p" to "P2P",
                        "lan" to stringResource(R.string.mp_mode_lan),
                        "relay" to stringResource(R.string.mp_mode_relay),
                    ),
                    selected = slModeRaw,
                    onSelect = { selected ->
                        editing.set(modeSetting, selected)
                        if (selected == "relay") relayExpanded = true
                        else pingStatus = null
                    },
                    accent = true,
                )
            }
            if (upnpSetting != null) {
                XdListRow(
                    title = stringResource(R.string.st_t_network_systemlink_upnp),
                    subtitle = stringResource(R.string.st_d_network_systemlink_upnp),
                    actions = {
                        XdSwitch(
                            checked = slUpnp,
                            onCheckedChange = { editing.set(upnpSetting, ConfigValueShape.bool(it)) },
                        )
                    },
                )
            }
            if (portOffsetSetting != null) {
                XdListRow(
                    title = stringResource(R.string.mp_live_port_offset),
                    subtitle = stringResource(R.string.mp_live_port_offset_sub),
                    actions = {
                        XdStepper(
                            label = portOffset.toString(),
                            onPrevious = {
                                editing.set(portOffsetSetting, ConfigValueShape.int((portOffset - 50).coerceAtLeast(0)))
                            },
                            onNext = {
                                editing.set(portOffsetSetting, ConfigValueShape.int((portOffset + 50).coerceAtMost(2000)))
                            },
                        )
                    },
                )
            }
            Text(stringResource(R.string.mp_lan_peers_label), style = XdText.small, color = Xd.colors.fg2)
            XdTextInput(
                value = peersInput,
                onValueChange = { value ->
                    peersInput = value
                    editing.set(peersSetting, value.trim())
                },
                placeholder = stringResource(R.string.mp_lan_peers_hint),
                modifier = Modifier.fillMaxWidth(),
                width = 480.dp,
            )
            XdNote(stringResource(R.string.mp_lan_note), tone = NoteTone.INFO)
        }

        XdCard {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(xdRound(8.dp))
                    .clickable { relayExpanded = !relayExpanded }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(if (relayExpanded) XdIcons.chevD else XdIcons.chevR, null, Modifier.size(16.dp), tint = Xd.colors.fg2)
                Text(stringResource(R.string.mp_relay_advanced_toggle), style = XdText.labelSm, color = Xd.colors.fg)
            }
            if (relayExpanded) {
                HorizontalDivider(thickness = 1.dp, color = Xd.colors.line)
                Text(stringResource(R.string.mp_relay_server_label), style = XdText.small, color = Xd.colors.fg2)
                XdTextInput(
                    value = relayInput,
                    onValueChange = { value ->
                        relayInput = value
                        editing.set(relaySetting, value.trim())
                    },
                    placeholder = stringResource(R.string.mp_relay_server_hint),
                    modifier = Modifier.fillMaxWidth(),
                    width = 480.dp,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    XdButton(
                        text = stringResource(if (pinging) R.string.mp_testing_ping else R.string.mp_test_ping),
                        icon = XdIcons.bolt,
                        size = XdButtonSize.SM,
                        enabled = !pinging,
                        onClick = {
                            val parsed = SystemLink.parseRelayHostPort(relayInput)
                            if (parsed == null) {
                                pingStatus = NoteTone.WARN to context.getString(R.string.mp_ping_invalid)
                                return@XdButton
                            }
                            pinging = true
                            pingStatus = null
                            scope.launch {
                                val res = RelayProbe.probe(parsed.first, parsed.second)
                                pinging = false
                                pingStatus = when (res) {
                                    is RelayProbe.ProbeResult.Ok ->
                                        NoteTone.INFO to context.getString(R.string.mp_ping_ok, res.rttMs)
                                    is RelayProbe.ProbeResult.Error ->
                                        NoteTone.WARN to context.getString(R.string.mp_ping_err, res.message)
                                }
                            }
                        },
                    )
                }
                pingStatus?.let { (tone, msg) ->
                    XdNote(msg, tone = tone)
                }
                Text(stringResource(R.string.mp_room_label), style = XdText.small, color = Xd.colors.fg2)
                XdTextInput(
                    value = roomInput,
                    onValueChange = { value ->
                        val norm = SystemLink.normalizeRoomCode(value)
                        roomInput = norm
                        editing.set(roomSetting, norm)
                    },
                    placeholder = stringResource(R.string.mp_room_hint),
                    modifier = Modifier.fillMaxWidth(),
                    width = 280.dp,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    XdButton(
                        text = stringResource(R.string.mp_create_room),
                        icon = XdIcons.plus,
                        kind = XdButtonKind.PRIMARY,
                        size = XdButtonSize.SM,
                        onClick = {
                            val code = SystemLink.generateRoomCode()
                            roomInput = code
                            editing.set(roomSetting, code)
                            editing.set(enabledSetting, ConfigValueShape.bool(true))
                            modeSetting?.let { editing.set(it, "relay") }
                            toast.show(context.getString(R.string.mp_room_created, code))
                        },
                    )
                    XdButton(
                        text = stringResource(R.string.mp_join_room),
                        icon = XdIcons.check,
                        kind = XdButtonKind.SECONDARY,
                        size = XdButtonSize.SM,
                        onClick = {
                            val norm = SystemLink.normalizeRoomCode(roomInput)
                            if (norm.isEmpty()) {
                                toast.show(context.getString(R.string.mp_room_missing))
                                return@XdButton
                            }
                            roomInput = norm
                            editing.set(roomSetting, norm)
                            editing.set(enabledSetting, ConfigValueShape.bool(true))
                            modeSetting?.let { editing.set(it, "relay") }
                            toast.show(context.getString(R.string.mp_room_joined, norm))
                        },
                    )
                    XdButton(
                        text = stringResource(R.string.mp_copy_invite),
                        icon = XdIcons.copy,
                        kind = XdButtonKind.GHOST,
                        size = XdButtonSize.SM,
                        enabled = roomInput.isNotBlank(),
                        onClick = {
                            val invite = SystemLink.formatInvite(relayInput, roomInput)
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("System Link Invite", invite))
                            toast.show(context.getString(R.string.mp_invite_copied))
                        },
                    )
                }
                XdNote(stringResource(R.string.mp_relay_note), tone = NoteTone.INFO)
            }
        }
    }
}
