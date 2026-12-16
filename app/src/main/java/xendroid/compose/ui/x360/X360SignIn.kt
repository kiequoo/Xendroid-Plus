package xendroid.compose.ui.x360

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay
import xendroid.compose.R
import xendroid.compose.ui.design.XdLogo

/**
 * The sign-in notice's timeline, in milliseconds from the moment it appears: the closed ring slides up, the pill opens
 * out from it and the name arrives; after a hold the name goes, the pill closes round the ring, where the ring stands
 * at its left end, and the ring slides down from there.
 */
internal object X360SignInTimeline {
    const val RISE_MS = 480f
    const val RING_START = 240f
    const val RING_MS = 700f
    const val OPEN_START = 620f
    const val OPEN_MS = 560f
    const val TEXT_START = 840f
    const val TEXT_MS = 440f
    /** The name starts to go. */
    const val HOLD_END = 4000f
    const val TEXT_OUT_MS = 260f
    const val CLOSE_START = 4100f
    const val CLOSE_MS = 520f
    const val LEAVE_START = 4700f
    const val LEAVE_MS = 480f
    const val TOTAL_MS = LEAVE_START + LEAVE_MS
    /** The ball in the ring changes from the app's mark to a console while the name reads... */
    const val SWAP_START = 1500f
    /** ...and changes back to the mark well before the pill closes. */
    const val SWAP_BACK_START = 3100f
    /** One change, mark out and the other in. */
    const val SWAP_MS = 520f

    fun phase(t: Float, start: Float, length: Float): Float = ((t - start) / length).coerceIn(0f, 1f)

    /** 0 below the screen's edge, 1 in place. */
    fun rise(t: Float): Float = X360Ease.transform(phase(t, 0f, RISE_MS))

    /** How much of the ring is drawn. */
    fun ring(t: Float): Float = X360Ease.transform(phase(t, RING_START, RING_MS))

    /** 0 while the pill is closed round the ring, 1 when it is open; it opens, stays and closes again. */
    fun open(t: Float): Float =
        X360Ease.transform(phase(t, OPEN_START, OPEN_MS)) * (1f - X360Ease.transform(phase(t, CLOSE_START, CLOSE_MS)))

    /** The name arriving, and going again. */
    fun text(t: Float): Float = X360Ease.transform(phase(t, TEXT_START, TEXT_MS)) * (1f - phase(t, HOLD_END, TEXT_OUT_MS))

    /** 0 while it stays, 1 once it has sunk away. */
    fun leave(t: Float): Float = phase(t, LEAVE_START, LEAVE_MS)

    /** 0 while the green sweeps round, then 1 as it lets go of all but the player's own quarter. */
    fun settle(t: Float): Float = phase(t, RING_START + RING_MS + 100f, 360f)

    /** A short brightening as the ring closes. */
    fun flash(t: Float): Float = sin(PI * phase(t, RING_START + RING_MS - 60f, 480f)).toFloat()

    /** What the ball shows, 0 for the app's mark and 1 for the console: the first half of a change takes one out, the second brings the other in. */
    fun swap(t: Float): Float =
        X360Ease.transform(phase(t, SWAP_START, SWAP_MS)) - X360Ease.transform(phase(t, SWAP_BACK_START, SWAP_MS))
}

/**
 * The console's sign-in notice, drawn here in the console's greys: a ring holding the app's own mark slides up from
 * the bottom edge with a green sweep going round it, then a charcoal pill opens out from it and the player's name
 * reads "signed in". The ball in the ring changes: the app's mark, then a console, then the mark again. After a
 * few seconds the name goes, the pill closes round the ring again and it slides down.
 * The console placed its notice at the bottom centre; none of its art is used. [onDone] when it has gone. Takes no input.
 */
@Composable
internal fun X360SignIn(name: String, onDone: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)) {
        val m = remember(maxWidth, maxHeight) { X360Metrics.of(maxWidth, maxHeight) }
        SignInPill(m, name, onDone)
    }
}

