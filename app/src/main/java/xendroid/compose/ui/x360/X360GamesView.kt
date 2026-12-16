package xendroid.compose.ui.x360

import android.os.SystemClock
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import coil.compose.AsyncImage
import kotlin.math.roundToInt
import xendroid.compose.PadBack
import xendroid.compose.R
import xendroid.compose.gamepad.NavRepeat
import xendroid.compose.data.Game
import xendroid.compose.ui.design.PadButton
import xendroid.compose.ui.design.XdIcons
import xendroid.compose.ui.design.padButtonOf
import xendroid.compose.ui.library.CoverArt
import xendroid.compose.ui.library.LibraryData
import xendroid.compose.ui.library.LibraryFilter
import xendroid.compose.ui.library.LibrarySort
import xendroid.compose.ui.library.playedAgo

/** How "my games & apps" orders the games ("sort" at the top). */
private enum class X360GamesSort(val label: Int) {
    TITLES(R.string.x360_sort_titles),
    RECENT(R.string.x360_sort_recent),
    MOST(R.string.x360_sort_most),
}

/**
 * "my games & apps", as the 2012 dashboard showed My Games: on the dashboard's own background, "show me" (which games)
 * and "sort" (in what order) at the top left, the page's name with "6 of 8" and the chosen game's
 * name at the top right, and one row of white cards across the page, each a cover with its title
 * and a line under it, scrolling sideways. Left and right move along the row, up reaches show me
 * and sort (A changes them), LB / RB change what is shown, A plays, X shows details, Y pins.
 */
