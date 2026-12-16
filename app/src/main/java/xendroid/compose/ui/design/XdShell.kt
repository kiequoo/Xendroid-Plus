package xendroid.compose.ui.design

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import coil.compose.AsyncImage
import xendroid.compose.R
import xendroid.compose.ui.x360.GuidePaper
import xendroid.compose.ui.x360.GuideRing
import xendroid.compose.ui.x360.GuideSpine
import xendroid.compose.ui.x360.X360Colors
import xendroid.compose.ui.x360.LocalX360Sound
import xendroid.compose.ui.x360.X360Ease
import xendroid.compose.ui.x360.X360Gamerpic
import xendroid.compose.ui.x360.X360Sound
import xendroid.compose.ui.x360.capitalized
import xendroid.compose.ui.x360.x360Style
import java.util.Locale

/**
 * Pure responsive sizing math for rails, sidebars, drawers, and detail panes across compact
 * phones, wide landscape handhelds (e.g. 2772x1280), and tablets.
 */
object XdLayout {
    fun sectionSidebarWidthDp(windowWidthDp: Float): Float =
        (windowWidthDp * 0.24f).coerceIn(176f, 232f)

    fun controllerSidebarWidthDp(windowWidthDp: Float): Float =
        (windowWidthDp * 0.30f).coerceIn(244f, 316f)

    fun guideDrawerWidthDp(windowWidthDp: Float): Float {
        val safeMax = (windowWidthDp * 0.86f).coerceAtLeast(220f.coerceAtMost(windowWidthDp))
        return safeMax.coerceAtMost(340f)
    }

    fun inGameDrawerWidthDp(windowWidthDp: Float, controller: Boolean = false): Float {
        val cap = if (controller) 648f else 608f
        val maxSafe = (windowWidthDp - 56f).coerceAtLeast(300f.coerceAtMost(windowWidthDp))
        return (windowWidthDp * 0.72f).coerceIn(360f, cap).coerceAtMost(maxSafe)
    }

    fun detailPanelWidthDp(windowWidthDp: Float): Float =
        (windowWidthDp * 0.36f).coerceIn(284f, 384f)

    fun shouldStackOptionRow(containerWidthDp: Float): Boolean = containerWidthDp < 440f
}

/** The app's top-level areas: the rail in touch mode, the Start menu in controller mode. */
enum class XdArea(val label: Int, val optional: Boolean = false) {
    GAMES(R.string.xd_area_games),
    COLLECTIONS(R.string.xd_area_collections, optional = true),
    CONTENT(R.string.xd_area_content),
    PROFILES(R.string.xd_area_profiles),
    CONTROLS(R.string.xd_area_controls),
    MULTIPLAYER(R.string.xd_area_multiplayer),
    DRIVERS(R.string.xd_area_drivers, optional = true),
    SETTINGS(R.string.xd_area_settings);

    val icon: ImageVector get() = when (this) {
        GAMES -> XdIcons.grid
        COLLECTIONS -> XdIcons.layers
        CONTENT -> XdIcons.box
        PROFILES -> XdIcons.user
        CONTROLS -> XdIcons.controller
        MULTIPLAYER -> XdIcons.wifi
        DRIVERS -> XdIcons.chip
        SETTINGS -> XdIcons.gear
    }
}

/** Where the Start menu also leads, beyond the areas. */
enum class XdShortcut { FOLDERS, DIAGNOSTICS, COMPARE, ABOUT }

/** What the frame needs from navigation; the nav host provides it. */
interface XdNavigator {
    fun area(area: XdArea)
    fun shortcut(shortcut: XdShortcut)
    /** Who plays (the guide's header); null before it is known. */
    val gamertag: String? get() = null
    /** The player's picture as the profile screen saved it (an image request); null where they set none. */
    val gamerpic: Any? get() = null
    /** Switch between touch and controller mode from the Start menu. */
    fun toggleInputMode() {}
    /** The side bar and the Start menu show the Xbox 360 Experience switch (the nav host has it). */
    val x360Available: Boolean get() = false
    /** Whether the Xbox 360 Experience is on; read in composition, it follows the choice as it changes. */
    val x360: Boolean get() = false
    /** Turn the Xbox 360 Experience on or off; [open] also goes to the library, where the dashboard shows. */
    fun setX360(on: Boolean, open: Boolean = on) {}
    /** The Xbox 360 Experience's Start menu is the Xbox Guide, which lives on the dashboard: go there and open it. */
    fun openXboxGuide() {}
}

val LocalXdNavigator = staticCompositionLocalOf<XdNavigator> {
    object : XdNavigator {
        override fun area(area: XdArea) {}
        override fun shortcut(shortcut: XdShortcut) {}
    }
}

/** True when the menus swap A and B (the Nintendo layout, U04): hints show the swapped buttons. */
val LocalSwapConfirm = staticCompositionLocalOf { false }

// ---------------------------------------------------------------- B: rail, bottom bar, top bar

