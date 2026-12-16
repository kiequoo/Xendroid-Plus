package xendroid.compose.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import xendroid.compose.R
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import xendroid.compose.ui.design.MetroGreyPane
import xendroid.compose.ui.design.Xd
import xendroid.compose.ui.design.XdDialogEdgeToEdge
import xendroid.compose.ui.design.XdMetroPanelColors
import xendroid.compose.ui.design.XdSkin
import xendroid.compose.ui.design.XdText
import xendroid.compose.ui.design.focusRing
import xendroid.compose.ui.design.tapOnly
import xendroid.compose.ui.design.xdHeading
import xendroid.compose.ui.design.xdRound
import xendroid.compose.ui.design.LocalXdToast
import xendroid.compose.ui.design.XdIcons
import xendroid.compose.ui.x360.X360Custom
import xendroid.compose.ui.x360.X360Sound
import xendroid.compose.ui.x360.X360SoundPlayer
import xendroid.compose.ui.x360.X360StartupAudio

/** Each dashboard sound's name and when it plays, as the list shows them. */
private fun soundLabel(sound: X360Sound): Pair<Int, Int> = when (sound) {
    X360Sound.STARTUP -> R.string.x360_snd_startup to R.string.x360_snd_startup_sub
    X360Sound.MOVE -> R.string.x360_snd_move to R.string.x360_snd_move_sub
    X360Sound.MOVE_SETTINGS -> R.string.x360_snd_move_settings to R.string.x360_snd_move_settings_sub
    X360Sound.HEADER -> R.string.x360_snd_header to R.string.x360_snd_header_sub
    X360Sound.EDGE -> R.string.x360_snd_edge to R.string.x360_snd_edge_sub
    X360Sound.CHANNEL_PREV -> R.string.x360_snd_page_left to R.string.x360_snd_page_left_sub
    X360Sound.CHANNEL_NEXT -> R.string.x360_snd_page_right to R.string.x360_snd_page_right_sub
    X360Sound.SELECT -> R.string.x360_snd_select to R.string.x360_snd_select_sub
    X360Sound.BACK -> R.string.x360_snd_back to R.string.x360_snd_back_sub
    X360Sound.OPEN -> R.string.x360_snd_open to R.string.x360_snd_open_sub
    X360Sound.CLOSE -> R.string.x360_snd_close to R.string.x360_snd_close_sub
    X360Sound.PIN -> R.string.x360_snd_pin to R.string.x360_snd_pin_sub
    X360Sound.UNPIN -> R.string.x360_snd_unpin to R.string.x360_snd_unpin_sub
    X360Sound.LAUNCH -> R.string.x360_snd_launch to R.string.x360_snd_launch_sub
    X360Sound.KEY -> R.string.x360_snd_key to R.string.x360_snd_key_sub
    X360Sound.TOGGLE -> R.string.x360_snd_toggle to R.string.x360_snd_toggle_sub
    X360Sound.NOTIFY -> R.string.x360_snd_notify to R.string.x360_snd_notify_sub
    X360Sound.LOGIN -> R.string.x360_snd_login to R.string.x360_snd_login_sub
}

/** The order the list shows them in: the startup first, then the way a visit to the dashboard goes. */
private val listOrder = listOf(
    X360Sound.STARTUP, X360Sound.MOVE, X360Sound.MOVE_SETTINGS, X360Sound.HEADER, X360Sound.EDGE, X360Sound.CHANNEL_PREV,
    X360Sound.CHANNEL_NEXT, X360Sound.SELECT, X360Sound.BACK, X360Sound.OPEN, X360Sound.CLOSE,
    X360Sound.PIN, X360Sound.UNPIN, X360Sound.LAUNCH, X360Sound.KEY, X360Sound.TOGGLE, X360Sound.NOTIFY,
    X360Sound.LOGIN,
)