@Composable
private fun BoxScope.SignInPill(m: X360Metrics, name: String, onDone: () -> Unit) {
    val clock = remember { Animatable(0f) }
    val sound = LocalX360Sound.current
    val text = stringResource(R.string.x360_signed_in, name)
    LaunchedEffect(Unit) {
        clock.animateTo(X360SignInTimeline.TOTAL_MS, tween(X360SignInTimeline.TOTAL_MS.toInt(), easing = LinearEasing))
        onDone()
    }
    // The sound loads while the startup plays; a start too quick for it tries again for a moment.
    LaunchedEffect(Unit) {
        repeat(15) {
            if (sound(X360Sound.LOGIN)) return@LaunchedEffect
            delay(100)
        }
    }
    val shape = RoundedCornerShape(percent = 50)
    val height = m.px(62f)
    val lift = m.px(34f)
    // The pill's width when open and the ring's (its height), as last measured: the closing is anchored to the ring.
    val sizes = remember { IntArray(2) }
    Box(
        Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = lift)
            .graphicsLayer {
                val t = clock.value
                val away = (height + lift).toPx()
                val rise = X360SignInTimeline.rise(t)
                val leave = X360SignInTimeline.leave(t)
                translationY = (1f - rise) * away + X360Ease.transform(leave) * away
                alpha = rise * (1f - leave)
                // The box is centred, so as the pill narrows it would close round its own middle and take the ring there;
                // moved back the other way it closes onto the ring, which stays where it stood at the pill's left end.
                val closing = X360Ease.transform(X360SignInTimeline.phase(t, X360SignInTimeline.CLOSE_START, X360SignInTimeline.CLOSE_MS))
                translationX = -(sizes[0] - sizes[1]).coerceAtLeast(0) * closing / 2f
            }
            .semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = text
            },
    ) {
        // The pill is as wide as the ring when closed and opens out from the middle, its contents kept to the left and
        // clipped by the edge as it goes.
        Box(
            Modifier
                // A faint pale glow round the pill, drawn as a few outlines growing outwards.
                .drawBehind {
                    val step = 1.1.dp.toPx()
                    for (i in 4 downTo 1) {
                        val g = i * step
                        drawRoundRect(
                            Color.White.copy(alpha = 0.03f),
                            topLeft = Offset(-g, -g),
                            size = Size(size.width + 2f * g, size.height + 2f * g),
                            cornerRadius = CornerRadius(size.height / 2f + g),
                        )
                    }
                }
                .height(height)
                .clip(shape)
                .background(PILL)
                .border(1.dp, PILL_EDGE, shape)
                .layout { measurable, constraints ->
                    val body = measurable.measure(constraints.copy(minWidth = 0))
                    val open = X360SignInTimeline.open(clock.value)
                    sizes[0] = body.width
                    sizes[1] = body.height
                    val width = body.height + ((body.width - body.height) * open).roundToInt()
                    layout(width, body.height) { body.placeRelative(0, 0) }
                },
        ) {
            Row(
                Modifier
                    .height(height)
                    .widthIn(max = m.px(430f))
                    .padding(start = m.px(3f), end = m.px(28f)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(m.px(14f)),
            ) {
                SignInBadge(m) { clock.value }
                Text(
                    text,
                    style = x360Style(m.px(19f), FontWeight.Normal),
                    color = X360Colors.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = m.px(250f)).graphicsLayer {
                        val p = X360SignInTimeline.text(clock.value)
                        alpha = p
                        translationX = (1f - p) * 16.dp.toPx()
                    },
                )
            }
        }
    }
}

// The console notice's greys, as it was drawn: a flat charcoal pill with a slightly darker edge, a black ring in
// four grey quarters, a silver ball (a dark one with the icon on its back).
private val PILL = Color(0xFF535152)
private val PILL_EDGE = Color(0xFF3F3D3E)
private val RING_DARK = Color(0xFF161416)
private val RING_GREY = Color(0xFF9D9B9C)
private val RING_GREEN = Color(0xFF8CD24A)

/**
 * A black ring in four grey quarters with a silver ball inside. A green sweep goes once round the ring, clockwise from
 * the top, and settles on the top left quarter, the player's own; the app's mark comes up on the ball, which later
 * changes to a console and back ([SignInBall]).
 */
