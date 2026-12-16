@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package xendroid.compose.ui.ingame

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import java.text.DateFormat
import java.util.Date
import xendroid.compose.R
import xendroid.compose.savestate.SaveStateBanner
import xendroid.compose.savestate.SaveStateBusyKind
import xendroid.compose.savestate.SaveStateConfirmKind
import xendroid.compose.savestate.SaveStateOpStatus
import xendroid.compose.savestate.SaveStateRepository
import xendroid.compose.savestate.SaveStateSlot
import xendroid.compose.savestate.SaveStateStatusMapper
import xendroid.compose.savestate.SaveStatesSection
import xendroid.compose.savestate.SaveStatesUiState
import xendroid.compose.ui.design.LocalSwapConfirm
import xendroid.compose.ui.design.XdIcons
import xendroid.compose.ui.x360.GuideCorner
import xendroid.compose.ui.x360.GuideHint
import xendroid.compose.ui.x360.GuidePaper
import xendroid.compose.ui.x360.GuideSpine
import xendroid.compose.ui.x360.GuideStrips
import xendroid.compose.ui.x360.LocalX360Sound
import xendroid.compose.ui.x360.X360Sound
import xendroid.compose.ui.x360.GuideVerticalText
import xendroid.compose.ui.x360.X360Colors
import xendroid.compose.ui.x360.X360Gamerpic
import xendroid.compose.ui.x360.X360Metrics
import xendroid.compose.ui.x360.capitalized
import xendroid.compose.ui.x360.rememberClockText
import xendroid.compose.ui.x360.x360Style

internal val SlotAmber = Color(0xFFC98A00)

/**
 * The save states screen drawn as the console's Guide (the Xbox 360 Experience's skin): the same blade as the
 * in-game Guide (the game at the top left, the picture frame in the middle, the ring, battery and time at the right),
 * with the slots as its lines on the light column, the chosen one in green, and the buttons along the foot. Like
 * [InGameGuide] it is another way to draw the same screen, not another screen: it shows [SaveStatesUiState] and calls
 * the handlers [SaveStatesOverlay] does, and the host drives it with the same keys. The slots are one column, so
 * up and down move down the list. The two sections are two blades, as the Guide's categories are: Save states, where a
 * state is made or deleted, and Load states, where one is loaded; the one that is not open stands at its side as a grey
 * strip, a tap on it (or LB / RB, or ← →) turns to it.
 */