@Composable
fun BRail(current: XdArea?, modifier: Modifier = Modifier) {
    // The 2012 dashboard had no side bar: in the Xbox 360 Experience, screens go back to it instead.
    if (XdSkin.x360) return
    val c = Xd.colors
    val nav = LocalXdNavigator.current
    val scroll = rememberScrollState()
    // Its colour runs under a cutout or a side navigation bar; the items stay clear of them.
    Row(modifier.fillMaxHeight().background(c.s1).windowInsetsPadding(WindowInsets.safeDrawing.part(start = true))) {
        Column(
            Modifier
                .width(XdSize.railWidth)
                .fillMaxHeight()
                .windowInsetsPadding(WindowInsets.safeDrawing.part(top = true, bottom = true))
                .verticalScrollFade(scroll)
                .verticalScroll(scroll)
                .padding(top = 10.dp, bottom = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            XdLogo(size = 32.dp, modifier = Modifier.padding(bottom = 8.dp))
            for (a in XdArea.entries) if (a != XdArea.SETTINGS) RailItem(a, a == current, onClick = { nav.area(a) })
            Spacer(Modifier.weight(1f).heightIn(min = 10.dp))
            HorizontalDivider(Modifier.width(34.dp).padding(vertical = 4.dp), thickness = 1.dp, color = c.line)
            RailItem(XdArea.SETTINGS, current == XdArea.SETTINGS, onClick = { nav.area(XdArea.SETTINGS) })
        }
        VerticalDivider(thickness = 1.dp, color = c.line)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun RailItem(
    area: XdArea,
    selected: Boolean,
    modifier: Modifier = Modifier.width(XdSize.railItemWidth),
    compact: Boolean = false,
    onClick: () -> Unit,
) {
    val c = Xd.colors
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val inView = remember { BringIntoViewRequester() }
    LaunchedEffect(selected) { if (selected) { withFrameNanos { }; inView.bringIntoView() } }
    val shape = xdRound(XdRadius.md)
    val bg = when {
        selected -> c.acc.copy(alpha = 0.14f)
        pressed -> c.s2
        else -> Color.Transparent
    }
    Column(
        modifier
            .bringIntoViewRequester(inView)
            .heightIn(min = XdSize.touchMin)
            .focusRing(shape)
            .clip(shape)
            .background(bg)
            .then(if (selected && !XdSkin.x360) Modifier.border(1.dp, c.acc.copy(alpha = 0.42f), shape) else Modifier)
            .clickable(interactionSource = source, indication = null, role = Role.Tab, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = if (compact) 1.dp else 4.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        Icon(area.icon, null, Modifier.size(21.dp), tint = if (selected) c.acc else c.fg3)
        Text(
            stringResource(area.label),
            style = if (compact) XdText.railLabel.copy(fontSize = 10.sp, letterSpacing = (-0.25).sp) else XdText.railLabel,
            color = if (selected) c.acc else c.fg3,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The rail laid along the bottom in portrait, without the optional areas. */
@Composable
fun BBottomBar(current: XdArea?, modifier: Modifier = Modifier) {
    if (XdSkin.x360) return
    val c = Xd.colors
    val nav = LocalXdNavigator.current
    // Above the navigation bar (three buttons or the gesture handle), its colour running under it.
    Column(modifier.fillMaxWidth().background(c.s1).windowInsetsPadding(WindowInsets.safeDrawing.part(bottom = true, start = true, end = true))) {
        HorizontalDivider(thickness = 1.dp, color = c.line)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Six top-level tabs share the 360dp portrait width cleanly without clipping "Multiplayer".
            val item = Modifier.weight(1f)
            for (a in XdArea.entries) if (!a.optional && a != XdArea.SETTINGS) RailItem(a, a == current, item, compact = true, onClick = { nav.area(a) })
            RailItem(XdArea.SETTINGS, current == XdArea.SETTINGS, item, compact = true, onClick = { nav.area(XdArea.SETTINGS) })
        }
    }
}

/** The bar on top of a screen: back, a small cover or icon, title and IDs, actions. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleMono: Boolean = false,
    onBack: (() -> Unit)? = null,
    lead: (@Composable () -> Unit)? = null,
    art: Any? = null,
    portrait: Boolean = false,
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    if (XdSkin.x360) { MetroTopBar(title, modifier, subtitle, subtitleMono, onBack, lead, art, portrait, actions); return }
    val c = Xd.colors
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth()) {
            if (art != null) {
                AsyncImage(art, null, Modifier.matchParentSize().blur(30.dp), contentScale = ContentScale.Crop, alpha = 0.32f)
            }
            Column(Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(start = 10.dp, end = 14.dp, top = 9.dp, bottom = 9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (onBack != null) XdIconButton(XdIcons.back, stringResource(R.string.xd_back), onBack)
                    if (lead != null) Box(Modifier.width(40.dp)) { lead() }
                    Column(Modifier.weight(1f)) {
                        Text(title, style = XdText.h1, color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (subtitle != null) Text(
                            subtitle, style = if (subtitleMono) XdText.mono.copy(fontSize = 11.sp) else XdText.small,
                            color = c.fg3, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp),
                        )
                    }
                    if (actions != null && !portrait) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
                }
                if (actions != null && portrait) {
                    FlowRow(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) { actions() }
                }
            }
        }
        HorizontalDivider(thickness = 1.dp, color = c.line)
    }
}

/**
 * A page's head in the Xbox 360 Experience, as the 2012 dashboard titled its pages: the name big,
 * light and lowercase at the top left, no bar or line under it, and always a way back (to the
 * dashboard, where the screen has none of its own, since there is no side bar). A game's own
 * screens (with its cover) keep the game's name as it is written.
 */
@Composable
private fun MetroTopBar(
    title: String,
    modifier: Modifier,
    subtitle: String?,
    subtitleMono: Boolean,
    onBack: (() -> Unit)?,
    lead: (@Composable () -> Unit)?,
    art: Any?,
    portrait: Boolean,
    actions: (@Composable RowScope.() -> Unit)?,
) {
    val c = Xd.colors
    val nav = LocalXdNavigator.current
    val back = onBack ?: { nav.area(XdArea.GAMES) }
    val name = if (art == null && lead == null) title.lowercase(Locale.getDefault()) else title
    Box(modifier.fillMaxWidth()) {
        if (art != null) {
            AsyncImage(art, null, Modifier.matchParentSize().blur(30.dp), contentScale = ContentScale.Crop, alpha = 0.18f)
        }
        Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 18.dp, top = if (portrait) 10.dp else 14.dp, bottom = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                XdIconButton(XdIcons.back, stringResource(R.string.xd_back), back)
                if (lead != null) Box(Modifier.width(40.dp)) { lead() }
                Column(Modifier.weight(1f)) {
                    Text(name, style = XdText.page.copy(fontSize = if (portrait) 27.sp else 32.sp), color = c.fg,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle != null) Text(
                        subtitle, style = if (subtitleMono) XdText.mono.copy(fontSize = 11.sp) else XdText.small,
                        color = c.fg3, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (actions != null && !portrait) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
            }
            if (actions != null && portrait) Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically, content = actions)
        }
    }
}

/** A screen's background: its colour, or in the Xbox 360 Experience the dashboard's dark grey. */
fun Modifier.xdBackdrop(c: XdColors): Modifier = if (XdSkin.x360) metroBackdrop() else background(c.bg)

/** A heading as the current look writes it: lowercase in the Xbox 360 Experience. */
fun xdHeading(text: String): String = if (XdSkin.x360) text.lowercase(Locale.getDefault()) else text

// ---------------------------------------------------------------- sections

/**
 * One section of a [XdSectionedScreen]: a line in the section list (B) or the big menu (C), and
 * the [content] shown beside it. [goTo] makes the line open another screen instead. [scroll]
 * false hands the whole space to a content that scrolls itself (a lazy list).
 */
class XdSection(
    val id: String,
    val title: String,
    val icon: ImageVector,
    val group: String? = null,
    val badge: String? = null,
    val heading: String? = title,
    val lead: String? = null,
    val goTo: (() -> Unit)? = null,
    val play: Boolean = false,
    val scroll: Boolean = true,
    val content: (@Composable ColumnScope.() -> Unit)? = null,
)

/**
 * Round 2: in-screen jumps remember where they came from. A change of section that does not come
 * from the section list (a link such as "All settings" or "See the patches") adds a step; Back, the
 * controller's B and "‹ Back to …" over the section return to it.
 */
class XdSectionHistory internal constructor(private val stack: MutableState<List<String>>) {
    internal var onSelect: (String) -> Unit = {}
    private var last: String? = null
    private var fromList = false

    /** The section a jump came from; null when there is none to go back to. */
    val previous: String? get() = stack.value.lastOrNull()

    /** A section picked in the section list: a fresh start, nothing to go back to. */
    fun pick(id: String) {
        stack.value = emptyList()
        if (id != last) fromList = true
        onSelect(id)
    }

    fun back() {
        val target = previous ?: return
        stack.value = stack.value.dropLast(1)
        if (target != last) fromList = true
        onSelect(target)
    }

    internal fun observe(selected: String) {
        val before = last
        if (before != null && before != selected && !fromList) stack.value = (stack.value + before).takeLast(8)
        fromList = false
        last = selected
    }
}

@Composable
private fun rememberSectionHistory(selected: String, onSelect: (String) -> Unit): XdSectionHistory {
    val stack = rememberSaveable { mutableStateOf(listOf<String>()) }
    val history = remember { XdSectionHistory(stack) }
    history.onSelect = onSelect
    LaunchedEffect(selected) { history.observe(selected) }
    // B stepping back through the sections sounds as B going back does on the dashboard (silent outside the Xbox 360 Experience).
    val sound = LocalX360Sound.current
    BackHandler(enabled = stack.value.isNotEmpty()) {
        sound(X360Sound.BACK)
        history.back()
    }
    return history
}

/** "‹ Back to Summary" over a section reached by a link. */
@Composable
private fun BackToLink(history: XdSectionHistory, sections: List<XdSection>, modifier: Modifier = Modifier) {
    val id = history.previous ?: return
    val title = sections.firstOrNull { it.id == id }?.title ?: return
    XdLink("‹ " + stringResource(R.string.xd_back_to, title), { history.back() }, modifier.padding(bottom = 8.dp))
}

/** A button hint of the controller bar: glyphs ("A", "LB/RB", "≡"), label, and what a tap does. */
class XdHint(val buttons: String, val label: String, val onClick: (() -> Unit)? = null)

/**
 * A screen of sections, in both frames:
 * - touch (B): rail, top bar, the sections on the left (a row on top in portrait), content right;
 * - controller (C): the cover's colour behind, a big menu of the sections on the left, content
 *   right, button hints at the bottom; LB/RB move between sections, Start opens the menu.
 */
@Composable
fun XdSectionedScreen(
    title: String,
    sections: List<XdSection>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    area: XdArea? = null,
    subtitle: String? = null,
    subtitleMono: Boolean = false,
    onBack: (() -> Unit)? = null,
    lead: (@Composable () -> Unit)? = null,
    headIcon: ImageVector? = null,
    art: Any? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    hints: List<XdHint>? = null,
    overlay: (@Composable BoxScope.() -> Unit)? = null,
    /** Controller mode: pad buttons the screen handles itself (Y favourites…); true = handled. */
    onPad: ((PadButton) -> Boolean)? = null,
) {
    val real = sections.filter { it.goTo == null && it.content != null }
    val current = real.firstOrNull { it.id == selected } ?: real.firstOrNull()
    val history = rememberSectionHistory(selected, onSelect)
    if (Xd.controller) {
        CSectioned(title, sections, current, history, modifier, area, subtitle, onBack, lead, headIcon, art, actions, hints, overlay, onPad)
        return
    }
    val c = Xd.colors
    BoxWithConstraints(modifier.fillMaxSize().xdBackdrop(c)) {
        val portrait = maxHeight > maxWidth
        if (portrait) {
            val stripScroll = rememberScrollState()
            Column(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).windowInsetsPadding(WindowInsets.safeDrawing.part(top = true, start = true, end = true))) {
                    BTopBar(title, subtitle = subtitle, subtitleMono = subtitleMono, onBack = onBack, lead = lead, art = art, portrait = true, actions = actions)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScrollFade(stripScroll)
                            .horizontalScroll(stripScroll)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        for (s in sections) SecNavItem(s, s.id == current?.id, history::pick, compact = true)
                    }
                    HorizontalDivider(thickness = 1.dp, color = c.line)
                    XdPanel(Modifier.weight(1f).fillMaxWidth().then(if (XdSkin.x360) Modifier.padding(start = 48.dp, end = 48.dp, top = 4.dp, bottom = 28.dp) else Modifier)) {
                        SectionBody(current, Modifier.fillMaxSize()) { BackToLink(history, sections) }
                    }
                }
                BBottomBar(area)
            }
        } else {
            val sideWidth = XdLayout.sectionSidebarWidthDp(maxWidth.value).dp
            val sideScroll = rememberScrollState()
            Row(Modifier.fillMaxSize()) {
                BRail(area)
                Column(Modifier.weight(1f).windowInsetsPadding(WindowInsets.safeDrawing.part(top = true, end = true, bottom = true))) {
                    BTopBar(title, subtitle = subtitle, subtitleMono = subtitleMono, onBack = onBack, lead = lead, art = art, actions = actions)
                    XdPanel(Modifier.weight(1f).fillMaxWidth().then(if (XdSkin.x360) Modifier.padding(start = 48.dp, end = 48.dp, top = 4.dp, bottom = 28.dp) else Modifier)) {
                    val c = Xd.colors
                    // Metro: as in the controller layout, the lines down a white left side and
                    // what the chosen one holds on a dark-grey right side.
                    val metro = XdSkin.x360
                    Row(Modifier.fillMaxSize()) {
                        Column((if (metro) Modifier.weight(0.4f).background(Color(0xFFF8F9F8)) else Modifier.width(sideWidth).background(c.s1.copy(alpha = 0.45f)))
                            .fillMaxHeight().verticalScrollFade(sideScroll).verticalScroll(sideScroll)
                            .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(if (metro) 1.dp else 2.dp)) {
                            var lastGroup: String? = null
                            for (s in sections) {
                                if (s.group != null && s.group != lastGroup) {
                                    Text(if (XdSkin.x360) s.group.lowercase(Locale.getDefault()) else s.group.uppercase(Locale.getDefault()),
                                        style = if (XdSkin.x360) XdText.label.copy(fontWeight = FontWeight.Light, fontSize = 15.sp) else XdText.cardHead.copy(fontSize = 10.sp),
                                        color = c.fg3,
                                        modifier = Modifier.padding(start = 10.dp, end = 8.dp, top = if (lastGroup == null) 4.dp else 12.dp, bottom = 4.dp))
                                    lastGroup = s.group
                                }
                                SecNavItem(s, s.id == current?.id, history::pick, compact = false)
                            }
                        }
                        if (metro) {
                            val pane = Modifier.weight(0.6f).fillMaxHeight()
                            XdMetroPanelColors(grey = true) {
                                Box(pane.background(MetroGreyPane)) {
                                    SectionBody(current, Modifier.fillMaxSize()) { BackToLink(history, sections) }
                                }
                            }
                        } else {
                            VerticalDivider(thickness = 1.dp, color = c.line)
                            SectionBody(current, Modifier.weight(1f)) { BackToLink(history, sections) }
                        }
                    }
                    }
                }
            }
        }
        overlay?.invoke(this)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SecNavItem(s: XdSection, selected: Boolean, onSelect: (String) -> Unit, compact: Boolean) {
    val c = Xd.colors
    val select = LocalSelectSound.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val shape = xdRound(10.dp)
    // Round 2: a section chosen by a link scrolls the list (a row in portrait) to it.
    val inView = remember { BringIntoViewRequester() }
    LaunchedEffect(selected) { if (selected) { withFrameNanos { }; inView.bringIntoView() } }
    // Metro lists: the chosen line filled with the green, its words white.
    val metro = XdSkin.x360
    val bg = when {
        selected && metro -> c.acc
        selected -> c.acc.copy(alpha = 0.14f).compositeOver(c.solid(c.s2))
        pressed -> c.s2
        else -> Color.Transparent
    }
    Row(
        Modifier
            .bringIntoViewRequester(inView)
            .then(if (compact) Modifier else Modifier.fillMaxWidth())
            .focusRing(shape)
            .heightIn(min = if (metro) 38.dp else if (compact) 38.dp else 44.dp)
            .clip(shape)
            .background(bg)
            .then(if (selected && !metro) Modifier.border(1.dp, c.acc.copy(alpha = 0.36f), shape) else Modifier)
            .clickable(interactionSource = source, indication = null, role = Role.Tab) { select?.invoke(); s.goTo?.invoke() ?: onSelect(s.id) }
            .semantics { this.selected = selected }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        val on = selected && metro
        Icon(s.icon, null, Modifier.size(17.dp), tint = when { on -> c.onAcc; selected -> c.acc; else -> c.fg3 })
        Text(s.title, style = if (metro) XdText.label else XdText.labelSm, color = when { on -> c.onAcc; selected -> c.fg; else -> c.fg2 },
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = if (compact) Modifier else Modifier.weight(1f))
        when {
            s.goTo != null -> Icon(XdIcons.chevR, null, Modifier.size(14.dp), tint = if (on) c.onAcc else c.fg3)
            s.badge != null -> Text(s.badge, style = XdText.monoNum.copy(fontSize = 10.5.sp), color = if (on) c.onAcc else c.acc)
        }
    }
}

@Composable
private fun SectionBody(section: XdSection?, modifier: Modifier, top: @Composable () -> Unit = {}) {
    val c = Xd.colors
    if (section == null) { Box(modifier); return }
    val head: @Composable ColumnScope.() -> Unit = {
        top()
        if (section.heading != null) Text(xdHeading(section.heading), style = XdText.h2, color = c.fg, modifier = Modifier.padding(bottom = 10.dp))
        if (section.lead != null) Text(section.lead, style = XdText.bodySm, color = c.fg3, modifier = Modifier.readable().padding(bottom = 12.dp))
    }
    if (section.scroll) {
        val scroll = rememberSaveable(section.id, saver = androidx.compose.foundation.ScrollState.Saver) { androidx.compose.foundation.ScrollState(0) }
        Column(modifier.fillMaxHeight().verticalScroll(scroll).padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 26.dp)) {
            head()
            section.content?.invoke(this)
        }
    } else {
        Column(modifier.fillMaxHeight().padding(start = 16.dp, end = 16.dp, top = 14.dp)) {
            head()
            section.content?.invoke(this)
        }
    }
}

/** A screen without sections, in both frames. */
@Composable
fun XdSingleScreen(
    title: String,
    modifier: Modifier = Modifier,
    area: XdArea? = null,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    headIcon: ImageVector = XdIcons.gear,
    actions: (@Composable RowScope.() -> Unit)? = null,
    hints: List<XdHint>? = null,
    scroll: Boolean = true,
    overlay: (@Composable BoxScope.() -> Unit)? = null,
    /** Controller mode: pad buttons the screen handles itself; true = handled. */
    onPad: ((PadButton) -> Boolean)? = null,
    /** False for a modal flow (the folder browser): no rail or bottom bar to wander off mid-way. */
    showNav: Boolean = true,
    /**
     * What goes on the white left side in the Xbox 360 Experience (a summary, the filters, the
     * game list…), the content then on the grey right side. Anywhere else, or in portrait, it is
     * the first thing in the column, before [content].
     */
    side: (@Composable ColumnScope.() -> Unit)? = null,
    /** In the Xbox 360 Experience, the white side's share of the width, and whether it opens with the green icon tile. */
    sideWeight: Float = 0.34f,
    sideTile: Boolean = true,
    /** True when the white side holds its content as it is, without scrolling: a picture then sizes itself to the room there is ([LocalSideFits]). */
    sideFits: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Xd.colors
    if (Xd.controller) {
        CFrame(modifier, art = null, hints = hints ?: defaultHints(sections = false, showMenu = showNav), onPad = onPad, overlay = overlay, allowGuide = showNav, area = area) { _ ->
            Column(Modifier.fillMaxSize()) {
                CHead(title, subtitle, onBack, lead = null, headIcon = headIcon, actions = actions)
                XdPanel(Modifier.weight(1f).fillMaxWidth().then(if (XdSkin.x360) Modifier.padding(start = 48.dp, end = 48.dp, top = 4.dp, bottom = 28.dp) else Modifier)) {
                    SingleBody(side, headIcon, scroll,
                        if (scroll) PaddingValues(start = 22.dp, end = 22.dp, top = 8.dp, bottom = 18.dp) else PaddingValues(start = 22.dp, end = 22.dp, top = 8.dp),
                        sideWeight, sideTile, sideFits, content)
                }
            }
        }
        return
    }
    BoxWithConstraints(modifier.fillMaxSize().xdBackdrop(c)) {
        val portrait = maxHeight > maxWidth
        val body: @Composable (Modifier) -> Unit = { m ->
            Column(
                m.windowInsetsPadding(
                    WindowInsets.safeDrawing.part(
                        top = true,
                        start = portrait || !showNav,
                        end = true,
                        bottom = !portrait || !showNav,
                    )
                )
            ) {
                BTopBar(title, subtitle = subtitle, onBack = onBack, portrait = portrait, actions = actions)
                XdPanel(Modifier.weight(1f).fillMaxWidth().then(if (XdSkin.x360) Modifier.padding(start = 48.dp, end = 48.dp, top = 4.dp, bottom = 28.dp) else Modifier)) {
                    SingleBody(side, headIcon, scroll,
                        if (scroll) PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 24.dp) else PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp),
                        sideWeight, sideTile, sideFits, content)
                }
            }
        }
        when {
            !showNav -> body(Modifier.fillMaxSize())
            portrait -> Column(Modifier.fillMaxSize()) { body(Modifier.weight(1f)); BBottomBar(area) }
            else -> Row(Modifier.fillMaxSize()) { BRail(area); body(Modifier.weight(1f)) }
        }
        overlay?.invoke(this)
    }
}

/** True inside a white left side that does not scroll (see `sideFits` of [XdSingleScreen]): what it holds can size itself to the room, its weight being what is left. */
val LocalSideFits = staticCompositionLocalOf { false }

/**
 * The body of a [XdSingleScreen]. In the Xbox 360 Experience, in landscape, a screen that gives a
 * [side] is laid out as the console laid its pages: a white left side with a green tile of the
 * screen's icon and the side's items, a grey right side with the content (its boxes in the lighter
 * grey). Otherwise one column, the side's items first.
 */
@Composable
private fun SingleBody(
    side: (@Composable ColumnScope.() -> Unit)?,
    icon: ImageVector,
    scroll: Boolean,
    pad: PaddingValues,
    sideWeight: Float,
    sideTile: Boolean,
    sideFits: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val stacked: @Composable ColumnScope.() -> Unit = {
        if (side != null) {
            side()
            Spacer(Modifier.height(12.dp))
        }
        content()
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (XdSkin.x360 && side != null && maxWidth > maxHeight) {
            val c = Xd.colors
            Row(Modifier.fillMaxSize()) {
                val left = Modifier.weight(sideWeight).fillMaxHeight()
                val right = Modifier.weight(1f - sideWeight).fillMaxHeight()
                val sideScroll = rememberScrollState()
                Column(
                    left.background(Color(0xFFF8F9F8)).then(if (sideFits) Modifier else Modifier.verticalScroll(sideScroll))
                        .padding(start = pad.calculateStartPadding(androidx.compose.ui.unit.LayoutDirection.Ltr), end = 14.dp, top = 16.dp, bottom = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (sideTile) Box(Modifier.size(64.dp).background(c.acc), contentAlignment = Alignment.Center) {
                        Icon(icon, null, Modifier.size(34.dp), tint = c.onAcc)
                    }
                    CompositionLocalProvider(LocalSideFits provides sideFits) { side() }
                }
                XdMetroPanelColors(grey = true) {
                    Box(right.background(MetroGreyPane)) {
                        if (scroll) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(pad), content = content)
                        else Column(Modifier.fillMaxSize().padding(pad), content = content)
                    }
                }
            }
        } else if (scroll) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(pad), content = stacked)
        else Column(Modifier.fillMaxSize().padding(pad), content = stacked)
    }
}

