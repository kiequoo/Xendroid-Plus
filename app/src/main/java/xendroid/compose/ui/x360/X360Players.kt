package xendroid.compose.ui.x360

/**
 * What the profile picker and the avatars of the profiles decide, apart from drawing them: how many stand
 * in the row, which are in view, where the selection goes, and under what name a profile's avatar is kept.
 * Pure, so it is tested without a device.
 */
internal object X360Players {
    /**
     * How many profiles the picker's row shows in full: a landscape screen three, a portrait one two. The selection
     * never leaves them, so what is written beside the one selected is always all in view.
     */
    fun readableCount(total: Int, portrait: Boolean): Int = minOf(total, if (portrait) 2 else 3).coerceAtLeast(0)

    /**
     * How many profiles are drawn once the row starts at [first]: those it shows in full, and on a landscape screen one
     * more standing half out of view at the right edge, as the console's page did, when there is one.
     */
    fun shownCount(total: Int, first: Int, portrait: Boolean): Int =
        minOf(total - first, readableCount(total, portrait) + if (portrait) 0 else 1).coerceAtLeast(0)

    /**
     * The first profile in view once [focus] is the one selected: [start] stays where it is while [focus] is inside the
     * window of [visible] profiles, and moves only as far as it must to bring [focus] in.
     */
    fun windowStart(start: Int, focus: Int, visible: Int, total: Int): Int {
        if (visible <= 0 || total <= 0) return 0
        val last = (total - visible).coerceAtLeast(0)
        var first = start.coerceIn(0, last)
        if (focus < first) first = focus else if (focus >= first + visible) first = focus - visible + 1
        return first.coerceIn(0, last)
    }

    /** The profile after a step to the left (-1) or the right (1): it stops at either end. */
    fun step(focus: Int, dir: Int, total: Int): Int = (focus + dir).coerceIn(0, (total - 1).coerceAtLeast(0))

    /** Where the selection starts: on the profile signed in now, or the first. */
    fun startAt(xuids: List<String>, active: String?): Int =
        xuids.indexOfFirst { it.equals(active, ignoreCase = true) }.coerceAtLeast(0)

    private val XUID = Regex("[0-9A-F]{16}")

    /**
     * The file name a profile's avatar is kept under, from its XUID (sixteen hex digits, as the console's profiles
     * are named): the same name whatever the letter case, and null for anything else, so nothing but a profile's own
     * id ever becomes part of a path.
     */
    fun avatarFileName(xuid: String?): String? {
        val id = xuid?.trim()?.uppercase() ?: return null
        return if (XUID.matches(id)) "$id.glb" else null
    }
}
