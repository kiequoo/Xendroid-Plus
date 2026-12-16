@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package xendroid.compose.ui.ingame

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import xendroid.compose.R
import xendroid.compose.ui.design.ButtonGlyph
import xendroid.compose.ui.design.LocalSwapConfirm
import xendroid.compose.ui.design.XdIcons
import xendroid.compose.ui.x360.GuidePaper
import xendroid.compose.ui.x360.LocalX360Sound
import xendroid.compose.ui.x360.X360Sound
import xendroid.compose.ui.x360.GuideCorner
import xendroid.compose.ui.x360.X360Gamerpic
import xendroid.compose.ui.x360.GuideHint
import xendroid.compose.ui.x360.GuideRing
import xendroid.compose.ui.x360.GuideSpine
import xendroid.compose.ui.x360.GuideStrips
import xendroid.compose.ui.x360.GuideVerticalText
import xendroid.compose.ui.x360.X360Colors
import xendroid.compose.ui.x360.X360Ease
import xendroid.compose.ui.x360.X360Metrics
import xendroid.compose.ui.x360.capitalized
import xendroid.compose.ui.x360.x360Style

/** How many lines of the blade show at once: the same as the dashboard's Guide, which is as tall as its fullest tab. */
private const val GUIDE_ROWS = 9

internal val GuideDanger = Color(0xFFC1372F)
internal val GuideHairline = Color(0x24000000)

/**
 * The Xbox 360 Experience's in-game menu drawn as the console's Guide, the layout the dashboard's Guide
 * has: the name of what is open, its picture in the middle of the top and the time and the ring at the
 * right; under them the chosen category's lines on a light column (the one the controller is on in
 * green, the category's name up its side) with the neighbouring categories as dark strips either side
 * (names turned on end), and the buttons along the foot.
 *
 * It is another way to draw the same menu, not another menu: it reads the same [InGameMenuState] and
 * [InGameMenuModel] and calls the same handlers, so ↑↓, ←→, A, B and LB / RB do what they do in the
 * side bar and every row, value, slider, note and dialog of the side bar is here too. A row's value
 * shows at its right; the chosen row of choices opens its pills under its name, and a slider is a bar
 * under its name.
 */