// ---------------------------------------------------------------- C: controller frame

/** The deep cover colour, the blurred art and the top/bottom shades behind controller screens. */
@Composable
fun CBackground(art: Any?, modifier: Modifier = Modifier) {
    val c = Xd.colors
    if (XdSkin.x360) {
        // The dashboard's own background behind every page (or the picture the player chose for it).
        Box(modifier.fillMaxSize().metroBackdrop())
        return
    }
    Box(modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF070908), Color(0xFF020303))))) {
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(c.dyn.copy(alpha = 0.62f), Color.Transparent), radius = 1400f)))
        if (art != null) AsyncImage(art, null, Modifier.fillMaxSize().blur(48.dp), contentScale = ContentScale.Crop, alpha = 0.45f)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            0f to Color.Black.copy(alpha = 0.42f), 0.26f to Color.Transparent, 0.58f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.78f))))
    }
}

/** Default hints of a controller screen. */
@Composable
fun defaultHints(sections: Boolean, onMenu: (() -> Unit)? = null, showMenu: Boolean = true): List<XdHint> {
    val swap = LocalSwapConfirm.current
    val list = mutableListOf(
        XdHint(if (swap) "B" else "A", stringResource(R.string.xd_hint_select)),
        XdHint(if (swap) "A" else "B", stringResource(R.string.xd_hint_back)),
    )
    if (sections) list += XdHint("LB/RB", stringResource(R.string.xd_hint_sections))
    list += XdHint("LT/RT", stringResource(R.string.xd_hint_page))
    if (showMenu) list += XdHint("≡", stringResource(R.string.xd_hint_menu), onMenu)
    return list
}

