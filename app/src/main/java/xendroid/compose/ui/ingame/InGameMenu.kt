@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package xendroid.compose.ui.ingame

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlin.math.roundToInt
import xendroid.compose.R
import xendroid.compose.core.SessionLogs
import xendroid.compose.ui.design.ButtonGlyph
import xendroid.compose.ui.design.CHints
import xendroid.compose.ui.design.LocalSwapConfirm
import xendroid.compose.ui.design.MetroGreyPane
import xendroid.compose.ui.design.Xd
import xendroid.compose.ui.design.XdButton
import xendroid.compose.ui.design.XdButtonKind
import xendroid.compose.ui.design.XdHint
import xendroid.compose.ui.design.XdIconButton
import xendroid.compose.ui.design.XdIcons
import xendroid.compose.ui.design.XdMetroPanelColors
import xendroid.compose.ui.design.XdSkin
import xendroid.compose.ui.design.XdLayout
import xendroid.compose.ui.design.XdMotion
import xendroid.compose.ui.design.XdRadius
import xendroid.compose.ui.design.XdStepper
import xendroid.compose.ui.design.XdSwitch
import xendroid.compose.ui.design.XdText
import xendroid.compose.ui.design.horizontalScrollFade
import xendroid.compose.ui.design.part
import xendroid.compose.ui.design.rememberReducedMotion
import xendroid.compose.ui.design.verticalScrollFade
import xendroid.compose.ui.panel.GuestPanelOption
import xendroid.compose.ui.x360.GuideRing
import xendroid.compose.ui.design.xdHeading
import xendroid.compose.ui.design.xdRound
import xendroid.compose.ui.design.xdRoundCorners

/**
 * Round 2: the way into the menu without a button over the game. A strip along the left edge that a
 * drag inward opens; Back (the edge gesture or the button) and the controller's Guide open it too.
 */
@Composable
fun InGameMenuEdge(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val description = stringResource(R.string.menu_open)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(
        modifier.width(24.dp).fillMaxHeight()
            .semantics { contentDescription = description; role = Role.Button }
            .pointerInput(onOpen, rtl) {
                var dragged = 0f
                val threshold = 44.dp.toPx()
                detectHorizontalDragGestures(
                    onDragStart = { dragged = 0f },
                    onHorizontalDrag = { change, amount ->
                        dragged += if (rtl) -amount else amount
                        if (dragged > threshold) {
                            onOpen()
                            dragged = Float.NEGATIVE_INFINITY
                        }
                        change.consume()
                    },
                    onDragEnd = { dragged = 0f },
                    onDragCancel = { dragged = 0f },
                )
            },
    )
}

/** One figure of the menu's status line: "30 FPS", "p99 34 ms", "41 °C"… ([value] in bold). */
data class MenuStat(val value: String, val unit: String? = null, val label: String? = null)

/**
 * What a row of the menu shows. The host builds one per row from its own state (screen tests build
 * them by hand); the row's kind ([InGameAction.kind]) says which fields it reads.
 */
data class MenuValue(
    /** CYCLE and INFO: the value; TOGGLE and BUTTON: a line under the title; SLIDER: the value as read. */
    val text: String? = null,
    /** CHOICE and MULTI: the choices. */
    val options: List<String> = emptyList(),
    /** CHOICE: the chosen one; -1 when none of them is (a value set elsewhere). */
    val selected: Int = -1,
    /** MULTI: the chips that are on. */
    val checked: Set<Int> = emptySet(),
    /** TOGGLE. */
    val on: Boolean = false,
    /** SLIDER: where it sits (0..1), and the stops between the ends (0 = any value). */
    val fraction: Float = 0f,
    val steps: Int = 0,
    val enabled: Boolean = true,
    /** The value is this game's own (its config or its own preference), not the global one. */
    val own: Boolean = false,
    /** A line under the row: why it is off, what it needs, when it applies. */
    val note: String? = null,
)

/** The menu's head, the value of every row, and the session's changes. */
data class InGameMenuModel(
    val values: Map<InGameAction, MenuValue> = emptyMap(),
    val gameName: String? = null,
    val art: Any? = null,
    /** The player's picture (the Guide layout shows it in the middle of its head); null when there is none. */
    val player: Any? = null,
    val paused: Boolean = false,
    val status: List<MenuStat> = emptyList(),
    /** Lines under a category's rows (frame generation notes, phone controllers, the build). */
    val notes: Map<InGamePage, List<String>> = emptyMap(),
    val logSessions: List<SessionLogs.Session> = emptyList(),
    /** Round 2: settings this session changed and kept for the game (the "Kept for…" line). */
    val savedChanges: Int = 0,
    /** Round 2: the HUD as it is set now, drawn at the top of the HUD category (the HUD itself hides under the menu). */
    val hudPreview: HudPreview? = null,
    /** Live system time formatted in the user's locale, shown in the menu header (#146). */
    val clock: String? = null,
)

/** The HUD's settings for the menu's preview: what it shows, how, and its size. */
data class HudPreview(
    val detail: xendroid.compose.core.HudDetail,
    val metrics: Set<xendroid.compose.core.HudMetric>,
    val look: xendroid.compose.core.HudLook,
    val style: xendroid.compose.core.HudStyle,
    val scale: Float,
)

/**
 * How far the in-game menu has slid in: 0 with its panel off the edge of the screen, 1 in place.
 * Opening carries the panel in from the left (up from the bottom in portrait) while the dimming
 * fades in; closing does the same backwards, so the menu does not just pop in and out.
 */
@Stable
class InGameMenuSlide internal constructor() {
    val progress = Animatable(0f)
    /** True from the first frame of opening until the slide out has finished: only the ends change it, so the host does not redraw on every frame. */
    private val onScreen = derivedStateOf { progress.value > 0f }
    private var lastOpen: InGameMenuState? = null

    /** Whether the menu is on screen: open, or still sliding away. */
    fun shown(open: Boolean): Boolean = open || onScreen.value

    /** The state to draw: the live one while open, the last open one while the menu slides away (closing resets it). */
    fun held(current: InGameMenuState): InGameMenuState {
        if (current.open) lastOpen = current
        return lastOpen ?: current
    }
}

private val MenuSlideIn = CubicBezierEasing(0.1f, 0.9f, 0.2f, 1f)
private val MenuSlideOut = CubicBezierEasing(0.4f, 0f, 1f, 1f)

/** The slide for a menu that is [open]; it runs as [open] changes. */
@Composable
fun rememberInGameMenuSlide(open: Boolean): InGameMenuSlide {
    val slide = remember { InGameMenuSlide() }
    // With reduced motion the menu comes and goes at once.
    val reduced = rememberReducedMotion()
    LaunchedEffect(open) {
        if (reduced) slide.progress.snapTo(if (open) 1f else 0f)
        else if (open) slide.progress.animateTo(1f, tween(durationMillis = 300, easing = MenuSlideIn))
        else slide.progress.animateTo(0f, tween(durationMillis = 210, easing = MenuSlideOut))
    }
    return slide
}

