package xendroid.compose.ui.x360

import android.os.SystemClock
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.launch
import xendroid.compose.R
import xendroid.compose.ui.design.LocalSwapConfirm
import xendroid.compose.ui.design.XdDialogEdgeToEdge

/**
 * How to get an avatar, as a page of the Xbox 360 Experience: a green band with the title and the idea, a pale sheet under
 * it with the steps numbered in green, the note, and the buttons (to the site that makes the file, and to close) on a
 * grey bar, A and B along the foot. It is a window of its own, so it opens the same over the dashboard, a settings page
 * or the profile's page; up and down scroll it, left and right choose the button, A presses it, B closes.
 */
@Composable
fun X360AvatarHowToSheet(onDismiss: () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false),
    ) {
        // The page draws its own shade.
        (LocalView.current.parent as? DialogWindowProvider)?.window?.setDimAmount(0f)
        XdDialogEdgeToEdge()
        HowToPage(onDismiss)
    }
}

@Composable
private fun HowToPage(onClose: () -> Unit) {
    val uris = LocalUriHandler.current
    val sound = LocalX360Sound.current
    val swap = LocalSwapConfirm.current
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val scroll = rememberScrollState()
    val stepPx = with(LocalDensity.current) { 96.dp.toPx() }
    // The press that opened this page must not also press its button: a confirm counts only once it has gone down here.
    val openedAt = remember { SystemClock.uptimeMillis() }
    val confirmDown = remember { BooleanArray(1) }
    var leaving by remember { mutableStateOf(false) }
    // 0: to the site, 1: OK.
    var button by remember { mutableIntStateOf(1) }
    // The pad's confirm and back buttons as they arrive in a window of its own: as the buttons they are, not as the
    // D-pad's centre and Back (swapped when the player swapped them).
    val confirmCode = if (swap) AndroidKeyEvent.KEYCODE_BUTTON_B else AndroidKeyEvent.KEYCODE_BUTTON_A
    val cancelCode = if (swap) AndroidKeyEvent.KEYCODE_BUTTON_A else AndroidKeyEvent.KEYCODE_BUTTON_B

    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    fun close() {
        if (leaving) return
        leaving = true
        sound(X360Sound.BACK)
        onClose()
    }

    fun press(i: Int) {
        sound(X360Sound.SELECT)
        if (i == 0) runCatching { uris.openUri(X360_AVATAR_SITE) } else close()
    }

    fun scrollBy(up: Boolean) {
        if (up && !scroll.canScrollBackward || !up && !scroll.canScrollForward) { sound(X360Sound.EDGE); return }
        scope.launch { scroll.animateScrollBy(if (up) -stepPx else stepPx) }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.6f))
            .pointerInput(Unit) { detectTapGestures { close() } }
            .focusRequester(focus)
            .onPreviewKeyEvent { e ->
                val native = e.nativeKeyEvent
                val code = native.keyCode
                // Back, as the dialog itself takes it: it closes.
                if (code == AndroidKeyEvent.KEYCODE_BACK) return@onPreviewKeyEvent false
                // B (A when swapped), as it comes in a window of its own: closes, as Back does.
                if (code == cancelCode) {
                    if (e.type == KeyEventType.KeyUp && !native.isCanceled) close()
                    return@onPreviewKeyEvent true
                }
                if (code == AndroidKeyEvent.KEYCODE_DPAD_CENTER || code == confirmCode || code == AndroidKeyEvent.KEYCODE_ENTER ||
                    code == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER) {
                    when (e.type) {
                        KeyEventType.KeyDown ->
                            if (native.repeatCount == 0 && SystemClock.uptimeMillis() - openedAt >= 250) confirmDown[0] = true
                        KeyEventType.KeyUp -> if (confirmDown[0]) { confirmDown[0] = false; press(button) }
                        else -> {}
                    }
                    return@onPreviewKeyEvent true
                }
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent code in AndroidKeyEvent.KEYCODE_DPAD_UP..AndroidKeyEvent.KEYCODE_DPAD_RIGHT
                when (code) {
                    AndroidKeyEvent.KEYCODE_DPAD_UP -> { scrollBy(true); true }
                    AndroidKeyEvent.KEYCODE_DPAD_DOWN -> { scrollBy(false); true }
                    AndroidKeyEvent.KEYCODE_DPAD_LEFT ->
                        { if (button > 0) { sound(X360Sound.MOVE); button = 0 } else sound(X360Sound.EDGE); true }
                    AndroidKeyEvent.KEYCODE_DPAD_RIGHT ->
                        { if (button < 1) { sound(X360Sound.MOVE); button = 1 } else sound(X360Sound.EDGE); true }
                    else -> false
                }
            }
            .focusable(),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            val m = remember(maxWidth, maxHeight) { X360Metrics.of(maxWidth, maxHeight) }
            val panelW = if (m.portrait) 656f else 760f
            val steps = listOf(
                stringResource(R.string.x360_howto_step1),
                stringResource(R.string.x360_howto_step2),
                stringResource(R.string.x360_howto_step3),
                stringResource(R.string.x360_howto_step4),
                stringResource(R.string.x360_howto_step5),
            )
            Column(
                Modifier
                    .align(Alignment.Center)
                    .width(m.px(panelW))
                    .heightIn(max = maxHeight * 0.94f)
                    .pointerInput(Unit) { detectTapGestures { } },
            ) {
                X360PageBand(m, stringResource(R.string.x360_howto_title), stringResource(R.string.x360_howto_intro))
                Column(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                    Column(
                        Modifier
                            .weight(1f, fill = false)
                            .fillMaxWidth()
                            .background(GuidePaper)
                            .greenScrollbar(scroll, m.px(6f).coerceAtLeast(3.dp))
                            .verticalScroll(scroll)
                            .padding(start = m.px(18f), end = m.px(26f), top = m.px(18f), bottom = m.px(18f)),
                        verticalArrangement = Arrangement.spacedBy(m.px(16f)),
                    ) {
                        steps.forEachIndexed { i, step ->
                            Row(horizontalArrangement = Arrangement.spacedBy(m.px(14f))) {
                                Box(
                                    Modifier.size(m.px(32f)).background(X360Colors.green),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        "${i + 1}", style = x360Style(m.px(18f).coerceAtLeast(11.dp), FontWeight.SemiBold),
                                        color = Color.White, maxLines = 1, textAlign = TextAlign.Center,
                                    )
                                }
                                Text(
                                    step, style = x360Style(m.px(17f).coerceAtLeast(11.dp)), color = X360Colors.ink,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        // The note: on a white card with a green edge.
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).background(Color.White)) {
                            Box(Modifier.width(m.px(5f).coerceAtLeast(3.dp)).fillMaxHeight().background(X360Colors.green))
                            Text(
                                stringResource(R.string.x360_howto_note), style = x360Style(m.px(15f).coerceAtLeast(10.dp)),
                                color = X360Colors.inkSoft, modifier = Modifier.padding(m.px(12f)),
                            )
                        }
                    }
                    // The buttons on a grey bar under the page, which stays in sight as the page scrolls.
                    Row(
                        Modifier.fillMaxWidth().background(GuideSpine).padding(m.px(14f)),
                        horizontalArrangement = Arrangement.spacedBy(m.px(12f), Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        X360PageButton(m, stringResource(R.string.x360_howto_site), button == 0) { button = 0; press(0) }
                        X360PageButton(m, stringResource(R.string.common_ok), button == 1) { button = 1; press(1) }
                    }
                }
                // The pad's buttons along the foot.
                Row(
                    Modifier.fillMaxWidth().padding(top = m.px(12f)).padding(horizontal = m.px(6f), vertical = m.px(4f)),
                    horizontalArrangement = Arrangement.spacedBy(m.px(26f)), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.x360Tap { press(button) }) { GuideHint(m, if (swap) "B" else "A", stringResource(R.string.x360_select)) }
                    Box(Modifier.x360Tap { close() }) { GuideHint(m, if (swap) "A" else "B", stringResource(R.string.x360_back)) }
                }
            }
        }
    }
}