/** Rows LT/RT move the focus by: about a screen of list rows. */
private const val PAGE_STEPS = 6

/** The hints bar along the bottom of controller screens. */
@Composable
fun CHints(hints: List<XdHint>, modifier: Modifier = Modifier, trailing: String? = null, scrim: Boolean = true, height: Dp = 42.dp) {
    val c = Xd.colors
    // A slim bar (a panel's foot) takes smaller glyphs and type.
    val slim = height < 36.dp
    // The Xbox 360 Experience calls the menu button by the pad's name for it.
    val menuLabel = stringResource(R.string.xd_hint_menu)
    val startLabel = stringResource(R.string.xd_hint_start)
    val scroll = rememberScrollState()
    Row(
        modifier.fillMaxWidth().heightIn(min = height)
            // [scrim] false: inside a panel, which has its own background and padding.
            .then(if (scrim && !XdSkin.x360) Modifier.background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f)))) else Modifier)
            .horizontalScrollFade(scroll)
            .horizontalScroll(scroll).padding(horizontal = if (scrim) 20.dp else 0.dp, vertical = if (slim) 0.dp else 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (slim) 16.dp else 14.dp),
    ) {
        for (h in hints) {
            Row(
                // Not clipped in the Xbox 360 Experience: its corners are square anyway, and the clip cut the glyphs' shadows off at a box.
                (if (XdSkin.x360) Modifier else Modifier.clip(xdRound(8.dp)))
                    .heightIn(min = if (slim) 0.dp else 36.dp)
                    .then(if (h.onClick != null) Modifier.clickable(role = Role.Button, onClick = h.onClick).padding(horizontal = 6.dp) else Modifier),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                for (b in h.buttons.split('/')) ButtonGlyph(b, if (slim) 19.dp else 22.dp)
                val label = if (XdSkin.x360 && h.buttons == "\u2261" && h.label == menuLabel) startLabel else h.label
                Text(xdHeading(label), style = XdText.labelSm.copy(fontSize = if (slim) 11.5.sp else 12.5.sp), color = c.fg2, maxLines = 1)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.weight(1f))
            Text(trailing, style = XdText.small, color = c.fg3, maxLines = 1)
        }
    }
}

/** A controller button as on the pad: A green, B red, X blue, Y yellow; shoulders and menus grey. */
@Composable
fun ButtonGlyph(button: String, size: Dp = 22.dp) {
    // The Xbox 360 Experience draws the bumpers as the console does (see [Bumper]).
    if (XdSkin.x360 && (button == "LB" || button == "RB")) {
        Bumper(button, size)
        return
    }
    if (XdSkin.x360 && button in DPAD_ARROWS) {
        DpadGlyph(button, size)
        return
    }
    if (XdSkin.x360 && (button == "LT" || button == "RT")) {
        Trigger(button, size)
        return
    }
    if (XdSkin.x360 && (button == "L3" || button == "R3")) {
        Stick(button, size)
        return
    }
    if (XdSkin.x360 && button == "Back") {
        PadPill(size, back = true)
        return
    }
    if (XdSkin.x360 && (button == "\u2261" || button == "Start")) {
        PadPill(size, back = false)
        return
    }
    val (bg, fg) = when (button) {
        "A" -> Color(0xFF3F9E1B) to Color.White
        "B" -> Color(0xFFD8352A) to Color.White
        "X" -> Color(0xFF1D7FD1) to Color.White
        "Y" -> Color(0xFFE0B015) to (if (XdSkin.x360) Color.White else Color(0xFF1D1600))
        // The Xbox 360 Experience: the pad's own charcoal, as the bumpers, triggers and Back are, so it reads on the light panels
        // as well as the dark floor.
        else -> (if (XdSkin.x360) PadDark else Color.White.copy(alpha = 0.2f)) to Color.White
    }
    val round = button.length == 1 && button[0].isLetter()
    val glyphShape = if (round) CircleShape else xdRound(6.dp)
    Box(
        Modifier.heightIn(min = size).widthIn(min = size).then(if (XdSkin.x360 && bg == PadDark) Modifier.padShadow(glyphShape) else Modifier)
            .clip(glyphShape).background(bg)
            .padding(horizontal = if (round) 0.dp else 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(button, style = XdText.tiny.copy(fontWeight = FontWeight.ExtraBold, fontSize = if (round) (size.value / 2f).sp else 10.sp), color = fg, maxLines = 1)
    }
}

/**
 * LB / RB as the console draws them: a dark shoulder button, flat along the foot with the outer
 * top corner cut away (the left one mirrored), the letters in white. A pale edge keeps it from
 * vanishing on a dark floor.
 */
@Composable
private fun Bumper(label: String, size: Dp) {
    val left = label == "LB"
    val shape = remember(left) { BumperShape(left) }
    val h = size * PAD_SCALE
    Box(
        Modifier.height(h).widthIn(min = h * 1.5f).padShadow(shape).clip(shape).background(PadDark)
            .border(1.dp, Color.White.copy(alpha = 0.3f), shape)
            .padding(start = if (left) 8.dp else 5.dp, end = if (left) 5.dp else 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = XdText.tiny.copy(fontWeight = FontWeight.ExtraBold, fontSize = if (size < 20.dp) 9.sp else 10.sp),
            color = Color.White, maxLines = 1)
    }
}

private const val PAD_SCALE = 0.95f

/**
 * A soft drop shadow for a dark pad glyph, so the charcoal stands off a grey floor as it does on the console: the glyph's own
 * outline drawn once with a blurred shadow layer, behind the glyph (so it goes before the glyph's clip). A blur follows the
 * outline and fades out, where stacked outlines left a hard-edged box.
 */
@Composable
private fun Modifier.padShadow(shape: Shape): Modifier = if (!LocalPadShadow.current) this else drawBehind {
    val outline = shape.createOutline(size, layoutDirection, this)
    drawIntoCanvas { it.drawOutline(outline, padShadowPaint()) }
}

/** False where the dark pad glyphs go without their shadow (the search keyboard's). */
val LocalPadShadow = staticCompositionLocalOf { true }

private fun Density.padShadowPaint(): Paint = Paint().apply {
    color = PadDark
    asFrameworkPaint().setShadowLayer(
        PAD_SHADOW_BLUR.dp.toPx(), 0f, PAD_SHADOW_DROP.dp.toPx(), Color.Black.copy(alpha = PAD_SHADOW_ALPHA).toArgb(),
    )
}
private const val PAD_SHADOW_DROP = 1f
private const val PAD_SHADOW_BLUR = 2.5f
private const val PAD_SHADOW_ALPHA = 0.40f
/** The charcoal of the console's pad and bumpers. */
private val PadDark = Color(0xFF494949)
private val PadDisc = Color(0xFFA0A0A0)
private val DPAD_ARROWS = setOf("\u25C0", "\u25B6", "\u25B2", "\u25BC")

/**
 * A d-pad direction as the console draws it: a round pad (light grey), its dark cross with curved
 * shoulders, and a white triangle on the arm that is meant (◀ ▶ ▲ ▼).
 */
@Composable
private fun DpadGlyph(button: String, size: Dp) {
    val d = size * PAD_SCALE
    Canvas(Modifier.size(d).clip(CircleShape)) {
        val s = this.size.minDimension
        drawRect(PadDisc)
        val c = s / 2f
        val a = s * 0.20f   // half the arm's width
        val f = s * 0.17f   // the curve where two arms meet
        val cross = Path().apply {
            moveTo(c - a, 0f)
            lineTo(c + a, 0f)
            lineTo(c + a, c - a - f)
            quadraticBezierTo(c + a, c - a, c + a + f, c - a)
            lineTo(s, c - a)
            lineTo(s, c + a)
            lineTo(c + a + f, c + a)
            quadraticBezierTo(c + a, c + a, c + a, c + a + f)
            lineTo(c + a, s)
            lineTo(c - a, s)
            lineTo(c - a, c + a + f)
            quadraticBezierTo(c - a, c + a, c - a - f, c + a)
            lineTo(0f, c + a)
            lineTo(0f, c - a)
            lineTo(c - a - f, c - a)
            quadraticBezierTo(c - a, c - a, c - a, c - a - f)
            close()
        }
        drawPath(cross, PadDark)
        val tip = s * 0.09f
        val base = s * 0.30f
        val half = s * 0.115f
        val arrow = Path().apply {
            when (button) {
                "\u25C0" -> { moveTo(tip, c); lineTo(base, c - half); lineTo(base, c + half) }
                "\u25B6" -> { moveTo(s - tip, c); lineTo(s - base, c - half); lineTo(s - base, c + half) }
                "\u25B2" -> { moveTo(c, tip); lineTo(c - half, base); lineTo(c + half, base) }
                else -> { moveTo(c, s - tip); lineTo(c - half, s - base); lineTo(c + half, s - base) }
            }
            close()
        }
        drawPath(arrow, Color.White)
    }
}

/** LT / RT as the console draws them: a dark trigger, its foot sweeping away on the inside, the letters in white. */
@Composable
private fun Trigger(label: String, size: Dp) {
    val left = label == "LT"
    val shape = remember(left) { TriggerShape(left) }
    val h = size * 1.1f
    Box(
        Modifier.height(h).width(h * 0.8f).padShadow(shape).clip(shape).background(PadDark).border(1.dp, Color.White.copy(alpha = 0.3f), shape)
            .padding(bottom = h * 0.12f),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = XdText.tiny.copy(fontWeight = FontWeight.ExtraBold, fontSize = if (size < 20.dp) 8.sp else 9.sp),
            color = Color.White, maxLines = 1)
    }
}

