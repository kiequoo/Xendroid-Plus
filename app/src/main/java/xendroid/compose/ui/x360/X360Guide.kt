package xendroid.compose.ui.x360

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.SystemClock
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xendroid.compose.R
import xendroid.compose.ui.library.LibraryData
import xendroid.compose.ui.library.LibraryFilter
import xendroid.compose.ui.library.playedAgo
import xendroid.compose.ui.settings.SettingsSectionIds
import xendroid.compose.gamepad.NavRepeat
import xendroid.compose.ui.design.LocalSwapConfirm
import xendroid.compose.ui.design.LocalXdNavigator
import xendroid.compose.ui.design.PadButton
import xendroid.compose.ui.design.XdArea
import xendroid.compose.ui.design.XdIcons
import xendroid.compose.ui.design.padButtonOf

/** One line of the Guide: what it says, its glyph, and what it does (the Guide closes first). */
internal class X360GuideItem(
    val label: String,
    val icon: ImageVector,
    val detail: String? = null,
    val sound: X360Sound = X360Sound.SELECT,
    /** Stays open after (a switch flipped in place). */
    val keepOpen: Boolean = false,
    val onActivate: () -> Unit,
)

/** A tab of the Guide: its name and its lines; [isPlayer] is the player's own, named after the player and the one the Guide opens on. */
internal class X360GuideTab(val label: String, val items: List<X360GuideItem>, val isPlayer: Boolean = false)

/** How far the Guide dims the dashboard behind it. */
private const val GUIDE_DIM = 0.74f
/** How long the legend has to itself before the Guide starts to slide away. */
private const val GUIDE_CLOSE_LEAD_MS = 70L
/** How far the shade of a side blade reaches in from its left and right edges. */
private const val GUIDE_SHADE_LEFT_DP = 12f
private const val GUIDE_SHADE_RIGHT_DP = 9f

/**
 * The Guide, opened from anywhere on the dashboard with the Back key (or Select + Start, the Xbox / Home
 * button where the controller sends it, or a tap on the player in the corner), laid out as the console's
 * blade over the dimmed dashboard: the guide's name, the player's tile, and the battery and ring with
 * the clock under them across the top; under them the player's tab in the middle, a light column of lines with the chosen one in
 * green and the player's name up its side, and the neighbouring tabs as dark strips either side
 * with their names turned on end; the buttons along the foot. Left and right (or LB / RB) change
 * tab, up and down move, A chooses, B or Back + Start again closes it. An original recreation of
 * the console's guide, after DashX360's by ZivvoZ.
 */
