package xendroid.compose.ui.settings

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import kotlinx.coroutines.launch
import xendroid.compose.ui.design.LocalXdToast
import xendroid.compose.ui.design.XdButton
import xendroid.compose.ui.design.XdButtonKind
import xendroid.compose.ui.design.XdButtonSize
import xendroid.compose.ui.x360.X360Custom
import xendroid.compose.ui.x360.X360Sound
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import xendroid.compose.R
import xendroid.compose.settings.AppLanguage
import xendroid.compose.settings.AppLanguageStore
import xendroid.compose.settings.SettingCatalog
import xendroid.compose.settings.SettingLevel
import xendroid.compose.settings.SettingLevelStore
import xendroid.compose.ui.design.InputModePref
import xendroid.compose.ui.design.InputModeStore
import xendroid.compose.ui.design.LocalXdNavigator
import xendroid.compose.ui.design.XdLayout
import xendroid.compose.ui.design.XdSegmented
import xendroid.compose.ui.design.XdSelect
import xendroid.compose.ui.design.XdSheetOption
import xendroid.compose.ui.design.XdStepper
import xendroid.compose.ui.design.XdSwitch
import xendroid.compose.ui.x360.X360ExperienceStore
import xendroid.compose.ui.x360.rememberX360Experience
import xendroid.compose.ui.theme.UiScale
import xendroid.compose.ui.theme.UiScaleStore
import xendroid.compose.ui.theme.UiScaling
import xendroid.compose.ui.x360.message

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

private fun percent(value: Float): String = NumberFormat.getPercentInstance().format(value.toDouble())

/** Touch or controller layout: automatic (a controller is connected), or always one of them. */
@Composable
fun InputModeOption() {
    val context = LocalContext.current
    var pref by remember { mutableStateOf(InputModeStore.read(context)) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        XdSheetOption(stringResource(R.string.xd_app_input_mode), subtitle = stringResource(when (pref) {
            InputModePref.AUTO -> R.string.xd_app_input_auto_sub
            InputModePref.TOUCH -> R.string.xd_app_input_touch_sub
            InputModePref.CONTROLLER -> R.string.xd_app_input_controller_sub
        }), stack = XdLayout.shouldStackOptionRow(maxWidth.value)) {
            XdSegmented(listOf(InputModePref.AUTO to stringResource(R.string.xd_app_input_auto),
                InputModePref.TOUCH to stringResource(R.string.xd_app_input_touch),
                InputModePref.CONTROLLER to stringResource(R.string.xd_app_input_controller)), pref,
                { pref = it; InputModeStore.write(context, it) })
        }
    }
}

