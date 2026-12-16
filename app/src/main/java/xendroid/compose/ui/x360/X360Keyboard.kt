package xendroid.compose.ui.x360

import android.os.SystemClock
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.delay
import xendroid.compose.R
import xendroid.compose.ui.design.ButtonGlyph
import xendroid.compose.ui.design.LocalPadShadow
import xendroid.compose.ui.design.LocalSwapConfirm
import xendroid.compose.ui.design.XdDialogEdgeToEdge

/** The keys' pages: letters and numbers, symbols, accented letters. */
private enum class KeyPage { LETTERS, SYMBOLS, ACCENTS }

private val PAGES = mapOf(
    KeyPage.LETTERS to listOf("abcdefg123", "hijklmn456", "opqrstu789", "vwxyz-@_0."),
    KeyPage.SYMBOLS to listOf("!?\"#$%&'()", "*+,/:;<=>[", "]\\^`{|}~€£", "¥¢§°±×÷¿¡…"),
    KeyPage.ACCENTS to listOf("àáâãäåæçèé", "êëìíîïñòóô", "õöøùúûüýÿß", "œ¡¿«»ìòùĉŝ"),
)

private val PANEL = Color(0xFFD5D8D7)
private val KEY = Color(0xFFF3F4F3)
private val KEY_EDGE = Color(0xFFB4B8B6)
private val FOCUS = Color(0xFF5DB12F)

/**
 * The search box opened: an on-screen keyboard after the 2012 console's (the typed text across
 * the top with its cursor, the keys in alphabetical order with the numbers beside them, Left /
 * Symbols / Caps down the left, Right / Accents / Done down the right, Backspace and Space along
 * the foot). The pad's shortcuts work as they did: X backspace, Y space, LB / RB move the cursor,
 * LT symbols, RT accents, the left stick's click caps, Start done, B closes. A keyboard plugged
 * in types too, and the results change behind it as you type.
 */