/**
 * Round 2, the in-game menu: a rail of categories (tabs along the top in portrait) and, beside it,
 * the category's options in groups. Each row shows its value and changes it in place: pills for a
 * few choices, a switch, ‹ value › for longer lists, a slider for amounts. A controller moves with
 * ↑↓, changes the row with ←→, acts with A, switches category with LB/RB and closes with B; the host
 * drives that selection ([InGameMenuState]), so the rows only draw it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun InGameMenu(
    state: InGameMenuState,
    model: InGameMenuModel,
    onPage: (InGamePage) -> Unit,
    onSelect: (Int) -> Unit,
    /** A, or a tap on the row: flips a switch, takes a cycle's next value, runs a button. */
    onAction: (InGameAction) -> Unit,
    /** ←→, or a tap on ‹ ›: the previous or the next value of a cycle. */
    onAdjust: (InGameAction, Int) -> Unit,
    /** A tap on a pill or a chip: that choice (a chip flips). */
    onChoose: (InGameAction, Int) -> Unit,
    /** A slider dragged to a place (0..1). */
    onSet: (InGameAction, Float) -> Unit,
    onLogChoice: (Int) -> Unit,
    onQuitChoice: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    /** A slider let go: what it changed is kept (the volume, for the game). */
    onSetDone: (InGameAction) -> Unit = {},
    /** The Xbox 360 Experience's toggle between the side bar and the Guide's layout (the choice is in [InGameMenuState.guide]). */
    onGuide: (Boolean) -> Unit = {},
    /** How far the menu has slid in (see [InGameMenuSlide]); read where it is drawn, so a frame of the slide does not redraw the rows. */
    slide: () -> Float = { 1f },
    /** Tap on the backdrop scrim or swipe on the drawer chrome: steps back or closes the menu. */
    onDismiss: () -> Unit = { onAction(InGameAction.RESUME) },
    /** Draws the accent focus frame on the selected row (controller mode or active hardware nav). */
    highlightSelection: Boolean = Xd.controller,
) {
    val c = Xd.colors
    val controller = Xd.controller
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val density = LocalDensity.current
    var dragDismissPx by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(state.open) { if (state.open) dragDismissPx = 0f }
    val scrimInteraction = remember { MutableInteractionSource() }
    val panelInteraction = remember { MutableInteractionSource() }
    BoxWithConstraints(
        modifier.fillMaxSize()
            .drawBehind { drawRect((if (XdSkin.x360) Color.Black.copy(alpha = 0.5f) else c.scrim).let { it.copy(alpha = it.alpha * slide().coerceIn(0f, 1f)) }) }
            .then(
                if (XdSkin.x360) Modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
                // A tap on the scrim steps back or closes (not in the Xbox 360 Experience, whose panels take the whole screen).
                else Modifier.focusProperties { canFocus = false }.clickable(interactionSource = scrimInteraction, indication = null, onClick = onDismiss)
            ),
    ) {
        val portrait = maxHeight > maxWidth
        val short = maxHeight < 400.dp
        // Show the telemetry strip on standard landscape phones (~390-430 dp tall), hiding only on very short split-screen heights.
        val showStatus = maxHeight >= 350.dp
        // The Xbox 360 Experience's band shows the figures only where there is the room for them.
        val roomy = maxHeight >= 460.dp
        // Hardware navigation changes the selected row, not Compose focus: the row is scrolled
        // into view instead of leaving the highlight off-screen.
        val scrollState = remember(state.page, state.confirmingQuit, state.logPicker) { ScrollState(0) }
        val selectedRow = remember(state.page, state.confirmingQuit, state.logPicker) { BringIntoViewRequester() }
        LaunchedEffect(state.page, state.selected, state.confirmingQuit, state.logPicker) {
            // After this frame's layout: when the menu opens, the selected row is not placed yet.
            withFrameNanos { }
            selectedRow.bringIntoView()
        }
        val shape = if (portrait) xdRoundCorners(topStart = 22.dp, topEnd = 22.dp) else xdRoundCorners(topEnd = 22.dp, bottomEnd = 22.dp)
        // The Xbox 360 Experience's panel is slimmer, to leave more of the game in view.
        val drawerWidth = XdLayout.inGameDrawerWidthDp(maxWidth.value, controller).dp
        val dismissThresholdPx = with(density) { 68.dp.toPx() }
        val placed = if (portrait) Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(if (XdSkin.x360) 0.8f else 0.86f)
        else Modifier.align(Alignment.CenterStart)
            .width(if (XdSkin.x360) minOf(maxWidth * 0.62f, if (controller) 540.dp else 520.dp)
                else drawerWidth)
            .fillMaxHeight()
        // The panel slides in from its edge (a little past it, so its shadow leaves the screen too).
        val panel = placed.graphicsLayer {
            val gone = 1f - slide().coerceIn(0f, 1f)
            if (portrait) translationY = (size.height + 48.dp.toPx()) * gone + dragDismissPx.coerceAtLeast(0f)
            else if (rtl) translationX = (size.width + 48.dp.toPx()) * gone + dragDismissPx.coerceAtLeast(0f)
            else translationX = -(size.width + 48.dp.toPx()) * gone + dragDismissPx.coerceAtMost(0f)
        }
        // The Xbox 360 Experience: the menu as the console's panels, light with a white left side
        // and (landscape) a grey right side for the rows; the standard look is unchanged.
        XdMetroPanelColors {
        if (XdSkin.x360 && state.guide) InGameGuide(state, model, maxWidth, maxHeight, controller, scrollState, selectedRow, slide,
            onPage, onSelect, onAction, onAdjust, onChoose, onSet, onSetDone, onLogChoice, onQuitChoice, onGuide)
        else if (XdSkin.x360) MetroMenuPanel(panel, portrait, short, roomy, controller, highlightSelection, state, model, scrollState, selectedRow,
            onPage, onSelect, onAction, onAdjust, onChoose, onSet, onSetDone, onLogChoice, onQuitChoice, onGuide) else {
        val c = Xd.colors
        val dialog = state.confirmingQuit || state.logPicker
        val chromeSwipe = if (portrait) {
            Modifier.pointerInput(onDismiss, dialog) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        val closed = dragDismissPx > dismissThresholdPx
                        if (!closed || dialog) dragDismissPx = 0f
                        if (closed) onDismiss()
                    },
                    onDragCancel = { dragDismissPx = 0f },
                ) { _, dragAmount ->
                    dragDismissPx = (dragDismissPx + dragAmount).coerceAtLeast(0f)
                }
            }
        } else {
            Modifier.pointerInput(onDismiss, rtl, dialog) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        val closed = if (rtl) dragDismissPx > dismissThresholdPx else dragDismissPx < -dismissThresholdPx
                        if (!closed || dialog) dragDismissPx = 0f
                        if (closed) onDismiss()
                    },
                    onDragCancel = { dragDismissPx = 0f },
                ) { _, dragAmount ->
                    dragDismissPx = if (rtl) (dragDismissPx + dragAmount).coerceAtLeast(0f) else (dragDismissPx + dragAmount).coerceAtMost(0f)
                }
            }
        }
        Column(
            panel
                .clip(shape)
                .background(c.solid(c.sheet))
                .border(1.dp, c.panelBorder, shape)
                .focusProperties { canFocus = false }
                .clickable(interactionSource = panelInteraction, indication = null, onClick = {})
                .windowInsetsPadding(WindowInsets.safeDrawing.part(top = !portrait, bottom = true, start = true, end = portrait))
                .padding(horizontal = if (short) 12.dp else 16.dp, vertical = if (short) 10.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(if (short) 8.dp else 10.dp),
        ) {
            if (portrait) {
                val handleDesc = stringResource(R.string.xd_menu_drag_handle)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .then(chromeSwipe)
                        .semantics { contentDescription = handleDesc }
                        .padding(bottom = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.width(38.dp).height(4.dp).clip(RoundedCornerShape(50)).background(c.line2))
                }
            }
            // Landscape keeps the height for the rows: leaving and the kept changes sit in the head, no footer.
            Head(
                model = model,
                controller = controller,
                compactActions = !portrait && !dialog,
                onClose = onDismiss,
                onQuit = { onAction(InGameAction.QUIT) },
                onChanges = { onPage(InGamePage.SESSION) },
                modifier = chromeSwipe,
            )
            if (model.status.isNotEmpty() && !dialog && showStatus) StatusLine(model.status)
            val body = Modifier.weight(1f).fillMaxWidth()
            when {
                dialog -> Column(body.verticalScrollFade(scrollState).verticalScroll(scrollState), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    if (state.confirmingQuit) QuitConfirm(state, selectedRow, highlightSelection, onQuitChoice)
                    else LogPicker(state, model, selectedRow, highlightSelection, onLogChoice)
                }
                portrait -> Column(body, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PageTabs(state, controller, onPage)
                    Rows(state, model, scrollState, selectedRow, highlightSelection, Modifier.weight(1f).fillMaxWidth(), onSelect, onAction, onAdjust, onChoose, onSet, onSetDone)
                }
                else -> Row(body, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PageRail(state, controller, short, onPage, modifier = chromeSwipe)
                    VerticalDivider(thickness = 1.dp, color = c.line)
                    Rows(state, model, scrollState, selectedRow, highlightSelection, Modifier.weight(1f).fillMaxHeight(), onSelect, onAction, onAdjust, onChoose, onSet, onSetDone)
                }
            }
            if (!dialog && portrait && model.savedChanges > 0) SavedLine(model, short) { onPage(InGamePage.SESSION) }
            if (controller) {
                val swap = LocalSwapConfirm.current
                CHints(listOf(XdHint(if (swap) "B" else "A", stringResource(R.string.xd_hint_select)),
                    XdHint("◀/▶", stringResource(R.string.menu_hint_adjust)),
                    XdHint("LB/RB", stringResource(R.string.menu_hint_categories)),
                    XdHint(if (swap) "A" else "B", stringResource(R.string.xd_close)) { onDismiss() }),
                    Modifier.clip(xdRound(12.dp)), scrim = false)
            } else if (!dialog && portrait) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    XdButton(stringResource(R.string.menu_continue), { onAction(InGameAction.RESUME) }, kind = XdButtonKind.PRIMARY,
                        icon = XdIcons.play, modifier = Modifier.weight(1f))
                    XdButton(stringResource(R.string.menu_exit_game), { onAction(InGameAction.QUIT) }, kind = XdButtonKind.GHOST, icon = XdIcons.exit)
                }
            }
        }
        }
        }
    }
}

