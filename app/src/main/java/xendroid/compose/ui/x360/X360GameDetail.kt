package xendroid.compose.ui.x360

import android.os.SystemClock
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xendroid.compose.PadBack
import xendroid.compose.R
import xendroid.compose.data.CoverStore
import xendroid.compose.data.Game
import xendroid.compose.data.GameFormat
import xendroid.compose.gamepad.NavRepeat
import xendroid.compose.sessions.TitleActivity
import xendroid.compose.ui.design.LocalSwapConfirm
import xendroid.compose.ui.design.PadButton
import xendroid.compose.ui.design.XdIcons
import xendroid.compose.ui.design.padButtonOf
import xendroid.compose.ui.library.CoverArt
import xendroid.compose.ui.library.formatLabel
import xendroid.compose.ui.library.playTime
import xendroid.compose.ui.library.playedAgo

private const val TAB_OVERVIEW = 0
private const val TAB_DETAILS = 1
private const val TAB_GALLERY = 2

private enum class TileKind { PLAY, ART, SETTINGS, PIN }

/** One green tile of the overview. [sound]: what choosing it sounds like (none where the action plays its own). */
private class GameTile(val kind: TileKind, val label: String, val icon: ImageVector, val sound: X360Sound?)

/**
 * A game's own page (X, or a long press, on any game; what the white options sheet was), after the 2012 dashboard's
 * game page: the game's hero picture across the whole screen behind it (its box art, blurred, when it has none), its
 * name at the top right, the tabs under it, and under them the green tiles (play, its art, its settings, pin) beside a
 * 16:9 picture of the game with what is known of it, and its facts down the right.
 *
 * Left and right move along the tiles (or the tabs), up reaches the tabs and down comes back, LB / RB change tab,
 * A chooses (when it is let go), Y pins, B closes. [paused]: another page (the art picker) is on top of this one.
 */