@Composable
internal fun X360Guide(
    m: X360Metrics,
    profileName: String,
    profileLine: String,
    tabs: List<X360GuideTab>,
    onClose: () -> Unit,
    /** The Guide has begun to slide away (onClose follows when it is gone), so what it covered can start coming back. */
    onClosing: () -> Unit = {},
    /** The player's picture, if they set one. */
    profilePicture: Any? = null,
) {
    if (tabs.isEmpty()) return
    val sound = LocalX360Sound.current
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val repeat = remember { NavRepeat() }
    var tab by remember { mutableIntStateOf(tabs.indexOfFirst { it.isPlayer }.coerceAtLeast(0)) }
    var item by remember { mutableIntStateOf(0) }
    val slide = remember { Animatable(0f) }
    val items = tabs[tab].items

    LaunchedEffect(Unit) {
        runCatching { focus.requestFocus() }
        slide.animateTo(1f, tween(260, easing = X360Ease))
    }

    fun close() {
        sound(X360Sound.CLOSE)
        // The legend under the Guide starts to return first: a short lead, then the Guide slides away over it.
        onClosing()
        scope.launch {
            delay(GUIDE_CLOSE_LEAD_MS)
            slide.animateTo(0f, tween(180))
            onClose()
        }
    }

    fun choose(i: Int) {
        val it = items.getOrNull(i) ?: return
        item = i
        sound(it.sound)
        if (it.keepOpen) it.onActivate()
        else {
            onClose()
            it.onActivate()
        }
    }

    fun toTab(t: Int) {
        if (t !in tabs.indices) { sound(X360Sound.EDGE); return }
        sound(if (t > tab) X360Sound.CHANNEL_NEXT else X360Sound.CHANNEL_PREV)
        tab = t
        item = 0
    }

    BackHandler { close() }

    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = slide.value }
            .background(Color.Black.copy(alpha = GUIDE_DIM))
            .pointerInput(Unit) { detectTapGestures { close() } }
            .focusRequester(focus)
            .onPreviewKeyEvent { e ->
                val code = e.nativeKeyEvent.keyCode
                // Back (B) goes through to the BackHandler, down and up.
                if (code == AndroidKeyEvent.KEYCODE_BACK) return@onPreviewKeyEvent false
                val dir = when (code) {
                    AndroidKeyEvent.KEYCODE_DPAD_LEFT -> 1
                    AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> 2
                    AndroidKeyEvent.KEYCODE_DPAD_UP -> 3
                    AndroidKeyEvent.KEYCODE_DPAD_DOWN -> 4
                    else -> 0
                }
                if (dir != 0) {
                    if (e.type == KeyEventType.KeyUp) repeat.release()
                    else if (e.type == KeyEventType.KeyDown && repeat.press(dir, SystemClock.uptimeMillis())) when (dir) {
                        1 -> toTab(tab - 1)
                        2 -> toTab(tab + 1)
                        3 -> if (item > 0) { sound(X360Sound.MOVE_SETTINGS); item-- } else sound(X360Sound.EDGE)
                        4 -> if (item < items.lastIndex) { sound(X360Sound.MOVE_SETTINGS); item++ } else sound(X360Sound.EDGE)
                    }
                    return@onPreviewKeyEvent true
                }
                if (e.type != KeyEventType.KeyDown || e.nativeKeyEvent.repeatCount != 0) return@onPreviewKeyEvent true
                when {
                    code == AndroidKeyEvent.KEYCODE_DPAD_CENTER || code == AndroidKeyEvent.KEYCODE_ENTER -> choose(item)
                    code == AndroidKeyEvent.KEYCODE_BUTTON_MODE -> close()
                    else -> when (padButtonOf(e)) {
                        PadButton.LB -> toTab(tab - 1)
                        PadButton.RB -> toTab(tab + 1)
                        else -> {}
                    }
                }
                // The Guide keeps every other key while it is open.
                true
            }
            .focusable(),
    ) {
        val refW = if (m.portrait) 720f else 1280f
        val panelW = if (m.portrait) 680f else 720f
        val rowH = 46f
        val bodyH = GUIDE_ROWS * rowH + 20f
        val headingOf = { t: X360GuideTab -> if (t.isPlayer) profileName else t.label.titled() }
        Column(
            Modifier
                .offset(m.canvasX + m.px((refW - panelW) / 2f), m.canvasY + m.px(if (m.portrait) 200f else 46f))
                .width(m.px(panelW))
                .graphicsLayer { translationY = (1f - slide.value) * m.px(24f).toPx() }
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            GuideHead(m, rememberClockText(), profileName, profileLine, profilePicture)
            Row(Modifier.fillMaxWidth().height(m.px(bodyH))) {
                // The tabs before this one, each a strip with its name down it.
                GuideStrips(m, (0 until tab).map { headingOf(tabs[it]) }) { toTab(it) }
                Row(Modifier.weight(1f).fillMaxHeight().background(GuidePaper)) {
                    Box(Modifier.width(m.px(54f)).fillMaxHeight().background(GuideSpine), contentAlignment = Alignment.TopCenter) {
                        GuideVerticalText(
                            headingOf(tabs[tab]).capitalized(), x360Style(m.px(26f).coerceAtLeast(13.dp), FontWeight.Normal),
                            X360Colors.ink, readsUp = false, modifier = Modifier.padding(top = m.px(GUIDE_NAME_TOP)),
                        )
                    }
                    Column(Modifier.weight(1f).fillMaxHeight().padding(vertical = m.px(10f))) {
                        items.take(GUIDE_ROWS).forEachIndexed { i, it ->
                            val on = i == item
                            Row(
                                Modifier.fillMaxWidth().height(m.px(rowH))
                                    .background(if (on) X360Colors.green else Color.Transparent)
                                    .then(if (on) Modifier else Modifier.drawBehind {
                                        drawLine(Color(0x24000000), Offset(0f, size.height - 1f), Offset(size.width, size.height - 1f), 1f)
                                    })
                                    .pointerInput(tab, i) { detectTapGestures { choose(i) } }
                                    .padding(horizontal = m.px(14f)),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(m.px(14f)),
                            ) {
                                Icon(it.icon, null, Modifier.size(m.px(24f)), tint = if (on) Color.White else Color(0xFF4A4F4D))
                                Text(
                                    it.label.capitalized(), style = x360Style(m.px(20f).coerceAtLeast(12.dp), if (on) FontWeight.SemiBold else FontWeight.Normal),
                                    color = if (on) Color.White else X360Colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                                )
                                it.detail?.let { d ->
                                    Text(
                                        d,
                                        style = x360Style(m.px(16f).coerceAtLeast(11.dp)),
                                        color = if (on) Color.White.copy(alpha = 0.92f) else X360Colors.inkSoft,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = minOf(160.dp, m.px(180f))),
                                    )
                                }
                            }
                        }
                    }
                }
                // The tabs after it.
                GuideStrips(m, ((tab + 1) until tabs.size).map { headingOf(tabs[it]) }) { toTab(tab + 1 + it) }
            }
            GuideLegend(m)
        }
    }
}