// The Xbox 360 Experience's in-game menu, after the console's Metro guide: a charcoal band with the
// game, a green rule under it, a white list of categories down the left and a grey pane of rows
// on the right (lighter grey boxes, a white frame on the one the controller is on).
internal val MenuLight = Color(0xFFF8F9F8)
internal val MenuBand = Color(0xFF2B2F2E)
private val MenuStrip = Color(0xFF222524)
private val MenuBandSoft = Color(0xFFB4BBB8)
internal val MenuGreen = Color(0xFF7ACB4E)
internal val MenuRule = Color(0xFFD9DCDB)
/** The rows' pane: a darker grey than the other Metro pages' (the rows' boxes stand out more on it). */
internal val MenuPane = Color(0xFF4A4F4E)

@Composable
private fun MetroMenuPanel(
    panel: Modifier,
    portrait: Boolean,
    short: Boolean,
    roomy: Boolean,
    controller: Boolean,
    highlightSelection: Boolean,
    state: InGameMenuState,
    model: InGameMenuModel,
    scrollState: ScrollState,
    selectedRow: BringIntoViewRequester,
    onPage: (InGamePage) -> Unit,
    onSelect: (Int) -> Unit,
    onAction: (InGameAction) -> Unit,
    onAdjust: (InGameAction, Int) -> Unit,
    onChoose: (InGameAction, Int) -> Unit,
    onSet: (InGameAction, Float) -> Unit,
    onSetDone: (InGameAction) -> Unit,
    onLogChoice: (Int) -> Unit,
    onQuitChoice: (Boolean) -> Unit,
    onGuide: (Boolean) -> Unit,
) {
    val c = Xd.colors
    val dialog = state.confirmingQuit || state.logPicker
    Column(
        panel.shadow(22.dp, RectangleShape, clip = false, ambientColor = Color.Black, spotColor = Color.Black).background(MenuLight),
    ) {
        // The band: the game, how it is, and the figures.
        XdMetroPanelColors(grey = true) {
            Column(Modifier.fillMaxWidth().background(MenuBand).windowInsetsPadding(WindowInsets.safeDrawing.part(top = !portrait, start = true))) {
                MetroHead(model, controller, compactActions = !portrait && !dialog, short = short, onClose = { onAction(InGameAction.RESUME) },
                    onQuit = { onAction(InGameAction.QUIT) }, onChanges = { onPage(InGamePage.SESSION) })
                if (model.status.isNotEmpty() && !dialog && roomy) MetroStatus(model.status)
            }
        }
        Box(Modifier.fillMaxWidth().height(2.dp).background(c.acc))
        Column(
            Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.part(bottom = true, start = true)),
        ) {
            val body = Modifier.weight(1f).fillMaxWidth()
            when {
                dialog -> XdMetroPanelColors(grey = true) {
                    Column(body.background(MenuPane).verticalScroll(scrollState).padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        if (state.confirmingQuit) QuitConfirm(state, selectedRow, highlightSelection, onQuitChoice)
                        else LogPicker(state, model, selectedRow, highlightSelection, onLogChoice)
                    }
                }
                portrait -> Column(body) {
                    MetroTabs(state, onPage) { onGuide(true) }
                    MetroPane(state, model, scrollState, selectedRow, highlightSelection, true, Modifier.weight(1f).fillMaxWidth(),
                        onSelect, onAction, onAdjust, onChoose, onSet, onSetDone)
                }
                else -> Row(body) {
                    MetroRail(state, short, onPage) { onGuide(true) }
                    MetroPane(state, model, scrollState, selectedRow, highlightSelection, short, Modifier.weight(1f).fillMaxHeight(),
                        onSelect, onAction, onAdjust, onChoose, onSet, onSetDone)
                }
            }
            if (!dialog && portrait && model.savedChanges > 0) {
                Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) { SavedLine(model, short) { onPage(InGamePage.SESSION) } }
            }
            if (controller) {
                val swap = LocalSwapConfirm.current
                Box(Modifier.fillMaxWidth().height(1.dp).background(MenuRule))
                CHints(listOfNotNull(XdHint(if (swap) "B" else "A", stringResource(R.string.xd_hint_select)),
                    XdHint("◀/▶", stringResource(R.string.menu_hint_adjust)),
                    XdHint("LB/RB", stringResource(R.string.menu_hint_categories)),
                    if (dialog) null else XdHint("Y", stringResource(R.string.menu_guide_toggle)) { onGuide(true) },
                    XdHint(if (swap) "A" else "B", stringResource(R.string.xd_close)) { onAction(InGameAction.RESUME) }),
                    Modifier.padding(horizontal = 14.dp), scrim = false, height = 30.dp)
            } else if (!dialog && portrait) {
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    XdButton(stringResource(R.string.menu_continue), { onAction(InGameAction.RESUME) }, kind = XdButtonKind.PRIMARY,
                        icon = XdIcons.play, modifier = Modifier.weight(1f))
                    XdButton(stringResource(R.string.menu_exit_game), { onAction(InGameAction.QUIT) }, kind = XdButtonKind.GHOST, icon = XdIcons.exit)
                }
            }
        }
    }
}

