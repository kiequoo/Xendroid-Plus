package xendroid.compose.ui.x360

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.transform.Transformation
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xendroid.compose.R
import xendroid.compose.data.BoxArtScraper
import xendroid.compose.data.CoverStore
import xendroid.compose.data.Game
import xendroid.compose.data.SteamGridDb
import xendroid.compose.gamepad.NavRepeat
import xendroid.compose.ui.design.InputMode
import xendroid.compose.ui.design.LocalInputMode
import xendroid.compose.ui.design.LocalSwapConfirm
import xendroid.compose.ui.design.LocalXdToast
import xendroid.compose.ui.design.PadButton
import xendroid.compose.ui.design.XdIcons
import xendroid.compose.ui.design.padButtonOf
import xendroid.compose.ui.library.CoverArt

/** Where the game art screen looks: two places online, or the player's own files. */
private enum class ArtSource(val label: Int, val icon: ImageVector) {
    STEAMGRIDDB(R.string.x360_art_src_sgdb, XdIcons.grid),
    UNITY(R.string.x360_boxart_src_unity, XdIcons.cloud),
    FILES(R.string.x360_art_src_files, XdIcons.folder),
}

/** The pictures a game has on the dashboard. */
private enum class ArtSlot { BOX, HERO }

/** What the pad is on: the row of places, the two pictures, or the API key. */
private enum class Zone { TABS, SLOTS, KEY }

/**
 * A game's art (the game page's "game art" tile): where to look along the top (LB / RB: SteamGridDB, XboxUnity or your
 * files), and under it the game's two pictures: its **box art** (my games & apps and the small tiles) and its **hero**
 * (the big tiles of home), and, for SteamGridDB, the API key it asks for. A picks the one to change from the chosen place;
 * X clears it. The screen's own layout, dressed as the console's dialogs are: a green band with the game's name over a pale
 * sheet, green for what is chosen, white frames and grey bumpers.
 */