@Composable
internal fun InGameGuide(
    state: InGameMenuState,
    model: InGameMenuModel,
    width: Dp,
    height: Dp,
    controller: Boolean,
    scrollState: ScrollState,
    selectedRow: BringIntoViewRequester,
    slide: () -> Float,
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
    val m = remember(width, height) { X360Metrics.of(width, height) }
    val dialog = state.confirmingQuit || state.logPicker
    // The Guide's own order, Session in the middle ([InGameMenuState.order]).
    val pages = state.order()
    val at = pages.indexOf(state.page)
    // Every other category is a strip, in order: the ones before this one at the left, the ones after it at the right
    // (LB / RB still go round past either end). A dialog (leaving, the logs) is not a category: no strips.
    val before = if (dialog) emptyList() else pages.subList(0, at)
    val after = if (dialog) emptyList() else pages.subList(at + 1, pages.size)
    val beforeLabels = before.map { it.label() }
    val afterLabels = after.map { it.label() }
    val heading = when {
        state.confirmingQuit -> stringResource(R.string.menu_exit_question)
        state.logPicker -> stringResource(R.string.menu_logs_title)
        else -> state.page.label()
    }
    val refW = if (m.portrait) 720f else 1280f
    val panelW = if (m.portrait) 680f else 720f
    val rowH = 46f
    val bodyH = GUIDE_ROWS * rowH + 20f
    // The lines ease in (a short rise and fade) each time the category, or the dialog, changes.
    val arrive = remember(state.page, state.confirmingQuit, state.logPicker) { Animatable(0f) }
    LaunchedEffect(state.page, state.confirmingQuit, state.logPicker) { arrive.animateTo(1f, tween(durationMillis = 190, easing = X360Ease)) }
    GuideSounds(state)

    // A tap beside the blade closes it, as the dashboard's Guide does.
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onAction(InGameAction.RESUME) } }) {
        Column(
            Modifier
                .offset(m.canvasX + m.px((refW - panelW) / 2f), m.canvasY + m.px(if (m.portrait) 200f else 46f))
                .width(m.px(panelW))
                .graphicsLayer {
                    val s = slide().coerceIn(0f, 1f)
                    alpha = s
                    translationY = (1f - s) * m.px(24f).toPx()
                }
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            GuideHead(m, model)
            GuideStatus(m, model, showFigures = !dialog) { onPage(InGamePage.SESSION) }
            Row(Modifier.fillMaxWidth().height(m.px(bodyH))) {
                GuideStrips(m, beforeLabels) { onPage(before[it]) }
                Row(
                    Modifier.weight(1f).fillMaxHeight().background(GuidePaper)
                        // A slim bar down the right edge when the lines run past the blade.
                        .drawWithContent {
                            drawContent()
                            val max = scrollState.maxValue
                            if (max in 1 until Int.MAX_VALUE) {
                                val h = size.height
                                val bar = (h * h / (h + max)).coerceAtLeast(24.dp.toPx())
                                val y = (h - bar) * (scrollState.value.toFloat() / max)
                                drawRect(Color.Black.copy(alpha = 0.22f), Offset(size.width - 4.dp.toPx(), y), Size(2.dp.toPx(), bar))
                            }
                        },
                ) {
                    Box(Modifier.width(m.px(54f)).fillMaxHeight().background(GuideSpine), contentAlignment = Alignment.TopCenter) {
                        GuideVerticalText(
                            heading.capitalized(), x360Style(m.px(24f).coerceAtLeast(13.dp), FontWeight.SemiBold),
                            X360Colors.ink, readsUp = false, modifier = Modifier.padding(top = m.px(14f)),
                        )
                    }
                    Box(Modifier.weight(1f).fillMaxHeight().padding(vertical = m.px(10f))) {
                        Column(
                            Modifier.fillMaxSize()
                                .graphicsLayer {
                                    alpha = arrive.value
                                    translationY = (1f - arrive.value) * m.px(10f).toPx()
                                }
                                .verticalScroll(scrollState),
                        ) {
                            when {
                                state.confirmingQuit -> GuideQuit(m, state, selectedRow, onQuitChoice)
                                state.logPicker -> GuideLogs(m, state, model, selectedRow, onLogChoice)
                                else -> GuidePageRows(m, state, model, selectedRow, onSelect, onAction, onAdjust, onChoose, onSet, onSetDone)
                            }
                        }
                    }
                }
                GuideStrips(m, afterLabels) { onPage(after[it]) }
            }
            GuideFoot(m, controller, dialog, onResume = { onAction(InGameAction.RESUME) }, onQuit = { onAction(InGameAction.QUIT) },
                onClassic = { onGuide(false) })
        }
    }
}

/** What the Guide sounded last: a move, a turn of the blade or a dialog is what differs from it. */
private class GuideSeen(var page: InGamePage, var selected: Int, var confirming: Boolean, var logs: Boolean)

/**
 * The Guide's sounds for moving about it, as the dashboard's Guide makes them: a tick as the cursor
 * moves, the blades' sound as the category turns (towards the way it turns), select as the leaving
 * question or the logs open and back as they close. They follow the state, so a finger, a controller
 * and the keys all sound alike; what a row does when it is chosen sounds in the host, as do the
 * Guide opening and closing. Silent without the Guide's sounds ([LocalX360Sound]) and with sounds off.
 */
@Composable
private fun GuideSounds(state: InGameMenuState) {
    val sound = LocalX360Sound.current
    val seen = remember { arrayOfNulls<GuideSeen>(1) }
    LaunchedEffect(state.page, state.selected, state.confirmingQuit, state.logPicker) {
        val was = seen[0]
        seen[0] = GuideSeen(state.page, state.selected, state.confirmingQuit, state.logPicker)
        // The first look is the Guide arriving: it has its own sound.
        if (was == null) return@LaunchedEffect
        val dialogNow = state.confirmingQuit || state.logPicker
        val dialogWas = was.confirming || was.logs
        when {
            dialogNow && !dialogWas -> sound(X360Sound.SELECT)
            !dialogNow && dialogWas -> sound(X360Sound.BACK)
            was.page != state.page -> sound(if (state.swing < 0) X360Sound.CHANNEL_PREV else X360Sound.CHANNEL_NEXT)
            was.selected != state.selected -> sound(X360Sound.MOVE_SETTINGS)
        }
    }
}