/** The band's head: the game's art, its name in light type, how it is, and (touch) the buttons. Grey tokens: light on the charcoal. */
@Composable
internal fun MetroHead(model: InGameMenuModel, controller: Boolean, compactActions: Boolean, short: Boolean, onClose: () -> Unit,
                      onQuit: () -> Unit, onChanges: () -> Unit) {
    // The clock sits at the right, as on the console's guide, when there is room for it: with the touch buttons
    // beside the name (landscape) it stays in the line under the name instead.
    val clock = model.clock?.takeIf { it.isNotBlank() }
    val clockAside = clock != null && (controller || !compactActions)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = if (short) 12.dp else 14.dp, vertical = if (short) 7.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (model.art != null) AsyncImage(model.art, null,
            Modifier.size(if (short) 30.dp else 36.dp, if (short) 40.dp else 48.dp).border(1.dp, Color.White.copy(alpha = 0.45f)),
            contentScale = ContentScale.Crop)
        Column(Modifier.weight(1f)) {
            Text(xdHeading(model.gameName ?: stringResource(R.string.app_name)),
                style = XdText.h2.copy(fontSize = if (short) 17.sp else 21.sp, fontWeight = FontWeight.Light), color = Color.White,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val state = stringResource(if (model.paused) R.string.xd_menu_paused else R.string.xd_menu_running)
            val subtitle = if (clockAside) state else listOfNotNull(state, clock).joinToString(" · ")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                // The console's little light: green while the game runs, dim while it is paused.
                Box(Modifier.size(7.dp).background(if (model.paused) MenuBandSoft.copy(alpha = 0.6f) else MenuGreen))
                Text(subtitle, style = XdText.small, color = MenuBandSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (clockAside && clock != null) Text(clock, style = XdText.label.copy(fontSize = 16.sp, fontWeight = FontWeight.Light), color = Color.White.copy(alpha = 0.92f), maxLines = 1)
        if (compactActions && model.savedChanges > 0) {
            Row(
                Modifier.height(32.dp).background(Color.White.copy(alpha = 0.14f)).clickable(onClick = onChanges).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(XdIcons.save, null, Modifier.size(14.dp), tint = MenuGreen)
                Text(pluralStringResource(R.plurals.menu_saved_chip, model.savedChanges, model.savedChanges), style = XdText.labelSm, color = Color.White, maxLines = 1)
            }
        }
        if (compactActions && !controller) XdButton(stringResource(R.string.menu_exit_game), onQuit, kind = XdButtonKind.GHOST, icon = XdIcons.exit)
        if (!controller) XdIconButton(XdIcons.x, stringResource(R.string.menu_continue), onClose)
    }
}

/** The figures (FPS, frame time, temperatures…) as a darker strip under the head. */
@Composable
internal fun MetroStatus(status: List<MenuStat>) {
    val scroll = rememberScrollState()
    Row(
        Modifier.fillMaxWidth().background(MenuStrip)
            // A fade at the right edge while there is more to scroll to (the driver's name is long).
            .drawWithContent {
                drawContent()
                if (scroll.canScrollForward) {
                    val fade = 36.dp.toPx()
                    drawRect(Brush.horizontalGradient(listOf(Color.Transparent, MenuStrip), startX = size.width - fade, endX = size.width),
                        topLeft = Offset(size.width - fade, 0f), size = Size(fade, size.height))
                }
            }
            .horizontalScroll(scroll).padding(horizontal = 14.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        status.forEachIndexed { index, s ->
            if (index > 0) Box(Modifier.width(1.dp).height(10.dp).background(Color.White.copy(alpha = 0.18f)))
            Text(buildAnnotatedString {
                s.label?.let { append(it); append(' ') }
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = Color.White)) { append(s.value) }
                s.unit?.let { append(' '); append(it) }
            }, style = XdText.small, color = MenuBandSoft, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 220.dp))
        }
    }
}

