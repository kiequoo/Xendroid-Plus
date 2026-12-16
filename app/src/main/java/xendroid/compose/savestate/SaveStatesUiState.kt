package xendroid.compose.savestate

import androidx.annotation.StringRes

enum class SaveStateBusyKind { REFRESHING, SAVING, LOADING, UNDOING, DELETING }

data class SaveStateBusyOp(
    val kind: SaveStateBusyKind,
    val slotIndex: Int? = null,
)

data class SaveStateBanner(
    @StringRes val messageRes: Int,
    val arg: String? = null,
    val isError: Boolean,
)

/** The save states screen's two sections: where a state is made (or deleted), and where one is loaded. */
enum class SaveStatesSection { SAVE, LOAD }

/** What the confirmation box asks: to write over the state that is in the slot, or to delete it. */
enum class SaveStateConfirmKind { REPLACE, DELETE }

/** The question that is up for [slotIndex]; nothing is done to the slot until it is answered. */
data class SaveStateConfirm(val kind: SaveStateConfirmKind, val slotIndex: Int)

/**
 * Pure immutable UI & controller-navigation state machine for the PPSSPP-style save states overlay.
 *
 * The screen has two [section]s, so a state is never saved over or loaded by a press meant for the other: in
 * [SaveStatesSection.SAVE] a press saves to the slot (asking first when a state is already there) or deletes it (always
 * asking), in [SaveStatesSection.LOAD] a press loads it. Drives 3×2 (landscape) and 2×3 (portrait) 2D grid navigation,
 * guards resolution scale > 1×, prevents re-entrant operations while [busy] is active, and puts the question's focus on
 * Cancel (`0`) to avoid accidental double-press replacing or deletion.
 */
data class SaveStatesUiState(
    val titleId: String? = null,
    val gameName: String? = null,
    val slots: List<SaveStateSlot> = emptyList(),
    val selectedSlot: Int = 0,
    val section: SaveStatesSection = SaveStatesSection.SAVE,
    val canSaveStatus: SaveStateOpStatus = SaveStateOpStatus.NOT_READY,
    val hasUndo: Boolean = false,
    val busy: SaveStateBusyOp? = null,
    val confirm: SaveStateConfirm? = null,
    val confirmButton: Int = 0, // 0 = Cancel (safe default), 1 = Replace or Delete
    val banner: SaveStateBanner? = null,
) {
    val isBusy: Boolean get() = busy != null

    val isConfirming: Boolean get() = confirm != null

    val canSaveAndLoad: Boolean
        get() = titleId != null && canSaveStatus == SaveStateOpStatus.OK && !isBusy

    val canUndoNow: Boolean
        get() = canSaveAndLoad && hasUndo

    val currentSlot: SaveStateSlot?
        get() = slots.getOrNull(selectedSlot)

    val canSaveSelected: Boolean
        get() = canSaveAndLoad && currentSlot != null

    /** Saving to the chosen slot would write over a state that is there, so it asks first. */
    val saveReplaces: Boolean
        get() = currentSlot?.exists == true

    val canLoadSelected: Boolean
        get() = canSaveAndLoad && currentSlot?.loadable == true

    val canDeleteSelected: Boolean
        get() = !isBusy && titleId != null &&
            currentSlot?.let { it.exists || it.hasThumbnail } == true

    fun selectSlot(index: Int): SaveStatesUiState {
        if (isBusy || isConfirming || slots.isEmpty()) return this
        return copy(selectedSlot = index.coerceIn(0, slots.lastIndex))
    }

    /** Moves selection inside a [columns]-wide grid (`3` landscape, `2` portrait), clamped to `0..lastIndex`. */
    fun moveGrid(dx: Int, dy: Int, columns: Int): SaveStatesUiState {
        if (isBusy || isConfirming || slots.isEmpty() || columns <= 0) return this
        if (dx == 0 && dy == 0) return this
        val count = slots.size
        val rows = (count + columns - 1) / columns
        val cur = selectedSlot.coerceIn(0, count - 1)
        val curRow = cur / columns
        val curCol = cur % columns
        val nextCol = (curCol + dx).coerceIn(0, columns - 1)
        val nextRow = (curRow + dy).coerceIn(0, rows - 1)
        val target = (nextRow * columns + nextCol).coerceAtMost(count - 1)
        return copy(selectedSlot = target)
    }

    /** Turns to [target] (the other blade); not while a save, a load or a question is under way. */
    fun showSection(target: SaveStatesSection): SaveStatesUiState {
        if (isBusy || isConfirming || target == section) return this
        return copy(section = target, banner = null)
    }

    /** Opens the in-window question for the chosen slot with safe default focus on Cancel (`0`). */
    private fun ask(kind: SaveStateConfirmKind): SaveStatesUiState {
        val slot = currentSlot ?: return this
        return copy(confirm = SaveStateConfirm(kind, slot.index), confirmButton = 0)
    }

    /** Saving where a state is already: asks before writing over it. */
    fun askReplaceSelected(): SaveStatesUiState = if (canSaveSelected && saveReplaces) ask(SaveStateConfirmKind.REPLACE) else this

    fun askDeleteSelected(): SaveStatesUiState = if (canDeleteSelected) ask(SaveStateConfirmKind.DELETE) else this

    fun moveConfirm(delta: Int): SaveStatesUiState {
        if (isBusy || !isConfirming || delta == 0) return this
        return copy(confirmButton = (confirmButton + delta).coerceIn(0, 1))
    }

    fun cancelConfirm(): SaveStatesUiState {
        if (!isConfirming) return this
        return copy(confirm = null, confirmButton = 0)
    }
}