/** The top of the blade: the game and how it is at the left, its picture in the middle, the ring and the time at the right. */
@Composable
private fun GuideHead(m: X360Metrics, model: InGameMenuModel) {
    val shade = Shadow(Color.Black.copy(alpha = 0.6f), Offset(0f, 2f), 4f)
    Box(Modifier.fillMaxWidth().height(m.px(64f)).padding(bottom = m.px(8f))) {
        Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(0.4f)) {
            Text(
                model.gameName ?: stringResource(R.string.app_name),
                style = x360Style(m.px(22f).coerceAtLeast(13.dp), FontWeight.SemiBold).copy(shadow = shade),
                color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                stringResource(if (model.paused) R.string.xd_menu_paused else R.string.xd_menu_running),
                style = x360Style(m.px(15f).coerceAtLeast(10.dp)).copy(shadow = shade),
                color = Color.White.copy(alpha = 0.78f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        X360Gamerpic(
            model.player,
            Modifier.align(Alignment.Center).size(m.px(52f)).border(m.px(2f).coerceAtLeast(1.dp), Color.White),
        )
        GuideCorner(m, model.clock, Modifier.align(Alignment.CenterEnd))
    }
}

/** The side bar's figures (FPS, frame time, temperatures…) and the kept changes, in a line under the head. */
@Composable
private fun GuideStatus(m: X360Metrics, model: InGameMenuModel, showFigures: Boolean, onChanges: () -> Unit) {
    val shade = Shadow(Color.Black.copy(alpha = 0.6f), Offset(0f, 1f), 3f)
    val soft = Color.White.copy(alpha = 0.8f)
    Row(
        Modifier.fillMaxWidth().height(m.px(28f)).padding(bottom = m.px(4f)),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(m.px(12f)),
    ) {
        if (model.savedChanges > 0) Row(
            Modifier.height(m.px(22f)).background(X360Colors.green).pointerInput(Unit) { detectTapGestures { onChanges() } }
                .padding(horizontal = m.px(8f)),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(m.px(6f)),
        ) {
            Icon(XdIcons.save, null, Modifier.size(m.px(14f)), tint = Color.White)
            Text(
                pluralStringResource(R.plurals.menu_saved_chip, model.savedChanges, model.savedChanges),
                style = x360Style(m.px(14f).coerceAtLeast(10.dp), FontWeight.SemiBold), color = Color.White, maxLines = 1,
            )
        }
        if (showFigures && model.status.isNotEmpty()) Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(m.px(10f)),
        ) {
            model.status.forEachIndexed { index, s ->
                if (index > 0) Box(Modifier.width(1.dp).height(m.px(11f)).background(Color.White.copy(alpha = 0.25f)))
                Text(
                    buildAnnotatedString {
                        s.label?.let { append(it); append(' ') }
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = Color.White)) { append(s.value) }
                        s.unit?.let { append(' '); append(it) }
                    },
                    style = x360Style(m.px(15f).coerceAtLeast(10.dp)).copy(shadow = shade), color = soft,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = m.px(260f)),
                )
            }
        }
    }
}

