package xendroid.compose.ui.x360

import android.os.SystemClock
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import xendroid.compose.R
import xendroid.compose.ui.design.LocalSwapConfirm
import xendroid.compose.ui.design.LocalXdToast
import xendroid.compose.ui.design.XdDialogEdgeToEdge
import xendroid.compose.ui.design.XdIcons

/**
 * Making a dashboard tile your own (X, or a long press, on one of the app's tiles): a picture of
 * yours to fill it and a name of yours for it. Its action stays the same; Reset gives it back the
 * dashboard's own look. After DashX360's tile customization by ZivvoZ.
 *
 * A page of the Xbox 360 Experience in a window of its own, as the avatar's steps are: a green band with
 * the title, the tile as it will look and the name's box on a pale sheet, the three buttons on a grey bar
 * and A and B along the foot.
 */
@Composable
internal fun X360TileSheet(spec: X360TileSpec, onDismiss: () -> Unit, onOpenGuide: (() -> Unit)? = null) {
    val context = LocalContext.current
    val toast = LocalXdToast.current
    val scope = rememberCoroutineScope()
    val look = spec.look as? X360Look.Action ?: return
    val revision = X360Custom.revision
    val image = remember(revision) { X360Custom.tileImage(context, spec.key) }
    var title by remember { mutableStateOf(X360Custom.tileTitle(context, spec.key) ?: "") }
    var busy by remember { mutableStateOf(false) }
    // The console's keyboard is up, typing the name.
    var typing by remember { mutableStateOf(false) }
    val sound = LocalX360Sound.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val result = X360Custom.importTileImage(context, spec.key, uri)
            busy = false
            if (result != X360Custom.Result.OK) toast.show(context.getString(
                if (result == X360Custom.Result.TOO_BIG) R.string.x360_tile_too_big else R.string.x360_custom_failed,
            ))
        }
    }
    // Leaving, by Done, B, Back or a tap outside, keeps the name as it stands.
    val finish = {
        X360Custom.setTileTitle(context, spec.key, title)
        onDismiss()
    }
    Dialog(
        // In a window of its own, B (A when swapped) is taken by the page and never reaches here: what does is the device's own Back
        // key (a pad's Back button), which leaves as the dashboard's does and opens the Guide.
        onDismissRequest = { finish(); onOpenGuide?.invoke() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false),
    ) {
        // The page draws its own shade.
        (LocalView.current.parent as? DialogWindowProvider)?.window?.setDimAmount(0f)
        XdDialogEdgeToEdge()
        TilePage(
            heading = stringResource(R.string.x360_tile_title, look.label),
            subheading = stringResource(R.string.x360_tile_sub),
            label = look.label,
            color = look.color,
            image = image,
            title = title,
            busy = busy,
            typing = typing,
            onName = { sound(X360Sound.OPEN); typing = true },
            onPicture = { pick.launch(arrayOf("image/*")) },
            onReset = {
                X360Custom.clearTile(context, spec.key)
                title = ""
            },
            onDone = finish,
        )
    }
    if (typing) X360KeyboardDialog(
        text = title,
        onText = { sound(X360Sound.KEY); title = it.take(TITLE_MAX) },
        onClose = { sound(X360Sound.CLOSE); typing = false },
        prompt = stringResource(R.string.x360_tile_name_prompt),
        maxLength = TITLE_MAX,
    )
}

private const val TITLE_MAX = 40