@Composable
internal fun X360GamesView(
    m: X360Metrics,
    data: LibraryData,
    art: (Game) -> CoverArt,
    filter: LibraryFilter,
    query: String,
    profileName: String,
    profileLine: String,
    onFilter: (LibraryFilter) -> Unit,
    onPlay: (Game) -> Unit,
    onDetails: (Game) -> Unit,
    onPin: (Game) -> Unit,
    onBack: () -> Unit,
    /** The Guide is up over this page: it has the keys. */
    paused: Boolean = false,
    /** The device's own Back key (a pad's Back button) opens the Guide from here, as on the dashboard; B still goes back. */
    onOpenGuide: (() -> Unit)? = null,
) {
    BackHandler(enabled = !paused) {
        val guide = onOpenGuide
        if (!PadBack.fromButton && guide != null) guide() else onBack()
    }
    val context = LocalContext.current
    val sound = LocalX360Sound.current
    val filters = remember(data.collections) {
        listOf(LibraryFilter.All, LibraryFilter.Favorites, LibraryFilter.Recent) + data.collections.map { LibraryFilter.Collection(it.name) }
    }
    var sort by rememberSaveable { mutableStateOf(X360GamesSort.TITLES) }
    val games = remember(data, filter, query, sort) {
        val shown = data.shown(filter, query)
        when (sort) {
            X360GamesSort.TITLES -> data.sorted(shown, LibrarySort.NAME_ASC)
            X360GamesSort.RECENT -> shown.sortedByDescending { data.played(it)?.lastPlayedAt ?: 0L }
            X360GamesSort.MOST -> shown.sortedByDescending { data.played(it)?.playedMs ?: 0L }
        }
    }
    var index by rememberSaveable(filter.key, query, sort) { mutableIntStateOf(0) }
    /** -1: the cards; 0: show me; 1: sort. */
    var top by remember { mutableIntStateOf(-1) }
    val focused = index.coerceIn(0, (games.size - 1).coerceAtLeast(0))
    val game = games.getOrNull(focused)
    val row = rememberLazyListState()
    val focus = remember { FocusRequester() }
    val repeat = remember { NavRepeat() }

    fun filterLabel(f: LibraryFilter): String = when (f) {
        LibraryFilter.Favorites -> context.getString(R.string.x360_pins)
        LibraryFilter.Recent -> context.getString(R.string.x360_recent)
        is LibraryFilter.Collection -> f.name
        else -> context.getString(R.string.x360_all_games)
    }

    fun shiftFilter(d: Int, wrap: Boolean = false) {
        val i = filters.indexOf(filter).coerceAtLeast(0)
        val n = if (wrap) (i + d + filters.size) % filters.size else (i + d).coerceIn(0, filters.lastIndex)
        if (filters[n] != filter) { sound(X360Sound.MOVE); onFilter(filters[n]) } else sound(X360Sound.EDGE)
    }

    fun nextSort() {
        sound(X360Sound.MOVE)
        sort = X360GamesSort.entries[(sort.ordinal + 1) % X360GamesSort.entries.size]
    }

    fun move(dir: X360Dir) {
        if (top >= 0) {
            when (dir) {
                X360Dir.LEFT -> if (top > 0) { sound(X360Sound.MOVE); top = 0 } else sound(X360Sound.EDGE)
                X360Dir.RIGHT -> if (top < 1) { sound(X360Sound.MOVE); top = 1 } else sound(X360Sound.EDGE)
                X360Dir.DOWN -> if (games.isNotEmpty()) { sound(X360Sound.MOVE); top = -1 } else sound(X360Sound.EDGE)
                X360Dir.UP -> sound(X360Sound.EDGE)
            }
            return
        }
        when (dir) {
            X360Dir.LEFT -> if (focused > 0) { sound(X360Sound.MOVE); index = focused - 1 } else sound(X360Sound.EDGE)
            X360Dir.RIGHT -> if (focused < games.lastIndex) { sound(X360Sound.MOVE); index = focused + 1 } else sound(X360Sound.EDGE)
            X360Dir.UP -> { sound(X360Sound.HEADER); top = 0 }
            X360Dir.DOWN -> sound(X360Sound.EDGE)
        }
    }

    fun onKey(e: KeyEvent): Boolean {
        val code = e.nativeKeyEvent.keyCode
        val dir = when (code) {
            AndroidKeyEvent.KEYCODE_DPAD_LEFT -> X360Dir.LEFT
            AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> X360Dir.RIGHT
            AndroidKeyEvent.KEYCODE_DPAD_UP -> X360Dir.UP
            AndroidKeyEvent.KEYCODE_DPAD_DOWN -> X360Dir.DOWN
            else -> null
        }
        if (dir != null) {
            if (e.type == KeyEventType.KeyUp) repeat.release()
            else if (e.type == KeyEventType.KeyDown && repeat.press(dir.ordinal + 1, SystemClock.uptimeMillis())) move(dir)
            return true
        }
        if (code == AndroidKeyEvent.KEYCODE_DPAD_CENTER || code == AndroidKeyEvent.KEYCODE_ENTER || code == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) when (top) {
                0 -> shiftFilter(1, wrap = true)
                1 -> nextSort()
                else -> game?.let { sound(X360Sound.LAUNCH); onPlay(it) }
            }
            return true
        }
        if (e.type != KeyEventType.KeyDown) return false
        return when (padButtonOf(e)) {
            PadButton.LB -> { shiftFilter(-1); true }
            PadButton.RB -> { shiftFilter(1); true }
            PadButton.X -> { game?.let { sound(X360Sound.OPEN); onDetails(it) }; true }
            PadButton.Y -> { game?.let(onPin); true }
            else -> false
        }
    }

    val title = when {
        query.isNotBlank() -> stringResource(R.string.x360_results_for, query)
        filter == LibraryFilter.Favorites -> stringResource(R.string.x360_pins)
        filter == LibraryFilter.Recent -> stringResource(R.string.x360_recent)
        filter is LibraryFilter.Collection -> filter.name
        else -> stringResource(R.string.x360_my_games)
    }
    // The words sit on the dashboard's own background (the same one home has), so they are white.
    val ink = X360Colors.text
    val inkSoft = X360Colors.textSoft
    val rowTop = m.px(if (m.portrait) 380f else 246f)
    val rowGap = m.px(10f)

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .focusRequester(focus)
            .onPreviewKeyEvent { onKey(it) }
            .focusable(),
    ) {
        // Landscape: five whole cards with a sliver of the next one at each edge (the chosen card
        // in the middle), as far as the height allows. Portrait keeps its three.
        val cardW = if (m.portrait) m.px(230f) else {
            val byWidth = maxWidth / 5.6f - rowGap
            val byHeight = (m.canvasH - rowTop - m.px(76f + 10f + 16f + 44f)) * 0.74f
            minOf(byWidth, byHeight).coerceAtLeast(m.px(120f))
        }
        val coverH = cardW / 0.74f
        val grow = if (m.portrait) 1f else (cardW / m.px(186f)).coerceIn(1f, 1.3f)
        // The chosen card stays in the middle of the row (it cannot at either end of the list).
        val density = LocalDensity.current
        val viewPx = with(density) { maxWidth.toPx() }
        val cardPx = with(density) { cardW.toPx() }
        val startPx = with(density) { (m.canvasX + m.px(if (m.portrait) 40f else 36f)).toPx() }
        LaunchedEffect(focused, games.size, viewPx, cardPx) {
            if (games.isNotEmpty()) row.animateScrollToItem(focused, (startPx - (viewPx - cardPx) / 2f).roundToInt())
        }
        // show me · sort
        Row(
            Modifier.offset(m.canvasX + m.px(if (m.portrait) 40f else 50f), m.canvasY + m.px(if (m.portrait) 60f else 26f)),
            horizontalArrangement = Arrangement.spacedBy(m.px(if (m.portrait) 60f else 90f)),
        ) {
            TopChoice(m, stringResource(R.string.x360_show_me), filterLabel(filter), top == 0) { top = 0; shiftFilter(1, wrap = true) }
            TopChoice(m, stringResource(R.string.x360_sort), stringResource(sort.label), top == 1) { top = 1; nextSort() }
        }
        // The page's name, "6 of 8" and the chosen game, at the top right.
        Column(
            Modifier.align(Alignment.TopEnd).padding(end = m.canvasX + m.px(if (m.portrait) 40f else 50f), top = m.canvasY + m.px(if (m.portrait) 150f else 26f))
                .width(m.px(if (m.portrait) 600f else 440f)),
            horizontalAlignment = Alignment.End,
        ) {
            Text(title, style = x360Style(m.px(if (m.portrait) 40f else 34f), FontWeight.Light), color = ink, maxLines = 1,
                overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
            if (games.isNotEmpty()) Text(stringResource(R.string.x360_count_of, focused + 1, games.size),
                style = x360Style(m.px(17f)), color = ink, maxLines = 1)
            game?.let {
                Text(it.name, style = x360Style(m.px(14f)), color = inkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End, modifier = Modifier.padding(top = m.px(8f)))
            }
        }
        if (games.isEmpty()) {
            Text(stringResource(R.string.x360_nothing_here), style = x360Style(m.px(24f), FontWeight.Light), color = inkSoft,
                modifier = Modifier.offset(m.canvasX + m.px(50f), m.canvasY + rowTop))
        }
        LazyRow(
            state = row,
            modifier = Modifier.fillMaxWidth().offset(y = m.canvasY + rowTop),
            contentPadding = PaddingValues(start = m.canvasX + m.px(if (m.portrait) 40f else 36f), end = m.canvasX + m.px(60f), top = m.px(10f), bottom = m.px(16f)),
            horizontalArrangement = Arrangement.spacedBy(rowGap),
        ) {
            itemsIndexed(games, key = { _, g -> g.stableId }) { i, g ->
                GameCard(
                    m = m, game = g, art = art(g), line = playedAgo(data.played(g))?.let { stringResource(R.string.x360_last_played, it) }
                        ?: stringResource(R.string.x360_not_played),
                    pinned = data.favorite(g), width = cardW, coverH = coverH, grow = grow,
                    focused = top < 0 && i == focused,
                    onTap = {
                        top = -1
                        if (i == focused) { sound(X360Sound.LAUNCH); onPlay(g) } else { sound(X360Sound.MOVE); index = i }
                    },
                    onLongPress = { index = i; onDetails(g) },
                )
            }
        }
    }
    // The page has the keys again when the Guide over it has gone.
    LaunchedEffect(paused) { if (!paused) runCatching { focus.requestFocus() } }
}

