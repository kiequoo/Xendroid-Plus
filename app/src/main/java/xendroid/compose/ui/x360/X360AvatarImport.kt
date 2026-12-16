package xendroid.compose.ui.x360

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import xendroid.compose.R
import xendroid.compose.ui.design.LocalSelectSound
import xendroid.compose.ui.design.LocalXdToast
import xendroid.compose.ui.design.NoteTone
import xendroid.compose.ui.design.Xd
import xendroid.compose.ui.design.XdButton
import xendroid.compose.ui.design.XdButtonKind
import xendroid.compose.ui.design.XdButtonSize
import xendroid.compose.ui.design.XdIcons
import xendroid.compose.ui.design.XdMenuItem
import xendroid.compose.ui.design.XdNote
import xendroid.compose.ui.design.XdSheet
import xendroid.compose.ui.design.XdText

/*
 * Giving a profile its 3D avatar from a file: the one way to choose the file, wherever it is asked for (the profile's
 * edit page and menu, the settings row, the sign-in page), and the question the sign-in page asks of a profile that
 * has none. The steps that say how to get the file are a page of their own, in X360AvatarHowTo.kt.
 */

/** Where the avatar file can be made: a free, fan-made rebuild of the console's avatar editor, which exports a .glb. */
internal const val X360_AVATAR_SITE = "https://360sona.com"

/** Choosing an avatar file: [launch] asks for it, for a profile; [busy] while the chosen one is being read. */
internal class X360AvatarImporter(val busy: Boolean, private val start: (String) -> Unit) {
    fun launch(xuid: String) {
        if (!busy) start(xuid)
    }
}

/**
 * The file chooser for a profile's avatar. [onResult] says how it went for the profile it was asked for; a chooser
 * that is left without a file says nothing.
 */
@Composable
internal fun rememberX360AvatarImporter(onResult: (xuid: String, result: X360Custom.Result) -> Unit): X360AvatarImporter {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val done by rememberUpdatedState(onResult)
    var busy by remember { mutableStateOf(false) }
    // The chooser gives its file back to a callback that cannot be told whose it is.
    val target = remember { arrayOfNulls<String>(1) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val xuid = target[0]
        if (uri == null || xuid == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val result = X360Custom.importAvatar(context, xuid, uri)
            busy = false
            done(xuid, result)
        }
    }
    return X360AvatarImporter(busy) { xuid ->
        target[0] = xuid
        pick.launch(arrayOf("*/*"))
    }
}

/** What to tell the player about how an import went. */
@StringRes
internal fun X360Custom.Result.message(): Int = when (this) {
    X360Custom.Result.OK -> R.string.x360_avatar_done
    X360Custom.Result.TOO_BIG -> R.string.x360_avatar_too_big
    X360Custom.Result.FAILED -> R.string.x360_avatar_failed
}

/**
 * What the sign-in page asks of a profile with no avatar yet, before it signs it in: import a file, or go on with
 * the plain figure, and how to get a file. B leaves it, and the profile stays signed out.
 */
@Composable
internal fun X360AvatarAskSheet(
    name: String,
    xuid: String,
    /** A file was imported for [xuid]: its avatar is in place, and the page goes on. */
    onImported: () -> Unit,
    /** Go on without an avatar. */
    onContinue: () -> Unit,
    /** Leave without signing in. */
    onDismiss: () -> Unit,
) {
    var howTo by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Int?>(null) }
    val importer = rememberX360AvatarImporter { _, result ->
        if (result == X360Custom.Result.OK) onImported() else problem = result.message()
    }
    XdSheet(
        onDismiss = onDismiss,
        title = stringResource(R.string.x360_avatar_ask_title),
        dismissible = !importer.busy,
        band = true,
    ) {
        Text(stringResource(R.string.x360_avatar_ask_text, name), style = XdText.body, color = Xd.colors.fg2)
        problem?.let { XdNote(stringResource(it), tone = NoteTone.ERROR) }
        Column {
            XdMenuItem(
                stringResource(if (importer.busy) R.string.x360_custom_importing else R.string.x360_avatar_import),
                { problem = null; importer.launch(xuid) },
                icon = XdIcons.image, subtitle = stringResource(R.string.x360_avatar_ask_import_sub), enabled = !importer.busy,
            )
            XdMenuItem(
                stringResource(R.string.x360_avatar_ask_continue), onContinue,
                icon = XdIcons.play, subtitle = stringResource(R.string.x360_avatar_ask_continue_sub), enabled = !importer.busy,
            )
            XdMenuItem(
                stringResource(R.string.x360_howto_title), { howTo = true },
                icon = XdIcons.info, subtitle = stringResource(R.string.x360_avatar_ask_howto_sub), enabled = !importer.busy,
            )
        }
    }
    if (howTo) X360AvatarHowToSheet { howTo = false }
}