/** The category's rows in their groups, then its notes: what the side bar's list shows, as the Guide's lines. */
@Composable
private fun ColumnScope.GuidePageRows(
    m: X360Metrics,
    state: InGameMenuState,
    model: InGameMenuModel,
    selectedRow: BringIntoViewRequester,
    onSelect: (Int) -> Unit,
    onAction: (InGameAction) -> Unit,
    onAdjust: (InGameAction, Int) -> Unit,
    onChoose: (InGameAction, Int) -> Unit,
    onSet: (InGameAction, Float) -> Unit,
    onSetDone: (InGameAction) -> Unit,
) {
    if (state.page == InGamePage.HUD) model.hudPreview?.let {
        Box(Modifier.fillMaxWidth().padding(horizontal = m.px(14f), vertical = m.px(6f))) { HudPreviewBox(it) }
    }
    var group: MenuGroup? = null
    state.actions().forEachIndexed { index, action ->
        val here = if (action == InGameAction.MORE_OPTIONS) null else groupOf(state.page, action)
        if (here != null && here !== group) {
            group = here
            here.title?.let { GuideGroup(m, stringResource(it)) }
        }
        val selected = index == state.selected
        val rowModifier = if (selected) Modifier.bringIntoViewRequester(selectedRow) else Modifier
        if (action == InGameAction.MORE_OPTIONS) {
            GuideLine(
                m, XdIcons.more,
                if (state.page in state.advanced) stringResource(R.string.menu_fewer_options) else stringResource(R.string.menu_more_options, state.advancedCount()),
                selected, rowModifier,
            ) { onSelect(index); onAction(action) }
        } else {
            GuideActionLine(
                m, action, model.values[action] ?: MenuValue(), selected, if (selected) state.chip else -1, rowModifier,
                onSelect = { onSelect(index) },
                onClick = { onSelect(index); onAction(action) },
                onAdjust = { delta -> onSelect(index); onAdjust(action, delta) },
                onChoose = { option -> onSelect(index); onChoose(action, option) },
                onSet = { fraction -> onSelect(index); onSet(action, fraction) },
                onSetDone = { onSetDone(action) },
            )
        }
    }
    model.notes[state.page].orEmpty().forEach { GuideNote(m, it) }
}

/** One row of the menu as a line of the Guide: its glyph, its name, its value at the right, and what it opens under its name. */
@Composable
private fun GuideActionLine(
    m: X360Metrics,
    action: InGameAction,
    value: MenuValue,
    selected: Boolean,
    chip: Int,
    modifier: Modifier,
    onSelect: () -> Unit,
    onClick: () -> Unit,
    onAdjust: (Int) -> Unit,
    onChoose: (Int) -> Unit,
    onSet: (Float) -> Unit,
    onSetDone: () -> Unit,
) {
    val kind = action.kind
    val danger = action == InGameAction.QUIT
    // A switch, a stepper and a button act on a tap anywhere on the line; a choice, a slider and a note only choose the line.
    val acts = kind == RowKind.TOGGLE || kind == RowKind.CYCLE || kind == RowKind.BUTTON
    val under = if (kind == RowKind.TOGGLE || kind == RowKind.BUTTON || kind == RowKind.INFO) value.text else null
    GuideLine(
        m, action.guideIcon(), action.title(), selected, modifier,
        own = value.own, danger = danger, enabled = value.enabled, sub = under, note = value.note,
        trailing = { soft ->
            when (kind) {
                RowKind.TOGGLE -> GuideSwitch(m, value.on, selected)
                RowKind.CYCLE -> GuideStepper(m, value.text.orEmpty(), soft, value.enabled, onAdjust)
                // The chosen row opens its choices under its name; the others say what is chosen.
                RowKind.CHOICE -> if (!selected) GuideValue(m, value.options.getOrNull(value.selected) ?: value.text.orEmpty(), soft)
                RowKind.MULTI -> if (!selected) GuideValue(m, "${value.checked.size}/${value.options.size}", soft)
                RowKind.SLIDER -> value.text?.let { GuideValue(m, it, soft) }
                RowKind.BUTTON -> if (!danger) Icon(XdIcons.chevR, null, Modifier.size(m.px(18f)), tint = soft)
                RowKind.INFO -> {}
            }
        },
        below = { ink ->
            when (kind) {
                RowKind.CHOICE, RowKind.MULTI -> if (selected) FlowRow(
                    Modifier.padding(start = m.px(52f), end = m.px(14f), bottom = m.px(10f)),
                    horizontalArrangement = Arrangement.spacedBy(m.px(6f)), verticalArrangement = Arrangement.spacedBy(m.px(6f)),
                ) {
                    value.options.forEachIndexed { i, option ->
                        val on = if (kind == RowKind.CHOICE) i == value.selected else i in value.checked
                        GuidePill(m, option, on, check = kind == RowKind.MULTI, cursor = kind == RowKind.MULTI && i == chip, enabled = value.enabled) { onChoose(i) }
                    }
                }
                RowKind.SLIDER -> MetroSlider(
                    value.fraction, value.steps, value.enabled, onSet, onSetDone,
                    Modifier.padding(start = m.px(52f), end = m.px(14f), bottom = m.px(8f)).fillMaxWidth().height(m.px(26f)),
                    track = if (selected) Color.Black.copy(alpha = 0.28f) else Color(0xFFC3C8C6),
                    fill = if (selected) Color.White else X360Colors.green,
                    handle = if (selected) Color.White else X360Colors.ink,
                )
                else -> {}
            }
        },
        onClick = if (acts) onClick else onSelect,
    )
}