@Composable
internal fun SaveStatesGuide(
    state: SaveStatesUiState,
    controller: Boolean,
    player: Any?,
    onSelectSlot: (Int) -> Unit,
    onSection: (SaveStatesSection) -> Unit,
    onSave: () -> Unit,
    onLoad: () -> Unit,
    onAskDelete: () -> Unit,
    onCancelConfirm: () -> Unit,
    onConfirm: () -> Unit,
    onClose: () -> Unit,
    onColumnsChanged: (Int) -> Unit,
) {
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            // Nothing under the screen takes a tap while it is up, and a tap beside the blade closes it.
            .pointerInput(state.isBusy) { detectTapGestures { if (!state.isBusy) onClose() } },
    ) {
        val m = remember(maxWidth, maxHeight) { X360Metrics.of(maxWidth, maxHeight) }
        LaunchedEffect(Unit) { onColumnsChanged(1) }
        val refW = if (m.portrait) 720f else 1280f
        val panelW = if (m.portrait) 680f else 720f
        val slotH = 68f
        val bodyH = 6 * slotH + 20f
        val scroll = rememberScrollState()
        val selectedRow = remember { BringIntoViewRequester() }
        LaunchedEffect(state.selectedSlot, state.slots.size) {
            if (state.slots.isNotEmpty()) {
                withFrameNanos { }
                selectedRow.bringIntoView()
            }
        }
        val question = state.confirm.takeIf { !state.isBusy }
        val confirming = question != null
        val loading = state.section == SaveStatesSection.LOAD
        // The Guide's sounds as the cursor moves from one slot to the next and as a question (replace, delete) comes and goes
        // (not as the blade arrives or the slots load in; the turn to the other blade sounds in the host).
        val sound = LocalX360Sound.current
        val seen = remember { intArrayOf(-1, 0) }
        LaunchedEffect(state.selectedSlot, confirming) {
            val wasSlot = seen[0]
            val wasConfirming = seen[1] == 1
            seen[0] = state.selectedSlot
            seen[1] = if (confirming) 1 else 0
            when {
                wasSlot < 0 -> {}
                confirming != wasConfirming -> sound(if (confirming) X360Sound.SELECT else X360Sound.BACK)
                wasSlot != state.selectedSlot -> sound(X360Sound.MOVE_SETTINGS)
            }
        }
        val heading = if (question != null) stringResource(question.kind.titleRes(), slotLabel(question.slotIndex))
        else stringResource(state.section.titleRes())
        // The blade that is not open is a grey strip at its side (Load states after Save states, Save states before Load
        // states), none while a question is up: that is not a blade to turn to.
        val before = if (confirming) emptyList() else SaveStatesSection.entries.filter { it.ordinal < state.section.ordinal }
        val after = if (confirming) emptyList() else SaveStatesSection.entries.filter { it.ordinal > state.section.ordinal }
        val beforeLabels = before.map { stringResource(it.titleRes()) }
        val afterLabels = after.map { stringResource(it.titleRes()) }

        Column(
            Modifier
                .offset(m.canvasX + m.px((refW - panelW) / 2f), m.canvasY + m.px(if (m.portrait) 200f else 46f))
                .width(m.px(panelW))
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            SaveGuideHead(m, state, player)
            if (!confirming) SaveGuideBanner(m, state)
            Box(Modifier.fillMaxWidth().height(m.px(bodyH))) {
                Row(Modifier.fillMaxSize()) {
                    GuideStrips(m, beforeLabels) { onSection(before[it]) }
                    Row(
                        Modifier.weight(1f).fillMaxHeight().background(GuidePaper)
                            .drawWithContent {
                                drawContent()
                                val max = scroll.maxValue
                                if (max in 1 until Int.MAX_VALUE) {
                                    val h = size.height
                                    val bar = (h * h / (h + max)).coerceAtLeast(24.dp.toPx())
                                    val y = (h - bar) * (scroll.value.toFloat() / max)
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
                            Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                                if (question != null) {
                                    val delete = question.kind == SaveStateConfirmKind.DELETE
                                    GuideNote(m, stringResource(question.kind.bodyRes()))
                                    GuideLine(m, XdIcons.x, stringResource(R.string.menu_cancel), state.confirmButton == 0, Modifier) { onCancelConfirm() }
                                    GuideLine(
                                        m, if (delete) XdIcons.trash else XdIcons.save, stringResource(question.kind.actionRes()),
                                        state.confirmButton == 1, Modifier, danger = delete,
                                    ) { onConfirm() }
                                } else {
                                    state.slots.forEachIndexed { index, slot ->
                                        val selected = index == state.selectedSlot
                                        SlotLine(
                                            m, slot, selected, enabled = !state.isBusy,
                                            // Where a state is loaded, a slot with nothing to load is dimmed.
                                            dim = loading && !slot.loadable,
                                            modifier = if (selected) Modifier.bringIntoViewRequester(selectedRow) else Modifier,
                                        ) { onSelectSlot(index) }
                                    }
                                }
                            }
                        }
                    }
                    GuideStrips(m, afterLabels) { onSection(after[it]) }
                }
                state.busy?.let { busy -> SaveGuideBusy(m, busy.kind) }
            }
            SaveGuideFoot(m, state, controller, confirming, onSave, onLoad, onSection, onAskDelete, onClose)
        }
    }
}

@Composable
internal fun slotLabel(index: Int): String =
    if (index == SaveStateRepository.QUICK_SLOT_INDEX) stringResource(R.string.savestate_slot_quick)
    else stringResource(R.string.savestate_slot_numbered, index)

/** The section's name: the blade's, the tab's and the page's heading. */
@StringRes
internal fun SaveStatesSection.titleRes(): Int =
    if (this == SaveStatesSection.SAVE) R.string.savestate_title else R.string.savestate_load_title