/**
 * The Back and Start buttons as a pad has them: a flat pill in the charcoal of the bumpers and triggers, a little under twice as
 * wide as it is tall (as tall as the lettered buttons beside it). Back, the Guide's button, carries a return arrow (an arrowhead pointing
 * left on a shaft that turns back on itself); Start a filled white arrow pointing right. The menu button's hint is Start. The shapes are drawn here, in the
 * legend's flat style.
 */
@Composable
private fun PadPill(size: Dp, back: Boolean) {
    val h = size * PAD_SCALE
    val shape = RoundedCornerShape(percent = 50)
    Canvas(Modifier.size(h * 1.9f, h).padShadow(shape).clip(shape)) {
        val w = this.size.width
        val ht = this.size.height
        drawRect(PadDark)
        val cx = w / 2f
        val cy = ht / 2f
        if (back) {
            // A return arrow: an open arrowhead pointing left, its shaft running right, turning down and coming back left to a short end.
            val gw = ht * 0.74f
            val gh = ht * 0.44f
            val line = ht * 0.07f
            val ox = cx - gw / 2f + line / 2f
            val oy = cy - gh / 2f + line / 2f
            val iw = gw - line
            val ih = gh - line
            val shaftY = oy + ih * 0.34f
            val backY = oy + ih
            val head = ih * 0.34f
            val right = ox + iw
            val r = ((backY - shaftY) / 2f).coerceAtMost(ih * 0.30f)
            val path = Path().apply {
                moveTo(ox + iw * 0.20f, shaftY - head); lineTo(ox, shaftY); lineTo(ox + iw * 0.20f, shaftY + head)
                moveTo(ox, shaftY)
                lineTo(right - r, shaftY)
                arcTo(androidx.compose.ui.geometry.Rect(right - 2f * r, shaftY, right, shaftY + 2f * r), -90f, 90f, false)
                lineTo(right, backY - r)
                arcTo(androidx.compose.ui.geometry.Rect(right - 2f * r, backY - 2f * r, right, backY), 0f, 90f, false)
                lineTo(ox + iw * 0.42f, backY)
            }
            drawPath(path, Color.White, style = Stroke(width = line, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = StrokeJoin.Round))
        } else {
            val len = ht * 0.30f
            val tall = ht * 0.40f
            val arrow = Path().apply {
                moveTo(cx + len / 2f, cy); lineTo(cx - len / 2f, cy - tall / 2f); lineTo(cx - len / 2f, cy + tall / 2f)
                close()
            }
            // Filled, and edged with a thin round-cornered line so its three corners are soft, not sharp.
            drawPath(arrow, Color.White)
            drawPath(arrow, Color.White, style = Stroke(width = ht * 0.06f, join = StrokeJoin.Round))
        }
    }
}

/** L3 / R3 as the console draws a stick pressed in: a dark cap on its stem, a small arrow above, the side's letter on the cap. */
@Composable
private fun Stick(label: String, size: Dp) {
    val shadow = LocalPadShadow.current
    val h = size * 1.1f
    Box(Modifier.size(h * 0.95f, h), contentAlignment = Alignment.TopCenter) {
        Canvas(Modifier.matchParentSize()) {
            val w = this.size.width
            val ht = this.size.height
            val arrow = Path().apply { moveTo(w * 0.38f, 0f); lineTo(w * 0.62f, 0f); lineTo(w * 0.5f, ht * 0.18f); close() }
            val foot = Path().apply {
                moveTo(w * 0.40f, ht * 0.60f); lineTo(w * 0.60f, ht * 0.60f); lineTo(w * 0.62f, ht * 0.86f)
                lineTo(w * 0.84f, ht); lineTo(w * 0.16f, ht); lineTo(w * 0.38f, ht * 0.86f); close()
            }
            val cap = Path().apply { addOval(androidx.compose.ui.geometry.Rect(0f, ht * 0.24f, w, ht * 0.74f)) }
            val parts = listOf(arrow, foot, cap)
            // The shadow, as the other dark glyphs have it; the glyph itself goes over it.
            if (shadow) drawIntoCanvas { c -> for (p in parts) c.drawPath(p, padShadowPaint()) }
            for (p in parts) drawPath(p, PadDark)
        }
        Text(label.take(1), style = XdText.tiny.copy(fontWeight = FontWeight.ExtraBold, fontSize = if (size < 20.dp) 7.sp else 8.sp),
            color = Color.White, maxLines = 1, modifier = Modifier.padding(top = h * 0.37f))
    }
}

/** The trigger's outline: LT, the foot sweeping up to the right (mirrored for RT). */
private class TriggerShape(private val left: Boolean) : Shape {
    override fun createOutline(size: Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: Density): Outline {
        val w = size.width
        val h = size.height
        val r = w * 0.22f
        fun x(v: Float) = if (left) v else w - v
        val p = Path().apply {
            moveTo(x(0f), r)
            quadraticBezierTo(x(0f), 0f, x(r), 0f)
            lineTo(x(w - r), 0f)
            quadraticBezierTo(x(w), 0f, x(w), r)
            lineTo(x(w), 0.55f * h)
            cubicTo(x(w), 0.80f * h, x(0.60f * w), 0.92f * h, x(0.12f * w), h)
            lineTo(x(0f), h)
            close()
        }
        return Outline.Generic(p)
    }
}

/** The shoulder button's outline: right-hand (RB) with its top-right corner sloping away, or mirrored (LB). */
private class BumperShape(private val left: Boolean) : Shape {
    override fun createOutline(size: Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: Density): Outline {
        val w = size.width
        val h = size.height
        val rt = h * 0.30f
        val rb = h * 0.18f
        fun x(v: Float) = if (left) w - v else v
        val p = Path().apply {
            moveTo(x(rt), 0f)
            lineTo(x(0.72f * w), 0f)
            cubicTo(x(0.86f * w), 0f, x(0.96f * w), 0.16f * h, x(w), 0.42f * h)
            lineTo(x(w), h - rb)
            quadraticBezierTo(x(w), h, x(w - rb), h)
            lineTo(x(rb), h)
            quadraticBezierTo(x(0f), h, x(0f), h - rb)
            lineTo(x(0f), rt)
            quadraticBezierTo(x(0f), 0f, x(rt), 0f)
            close()
        }
        return Outline.Generic(p)
    }
}