@Composable
internal fun X360GameArt(
    game: Game,
    @Suppress("UNUSED_PARAMETER") art: CoverArt,
    boxArt: Any?,
    useBoxArt: suspend (BoxArtScraper.Candidate) -> Result<Unit>,
    onBoxArtFile: () -> Unit,
    onClearBoxArt: () -> Unit,
    onDismiss: () -> Unit,
    /** The page has begun to slide away (onDismiss follows when it is gone), so the page under it can start coming back. */
    onClosing: () -> Unit = {},
) {
    val context = LocalContext.current
    val toast = LocalXdToast.current
    val sound = LocalX360Sound.current
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val repeat = remember { NavRepeat() }
    val show = remember { Animatable(0f) }
    val swap = LocalSwapConfirm.current
    val controllerMode = LocalInputMode.current == InputMode.CONTROLLER
    // A is down: it chooses when it is let go (see the key handler).
    val confirmDown = remember { BooleanArray(1) }
    val titleId = remember(game.titleId) { CoverStore.normalize(game.titleId) }
    var source by remember { mutableStateOf(ArtSource.STEAMGRIDDB) }
    var picking by remember { mutableStateOf<ArtSlot?>(null) }
    var key by remember { mutableStateOf(X360Custom.steamGridDbKey(context) ?: "") }
    var reveal by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    var zone by remember { mutableStateOf(Zone.SLOTS) }
    var slot by remember { mutableIntStateOf(0) }
    var leaving by remember { mutableStateOf(false) }
    val revision = X360Custom.revision
    val hero = remember(revision, titleId) { X360Custom.hero(context, titleId) }
    // Another page (the pictures found, the keyboard) is on top of this one.
    val paused = typing || picking != null
    val heroFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            when (X360Custom.importHero(context, titleId, uri)) {
                X360Custom.Result.OK -> toast.show(context.getString(R.string.x360_art_hero_saved, game.name))
                X360Custom.Result.TOO_BIG -> toast.show(context.getString(R.string.x360_art_too_big))
                else -> toast.show(context.getString(R.string.x360_custom_failed))
            }
        }
    }

    fun saveKey() = X360Custom.setSteamGridDbKey(context, key)

    /** The key's line is only there for SteamGridDB: elsewhere the pad rests on the pictures. */
    fun zoneNow() = if (zone == Zone.KEY && source != ArtSource.STEAMGRIDDB) Zone.SLOTS else zone

    LaunchedEffect(Unit) { show.animateTo(1f, tween(260, easing = X360Ease)) }
    LaunchedEffect(paused) {
        confirmDown[0] = false
        if (!paused) runCatching { focus.requestFocus() }
    }

    fun close() {
        if (leaving) return
        leaving = true
        saveKey()
        sound(X360Sound.CLOSE)
        // The game's page under this one starts to return first: a short lead, then this slides away over it.
        onClosing()
        scope.launch {
            delay(ART_CLOSE_LEAD_MS)
            show.animateTo(0f, tween(180))
            onDismiss()
        }
    }

    fun openFor(slot: ArtSlot) {
        when {
            source == ArtSource.FILES ->
                if (slot == ArtSlot.BOX) onBoxArtFile() else heroFile.launch(arrayOf("image/*"))
            source == ArtSource.STEAMGRIDDB && key.isBlank() -> {
                toast.show(context.getString(R.string.x360_art_need_key))
                zone = Zone.KEY
                typing = true
            }
            else -> { saveKey(); picking = slot }
        }
    }

    fun activate() {
        when (zoneNow()) {
            Zone.TABS -> { sound(X360Sound.MOVE); zone = Zone.SLOTS }
            Zone.SLOTS -> { sound(X360Sound.SELECT); openFor(if (slot == 0) ArtSlot.BOX else ArtSlot.HERO) }
            Zone.KEY -> { sound(X360Sound.SELECT); typing = true }
        }
    }

    fun clearCurrent() {
        if (zoneNow() != Zone.SLOTS) return
        val box = slot == 0
        val has = if (box) boxArt != null else hero != null
        if (!has) { sound(X360Sound.EDGE); return }
        sound(X360Sound.UNPIN)
        if (box) onClearBoxArt() else X360Custom.clearHero(context, titleId)
    }

    fun toSource(t: Int) {
        if (t !in ArtSource.entries.indices) { sound(X360Sound.EDGE); return }
        sound(if (t > source.ordinal) X360Sound.CHANNEL_NEXT else X360Sound.CHANNEL_PREV)
        source = ArtSource.entries[t]
    }

    fun move(dir: X360Dir) {
        val zones = if (source == ArtSource.STEAMGRIDDB) listOf(Zone.TABS, Zone.SLOTS, Zone.KEY) else listOf(Zone.TABS, Zone.SLOTS)
        val at = zones.indexOf(zoneNow())
        when (dir) {
            X360Dir.LEFT -> when (zoneNow()) {
                Zone.TABS -> toSource(source.ordinal - 1)
                Zone.SLOTS -> if (slot > 0) { sound(X360Sound.MOVE); slot = 0 } else sound(X360Sound.EDGE)
                Zone.KEY -> sound(X360Sound.EDGE)
            }
            X360Dir.RIGHT -> when (zoneNow()) {
                Zone.TABS -> toSource(source.ordinal + 1)
                Zone.SLOTS -> if (slot < 1) { sound(X360Sound.MOVE); slot = 1 } else sound(X360Sound.EDGE)
                Zone.KEY -> sound(X360Sound.EDGE)
            }
            X360Dir.UP -> if (at > 0) {
                zone = zones[at - 1]
                sound(if (zone == Zone.TABS) X360Sound.HEADER else X360Sound.MOVE)
            } else sound(X360Sound.EDGE)
            X360Dir.DOWN -> if (at < zones.lastIndex) { zone = zones[at + 1]; sound(X360Sound.MOVE) } else sound(X360Sound.EDGE)
        }
    }

    BackHandler(enabled = !paused) { close() }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = show.value }
                .background(Color.Black.copy(alpha = 0.55f))
                // A tap beside the sheet closes it.
                .pointerInput(paused) { detectTapGestures { if (!paused) close() } }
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
                    // A chooses when it is let go, as a button does: what it opens never gets the end of the press.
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
                        PadButton.LB -> toSource(source.ordinal - 1)
                        PadButton.RB -> toSource(source.ordinal + 1)
                        PadButton.X -> clearCurrent()
                        PadButton.Y -> if (zoneNow() == Zone.KEY) reveal = !reveal
                        else -> {}
                    }
                    // The sheet keeps every other key while it is open.
                    true
                }
                .focusable(),
        ) {
            BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)) {
                val m = remember(maxWidth, maxHeight) { X360Metrics.of(maxWidth, maxHeight) }
                val panelW = if (m.portrait) 656f else 760f
                val slotH = m.px(if (m.portrait) 190f else 210f)
                val z = zoneNow()
                val keyed = source == ArtSource.STEAMGRIDDB
                Column(
                    Modifier
                        .align(Alignment.Center)
                        .width(m.px(panelW))
                        .graphicsLayer {
                            val s = 0.96f + 0.04f * show.value
                            scaleX = s
                            scaleY = s
                            // The pictures found take this sheet's place while they are up.
                            alpha = if (picking != null) 0f else 1f
                        }
                        .pointerInput(Unit) { detectTapGestures { } },
                ) {
                    ArtBand(m, game.name, stringResource(if (controllerMode) R.string.x360_art_sub else R.string.x360_art_sub_touch))
                    Column(
                        Modifier.fillMaxWidth().background(GuidePaper).padding(m.px(18f)),
                        verticalArrangement = Arrangement.spacedBy(m.px(16f)),
                    ) {
                        // Where from, as the screen's top row: LB  places  RB.
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(m.px(8f)),
                        ) {
                            if (controllerMode) PadBumper(m, "LB") { toSource(source.ordinal - 1) }
                            ArtSource.entries.forEach { s ->
                                SourceTab(m, s, s == source, z == Zone.TABS, Modifier.weight(1f)) {
                                    zone = Zone.TABS
                                    toSource(s.ordinal)
                                }
                            }
                            if (controllerMode) PadBumper(m, "RB") { toSource(source.ordinal + 1) }
                        }
                        // The pictures, as they are now.
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(m.px(16f), Alignment.CenterHorizontally),
                        ) {
                            PictureSlot(
                                m = m, focused = z == Zone.SLOTS && slot == 0,
                                label = stringResource(R.string.x360_art_box), use = stringResource(R.string.x360_art_box_use),
                                image = boxArt, icon = XdIcons.image, fill = ContentScale.Crop,
                                height = slotH, width = slotH * 0.72f,
                                onTap = { zone = Zone.SLOTS; slot = 0; activate() },
                                onClear = { zone = Zone.SLOTS; slot = 0; clearCurrent() },
                            )
                            PictureSlot(
                                m = m, focused = z == Zone.SLOTS && slot == 1,
                                label = stringResource(R.string.x360_art_hero), use = stringResource(R.string.x360_art_hero_use),
                                image = hero, icon = XdIcons.monitor,
                                // The hero's shape: a little wider than square.
                                fill = ContentScale.FillHeight,
                                height = slotH, width = slotH * BoxArtScraper.BAND_RATIO,
                                onTap = { zone = Zone.SLOTS; slot = 1; activate() },
                                onClear = { zone = Zone.SLOTS; slot = 1; clearCurrent() },
                            )
                        }
                        if (keyed) Column(verticalArrangement = Arrangement.spacedBy(m.px(6f))) {
                            Text(
                                stringResource(R.string.x360_art_key), style = x360Style(m.px(17f).coerceAtLeast(11.dp), FontWeight.SemiBold),
                                color = X360Colors.ink, maxLines = 1,
                            )
                            KeyField(
                                m, key, reveal, z == Zone.KEY,
                                onOpen = { zone = Zone.KEY; activate() }, onToggle = { reveal = !reveal },
                            )
                            Text(
                                stringResource(R.string.x360_art_key_hint), style = x360Style(m.px(13f).coerceAtLeast(10.dp)),
                                color = X360Colors.inkSoft, maxLines = 3, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    ArtLegend(
                        m, swap, onSelect = { activate() }, onBack = { close() },
                        onClear = if (z == Zone.SLOTS) ({ clearCurrent() }) else null,
                        extra = if (z == Zone.KEY) Triple(
                            "Y", stringResource(if (reveal) R.string.x360_art_key_hide else R.string.x360_art_key_show),
                        ) { reveal = !reveal } else null,
                        onSource = { toSource(source.ordinal + 1) },
                    )
                }
            }
        }

        if (typing) {
            X360Keyboard(
                query = key,
                onQuery = { key = it.trim().take(64) },
                onClose = { saveKey(); typing = false },
                prompt = stringResource(R.string.x360_art_key),
                maxLength = 64,
            )
        }

        picking?.let { slotPicked ->
            val from = source
            val name = game.name
            X360ArtChoices(
                title = stringResource(if (slotPicked == ArtSlot.BOX) R.string.x360_boxart_pick_title else R.string.x360_art_pick_hero, name),
                subtitle = stringResource(when {
                    slotPicked == ArtSlot.BOX -> R.string.x360_boxart_pick_sub
                    from == ArtSource.STEAMGRIDDB -> R.string.x360_art_pick_hero_sub
                    else -> R.string.x360_art_pick_hero_cover_sub
                }),
                wide = slotPicked == ArtSlot.HERO,
                list = {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            when (from) {
                                ArtSource.STEAMGRIDDB -> SteamGridDb.find(
                                    key, name, if (slotPicked == ArtSlot.BOX) SteamGridDb.Kind.GRID else SteamGridDb.Kind.HERO,
                                )
                                ArtSource.UNITY -> BoxArtScraper.unityList(titleId ?: error(context.getString(R.string.x360_art_no_title_id)))
                                ArtSource.FILES -> emptyList()
                            }
                        }.recoverCatching {
                            when (it) {
                                is SteamGridDb.BadKey -> error(context.getString(R.string.x360_art_bad_key))
                                is java.io.IOException -> {
                                    val sourceName = when (from) {
                                        ArtSource.STEAMGRIDDB -> "SteamGridDB"
                                        ArtSource.UNITY -> "XboxUnity"
                                        ArtSource.FILES -> context.getString(from.label)
                                    }
                                    error(context.getString(R.string.x360_art_source_unreachable, sourceName, it.message ?: it.javaClass.simpleName))
                                }
                                else -> throw it
                            }
                        }
                    }
                },
                use = { choice ->
                    if (slotPicked == ArtSlot.BOX) useBoxArt(choice)
                    else withContext(Dispatchers.IO) {
                        // SteamGridDB's heroes are wide art; a cover gives a band across its front.
                        val jpeg = if (choice.source == BoxArtScraper.Source.STEAMGRIDDB) BoxArtScraper.downloadWide(choice.url)
                            else BoxArtScraper.downloadBand(choice.url)
                        if (jpeg != null && X360Custom.setHero(context, titleId, jpeg)) Result.success(Unit)
                        else Result.failure(IllegalStateException(context.getString(R.string.x360_boxart_failed)))
                    }
                },
                onDone = {
                    toast.show(context.getString(if (slotPicked == ArtSlot.BOX) R.string.x360_boxart_found else R.string.x360_art_hero_saved, name))
                },
                onDismiss = { picking = null },
            )
        }
    }
}