@Composable
internal fun X360Keyboard(
    query: String,
    onQuery: (String) -> Unit,
    onClose: () -> Unit,
    /** The line over the typed text; the search's own when null. */
    prompt: String? = null,
    maxLength: Int = 80,
) {
    var cursor by remember { mutableIntStateOf(query.length) }
    var page by remember { mutableStateOf(KeyPage.LETTERS) }
    var caps by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    // The A press that opened the keyboard must not also press its first key: a confirm key
    // counts only once it has gone down while the keyboard was open.
    val openedAt = remember { SystemClock.uptimeMillis() }
    val confirmDown = remember { BooleanArray(1) }
    // The pad's confirm and back buttons as they arrive here: in a window of its own (the keyboard
    // over a sheet) MainActivity does not turn them into the D-pad's centre and Back, so they come
    // as the buttons they are (swapped when the player swapped them).
    val swap = LocalSwapConfirm.current
    val confirmCode = if (swap) AndroidKeyEvent.KEYCODE_BUTTON_B else AndroidKeyEvent.KEYCODE_BUTTON_A
    val cancelCode = if (swap) AndroidKeyEvent.KEYCODE_BUTTON_A else AndroidKeyEvent.KEYCODE_BUTTON_B
    // The focus moved by the player: the opening focus stops being asked for.
    val moved = remember { BooleanArray(1) }
    BackHandler { onClose() }

    fun set(text: String, at: Int) {
        cursor = at.coerceIn(0, text.length)
        if (text != query) onQuery(text)
    }
    fun type(s: String) {
        val c = cursor.coerceIn(0, query.length)
        if (query.length + s.length > maxLength) return
        set(query.substring(0, c) + s + query.substring(c), c + s.length)
    }
    fun backspace() {
        val c = cursor.coerceIn(0, query.length)
        if (c > 0) set(query.removeRange(c - 1, c), c - 1)
    }
    fun move(by: Int) { cursor = (cursor + by).coerceIn(0, query.length) }
    fun flip(to: KeyPage) { page = if (page == to) KeyPage.LETTERS else to }

    Box(
        Modifier.fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .pointerInput(Unit) { detectTapGestures { onClose() } }
            .onPreviewKeyEvent { e ->
                val native = e.nativeKeyEvent
                if (e.type == KeyEventType.KeyDown && native.keyCode in AndroidKeyEvent.KEYCODE_DPAD_UP..AndroidKeyEvent.KEYCODE_DPAD_RIGHT) moved[0] = true
                // B (A when swapped), as it comes in a window of its own: closes, as Back does.
                if (native.keyCode == cancelCode) {
                    if (e.type == KeyEventType.KeyUp && !native.isCanceled) onClose()
                    return@onPreviewKeyEvent true
                }
                if (native.keyCode == AndroidKeyEvent.KEYCODE_DPAD_CENTER || native.keyCode == confirmCode ||
                    native.keyCode == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER) {
                    return@onPreviewKeyEvent when (e.type) {
                        KeyEventType.KeyDown -> {
                            // Still the press that opened it (held, or arriving just after): swallowed.
                            if (native.repeatCount > 0 && !confirmDown[0]) true
                            else if (native.repeatCount == 0 && SystemClock.uptimeMillis() - openedAt < 250) true
                            else { confirmDown[0] = true; false }
                        }
                        KeyEventType.KeyUp -> if (!confirmDown[0]) true else { confirmDown[0] = false; false }
                        else -> false
                    }
                }
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (native.keyCode) {
                    AndroidKeyEvent.KEYCODE_BUTTON_X, AndroidKeyEvent.KEYCODE_DEL -> { backspace(); true }
                    AndroidKeyEvent.KEYCODE_BUTTON_Y -> { type(" "); true }
                    AndroidKeyEvent.KEYCODE_BUTTON_L1, AndroidKeyEvent.KEYCODE_MOVE_HOME -> { move(-1); true }
                    AndroidKeyEvent.KEYCODE_BUTTON_R1, AndroidKeyEvent.KEYCODE_MOVE_END -> { move(1); true }
                    AndroidKeyEvent.KEYCODE_BUTTON_L2 -> { if (native.repeatCount == 0) flip(KeyPage.SYMBOLS); true }
                    AndroidKeyEvent.KEYCODE_BUTTON_R2 -> { if (native.repeatCount == 0) flip(KeyPage.ACCENTS); true }
                    AndroidKeyEvent.KEYCODE_BUTTON_THUMBL -> { if (native.repeatCount == 0) caps = !caps; true }
                    AndroidKeyEvent.KEYCODE_BUTTON_START, AndroidKeyEvent.KEYCODE_ENTER -> { onClose(); true }
                    else -> {
                        // A keyboard plugged in: its printable keys type.
                        val ch = native.unicodeChar
                        if (ch != 0 && !Character.isISOControl(ch) && !native.isCtrlPressed) {
                            type(String(Character.toChars(ch))); true
                        } else false
                    }
                }
            },
    ) {
        BoxWithConstraints(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            // Sized from the screen: five rows of keys under the text, as tall as fits.
            val keyH = minOf(maxWidth * 0.045f, maxHeight * 0.1f).coerceIn(30.dp, 56.dp)
            Column(Modifier.fillMaxWidth()) {
                // The header: what is being typed for, on the dashboard's charcoal.
                Column(
                    Modifier.fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color(0xFF3B4140), Color(0xFF5E6361))))
                        .padding(horizontal = 28.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(prompt ?: stringResource(R.string.x360_kb_prompt), style = x360Style(keyH * 0.36f), color = X360Colors.text)
                    TypedText(query, cursor, keyH)
                }
                // The keys.
                Row(
                    // Clear of the navigation bar where one shows (in a window of its own, over a sheet).
                    Modifier.fillMaxWidth().background(PANEL).navigationBarsPadding().padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val sideH = (keyH * 5 + 6.dp * 4 - 6.dp * 2) / 3
                    Column(Modifier.weight(1.6f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SideKey(stringResource(R.string.x360_kb_left), "LB", sideH) { move(-1) }
                        SideKey(stringResource(if (page == KeyPage.SYMBOLS) R.string.x360_kb_letters else R.string.x360_kb_symbols), "LT", sideH,
                            on = page == KeyPage.SYMBOLS) { flip(KeyPage.SYMBOLS) }
                        SideKey(stringResource(R.string.x360_kb_caps), "L3", sideH, on = caps) { caps = !caps }
                    }
                    Column(Modifier.weight(10f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        PAGES.getValue(page).forEachIndexed { r, row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                row.forEachIndexed { i, base ->
                                    val ch = if (caps) base.uppercase() else base.toString()
                                    CharKey(ch, keyH, Modifier.weight(1f).then(if (r == 0 && i == 0) Modifier.focusRequester(first) else Modifier)) { type(ch) }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            WideKey(stringResource(R.string.x360_kb_backspace), "X", keyH, Modifier.weight(1f)) { backspace() }
                            WideKey(stringResource(R.string.x360_kb_space), "Y", keyH, Modifier.weight(1f)) { type(" ") }
                        }
                    }
                    Column(Modifier.weight(1.6f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SideKey(stringResource(R.string.x360_kb_right), "RB", sideH) { move(1) }
                        SideKey(stringResource(R.string.x360_kb_accents), "RT", sideH, on = page == KeyPage.ACCENTS) { flip(KeyPage.ACCENTS) }
                        SideKey(stringResource(R.string.x360_kb_done), "▶", sideH, done = true) { onClose() }
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        runCatching { first.requestFocus() }
        // In a window of its own the focus only holds once the window is up: ask again then, and
        // for a moment more, until the player moves it.
        withFrameNanos { }
        withFrameNanos { }
        repeat(8) {
            if (moved[0]) return@LaunchedEffect
            runCatching { first.requestFocus() }
            delay(120)
        }
    }
}

/**
 * The keyboard over a sheet (a tile's name): in a window of its own above the sheet's, so it
 * covers the screen's lower part as on the dashboard, rather than sitting inside the sheet and
 * scrolling it. Android's own keyboard never comes up.
 */
@Composable
internal fun X360KeyboardDialog(
    text: String,
    onText: (String) -> Unit,
    onClose: () -> Unit,
    prompt: String? = null,
    maxLength: Int = 80,
) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // The keyboard draws its own shade.
        (LocalView.current.parent as? DialogWindowProvider)?.window?.setDimAmount(0f)
        XdDialogEdgeToEdge()
        X360Keyboard(text, onText, onClose, prompt, maxLength)
    }
}

/** What has been typed, on a white field with a green edge, and the cursor where it stands. */
@Composable
private fun TypedText(text: String, cursor: Int, keyH: Dp) {
    val c = cursor.coerceIn(0, text.length)
    val style = x360Style(keyH * 0.5f, FontWeight.Light)
    val scroll = rememberScrollState()
    LaunchedEffect(text, c) { scroll.scrollTo(scroll.maxValue) }
    Row(
        Modifier.fillMaxWidth().height(keyH * 1.1f).background(Color.White),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(6.dp).fillMaxHeight().background(X360Colors.green))
        Row(
            Modifier.weight(1f).padding(horizontal = 12.dp).horizontalScroll(scroll),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text.substring(0, c), style = style, color = X360Colors.ink, maxLines = 1, softWrap = false)
            Box(Modifier.width(2.dp).height(keyH * 0.62f).background(X360Colors.green))
            Text(text.substring(c), style = style, color = X360Colors.ink, maxLines = 1, softWrap = false)
        }
    }
}

/**
 * A pad's confirm button on the key that has the focus, for a window of its own, where the key's
 * click does not take it. The key's own click goes first and, where it takes the button, this
 * never sees it.
 */
private fun Modifier.padPress(confirm: Int, onPress: () -> Unit): Modifier = onKeyEvent { e ->
    val native = e.nativeKeyEvent
    if (native.keyCode != confirm) false
    else {
        if (e.type == KeyEventType.KeyDown && native.repeatCount == 0) onPress()
        true
    }
}

/** The pad's confirm button as it arrives in this window (see [X360Keyboard]). */
@Composable
private fun confirmButton(): Int =
    if (LocalSwapConfirm.current) AndroidKeyEvent.KEYCODE_BUTTON_B else AndroidKeyEvent.KEYCODE_BUTTON_A

/** A key's look: white with a grey edge, green with white words while it has the selection. */
private fun keyLook(focused: Boolean, on: Boolean = false, done: Boolean = false): Pair<Color, Color> = when {
    focused -> FOCUS to Color.White
    done -> Color(0xFF4C9A2A) to Color.White
    on -> Color(0xFFDDEFD2) to X360Colors.ink
    else -> KEY to X360Colors.ink
}

@Composable
private fun CharKey(ch: String, h: Dp, modifier: Modifier, onPress: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val (bg, fg) = keyLook(focused)
    val confirm = confirmButton()
    Box(
        modifier.height(h).border(1.dp, if (focused) FOCUS else KEY_EDGE).background(bg)
            .padPress(confirm, onPress)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onPress),
        contentAlignment = Alignment.Center,
    ) {
        Text(ch, style = x360Style(h * 0.42f), color = fg, textAlign = TextAlign.Center)
    }
}

/** Backspace and Space: a wide key with the pad button that does the same. */
@Composable
private fun WideKey(label: String, button: String, h: Dp, modifier: Modifier, onPress: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val (bg, fg) = keyLook(focused)
    val confirm = confirmButton()
    Row(
        modifier.height(h).border(1.dp, if (focused) FOCUS else KEY_EDGE).background(bg)
            .padPress(confirm, onPress)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onPress)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FlatGlyph(button, h * 0.5f)
        Text(label, style = x360Style(h * 0.36f), color = fg, maxLines = 1)
    }
}