/** Head of a controller screen: back, a cover or icon, title and subtitle, actions. */
@Composable
fun CHead(
    title: String,
    subtitle: String?,
    onBack: (() -> Unit)?,
    lead: (@Composable () -> Unit)?,
    headIcon: ImageVector?,
    modifier: Modifier = Modifier,
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    val c = Xd.colors
    val metro = XdSkin.x360
    Row(modifier.fillMaxWidth().padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
        if (onBack != null) XdIconButton(XdIcons.back, stringResource(R.string.xd_back), onBack)
        when {
            lead != null -> Box(Modifier.width(44.dp)) { lead() }
            // Metro pages had no badge before their name.
            metro -> {}
            headIcon != null -> Box(Modifier.size(40.dp).clip(xdRound(12.dp)).background(c.s2), contentAlignment = Alignment.Center) {
                Icon(headIcon, null, Modifier.size(22.dp), tint = c.acc)
            }
        }
        Column(Modifier.weight(1f)) {
            if (metro) Text(if (lead == null) title.lowercase(Locale.getDefault()) else title, style = XdText.page.copy(fontSize = 28.sp), color = c.fg,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            else Text(title, style = XdText.h1.copy(fontSize = 19.sp), color = c.fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = XdText.small, color = c.fg3, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (actions != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

/**
 * The controller frame: background, [content], hints, the Start menu (guide) and the pad keys:
 * Start toggles the guide, LB/RB call [onShoulder] (-1/+1).
 */
@Composable
fun CFrame(
    modifier: Modifier = Modifier,
    art: Any?,
    hints: List<XdHint>,
    onShoulder: ((Int) -> Unit)? = null,
    onPad: ((PadButton) -> Boolean)? = null,
    overlay: (@Composable BoxScope.() -> Unit)? = null,
    allowGuide: Boolean = true,
    area: XdArea? = null,
    content: @Composable BoxScope.(openGuide: () -> Unit) -> Unit,
) {
    var guide by remember { mutableStateOf(false) }
    val sound = LocalX360Sound.current
    // The menu button (Start, or its hint) opens the Start menu with the select sound.
    val openGuide: () -> Unit = { if (allowGuide && !guide) { sound(X360Sound.SELECT); guide = true } }
    val withMenu = if (allowGuide) {
        hints.map { if (it.buttons == "≡" && it.onClick == null) XdHint(it.buttons, it.label, openGuide) else it }
    } else {
        hints.filterNot { it.buttons == "≡" && it.onClick == null }
    }
    val focus = LocalFocusManager.current
    BoxWithConstraints(
        modifier.fillMaxSize()
            .onPreviewKeyEvent { e ->
                when (val b = padButtonOf(e)) {
                    null -> false
                    else -> when {
                        onPad?.invoke(b) == true -> true
                        b == PadButton.START && allowGuide -> { if (guide) { sound(X360Sound.BACK); guide = false } else openGuide(); true }
                        b == PadButton.LB && onShoulder != null -> { onShoulder(-1); true }
                        b == PadButton.RB && onShoulder != null -> { onShoulder(1); true }
                        // Round 2: LT/RT go a page up or down, several rows at once (the list follows).
                        b == PadButton.LT -> { repeat(PAGE_STEPS) { focus.moveFocus(FocusDirection.Up) }; true }
                        b == PadButton.RT -> { repeat(PAGE_STEPS) { focus.moveFocus(FocusDirection.Down) }; true }
                        else -> false
                    }
                }
            },
    ) {
        CBackground(art)
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.part(top = true, bottom = true, end = true, start = true))) {
            Box(Modifier.weight(1f).fillMaxWidth()) { content(openGuide) }
            CHints(withMenu)
        }
        overlay?.invoke(this)
    }
    if (guide && allowGuide) CGuide(onDismiss = { guide = false }, currentArea = area)
}

@Composable
private fun CSectioned(
    title: String,
    sections: List<XdSection>,
    current: XdSection?,
    history: XdSectionHistory,
    modifier: Modifier,
    area: XdArea?,
    subtitle: String?,
    onBack: (() -> Unit)?,
    lead: (@Composable () -> Unit)?,
    headIcon: ImageVector?,
    art: Any?,
    actions: (@Composable RowScope.() -> Unit)?,
    hints: List<XdHint>?,
    overlay: (@Composable BoxScope.() -> Unit)?,
    onPad: ((PadButton) -> Boolean)?,
) {
    val c = Xd.colors
    val onSelect: (String) -> Unit = history::pick
    val real = sections.filter { it.goTo == null && it.content != null }
    val shoulder: (Int) -> Unit = { d ->
        if (real.isNotEmpty()) {
            val i = real.indexOfFirst { it.id == current?.id }.let { if (it < 0) 0 else it }
            onSelect(real[Math.floorMod(i + d, real.size)].id)
        }
    }
    val requesters = remember(sections.map { it.id }) { sections.associate { it.id to FocusRequester() } }
    CFrame(modifier, art, hints ?: defaultHints(sections = true), onShoulder = { d ->
        shoulder(d)
    }, onPad = onPad, overlay = overlay, area = area) { _ ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val portrait = maxHeight > maxWidth
            val menuItem: @Composable (XdSection) -> Unit = { s -> CMenuItem(s, s.id == current?.id, onSelect, requesters.getValue(s.id), portrait) }
            if (portrait) {
                val stripScroll = rememberScrollState()
                Column(Modifier.fillMaxSize()) {
                    CHead(title, subtitle, onBack, lead, headIcon, actions = actions)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScrollFade(stripScroll)
                            .horizontalScroll(stripScroll)
                            .padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) { for (s in sections) menuItem(s) }
                    XdPanel(Modifier.weight(1f).fillMaxWidth().then(if (XdSkin.x360) Modifier.padding(start = 48.dp, end = 48.dp, top = 4.dp, bottom = 28.dp) else Modifier)) {
                        CPanel(current, Modifier.fillMaxSize(), portrait = true) { BackToLink(history, sections) }
                    }
                }
            } else if (XdSkin.x360) {
                // Metro: a box in the middle of the screen with room all round, as the console's
                // settings stood: the page's name over it, the lines down its white left side, and
                // what the chosen one holds on its grey right side.
                Column(Modifier.fillMaxSize().padding(start = maxWidth * 0.08f, end = maxWidth * 0.08f, bottom = maxHeight * 0.07f)) {
                    CHead(title, subtitle, onBack, lead, headIcon, actions = actions)
                    XdPanel(Modifier.weight(1f).fillMaxWidth().padding(top = 2.dp)) {
                        val c = Xd.colors
                        Row(Modifier.fillMaxSize()) {
                            Column(Modifier.weight(0.44f).fillMaxHeight().background(Color(0xFFF8F9F8))) {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 14.dp, end = 10.dp, top = 2.dp, bottom = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                var lastGroup: String? = null
                                for (s in sections) {
                                    if (s.group != null && s.group != lastGroup) {
                                        Text(if (XdSkin.x360) s.group.lowercase(Locale.getDefault()) else s.group.uppercase(Locale.getDefault()),
                                            style = if (XdSkin.x360) XdText.label.copy(fontWeight = FontWeight.Light, fontSize = 15.sp) else XdText.cardHead.copy(fontSize = 10.sp),
                                            color = c.fg3,
                                            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 2.dp))
                                        lastGroup = s.group
                                    }
                                    menuItem(s)
                                }
                            }
                            }
                            val pane = Modifier.weight(0.56f).fillMaxHeight()
                            XdMetroPanelColors(grey = true) {
                                Box(pane.background(MetroGreyPane)) {
                                    CPanel(current, Modifier.fillMaxSize(), portrait = false) { BackToLink(history, sections) }
                                }
                            }
                        }
                    }
                }
            } else {
                val sideWidth = XdLayout.controllerSidebarWidthDp(maxWidth.value).dp
                val sideScroll = rememberScrollState()
                Row(Modifier.fillMaxSize()) {
                    Column(Modifier.width(sideWidth).fillMaxHeight()) {
                        CHead(title, subtitle, onBack, lead, headIcon)
                        Column(
                            Modifier
                                .weight(1f)
                                .verticalScrollFade(sideScroll)
                                .verticalScroll(sideScroll)
                                .padding(start = 14.dp, end = 10.dp, top = 2.dp, bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            var lastGroup: String? = null
                            for (s in sections) {
                                if (s.group != null && s.group != lastGroup) {
                                    Text(if (XdSkin.x360) s.group.lowercase(Locale.getDefault()) else s.group.uppercase(Locale.getDefault()),
                                        style = if (XdSkin.x360) XdText.label.copy(fontWeight = FontWeight.Light, fontSize = 15.sp) else XdText.cardHead.copy(fontSize = 10.sp),
                                        color = c.fg3,
                                        modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 2.dp))
                                    lastGroup = s.group
                                }
                                menuItem(s)
                            }
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        if (actions != null) Row(Modifier.fillMaxWidth().padding(top = 12.dp, end = 22.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically, content = actions)
                        CPanel(current, Modifier.weight(1f), portrait = false) { BackToLink(history, sections) }
                    }
                }
            }
        }
    }
    // The section's menu line takes the focus, so the pad works at once (A, LB/RB, Start).
    LaunchedEffect(current?.id) { current?.id?.let { runCatching { requesters[it]?.requestFocus() } } }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun CMenuItem(s: XdSection, selected: Boolean, onSelect: (String) -> Unit, requester: FocusRequester, portrait: Boolean) {
    val c = Xd.colors
    val select = LocalSelectSound.current
    var focused by remember { mutableStateOf(false) }
    val inView = remember { BringIntoViewRequester() }
    LaunchedEffect(selected, focused) { if (selected || focused) { withFrameNanos { }; inView.bringIntoView() } }
    val shape = xdRound(12.dp)
    Row(
        Modifier
            .bringIntoViewRequester(inView)
            .then(if (portrait) Modifier else Modifier.fillMaxWidth())
            .focusRequester(requester)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused && s.goTo == null && !selected) onSelect(s.id)
            }
            .focusMoveSound()
            .heightIn(min = if (portrait) 40.dp else 46.dp)
            .clip(shape)
            .background(when { focused -> c.acc; selected -> if (XdSkin.x360) c.s3 else Color.White.copy(alpha = 0.13f); else -> Color.Transparent })
            .then(if (selected && !focused && !XdSkin.x360) Modifier.border(1.dp, c.line2, shape) else Modifier)
            .clickable(role = Role.Tab) { select?.invoke(); s.goTo?.invoke() ?: onSelect(s.id) }
            .semantics { this.selected = selected }
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val fg = when { focused -> c.onAcc; selected -> c.fg; else -> c.fg2 }
        Icon(s.icon, null, Modifier.size(19.dp), tint = when { focused -> c.onAcc; selected || s.play -> c.acc; else -> c.fg3 })
        Text(s.title, style = XdText.label.copy(fontSize = if (portrait) 13.5.sp else 14.5.sp), color = fg, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = if (portrait) Modifier else Modifier.weight(1f))
        when {
            s.goTo != null -> Icon(XdIcons.chevR, null, Modifier.size(14.dp), tint = if (focused) c.onAcc else c.fg3)
            s.badge != null -> Text(s.badge, style = XdText.monoNum, color = if (focused) c.onAcc else c.acc)
        }
    }
}

@Composable
private fun CPanel(section: XdSection?, modifier: Modifier, portrait: Boolean, top: @Composable () -> Unit = {}) {
    val c = Xd.colors
    if (section == null) { Box(modifier); return }
    val pad = if (portrait) Modifier.padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 18.dp)
    else Modifier.padding(start = if (XdSkin.x360) 14.dp else 10.dp, end = 22.dp, top = if (XdSkin.x360) 10.dp else 16.dp, bottom = 18.dp)
    val head: @Composable ColumnScope.() -> Unit = {
        top()
        if (section.heading != null) Text(xdHeading(section.heading), style = XdText.h2c, color = c.fg, modifier = Modifier.padding(bottom = if (XdSkin.x360) 6.dp else 12.dp))
        if (section.lead != null) Text(section.lead, style = XdText.bodySm, color = c.fg3, modifier = Modifier.readable().padding(bottom = 12.dp))
    }
    if (section.scroll) {
        val scroll = rememberSaveable(section.id, saver = androidx.compose.foundation.ScrollState.Saver) { androidx.compose.foundation.ScrollState(0) }
        Column(modifier.fillMaxSize().verticalScroll(scroll).then(pad)) { head(); section.content?.invoke(this) }
    } else Column(modifier.fillMaxSize().then(pad)) { head(); section.content?.invoke(this) }
}