/** How far down a blade its name starts, in reference pixels: the same on the open blade and the strips either side. */
private const val GUIDE_NAME_TOP = 17f

/** The lines a tab shows at most: the blade is as tall as its fullest tab. */
private const val GUIDE_ROWS = 9

internal val GuidePaper = Color(0xFFE9ECEB)
internal val GuideSpine = Color(0xFFD5D9D8)

/** The blades either side of the open one, as the console's guide draws them: one flat blue-grey (read off its picture). */
internal val GuideBlade = Color(0xFF4F5B67)
private val GuideBladeEmpty = Color(0xFF2E3231)

/** Upper-case first letter, as the guide writes its names (the rest of the dashboard writes them in lower case). */
internal fun String.capitalized(): String = replaceFirstChar { it.uppercase() }

private val GUIDE_TITLE_LOWER_WORDS = setOf(
    "e", "de", "do", "da", "dos", "das", "em", "no", "na", "nos", "nas",
    "ao", "aos", "com", "por", "sem", "para", "um", "uma", "uns", "umas",
    "and", "or", "of", "in", "on", "to", "for", "the", "a", "an", "&",
)

/** A blade's name as the console writes it: each word capitalized, except short connectors and prepositions mid-title. */
internal fun String.titled(): String = split(' ').mapIndexed { i, w ->
    val lower = w.lowercase()
    if (i == 0 || (w.length >= 3 && lower !in GUIDE_TITLE_LOWER_WORDS)) w.capitalized() else lower
}.joinToString(" ").capitalized()

/** The top of the blade: the guide's name, the player's tile in the middle, the ring and the time. */
@Composable
private fun GuideHead(m: X360Metrics, clock: String, profileName: String, profileLine: String, picture: Any?) {
    val shade = Shadow(Color.Black.copy(alpha = 0.6f), Offset(0f, 2f), 4f)
    Box(Modifier.fillMaxWidth().height(m.px(64f)).padding(bottom = m.px(8f))) {
        Text(
            stringResource(R.string.x360_guide_title), style = x360Style(m.px(24f).coerceAtLeast(13.dp), FontWeight.SemiBold).copy(shadow = shade),
            color = Color.White, maxLines = 1, modifier = Modifier.align(Alignment.CenterStart),
        )
        X360Gamerpic(
            picture,
            Modifier.align(Alignment.Center).size(m.px(52f)).border(m.px(2f).coerceAtLeast(1.dp), Color.White)
                .semantics { contentDescription = "$profileName, $profileLine" },
        )
        GuideCorner(m, clock, Modifier.align(Alignment.CenterEnd))
    }
}

/**
 * The top right of the blade as the console draws it: the battery and the ring of light, the time under them. The battery is the
 * device's own, and is left out where the device does not say.
 */
@Composable
internal fun GuideCorner(m: X360Metrics, clock: String?, modifier: Modifier = Modifier) {
    val shade = Shadow(Color.Black.copy(alpha = 0.6f), Offset(0f, 2f), 4f)
    val battery = rememberGuideBattery()
    Column(modifier, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(m.px(2f))) {
        Row(horizontalArrangement = Arrangement.spacedBy(m.px(9f)), verticalAlignment = Alignment.CenterVertically) {
            battery?.let { GuideBatteryIcon(m, it) }
            GuideRing(m.px(24f))
        }
        if (!clock.isNullOrBlank()) Text(
            clock, style = x360Style(m.px(18f).coerceAtLeast(11.dp), FontWeight.Light).copy(shadow = shade),
            color = Color.White, maxLines = 1,
        )
    }
}

/** The device's battery: its charge in percent, and whether it is on a charger. */
internal class GuideBattery(val percent: Int, val charging: Boolean)