/** How long the game's page has to itself before the art page starts to slide away. */
private const val ART_CLOSE_LEAD_MS = 70L

/** The green band over the sheet, as the console's dialogs have: the name in white, what to do under it. */
@Composable
private fun ArtBand(m: X360Metrics, title: String, subtitle: String) {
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
        if (subtitle.isNotBlank()) Text(
            subtitle, style = x360Style(m.px(14f).coerceAtLeast(10.dp)), color = Color.White.copy(alpha = 0.92f),
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun Modifier.tap(onClick: () -> Unit): Modifier = pointerInput(onClick) { detectTapGestures { onClick() } }

/** A bumper as the console draws it: a grey pill. */
@Composable
private fun PadBumper(m: X360Metrics, text: String, onClick: () -> Unit) {
    Box(
        Modifier.height(m.px(28f)).clip(RoundedCornerShape(m.px(7f))).background(Color(0xFF8A8F8D)).tap(onClick)
            .padding(horizontal = m.px(10f)),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = x360Style(m.px(15f).coerceAtLeast(10.dp), FontWeight.SemiBold), color = Color.White, maxLines = 1) }
}

/** One place to look: its glyph and name on a tile, green when it is the chosen one (framed in white while the pad is on the row). */
@Composable
private fun SourceTab(m: X360Metrics, source: ArtSource, selected: Boolean, onRow: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.height(m.px(64f))
            .background(if (selected) X360Colors.green else Color.White)
            .border(
                if (selected && onRow) m.px(3f).coerceAtLeast(2.dp) else 1.dp,
                if (selected && onRow) Color.White else if (selected) X360Colors.greenDeep else Color(0x26000000),
            )
            .tap(onClick)
            .padding(horizontal = m.px(4f)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(source.icon, null, Modifier.size(m.px(24f)), tint = if (selected) Color.White else Color(0xFF7D8280))
        Text(
            stringResource(source.label), style = x360Style(m.px(15f).coerceAtLeast(10.dp), if (selected) FontWeight.SemiBold else FontWeight.Normal),
            color = if (selected) Color.White else X360Colors.inkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = m.px(2f)),
        )
    }
}