/** One line of the Start menu; [area] marks the line that goes to an area (the plain menu marks the one it is on). */
private class GuideEntry(val icon: ImageVector, @androidx.annotation.StringRes val label: Int, val area: XdArea? = null, val action: () -> Unit)

/**
 * The Start menu of controller mode: who plays, the areas, and switching to touch mode. In the Xbox 360 Experience it is
 * drawn as the console's blade.
 */
@Composable
fun CGuide(onDismiss: () -> Unit, library: Boolean = true, onClosing: () -> Unit = {}, currentArea: XdArea? = null) {
    val nav = LocalXdNavigator.current
    val places = buildList {
        // The dashboard has no use for the line that goes back to it.
        if (library) add(GuideEntry(XdIcons.grid, R.string.xd_guide_library, XdArea.GAMES) { nav.area(XdArea.GAMES) })
        if (xendroid.compose.core.AllFilesAccess.isSupported) {
            add(GuideEntry(XdIcons.folder, R.string.lib_menu_folders) { nav.shortcut(XdShortcut.FOLDERS) })
        }
        add(GuideEntry(XdIcons.box, R.string.xd_area_content, XdArea.CONTENT) { nav.area(XdArea.CONTENT) })
        add(GuideEntry(XdIcons.user, R.string.xd_area_profiles, XdArea.PROFILES) { nav.area(XdArea.PROFILES) })
        add(GuideEntry(XdIcons.controller, R.string.xd_area_controls, XdArea.CONTROLS) { nav.area(XdArea.CONTROLS) })
        add(GuideEntry(XdIcons.wifi, R.string.xd_area_multiplayer, XdArea.MULTIPLAYER) { nav.area(XdArea.MULTIPLAYER) })
        add(GuideEntry(XdIcons.chip, R.string.xd_area_drivers, XdArea.DRIVERS) { nav.area(XdArea.DRIVERS) })
        add(GuideEntry(XdIcons.gear, R.string.xd_guide_settings, XdArea.SETTINGS) { nav.area(XdArea.SETTINGS) })
    }
    val tools = listOf(
        GuideEntry(XdIcons.bug, R.string.xd_guide_diagnostics) { nav.shortcut(XdShortcut.DIAGNOSTICS) },
        GuideEntry(XdIcons.ab, R.string.xd_guide_compare) { nav.shortcut(XdShortcut.COMPARE) },
        GuideEntry(XdIcons.info, R.string.xd_guide_about) { nav.shortcut(XdShortcut.ABOUT) },
    )
    val areas = places + tools
    val modes = listOf(
        GuideEntry(XdIcons.hand, R.string.xd_guide_use_touch) { nav.toggleInputMode() },
    )
    val sound = LocalX360Sound.current
    // Backing out of the menu (B or Back, Start, a tap outside it) plays the back sound; a line chosen closes it with the select sound of its own.
    // In the Xbox 360 Experience the blade slides away first ([leaving]), and is dismissed when it is gone.
    var leaving by remember { mutableStateOf(false) }
    val back: () -> Unit = {
        if (XdSkin.x360) {
            if (!leaving) { sound(X360Sound.BACK); leaving = true }
        } else {
            sound(X360Sound.BACK)
            onDismiss()
        }
    }
    // The sounds of the screens' own player: the settings' move as the focus steps from line to line, the select sound for a line chosen.
    // The dashboard has neither (it has its own player), so there the same two sounds play through that.
    val ownMove: (() -> Unit)? = remember(sound) {
        if (!XdSkin.x360) null else {
            var last = 0L
            val step: () -> Unit = {
                val now = android.os.SystemClock.uptimeMillis()
                if (now - last > 70L) {
                    last = now
                    sound(X360Sound.MOVE_SETTINGS)
                }
            }
            step
        }
    }
    val ownSelect: (() -> Unit)? = remember(sound) { if (XdSkin.x360) ({ sound(X360Sound.SELECT); Unit }) else null }
    val select = LocalSelectSound.current ?: ownSelect
    // The line that takes the focus as the menu opens is not a move: the select sound that opened it is heard alone.
    val move = LocalFocusMove.current ?: ownMove
    val openedAt = remember { android.os.SystemClock.uptimeMillis() }
    val moveAfterOpen = remember<(() -> Unit)?>(move) {
        move?.let { m -> { if (android.os.SystemClock.uptimeMillis() - openedAt > 450L) m() } }
    }
    // What is under the menu can start to come back as the blade begins to slide away.
    LaunchedEffect(leaving) { if (leaving) onClosing() }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        if (XdSkin.x360) {
            // The menu draws its own shade and its own coming and going: the window's dim (which came in at once, over the shade) and its
            // fade are left out, or the screen went dark before the blade had moved.
            (androidx.compose.ui.platform.LocalView.current.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.let { w ->
                w.setDimAmount(0f)
                w.setWindowAnimations(-1)
            }
        }
        XdDialogEdgeToEdge()
        CompositionLocalProvider(LocalFocusMove provides moveAfterOpen, LocalSelectSound provides select) {
            if (XdSkin.x360) X360StartMenu(nav.gamertag, nav.gamerpic, areas, modes, leaving, onDismiss, back) else PlainStartMenu(nav.gamertag, places, tools, modes, currentArea, onDismiss, back)
        }
    }
}

