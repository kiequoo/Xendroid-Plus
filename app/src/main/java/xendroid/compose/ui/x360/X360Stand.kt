package xendroid.compose.ui.x360

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos

/*
 * Where an avatar stands and how it hovers, as the social page and the profile picker both set it: the same
 * figure, the same float when it is the one selected.
 */

/** The profile signed in on the dashboard (its id), whose avatar the pages show; null before it is known. */
internal val LocalX360PlayerXuid = compositionLocalOf<String?> { null }

/** How long one slow swell of the hover takes, in nanoseconds. */
private const val BOB_NANOS = 3_000_000_000.0

/**
 * How high a figure hovers, as a fraction of its own height, while [focused]: up on a spring, so it overshoots a
 * little and settles, and the same coming down; a [pressed] figure is set most of the way back to the floor, as a
 * tile sinks under a finger. While it hovers it also swells slowly up and down, driven by the frame clock and only
 * while selected. The result is read while drawing (the figure's layer, its shadow), so the hover never
 * recomposes the page.
 */
@Composable
internal fun rememberX360Lift(focused: Boolean, pressed: Boolean = false): () -> Float {
    val rise = animateFloatAsState(
        when {
            pressed -> 0.35f
            focused -> 1f
            else -> 0f
        },
        spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessLow), label = "x360-float",
    )
    val bob = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(focused) {
        if (focused) {
            val start = withFrameNanosOnce()
            while (true) {
                val t = withFrameNanosOnce() - start
                bob.floatValue = ((1.0 - cos(2.0 * PI * t / BOB_NANOS)) / 2.0).toFloat()
            }
        }
    }
    return remember(rise, bob) { { x360Hover(rise.value, bob.floatValue) } }
}

/**
 * Profile [xuid]'s avatar (or the plain figure) standing with its head at [headY] and its feet at [feetY], measured from
 * the top of the box this is placed in, and its feet [centre] across it. The picture the figure is drawn in has
 * room round it for the poses it takes, so it is sized and set from where the head and the feet fall in it. It is
 * unbounded: the picture is taller than the page when the feet stand below the tiles, and a plain size would
 * cut it to the page's height.
 *
 * A figure that comes and goes ([cast]) runs in from the left edge of the screen or out past the right one, so its
 * picture is made wide enough to reach [reachLeft] and [reachRight] from where its feet stand (the distances to those
 * edges; 0 where it does not need to).
 */
@Composable
internal fun BoxScope.X360StandingAvatar(
    xuid: String?,
    centre: Dp,
    headY: Dp,
    feetY: Dp,
    lift: () -> Float,
    mood: AvatarMood = AvatarMood.NORMAL,
    cast: AvatarCast? = null,
    reachLeft: Dp = 0.dp,
    reachRight: Dp = 0.dp,
    /** The figure is up (see [X360Avatar]'s). */
    onReady: () -> Unit = {},
) {
    // Where the figure's head and feet fall in its picture, told by the avatar once it is read.
    var fit by remember(xuid) { mutableStateOf(AvatarFit.FIGURE) }
    val figH = (feetY - headY) / (fit.feet - fit.head)
    val top = headY - figH * fit.head
    val boxW = figH * 0.5f
    // The picture reaches as far each way as the figure has to run, and no wider than that.
    val aspect = (maxOf(reachLeft, reachRight) * 2.4f / figH).coerceIn(X360_AVATAR_ASPECT, X360_STAGE_ASPECT_MAX)
    // The picture is wider than the box and the figure's feet are not always in the middle of it.
    val across = centre - boxW / 2 - figH * aspect * (fit.feetX - 0.5f)
    Box(Modifier.align(Alignment.TopStart).offset(x = across, y = top).wrapContentSize(Alignment.TopStart, unbounded = true)) {
        X360Avatar(Modifier.size(boxW, figH), lift, xuid, mood, aspect, cast, onReady) { fit = it }
    }
}

/** The widest picture a figure is drawn in, wide to tall, however far it has to run. */
private const val X360_STAGE_ASPECT_MAX = 5f

/** The frame clock's next tick, in nanoseconds. */
internal suspend fun withFrameNanosOnce(): Long = androidx.compose.runtime.withFrameNanos { it }
