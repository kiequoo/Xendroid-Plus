package xendroid.compose.ui.design

import android.os.Build
import android.view.KeyEvent
import android.view.Window
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import xendroid.compose.ui.x360.LocalX360Sound
import xendroid.compose.ui.x360.X360Sound
import xendroid.compose.ui.x360.X360Colors
import xendroid.compose.ui.x360.x360Style
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xendroid.compose.R
import xendroid.compose.gamepad.MenuButtons

/** The height of a page's body (between its band and its foot bar), for lines that share it out; zero until it is measured. */
val LocalPageBody = androidx.compose.runtime.compositionLocalOf { 0.dp }

/**
 * The app's modal sheet: from the bottom in portrait, centred in landscape, on a dark scrim.
 * [title] and [subtitle] head it; [actions] (buttons, right-aligned) close it.
 */
@Composable
fun XdSheet(
    onDismiss: () -> Unit,
    title: String?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    wide: Boolean = false,
    dismissible: Boolean = true,
    closeButton: Boolean = true,
    /**
     * Up and down scroll the sheet before they move the focus: for a sheet that is mostly a page to read (its buttons
     * only close it or lead away), where the focus has no controls to step through on the way.
     */
    scrollKeys: Boolean = false,
    /** A picture at the head, before the title (the Xbox 360 Experience's profile menu has the player's). */
    lead: (@Composable () -> Unit)? = null,
    /** In the Xbox 360 Experience: the title on the charcoal band as well, with no picture (a page the profile menu leads to). */
    band: Boolean = false,
    /**
     * In the Xbox 360 Experience, a sheet with a [lead] or a [band] is a page over the whole screen (the head on its band at the
     * top, under the status bar; the content scrolling if it must; [actions] on a bar along the foot, always in view). [page]
     * makes one of a sheet that has neither.
     */
    page: Boolean = false,
    /** The space between the page's content blocks. */
    pageGap: Dp = 14.dp,
    actions: (@Composable RowScope.() -> Unit)? = null,
    swapConfirmInput: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    // The Xbox 360 Experience's pages go back with the console's back sound (B, the Back key, the X); silent elsewhere.
    val backSound = LocalX360Sound.current
    val isPage = XdSkin.x360 && (lead != null || band || page)
    val close: () -> Unit = { if (isPage) backSound(X360Sound.BACK); onDismiss() }
    Dialog(
        onDismissRequest = { if (dismissible) close() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
            dismissOnBackPress = dismissible, dismissOnClickOutside = dismissible,
        ),
    ) {
        // The Xbox 360 Experience: every sheet in the panels' light tokens, wherever it opens
        // from (the dark dashboard, a settings panel's white list or its grey side).
        XdMetroPanelColors { XdSheetBody(close, title, modifier, subtitle, wide, dismissible, closeButton, scrollKeys, lead, band, page, pageGap, actions, swapConfirmInput, content) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun XdSheetBody(
    onDismiss: () -> Unit,
    title: String?,
    modifier: Modifier,
    subtitle: String?,
    wide: Boolean,
    dismissible: Boolean,
    closeButton: Boolean,
    scrollKeys: Boolean,
    lead: (@Composable () -> Unit)?,
    band: Boolean,
    page: Boolean,
    pageGap: Dp,
    actions: (@Composable RowScope.() -> Unit)?,
    swapConfirmInput: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    // The head on a band (the picture, if it has one, then the title) in the Xbox 360 Experience; elsewhere a plain title.
    val banded = XdSkin.x360 && (lead != null || band || page)
    val paged = banded
    (LocalView.current.parent as? DialogWindowProvider)?.window?.setDimAmount(0f)
    XdDialogEdgeToEdge(swapConfirmInput = swapConfirmInput)
    val c = Xd.colors
    // Round 2: with a controller the sheet's first control has the focus as it opens, so A
    // works at once (nothing had it, and the first press only woke the focus up). A sheet
    // that gives the focus itself (the key capture) keeps it.
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val inside = androidx.compose.runtime.remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val stepPx = with(LocalDensity.current) { 96.dp.toPx() }
    // Also when it is lost later (the control that had it went away as the sheet's content changed): without it the
    // keys would not reach the sheet at all.
    var hasFocus by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    if (c.controller) androidx.compose.runtime.LaunchedEffect(hasFocus) {
        if (hasFocus) return@LaunchedEffect
        androidx.compose.runtime.withFrameNanos { }
        androidx.compose.runtime.withFrameNanos { }
        if (!inside.get()) {
            focus.moveFocus(androidx.compose.ui.focus.FocusDirection.Next)
            // Landing on a button below the text must not carry the page down with it: it starts at its top.
            if (scrollKeys) scroll.scrollTo(0)
        }
    }
    BoxWithConstraints(
        Modifier.fillMaxSize().background(c.scrim).tapOnly { if (dismissible) onDismiss() },
    ) {
        val landscape = maxWidth > maxHeight
        val maxW = if (wide) 660.dp else 560.dp
        val shape = if (landscape) xdRound(20.dp) else xdRoundCorners(topStart = 22.dp, topEnd = 22.dp)
        // The Xbox 360 Experience: a band across the whole screen, as the 2012 dashboard's
        // messages were, the sheet's content in the middle of it.
        val metro = XdSkin.x360
        val sheetColor = c.solid(c.sheet)
        // With a head picture (the profile's menu) the head sits on a charcoal band that runs across the whole screen, as the
        // dashboard's header is dark, with a rule of its green along the foot: the band's bottom, in px from the top of the
        // sheet (0 until the head is measured).
        val density = LocalDensity.current
        var headBand by androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
        // The focus and the keys, for the sheet's box as for a page.
        val navKeys = Modifier
                .onFocusChanged { inside.set(it.hasFocus); hasFocus = it.hasFocus }
                // Up and down move the focus from one control to the next; where there is none to move to (a page of
                // text above or below the buttons) they scroll the sheet instead, so what is out of sight can be
                // reached in both directions, not only the way the buttons lie.
                .onKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                    val up = when (e.key) {
                        Key.DirectionUp -> true
                        Key.DirectionDown -> false
                        else -> return@onKeyEvent false
                    }
                    val can = if (up) scroll.canScrollBackward else scroll.canScrollForward
                    val scrollStep = { scope.launch { scroll.animateScrollBy(if (up) -stepPx else stepPx) }; Unit }
                    if (scrollKeys && can) { scrollStep(); return@onKeyEvent true }
                    if (focus.moveFocus(if (up) FocusDirection.Up else FocusDirection.Down)) return@onKeyEvent true
                    if (can) scrollStep()
                    can
                }
        if (paged) {
            // A page of the Xbox 360 Experience: the whole screen, the head on its charcoal band at the top (the band runs under the
            // status bar), the body scrolling between it and the bar along the foot that holds the buttons.
            val side = maxOf(20.dp, (maxWidth - 760.dp) / 2 + 20.dp)
            var bodyHeight by androidx.compose.runtime.remember { mutableStateOf(0.dp) }
            Column(modifier.fillMaxSize().background(sheetColor).tapOnly {}.then(navKeys).imePadding()) {
                Row(
                    Modifier.fillMaxWidth().background(Color(0xFF2E3231)).statusBarsPadding()
                        .padding(horizontal = side, vertical = 12.dp).heightIn(min = 60.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    lead?.invoke()
                    Column(Modifier.weight(1f)) {
                        Text(title.orEmpty(), style = x360Style(27.dp, androidx.compose.ui.text.font.FontWeight.Light), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (subtitle != null) Text(subtitle, style = x360Style(14.dp), color = Color.White.copy(alpha = 0.72f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (closeButton && dismissible && !c.controller) {
                        XdIconButton(XdIcons.x, null, onDismiss, Modifier.focusProperties { canFocus = false }, tint = Color.White)
                    }
                }
                Box(Modifier.fillMaxWidth().height(3.dp).background(X360Colors.green))
                Column(
                    Modifier.weight(1f).fillMaxWidth().onSizeChanged { bodyHeight = with(density) { it.height.toDp() } }
                        .verticalScroll(scroll).padding(horizontal = side, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(pageGap),
                ) { androidx.compose.runtime.CompositionLocalProvider(LocalPageBody provides bodyHeight) { content() } }
                if (actions != null) Row(
                    Modifier.fillMaxWidth().background(Color(0xFFD5D9D8)).navigationBarsPadding().padding(horizontal = side, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically,
                    content = actions,
                )
            }
            return@BoxWithConstraints
        }
        Column(
            modifier
                .align(if (landscape || metro) Alignment.Center else Alignment.BottomCenter)
                .then(
                    when {
                        metro -> Modifier
                        landscape -> Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 24.dp, vertical = 12.dp)
                        else -> Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    }
                )
                .widthIn(max = maxW)
                .fillMaxWidth()
                .heightIn(max = maxHeight * if (landscape || metro) 0.92f else 0.9f)
                .then(if (metro) Modifier.drawBehind {
                    // The band runs past the sheet to both edges of the screen.
                    val reach = 4000f
                    drawRect(sheetColor, topLeft = Offset(-reach, 0f), size = Size(size.width + 2 * reach, size.height))
                    if (headBand > 0f) {
                        // The band goes up with the page if it is scrolled, with the green rule along its foot.
                        val top = -scroll.value.toFloat()
                        drawRect(Color(0xFF2E3231), topLeft = Offset(-reach, top), size = Size(size.width + 2 * reach, headBand))
                        drawRect(X360Colors.green, topLeft = Offset(-reach, top + headBand - 3.dp.toPx()), size = Size(size.width + 2 * reach, 3.dp.toPx()))
                    }
                } else Modifier)
                .clip(shape)
                // (In the Xbox 360 Experience the band above has painted it already, and the green band on it.)
                .then(if (metro) Modifier else Modifier.background(c.solid(c.sheet)))
                .then(if (metro) Modifier else Modifier.border(1.dp, c.panelBorder, shape))
                .tapOnly {}
                .then(navKeys)
                // By touch nothing takes the focus as the sheet opens (the screen is in touch
                // mode, where Android gives no first focus), so no text field raises the
                // keyboard; a controller, out of touch mode, can always move in.
                .then(if (landscape || metro) Modifier else Modifier.navigationBarsPadding())
                .imePadding()
                .verticalScrollFade(scroll)
                .verticalScroll(scroll)
                .padding(start = 20.dp, end = 20.dp, top = if (banded) 12.dp else if (!landscape && dismissible && !metro) 10.dp else 16.dp, bottom = if (banded) 12.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (!landscape && dismissible && !metro) {
                Box(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(36.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(50))
                        .background(c.line2)
                )
            }
            if (title != null) {
                Row(
                    (if (!banded) Modifier else Modifier.heightIn(min = 60.dp).onSizeChanged { headBand = with(density) { 26.dp.toPx() } + it.height }),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (banded) 18.dp else 10.dp),
                ) {
                    lead?.invoke()
                    if (!banded) Text(title, style = XdText.sheetTitle, color = c.fg, modifier = Modifier.weight(1f))
                    else Column(Modifier.weight(1f)) {
                        Text(title, style = x360Style(27.dp, androidx.compose.ui.text.font.FontWeight.Light), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (subtitle != null) Text(subtitle, style = x360Style(14.dp), color = Color.White.copy(alpha = 0.72f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    // With a controller, B closes: the X would only be the first stop of the focus
                    // (nearest the top, it took a controller's first press in the touch layout too).
                    if (closeButton && dismissible && !c.controller) {
                        XdIconButton(XdIcons.x, stringResource(R.string.xd_close), onDismiss, Modifier.focusProperties { canFocus = false }, tint = if (banded) Color.White else null)
                    }
                }
                if (!banded && subtitle != null) Text(subtitle, style = XdText.note, color = c.fg3, modifier = Modifier.padding(top = 0.dp))
            }
            content()
            if (actions != null) {
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) { actions() }
            }
        }
    }
}

/**
 * Lets the window of a full-size dialog cover the system bars, as the app's own window does (edge
 * to edge); the content then keeps clear of them with the insets. Needed on Android 15+: there the
 * screen size a full-width dialog is measured against (Configuration.screenHeightDp, Compose 1.7)
 * counts the system bars, while a dialog window still fits inside them by default, so the window
 * starts under the status bar and its bottom (a sheet's or the assistant's buttons) falls off the
 * screen. Call it first thing inside the Dialog's content.
 */
@Composable
fun XdDialogEdgeToEdge(swapConfirmInput: Boolean = true) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    SideEffect {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            val attrs = window.attributes
            val cutout = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            if (attrs.fitInsetsTypes != 0 || attrs.layoutInDisplayCutoutMode != cutout) {
                attrs.fitInsetsTypes = 0
                attrs.layoutInDisplayCutoutMode = cutout
                window.attributes = attrs
            }
        }
    }
    val swap = LocalSwapConfirm.current
    DisposableEffect(window, swap, swapConfirmInput) {
        if (!swap || !swapConfirmInput) return@DisposableEffect onDispose {}
        val original = window.callback ?: return@DisposableEffect onDispose {}
        val wrapped = object : Window.Callback by original {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                val code = MenuButtons.dialogSwapKey(event.keyCode, swapConfirm = true)
                    ?: return original.dispatchKeyEvent(event)
                val translated = KeyEvent(
                    event.downTime, event.eventTime, event.action, code, event.repeatCount,
                    event.metaState, event.deviceId, event.scanCode, event.flags, event.source,
                )
                return original.dispatchKeyEvent(translated)
            }
        }
        window.callback = wrapped
        onDispose {
            if (window.callback === wrapped) window.callback = original
        }
    }
}

/**
 * A tap target and nothing more (a scrim, which closes what is over it, and a panel's body, which
 * keeps taps from the scrim): never a stop of the focus. As clickables they were one, invisible,
 * around the controls: a controller's first press landed there, A on the scrim closed the sheet,
 * and B only moved the focus out to them before it closed anything.
 */
internal fun Modifier.tapOnly(onClick: () -> Unit): Modifier =
    this.focusProperties { canFocus = false }.clickable(interactionSource = null, indication = null, onClick = onClick)

/** A choice inside a sheet: title, explanation, control at the end (or stacked below on narrow screens). */
@Composable
fun XdSheetOption(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    stack: Boolean = false,
    control: (@Composable () -> Unit)? = null,
) {
    val c = Xd.colors
    val shape = xdRound(12.dp)
    if (!XdSkin.x360 && stack && control != null) {
        // Narrow screens (the caller says so): the control goes under the words.
        Column(
            modifier.fillMaxWidth().clip(shape).background(c.s1).border(1.dp, c.line, shape)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = XdText.label, color = c.fg)
                if (subtitle != null) Text(subtitle, style = XdText.small, color = c.fg3)
            }
            control()
        }
    } else Box(
        modifier.fillMaxWidth()
            .then(if (XdSkin.x360) Modifier.shadow(2.dp, androidx.compose.ui.graphics.RectangleShape) else Modifier)
            .clip(shape).background(c.s1)
            .then(if (XdSkin.x360) Modifier else Modifier.border(1.dp, c.line, shape))
            .padding(horizontal = 12.dp, vertical = if (XdSkin.x360) 6.dp else 10.dp),
    ) {
        SheetOptionLayout(
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = XdText.label, color = c.fg)
                    if (subtitle != null) Text(subtitle, style = XdText.small, color = c.fg3)
                }
            },
            control = control,
        )
    }
}

/** The least width the words of an option keep beside its control; below it the control goes under them. */
private val OptionTextMin = 140.dp

/**
 * An option's words with its control at the end; a control too wide to leave the words room (three
 * buttons, a long set of choices) goes under them, at the end, rather than squeezing the title into a
 * column of single letters.
 */
@Composable
private fun SheetOptionLayout(text: @Composable () -> Unit, control: (@Composable () -> Unit)?) {
    androidx.compose.ui.layout.Layout(content = {
        Box { text() }
        if (control != null) Box { control() }
    }) { measurables, constraints ->
        val gap = 14.dp.roundToPx()
        val stackGap = 8.dp.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val controlBox = measurables.getOrNull(1)?.measure(loose)
        val bounded = constraints.hasBoundedWidth
        val beside = controlBox == null || !bounded || constraints.maxWidth - controlBox.width - gap >= OptionTextMin.roundToPx()
        if (beside) {
            val room = if (bounded) (constraints.maxWidth - (controlBox?.width ?: 0) - (if (controlBox != null) gap else 0)).coerceAtLeast(0) else Constraints.Infinity
            val words = measurables[0].measure(loose.copy(maxWidth = room))
            val height = maxOf(words.height, controlBox?.height ?: 0)
            val width = if (bounded) constraints.maxWidth else words.width + (controlBox?.let { it.width + gap } ?: 0)
            layout(width, height) {
                words.placeRelative(0, (height - words.height) / 2)
                controlBox?.placeRelative(width - controlBox.width, (height - controlBox.height) / 2)
            }
        } else {
            val words = measurables[0].measure(loose)
            val box = controlBox!!
            val width = constraints.maxWidth
            layout(width, words.height + stackGap + box.height) {
                words.placeRelative(0, 0)
                box.placeRelative(width - box.width, words.height + stackGap)
            }
        }
    }
}

/**
 * A menu line inside a sheet: icon, text and an optional explanation under it. In the Xbox 360 Experience it is a line of
 * the dashboard's lists: ink on the light panel with a hairline under it, white on the green where the focus is.
 */
@Composable
fun XdMenuItem(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    subtitle: String? = null,
    enabled: Boolean = true,
    tint: Color? = null,
    /** In the Xbox 360 Experience: the explanation on the same line, at the right (as the Guide's lines have theirs), not under the text. */
    detailInline: Boolean = false,
    /** A picture in place of the icon (a game's cover). */
    lead: (@Composable () -> Unit)? = null,
    /** In the Xbox 360 Experience: the line's least height, where a page shares its height out between its lines. */
    minHeight: Dp? = null,
) {
    val c = Xd.colors
    if (XdSkin.x360) {
        var focused by androidx.compose.runtime.remember { mutableStateOf(false) }
        val lit = focused && enabled
        Row(
            modifier.fillMaxWidth().heightIn(min = minHeight ?: if (subtitle != null && !detailInline) 68.dp else if (detailInline) 46.dp else 56.dp)
                .onFocusChanged { focused = it.isFocused || it.hasFocus }.focusMoveSound()
                .background(if (lit) X360Colors.green else Color.Transparent)
                .then(if (lit) Modifier else Modifier.drawBehind {
                    drawLine(Color(0x24000000), Offset(0f, size.height - 1f), Offset(size.width, size.height - 1f), 1f)
                })
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = 18.dp, vertical = if (detailInline) 6.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            if (lead != null) lead() else if (icon != null) Icon(icon, null, Modifier.size(26.dp), tint = if (lit) Color.White else tint ?: if (enabled) Color(0xFF4A4F4D) else c.fg3)
            val labelColor = if (lit) Color.White else tint ?: if (enabled) c.fg else c.fg3
            val labelStyle = x360Style(if (detailInline) 20.dp else 21.dp, if (lit) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal)
            val detailColor = if (lit) Color.White.copy(alpha = 0.9f) else c.fg3
            if (detailInline) Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(text, style = labelStyle, color = labelColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) Text(
                    subtitle, style = x360Style(14.dp), color = detailColor, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1f),
                )
            } else Column(Modifier.weight(1f)) {
                Text(text, style = labelStyle, color = labelColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) Text(subtitle, style = x360Style(14.dp), color = detailColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        return
    }
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val shape = xdRound(12.dp)
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = XdSize.touchMin)
            .focusRing(shape)
            .clip(shape)
            .background(if (pressed) c.s2 else Color.Transparent)
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (lead != null) lead() else if (icon != null) Icon(icon, null, Modifier.size(19.dp), tint = tint ?: if (enabled) c.fg2 else c.fg3)
        Column(Modifier.weight(1f)) {
            Text(text, style = XdText.label, color = tint ?: if (enabled) c.fg else c.fg3, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(
                subtitle,
                style = XdText.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
                color = c.fg3,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A short message at the bottom of the screen, optionally with "Desfazer". */
@Stable
class XdToastState {
    data class Toast(val message: String, val action: String?, val onAction: (() -> Unit)?, val id: Long)

    var current by mutableStateOf<Toast?>(null)
        private set
    private var next = 0L

    fun show(message: String, action: String? = null, onAction: (() -> Unit)? = null) {
        current = Toast(message, action, onAction, ++next)
    }

    fun dismiss() { current = null }
}

val LocalXdToast = staticCompositionLocalOf { XdToastState() }

/** Draws [state]'s toast at the bottom centre of the box it is placed in. */
@Composable
fun XdToastHost(state: XdToastState, modifier: Modifier = Modifier) {
    val toast = state.current
    LaunchedEffect(toast?.id) {
        if (toast != null) {
            delay(if (toast.action != null) 5200 else 2800)
            if (state.current?.id == toast.id) state.dismiss()
        }
    }
    val c = Xd.colors
    val reduced = rememberReducedMotion()
    val enter = if (reduced) fadeIn(tween(XdMotion.FAST_MS)) else fadeIn(tween(XdMotion.FAST_MS)) + slideInVertically(tween(XdMotion.NORMAL_MS)) { it / 3 }
    val exit = if (reduced) fadeOut(tween(XdMotion.FAST_MS)) else fadeOut(tween(XdMotion.EXIT_MS)) + slideOutVertically(tween(XdMotion.EXIT_MS)) { it / 3 }
    Box(
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .padding(bottom = if (c.controller) 52.dp else 16.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(toast != null, enter = enter, exit = exit) {
            val t = toast ?: return@AnimatedVisibility
            Row(
                Modifier
                    .padding(horizontal = 16.dp)
                    .clip(xdRound(12.dp))
                    .background(c.toastBg)
                    .border(1.dp, c.panelBorder, xdRound(12.dp))
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(t.message, style = XdText.bodySm, color = c.toastFg, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false))
                if (t.action != null) Text(
                    t.action, style = XdText.labelSm.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = c.acc,
                    modifier = Modifier.clip(xdRound(6.dp)).clickable(role = Role.Button) { t.onAction?.invoke(); state.dismiss() }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }
    }
}