/**
 * A line of the Guide: the glyph, the name (and "this game" where the value is the game's own), what goes at the
 * right ([trailing]) and under the name ([below]); the chosen line is green. A tap runs [onClick].
 */
@Composable
internal fun GuideLine(
    m: X360Metrics,
    icon: ImageVector,
    label: String,
    selected: Boolean,
    modifier: Modifier,
    own: Boolean = false,
    danger: Boolean = false,
    enabled: Boolean = true,
    sub: String? = null,
    note: String? = null,
    trailing: @Composable RowScope.(Color) -> Unit = {},
    below: @Composable ColumnScope.(Color) -> Unit = {},
    onClick: () -> Unit,
) {
    val ink = if (selected) Color.White else X360Colors.ink
    val soft = if (selected) Color.White.copy(alpha = 0.9f) else X360Colors.inkSoft
    val tap by rememberUpdatedState(onClick)
    Column(
        modifier.fillMaxWidth()
            .background(if (selected) X360Colors.green else Color.Transparent)
            .then(if (selected) Modifier else Modifier.drawBehind {
                drawLine(GuideHairline, Offset(0f, size.height - 1f), Offset(size.width, size.height - 1f), 1f)
            })
            .alpha(if (enabled) 1f else 0.45f)
            .semantics(mergeDescendants = true) { this.selected = selected }
            .pointerInput(enabled) { if (enabled) detectTapGestures { tap() } },
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = m.px(46f)).padding(horizontal = m.px(14f), vertical = if (sub != null) m.px(6f) else 0.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(m.px(14f)),
        ) {
            Icon(icon, null, Modifier.size(m.px(24f)), tint = if (selected) Color.White else Color(0xFF4A4F4D))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(m.px(8f))) {
                    Text(
                        label.capitalized(), style = x360Style(m.px(20f).coerceAtLeast(12.dp), if (selected) FontWeight.SemiBold else FontWeight.Normal),
                        color = if (danger && !selected) GuideDanger else ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (own) GuideTag(m, selected)
                }
                sub?.let { Text(it, style = x360Style(m.px(15f).coerceAtLeast(10.dp)), color = soft, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            trailing(soft)
        }
        below(ink)
        note?.let {
            Text(
                it, style = x360Style(m.px(14f).coerceAtLeast(10.dp)), color = soft,
                modifier = Modifier.padding(start = m.px(52f), end = m.px(14f), bottom = m.px(8f)),
            )
        }
    }
}

/** The value of a line, at its right. */
@Composable
private fun GuideValue(m: X360Metrics, text: String, color: Color) {
    Text(
        text, style = x360Style(m.px(16f).coerceAtLeast(11.dp)), color = color, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = m.px(240f)),
    )
}

/** ‹ value ›: a tap on an arrow takes the previous or the next value. */
@Composable
private fun GuideStepper(m: X360Metrics, text: String, color: Color, enabled: Boolean, onAdjust: (Int) -> Unit) {
    val step by rememberUpdatedState(onAdjust)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(m.px(6f))) {
        Icon(
            XdIcons.chevL, null,
            Modifier.size(m.px(20f)).pointerInput(enabled) { if (enabled) detectTapGestures { step(-1) } }, tint = color,
        )
        GuideValue(m, text, color)
        Icon(
            XdIcons.chevR, null,
            Modifier.size(m.px(20f)).pointerInput(enabled) { if (enabled) detectTapGestures { step(1) } }, tint = color,
        )
    }
}