/** The question's heading (it takes the slot's name). */
@StringRes
internal fun SaveStateConfirmKind.titleRes(): Int =
    if (this == SaveStateConfirmKind.REPLACE) R.string.savestate_replace_title else R.string.savestate_delete_title

/** What the question says will happen. */
@StringRes
internal fun SaveStateConfirmKind.bodyRes(): Int =
    if (this == SaveStateConfirmKind.REPLACE) R.string.savestate_replace_body else R.string.savestate_delete_body

/** The button that says yes to it. */
@StringRes
internal fun SaveStateConfirmKind.actionRes(): Int =
    if (this == SaveStateConfirmKind.REPLACE) R.string.savestate_action_replace else R.string.savestate_action_delete

/** The top of the blade: the game at the left, the picture frame in the middle, the ring, battery and time at the right. */
@Composable
private fun SaveGuideHead(m: X360Metrics, state: SaveStatesUiState, player: Any?) {
    val shade = Shadow(Color.Black.copy(alpha = 0.6f), Offset(0f, 2f), 4f)
    Box(Modifier.fillMaxWidth().height(m.px(64f)).padding(bottom = m.px(8f))) {
        Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(0.4f)) {
            Text(
                state.gameName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.app_name),
                style = x360Style(m.px(22f).coerceAtLeast(13.dp), FontWeight.SemiBold).copy(shadow = shade),
                color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            state.titleId?.takeIf { it.isNotBlank() }?.let {
                Text(
                    it, style = x360Style(m.px(15f).coerceAtLeast(10.dp)).copy(shadow = shade),
                    color = Color.White.copy(alpha = 0.78f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // The player's picture, as in the in-game Guide (the default gamerpic when they have none).
        X360Gamerpic(
            player,
            Modifier.align(Alignment.Center).size(m.px(52f)).border(m.px(2f).coerceAtLeast(1.dp), Color.White),
        )
        GuideCorner(m, rememberClockText(), Modifier.align(Alignment.CenterEnd))
    }
}

/** What the save said (it did, or it could not), or why saving is not possible now, as a coloured line under the head. */
@Composable
private fun SaveGuideBanner(m: X360Metrics, state: SaveStatesUiState) {
    val guard = state.canSaveStatus != SaveStateOpStatus.OK && state.busy?.kind != SaveStateBusyKind.REFRESHING
    val banner: SaveStateBanner? = state.banner
    if (!guard && banner == null) return
    val (color, icon, text) = when {
        banner != null -> Triple(
            if (banner.isError) GuideDanger else X360Colors.green,
            if (banner.isError) XdIcons.alert else XdIcons.checkCircle,
            if (banner.arg != null) stringResource(banner.messageRes, banner.arg) else stringResource(banner.messageRes),
        )
        else -> Triple(SlotAmber, XdIcons.warn, stringResource(SaveStateStatusMapper.errorMessageRes(state.canSaveStatus)))
    }
    Row(
        Modifier.fillMaxWidth().padding(bottom = m.px(6f)).background(color).padding(horizontal = m.px(12f), vertical = m.px(6f)),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(m.px(10f)),
    ) {
        Icon(icon, null, Modifier.size(m.px(20f)), tint = Color.White)
        Text(text, style = x360Style(m.px(16f).coerceAtLeast(10.dp)), color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** One slot as a line of the Guide: its picture, its name and when it was made at the left, how the file stands at the right. */
@Composable
private fun SlotLine(
    m: X360Metrics,
    slot: SaveStateSlot,
    selected: Boolean,
    enabled: Boolean,
    dim: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val ink = if (selected) Color.White else X360Colors.ink
    val soft = if (selected) Color.White.copy(alpha = 0.9f) else X360Colors.inkSoft
    val tap by rememberUpdatedState(onClick)
    Row(
        modifier.fillMaxWidth().height(m.px(68f)).alpha(if (dim) 0.5f else 1f)
            .background(if (selected) X360Colors.green else Color.Transparent)
            .then(if (selected) Modifier else Modifier.drawWithContent {
                drawContent()
                drawLine(GuideHairline, Offset(0f, size.height - 1f), Offset(size.width, size.height - 1f), 1f)
            })
            .pointerInput(enabled) { if (enabled) detectTapGestures { tap() } }
            .padding(horizontal = m.px(14f), vertical = m.px(7f)),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(m.px(14f)),
    ) {
        Box(
            Modifier.height(m.px(54f)).width(m.px(96f))
                .background(if (slot.exists) Color(0xFF2B2F2E) else Color(0x22000000))
                .border(1.dp, if (selected) Color.White.copy(alpha = 0.85f) else Color(0x33000000)),
            contentAlignment = Alignment.Center,
        ) {
            if (slot.hasThumbnail) {
                val ctx = LocalContext.current
                val request = remember(slot.thumbnailFile.absolutePath, slot.thumbnailLastModifiedMs) {
                    ImageRequest.Builder(ctx)
                        .data(slot.thumbnailFile)
                        .memoryCacheKey("${slot.thumbnailFile.absolutePath}:${slot.thumbnailLastModifiedMs}")
                        .diskCachePolicy(CachePolicy.DISABLED)
                        .crossfade(false)
                        .build()
                }
                AsyncImage(request, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Icon(XdIcons.image, null, Modifier.size(m.px(22f)), tint = if (slot.exists) Color.White.copy(alpha = 0.6f) else Color(0x44000000))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                slotLabel(slot.index).capitalized(),
                style = x360Style(m.px(20f).coerceAtLeast(12.dp), if (selected) FontWeight.SemiBold else FontWeight.Normal),
                color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(slotFooter(slot), style = x360Style(m.px(15f).coerceAtLeast(10.dp)), color = soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        SlotBadge(m, slot, selected)
    }
}

@Composable
internal fun slotFooter(slot: SaveStateSlot): String {
    if (!slot.exists) return stringResource(R.string.savestate_empty)
    val timestamp = remember(slot.effectiveTimestampMs) {
        if (slot.effectiveTimestampMs > 0L) {
            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(slot.effectiveTimestampMs))
        } else null
    }
    val size = remember(slot.fileSizeBytes) { SaveStateRepository.formatSlotSize(slot.fileSizeBytes) }
    return if (timestamp != null) stringResource(R.string.savestate_meta_line, timestamp, size) else size
}

/** How the file stands (a damaged one, one for another game, one that loads from a cold start or only in the session), as a tag at the right. */
@Composable
private fun SlotBadge(m: X360Metrics, slot: SaveStateSlot, selected: Boolean) {
    val meta = slot.metadata
    val (label, color) = when {
        slot.corruptHeader -> stringResource(R.string.savestate_badge_corrupt) to GuideDanger
        slot.titleMismatch -> stringResource(R.string.savestate_badge_wrong_game) to GuideDanger
        meta?.relocatableJitStacks == true -> stringResource(R.string.savestate_badge_cold_ok, meta.formatVersion) to X360Colors.green
        meta != null -> stringResource(R.string.savestate_badge_session_only, meta.formatVersion) to SlotAmber
        else -> return
    }
    // On the green line a green tag would vanish, so it is outlined in white instead.
    val fill = if (selected && color == X360Colors.green) Color.Black.copy(alpha = 0.28f) else color
    Box(Modifier.background(fill).padding(horizontal = m.px(8f), vertical = m.px(3f))) {
        Text(label, style = x360Style(m.px(13f).coerceAtLeast(9.dp), FontWeight.SemiBold), color = Color.White, maxLines = 1)
    }
}

/** A box over the list while a save, a load or a delete is under way. */
@Composable
private fun SaveGuideBusy(m: X360Metrics, kind: SaveStateBusyKind) {
    val label = when (kind) {
        SaveStateBusyKind.REFRESHING -> R.string.savestate_busy_refreshing
        SaveStateBusyKind.SAVING -> R.string.savestate_busy_saving
        SaveStateBusyKind.LOADING -> R.string.savestate_busy_loading
        SaveStateBusyKind.UNDOING -> R.string.savestate_busy_undoing
        SaveStateBusyKind.DELETING -> R.string.savestate_busy_deleting
    }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.background(GuidePaper).border(m.px(2f).coerceAtLeast(1.dp), X360Colors.green).padding(horizontal = m.px(22f), vertical = m.px(14f)),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(m.px(14f)),
        ) {
            CircularProgressIndicator(Modifier.size(m.px(26f)), color = X360Colors.green, strokeWidth = 3.dp)
            Text(stringResource(label).capitalized(), style = x360Style(m.px(20f).coerceAtLeast(12.dp), FontWeight.SemiBold), color = X360Colors.ink, maxLines = 1)
        }
    }
}

/**
 * The buttons along the foot: as hints on a controller, as round buttons on a touch screen. Where a state is saved: save and
 * delete; where one is loaded: load; and LB / RB for the other blade.
 */
@Composable
private fun SaveGuideFoot(
    m: X360Metrics,
    state: SaveStatesUiState,
    controller: Boolean,
    confirming: Boolean,
    onSave: () -> Unit,
    onLoad: () -> Unit,
    onSection: (SaveStatesSection) -> Unit,
    onAskDelete: () -> Unit,
    onClose: () -> Unit,
) {
    val swap = LocalSwapConfirm.current
    val confirm = if (swap) "B" else "A"
    val back = if (swap) "A" else "B"
    val loading = state.section == SaveStatesSection.LOAD
    val other = if (loading) SaveStatesSection.SAVE else SaveStatesSection.LOAD
    Row(
        Modifier.fillMaxWidth().padding(top = m.px(12f)).padding(horizontal = m.px(18f), vertical = m.px(9f)),
        horizontalArrangement = Arrangement.spacedBy(m.px(22f)), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (confirming) {
            GuideHint(m, confirm, stringResource(R.string.x360_select))
            GuideHint(m, back, stringResource(R.string.x360_back))
        } else if (controller) {
            if (loading) {
                if (state.canLoadSelected) TapHint(m, confirm, stringResource(R.string.savestate_hint_load), onLoad)
            } else {
                if (state.canSaveSelected) TapHint(m, confirm, stringResource(R.string.savestate_hint_save), onSave)
                if (state.canDeleteSelected) TapHint(m, "X", stringResource(R.string.savestate_hint_delete), onAskDelete)
            }
            TapHint(m, "LB/RB", stringResource(R.string.x360_guide_tabs)) { onSection(other) }
            TapHint(m, back, stringResource(R.string.xd_hint_back), onClose)
        } else {
            if (loading) {
                if (state.canLoadSelected) GuideAction(m, XdIcons.play, X360Colors.green, stringResource(R.string.savestate_action_load), onLoad)
            } else {
                if (state.canSaveSelected) GuideAction(m, XdIcons.save, X360Colors.green, stringResource(R.string.savestate_action_save), onSave)
                if (state.canDeleteSelected) GuideAction(m, XdIcons.trash, GuideDanger, stringResource(R.string.savestate_action_delete), onAskDelete)
            }
            GuideAction(m, XdIcons.x, Color(0xFF8A8F8D), stringResource(R.string.xd_close), onClose)
        }
    }
}

/** A button hint the finger can press as well; the shoulder buttons ("LB", "RB" or "LB/RB") are grey bars, not coloured discs. */
@Composable
private fun TapHint(m: X360Metrics, glyph: String, label: String, onClick: () -> Unit) {
    val tap by rememberUpdatedState(onClick)
    val bumpers = glyph.split('/').takeIf { parts -> parts.all { it == "LB" || it == "RB" } }
    Box(Modifier.pointerInput(Unit) { detectTapGestures { tap() } }) {
        if (bumpers != null) Row(
            horizontalArrangement = Arrangement.spacedBy(m.px(8f)), verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(m.px(6f)), verticalAlignment = Alignment.CenterVertically) {
                for (bumper in bumpers) Box(
                    Modifier.height(m.px(24f)).background(Color(0xFF8A8F8D), RoundedCornerShape(m.px(7f))).padding(horizontal = m.px(8f)),
                    contentAlignment = Alignment.Center,
                ) { Text(bumper, style = x360Style(m.px(14f).coerceAtLeast(10.dp), FontWeight.SemiBold), color = Color.White, maxLines = 1) }
            }
            Text(label.capitalized(), style = x360Style(m.px(18f).coerceAtLeast(11.dp)), color = Color.White, maxLines = 1)
        } else GuideHint(m, glyph, label)
    }
}