@Composable
internal fun X360GameDetail(
    game: Game,
    art: CoverArt,
    pinned: Boolean,
    played: TitleActivity?,
    paused: Boolean,
    /** The tile the selection starts on (the page opens again on the art tile after the art page). */
    startTile: Int,
    onPlay: () -> Unit,
    onPin: () -> Unit,
    onSettings: () -> Unit,
    onArt: () -> Unit,
    onDismiss: () -> Unit,
    /** The legend along the foot steps aside: while another page is over this one, until it has begun to slide away. */
    legendHidden: Boolean = paused,
    /** The device's own Back key (a pad's Back button) opens the Guide from here, as on the dashboard; B still closes the page. */
    onOpenGuide: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val sound = LocalX360Sound.current
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val repeat = remember { NavRepeat() }
    val show = remember { Animatable(0f) }
    val swap = LocalSwapConfirm.current
    var tab by remember { mutableIntStateOf(TAB_OVERVIEW) }
    /** On the tab names (always, on the details, which has nothing to choose); otherwise on a tile or a picture. */
    var onTabs by remember { mutableStateOf(false) }
    var tile by remember { mutableIntStateOf(startTile.coerceIn(0, 3)) }
    // A is down: it chooses when it is let go (see the key handler).
    val confirmDown = remember { BooleanArray(1) }
    var shot by remember { mutableIntStateOf(0) }
    var leaving by remember { mutableStateOf(false) }
    val hasId = remember(game.titleId) { CoverStore.normalize(game.titleId) != null }
    val hero = remember(X360Custom.revision, game.titleId) { X360Custom.hero(context, game.titleId) }

    val tabLabels = listOf(
        stringResource(R.string.x360_gd_overview),
        stringResource(R.string.x360_details),
        stringResource(R.string.x360_gd_gallery),
    )
    val tiles = buildList {
        // Play, the game's art beside it, its settings under Play and the pin under the art.
        add(GameTile(TileKind.PLAY, stringResource(R.string.x360_gd_play), XdIcons.play, X360Sound.LAUNCH))
        if (hasId) add(GameTile(TileKind.ART, stringResource(R.string.x360_art_item), XdIcons.image, X360Sound.SELECT))
        add(GameTile(TileKind.SETTINGS, stringResource(R.string.x360_gd_settings), XdIcons.gear, X360Sound.SELECT))
        add(GameTile(TileKind.PIN, stringResource(if (pinned) R.string.x360_gd_unpin else R.string.x360_gd_pin), XdIcons.pin, null))
    }

    LaunchedEffect(Unit) { show.animateTo(1f, tween(260, easing = X360Ease)) }
    LaunchedEffect(paused) {
        confirmDown[0] = false
        if (!paused) runCatching { focus.requestFocus() }
    }

    /** Leaves for somewhere else: this page goes first, then what was chosen starts. */
    fun leave(action: () -> Unit) {
        if (leaving) return
        leaving = true
        onDismiss()
        action()
    }

    /**
     * Goes on to another screen on top of this page, which stays up under it: nothing of the dashboard (the games list
     * the page was opened from) shows through in the moment before that screen has come in. The page goes with the
     * dashboard when it is left; if nothing took over, it is usable again.
     */
    fun goOn(action: () -> Unit) {
        if (leaving) return
        leaving = true
        action()
        scope.launch {
            delay(1500)
            leaving = false
        }
    }

    /**
     * Opens another screen over this page (the game's art), which stays up under it: the page is [paused] while that screen
     * is open, so it keeps the keys for it, and it is as it was (on the same tile) when that screen closes.
     */
    fun over(action: () -> Unit) {
        if (leaving) return
        action()
    }

    fun close() {
        if (leaving) return
        leaving = true
        sound(X360Sound.CLOSE)
        scope.launch {
            show.animateTo(0f, tween(160))
            onDismiss()
        }
    }

    fun choose(i: Int) {
        val t = tiles.getOrNull(i) ?: return
        t.sound?.let { sound(it) }
        when (t.kind) {
            TileKind.PLAY -> leave(onPlay)
            TileKind.ART -> over(onArt)
            TileKind.SETTINGS -> goOn(onSettings)
            TileKind.PIN -> onPin()
        }
    }

    fun toTab(t: Int) {
        if (t !in TAB_OVERVIEW..TAB_GALLERY) { sound(X360Sound.EDGE); return }
        sound(if (t > tab) X360Sound.CHANNEL_NEXT else X360Sound.CHANNEL_PREV)
        tab = t
        if (t == TAB_DETAILS) onTabs = true
    }

    fun activate() {
        if (onTabs) return
        when (tab) {
            TAB_OVERVIEW -> choose(tile)
            TAB_GALLERY -> if (hasId) { sound(X360Sound.SELECT); over(onArt) } else sound(X360Sound.EDGE)
        }
    }

    fun move(dir: X360Dir) {
        if (onTabs || tab == TAB_DETAILS) {
            when (dir) {
                X360Dir.LEFT -> toTab(tab - 1)
                X360Dir.RIGHT -> toTab(tab + 1)
                X360Dir.DOWN -> if (tab != TAB_DETAILS) { sound(X360Sound.MOVE); onTabs = false } else sound(X360Sound.EDGE)
                X360Dir.UP -> sound(X360Sound.EDGE)
            }
            return
        }
        if (tab == TAB_OVERVIEW) {
            val n = tiles.size
            when (dir) {
                X360Dir.LEFT -> if (tile % 2 == 1) { sound(X360Sound.MOVE); tile-- } else sound(X360Sound.EDGE)
                X360Dir.RIGHT -> if (tile % 2 == 0 && tile + 1 < n) { sound(X360Sound.MOVE); tile++ } else sound(X360Sound.EDGE)
                X360Dir.UP -> if (tile >= 2) { sound(X360Sound.MOVE); tile -= 2 } else { sound(X360Sound.HEADER); onTabs = true }
                X360Dir.DOWN -> if (tile < 2 && tile + 2 < n) { sound(X360Sound.MOVE); tile += 2 } else sound(X360Sound.EDGE)
            }
        } else {
            when (dir) {
                X360Dir.LEFT -> if (shot > 0) { sound(X360Sound.MOVE); shot-- } else sound(X360Sound.EDGE)
                X360Dir.RIGHT -> if (shot < 1) { sound(X360Sound.MOVE); shot++ } else sound(X360Sound.EDGE)
                X360Dir.UP -> { sound(X360Sound.HEADER); onTabs = true }
                X360Dir.DOWN -> sound(X360Sound.EDGE)
            }
        }
    }

    BackHandler(enabled = !paused) {
        val guide = onOpenGuide
        if (!PadBack.fromButton && guide != null) guide() else close()
    }

    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = show.value
                val s = 1.04f - 0.04f * show.value
                scaleX = s
                scaleY = s
            }
            .background(X360Colors.bgBottom)
            // Whatever is under the page is out of reach of a touch.
            .pointerInput(Unit) { detectTapGestures { } }
            .focusRequester(focus)
            .onPreviewKeyEvent { e ->
                if (paused) return@onPreviewKeyEvent false
                val code = e.nativeKeyEvent.keyCode
                // Back (B) goes through to the BackHandler, down and up.
                if (code == AndroidKeyEvent.KEYCODE_BACK) return@onPreviewKeyEvent false
                if (leaving) return@onPreviewKeyEvent true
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
                    return@onPreviewKeyEvent true
                }
                // A chooses when it is let go, as a button does: what it opens (the game, its screen, the art page) never
                // gets the end of the press, which would otherwise land on whatever it focuses first.
                if (code == AndroidKeyEvent.KEYCODE_DPAD_CENTER || code == AndroidKeyEvent.KEYCODE_ENTER ||
                    code == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER) {
                    if (e.type == KeyEventType.KeyDown) {
                        if (e.nativeKeyEvent.repeatCount == 0) confirmDown[0] = true
                    } else if (e.type == KeyEventType.KeyUp && confirmDown[0]) {
                        confirmDown[0] = false
                        activate()
                    }
                    return@onPreviewKeyEvent true
                }
                if (e.type != KeyEventType.KeyDown || e.nativeKeyEvent.repeatCount != 0) return@onPreviewKeyEvent true
                when (padButtonOf(e)) {
                    PadButton.LB -> toTab(tab - 1)
                    PadButton.RB -> toTab(tab + 1)
                    PadButton.Y -> onPin()
                    else -> {}
                }
                // The page keeps every other key while it is open.
                true
            }
            .focusable(),
    ) {
        GameBackdrop(hero, art)
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)) {
            val m = remember(maxWidth, maxHeight) { X360Metrics.of(maxWidth, maxHeight) }
            val port = m.portrait
            fun at(x: Float, y: Float) = Modifier.offset(m.canvasX + m.px(x), m.canvasY + m.px(y))
            val left = if (port) 48f else 150f
            val top = if (port) 240f else 180f
            val bodyFocus = !onTabs && tab != TAB_DETAILS

            // The game's name, top right.
            Text(
                game.name,
                style = gameStyle(m.titleSize, FontWeight.Light),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier.align(Alignment.TopEnd)
                    .padding(end = m.canvasX + m.px(if (port) 48f else 96f), top = m.canvasY + m.px(if (port) 60f else 40f))
                    .width(m.px(if (port) 624f else 900f)),
            )
            X360Tabs(
                m, tabLabels, tab,
                onTab = { toTab(it) },
                modifier = at(left, if (port) 150f else 112f).width(m.px(if (port) 624f else 960f)),
                // The other tabs stay grey, a little lighter than the dashboard's and with a shadow under them, so they read
                // on any hero and still sit well apart from the white of the chosen one.
                idle = Color(0xFF9DA2A0),
                shadow = Shadow(Color.Black.copy(alpha = 0.8f), Offset(0f, 2f), 8f),
            )

            when (tab) {
                TAB_OVERVIEW -> {
                    val gap = 6f
                    val tileW = if (port) 309f else 160f
                    val tileH = if (port) 150f else 104f
                    tiles.forEachIndexed { i, t ->
                        X360FocusBox(
                            focused = bodyFocus && tile == i, m = m, spoken = t.label,
                            onTap = { tile = i; onTabs = false; choose(i) },
                            onLongPress = null,
                            modifier = at(left + (i % 2) * (tileW + gap), top + (i / 2) * (tileH + gap)).size(m.px(tileW), m.px(tileH)),
                        ) {
                            Box(Modifier.fillMaxSize().background(X360Colors.green)) {
                                TileGlyph(
                                    t, crossed = t.kind == TileKind.PIN && pinned,
                                    modifier = Modifier.align(Alignment.TopEnd).padding(m.px(10f)).size(m.px(if (port) 32f else 26f)),
                                )
                                Text(
                                    t.label, style = x360Style(m.px(if (port) 24f else 19f)), color = Color.White,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.align(Alignment.BottomStart)
                                        .padding(start = m.px(12f), end = m.px(8f), bottom = m.px(10f)),
                                )
                            }
                        }
                    }
                    // The 16:9 picture beside the tiles (under them in portrait), and what is known of the game under it.
                    val blockH = tileH * 2 + gap
                    val picW = if (port) 624f else blockH * 16f / 9f
                    val picH = picW * 9f / 16f
                    val picX = if (port) left else left + tileW * 2 + gap + 12f
                    val picY = if (port) top + blockH + 16f else top
                    GamePicture(hero, art, game.name, at(picX, picY).size(m.px(picW), m.px(picH)))
                    Column(
                        at(picX, picY + picH + 18f).width(m.px(if (port) 624f else picW)),
                        verticalArrangement = Arrangement.spacedBy(m.px(8f)),
                    ) {
                        StatusLine(m, XdIcons.clock, playedAgo(played)?.let { stringResource(R.string.x360_last_played, it) }
                            ?: stringResource(R.string.x360_not_played))
                        if (pinned) StatusLine(m, XdIcons.pin, stringResource(R.string.x360_gd_pinned))
                        if (game.isMultiDisc) StatusLine(m, XdIcons.disc, stringResource(R.string.x360_gd_disc_of, game.discNumber, game.discCount))
                    }
                    // Its facts down the right (under the status lines in portrait).
                    val facts = listOf(
                        stringResource(R.string.x360_gd_format) to formatLabel(game.format),
                        stringResource(R.string.x360_gd_title_id) to (CoverStore.normalize(game.titleId) ?: "—"),
                        stringResource(R.string.x360_gd_play_time) to (playTime(played) ?: "—"),
                        stringResource(R.string.x360_gd_runs) to (played?.runs?.toString() ?: "—"),
                    )
                    if (port) {
                        Row(at(left, 1056f).width(m.px(624f))) {
                            for (half in facts.chunked(2)) {
                                Column(Modifier.width(m.px(312f)), verticalArrangement = Arrangement.spacedBy(m.px(10f))) {
                                    for ((label, value) in half) Fact(m, label, value)
                                }
                            }
                        }
                    } else {
                        Column(
                            at(picX + picW + 32f, top).width(m.px(1184f - (picX + picW + 32f))),
                            verticalArrangement = Arrangement.spacedBy(m.px(14f)),
                        ) {
                            for ((label, value) in facts) Fact(m, label, value)
                        }
                    }
                }

                TAB_DETAILS -> {
                    val rows = buildList {
                        add(stringResource(R.string.x360_gd_name) to game.name)
                        add(stringResource(R.string.x360_gd_format) to formatLabel(game.format))
                        add(stringResource(R.string.x360_gd_title_id) to (CoverStore.normalize(game.titleId) ?: "—"))
                        game.mediaId?.takeIf { it.isNotBlank() }?.let { add(stringResource(R.string.x360_gd_media_id) to it.uppercase()) }
                        if (game.discNumber > 0) {
                            add(stringResource(R.string.x360_gd_disc) to
                                if (game.isMultiDisc) stringResource(R.string.x360_gd_disc_of, game.discNumber, game.discCount)
                                else game.discNumber.toString())
                        }
                        add(stringResource(R.string.x360_gd_last_played) to
                            (playedAgo(played) ?: stringResource(R.string.x360_not_played)))
                        add(stringResource(R.string.x360_gd_play_time) to (playTime(played) ?: "—"))
                        add(stringResource(R.string.x360_gd_runs) to (played?.runs?.toString() ?: "—"))
                        add(stringResource(R.string.x360_gd_file) to gameFileName(game))
                    }
                    Column(
                        at(left, top).width(m.px(if (port) 624f else 980f)).background(Color.Black.copy(alpha = 0.42f))
                            .padding(horizontal = m.px(24f), vertical = m.px(16f)),
                        verticalArrangement = Arrangement.spacedBy(m.px(if (port) 14f else 10f)),
                    ) {
                        for ((label, value) in rows) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(label, style = gameStyle(m.px(if (port) 22f else 17f)), color = X360Colors.textSoft,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(m.px(if (port) 200f else 230f)))
                                Text(value, style = gameStyle(m.px(if (port) 26f else 21f)), color = Color.White,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                else -> {
                    // The game's two pictures: the hero across its page, and the box art. A on either opens the art page.
                    val heroW = if (port) 624f else 520f
                    val heroH = heroW * 9f / 16f
                    val boxH = if (port) 330f else heroH
                    val boxW = boxH * 0.74f
                    val boxX = if (port) left else left + heroW + 30f
                    val boxY = if (port) top + heroH + 56f else top
                    X360FocusBox(
                        focused = bodyFocus && shot == 0, m = m, spoken = stringResource(R.string.x360_gd_hero),
                        onTap = { shot = 0; onTabs = false; activate() },
                        onLongPress = null,
                        modifier = at(left, top).size(m.px(heroW), m.px(heroH)),
                    ) { GamePicture(hero, art, game.name, Modifier.fillMaxSize(), emptyNote = stringResource(R.string.x360_gd_no_hero)) }
                    X360FocusBox(
                        focused = bodyFocus && shot == 1, m = m, spoken = stringResource(R.string.x360_gd_box),
                        onTap = { shot = 1; onTabs = false; activate() },
                        onLongPress = null,
                        modifier = at(boxX, boxY).size(m.px(boxW), m.px(boxH)),
                    ) {
                        Box(Modifier.fillMaxSize().background(Color(0xFF1C1F1E))) {
                            AsyncImage(art.model, game.name, Modifier.fillMaxSize(),
                                contentScale = if (art.smart) ContentScale.Inside else ContentScale.Fit)
                        }
                    }
                    Text(stringResource(R.string.x360_gd_hero), style = gameStyle(m.px(if (port) 22f else 17f)), color = Color.White,
                        modifier = at(left, top + heroH + 14f))
                    Text(stringResource(R.string.x360_gd_box), style = gameStyle(m.px(if (port) 22f else 17f)), color = Color.White,
                        modifier = at(boxX, boxY + boxH + 14f))
                }
            }

            // The pad's buttons along the foot: A select, B back, Y pins. Left out while another screen (the art) is over the page
            // with buttons of its own.
            val onSelect: () -> Unit = { activate() }
            // It fades out when a page opens over this one and back as that page begins to slide away (read in the draw step, so a
            // fade does not recompose the page), and takes no taps while it is out.
            val legendFade = animateFloatAsState(
                if (legendHidden) 0f else 1f,
                if (legendHidden) tween(140) else tween(180, easing = X360Ease),
                label = "x360-detail-legend",
            )
            X360Legend(
                m,
                listOf(
                    Triple(if (swap) "B" else "A", stringResource(R.string.x360_select), { if (!legendHidden) onSelect() }),
                    Triple(if (swap) "A" else "B", stringResource(R.string.x360_back), { if (!legendHidden) close() }),
                    Triple("Y", stringResource(if (pinned) R.string.x360_unpin else R.string.x360_pin), { if (!legendHidden) onPin() }),
                ),
                modifier = Modifier.graphicsLayer {
                    val f = legendFade.value
                    alpha = f
                    translationY = (1f - f) * 8.dp.toPx()
                }.offset(m.canvasX + m.margin, m.canvasY + m.canvasH - m.px(56f)),
            )
        }
    }
}

/** The page's floor: the game's hero over all of the screen, or its box art blurred when it has none, under a dim. */
@Composable
internal fun GameBackdrop(hero: File?, art: CoverArt) {
    Box(Modifier.fillMaxSize().background(X360Colors.bgBottom)) {
        if (hero != null) {
            AsyncImage(hero, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            AsyncImage(art.model, null, Modifier.fillMaxSize().blur(32.dp), contentScale = ContentScale.Crop, alpha = 0.7f)
        }
        // Darker at the top (under the name and the tabs) and the foot (under the buttons), so the words read on any picture.
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.74f),
                    0.32f to Color.Black.copy(alpha = 0.46f),
                    0.72f to Color.Black.copy(alpha = 0.44f),
                    1f to Color.Black.copy(alpha = 0.84f),
                ),
            ),
        )
    }
}