/** One of the game's pictures: what it is now (or an empty frame), its name along the foot, and where it is used under it; a green frame while the pad is on it. */
@Composable
private fun PictureSlot(
    m: X360Metrics,
    focused: Boolean,
    label: String,
    use: String,
    image: Any?,
    icon: ImageVector,
    fill: ContentScale,
    height: Dp,
    width: Dp,
    onTap: () -> Unit,
    onClear: () -> Unit,
) {
    val grow by animateFloatAsState(if (focused) 1.04f else 1f, tween(150), label = "slot-grow")
    Column(Modifier.width(width), verticalArrangement = Arrangement.spacedBy(m.px(8f))) {
        Box(
            Modifier.fillMaxWidth().height(height)
                .graphicsLayer { scaleX = grow; scaleY = grow }
                .background(Color(0xFFD5D9D8))
                .border(
                    if (focused) m.px(4f).coerceAtLeast(2.dp) else 1.dp,
                    if (focused) X360Colors.green else Color(0x30000000),
                )
                .tap(onTap),
        ) {
            if (image != null) {
                AsyncImage(image, null, Modifier.fillMaxSize(), contentScale = fill)
            } else {
                Icon(
                    icon, null, Modifier.align(Alignment.Center).padding(bottom = m.px(26f)).size(m.px(46f)),
                    tint = Color(0xFF7D8280),
                )
            }
            if (image != null) {
                val controllerMode = LocalInputMode.current == InputMode.CONTROLLER
                // X clears it, as the corner says.
                Row(
                    Modifier.align(Alignment.TopStart).padding(m.px(8f))
                        .clip(RoundedCornerShape(m.px(13f)))
                        .background(Color.White.copy(alpha = 0.92f))
                        .tap(onClear)
                        .padding(horizontal = m.px(8f), vertical = m.px(4f)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(m.px(5f)),
                ) {
                    if (controllerMode) Text("X", style = x360Style(m.px(14f).coerceAtLeast(10.dp), FontWeight.SemiBold), color = Color(0xFF2F63B8))
                    Icon(XdIcons.trash, null, Modifier.size(m.px(15f)), tint = Color(0xFFC1372F))
                }
            }
            Text(
                label, style = x360Style(m.px(17f).coerceAtLeast(11.dp), FontWeight.SemiBold),
                color = if (image != null) Color.White else X360Colors.ink,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(if (image != null) Color.Black.copy(alpha = 0.55f) else Color.Transparent)
                    .padding(vertical = m.px(7f)),
                textAlign = TextAlign.Center, maxLines = 1,
            )
        }
        Text(
            use, style = x360Style(m.px(13f).coerceAtLeast(10.dp)), color = X360Colors.inkSoft,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = m.px(2f)),
        )
    }
}