/** The green band over a page, as the console's dialogs have: the title in white, what it is about under it. */
@Composable
internal fun X360PageBand(m: X360Metrics, title: String, subtitle: String) {
    Column(
        Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(X360Colors.green, X360Colors.greenDeep)))
            .padding(horizontal = m.px(20f), vertical = m.px(14f)),
        verticalArrangement = Arrangement.spacedBy(m.px(2f)),
    ) {
        Text(
            title, style = x360Style(m.px(26f).coerceAtLeast(14.dp), FontWeight.SemiBold), color = Color.White,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Text(
            subtitle, style = x360Style(m.px(14f).coerceAtLeast(10.dp)), color = Color.White.copy(alpha = 0.92f),
            maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * A button of a page's grey bar: white with a grey edge, green with white words and a white frame while the pad is on it;
 * faded, and deaf to presses, while it is not [enabled].
 */
@Composable
internal fun X360PageButton(m: X360Metrics, label: String, focused: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.height(m.px(46f))
            .alpha(if (enabled) 1f else 0.5f)
            .background(if (focused) X360Colors.green else Color.White)
            .border(
                if (focused) m.px(3f).coerceAtLeast(2.dp) else 1.dp,
                if (focused) Color.White else Color(0x40000000),
            )
            .x360Tap { if (enabled) onClick() }
            .padding(horizontal = m.px(24f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, style = x360Style(m.px(18f).coerceAtLeast(11.dp), FontWeight.SemiBold),
            color = if (focused) Color.White else X360Colors.ink, maxLines = 1,
        )
    }
}

internal fun Modifier.x360Tap(onClick: () -> Unit): Modifier = pointerInput(onClick) { detectTapGestures { onClick() } }

/** A slim bar down the right edge: a grey track and a green thumb, where the page runs on past what is in sight. */
private fun Modifier.greenScrollbar(state: ScrollState, width: Dp): Modifier = drawWithContent {
    drawContent()
    if (state.maxValue > 0) {
        val w = width.toPx()
        val view = size.height
        val thumb = (view * view / (view + state.maxValue)).coerceAtLeast(w * 3f)
        val top = (view - thumb) * (state.value.toFloat() / state.maxValue)
        drawRect(Color(0x26000000), Offset(size.width - w, 0f), Size(w, view))
        drawRect(X360Colors.green, Offset(size.width - w, top), Size(w, thumb))
    }
}