/** Standard library look vs. the 2012 Xbox 360 Metro dashboard. */
@Composable
fun X360ExperienceOption(showOpenDashboard: Boolean = true) {
    val context = LocalContext.current
    val nav = LocalXdNavigator.current
    val toast = LocalXdToast.current
    val enabled = rememberX360Experience()
    fun setMode(on: Boolean) {
        if (on == enabled) return
        if (nav.x360Available) nav.setX360(on, open = false) else X360ExperienceStore.setEnabled(context, on)
        if (!on) {
            toast.show(
                context.getString(R.string.x360_switch_off_done),
                context.getString(R.string.xd_undo),
            ) {
                if (nav.x360Available) nav.setX360(true, open = false) else X360ExperienceStore.setEnabled(context, true)
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stack = XdLayout.shouldStackOptionRow(maxWidth.value)
        XdSheetOption(
            stringResource(R.string.x360_mode_title),
            subtitle = stringResource(if (enabled) R.string.x360_mode_x360_sub else R.string.x360_mode_standard_sub),
            stack = stack,
        ) {
            Column(
                horizontalAlignment = if (stack) Alignment.Start else Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                XdSegmented(
                    listOf(
                        false to stringResource(R.string.x360_mode_standard),
                        true to stringResource(R.string.x360_switch_label),
                    ),
                    enabled,
                    ::setMode,
                )
                if (enabled && showOpenDashboard && nav.x360Available) {
                    XdButton(
                        stringResource(R.string.x360_mode_open),
                        { nav.setX360(true, open = true) },
                        size = XdButtonSize.SM,
                        kind = XdButtonKind.PRIMARY,
                    )
                }
            }
        }
    }
}

/** The Xbox 360 Experience's sounds (moving, channels, opening, going back, the startup chord). */
@Composable
fun X360SoundsOption() {
    val context = LocalContext.current
    var on by remember { mutableStateOf(X360ExperienceStore.soundsEnabled(context)) }
    val title = stringResource(R.string.x360_sounds_title)
    XdSheetOption(title, subtitle = stringResource(R.string.x360_sounds_sub)) {
        XdSwitch(on, { enabled ->
            on = enabled
            X360ExperienceStore.setSoundsEnabled(context, enabled)
        }, contentDescription = title)
    }
}

/**
 * The Xbox 360 Experience's startup: the built-in animation, or a video of the player's own,
 * copied into the app ([X360Custom]), and how much louder that video plays.
 */
@Composable
fun X360StartupVideoOption() {
    val context = LocalContext.current
    val toast = LocalXdToast.current
    val scope = rememberCoroutineScope()
    var custom by remember { mutableStateOf(X360Custom.bootVideo(context) != null) }
    var busy by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val result = X360Custom.importBootVideo(context, uri)
            busy = false
            custom = X360Custom.bootVideo(context) != null
            toast.show(context.getString(when (result) {
                X360Custom.Result.OK -> R.string.x360_custom_video_done
                X360Custom.Result.TOO_BIG -> R.string.x360_custom_video_too_big
                X360Custom.Result.FAILED -> R.string.x360_custom_failed
            }))
        }
    }
    XdSheetOption(
        stringResource(R.string.x360_custom_video_title),
        subtitle = stringResource(if (custom) R.string.x360_custom_video_yours else R.string.x360_custom_video_default),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (custom) XdButton(stringResource(R.string.x360_custom_reset), {
                X360Custom.clearBootVideo(context)
                custom = false
            }, size = XdButtonSize.SM, enabled = !busy)
            XdButton(stringResource(if (busy) R.string.x360_custom_importing else R.string.x360_custom_choose),
                { pick.launch(arrayOf("video/*", "application/mp4", "application/octet-stream")) },
                kind = XdButtonKind.PRIMARY, size = XdButtonSize.SM, enabled = !busy)
        }
    }
    // How much louder the video plays, once there is one.
    if (custom) {
        var boost by remember { mutableStateOf(X360Custom.bootBoostDb(context)) }
        fun change(db: Int) {
            boost = db.coerceIn(0, X360Custom.MAX_BOOST_DB)
            X360Custom.setBootBoostDb(context, boost)
        }
        XdSheetOption(stringResource(R.string.x360_custom_video_boost), subtitle = stringResource(R.string.x360_custom_video_boost_sub)) {
            XdStepper(stringResource(R.string.x360_custom_video_boost_db, boost), { change(boost - 2) }, { change(boost + 2) },
                canPrevious = boost > 0, canNext = boost < X360Custom.MAX_BOOST_DB)
        }
    }
}

/**
 * The Xbox 360 Experience's sounds from a folder of the player's: each file named after a moment
 * ("move.wav", "launch.ogg"…) replaces that sound; the rest stay built in ([X360Custom]).
 */
@Composable
fun X360SoundPackOption() {
    val context = LocalContext.current
    val toast = LocalXdToast.current
    val scope = rememberCoroutineScope()
    // Follows every change, whole packs and single sounds alike.
    val count = remember(X360Custom.revision) { X360Custom.soundCount(context) }
    var busy by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val taken = X360Custom.importSounds(context, tree)
            busy = false
            toast.show(
                if (taken > 0) context.resources.getQuantityString(R.plurals.x360_custom_sounds_done, taken, taken)
                else context.getString(R.string.x360_custom_sounds_none)
            )
        }
    }
    XdSheetOption(
        stringResource(R.string.x360_custom_sounds_title),
        subtitle = if (count > 0) stringResource(R.string.x360_custom_sounds_yours, count, X360Sound.entries.size)
        else stringResource(R.string.x360_custom_sounds_default, X360Custom.fileNames),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (count > 0) XdButton(stringResource(R.string.x360_custom_reset), {
                X360Custom.clearSounds(context)
            }, size = XdButtonSize.SM, enabled = !busy)
            // One sound at a time, in a list of them all.
            XdButton(stringResource(R.string.x360_custom_sounds_edit), { editing = true }, size = XdButtonSize.SM, enabled = !busy)
            XdButton(stringResource(if (busy) R.string.x360_custom_importing else R.string.x360_custom_choose_folder),
                { pick.launch(null) }, kind = XdButtonKind.PRIMARY, size = XdButtonSize.SM, enabled = !busy)
        }
    }
    if (editing) X360SoundsSheet(onDismiss = { editing = false })
}