/**
 * The game's 16:9 picture: its hero, or its box art whole over a blurred copy of itself (or, with no art either, the
 * grey of an empty frame carrying [emptyNote]).
 */
@Composable
private fun GamePicture(hero: File?, art: CoverArt, name: String, modifier: Modifier, emptyNote: String? = null) {
    Box(modifier.background(Color(0xFF1C1F1E))) {
        if (hero != null) {
            AsyncImage(hero, name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            AsyncImage(art.model, null, Modifier.fillMaxSize().blur(18.dp), contentScale = ContentScale.Crop, alpha = 0.7f)
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.18f)))
            AsyncImage(art.model, name, Modifier.fillMaxSize(), contentScale = if (art.smart) ContentScale.Inside else ContentScale.Fit)
            if (emptyNote != null) {
                Text(emptyNote, style = x360Style(13.dp), color = Color.White.copy(alpha = 0.85f), textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
            }
        }
    }
}

/** A tile's glyph, white at its top right; a pin that is on shows crossed out where it would take the pin off. */
@Composable
private fun TileGlyph(tile: GameTile, crossed: Boolean, modifier: Modifier) {
    Box(modifier) {
        Icon(tile.icon, null, Modifier.fillMaxSize(), tint = Color.White)
        if (crossed) {
            Canvas(Modifier.fillMaxSize()) {
                val from = Offset(size.width * 0.1f, size.height * 0.1f)
                val to = Offset(size.width * 0.9f, size.height * 0.9f)
                // The stroke is cut out of the pin first (the tile's own green), then drawn in white.
                drawLine(X360Colors.green, from, to, strokeWidth = size.width * 0.22f)
                drawLine(Color.White, from, to, strokeWidth = size.width * 0.09f, cap = StrokeCap.Round)
            }
        }
    }
}