/** A flat switch: a square handle at one end of a bar. */
@Composable
private fun GuideSwitch(m: X360Metrics, on: Boolean, selected: Boolean) {
    val bar = if (selected) (if (on) Color.White else Color.Black.copy(alpha = 0.28f)) else (if (on) X360Colors.green else Color(0xFFB4B9B7))
    val handle = if (selected && on) X360Colors.green else Color.White
    Box(
        Modifier.size(m.px(44f), m.px(22f)).background(bar).padding(m.px(3f)),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) { Box(Modifier.size(m.px(16f)).background(handle)) }
}

/** A choice of the chosen row: white when it is the one, a pale square when it is not (a check for the chips that are on). */
@Composable
private fun GuidePill(m: X360Metrics, text: String, on: Boolean, check: Boolean, cursor: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val tap by rememberUpdatedState(onClick)
    Row(
        Modifier.height(m.px(32f)).background(if (on) Color.White else Color.White.copy(alpha = 0.22f))
            .then(if (cursor) Modifier.border(m.px(2f).coerceAtLeast(1.dp), Color.White) else Modifier)
            .pointerInput(enabled) { if (enabled) detectTapGestures { tap() } }
            .padding(horizontal = m.px(12f)),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(m.px(5f)),
    ) {
        if (check && on) Icon(XdIcons.check, null, Modifier.size(m.px(16f)), tint = X360Colors.green)
        Text(text, style = x360Style(m.px(16f).coerceAtLeast(11.dp), FontWeight.SemiBold), color = if (on) X360Colors.green else Color.White, maxLines = 1)
    }
}

/** "this game": the value is the game's own. */
@Composable
private fun GuideTag(m: X360Metrics, selected: Boolean) {
    Box(Modifier.background(if (selected) Color.Black.copy(alpha = 0.22f) else Color(0x1A000000)).padding(horizontal = m.px(6f), vertical = m.px(1f))) {
        Text(
            stringResource(R.string.menu_tag_game), style = x360Style(m.px(12f).coerceAtLeast(9.dp), FontWeight.SemiBold),
            color = if (selected) Color.White else X360Colors.inkSoft, maxLines = 1,
        )
    }
}

/** A group's name, with a hairline running on from it. */
@Composable
private fun GuideGroup(m: X360Metrics, text: String) {
    Row(
        Modifier.fillMaxWidth().padding(start = m.px(14f), end = m.px(14f), top = m.px(10f), bottom = m.px(4f)),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(m.px(10f)),
    ) {
        Text(text.capitalized(), style = x360Style(m.px(15f).coerceAtLeast(10.dp), FontWeight.SemiBold), color = X360Colors.inkSoft, maxLines = 1)
        Box(Modifier.weight(1f).height(1.dp).background(GuideHairline))
    }
}

/** A line of small print under the lines (what a category needs, the build). */
@Composable
internal fun GuideNote(m: X360Metrics, text: String) {
    Text(
        text, style = x360Style(m.px(14f).coerceAtLeast(10.dp)), color = X360Colors.inkSoft,
        modifier = Modifier.fillMaxWidth().padding(horizontal = m.px(14f), vertical = m.px(6f)),
    )
}

/** "Exit the game?" as the Guide's lines: what leaving does, then Cancel and Exit game. */
@Composable
private fun ColumnScope.GuideQuit(m: X360Metrics, state: InGameMenuState, selectedRow: BringIntoViewRequester, onQuitChoice: (Boolean) -> Unit) {
    GuideNote(m, stringResource(R.string.menu_exit_warning))
    GuideLine(
        m, XdIcons.x, stringResource(R.string.menu_cancel), state.selected == 0,
        if (state.selected == 0) Modifier.bringIntoViewRequester(selectedRow) else Modifier,
    ) { onQuitChoice(false) }
    GuideLine(
        m, XdIcons.exit, stringResource(R.string.menu_exit_game), state.selected == 1,
        if (state.selected == 1) Modifier.bringIntoViewRequester(selectedRow) else Modifier, danger = true,
    ) { onQuitChoice(true) }
}