/** The dashboard's backdrop: the built-in grey, or a picture of the player's, darkened under the tiles. */
@Composable
fun X360BackgroundOption() {
    val context = LocalContext.current
    val toast = LocalXdToast.current
    val scope = rememberCoroutineScope()
    val revision = X360Custom.revision
    val custom = remember(revision) { X360Custom.background(context) != null }
    var busy by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val result = X360Custom.importBackground(context, uri)
            busy = false
            toast.show(context.getString(when (result) {
                X360Custom.Result.OK -> R.string.x360_background_done
                X360Custom.Result.TOO_BIG -> R.string.x360_tile_too_big
                X360Custom.Result.FAILED -> R.string.x360_custom_failed
            }))
        }
    }
    XdSheetOption(
        stringResource(R.string.x360_background_title),
        subtitle = stringResource(if (custom) R.string.x360_background_yours else R.string.x360_background_default),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (custom) XdButton(stringResource(R.string.x360_custom_reset), { X360Custom.clearBackground(context) },
                size = XdButtonSize.SM, enabled = !busy)
            XdButton(stringResource(if (busy) R.string.x360_custom_importing else R.string.x360_custom_choose),
                { pick.launch(arrayOf("image/*")) }, kind = XdButtonKind.PRIMARY, size = XdButtonSize.SM, enabled = !busy)
        }
    }
    if (custom) {
        val dim = remember(revision) { X360Custom.backgroundDim(context) }
        XdSheetOption(stringResource(R.string.x360_background_dim), subtitle = stringResource(R.string.x360_background_dim_sub)) {
            XdStepper(stringResource(R.string.x360_percent, dim), { X360Custom.setBackgroundDim(context, dim - 10) },
                { X360Custom.setBackgroundDim(context, dim + 10) }, canPrevious = dim > 0, canNext = dim < 80)
        }
    }
}

/** The 3D avatar of the profile signed in, on the social page and in the profile picker: a .glb of their own (for instance from 360sona.com), or the plain figure. Each profile has its own. */
@Composable
fun X360AvatarOption() {
    val context = LocalContext.current
    val toast = LocalXdToast.current
    val revision = X360Custom.revision
    // Whose avatar this sets: the profile that is signed in now.
    val player by produceState<xendroid.compose.ui.x360.X360SignedIn?>(null) { value = xendroid.compose.ui.x360.x360SignedIn(context) }
    val xuid = player?.xuid
    val name = player?.gamertag?.ifBlank { null } ?: stringResource(R.string.x360_player)
    val custom = remember(revision, xuid) { X360Custom.avatar(context, xuid) != null }
    var howTo by remember { mutableStateOf(false) }
    val importer = xendroid.compose.ui.x360.rememberX360AvatarImporter { _, result ->
        toast.show(context.getString(result.message()))
    }
    XdSheetOption(
        stringResource(R.string.x360_avatar_title),
        subtitle = when {
            xuid == null -> stringResource(R.string.x360_avatar_no_player)
            custom -> stringResource(R.string.x360_avatar_yours, name)
            else -> stringResource(R.string.x360_avatar_default, name)
        },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            XdButton(stringResource(R.string.x360_howto_button), { howTo = true }, size = XdButtonSize.SM)
            if (custom) XdButton(stringResource(R.string.x360_avatar_remove), {
                X360Custom.clearAvatar(context, xuid)
                toast.show(context.getString(R.string.x360_avatar_removed))
            }, size = XdButtonSize.SM, enabled = !importer.busy)
            XdButton(stringResource(if (importer.busy) R.string.x360_custom_importing else R.string.x360_custom_choose),
                { if (xuid != null) importer.launch(xuid) }, kind = XdButtonKind.PRIMARY, size = XdButtonSize.SM, enabled = !importer.busy && xuid != null)
        }
    }
    if (howTo) xendroid.compose.ui.x360.X360AvatarHowToSheet { howTo = false }
}

/** Everything the player made the experience into, saved to one file and brought back from it. */
@Composable
fun X360BackupOption() {
    val context = LocalContext.current
    val toast = LocalXdToast.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val ok = X360Custom.exportTo(context, uri)
            busy = false
            toast.show(context.getString(if (ok) R.string.x360_backup_saved else R.string.x360_backup_failed))
        }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val ok = X360Custom.importFrom(context, uri)
            busy = false
            toast.show(context.getString(if (ok) R.string.x360_backup_restored else R.string.x360_backup_not_ours))
        }
    }
    XdSheetOption(stringResource(R.string.x360_backup_title), subtitle = stringResource(R.string.x360_backup_sub)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            XdButton(stringResource(R.string.x360_backup_import), { restore.launch(arrayOf("application/zip", "application/octet-stream")) },
                size = XdButtonSize.SM, enabled = !busy)
            XdButton(stringResource(R.string.x360_backup_export), { save.launch("xbox360-experience.zip") },
                kind = XdButtonKind.PRIMARY, size = XdButtonSize.SM, enabled = !busy)
        }
    }
}

/** How many settings the lists show: Essential, Advanced, All. */
@Composable
fun SettingLevelOption(level: SettingLevel, onLevel: (SettingLevel) -> Unit) {
    val context = LocalContext.current
    val count = SettingCatalog.settings(level).size
    XdSettingLevelRow(level, count) { onLevel(it); SettingLevelStore.write(context, it) }
}