/** A line under the picture: a small glyph and what it says. */
@Composable
private fun StatusLine(m: X360Metrics, icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(m.px(10f))) {
        Icon(icon, null, Modifier.size(m.px(22f)), tint = Color.White)
        Text(text, style = gameStyle(m.px(if (m.portrait) 24f else 20f)), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** One fact down the right: its small grey name and its value in white (the console's Developer, Publisher, Genre). */
@Composable
private fun Fact(m: X360Metrics, label: String, value: String) {
    Column {
        Text(label, style = gameStyle(m.px(if (m.portrait) 19f else 15f)), color = X360Colors.textSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, style = gameStyle(m.px(if (m.portrait) 28f else 22f)), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The face of the dashboard with a soft shadow under it, so white words read on a bright picture. */
@Composable
internal fun gameStyle(size: Dp, weight: FontWeight = FontWeight.Normal): TextStyle =
    x360Style(size, weight).copy(shadow = Shadow(Color.Black.copy(alpha = 0.6f), Offset(0f, 2f), 6f))

/** The file or folder a game is read from, by its name. */
private fun gameFileName(game: Game): String {
    val parts = game.launchUri.trimEnd('/', '\\').split('/', '\\')
    // An extracted game's path ends at its default.xex: the folder round it is the game's own.
    return (if (game.format == GameFormat.XEX_FOLDER) parts.getOrNull(parts.size - 2) else parts.lastOrNull()) ?: game.launchUri
}