/** The battery as the console's pad shows it: a case with four bars, red when nearly flat, green while it charges. */
@Composable
private fun GuideBatteryIcon(m: X360Metrics, battery: GuideBattery) {
    // One bar to a quarter: 1 up to 25 %, 4 above 75 %.
    val bars = if (battery.percent <= 5) 0 else ((battery.percent + 24) / 25).coerceIn(1, 4)
    val color = when {
        battery.charging -> Color(0xFF6CC24A)
        battery.percent <= 15 -> Color(0xFFE04A3F)
        else -> Color.White
    }
    val description = stringResource(R.string.x360_guide_battery, battery.percent)
    Canvas(Modifier.size(m.px(34f), m.px(15f)).semantics { contentDescription = description }) {
        val line = (size.height * 0.1f).coerceAtLeast(1f)
        val nub = size.width * 0.07f
        val bodyW = size.width - nub - line / 2f
        drawRoundRect(
            color = color, topLeft = Offset(line / 2f, line / 2f), size = Size(bodyW - line / 2f, size.height - line),
            cornerRadius = CornerRadius(size.height * 0.16f), style = Stroke(line),
        )
        drawRect(color, Offset(size.width - nub, size.height * 0.32f), Size(nub, size.height * 0.36f))
        val pad = line * 2.2f
        val gap = line * 1.3f
        val barW = (bodyW - pad * 2f - gap * 3f) / 4f
        for (i in 0 until bars) drawRect(
            color, Offset(pad + i * (barW + gap), pad), Size(barW, size.height - pad * 2f),
        )
    }
}

/** The device's battery, kept up to date while the Guide is on screen; null where the device gives no reading. */
@Composable
internal fun rememberGuideBattery(): GuideBattery? {
    val context = LocalContext.current
    var battery by remember { mutableStateOf<GuideBattery?>(null) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) { battery = readGuideBattery(intent) }
        }
        // A sticky broadcast: the registration itself returns the latest reading.
        battery = readGuideBattery(
            ContextCompat.registerReceiver(context, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED),
        )
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    return battery
}

private fun readGuideBattery(intent: Intent?): GuideBattery? {
    intent ?: return null
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    if (level < 0 || scale <= 0) return null
    return GuideBattery((level * 100 / scale).coerceIn(0, 100), intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
}

/** The console's ring of light: four arcs, the player's quarter lit ([idle] the other three: pale on the dark, darker on a light ground). */
@Composable
internal fun GuideRing(diameter: Dp, idle: Color = Color.White.copy(alpha = 0.32f)) {
    Canvas(Modifier.size(diameter)) {
        val w = size.minDimension * 0.2f
        for (i in 0 until 4) drawArc(
            color = if (i == 0) X360Colors.green else idle,
            startAngle = -165f + i * 90f, sweepAngle = 60f, useCenter = false,
            topLeft = Offset(w / 2f, w / 2f), size = Size(size.width - w, size.height - w), style = Stroke(w),
        )
    }
}

/** A neighbouring tab: a dark strip with its name turned on end, a tap goes to it; empty past the last tab. */
@Composable
internal fun GuideStrip(m: X360Metrics, label: String?, width: Float, readsUp: Boolean, fontPx: Float = 24f, onTap: () -> Unit) {
    Box(
        Modifier.width(m.px(width)).fillMaxHeight()
            .background(if (label == null) GuideBladeEmpty else GuideBlade)
            // Each blade shades its edges where it meets the next, softer at the right, and a dark line and a faint light one
            // run down the left edge: strips side by side read as separate blades.
            .drawBehind {
                val edge = GUIDE_SHADE_LEFT_DP.dp.toPx()
                drawRect(
                    Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.15f), Color.Transparent), startX = 0f, endX = edge),
                    Offset.Zero, Size(edge, size.height),
                )
                val rear = GUIDE_SHADE_RIGHT_DP.dp.toPx()
                drawRect(
                    Brush.horizontalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.09f)), startX = size.width - rear, endX = size.width),
                    Offset(size.width - rear, 0f), Size(rear, size.height),
                )
                val line = 1.dp.toPx()
                drawRect(Color.Black.copy(alpha = 0.4f), Offset.Zero, Size(line, size.height))
                drawRect(Color.White.copy(alpha = 0.1f), Offset(line, 0f), Size(line, size.height))
            }
            .pointerInput(label) { detectTapGestures { if (label != null) onTap() } },
        // The name starts near the top of the blade and reads down it, as the console draws it.
        contentAlignment = Alignment.TopCenter,
    ) {
        if (label != null) GuideVerticalText(
            label.capitalized(), x360Style(m.px(fontPx).coerceAtLeast(11.dp), FontWeight.Normal), Color.White.copy(alpha = 0.85f), readsUp,
            modifier = Modifier.padding(top = m.px(GUIDE_NAME_TOP)),
        )
    }
}

