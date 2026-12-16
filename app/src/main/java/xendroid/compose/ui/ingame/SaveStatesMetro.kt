@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package xendroid.compose.ui.ingame

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import xendroid.compose.R
import xendroid.compose.savestate.SaveStateBanner
import xendroid.compose.savestate.SaveStateBusyKind
import xendroid.compose.savestate.SaveStateConfirm
import xendroid.compose.savestate.SaveStateConfirmKind
import xendroid.compose.savestate.SaveStateOpStatus
import xendroid.compose.savestate.SaveStateSlot
import xendroid.compose.savestate.SaveStateStatusMapper
import xendroid.compose.savestate.SaveStatesSection
import xendroid.compose.savestate.SaveStatesUiState
import xendroid.compose.ui.design.CHints
import xendroid.compose.ui.design.LocalSwapConfirm
import xendroid.compose.ui.design.Xd
import xendroid.compose.ui.design.XdHint
import xendroid.compose.ui.design.XdIcons
import xendroid.compose.ui.design.XdMetroPanelColors
import xendroid.compose.ui.design.XdText
import xendroid.compose.ui.design.part
import xendroid.compose.ui.design.xdHeading
import xendroid.compose.ui.design.xdRound
import xendroid.compose.ui.panel.GuestPanelOption

/**
 * The save states screen drawn as the Xbox 360 Experience's side bar ([InGameMenu]'s own layout): the same panel
 * from the left edge, the charcoal band with the game and its figures, the green rule, the white list at the left
 * (here the two sections, Save states and Load states, as its tabs) and the grey pane with the slots as lighter boxes,
 * the chosen one framed. It shows [SaveStatesUiState] and calls the handlers [SaveStatesOverlay] does; the host drives it
 * with the same keys (LB / RB or ← → turn to the other section), and the slots are one column, so up and down move down
 * the list.
 */
@Composable
internal fun SaveStatesMetro(
    state: SaveStatesUiState,
    menu: InGameMenuModel?,
    controller: Boolean,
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
    val model = menu ?: InGameMenuModel(gameName = state.gameName)
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f))
            // A tap beside the panel closes it (not while a save, a load or a delete is under way).
            .pointerInput(state.isBusy) { detectTapGestures { if (!state.isBusy) onClose() } },
    ) {
        val portrait = maxHeight > maxWidth
        val short = maxHeight < 400.dp
        val roomy = maxHeight >= 460.dp
        val question = state.confirm.takeIf { !state.isBusy }
        val confirming = question != null
        LaunchedEffect(Unit) { onColumnsChanged(1) }
        val scroll = remember(confirming) { ScrollState(0) }
        val selectedRow = remember { BringIntoViewRequester() }
        LaunchedEffect(state.selectedSlot, state.slots.size, confirming) {
            if (state.slots.isNotEmpty() && !confirming) {
                withFrameNanos { }
                selectedRow.bringIntoView()
            }
        }
        val placed = if (portrait) Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.8f)
        else Modifier.align(Alignment.CenterStart).width(minOf(maxWidth * 0.62f, if (controller) 540.dp else 520.dp)).fillMaxHeight()
        XdMetroPanelColors {
            val c = Xd.colors
            Column(
                placed.pointerInput(Unit) { detectTapGestures { } }
                    .shadow(22.dp, RectangleShape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
                    .background(MenuLight),
            ) {
                XdMetroPanelColors(grey = true) {
                    Column(
                        Modifier.fillMaxWidth().background(MenuBand)
                            .windowInsetsPadding(WindowInsets.safeDrawing.part(top = !portrait, start = true)),
                    ) {
                        MetroHead(model, controller, compactActions = false, short = short, onClose = onClose, onQuit = {}, onChanges = {})
                        if (model.status.isNotEmpty() && !confirming && roomy) MetroStatus(model.status)
                    }
                }
                Box(Modifier.fillMaxWidth().height(2.dp).background(c.acc))
                Column(Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.part(bottom = true, start = true))) {
                    val body = Modifier.weight(1f).fillMaxWidth()
                    if (portrait) Column(body) {
                        MetroSaveTabs(state, confirming, onSection)
                        MetroSavePane(state, question, short, scroll, selectedRow, Modifier.weight(1f).fillMaxWidth(),
                            onSelectSlot, onCancelConfirm, onConfirm)
                    } else Row(body) {
                        MetroSaveRail(state, confirming, short, onSection)
                        MetroSavePane(state, question, short, scroll, selectedRow, Modifier.weight(1f).fillMaxHeight(),
                            onSelectSlot, onCancelConfirm, onConfirm)
                    }
                    if (controller) {
                        val swap = LocalSwapConfirm.current
                        val confirmGlyph = if (swap) "B" else "A"
                        val back = if (swap) "A" else "B"
                        val loading = state.section == SaveStatesSection.LOAD
                        val other = if (loading) SaveStatesSection.SAVE else SaveStatesSection.LOAD
                        val hints = buildList {
                            if (confirming) {
                                add(XdHint(confirmGlyph, stringResource(R.string.xd_hint_select)))
                                add(XdHint(back, stringResource(R.string.xd_hint_back), onCancelConfirm))
                            } else {
                                if (loading) {
                                    if (state.canLoadSelected) add(XdHint(confirmGlyph, stringResource(R.string.savestate_hint_load), onLoad))
                                } else {
                                    if (state.canSaveSelected) add(XdHint(confirmGlyph, stringResource(R.string.savestate_hint_save), onSave))
                                    if (state.canDeleteSelected) add(XdHint("X", stringResource(R.string.savestate_hint_delete), onAskDelete))
                                }
                                add(XdHint("LB/RB", stringResource(R.string.xd_hint_tabs)) { onSection(other) })
                                add(XdHint(back, stringResource(R.string.xd_hint_back), onClose))
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(MenuRule))
                        CHints(hints, Modifier.padding(horizontal = 14.dp), scrim = false, height = 30.dp)
                    }
                }
            }
        }
    }
}