/** Left, Symbols, Caps, Right, Accents and Done: taller keys down the sides, their pad button above the name. */
@Composable
private fun ColumnScope.SideKey(
    label: String,
    button: String,
    h: Dp,
    on: Boolean = false,
    done: Boolean = false,
    onPress: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val (bg, fg) = keyLook(focused, on, done)
    val confirm = confirmButton()
    Column(
        Modifier.fillMaxWidth().height(h).border(1.dp, if (focused) FOCUS else KEY_EDGE).background(bg)
            .padPress(confirm, onPress)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onPress)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        KeyIcon(button, h * 0.34f, light = focused || done)
        Text(label, style = x360Style(h * 0.22f), color = fg, maxLines = 1, textAlign = TextAlign.Center)
    }
}

/**
 * A side key's mark, after the console's: a dark arrow beside the bumper that moves the cursor,
 * the trigger (symbols, accents), the pressed stick (caps), a play disc (done). [light] on a key
 * that is green (it has the selection, or is Done): the arrow and disc turn white.
 */
/** A pad glyph without the drop shadow the legends give the dark ones: the keys are their own plates. */
@Composable
private fun FlatGlyph(button: String, size: Dp) {
    CompositionLocalProvider(LocalPadShadow provides false) { ButtonGlyph(button, size) }
}