/** The log sessions as the Guide's lines: all of them, each session, and Back. */
@Composable
private fun ColumnScope.GuideLogs(
    m: X360Metrics, state: InGameMenuState, model: InGameMenuModel, selectedRow: BringIntoViewRequester, onLogChoice: (Int) -> Unit,
) {
    GuideNote(m, stringResource(R.string.xd_menu_logs_note))
    val labels = listOf(stringResource(R.string.menu_logs_all)) +
        model.logSessions.map { stringResource(R.string.menu_logs_session, it.label, (it.bytes / 1024).toInt()) } +
        stringResource(R.string.menu_back)
    labels.forEachIndexed { index, label ->
        GuideLine(
            m, if (index == labels.lastIndex) XdIcons.back else XdIcons.share, label, state.selected == index,
            if (state.selected == index) Modifier.bringIntoViewRequester(selectedRow) else Modifier,
        ) { onLogChoice(index) }
    }
}

/**
 * The buttons along the foot. With a controller: A and B (swapped where the menus are), the d-pad to adjust, LB / RB for
 * the categories and Y for the side bar. By touch: Continue, Exit game and the way back to the side bar, to tap.
 */
@Composable
private fun GuideFoot(m: X360Metrics, controller: Boolean, dialog: Boolean, onResume: () -> Unit, onQuit: () -> Unit, onClassic: () -> Unit) {
    val swap = LocalSwapConfirm.current
    Row(
        Modifier.fillMaxWidth().padding(top = m.px(12f)).padding(horizontal = m.px(18f), vertical = m.px(9f)),
        horizontalArrangement = Arrangement.spacedBy(m.px(22f)), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (controller) {
            GuideHint(m, if (swap) "B" else "A", stringResource(R.string.x360_select))
            GuideHint(m, if (swap) "A" else "B", stringResource(if (dialog) R.string.x360_back else R.string.xd_close))
            if (!dialog) {
                Row(horizontalArrangement = Arrangement.spacedBy(m.px(6f)), verticalAlignment = Alignment.CenterVertically) {
                    ButtonGlyph("\u25C0", m.px(26f).coerceAtLeast(18.dp))
                    ButtonGlyph("\u25B6", m.px(26f).coerceAtLeast(18.dp))
                    Text(stringResource(R.string.menu_hint_adjust).capitalized(), style = x360Style(m.px(18f).coerceAtLeast(11.dp)), color = Color.White, maxLines = 1)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(m.px(6f)), verticalAlignment = Alignment.CenterVertically) {
                    for (bumper in listOf("LB", "RB")) Box(
                        Modifier.height(m.px(24f)).clip(RoundedCornerShape(m.px(7f))).background(Color(0xFF8A8F8D)).padding(horizontal = m.px(8f)),
                        contentAlignment = Alignment.Center,
                    ) { Text(bumper, style = x360Style(m.px(14f).coerceAtLeast(10.dp), FontWeight.SemiBold), color = Color.White, maxLines = 1) }
                    Text(stringResource(R.string.x360_guide_tabs).capitalized(), style = x360Style(m.px(18f).coerceAtLeast(11.dp)), color = Color.White, maxLines = 1)
                }
                // The way back to the side bar is a button too, for a tap on a device that has a controller.
                Box(Modifier.pointerInput(Unit) { detectTapGestures { onClassic() } }) {
                    GuideHint(m, "Y", stringResource(R.string.menu_guide_classic))
                }
            }
        } else {
            GuideAction(m, XdIcons.play, X360Colors.green, stringResource(R.string.menu_continue), onResume)
            if (!dialog) {
                GuideAction(m, XdIcons.exit, GuideDanger, stringResource(R.string.menu_exit_game), onQuit)
                GuideAction(m, XdIcons.menu, Color(0xFF8A8F8D), stringResource(R.string.menu_guide_classic), onClassic)
            }
        }
    }
}