@Composable
private fun SignInBadge(m: X360Metrics, time: () -> Float) {
    val d = m.px(56f)
    Box(
        Modifier.size(d).drawBehind {
            val t = time()
            val sweep = 360f * X360SignInTimeline.ring(t)
            val settle = X360SignInTimeline.settle(t)
            val flash = X360SignInTimeline.flash(t)
            val s = size.minDimension
            val c = Offset(size.width / 2f, size.height / 2f)
            drawCircle(RING_DARK)
            val line = s * 0.12f
            val r = s * 0.435f
            val arc = Size(2f * r, 2f * r)
            val at = Offset(c.x - r, c.y - r)
            for (k in 0..3) {
                val from = k * 90f + 5f
                val start = -90f + from
                drawArc(RING_GREY, start, 80f, false, topLeft = at, size = arc, style = Stroke(line))
                val lit = (sweep - from).coerceIn(0f, 80f)
                if (lit > 0f) {
                    // The top left quarter, the last the sweep reaches, is the one that stays lit.
                    val keep = if (k == 3) 1f else 1f - settle
                    drawArc(RING_GREEN.copy(alpha = (0.2f + 0.3f * flash) * keep), start, lit, false, topLeft = at, size = arc, style = Stroke(line * 1.9f))
                    drawArc(RING_GREEN.copy(alpha = keep), start, lit, false, topLeft = at, size = arc, style = Stroke(line))
                }
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        SignInBall(d * 0.67f, d * 0.5f, time)
    }
}

/**
 * The silver ball in the ring's middle. The app's mark comes up on it with the ring. While the name reads the ball goes
 * flat black as the mark shrinks away and a flat white upright game console takes its place; later the console goes, the ball
 * turns silver and the mark comes back: a change, not a turn.
 */
@Composable
private fun SignInBall(size: Dp, logo: Dp, time: () -> Float) {
    Box(
        Modifier.size(size).drawBehind {
            val r = this.size.minDimension / 2f
            drawCircle(
                Brush.radialGradient(
                    listOf(Color(0xFFF4F4F4), Color(0xFFB6B6B6), Color(0xFF6C6C6C)),
                    center = Offset(center.x - r * 0.35f, center.y - r * 0.4f),
                    radius = r * 1.55f,
                ),
                radius = r,
                center = center,
            )
        },
        contentAlignment = Alignment.Center,
    ) {
        // The black the ball takes on for the console, over the silver.
        Box(
            Modifier.matchParentSize()
                .graphicsLayer { alpha = X360SignInTimeline.swap(time()).coerceIn(0f, 1f) }
                .drawBehind { drawCircle(Color.Black, radius = this.size.minDimension / 2f, center = center) },
        )
        XdLogo(size = logo, modifier = Modifier.graphicsLayer {
            val t = time()
            val p = X360SignInTimeline.ring(t)
            val out = (X360SignInTimeline.swap(t) * 2f).coerceIn(0f, 1f)
            alpha = p * (1f - out)
            val k = (0.8f + 0.2f * p) * (1f - 0.3f * out)
            scaleX = k
            scaleY = k
        })
        Box(
            Modifier.size(logo)
                .graphicsLayer {
                    val inn = (X360SignInTimeline.swap(time()) * 2f - 1f).coerceIn(0f, 1f)
                    alpha = inn
                    val k = 0.7f + 0.3f * inn
                    scaleX = k
                    scaleY = k
                }
                .drawBehind { drawConsoleIcon() },
        )
    }
}

/**
 * A game console standing upright as a flat white icon for the black ball: a tall slim body with its round power
 * button cut out of it in black. A plain shape drawn here, not anyone's artwork.
 */
private fun DrawScope.drawConsoleIcon() {
    val h = size.minDimension * 1.04f
    val bw = h * 0.3f
    val left = center.x - bw / 2f
    val top = center.y - h / 2f
    drawRoundRect(Color.White, Offset(left, top), Size(bw, h), CornerRadius(bw * 0.12f))
    // the power button, a little below the middle
    drawCircle(Color.Black, bw * 0.17f, Offset(center.x, top + h * 0.64f))
}