/** "show me" over "all games": a small caption with a down arrow, and the choice under it. */
@Composable
private fun TopChoice(m: X360Metrics, caption: String, value: String, focused: Boolean, onTap: () -> Unit) {
    // The chosen one is told by brighter white words, not by a block of green.
    val tone = if (focused) Color.White else Color.White.copy(alpha = 0.7f)
    Column(
        Modifier
            .widthIn(max = m.px(if (m.portrait) 270f else 290f))
            .pointerInput(onTap) { detectTapGestures { onTap() } }
            .padding(horizontal = m.px(8f), vertical = m.px(4f)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(m.px(4f))) {
            Icon(XdIcons.chevD, null, Modifier.size(m.px(14f)), tint = tone)
            Text(caption, style = x360Style(m.px(16f)), color = tone, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(value, style = x360Style(m.px(19f)), color = tone, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = m.px(18f)))
    }
}

/** One game: a white card, its cover filling the top, its title and a grey line under it. */
@Composable
private fun GameCard(
    m: X360Metrics,
    game: Game,
    art: CoverArt,
    line: String,
    pinned: Boolean,
    width: androidx.compose.ui.unit.Dp,
    coverH: androidx.compose.ui.unit.Dp,
    grow: Float,
    focused: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    // The frame draws at its own size, so the card's whole height is given here: exactly what its
    // parts take (the padding round it, the cover, the two lines of type with their gaps), so the
    // white frame closes round the card and not round empty space under it.
    val height = coverH + m.px(40f + (15f + 12f) * 1.22f * grow)
    X360FocusBox(focused, m, game.name, onTap, onLongPress, Modifier.width(width).height(height)) {
        Column(Modifier.fillMaxSize().background(Color.White).padding(m.px(6f))) {
            Box(Modifier.fillMaxWidth().height(coverH).background(Color(0xFF9EA3A2))) {
                AsyncImage(art.model, game.name, Modifier.fillMaxSize(), contentScale = if (art.smart) ContentScale.Fit else ContentScale.Crop)
                if (pinned) Icon(XdIcons.pin, null, Modifier.align(Alignment.TopEnd).padding(m.px(6f)).size(m.px(18f)), tint = Color.White)
            }
            Text(game.name, style = x360Style(m.px(15f * grow)), color = X360Colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = m.px(12f), start = m.px(4f), end = m.px(4f)))
            Text(line, style = x360Style(m.px(12f * grow)), color = X360Colors.inkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = m.px(6f), start = m.px(4f), end = m.px(4f), bottom = m.px(6f)))
        }
    }
}