@Composable
private fun XdSettingLevelRow(level: SettingLevel, count: Int, onLevel: (SettingLevel) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        XdSheetOption(stringResource(R.string.xd_app_level), subtitle = stringResource(when (level) {
            SettingLevel.ESSENTIAL -> R.string.xd_app_level_essential_sub
            SettingLevel.ADVANCED -> R.string.xd_app_level_advanced_sub
            SettingLevel.ALL -> R.string.xd_app_level_all_sub
        }, count), stack = XdLayout.shouldStackOptionRow(maxWidth.value)) {
            XdSegmented(SettingLevel.entries.map { it to levelTitle(it) }, level, onLevel,
                counts = SettingLevel.entries.map { SettingCatalog.settings(it).size })
        }
    }
}

/** Round 2: when the suggestions after a session show: always, only after errors, or never. */
@Composable
fun SessionAdviceOption() {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(xendroid.compose.ui.advice.SessionAdvicePrefs.mode(context)) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        XdSheetOption(stringResource(R.string.adv_option), subtitle = stringResource(R.string.adv_option_sub),
            stack = XdLayout.shouldStackOptionRow(maxWidth.value)) {
            XdSegmented(listOf(
                xendroid.compose.sessions.SessionAdvice.Mode.ALWAYS to stringResource(R.string.adv_mode_always),
                xendroid.compose.sessions.SessionAdvice.Mode.ERRORS to stringResource(R.string.adv_mode_errors),
                xendroid.compose.sessions.SessionAdvice.Mode.NEVER to stringResource(R.string.adv_mode_never),
            ), mode, { mode = it; xendroid.compose.ui.advice.SessionAdvicePrefs.setMode(context, it) })
        }
    }
}

/** U04: which controller button confirms in the app's menus (never in the game). */
@Composable
fun MenuButtonsOption() {
    val context = LocalContext.current
    var swap by remember { mutableStateOf(xendroid.compose.gamepad.MenuButtonPrefs.swapConfirm(context)) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        XdSheetOption(stringResource(R.string.xd_app_menus), subtitle = stringResource(R.string.set_menus_note),
            stack = XdLayout.shouldStackOptionRow(maxWidth.value)) {
            XdSegmented(listOf(false to stringResource(R.string.xd_app_menus_a), true to stringResource(R.string.xd_app_menus_b)), swap,
                { swap = it; xendroid.compose.gamepad.MenuButtonPrefs.setSwapConfirm(context, it) })
        }
    }
}

/** 15l: how large the app draws its screens and its text. Saved at once; followed live. */
@Composable
fun UiScaleOptions() {
    val context = LocalContext.current
    var scale by remember { mutableStateOf(UiScaleStore.read(context)) }
    fun change(next: UiScale) {
        if (next == scale) return
        scale = next
        UiScaleStore.write(context, next)
    }
    val configuration = LocalConfiguration.current
    val size = UiScaling.fittingSize(scale.size, minOf(configuration.screenWidthDp, configuration.screenHeightDp).toFloat())
    val text = UiScaling.fittingText(scale.text, configuration.fontScale)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        XdSheetOption(stringResource(R.string.xd_app_ui_size), subtitle = stringResource(R.string.ui_size_note) +
            if (size < scale.size) " " + stringResource(R.string.ui_size_limited, percent(size)) else "") {
            XdStepper(percent(scale.size), { change(scale.smaller()) }, { change(scale.larger()) },
                canPrevious = scale.size > UiScale.SIZES.first(), canNext = scale.size < UiScale.SIZES.last())
        }
        XdSheetOption(stringResource(R.string.xd_app_text_size), subtitle = stringResource(R.string.ui_text_size_note) +
            if (text < scale.text) " " + stringResource(R.string.ui_text_size_limited, percent(text)) else "") {
            XdStepper(percent(scale.text), { change(scale.smallerText()) }, { change(scale.largerText()) },
                canPrevious = scale.text > UiScale.TEXTS.first(), canNext = scale.text < UiScale.TEXTS.last())
        }
    }
}

/** 15l: the app's language, from the phone's or one the app has. */
@Composable
fun AppLanguageOption() {
    val context = LocalContext.current
    var current by remember { mutableStateOf(AppLanguageStore.current(context)) }
    val system = stringResource(R.string.app_language_system)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        XdSheetOption(stringResource(R.string.app_language_title), subtitle = stringResource(R.string.app_language_note),
            stack = XdLayout.shouldStackOptionRow(maxWidth.value)) {
            XdSelect(AppLanguage.entries.map { it to (it.autonym ?: system) }, current, { language ->
                if (language != current) {
                    current = language
                    context.activity()?.let { AppLanguageStore.set(it, language) }
                }
            })
        }
    }
}