@Composable
private fun PlainStartMenu(
    gamertag: String?,
    places: List<GuideEntry>,
    tools: List<GuideEntry>,
    modes: List<GuideEntry>,
    currentArea: XdArea?,
    onDismiss: () -> Unit,
    onBack: () -> Unit,
) {
    // The menu draws its own scrim, which comes up as the drawer slides in.
    (LocalView.current.parent as? DialogWindowProvider)?.window?.setDimAmount(0f)
    val c = Xd.colors
    val swap = LocalSwapConfirm.current
    val reduced = rememberReducedMotion()
    val reveal = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(reduced) {
        if (reduced) reveal.snapTo(1f)
        else reveal.animateTo(1f, tween(XdMotion.NORMAL_MS))
    }
    val first = remember { FocusRequester() }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val density = LocalDensity.current
    var dragPx by remember { mutableFloatStateOf(0f) }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(c.scrim.copy(alpha = c.scrim.alpha * reveal.value))
            .tapOnly(onBack)
            .onPreviewKeyEvent { e -> if (padButtonOf(e) == PadButton.START) { onBack(); true } else false },
    ) {
        val drawerWidth = XdLayout.guideDrawerWidthDp(maxWidth.value).dp
        val drawerWidthPx = with(density) { drawerWidth.toPx() }
        val dismissThresholdPx = with(density) { 72.dp.toPx() }
        val shape = xdRoundCorners(topEnd = 20.dp, bottomEnd = 20.dp)
        val scroll = rememberScrollState()
        val initialFocusIndex = places.indexOfFirst { it.area != null && it.area == currentArea }.let { if (it >= 0) it else 0 }
        Column(
            Modifier
                .fillMaxHeight()
                .width(drawerWidth)
                .graphicsLayer {
                    val slide = (1f - reveal.value) * drawerWidthPx
                    translationX = if (rtl) slide + dragPx.coerceAtLeast(0f) else -slide + dragPx.coerceAtMost(0f)
                }
                .clip(shape)
                .background(Brush.verticalGradient(listOf(Color(0xFF151B18), Color(0xFF0D110F))))
                .border(1.dp, c.panelBorder, shape)
                .tapOnly {}
                .pointerInput(rtl, onBack) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            val closed = if (rtl) dragPx > dismissThresholdPx else dragPx < -dismissThresholdPx
                            dragPx = 0f
                            if (closed) onBack()
                        },
                        onDragCancel = { dragPx = 0f },
                    ) { _, dragAmount ->
                        dragPx = if (rtl) (dragPx + dragAmount).coerceAtLeast(0f) else (dragPx + dragAmount).coerceAtMost(0f)
                    }
                }
                .windowInsetsPadding(WindowInsets.safeDrawing.part(top = true, start = true, bottom = true)),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 18.dp, end = 16.dp, top = 16.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(c.s3), contentAlignment = Alignment.Center) {
                    Icon(XdIcons.user, null, Modifier.size(22.dp), tint = c.fg2)
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        gamertag ?: stringResource(R.string.xd_guide_no_profile),
                        style = XdText.h1.copy(fontSize = 19.sp),
                        color = c.fg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(R.string.xd_guide_active),
                        style = XdText.small,
                        color = c.fg3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                XdLogo(size = 24.dp)
            }
            HorizontalDivider(thickness = 1.dp, color = c.line)
            Column(
                Modifier
                    .weight(1f)
                    .verticalScrollFade(scroll)
                    .verticalScroll(scroll)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    stringResource(R.string.xd_guide_group_nav).uppercase(),
                    style = XdText.cardHead.copy(fontSize = 10.sp),
                    color = c.fg3,
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                )
                places.forEachIndexed { i, item ->
                    val active = item.area != null && item.area == currentArea
                    GuideItem(
                        icon = item.icon,
                        text = stringResource(item.label),
                        active = active,
                        modifier = if (i == initialFocusIndex) Modifier.focusRequester(first) else Modifier,
                    ) { onDismiss(); item.action() }
                }
                HorizontalDivider(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), thickness = 1.dp, color = c.line)
                Text(
                    stringResource(R.string.xd_guide_group_tools).uppercase(),
                    style = XdText.cardHead.copy(fontSize = 10.sp),
                    color = c.fg3,
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 4.dp),
                )
                for (item in tools) {
                    GuideItem(item.icon, stringResource(item.label)) { onDismiss(); item.action() }
                }
                HorizontalDivider(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), thickness = 1.dp, color = c.line)
                for (item in modes) {
                    GuideItem(item.icon, stringResource(item.label)) { onDismiss(); item.action() }
                }
            }
            HorizontalDivider(thickness = 1.dp, color = c.line)
            CHints(
                hints = listOf(XdHint(if (swap) "A" else "B", stringResource(R.string.xd_close), onBack)),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                scrim = false,
            )
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

/**
 * The Start menu in the Xbox 360 Experience: the console's guide blade docked at the left over the dimmed screen. The player's
 * picture and name above it, a light column of lines with the chosen one in green, the buttons under it.
 */
@Composable
private fun X360StartMenu(gamertag: String?, picture: Any?, areas: List<GuideEntry>, modes: List<GuideEntry>, leaving: Boolean, onDismiss: () -> Unit, onBack: () -> Unit) {
    val first = remember { FocusRequester() }
    val slide = remember { Animatable(0f) }
    val name = gamertag?.ifBlank { null } ?: stringResource(R.string.x360_player)
    val shade = Shadow(Color.Black.copy(alpha = 0.6f), Offset(0f, 2f), 4f)
    val swap = LocalSwapConfirm.current
    // The blade slides in from the left edge as the shade comes up under it; the first line takes the focus once it is laid out (asked
    // before that, in a window that has only just opened, it was not given).
    LaunchedEffect(Unit) {
        launch { slide.animateTo(1f, tween(260, easing = X360Ease)) }
        withFrameNanos { }
        runCatching { first.requestFocus() }
    }
    // Leaving: the blade slides back out, the shade goes with it, and the menu is dismissed when it is gone.
    LaunchedEffect(leaving) {
        if (leaving) {
            slide.animateTo(0f, tween(190))
            onDismiss()
        }
    }
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .drawBehind { drawRect(Color.Black.copy(alpha = 0.74f * slide.value)) }
            .tapOnly { if (!leaving) onBack() }
            // Start closes it; while it is going nothing else is taken.
            .onPreviewKeyEvent { e ->
                when {
                    leaving -> true
                    padButtonOf(e) == PadButton.START -> { onBack(); true }
                    else -> false
                }
            },
    ) {
        val panelW = minOf(340.dp, maxWidth * 0.86f)
        Column(
            Modifier.fillMaxHeight().width(panelW)
                .graphicsLayer {
                    val p = slide.value
                    translationX = -(1f - p) * panelW.toPx() * 0.5f
                    // It is there before it has finished moving, so it slides in, not fades in.
                    alpha = (p * 2.2f).coerceAtMost(1f)
                }
                .tapOnly {}
                .windowInsetsPadding(WindowInsets.safeDrawing.part(top = true, start = true, bottom = true))
                .padding(start = 10.dp, top = 12.dp, bottom = 6.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(end = 12.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                X360Gamerpic(picture, Modifier.size(46.dp).border(2.dp, Color.White))
                Column(Modifier.weight(1f)) {
                    Text(
                        name, style = x360Style(20.dp, FontWeight.SemiBold).copy(shadow = shade), color = Color.White,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(R.string.xd_guide_active), style = x360Style(13.dp).copy(shadow = shade),
                        color = Color.White.copy(alpha = 0.7f), maxLines = 1,
                    )
                }
                GuideRing(24.dp)
            }
            Row(
                Modifier.weight(1f).fillMaxWidth()
                    // A soft shade where the blade meets the dimmed screen.
                    .drawBehind {
                        val reach = 14.dp.toPx()
                        drawRect(
                            Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.3f), Color.Transparent), startX = size.width, endX = size.width + reach),
                            Offset(size.width, 0f), Size(reach, size.height),
                        )
                    },
            ) {
                // The spine of the blade, with no name on it.
                Box(Modifier.width(16.dp).fillMaxHeight().background(GuideSpine))
                Column(Modifier.weight(1f).fillMaxHeight().background(GuidePaper).verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                    areas.forEachIndexed { i, e ->
                        X360StartLine(e, if (i == 0) Modifier.focusRequester(first) else Modifier) { onDismiss(); e.action() }
                    }
                    Spacer(Modifier.height(10.dp))
                    modes.forEach { e -> X360StartLine(e, Modifier) { onDismiss(); e.action() } }
                }
            }
            CHints(
                listOf(
                    XdHint(if (swap) "B" else "A", stringResource(R.string.xd_hint_select)),
                    XdHint(if (swap) "A" else "B", stringResource(R.string.xd_hint_back)),
                ),
                Modifier.padding(top = 4.dp), scrim = false, height = 34.dp,
            )
        }
    }
}

/** A line of the Xbox 360 Start menu: ink on the light column, white on green where the focus is. */
@Composable
private fun X360StartLine(entry: GuideEntry, modifier: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val select = LocalSelectSound.current
    val ink = if (focused) Color.White else X360Colors.ink
    Row(
        modifier.fillMaxWidth().heightIn(min = 46.dp)
            .onFocusChanged { focused = it.isFocused }.focusMoveSound()
            .background(if (focused) X360Colors.green else Color.Transparent)
            .then(if (focused) Modifier else Modifier.drawBehind {
                drawLine(Color(0x24000000), Offset(0f, size.height - 1f), Offset(size.width, size.height - 1f), 1f)
            })
            .clickable(role = Role.Button) { select?.invoke(); onClick() }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(entry.icon, null, Modifier.size(22.dp), tint = if (focused) Color.White else Color(0xFF4A4F4D))
        Text(
            stringResource(entry.label).capitalized(), style = x360Style(18.dp, if (focused) FontWeight.SemiBold else FontWeight.Normal),
            color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun GuideItem(
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val c = Xd.colors
    var focused by remember { mutableStateOf(false) }
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val inView = remember { BringIntoViewRequester() }
    LaunchedEffect(focused) { if (focused) { withFrameNanos { }; inView.bringIntoView() } }
    val shape = xdRound(XdRadius.md)
    val bg = when {
        focused -> c.acc
        active -> c.acc.copy(alpha = 0.14f)
        pressed -> c.s2
        else -> Color.Transparent
    }
    Row(
        modifier
            .bringIntoViewRequester(inView)
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .focusMoveSound()
            .heightIn(min = XdSize.touchMin)
            .clip(shape)
            .background(bg)
            .then(if (active && !focused) Modifier.border(1.dp, c.acc.copy(alpha = 0.36f), shape) else Modifier)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .semantics { if (active) this.selected = true }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, null, Modifier.size(19.dp), tint = when { focused -> c.onAcc; active -> c.acc; else -> c.fg3 })
        Text(
            text,
            style = XdText.label.copy(fontSize = 14.5.sp),
            color = when { focused -> c.onAcc; active -> c.fg; else -> c.fg2 },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Insets helper: only the given sides of these insets. */
fun WindowInsets.part(top: Boolean = false, bottom: Boolean = false, start: Boolean = false, end: Boolean = false): WindowInsets {
    var acc: WindowInsetsSides? = null
    fun add(s: WindowInsetsSides) { acc = acc?.plus(s) ?: s }
    if (top) add(WindowInsetsSides.Top)
    if (bottom) add(WindowInsetsSides.Bottom)
    if (start) add(WindowInsetsSides.Start)
    if (end) add(WindowInsetsSides.End)
    return acc?.let { this.only(it) } ?: WindowInsets(0, 0, 0, 0)
}

/** Provides [navigator] and the A/B swap to the frames below. */
@Composable
fun ProvideXdNavigation(navigator: XdNavigator, swapConfirm: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalXdNavigator provides navigator, LocalSwapConfirm provides swapConfirm, content = content)
}