/** A section's glyph on its tab. */
private fun SaveStatesSection.icon(): ImageVector = if (this == SaveStatesSection.SAVE) XdIcons.save else XdIcons.play

/** Landscape: the two sections as the side bar's list is laid out, the open one filled green. */
@Composable
private fun MetroSaveRail(state: SaveStatesUiState, confirming: Boolean, short: Boolean, onSection: (SaveStatesSection) -> Unit) {
    val c = Xd.colors
    Column(
        Modifier.width(if (short) 136.dp else 156.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for (section in SaveStatesSection.entries) {
            val selected = section == state.section
            Row(
                // A longer name (in another language) wraps to a second line instead of being cut off.
                Modifier.fillMaxWidth().heightIn(min = if (short) 38.dp else 44.dp).metroTabFill(selected)
                    .clickable(enabled = !confirming && !state.isBusy, role = Role.Tab) { onSection(section) }
                    .semantics { this.selected = selected }.padding(horizontal = 14.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                Icon(section.icon(), null, Modifier.size(20.dp), tint = if (selected) c.onAcc else c.fg3)
                Text(xdHeading(stringResource(section.titleRes())),
                    style = XdText.label.copy(fontSize = 15.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                    color = if (selected) c.onAcc else c.fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Portrait: the same as a row of square tabs along the top. */
@Composable
private fun MetroSaveTabs(state: SaveStatesUiState, confirming: Boolean, onSection: (SaveStatesSection) -> Unit) {
    val c = Xd.colors
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for (section in SaveStatesSection.entries) {
            val selected = section == state.section
            Row(
                Modifier.height(40.dp).metroTabFill(selected)
                    .clickable(enabled = !confirming && !state.isBusy, role = Role.Tab) { onSection(section) }
                    .semantics { this.selected = selected }.padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(section.icon(), null, Modifier.size(18.dp), tint = if (selected) c.onAcc else c.fg3)
                Text(xdHeading(stringResource(section.titleRes())),
                    style = XdText.label.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                    color = if (selected) c.onAcc else c.fg, maxLines = 1)
            }
        }
    }
}

/** The grey pane: the section's name big and light, what the save said, then the slots as lighter grey boxes. */
@Composable
private fun MetroSavePane(
    state: SaveStatesUiState,
    question: SaveStateConfirm?,
    short: Boolean,
    scroll: ScrollState,
    selectedRow: BringIntoViewRequester,
    modifier: Modifier,
    onSelectSlot: (Int) -> Unit,
    onCancelConfirm: () -> Unit,
    onConfirm: () -> Unit,
) {
    XdMetroPanelColors(grey = true) {
        val g = Xd.colors
        val loading = state.section == SaveStatesSection.LOAD
        Box(
            modifier.background(MenuPane)
                // A slim scroll bar down the right edge when the slots run past the pane.
                .drawWithContent {
                    drawContent()
                    val max = scroll.maxValue
                    if (max in 1 until Int.MAX_VALUE) {
                        val h = size.height
                        val bar = (h * h / (h + max)).coerceAtLeast(24.dp.toPx())
                        val y = (h - bar) * (scroll.value.toFloat() / max)
                        drawRect(Color.White.copy(alpha = 0.3f), Offset(size.width - 4.dp.toPx(), y), Size(2.dp.toPx(), bar))
                    }
                },
        ) {
            Column(Modifier.fillMaxSize().padding(horizontal = 12.dp).padding(top = 6.dp)) {
                if (!short) Text(xdHeading(stringResource(state.section.titleRes())), style = XdText.h2.copy(fontSize = 20.sp, fontWeight = FontWeight.Light),
                    color = g.fg, maxLines = 1, modifier = Modifier.padding(start = 2.dp, bottom = 6.dp))
                if (question == null) MetroSaveBanner(state)
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (question != null) {
                        Text(stringResource(question.kind.titleRes(), slotLabel(question.slotIndex)), style = XdText.h2, color = g.fg,
                            modifier = Modifier.padding(top = 8.dp))
                        Text(stringResource(question.kind.bodyRes()), style = XdText.bodySm, color = g.fg2)
                        GuestPanelOption(
                            label = stringResource(R.string.menu_cancel), selected = state.confirmButton == 0, onClick = onCancelConfirm,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        GuestPanelOption(
                            label = stringResource(question.kind.actionRes()), selected = state.confirmButton == 1,
                            onClick = onConfirm, danger = question.kind == SaveStateConfirmKind.DELETE,
                        )
                    } else {
                        state.slots.forEachIndexed { index, slot ->
                            val selected = index == state.selectedSlot
                            MetroSlotCard(
                                slot, selected, enabled = !state.isBusy,
                                // Where a state is loaded, a slot with nothing to load is dimmed.
                                dim = loading && !slot.loadable,
                                modifier = if (selected) Modifier.bringIntoViewRequester(selectedRow) else Modifier,
                            ) { onSelectSlot(index) }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
            state.busy?.let { MetroSaveBusy(it.kind) }
        }
    }
}

/** What the save said (it did, or it could not), or why saving is not possible now, as a coloured band over the slots. */
@Composable
private fun MetroSaveBanner(state: SaveStatesUiState) {
    val guard = state.canSaveStatus != SaveStateOpStatus.OK && state.busy?.kind != SaveStateBusyKind.REFRESHING
    val banner: SaveStateBanner? = state.banner
    if (!guard && banner == null) return
    val c = Xd.colors
    val (color, icon, text) = when {
        banner != null -> Triple(
            if (banner.isError) GuideDanger else c.acc,
            if (banner.isError) XdIcons.alert else XdIcons.checkCircle,
            if (banner.arg != null) stringResource(banner.messageRes, banner.arg) else stringResource(banner.messageRes),
        )
        else -> Triple(SlotAmber, XdIcons.warn, stringResource(SaveStateStatusMapper.errorMessageRes(state.canSaveStatus)))
    }
    Row(
        Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(xdRound(8.dp)).background(color).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = Color.White)
        Text(text, style = XdText.small, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** One slot as a box of the pane: its picture, its name and when it was made, how the file stands at the right; framed while chosen. */
@Composable
private fun MetroSlotCard(slot: SaveStateSlot, selected: Boolean, enabled: Boolean, dim: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Xd.colors
    val shape = xdRound(12.dp)
    // The highlight eases onto the slot the controller moves to (and off the one it leaves), as the menu's rows do.
    val pick by animateFloatAsState(if (selected) 1f else 0f, tween(durationMillis = 110), label = "slotCard")
    val lit = c.acc.copy(alpha = 0.4f).compositeOver(c.solid(c.s1))
    Row(
        modifier.fillMaxWidth().heightIn(min = 62.dp).alpha(if (dim) 0.5f else 1f)
            .semantics(mergeDescendants = true) { this.selected = selected }
            .clip(shape)
            .background(lerp(c.s1, lit, pick))
            .then(if (pick > 0.01f) Modifier.border(2.dp, c.fg.copy(alpha = pick), shape) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(82.dp, 46.dp).clip(xdRound(6.dp))
                .background(if (slot.exists) Color(0xFF1E2120) else Color.Black.copy(alpha = 0.22f)),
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
                Icon(XdIcons.image, null, Modifier.size(18.dp), tint = c.fg3)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(slotLabel(slot.index), style = XdText.label.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = c.fg,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(slotFooter(slot), style = XdText.small, color = c.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        MetroSlotTag(slot)
    }
}

/** How the file stands (a damaged one, one for another game, one that loads from a cold start or only in the session), as a tag at the right. */
@Composable
private fun MetroSlotTag(slot: SaveStateSlot) {
    val meta = slot.metadata
    val (label, color) = when {
        slot.corruptHeader -> stringResource(R.string.savestate_badge_corrupt) to Color(0xFFFF7A6E)
        slot.titleMismatch -> stringResource(R.string.savestate_badge_wrong_game) to Color(0xFFFF7A6E)
        meta?.relocatableJitStacks == true -> stringResource(R.string.savestate_badge_cold_ok, meta.formatVersion) to MenuGreen
        meta != null -> stringResource(R.string.savestate_badge_session_only, meta.formatVersion) to Color(0xFFE6B13A)
        else -> return
    }
    Box(Modifier.clip(xdRound(6.dp)).background(Color.Black.copy(alpha = 0.28f)).padding(horizontal = 7.dp, vertical = 3.dp)) {
        Text(label, style = XdText.labelSm, color = color, maxLines = 1)
    }
}

/** A box over the slots while a save, a load or a delete is under way. */
@Composable
private fun MetroSaveBusy(kind: SaveStateBusyKind) {
    val c = Xd.colors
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
            Modifier.clip(xdRound(12.dp)).background(c.solid(c.s1)).padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(Modifier.size(22.dp), color = c.acc, strokeWidth = 3.dp)
            Text(stringResource(label), style = XdText.label.copy(fontSize = 15.sp), color = c.fg, maxLines = 1)
        }
    }
}