/** Landscape: the categories as a white list, the chosen one filled green, in lowercase light type. (LB / RB are in the legend.) */
@Composable
private fun MetroRail(state: InGameMenuState, short: Boolean, onPage: (InGamePage) -> Unit, onGuide: () -> Unit) {
    val c = Xd.colors
    Column(
        Modifier.width(if (short) 136.dp else 156.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for (page in InGamePage.entries) {
            val selected = page == state.page
            Row(
                Modifier.fillMaxWidth().height(if (short) 38.dp else 44.dp).metroTabFill(selected)
                    .clickable(role = Role.Tab) { onPage(page) }.semantics { this.selected = selected }.padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                Icon(page.icon(), null, Modifier.size(20.dp), tint = if (selected) c.onAcc else c.fg3)
                Text(xdHeading(page.label()), style = XdText.label.copy(fontSize = 15.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                    color = if (selected) c.onAcc else c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        // Not a category: the switch to the Guide's layout, set apart under them by a hairline.
        Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp).height(1.dp).background(MenuRule))
        Row(
            Modifier.fillMaxWidth().height(if (short) 38.dp else 44.dp)
                .clickable(role = Role.Button, onClick = onGuide).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            GuideRing(20.dp, idle = c.fg3.copy(alpha = 0.5f))
            Text(xdHeading(stringResource(R.string.menu_guide_toggle)), style = XdText.label.copy(fontSize = 15.sp),
                color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The chosen category's fill: the green, a little lighter at the top (the console's glossy tab). It fades
 * in and out as the choice moves, so switching category reads as a move and not a jump.
 */
@Composable
internal fun Modifier.metroTabFill(selected: Boolean): Modifier {
    val c = Xd.colors
    val amount by animateFloatAsState(if (selected) 1f else 0f, tween(durationMillis = 150), label = "metroTab")
    val top = lerp(c.acc, Color.White, 0.16f)
    val bottom = c.acc
    return drawBehind { if (amount > 0f) drawRect(Brush.verticalGradient(listOf(top, bottom)), alpha = amount) }
}

/** Portrait: the same list as a row of square tabs along the top. */
@Composable
private fun MetroTabs(state: InGameMenuState, onPage: (InGamePage) -> Unit, onGuide: () -> Unit) {
    val c = Xd.colors
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (page in InGamePage.entries) {
            val selected = page == state.page
            Row(
                Modifier.height(40.dp).metroTabFill(selected)
                    .clickable(role = Role.Tab) { onPage(page) }.semantics { this.selected = selected }.padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(page.icon(), null, Modifier.size(18.dp), tint = if (selected) c.onAcc else c.fg3)
                Text(xdHeading(page.label()), style = XdText.label.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                    color = if (selected) c.onAcc else c.fg, maxLines = 1)
            }
        }
        // After the categories: the switch to the Guide's layout.
        Row(
            Modifier.height(40.dp).clickable(role = Role.Button, onClick = onGuide).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GuideRing(18.dp, idle = c.fg3.copy(alpha = 0.5f))
            Text(xdHeading(stringResource(R.string.menu_guide_toggle)), style = XdText.label, color = c.fg, maxLines = 1)
        }
    }
}

/** The grey pane: the category's name big and light, then its rows as lighter grey boxes. */
@Composable
private fun MetroPane(
    state: InGameMenuState,
    model: InGameMenuModel,
    scrollState: ScrollState,
    selectedRow: BringIntoViewRequester,
    highlightSelection: Boolean,
    short: Boolean,
    modifier: Modifier,
    onSelect: (Int) -> Unit,
    onAction: (InGameAction) -> Unit,
    onAdjust: (InGameAction, Int) -> Unit,
    onChoose: (InGameAction, Int) -> Unit,
    onSet: (InGameAction, Float) -> Unit,
    onSetDone: (InGameAction) -> Unit,
) {
    XdMetroPanelColors(grey = true) {
        val g = Xd.colors
        // The category's name and rows ease in when the category changes (a little rise and fade), so
        // switching reads as a change of page and not a jump.
        val arrive = remember(state.page) { Animatable(0f) }
        LaunchedEffect(state.page) { arrive.animateTo(1f, tween(durationMillis = 190, easing = MenuSlideIn)) }
        Box(
            modifier.background(MenuPane)
                // A slim scroll bar down the right edge when the rows run past the pane (the maximum is unknown until the first layout).
                .drawWithContent {
                    drawContent()
                    val max = scrollState.maxValue
                    if (max in 1 until Int.MAX_VALUE) {
                        val h = size.height
                        val bar = (h * h / (h + max)).coerceAtLeast(24.dp.toPx())
                        val y = (h - bar) * (scrollState.value.toFloat() / max)
                        drawRect(Color.White.copy(alpha = 0.3f), Offset(size.width - 4.dp.toPx(), y), Size(2.dp.toPx(), bar))
                    }
                },
        ) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 12.dp).padding(top = 6.dp).graphicsLayer {
                    alpha = arrive.value
                    translationY = (1f - arrive.value) * 10.dp.toPx()
                },
            ) {
                if (!short) Text(xdHeading(state.page.label()), style = XdText.h2.copy(fontSize = 20.sp, fontWeight = FontWeight.Light), color = g.fg,
                    maxLines = 1, modifier = Modifier.padding(start = 2.dp, bottom = 6.dp))
                Rows(state, model, scrollState, selectedRow, highlightSelection, Modifier.weight(1f).fillMaxWidth(), onSelect, onAction, onAdjust, onChoose, onSet, onSetDone)
            }
        }
    }
}

/** The game and its state; in landscape also the kept changes (a chip to Session) and "Exit game". */
@Composable
private fun Head(
    model: InGameMenuModel,
    controller: Boolean,
    compactActions: Boolean,
    onClose: () -> Unit,
    onQuit: () -> Unit,
    onChanges: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Xd.colors
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (model.art != null) AsyncImage(model.art, null, Modifier.size(36.dp, 46.dp).clip(xdRound(7.dp)), contentScale = ContentScale.Crop)
        Column(Modifier.weight(1f)) {
            Text(model.gameName ?: stringResource(R.string.app_name), style = XdText.h2, color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val subtitle = listOfNotNull(
                stringResource(if (model.paused) R.string.xd_menu_paused else R.string.xd_menu_running),
                model.clock?.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            Text(subtitle, style = XdText.smallNum, color = c.fg3,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (compactActions && model.savedChanges > 0) {
            val pillShape = RoundedCornerShape(50)
            Row(
                Modifier
                    .heightIn(min = 34.dp)
                    .clip(pillShape)
                    .background(c.acc.copy(alpha = 0.12f))
                    .border(1.dp, c.acc.copy(alpha = 0.36f), pillShape)
                    .clickable(role = Role.Button, onClick = onChanges)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(XdIcons.save, null, Modifier.size(14.dp), tint = c.acc)
                Text(pluralStringResource(R.plurals.menu_saved_chip, model.savedChanges, model.savedChanges), style = XdText.labelSm, color = c.fg2, maxLines = 1)
            }
        }
        if (compactActions && !controller) XdButton(stringResource(R.string.menu_exit_game), onQuit, kind = XdButtonKind.GHOST, icon = XdIcons.exit)
        if (!controller) XdIconButton(XdIcons.x, stringResource(R.string.menu_continue), onClose, size = 40.dp)
    }
}

@Composable
private fun StatusLine(status: List<MenuStat>) {
    val c = Xd.colors
    val scroll = rememberScrollState()
    val shape = xdRound(XdRadius.md)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color.White.copy(alpha = 0.05f))
            .then(if (XdSkin.x360) Modifier else Modifier.border(1.dp, c.line, shape))
            .horizontalScrollFade(scroll)
            .horizontalScroll(scroll)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        for (s in status) {
            Text(buildAnnotatedString {
                s.label?.let { append(it); append(' ') }
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = c.fg)) { append(s.value) }
                s.unit?.let { append(' '); append(it) }
            }, style = XdText.smallNum, color = c.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Landscape: the categories down the side, icon over label; LB and RB at the ends with a pad. */
@Composable
private fun PageRail(
    state: InGameMenuState,
    controller: Boolean,
    short: Boolean,
    onPage: (InGamePage) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Xd.colors
    val scroll = rememberScrollState()
    val rbInView = remember { BringIntoViewRequester() }
    LaunchedEffect(controller, state.page) {
        if (controller && state.page == InGamePage.entries.last()) {
            withFrameNanos { }
            rbInView.bringIntoView()
        }
    }
    BoxWithConstraints(modifier.width(if (short) 80.dp else 88.dp).fillMaxHeight()) {
        val compact = short || maxHeight < 330.dp
        val iconSize = if (compact) 18.dp else 20.dp
        val padV = if (compact) 4.dp else 7.dp
        Column(
            Modifier.fillMaxSize().verticalScrollFade(scroll).verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (controller) ButtonGlyph("LB", size = if (compact) 20.dp else 22.dp)
            for (page in InGamePage.entries) {
                val selected = page == state.page
                val source = remember { MutableInteractionSource() }
                val pressed by source.collectIsPressedAsState()
                val inView = remember { BringIntoViewRequester() }
                LaunchedEffect(selected) { if (selected) { withFrameNanos { }; inView.bringIntoView() } }
                val shape = xdRound(XdRadius.md)
                val bg = when {
                    selected -> c.acc.copy(alpha = 0.16f)
                    pressed -> c.s2
                    else -> Color.Transparent
                }
                Column(
                    Modifier
                        .bringIntoViewRequester(inView)
                        .fillMaxWidth()
                        .heightIn(min = if (compact) 40.dp else 48.dp)
                        .clip(shape)
                        .background(bg)
                        .then(if (selected) Modifier.border(1.dp, c.acc.copy(alpha = 0.45f), shape) else Modifier)
                        .clickable(interactionSource = source, indication = null, role = Role.Tab) { onPage(page) }
                        .semantics { this.selected = selected }
                        .padding(horizontal = 4.dp, vertical = padV),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                ) {
                    Icon(page.icon(), null, Modifier.size(iconSize), tint = if (selected) c.acc else c.fg3)
                    Text(
                        page.label(),
                        style = XdText.labelSm.copy(fontSize = if (compact) 11.sp else 11.5.sp),
                        color = if (selected) c.acc else c.fg2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (controller) Box(Modifier.bringIntoViewRequester(rbInView)) {
                ButtonGlyph("RB", size = if (compact) 20.dp else 22.dp)
            }
        }
    }
}

/** Portrait: the categories as tabs along the top. */
@Composable
private fun PageTabs(state: InGameMenuState, controller: Boolean, onPage: (InGamePage) -> Unit) {
    val c = Xd.colors
    val scroll = rememberScrollState()
    Row(
        Modifier.fillMaxWidth().horizontalScrollFade(scroll).horizontalScroll(scroll),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (controller) ButtonGlyph("LB")
        for (page in InGamePage.entries) {
            val selected = page == state.page
            val source = remember { MutableInteractionSource() }
            val pressed by source.collectIsPressedAsState()
            val inView = remember { BringIntoViewRequester() }
            LaunchedEffect(selected) { if (selected) { withFrameNanos { }; inView.bringIntoView() } }
            val shape = RoundedCornerShape(50)
            Row(
                Modifier
                    .bringIntoViewRequester(inView)
                    .heightIn(min = 38.dp)
                    .clip(shape)
                    .background(when { selected -> c.acc.copy(alpha = 0.18f); pressed -> c.s2; else -> Color.Transparent })
                    .then(if (selected) Modifier.border(1.dp, c.acc.copy(alpha = 0.45f), shape) else Modifier)
                    .clickable(interactionSource = source, indication = null, role = Role.Tab) { onPage(page) }
                    .semantics { this.selected = selected }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(page.icon(), null, Modifier.size(16.dp), tint = if (selected) c.acc else c.fg3)
                Text(page.label(), style = XdText.labelSm, color = if (selected) c.acc else c.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (controller) ButtonGlyph("RB")
    }
}

/** The category's rows in their groups, then its notes. */
@Composable
private fun Rows(
    state: InGameMenuState,
    model: InGameMenuModel,
    scrollState: ScrollState,
    selectedRow: BringIntoViewRequester,
    highlightSelection: Boolean,
    modifier: Modifier,
    onSelect: (Int) -> Unit,
    onAction: (InGameAction) -> Unit,
    onAdjust: (InGameAction, Int) -> Unit,
    onChoose: (InGameAction, Int) -> Unit,
    onSet: (InGameAction, Float) -> Unit,
    onSetDone: (InGameAction) -> Unit,
) {
    Column(modifier.verticalScrollFade(scrollState).verticalScroll(scrollState), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (state.page == InGamePage.HUD) model.hudPreview?.let { HudPreviewBox(it) }
        var group: MenuGroup? = null
        state.actions().forEachIndexed { index, action ->
            val here = if (action == InGameAction.MORE_OPTIONS) null else groupOf(state.page, action)
            if (here != null && here !== group) {
                group = here
                here.title?.let { GroupHead(stringResource(it), first = index == 0) }
            }
            val selected = index == state.selected
            val value = model.values[action] ?: MenuValue()
            val rowModifier = if (selected) Modifier.bringIntoViewRequester(selectedRow) else Modifier
            if (action == InGameAction.MORE_OPTIONS) {
                GuestPanelOption(
                    label = if (state.page in state.advanced) stringResource(R.string.menu_fewer_options)
                    else stringResource(R.string.menu_more_options, state.advancedCount()),
                    selected = selected,
                    highlightSelection = highlightSelection,
                    subtle = true,
                    modifier = rowModifier.padding(top = 4.dp),
                    onClick = { onSelect(index); onAction(action) },
                )
            } else {
                MenuRow(action, value, selected, highlightSelection, if (selected && highlightSelection) state.chip else -1, rowModifier,
                    onClick = { onSelect(index); onAction(action) },
                    onAdjust = { delta -> onSelect(index); onAdjust(action, delta) },
                    onChoose = { option -> onSelect(index); onChoose(action, option) },
                    onSet = { fraction -> onSelect(index); onSet(action, fraction) },
                    onSetDone = { onSetDone(action) })
            }
        }
        model.notes[state.page].orEmpty().forEach { MenuNote(it, Modifier.padding(top = 4.dp)) }
        Spacer(Modifier.height(6.dp))
    }
}

/** Round 2: the HUD as set now, over a dark stand-in for the game, with steady sample figures. */
@Composable
internal fun HudPreviewBox(preview: HudPreview) {
    val c = Xd.colors
    val shape = xdRound(12.dp)
    val sample = remember {
        xendroid.compose.HudSample(fps = 60.0, frameMs = 16.7, submissionsPerSecond = 60.0, cpu = 42f, gpu = 76, ramUsed = 6_600_000_000L,
            ramTotal = 11_500_000_000L, batteryCelsius = 38.5f, socCelsius = 64f,
            power = xendroid.compose.PowerReading(watts = 5.8, percent = 81, pluggedIn = false, minutesLeft = 142, minutesToFull = null),
            gpuMemory = 1_300_000_000L)
    }
    val graph = remember { List(60) { i -> 57f + 3f * kotlin.math.sin(i / 3f) - if (i in 40..42) 18f else 0f } }
    val scale = preview.scale.coerceIn(0.6f, 1.1f)
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clip(shape)
            .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF1C2A33), Color(0xFF3B3022))))
            .border(1.dp, c.line, shape)
            .padding(6.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (preview.style.layout == xendroid.compose.core.HudLayout.HORIZONTAL) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .align(if (preview.style.edge == xendroid.compose.core.HudEdge.TOP) Alignment.TopCenter else Alignment.BottomCenter),
                contentAlignment = Alignment.Center,
            ) {
                xendroid.compose.HudBar(
                    sample, preview.detail, preview.metrics, preview.look, preview.style, scale,
                    graph = if (preview.style.graph) graph else null,
                )
            }
        } else {
            xendroid.compose.HudView(sample, preview.detail, preview.metrics, preview.look, scale,
                style = preview.style, graph = if (preview.style.graph) graph else null)
        }
    }
}

@Composable
private fun GroupHead(text: String, first: Boolean) {
    if (XdSkin.x360) Row(
        Modifier.fillMaxWidth().padding(start = 2.dp, top = if (first) 0.dp else 12.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(text.lowercase(), style = XdText.label.copy(fontSize = 15.sp, fontWeight = FontWeight.Light), color = Xd.colors.fg2)
        // A hairline carries the title across, as under the console's section names.
        Box(Modifier.weight(1f).height(1.dp).background(Xd.colors.fg.copy(alpha = 0.16f)))
    }
    else Text(text.uppercase(), style = XdText.cardHead.copy(fontSize = 10.5.sp), color = Xd.colors.fg3,
        modifier = Modifier.padding(start = 4.dp, top = if (first) 0.dp else 10.dp, bottom = 2.dp))
}

/** A row of the menu: the frame (the controller's highlight), the title, and its control by kind. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MenuRow(
    action: InGameAction,
    value: MenuValue,
    selected: Boolean,
    highlightSelection: Boolean,
    /** The chip under the controller's cursor (MULTI); -1 when the row is not selected. */
    chip: Int,
    modifier: Modifier,
    onClick: () -> Unit,
    onAdjust: (Int) -> Unit,
    onChoose: (Int) -> Unit,
    onSet: (Float) -> Unit,
    onSetDone: () -> Unit,
) {
    val c = Xd.colors
    val shape = xdRound(12.dp)
    val kind = action.kind
    val visualFocus = selected && highlightSelection
    // Pills, chips and the slider take their own taps; the other rows act on a tap anywhere.
    val tappable = kind == RowKind.TOGGLE || kind == RowKind.CYCLE || kind == RowKind.BUTTON
    // The highlight eases onto the row the controller moves to (and off the one it leaves) instead of snapping.
    val pick by animateFloatAsState(if (visualFocus) 1f else 0f, tween(durationMillis = 110), label = "menuRow")
    val lit = c.acc.copy(alpha = if (XdSkin.x360) 0.4f else 0.2f).compositeOver(c.solid(c.s1))
    Column(
        modifier.fillMaxWidth().heightIn(min = 48.dp)
            // U02: the controller's highlight is the screen reader's "selected", for the row and its title.
            .semantics(mergeDescendants = true) { this.selected = selected }
            .clip(shape)
            .background(lerp(c.s1, lit, pick))
            .then(
                if (pick > 0.01f) Modifier.border(2.dp, (if (XdSkin.x360) c.fg else c.acc).copy(alpha = pick), shape)
                else if (XdSkin.x360) Modifier else Modifier.border(1.dp, c.line, shape)
            )
            .then(if (tappable) Modifier.clickable(enabled = value.enabled, role = Role.Button, onClick = onClick) else Modifier)
            .alpha(if (value.enabled) 1f else 0.45f)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        val title = action.title()
        val danger = action == InGameAction.QUIT
        when (kind) {
            RowKind.CHOICE, RowKind.MULTI -> {
                TitleLine(title, value, danger)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    value.options.forEachIndexed { i, option ->
                        val on = if (kind == RowKind.CHOICE) i == value.selected else i in value.checked
                        OptionPill(option, on, check = kind == RowKind.MULTI, cursor = kind == RowKind.MULTI && i == chip,
                            enabled = value.enabled) { onChoose(i) }
                    }
                }
            }
            RowKind.SLIDER -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { TitleLine(title, value.copy(text = null), danger) }
                    value.text?.let { Text(it, style = XdText.mono.copy(fontSize = 12.5.sp), color = c.fg) }
                }
                if (XdSkin.x360) MetroSlider(value.fraction, value.steps, value.enabled, onSet, onSetDone, Modifier.fillMaxWidth().height(26.dp))
                else Slider(value = value.fraction, onValueChange = onSet, onValueChangeFinished = onSetDone, steps = value.steps, enabled = value.enabled,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 36.dp),
                    colors = SliderDefaults.colors(thumbColor = c.acc, activeTrackColor = c.acc, inactiveTrackColor = c.solid(c.s4),
                        activeTickColor = c.onAcc.copy(alpha = 0.4f), inactiveTickColor = c.fg3.copy(alpha = 0.4f)))
            }
            else -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    TitleLine(title, value, danger, under = kind != RowKind.CYCLE && kind != RowKind.INFO)
                    if (kind == RowKind.INFO) value.text?.let { Text(it, style = XdText.small, color = c.fg2, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                }
                when (kind) {
                    RowKind.TOGGLE -> XdSwitch(value.on, { onClick() }, enabled = value.enabled)
                    RowKind.CYCLE -> XdStepper(value.text.orEmpty(), { onAdjust(-1) }, { onAdjust(1) }, enabled = value.enabled, minLabelWidth = 72.dp)
                    RowKind.BUTTON -> if (!danger) Icon(XdIcons.chevR, null, Modifier.size(16.dp), tint = c.fg3)
                    else -> {}
                }
            }
        }
        value.note?.let { Text(it, style = XdText.note, color = c.fg3) }
    }
}

/**
 * The Xbox 360 Experience's slider: a flat bar filled green up to a square handle, a tick at each stop. A
 * touch (or a drag) sets the value; [onDone] runs when the finger lifts. A controller never reaches it: the
 * host adjusts the value from ←→ and passes the new [fraction] back.
 */
@Composable
internal fun MetroSlider(
    fraction: Float, steps: Int, enabled: Boolean, onChange: (Float) -> Unit, onDone: () -> Unit, modifier: Modifier,
    /** The bar, what is filled, and the handle: the pane's by default; the Guide's rows (light, or green when chosen) pass their own. */
    track: Color = Xd.colors.solid(Xd.colors.s4), fill: Color = Xd.colors.acc, handle: Color = Xd.colors.fg,
) {
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    val stops = steps + 1
    fun snap(f: Float): Float {
        val x = f.coerceIn(0f, 1f)
        return if (steps > 0) (x * stops).roundToInt() / stops.toFloat() else x
    }
    val shown = fraction.coerceIn(0f, 1f)
    Box(
        modifier
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f, steps)
                setProgress { target -> change(snap(target)); done(); true }
            }
            .pointerInput(enabled, steps) {
                if (!enabled) return@pointerInput
                val handleW = 6.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val usable = (size.width - handleW).coerceAtLeast(1f)
                    fun at(x: Float) = snap((x - handleW / 2f) / usable)
                    change(at(down.position.x))
                    down.consume()
                    drag(down.id) { move -> change(at(move.position.x)); move.consume() }
                    done()
                }
            }
            .drawBehind {
                val bar = 8.dp.toPx()
                val top = (size.height - bar) / 2f
                val handleW = 6.dp.toPx()
                val handleH = 22.dp.toPx()
                val x = handleW / 2f + shown * (size.width - handleW)
                drawRect(track, Offset(0f, top), Size(size.width, bar))
                drawRect(fill, Offset(0f, top), Size(x, bar))
                if (steps in 1..40) for (i in 1..steps) {
                    val tx = handleW / 2f + i / stops.toFloat() * (size.width - handleW)
                    drawRect(Color.Black.copy(alpha = 0.28f), Offset(tx - 1.dp.toPx(), top), Size(2.dp.toPx(), bar))
                }
                drawRect(handle, Offset(x - handleW / 2f, (size.height - handleH) / 2f), Size(handleW, handleH))
            },
    )
}

