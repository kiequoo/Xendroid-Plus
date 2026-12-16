package xendroid.compose.ui.ingame

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlinx.coroutines.delay
import xendroid.compose.R
import xendroid.compose.ui.design.GameCover
import xendroid.compose.ui.design.XdIcons
import xendroid.compose.ui.x360.X360Colors
import xendroid.compose.ui.x360.X360LoadingRing
import xendroid.compose.ui.x360.x360Style

/*
 * The Xbox 360 Experience's page for a game that is starting: the dashboard's own backdrop with a dark rim and two soft
 * lights on it (one green rising from a corner, one pale at the other), the cover in a white frame, the name large and light,
 * and the four stages as lines of the dashboard's lists, the one going on now with the console's ring turning at its left and
 * bold words, over a green bar that fills a step at a time with a sheen going along it. Drawn in code: none of the
 * console's art.
 */

/** The brighter green of what is done and of the page's small caps, readable on the dark. */
private val Lime = Color(0xFF8BDB57)

/** A soft dark shadow under the words, so they hold against the light parts of the backdrop. */
private fun TextStyle.lit(): TextStyle = copy(shadow = Shadow(Color.Black.copy(alpha = 0.6f), Offset(0f, 2f), 6f))

/** Where the page's parts start, after the window's own fade (the activity's, 0.5 s): the cover first, then each part a beat after the last. */
private const val ArriveFrom = 160L
private const val ArriveBeat = 70L

/**
 * The page's arrival: the part at place [order] waits its turn, then fades in while it slides (by [dx], [dy]) to where it
 * belongs, so the page builds up (cover, name, stages one by one, bar, chips) instead of appearing at once.
 */
@Composable
private fun Modifier.arrive(order: Int, dx: Dp = 0.dp, dy: Dp = 16.dp): Modifier {
    val t = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(ArriveFrom + order * ArriveBeat)
        t.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
    }
    return graphicsLayer {
        alpha = t.value
        translationX = (1f - t.value) * dx.toPx()
        translationY = (1f - t.value) * dy.toPx()
    }
}

/** The lights over the backdrop: a dark rim, a green glow from the bottom left and a pale one at the top right. */
@Composable
internal fun X360LoadingLights() {
    Box(
        Modifier.fillMaxSize()
            // The dashboard's backdrop is light grey at its horizon, so a dark veil over all of it keeps white words readable.
            .background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.72f), 0.5f to Color.Black.copy(alpha = 0.62f), 1f to Color.Black.copy(alpha = 0.80f)))
            .drawBehind {
                drawRect(Brush.radialGradient(
                    listOf(X360Colors.green.copy(alpha = 0.30f), Color.Transparent),
                    center = Offset(size.width * 0.16f, size.height * 1.06f), radius = size.width * 0.62f,
                ))
                drawRect(Brush.radialGradient(
                    listOf(Color.White.copy(alpha = 0.06f), Color.Transparent),
                    center = Offset(size.width * 0.92f, size.height * 0.04f), radius = size.width * 0.52f,
                ))
            },
    )
}