/**
 * Every tab on one side of the open one as dark strips side by side, in their order (the console shows all of its
 * blades, not just the next): the first at the outer edge, the nearest to the open one at the inner edge. They share a
 * set room, so the more there are the narrower each is. A tap goes to that tab ([onTap] gets its place in [labels]).
 * No tab on this side: nothing is drawn there, and the open blade takes the room.
 */
@Composable
internal fun GuideStrips(m: X360Metrics, labels: List<String>, onTap: (Int) -> Unit) {
    val base = if (m.portrait) 46f else 56f
    if (labels.isEmpty()) return
    val each = (base * 1.6f / labels.size).coerceIn(base * 0.55f, base)
    Row(Modifier.fillMaxHeight()) {
        labels.forEachIndexed { i, label ->
            GuideStrip(m, label, each, readsUp = false, fontPx = minOf(24f, each * 0.58f)) { onTap(i) }
        }
    }
}

/** [text] turned on end: reading upward, or downward; its box is the turned one, and it ends with an ellipsis where the height runs out. */
@Composable
internal fun GuideVerticalText(text: String, style: TextStyle, color: Color, readsUp: Boolean, modifier: Modifier = Modifier) {
    Text(
        text, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = modifier.layout { measurable, constraints ->
            val along = if (constraints.hasBoundedHeight) constraints.maxHeight else Constraints.Infinity
            val placeable = measurable.measure(Constraints(maxWidth = along))
            layout(placeable.height, placeable.width) {
                placeable.placeWithLayer((placeable.height - placeable.width) / 2, (placeable.width - placeable.height) / 2) {
                    rotationZ = if (readsUp) -90f else 90f
                }
            }
        },
    )
}

/** The buttons along the foot: A and B (swapped where the menus are), and LB / RB for the tabs. */
@Composable
private fun GuideLegend(m: X360Metrics) {
    val swap = LocalSwapConfirm.current
    Row(
        Modifier.fillMaxWidth().padding(top = m.px(12f)).padding(horizontal = m.px(18f), vertical = m.px(9f)),
        horizontalArrangement = Arrangement.spacedBy(m.px(28f)), verticalAlignment = Alignment.CenterVertically,
    ) {
        GuideHint(m, if (swap) "B" else "A", stringResource(R.string.x360_select))
        GuideHint(m, if (swap) "A" else "B", stringResource(R.string.x360_back))
        Row(horizontalArrangement = Arrangement.spacedBy(m.px(6f)), verticalAlignment = Alignment.CenterVertically) {
            for (bumper in listOf("LB", "RB")) Box(
                Modifier.height(m.px(24f)).clip(RoundedCornerShape(m.px(7f))).background(Color(0xFF8A8F8D)).padding(horizontal = m.px(8f)),
                contentAlignment = Alignment.Center,
            ) { Text(bumper, style = x360Style(m.px(14f).coerceAtLeast(10.dp), FontWeight.SemiBold), color = Color.White, maxLines = 1) }
            Text(stringResource(R.string.x360_guide_tabs).capitalized(), style = x360Style(m.px(18f).coerceAtLeast(11.dp)), color = Color.White, maxLines = 1)
        }
    }
}

/**
 * What the Guide, when it is up over another screen (Settings, controls, diagnostics...), asks of the dashboard for the lines
 * that only the dashboard can do: the nav host goes back to it, and it does this once it is up.
 */
internal sealed interface X360GuideAsk {
    class Play(val stableId: String) : X360GuideAsk
    class OpenView(val filterKey: String, val query: String) : X360GuideAsk
    object SignInOrOut : X360GuideAsk
    object FindAllArt : X360GuideAsk
    object Home : X360GuideAsk
}

/** One-shot: set by the Guide over another screen, taken by the dashboard. */
internal object X360GuideRequest {
    var ask by mutableStateOf<X360GuideAsk?>(null)
}

@Composable
internal fun GuideHint(m: X360Metrics, button: String, label: String) {
    val color = when (button) { "A" -> Color(0xFF4C9A2A); "B" -> Color(0xFFC1372F); "X" -> Color(0xFF2F63B8); else -> Color(0xFFC9A227) }
    Row(horizontalArrangement = Arrangement.spacedBy(m.px(8f)), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(m.px(26f)).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
            Text(button, style = x360Style(m.px(16f).coerceAtLeast(10.dp), FontWeight.SemiBold), color = Color.White, maxLines = 1)
        }
        Text(label.capitalized(), style = x360Style(m.px(18f).coerceAtLeast(11.dp)), color = Color.White, maxLines = 1)
    }
}