/** The title, "this game" when the value is the game's own, and (switches, buttons) the line under it. */
@Composable
private fun TitleLine(title: String, value: MenuValue, danger: Boolean, under: Boolean = false) {
    val c = Xd.colors
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = XdText.label, color = if (danger) c.dangerText else c.fg, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false))
            // On the Xbox 360 Experience's rows (green when chosen) a green tag vanishes: light words on a dark chip read on both.
            if (value.own) Text(stringResource(R.string.menu_tag_game), style = XdText.tiny.copy(fontWeight = FontWeight.Bold),
                color = if (XdSkin.x360) c.fg else c.acc,
                modifier = Modifier.clip(xdRound(6.dp)).background(if (XdSkin.x360) Color.Black.copy(alpha = 0.28f) else c.acc.copy(alpha = 0.14f))
                    .padding(horizontal = 6.dp, vertical = 2.dp))
        }
        if (under) value.text?.let { Text(it, style = XdText.small, color = c.fg3, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    }
}

/** A choice of a CHOICE row (a pill) or of a MULTI row (a chip with a check). */
@Composable
private fun OptionPill(text: String, on: Boolean, check: Boolean, cursor: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val c = Xd.colors
    val metro = XdSkin.x360
    val shape = if (metro) xdRound(0.dp) else RoundedCornerShape(50)
    Row(
        Modifier.heightIn(min = if (metro) 32.dp else 36.dp).clip(shape)
            .background(if (on) (if (metro) c.acc else c.acc.copy(alpha = 0.22f).compositeOver(c.solid(c.s2))) else c.s2)
            .then(if (cursor || (on && !metro)) Modifier.border(if (cursor) 2.dp else 1.dp, if (cursor) c.fg else c.acc.copy(alpha = 0.6f), shape) else Modifier)
            .clickable(enabled = enabled, role = if (check) Role.Checkbox else Role.RadioButton, onClick = onClick)
            .semantics { selected = on }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (check && on) Icon(XdIcons.check, null, Modifier.size(14.dp), tint = if (metro) c.onAcc else c.acc)
        Text(text, style = XdText.chip, color = if (on) (if (metro) c.onAcc else c.fg) else c.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** "Kept for Halo 3: 3 changes", over the buttons; a tap goes to the session's options. */
@Composable
private fun SavedLine(model: InGameMenuModel, short: Boolean, onOpen: () -> Unit) {
    val c = Xd.colors
    val shape = xdRound(10.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 38.dp)
            .clip(shape)
            .background(c.acc.copy(alpha = 0.1f))
            .then(if (XdSkin.x360) Modifier else Modifier.border(1.dp, c.acc.copy(alpha = 0.32f), shape))
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = 12.dp, vertical = if (short) 5.dp else 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(XdIcons.save, null, Modifier.size(15.dp), tint = c.acc)
        Text(pluralStringResource(R.plurals.menu_saved_line, model.savedChanges, model.savedChanges, model.gameName ?: stringResource(R.string.app_name)),
            style = XdText.small, color = c.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Icon(XdIcons.chevR, null, Modifier.size(14.dp), tint = c.fg3)
    }
}

@Composable
private fun QuitConfirm(
    state: InGameMenuState,
    selectedRow: BringIntoViewRequester,
    highlightSelection: Boolean,
    onQuitChoice: (Boolean) -> Unit,
) {
    val c = Xd.colors
    Text(stringResource(R.string.menu_exit_question), style = XdText.h2, color = c.fg, modifier = Modifier.padding(top = 8.dp))
    Text(stringResource(R.string.menu_exit_warning), style = XdText.bodySm, color = c.fg2)
    GuestPanelOption(
        label = stringResource(R.string.menu_cancel), selected = state.selected == 0, highlightSelection = highlightSelection,
        icon = XdIcons.back, onClick = { onQuitChoice(false) },
        modifier = Modifier.padding(top = 6.dp).then(if (state.selected == 0) Modifier.bringIntoViewRequester(selectedRow) else Modifier),
    )
    GuestPanelOption(
        label = stringResource(R.string.menu_exit_game), selected = state.selected == 1, highlightSelection = highlightSelection,
        icon = XdIcons.exit, onClick = { onQuitChoice(true) }, danger = true,
        modifier = if (state.selected == 1) Modifier.bringIntoViewRequester(selectedRow) else Modifier,
    )
}

@Composable
private fun LogPicker(
    state: InGameMenuState,
    model: InGameMenuModel,
    selectedRow: BringIntoViewRequester,
    highlightSelection: Boolean,
    onLogChoice: (Int) -> Unit,
) {
    val c = Xd.colors
    Text(stringResource(R.string.menu_logs_title), style = XdText.h2, color = c.fg)
    Text(stringResource(R.string.xd_menu_logs_note), style = XdText.note, color = c.fg3)
    val labels = listOf(stringResource(R.string.menu_logs_all)) +
        model.logSessions.map { stringResource(R.string.menu_logs_session, it.label, (it.bytes / 1024).toInt()) } +
        stringResource(R.string.menu_back)
    labels.forEachIndexed { index, label ->
        GuestPanelOption(label, selected = state.selected == index, highlightSelection = highlightSelection,
            modifier = if (state.selected == index) Modifier.bringIntoViewRequester(selectedRow) else Modifier,
            onClick = { onLogChoice(index) })
    }
}

@Composable
private fun MenuNote(text: String, modifier: Modifier = Modifier) {
    Text(text, style = XdText.note, color = Xd.colors.fg3, modifier = modifier)
}

internal fun InGamePage.icon(): ImageVector = when (this) {
    InGamePage.GRAPHICS -> XdIcons.image
    InGamePage.SYSTEM -> XdIcons.bolt
    InGamePage.HUD -> XdIcons.hud
    InGamePage.CONTROLS -> XdIcons.gamepad
    InGamePage.SESSION -> XdIcons.play
}

@Composable
internal fun InGamePage.label(): String = stringResource(
    when (this) {
        InGamePage.GRAPHICS -> R.string.menu_tab_graphics
        InGamePage.SYSTEM -> R.string.menu_tab_system
        InGamePage.HUD -> R.string.menu_tab_hud
        InGamePage.CONTROLS -> R.string.menu_tab_controls
        InGamePage.SESSION -> R.string.menu_tab_session
    },
)

/** The row's name; its value comes from the host ([MenuValue]). */
@Composable
internal fun InGameAction.title(): String = stringResource(
    when (this) {
        InGameAction.DISPLAY_MODE -> R.string.menu_t_display
        InGameAction.SCALING_EFFECT -> R.string.menu_t_scaling
        InGameAction.ANTIALIASING -> R.string.menu_t_aa
        InGameAction.SHARPNESS -> R.string.menu_t_sharpness
        InGameAction.DITHER -> R.string.menu_t_dither
        InGameAction.COLOR_FILTER -> R.string.menu_t_color_filter
        InGameAction.STRETCH -> R.string.menu_t_stretch
        InGameAction.EXTERNAL_DISPLAY -> R.string.menu_t_tv
        InGameAction.SECONDARY_DASHBOARD -> R.string.menu_t_secondary_dashboard
        InGameAction.TV_MARGIN -> R.string.menu_tv_margin_title
        InGameAction.DRIVER_INFO -> R.string.menu_group_driver
        InGameAction.ZEROFG -> R.string.menu_t_zerofg
        InGameAction.ZEROFG_MULTIPLIER -> R.string.menu_t_zerofg_multiplier
        InGameAction.WINFG -> R.string.menu_t_winfg
        InGameAction.WINFG_PRESET -> R.string.menu_t_winfg_preset
        InGameAction.LSFG -> R.string.menu_t_lsfg
        InGameAction.LSFG_MULTIPLIER -> R.string.menu_t_lsfg_multiplier
        InGameAction.LSFG_TARGET -> R.string.menu_t_lsfg_target
        InGameAction.IMPORT_LSFG_DLL -> R.string.menu_import_lsfg
        InGameAction.CLEAR_LSFG_CACHE -> R.string.menu_clear_lsfg
        InGameAction.FPS_LIMIT -> R.string.menu_t_fps
        InGameAction.SMART_30FPS_LOCK -> R.string.menu_t_smart_30fps
        InGameAction.REFRESH_RATE -> R.string.menu_refresh_rate
        InGameAction.SUSTAINED_PERFORMANCE -> R.string.menu_t_sustained
        InGameAction.PERFORMANCE_HINTS -> R.string.menu_hints
        InGameAction.BACKGROUND_POLICY -> R.string.menu_background
        InGameAction.SMOOTH_SHADERS -> R.string.menu_t_smooth_shaders
        InGameAction.MSAA_4X_AS_2X -> R.string.menu_t_msaa_2x
        InGameAction.CUTOUT_TRANSPARENCY -> R.string.menu_t_cutout
        InGameAction.SHADING_RATE -> R.string.menu_t_shading_rate
        InGameAction.PERFORMANCE_HUD -> R.string.menu_t_hud
        InGameAction.HUD_LAYOUT -> R.string.menu_t_hud_layout
        InGameAction.HUD_STYLE -> R.string.menu_t_hud_detail
        InGameAction.HUD_METRICS -> R.string.menu_t_hud_metrics
        InGameAction.HUD_POSITION -> R.string.menu_t_hud_position
        InGameAction.HUD_LOOK -> R.string.menu_t_hud_look
        InGameAction.HUD_SIZE -> R.string.menu_t_hud_size
        InGameAction.HUD_OPACITY -> R.string.menu_t_hud_opacity
        InGameAction.HUD_COLORS -> R.string.menu_t_hud_colors
        InGameAction.TOUCH_CONTROLS -> R.string.menu_t_touch
        InGameAction.CONTROL_STYLE -> R.string.menu_t_control_style
        InGameAction.BUTTON_GLYPHS -> R.string.menu_t_button_glyphs
        InGameAction.TOUCH_PRESET -> R.string.menu_t_touch_preset
        InGameAction.ADAPTIVE_STICKS -> R.string.menu_t_adaptive
        InGameAction.TOUCH_CAMERA -> R.string.menu_t_touch_camera
        InGameAction.EDIT_TOUCH_LAYOUT -> R.string.menu_t_edit_layout
        InGameAction.SPLIT_SCREEN -> R.string.menu_split_title
        InGameAction.CONTROLLER_RUMBLE -> R.string.menu_rumble
        InGameAction.KEY_MAPPING -> R.string.lib_menu_keymap
        InGameAction.PHONE_CONTROLLERS -> R.string.menu_phone_controllers
        InGameAction.UNBUFFERED_INPUT -> R.string.menu_unbuffered_title
        InGameAction.GYRO_CAMERA -> R.string.menu_gyro_camera
        InGameAction.GYRO_AIM -> R.string.menu_gyro_aim_title
        InGameAction.GYRO_SENSITIVITY -> R.string.menu_t_gyro_sensitivity
        InGameAction.GYRO_CALIBRATE -> R.string.menu_t_gyro_calibrate
        InGameAction.SAVE_STATES -> R.string.menu_t_save_states
        InGameAction.MULTIPLAYER_P2P -> R.string.mp_p2p_status_title
        InGameAction.VOLUME -> R.string.menu_t_volume
        InGameAction.MUTE -> R.string.menu_t_mute
        InGameAction.PAUSE_ON_OPEN -> R.string.menu_t_pause
        InGameAction.AUTO_SAVE -> R.string.menu_t_autosave
        InGameAction.UNDO_SESSION -> R.string.menu_t_undo
        InGameAction.MAKE_GLOBAL -> R.string.menu_t_global
        InGameAction.MARK_SCENE -> R.string.menu_t_mark
        InGameAction.SHARE_LOGS -> R.string.menu_share_logs
        InGameAction.SCREENSHOT -> R.string.menu_t_screenshot
        InGameAction.CAPTURE_FRAME -> R.string.menu_t_capture_frame
        InGameAction.RESUME -> R.string.menu_continue
        InGameAction.QUIT -> R.string.menu_exit_game
        InGameAction.MORE_OPTIONS -> R.string.menu_fewer_options
    },
)

internal fun formatMenuDriverStat(
    driverName: String,
    driverInfo: String,
    label: String,
    maxChars: Int = 36,
): String {
    val cleanName = driverName.trim()
    val cleanInfo = driverInfo.trim()
    val combined = when {
        cleanName.isEmpty() -> cleanInfo
        cleanInfo.isEmpty() -> cleanName
        cleanInfo.startsWith(cleanName, ignoreCase = true) -> cleanInfo
        else -> "$cleanName $cleanInfo"
    }.replace(Regex("\\s+"), " ").ifBlank { label.trim() }
    if (maxChars <= 0) return ""
    if (combined.length <= maxChars) return combined
    if (maxChars == 1) return "…"
    val trimmed = combined.take(maxChars - 1).trimEnd(' ', '(', '[', '-', '/', ',', ':', ';')
    return (if (trimmed.isNotEmpty()) trimmed else combined.take(maxChars - 1)) + "…"
}