@Composable
private fun KeyIcon(name: String, h: Dp, light: Boolean) {
    val ink = if (light) Color.White else Color(0xFF2B2D2C)
    when (name) {
        "LB" -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            CursorArrow(left = true, h * 0.62f, ink)
            FlatGlyph("LB", h * 0.78f)
        }
        "RB" -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            FlatGlyph("RB", h * 0.78f)
            CursorArrow(left = false, h * 0.62f, ink)
        }
        "\u25B6" -> PlayDisc(h * 0.82f, ink, if (light) Color(0xFF4C9A2A) else Color.White)
        else -> FlatGlyph(name, h * 0.8f)
    }
}

/** A block arrow, the way the cursor moves. */
@Composable
private fun CursorArrow(left: Boolean, h: Dp, color: Color) {
    Canvas(Modifier.size(h * 1.25f, h)) {
        val w = this.size.width
        val ht = this.size.height
        val head = w * 0.5f
        val top = (ht - ht * 0.36f) / 2f
        val bottom = (ht + ht * 0.36f) / 2f
        val p = Path().apply {
            if (left) {
                moveTo(0f, ht / 2f); lineTo(head, 0f); lineTo(head, top); lineTo(w, top)
                lineTo(w, bottom); lineTo(head, bottom); lineTo(head, ht)
            } else {
                moveTo(w, ht / 2f); lineTo(w - head, 0f); lineTo(w - head, top); lineTo(0f, top)
                lineTo(0f, bottom); lineTo(w - head, bottom); lineTo(w - head, ht)
            }
            close()
        }
        drawPath(p, color)
    }
}

/** Done: a disc with a play triangle, as the console's Start button. */
@Composable
private fun PlayDisc(d: Dp, disc: Color, mark: Color) {
    Canvas(Modifier.size(d)) {
        val s = this.size.minDimension
        drawCircle(disc)
        drawPath(Path().apply {
            moveTo(s * 0.40f, s * 0.27f); lineTo(s * 0.73f, s * 0.5f); lineTo(s * 0.40f, s * 0.73f); close()
        }, mark)
    }
}