/** The time as the phone writes it (12 or 24 hours), kept up to date every minute. */
@Composable
internal fun rememberClockText(): String {
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(60_000L - now % 60_000L + 50L)
        }
    }
    return remember(now) { android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(now)) }
}

/**
 * The Guide's tabs: games & apps (your last five games, then the way into all of them, your pins
 * and home), profile (who plays and the controllers), settings (the app's settings, preferences,
 * the sounds, leaving the experience, turning off).
 */
@Composable
internal fun x360GuideTabs(
    data: LibraryData,
    soundsOn: Boolean,
    actions: X360PageActions,
    home: () -> Unit,
    /** Box art for every game, looked up online. */
    findAllArt: () -> Unit,
): List<X360GuideTab> {
    val context = LocalContext.current
    val nav = LocalXdNavigator.current
    val links = actions.links
    val recent = data.shown(LibraryFilter.Recent, "").take(5)
    return listOf(
        X360GuideTab(stringResource(R.string.x360_guide_games), buildList {
            for (g in recent) add(X360GuideItem(g.name, XdIcons.play, playedAgo(data.played(g)), X360Sound.LAUNCH) { actions.play(g) })
            add(X360GuideItem(stringResource(R.string.x360_my_games), XdIcons.grid, sound = X360Sound.OPEN) { actions.openView(LibraryFilter.All, "") })
            add(X360GuideItem(stringResource(R.string.x360_pins), XdIcons.pin, sound = X360Sound.OPEN) { actions.openView(LibraryFilter.Favorites, "") })
            add(X360GuideItem(stringResource(R.string.x360_boxart_all), XdIcons.image, stringResource(R.string.x360_boxart_all_sub)) { findAllArt() })
            add(X360GuideItem(stringResource(R.string.x360_tab_home), XdIcons.home, sound = X360Sound.BACK) { home() })
        }),
        X360GuideTab(stringResource(R.string.x360_profile), isPlayer = true, items = listOf(
            X360GuideItem(stringResource(R.string.x360_pick_title), XdIcons.user, stringResource(R.string.x360_pick_guide_sub), X360Sound.OPEN) { actions.signInOrOut() },
            X360GuideItem(stringResource(R.string.x360_profiles), XdIcons.user, stringResource(R.string.x360_profiles_sub)) { links.onOpenProfiles() },
            X360GuideItem(stringResource(R.string.x360_multiplayer), XdIcons.wifi) {
                XdArea.entries.firstOrNull { it.name == "MULTIPLAYER" }?.let { nav.area(it) }
                    ?: links.onOpenSettingsSection(SettingsSectionIds.MULTIPLAYER)
            },
            X360GuideItem(stringResource(R.string.x360_phone), XdIcons.phone) { links.onOpenPhoneController() },
            X360GuideItem(stringResource(R.string.x360_controller_test), XdIcons.controller) { links.onOpenControllerTest() },
            X360GuideItem(stringResource(R.string.x360_controls), XdIcons.dpad) { links.onOpenControls() },
            X360GuideItem(stringResource(R.string.x360_touch), XdIcons.hand) { links.onOpenTouchEditor() },
        )),
        X360GuideTab(stringResource(R.string.x360_tab_settings), listOf(
            X360GuideItem(stringResource(R.string.x360_system), XdIcons.gear) { links.onOpenSettings() },
            X360GuideItem(stringResource(R.string.x360_preferences), XdIcons.sliders) { links.onOpenSettingsSection(SettingsSectionIds.INTERFACE) },
            X360GuideItem(
                stringResource(if (soundsOn) R.string.x360_sounds_on else R.string.x360_sounds_off),
                if (soundsOn) XdIcons.speaker else XdIcons.mute, sound = X360Sound.TOGGLE, keepOpen = true,
            ) { X360ExperienceStore.setSoundsEnabled(context, !soundsOn) },
            X360GuideItem(stringResource(R.string.x360_standard), XdIcons.exit, stringResource(R.string.x360_standard_sub), X360Sound.CLOSE) { links.onExitExperience() },
            X360GuideItem(stringResource(R.string.x360_turn_off), XdIcons.power, sound = X360Sound.CLOSE) { actions.turnOff() },
        )),
    )
}