/**
 * The API key's field: dots unless the eye is pressed. A (or a tap) opens the dashboard's own keyboard to type it, so the
 * phone's never comes up and cannot learn the key; the key itself is never shown in a placeholder.
 */
@Composable
private fun KeyField(m: X360Metrics, value: String, reveal: Boolean, focused: Boolean, onOpen: () -> Unit, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(m.px(46f))
            .background(Color.White)
            .border(
                if (focused) m.px(3f).coerceAtLeast(2.dp) else 1.dp,
                if (focused) X360Colors.green else Color(0x30000000),
            )
            .tap(onOpen)
            .padding(start = m.px(12f), end = m.px(6f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(m.px(10f)),
    ) {
        Icon(XdIcons.key, null, Modifier.size(m.px(20f)), tint = Color(0xFF7D8280))
        Text(
            when {
                value.isEmpty() -> stringResource(R.string.x360_art_key_empty)
                reveal -> value
                else -> "•".repeat(value.length.coerceAtMost(40))
            },
            style = x360Style(m.px(17f).coerceAtLeast(11.dp)),
            color = if (value.isEmpty()) X360Colors.inkSoft else X360Colors.ink,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        Box(Modifier.size(m.px(36f)).tap(onToggle), contentAlignment = Alignment.Center) {
            Icon(
                if (reveal) XdIcons.eyeOff else XdIcons.eye,
                stringResource(if (reveal) R.string.x360_art_key_hide else R.string.x360_art_key_show),
                Modifier.size(m.px(22f)), tint = X360Colors.inkSoft,
            )
        }
    }
}

/** The buttons along the foot, as the Guide has them: A, B (swapped where the menus are), X and the like, and LB / RB for the places. */
@Composable
private fun ArtLegend(
    m: X360Metrics,
    swap: Boolean,
    onSelect: () -> Unit,
    onBack: () -> Unit,
    onClear: (() -> Unit)? = null,
    extra: Triple<String, String, () -> Unit>? = null,
    onSource: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().padding(top = m.px(12f)).padding(horizontal = m.px(6f), vertical = m.px(4f)),
        horizontalArrangement = Arrangement.spacedBy(m.px(26f)), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.tap(onSelect)) { GuideHint(m, if (swap) "B" else "A", stringResource(R.string.x360_select)) }
        Box(Modifier.tap(onBack)) { GuideHint(m, if (swap) "A" else "B", stringResource(R.string.x360_back)) }
        if (onClear != null) Box(Modifier.tap(onClear)) { GuideHint(m, "X", stringResource(R.string.x360_art_clear)) }
        if (extra != null) Box(Modifier.tap(extra.third)) { GuideHint(m, extra.first, extra.second) }
        if (onSource != null) Row(
            Modifier.tap(onSource),
            horizontalArrangement = Arrangement.spacedBy(m.px(6f)), verticalAlignment = Alignment.CenterVertically,
        ) {
            for (bumper in listOf("LB", "RB")) Box(
                Modifier.height(m.px(24f)).clip(RoundedCornerShape(m.px(7f))).background(Color(0xFF8A8F8D)).padding(horizontal = m.px(8f)),
                contentAlignment = Alignment.Center,
            ) { Text(bumper, style = x360Style(m.px(14f).coerceAtLeast(10.dp), FontWeight.SemiBold), color = Color.White, maxLines = 1) }
            Text(stringResource(R.string.x360_art_source).capitalized(), style = x360Style(m.px(18f).coerceAtLeast(11.dp)), color = Color.White, maxLines = 1)
        }
    }
}