/**
 * In a profile's edit page: its 3D avatar for the Xbox 360 Experience: import a file for it (or replace or remove the
 * one it has), and how to get a file. [compact] is for a line of a form that names it itself: just the buttons (the button says whether it has one).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun X360ProfileAvatarOption(xuid: String, name: String, compact: Boolean = false) {
    val context = LocalContext.current
    val toast = LocalXdToast.current
    val revision = X360Custom.revision
    val custom = remember(revision, xuid) { X360Custom.avatar(context, xuid) != null }
    var howTo by remember { mutableStateOf(false) }
    val importer = rememberX360AvatarImporter { _, result -> toast.show(context.getString(result.message())) }
    val select = LocalSelectSound.current
    val who = name.ifBlank { stringResource(R.string.x360_player) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!compact) Text(stringResource(R.string.x360_avatar_profile_title), style = XdText.labelSm, color = Xd.colors.fg2)
        // (Compact: the button says it, Replace or Import, and Remove is there only if there is one.)
        if (!compact) Text(
            stringResource(if (custom) R.string.x360_avatar_profile_has else R.string.x360_avatar_profile_none, who),
            style = XdText.body, color = Xd.colors.fg2,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            XdButton(
                stringResource(when {
                    importer.busy -> R.string.x360_custom_importing
                    custom -> R.string.x360_avatar_replace
                    else -> R.string.x360_avatar_import
                }),
                { select?.invoke(); importer.launch(xuid) }, kind = XdButtonKind.PRIMARY, size = XdButtonSize.SM, icon = XdIcons.image, enabled = !importer.busy,
            )
            if (custom) XdButton(stringResource(R.string.x360_avatar_remove), {
                select?.invoke()
                X360Custom.clearAvatar(context, xuid)
                toast.show(context.getString(R.string.x360_avatar_removed))
            }, kind = XdButtonKind.GHOST, size = XdButtonSize.SM, icon = XdIcons.x, enabled = !importer.busy)
            XdButton(stringResource(R.string.x360_howto_button), { select?.invoke(); howTo = true }, kind = XdButtonKind.GHOST, size = XdButtonSize.SM, icon = XdIcons.info)
        }
    }
    if (howTo) X360AvatarHowToSheet { howTo = false }
}

/**
 * In the edit page of a profile that is not made yet: it has no id to keep an avatar under, so the file is chosen here
 * ([chosen]) and goes in with the profile, when it is made. Remove only forgets the choice.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun X360NewProfileAvatarOption(chosen: Uri?, onChosen: (Uri?) -> Unit) {
    var howTo by remember { mutableStateOf(false) }
    val select = LocalSelectSound.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) onChosen(uri) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        XdButton(
            stringResource(if (chosen != null) R.string.x360_avatar_replace else R.string.x360_avatar_import),
            { select?.invoke(); pick.launch(arrayOf("*/*")) }, kind = XdButtonKind.PRIMARY, size = XdButtonSize.SM, icon = XdIcons.image,
        )
        if (chosen != null) XdButton(
            stringResource(R.string.x360_avatar_remove), { select?.invoke(); onChosen(null) },
            kind = XdButtonKind.GHOST, size = XdButtonSize.SM, icon = XdIcons.x,
        )
        XdButton(stringResource(R.string.x360_howto_button), { select?.invoke(); howTo = true }, kind = XdButtonKind.GHOST, size = XdButtonSize.SM, icon = XdIcons.info)
    }
    if (howTo) X360AvatarHowToSheet { howTo = false }
}