@Composable
private fun TilePage(
    heading: String,
    subheading: String,
    label: String,
    color: Color,
    image: Any?,
    title: String,
    busy: Boolean,
    typing: Boolean,
    onName: () -> Unit,
    onPicture: () -> Unit,
    onReset: () -> Unit,
    onDone: () -> Unit,
) {
    val sound = LocalX360Sound.current
    val swap = LocalSwapConfirm.current
    val focus = remember { FocusRequester() }
    // The press that opened this page must not also press what it lands on: a confirm counts only once it has
    // gone down here.
    val openedAt = remember { SystemClock.uptimeMillis() }
    val confirmDown = remember { BooleanArray(1) }
    var leaving by remember { mutableStateOf(false) }
    // 0: the name's box, 1: the buttons.
    var zone by remember { mutableIntStateOf(0) }
    // 0: Picture, 1: Reset, 2: Done.
    var button by remember { mutableIntStateOf(2) }
    // The pad's confirm and back buttons as they arrive in a window of its own: as the buttons they are, not as the
    // D-pad's centre and Back (swapped when the player swapped them).
    val confirmCode = if (swap) AndroidKeyEvent.KEYCODE_BUTTON_B else AndroidKeyEvent.KEYCODE_BUTTON_A
    val cancelCode = if (swap) AndroidKeyEvent.KEYCODE_BUTTON_A else AndroidKeyEvent.KEYCODE_BUTTON_B

    // The page takes the keys back when the keyboard over it has gone.
    LaunchedEffect(typing) { if (!typing) runCatching { focus.requestFocus() } }

    fun done() {
        if (leaving) return
        leaving = true
        onDone()
    }

    fun press(z: Int, b: Int) {
        if (z == 0) { onName(); return }
        when (b) {
            0 -> if (!busy) { sound(X360Sound.SELECT); onPicture() }
            1 -> if (!busy) { sound(X360Sound.SELECT); onReset() }
            else -> { sound(X360Sound.BACK); done() }
        }
    }

    fun move(dz: Int, db: Int) {
        val nz = (zone + dz).coerceIn(0, 1)
        val nb = if (zone == 1) (button + db).coerceIn(0, 2) else button
        if (nz == zone && nb == button) { sound(X360Sound.EDGE); return }
        sound(if (nz != zone) X360Sound.HEADER else X360Sound.MOVE)
        zone = nz
        button = nb
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.6f))
            .pointerInput(Unit) { detectTapGestures { done() } }
            .focusRequester(focus)
            .onPreviewKeyEvent { e ->
                val native = e.nativeKeyEvent
                val code = native.keyCode
                // Back, as the dialog itself takes it: it closes, keeping the name.
                if (code == AndroidKeyEvent.KEYCODE_BACK) return@onPreviewKeyEvent false
                // B (A when swapped), as it comes in a window of its own: leaves, as Back does.
                if (code == cancelCode) {
                    if (e.type == KeyEventType.KeyUp && !native.isCanceled) { sound(X360Sound.BACK); done() }
                    return@onPreviewKeyEvent true
                }
                if (code == AndroidKeyEvent.KEYCODE_DPAD_CENTER || code == confirmCode || code == AndroidKeyEvent.KEYCODE_ENTER ||
                    code == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER) {
                    when (e.type) {
                        KeyEventType.KeyDown ->
                            if (native.repeatCount == 0 && SystemClock.uptimeMillis() - openedAt >= 250) confirmDown[0] = true
                        KeyEventType.KeyUp -> if (confirmDown[0]) { confirmDown[0] = false; press(zone, button) }
                        else -> {}
                    }
                    return@onPreviewKeyEvent true
                }
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent code in AndroidKeyEvent.KEYCODE_DPAD_UP..AndroidKeyEvent.KEYCODE_DPAD_RIGHT
                when (code) {
                    AndroidKeyEvent.KEYCODE_DPAD_UP -> { move(-1, 0); true }
                    AndroidKeyEvent.KEYCODE_DPAD_DOWN -> { move(1, 0); true }
                    AndroidKeyEvent.KEYCODE_DPAD_LEFT -> { move(0, -1); true }
                    AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> { move(0, 1); true }
                    else -> false
                }
            }
            .focusable(),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            val m = remember(maxWidth, maxHeight) { X360Metrics.of(maxWidth, maxHeight) }
            val panelW = if (m.portrait) 656f else 760f
            Column(
                Modifier
                    .align(Alignment.Center)
                    .width(m.px(panelW))
                    .heightIn(max = maxHeight * 0.94f)
                    .pointerInput(Unit) { detectTapGestures { } },
            ) {
                X360PageBand(m, heading, subheading)
                Column(
                    Modifier.fillMaxWidth().background(GuidePaper).padding(m.px(18f)),
                    verticalArrangement = Arrangement.spacedBy(m.px(14f)),
                ) {
                    // How it will look.
                    Box(Modifier.fillMaxWidth().height(m.px(170f)).background(color)) {
                        if (image != null) AsyncImage(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        Text(
                            title.ifBlank { label }, style = x360Style(m.px(28f).coerceAtLeast(14.dp)), color = Color.White,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.align(Alignment.BottomStart).padding(m.px(14f)),
                        )
                    }
                    NameBox(m, title, label, zone == 0) { zone = 0; press(0, button) }
                }
                // The buttons on a grey bar under the page.
                Row(
                    Modifier.fillMaxWidth().background(GuideSpine).padding(m.px(14f)),
                    horizontalArrangement = Arrangement.spacedBy(m.px(12f), Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    X360PageButton(
                        m, stringResource(if (busy) R.string.x360_custom_importing else R.string.x360_tile_picture),
                        zone == 1 && button == 0, enabled = !busy,
                    ) { zone = 1; button = 0; press(1, 0) }
                    X360PageButton(m, stringResource(R.string.x360_tile_reset), zone == 1 && button == 1, enabled = !busy) {
                        zone = 1; button = 1; press(1, 1)
                    }
                    X360PageButton(m, stringResource(R.string.x360_tile_done), zone == 1 && button == 2) {
                        zone = 1; button = 2; press(1, 2)
                    }
                }
                // The pad's buttons along the foot.
                Row(
                    Modifier.fillMaxWidth().padding(top = m.px(12f)).padding(horizontal = m.px(6f), vertical = m.px(4f)),
                    horizontalArrangement = Arrangement.spacedBy(m.px(26f)), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.x360Tap { press(zone, button) }) { GuideHint(m, if (swap) "B" else "A", stringResource(R.string.x360_select)) }
                    Box(Modifier.x360Tap { sound(X360Sound.BACK); done() }) { GuideHint(m, if (swap) "A" else "B", stringResource(R.string.x360_back)) }
                }
            }
        }
    }
}

/**
 * The tile's name, shown as a field: A or a tap opens the console's keyboard to type it (an input field here brought
 * up Android's own keyboard, which took the screen). White with a grey edge on the pale sheet; green and framed in
 * white while the pad is on it.
 */
@Composable
private fun NameBox(m: X360Metrics, value: String, placeholder: String, focused: Boolean, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(m.px(48f))
            .background(if (focused) X360Colors.green else Color.White)
            .border(
                if (focused) m.px(3f).coerceAtLeast(2.dp) else 1.dp,
                if (focused) Color.White else Color(0x40000000),
            )
            .x360Tap(onOpen)
            .padding(horizontal = m.px(14f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(m.px(12f)),
    ) {
        Icon(XdIcons.keyboard, null, Modifier.size(m.px(22f).coerceAtLeast(14.dp)), tint = if (focused) Color.White else X360Colors.inkSoft)
        Text(
            value.ifEmpty { placeholder }, style = x360Style(m.px(19f).coerceAtLeast(11.dp), FontWeight.Normal),
            color = if (focused) Color.White else if (value.isEmpty()) X360Colors.inkSoft else X360Colors.ink,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
    }
}