/** The page's content: the cover, then the name, who signs in, the stages, the bar and what the game starts with. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BoxScope.X360GameLoadingBody(
    status: BootStatus,
    started: Map<BootStatus.Stage, Long>,
    art: File?,
    name: String?,
    smart: Boolean,
    details: LoadingDetails?,
    portrait: Boolean,
) {
    val steps = bootStepLines(status, started)
    val who = listOfNotNull(
        details?.profile?.let { stringResource(R.string.xd_boot_signs_in, it) },
        details?.titleId?.let { stringResource(R.string.xd_boot_title, it) },
    ).joinToString(" \u00B7 ")
    val cover: @Composable (Dp) -> Unit = { w ->
        if (art != null) Box(
            Modifier.arrive(0, dx = if (portrait) 0.dp else (-28).dp, dy = if (portrait) 20.dp else 0.dp)
                .width(w).shadow(16.dp, RectangleShape).background(Color.White).padding(3.dp),
        ) {
            GameCover(art, name.orEmpty(), smart, radius = 0.dp)
        }
    }
    val body: @Composable ColumnScope.() -> Unit = {
        Row(Modifier.arrive(1), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            X360LoadingRing(Modifier.size(26.dp))
            Text(
                stringResource(R.string.xd_boot_opening, status.seconds).uppercase(),
                style = x360Style(13.dp, FontWeight.SemiBold).copy(letterSpacing = 1.6.sp).lit(), color = Lime,
            )
        }
        if (!name.isNullOrBlank()) Text(
            name, style = x360Style(if (portrait) 30.dp else 38.dp, FontWeight.Light).lit(), color = Color.White,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.arrive(2),
        )
        if (who.isNotEmpty()) Text(who, style = x360Style(14.dp).lit(), color = Color.White.copy(alpha = 0.82f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.arrive(3))
        Box(Modifier.arrive(3).padding(top = 8.dp, bottom = 6.dp).widthIn(max = 560.dp).fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.28f)))
        Column(Modifier.widthIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) { steps.forEachIndexed { i, line -> StepLineRow(line, Modifier.arrive(4 + i)) } }
        X360LoadBar(bootProgress(status.stage), Modifier.arrive(8).widthIn(max = 560.dp).padding(top = 14.dp))
        if (status.seconds >= BOOT_STILL_WORKING_SECONDS) {
            Text(
                stringResource(R.string.boot_still_working), style = x360Style(13.dp).lit(), color = Color.White.copy(alpha = 0.78f),
                modifier = Modifier.widthIn(max = 560.dp).padding(top = 8.dp),
            )
        }
        // The row's place is kept while the chips are being read, so nothing on the page moves when they come.
        FlowRow(
            Modifier.arrive(9).padding(top = 12.dp).widthIn(max = 560.dp).heightIn(min = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (details != null) {
                details.badges.forEachIndexed { i, b -> LoadChip(b, accent = false, icon = if (i == 0) XdIcons.chip else null) }
                if (details.ownSettings > 0) LoadChip(
                    pluralStringResource(R.plurals.xd_boot_own_settings, details.ownSettings, details.ownSettings), accent = true, icon = null,
                )
                if (details.withOptions) LoadChip(stringResource(R.string.xd_boot_with_options), accent = true, icon = XdIcons.sliders)
            }
        }
    }
    val scroll = rememberScrollState()
    if (portrait) {
        Column(
            Modifier.align(Alignment.Center).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 26.dp, vertical = 70.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            cover(150.dp)
            Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = body)
        }
    } else {
        Row(
            Modifier.align(Alignment.Center).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 56.dp, vertical = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(36.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            cover(180.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp), content = body)
        }
    }
}

/** One stage, as a line of the dashboard's lists: the one going on now has the ring turning and bold white words, no fill behind it. */
@Composable
private fun StepLineRow(s: StepLine, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            when {
                s.now -> X360LoadingRing(Modifier.fillMaxSize())
                s.done -> Icon(XdIcons.checkCircle, null, Modifier.fillMaxSize(), tint = Lime)
                else -> Box(Modifier.size(18.dp).border(2.dp, Color.White.copy(alpha = 0.42f), CircleShape))
            }
        }
        Text(
            s.text, style = x360Style(17.dp, if (s.now) FontWeight.SemiBold else FontWeight.Normal).lit(),
            color = when { s.now -> Color.White; s.done -> Color.White.copy(alpha = 0.95f); else -> Color.White.copy(alpha = 0.58f) },
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        if (s.took != null) Text(s.took, style = x360Style(13.dp).lit(), color = Color.White.copy(alpha = if (s.now) 0.9f else 0.7f))
    }
}

/** A flat chip for what the game starts with (the driver, the limit, the resolution...); the green one for its own settings. */
@Composable
private fun LoadChip(text: String, accent: Boolean, icon: ImageVector?) {
    Row(
        Modifier.background(if (accent) X360Colors.green else Color.White.copy(alpha = 0.16f))
            .then(if (accent) Modifier else Modifier.border(1.dp, Color.White.copy(alpha = 0.30f)))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(14.dp), tint = Color.White)
        Text(text, style = x360Style(12.5.dp), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The bar: the green fills to [progress] (a step at a time, eased), with a soft glow under it and a sheen that goes along it. */
@Composable
private fun X360LoadBar(progress: Float, modifier: Modifier = Modifier) {
    // It starts empty and fills once the page has built up, rather than showing a part-filled bar at once.
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(ArriveFrom + 8 * ArriveBeat + 250L); armed = true }
    val shown by animateFloatAsState(if (armed) progress.coerceIn(0f, 1f) else 0f, tween(700), label = "boot-bar")
    val sheen = rememberInfiniteTransition(label = "boot-sheen")
    val along by sheen.animateFloat(-0.25f, 1.25f, infiniteRepeatable(tween(1700, easing = LinearEasing), RepeatMode.Restart), label = "boot-sheen-x")
    Canvas(modifier.fillMaxWidth().height(10.dp)) {
        drawRect(Color.White.copy(alpha = 0.20f))
        val w = (size.width * shown).coerceAtLeast(1f)
        val lift = 4.dp.toPx()
        drawRect(X360Colors.green.copy(alpha = 0.22f), topLeft = Offset(0f, -lift), size = Size(w, size.height + 2 * lift))
        drawRect(Brush.horizontalGradient(listOf(X360Colors.greenDeep, X360Colors.green, Lime), 0f, w), size = Size(w, size.height))
        clipRect(0f, 0f, w, size.height) {
            val at = size.width * along
            val half = 60.dp.toPx()
            drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.45f), Color.Transparent), at - half, at + half), size = Size(w, size.height))
        }
    }
}
