package xendroid.compose.ui.x360

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.PI
import kotlin.math.cos

/*
 * The player on the social page, as the console set them: standing on the floor with no tile and no
 * frame round them, the name and the nine games played last at the left. Selecting the player (the
 * stick, or a touch) lifts the avatar off the floor and holds it hovering, its shadow tightening under
 * it; A opens the profiles and X the settings where the avatar is chosen.
 */

/**
 * How much taller than its cell the stage is made, so the figure's feet (which stand below the cell) are inside the
 * stage's own bounds, where a faded layer does not cut them off.
 */
internal const val X360_STAGE_FOOT_ROOM = 1.15f

/** The cover behind a small game picture, until it loads. */
private val CoverBase = Color(0xFFC9CECD)

@Composable
internal fun X360AvatarStage(
    look: X360Look.Avatar,
    m: X360Metrics,
    focused: Boolean,
    onTap: () -> Unit,
    onLongPress: (() -> Unit)?,
    modifier: Modifier = Modifier,
    /** How far this stage's left edge is from the left edge of the screen: how far the figure has to run in. */
    leftEdge: Dp = 0.dp,
) {
    var pressed by remember { mutableStateOf(false) }
    // The figure runs in from the left the first time the player comes to the page, and is simply there after: this
    // is read afresh (a page set up again, or a new player on stage, must not keep the answer of an earlier one).
    val stage = LocalX360Stage.current
    val enters = !stage.socialEntered
    val present = stage.socialPresent
    LaunchedEffect(present) { if (present) stage.socialEntered = true }
    // While it runs in (each time: a new avatar on the page runs in again) it is in front of every tile, a selected
    // one too (that is lifted above the rest, and the figure would run behind it): until it has stopped in its place.
    // At rest it still stands above the plain tiles (z 1 against 0): its feet reach below its own cell, and a tile
    // laid after it would otherwise cover them for the moment before the run-in starts, or whenever it does not run.
    var running by remember { mutableStateOf(false) }
    // Up on a spring when selected, swelling slowly while it hovers; read while drawing, so it never recomposes the page.
    val lift = rememberX360Lift(focused, pressed)

    val tap by rememberUpdatedState(onTap)
    val long by rememberUpdatedState(onLongPress)
    val longPress: ((Offset) -> Unit)? = onLongPress?.let { { _: Offset -> long?.invoke() } }
    val pad = m.pad
    // High on the page the floor is still charcoal and lower down a picture may be anything, so the
    // words are white with a soft shadow.
    val shade = Shadow(Color.Black.copy(alpha = 0.55f), Offset(0f, 2f), 6f)
    val text = X360Colors.text
    val soft = text.copy(alpha = 0.82f)

    BoxWithConstraints(modifier.zIndex(if (running) 3f else if (focused) 2f else 1f)) {
        val w = maxWidth
        // The box is taller than the cell by X360_STAGE_FOOT_ROOM: the cell's own height is what the page is laid out in.
        val h = maxHeight / X360_STAGE_FOOT_ROOM
        val wide = w > h * 1.2f
        // Where the figure stands: its head a little below the top of the page, its feet (on the landscape
        // page) a little below the foot of the green tiles, as the console stood it.
        val headY = if (wide) h * 0.185f else h * 0.07f
        val feetY = if (wide) h * 1.025f else h * 0.90f
        val centre = w * (if (wide) 0.355f else 0.62f)

        // At the left: the name, shown whole (it shrinks to fit the room beside the figure, and wraps
        // only when even that is too small), the line under it, then the nine games played last, three
        // by three, where the console showed the latest achievements. A longer name pushes them down.
        val icon = m.px(54f)
        val gap = m.px(4f)
        var nameFit by remember(look.name, w) { mutableFloatStateOf(1f) }
        val wraps = nameFit <= 0.6f
        Column(Modifier.align(Alignment.TopStart).padding(start = pad * 1.3f, top = pad).widthIn(max = w * (if (wide) 0.30f else 0.38f))) {
            Column(Modifier.heightIn(min = m.px(92f))) {
                Text(look.name, style = x360Style(m.tagSize * 1.7f * nameFit, FontWeight.Light).copy(shadow = shade), color = text,
                    softWrap = wraps, maxLines = if (wraps) Int.MAX_VALUE else 1,
                    onTextLayout = { if (!wraps && it.hasVisualOverflow) nameFit *= 0.92f })
                Text(look.line, style = x360Style(m.subSize).copy(shadow = shade), color = soft,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (look.covers.isNotEmpty()) {
                Spacer(Modifier.height(m.px(8f)))
                Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                    for (line in look.covers.chunked(3)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                            for (art in line) Box(Modifier.size(icon).background(CoverBase)) { GameArtImage(art, Modifier.fillMaxSize()) }
                        }
                    }
                }
            }
        }

        // The figure, in front of the words as the console stood it: the avatar of whoever is signed in.
        X360StandingAvatar(
            LocalX360PlayerXuid.current, centre, headY, feetY, lift,
            cast = AvatarCast(AvatarRole.SOCIAL, present, enters, fadeMillis = 120) { e ->
                when (e) {
                    AvatarEvent.ENTERING -> running = true
                    AvatarEvent.ARRIVED -> running = false
                    else -> Unit
                }
            },
            reachLeft = leftEdge + centre + m.px(140f),
        )

        // What the selection and a touch land on: the figure itself (about a third as wide as it is tall),
        // not the page round it.
        val hitW = (feetY - headY) * 0.34f
        Box(
            Modifier
                .align(Alignment.TopStart)
                .offset(x = centre - hitW / 2, y = headY)
                .size(hitW, feetY - headY)
                .pointerInput(onLongPress != null) {
                    detectTapGestures(
                        onPress = {
                            pressed = true
                            tryAwaitRelease()
                            pressed = false
                        },
                        onLongPress = longPress,
                        onTap = { tap() },
                    )
                }
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    contentDescription = look.spoken
                    selected = focused
                    onClick { tap(); true }
                },
        )
    }
}