/** One action of the grey side: an icon, what it does and a line under it, in a lighter grey box. */
@Composable
private fun SoundAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, hint: String, onClick: () -> Unit) {
    val g = Xd.colors
    val shape = xdRound(8.dp)
    Row(
        Modifier.fillMaxWidth().focusRing(shape).heightIn(min = 48.dp).clip(shape).background(g.solid(g.s1))
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = g.fg)
        Column(Modifier.weight(1f)) {
            Text(label, style = XdText.label, color = g.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(hint, style = XdText.small, color = g.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Every Xbox 360 Experience sound in a small box, as the console's settings stood: the sounds in
 * a list down a white left side, and what the chosen one is (built in or the player's own file)
 * on a grey right side, with buttons to hear it, choose a file for that sound alone, and put the
 * built-in one back. Opened from the sound pack option (Settings → Interface).
 */
@Composable
internal fun X360SoundsSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val toast = LocalXdToast.current
    val scope = rememberCoroutineScope()
    val revision = X360Custom.revision

    // A player for hearing them here, loaded again whenever a file changes.
    val player = remember(revision) { X360SoundPlayer(context.applicationContext) }
    DisposableEffect(player) { onDispose { player.release() } }
    LaunchedEffect(player) { player.load() }

    var pending by remember { mutableStateOf<X360Sound?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val sound = pending
        pending = null
        if (uri == null || sound == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = X360Custom.importSound(context, sound, uri)
            val name = context.getString(soundLabel(sound).first)
            toast.show(when (result) {
                X360Custom.Result.OK -> context.getString(R.string.x360_custom_sound_done, name)
                X360Custom.Result.TOO_BIG -> context.getString(R.string.x360_custom_sound_too_big)
                X360Custom.Result.FAILED -> context.getString(R.string.x360_custom_sound_not_audio)
            })
        }
    }

    // The startup is heard as it plays at startup: on a player of its own (a long one of the
    // player's would be cut short in the pool).
    var startupPreview by remember { mutableStateOf<X360StartupAudio?>(null) }
    DisposableEffect(Unit) { onDispose { startupPreview?.release() } }
    fun hear(sound: X360Sound) {
        if (sound != X360Sound.STARTUP) { player.play(sound); return }
        scope.launch {
            val next = X360StartupAudio.prepare(context)
            // One at a time: a second press starts it again.
            startupPreview?.release()
            startupPreview = next
            next?.start()
        }
    }

    var selected by remember { mutableStateOf(X360Sound.STARTUP) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        (LocalView.current.parent as? DialogWindowProvider)?.window?.setDimAmount(0f)
        XdDialogEdgeToEdge()
        XdMetroPanelColors {
            val c = Xd.colors
            val metro = XdSkin.x360
            BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.58f)).tapOnly(onDismiss)) {
                val shape = xdRound(16.dp)
                Column(
                    Modifier.align(Alignment.Center)
                        .width(minOf(maxWidth * 0.7f, 560.dp))
                        .height(minOf(maxHeight * 0.76f, 360.dp))
                        .then(if (metro) Modifier.shadow(14.dp, shape, clip = false, ambientColor = Color.Black, spotColor = Color.Black) else Modifier)
                        .clip(shape).background(c.solid(c.sheet))
                        .tapOnly {},
                ) {
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        // The white left side: the sounds.
                        Column(
                            Modifier.weight(0.42f).fillMaxHeight()
                                .background(if (metro) Color(0xFFF8F9F8) else c.s1)
                                .verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            for (sound in listOrder) {
                                val on = sound == selected
                                val own = remember(revision, sound) { X360Custom.soundFile(context, sound) != null }
                                val row = xdRound(8.dp)
                                Row(
                                    Modifier.fillMaxWidth().focusRing(row).heightIn(min = 38.dp).clip(row)
                                        .background(if (on) c.acc else Color.Transparent)
                                        .onFocusChanged { if (it.isFocused) selected = sound }
                                        .clickable(role = Role.Button) { selected = sound }
                                        .padding(horizontal = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(stringResource(soundLabel(sound).first), style = XdText.label, color = if (on) c.onAcc else c.fg2,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    if (own) Icon(XdIcons.check, null, Modifier.size(15.dp), tint = if (on) c.onAcc else c.acc)
                                }
                            }
                        }
                        // The grey right side: the chosen sound.
                        XdMetroPanelColors(grey = true) {
                            val g = Xd.colors
                            val (name, sub) = soundLabel(selected)
                            val file = remember(revision, selected) { X360Custom.soundFile(context, selected) }
                            val title = stringResource(name)
                            Column(
                                Modifier.weight(0.58f).fillMaxHeight().background(if (metro) MetroGreyPane else c.sheet)
                                    .verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(xdHeading(title), style = XdText.sheetTitle, color = g.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                // Where the sound comes from, in a lighter grey box.
                                Row(
                                    Modifier.fillMaxWidth().clip(xdRound(8.dp)).background(g.solid(g.s1)).padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(if (file != null) XdIcons.check else XdIcons.speaker, null, Modifier.size(20.dp), tint = g.fg)
                                    Text(
                                        if (file != null) stringResource(R.string.x360_sound_yours, file.name)
                                        else stringResource(R.string.x360_sound_builtin, stringResource(sub)),
                                        style = XdText.bodySm, color = g.fg, maxLines = 3, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.height(2.dp))
                                SoundAction(XdIcons.play, stringResource(R.string.x360_sound_hear), stringResource(R.string.x360_sound_play, title)) { hear(selected) }
                                SoundAction(XdIcons.folder, stringResource(R.string.x360_custom_choose), stringResource(R.string.x360_sound_choose_hint)) {
                                    pending = selected
                                    pick.launch(arrayOf("audio/*", "application/ogg", "application/octet-stream"))
                                }
                                if (file != null) SoundAction(XdIcons.reset, stringResource(R.string.x360_custom_reset), stringResource(R.string.x360_sound_reset_hint)) {
                                    X360Custom.clearSound(context, selected)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