/** A foot button to tap: a coloured disc with its glyph, and its name. */
@Composable
internal fun GuideAction(m: X360Metrics, icon: ImageVector, color: Color, label: String, onClick: () -> Unit) {
    val tap by rememberUpdatedState(onClick)
    Row(
        Modifier.pointerInput(Unit) { detectTapGestures { tap() } },
        horizontalArrangement = Arrangement.spacedBy(m.px(8f)), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(m.px(26f)).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(m.px(16f)), tint = Color.White)
        }
        Text(label.capitalized(), style = x360Style(m.px(18f).coerceAtLeast(11.dp)), color = Color.White, maxLines = 1)
    }
}

/** The glyph of a row: what it is about, the category's own where nothing fits better. */
private fun InGameAction.guideIcon(): ImageVector = when (this) {
    InGameAction.DISPLAY_MODE -> XdIcons.monitor
    InGameAction.EXTERNAL_DISPLAY, InGameAction.SECONDARY_DASHBOARD, InGameAction.TV_MARGIN -> XdIcons.tv
    InGameAction.DRIVER_INFO -> XdIcons.chip
    InGameAction.ZEROFG, InGameAction.ZEROFG_MULTIPLIER, InGameAction.WINFG, InGameAction.WINFG_PRESET,
    InGameAction.LSFG, InGameAction.LSFG_MULTIPLIER, InGameAction.LSFG_TARGET -> XdIcons.layers
    InGameAction.IMPORT_LSFG_DLL -> XdIcons.upload
    InGameAction.CLEAR_LSFG_CACHE -> XdIcons.trash
    InGameAction.FPS_LIMIT, InGameAction.SMART_30FPS_LOCK, InGameAction.REFRESH_RATE, InGameAction.SUSTAINED_PERFORMANCE,
    InGameAction.PERFORMANCE_HINTS, InGameAction.UNBUFFERED_INPUT -> XdIcons.bolt
    InGameAction.BACKGROUND_POLICY, InGameAction.PAUSE_ON_OPEN -> XdIcons.pause
    InGameAction.SMOOTH_SHADERS, InGameAction.MSAA_4X_AS_2X, InGameAction.CUTOUT_TRANSPARENCY, InGameAction.SHADING_RATE -> XdIcons.sliders
    InGameAction.PERFORMANCE_HUD, InGameAction.HUD_LAYOUT, InGameAction.HUD_STYLE, InGameAction.HUD_METRICS,
    InGameAction.HUD_POSITION, InGameAction.HUD_LOOK, InGameAction.HUD_SIZE, InGameAction.HUD_OPACITY -> XdIcons.hud
    InGameAction.HUD_COLORS -> XdIcons.palette
    InGameAction.TOUCH_CONTROLS, InGameAction.CONTROL_STYLE, InGameAction.ADAPTIVE_STICKS,
    InGameAction.TOUCH_CAMERA, InGameAction.EDIT_TOUCH_LAYOUT -> XdIcons.hand
    InGameAction.SPLIT_SCREEN -> XdIcons.split
    InGameAction.CONTROLLER_RUMBLE -> XdIcons.vibrate
    InGameAction.KEY_MAPPING -> XdIcons.keyboard
    InGameAction.PHONE_CONTROLLERS -> XdIcons.phone
    InGameAction.GYRO_CAMERA, InGameAction.GYRO_AIM, InGameAction.GYRO_SENSITIVITY, InGameAction.GYRO_CALIBRATE -> XdIcons.rotate
    InGameAction.VOLUME -> XdIcons.speaker
    InGameAction.MUTE -> XdIcons.mute
    InGameAction.AUTO_SAVE, InGameAction.SAVE_STATES -> XdIcons.save
    InGameAction.MULTIPLAYER_P2P -> XdIcons.wifi
    InGameAction.UNDO_SESSION -> XdIcons.restart
    InGameAction.MAKE_GLOBAL -> XdIcons.globe
    InGameAction.MARK_SCENE -> XdIcons.flag
    InGameAction.SHARE_LOGS -> XdIcons.share
    InGameAction.SCREENSHOT -> XdIcons.image
    InGameAction.CAPTURE_FRAME -> XdIcons.scene
    InGameAction.RESUME -> XdIcons.play
    InGameAction.QUIT -> XdIcons.exit
    InGameAction.MORE_OPTIONS -> XdIcons.more
    else -> XdIcons.image
}