/**
 * The pictures found for one of a game's slots, side by side as they will look (a whole case cut down to its front), on
 * a sheet of their own where the art screen was: a row of white cards, the chosen one framed in green, for the player to
 * pick one. Those that don't load are left out; picking one downloads it and puts it in its place.
 */
@Composable
private fun X360ArtChoices(
    title: String,
    subtitle: String,
    wide: Boolean,
    list: suspend () -> Result<List<BoxArtScraper.Candidate>>,
    use: suspend (BoxArtScraper.Candidate) -> Result<Unit>,
    onDone: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val toast = LocalXdToast.current
    val sound = LocalX360Sound.current
    val scope = rememberCoroutineScope()
    val swap = LocalSwapConfirm.current
    val controllerMode = LocalInputMode.current == InputMode.CONTROLLER
    val focus = remember { FocusRequester() }
    val repeat = remember { NavRepeat() }
    val show = remember { Animatable(0f) }
    val confirmDown = remember { BooleanArray(1) }
    val row = rememberLazyListState()
    var choices by remember { mutableStateOf<List<BoxArtScraper.Candidate>?>(null) }
    // The pictures that didn't load (some covers are gone from where they were listed).
    val broken = remember { mutableStateListOf<String>() }
    // Why the last of them didn't, to say when none would.
    var whyBroken by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf<String?>(null) }
    var sel by remember { mutableIntStateOf(0) }
    var leaving by remember { mutableStateOf(false) }
    val shown = choices?.filter { it.thumb !in broken }
    val chosen = sel.coerceIn(0, ((shown?.size ?: 1) - 1).coerceAtLeast(0))

    LaunchedEffect(Unit) { show.animateTo(1f, tween(240, easing = X360Ease)) }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    LaunchedEffect(Unit) {
        list().onSuccess { choices = it }.onFailure {
            toast.show(it.message ?: context.getString(R.string.x360_art_none))
            onDismiss()
        }
    }

    fun close() {
        if (leaving || saving != null) return
        leaving = true
        sound(X360Sound.BACK)
        scope.launch {
            show.animateTo(0f, tween(150))
            onDismiss()
        }
    }

    fun pick(index: Int) {
        val choice = shown?.getOrNull(index) ?: return
        if (saving != null || leaving) return
        sound(X360Sound.SELECT)
        sel = index
        saving = choice.url
        scope.launch {
            use(choice)
                .onSuccess { onDone(); onDismiss() }
                .onFailure { toast.show(it.message ?: context.getString(R.string.x360_boxart_failed)) }
            saving = null
        }
    }

    fun move(dir: X360Dir) {
        val n = shown?.size ?: 0
        when (dir) {
            X360Dir.LEFT -> if (chosen > 0) { sound(X360Sound.MOVE); sel = chosen - 1 } else sound(X360Sound.EDGE)
            X360Dir.RIGHT -> if (chosen < n - 1) { sound(X360Sound.MOVE); sel = chosen + 1 } else sound(X360Sound.EDGE)
            else -> sound(X360Sound.EDGE)
        }
    }

    BackHandler { close() }

    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = show.value }
            .background(Color.Black.copy(alpha = 0.55f))
            .pointerInput(Unit) { detectTapGestures { close() } }
            .focusRequester(focus)
            .onPreviewKeyEvent { e ->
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
                if (code == AndroidKeyEvent.KEYCODE_DPAD_CENTER || code == AndroidKeyEvent.KEYCODE_ENTER ||
                    code == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER) {
                    if (e.type == KeyEventType.KeyDown) {
                        if (e.nativeKeyEvent.repeatCount == 0) confirmDown[0] = true
                    } else if (e.type == KeyEventType.KeyUp && confirmDown[0]) {
                        confirmDown[0] = false
                        pick(chosen)
                    }
                    return@onPreviewKeyEvent true
                }
                true
            }
            .focusable(),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)) {
            val m = remember(maxWidth, maxHeight) { X360Metrics.of(maxWidth, maxHeight) }
            val panelW = if (m.portrait) 656f else 760f
            val density = LocalDensity.current
            // One row of white cards across the sheet, the chosen one in the middle where it can be.
            val imgH = if (wide) 160f else 200f
            val imgW = if (wide) imgH * BoxArtScraper.BAND_RATIO else 140f
            val cardW = imgW + 12f
            val cardH = imgH + 66f
            Column(
                Modifier
                    .align(Alignment.Center)
                    .width(m.px(panelW))
                    .graphicsLayer {
                        val s = 0.96f + 0.04f * show.value
                        scaleX = s
                        scaleY = s
                    }
                    .pointerInput(Unit) { detectTapGestures { } },
            ) {
                ArtBand(m, title.capitalized(), subtitle)
                val side = m.px(18f)
                BoxWithConstraints(
                    Modifier.fillMaxWidth().height(m.px(cardH + 44f)).background(GuidePaper),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    val viewPx = constraints.maxWidth
                    val cardPx = with(density) { m.px(cardW).roundToPx() }
                    val sidePx = with(density) { side.roundToPx() }
                    LaunchedEffect(chosen, shown?.size, viewPx, cardPx) {
                        if (!shown.isNullOrEmpty()) row.animateScrollToItem(chosen, sidePx - (viewPx - cardPx) / 2)
                    }
                    when {
                        choices == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(m.px(40f)), color = X360Colors.green, strokeWidth = 3.dp)
                        }
                        shown.isNullOrEmpty() -> Text(
                            // Listed but none would load, or nothing listed.
                            if (choices.isNullOrEmpty()) stringResource(R.string.x360_art_none)
                            else stringResource(R.string.x360_art_pictures_failed, (whyBroken ?: "?").take(80)), style = x360Style(m.px(20f).coerceAtLeast(12.dp), FontWeight.Light),
                            color = X360Colors.ink, modifier = Modifier.padding(horizontal = side),
                        )
                        else -> LazyRow(
                            state = row,
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = side, vertical = m.px(12f)),
                            horizontalArrangement = Arrangement.spacedBy(m.px(12f)),
                        ) {
                            itemsIndexed(shown, key = { _, c -> c.url }) { i, choice ->
                                ChoiceCard(
                                    m = m, choice = choice, w = m.px(cardW), h = m.px(cardH), imgW = m.px(imgW), imgH = m.px(imgH),
                                    front = !wide, band = wide && choice.source != BoxArtScraper.Source.STEAMGRIDDB,
                                    focused = i == chosen, saving = saving == choice.url,
                                    onBroken = { e -> broken.add(choice.thumb); whyBroken = e.message ?: e.javaClass.simpleName },
                                    onTap = { pick(i) },
                                )
                            }
                        }
                    }
                }
                ArtLegend(m, swap, onSelect = { pick(chosen) }, onBack = { close() })
            }
        }
    }
}

/** One picture found: a white card like the games', its picture, where it comes from and what is known of it; green round the chosen one. */
@Composable
private fun ChoiceCard(
    m: X360Metrics,
    choice: BoxArtScraper.Candidate,
    w: Dp,
    h: Dp,
    imgW: Dp,
    imgH: Dp,
    front: Boolean,
    band: Boolean,
    focused: Boolean,
    saving: Boolean,
    onBroken: (Throwable) -> Unit,
    onTap: () -> Unit,
) {
    val context = LocalContext.current
    val request = remember(choice.thumb, front, band) {
        ImageRequest.Builder(context)
            .data(choice.thumb)
            .addHeader("User-Agent", BoxArtScraper.USER_AGENT)
            .size(if (front) 360 else 640)
            .apply { if (band) transformations(BandOnly) else if (front) transformations(FrontOnly) }
            .crossfade(true)
            .build()
    }
    val source = stringResource(when (choice.source) {
        BoxArtScraper.Source.STEAMGRIDDB -> R.string.x360_art_src_sgdb
        BoxArtScraper.Source.UNITY -> R.string.x360_boxart_src_unity
    })
    val note = listOfNotNull(
        if (choice.official) stringResource(R.string.x360_boxart_official) else null,
        choice.rating?.let {
            stringResource(if (choice.source == BoxArtScraper.Source.STEAMGRIDDB) R.string.x360_art_score else R.string.x360_boxart_rating, it)
        },
        choice.size,
    ).joinToString(" · ")
    val grow by animateFloatAsState(if (focused) 1.06f else 1f, tween(160), label = "choice-grow")
    Column(
        Modifier.width(w).height(h)
            .graphicsLayer { scaleX = grow; scaleY = grow }
            .background(Color.White)
            .border(if (focused) m.px(4f).coerceAtLeast(2.dp) else 1.dp, if (focused) X360Colors.green else Color(0x26000000))
            .tap(onTap)
            .padding(m.px(6f)),
    ) {
        Box(Modifier.size(imgW, imgH).background(Color(0xFF9EA3A2))) {
            AsyncImage(request, null, Modifier.fillMaxSize(), contentScale = if (front) ContentScale.Crop else ContentScale.FillHeight,
                onError = { onBroken(it.result.throwable) })
            if (saving) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(m.px(30f)), color = X360Colors.green, strokeWidth = 3.dp)
                }
            }
        }
        Text(source, style = x360Style(m.px(15f).coerceAtLeast(10.dp)), color = X360Colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = m.px(8f), start = m.px(4f), end = m.px(4f)))
        if (note.isNotEmpty()) Text(note, style = x360Style(m.px(12f).coerceAtLeast(9.dp)), color = X360Colors.inkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = m.px(4f), start = m.px(4f), end = m.px(4f)))
    }
}

/** Shows a cover as the hero it makes: a band across its front (see [BoxArtScraper.bandOf]). */
private object BandOnly : Transformation {
    override val cacheKey = "x360-band"
    override suspend fun transform(input: Bitmap, size: coil.size.Size): Bitmap = BoxArtScraper.bandOf(input)
}

/** Shows a case wrap as its front, as the tile will (see [BoxArtScraper.frontOf]). */
private object FrontOnly : Transformation {
    override val cacheKey = "x360-front"
    override suspend fun transform(input: Bitmap, size: coil.size.Size): Bitmap = BoxArtScraper.frontOf(input)
}
