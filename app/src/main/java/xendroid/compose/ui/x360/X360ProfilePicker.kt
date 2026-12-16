package xendroid.compose.ui.x360

import android.os.SystemClock
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xendroid.compose.R
import xendroid.compose.gamepad.NavRepeat
import xendroid.compose.ui.design.LocalSwapConfirm
import xendroid.compose.ui.design.padButtonOf
import xendroid.compose.ui.design.PadButton
import xendroid.compose.ui.library.GameLibraryViewModel

/*
 * "Sign in or out": the page the console showed when it had started, to choose who plays, set out as that page was.
 * The profiles stand in a row on a dark studio floor, each as its own avatar (the plain figure for one that has none)
 * with its picture, its name and a line under the name (the games, and how long that profile has played) written to the
 * right of it. Nothing is written about who is signed in; a chosen profile reads "SIGNING IN", in green. The one selected
 * floats, its writing rising with it, and on a landscape screen the next profile stands half out of view at the
 * right edge. A (or a tap on the one selected) signs that profile in, B keeps who is signed in. A profile with no
 * avatar of its own is asked first whether to import an avatar file or go on without one. Landscape shows three in full
 * and portrait two; the row moves with the selection when there are more.
 */

/** How much higher the one selected hovers here than on the social page, in the figure's own height. */
private const val PICK_HOVER = 2.6f

/** Across a slot, in canvas units: the avatar's centre from the slot's left edge, and the writing from that centre. */
private const val AVATAR_LEFT = 70f
private const val TEXT_GAP = 88f

/** How far the writing rises with the avatar when it is selected, in canvas units. */
private const val TEXT_RISE = 22f

/** How long the chosen avatar holds the last frame of its "Check me out!" before the page goes on, in milliseconds. */
private const val CHEER_EXTRA_MS = 150L

/** How long the page waits for its figures to come up before it shows anyway, in milliseconds. */
private const val LOADING_GIVE_UP_MS = 8000L

/** How long the page waits before the ring shows: a page that is ready at once never shows it. */
private const val RING_DELAY_MS = 250L

/** The ring's size, in canvas units. */
private const val RING_SIZE = 56f

/** The room "SIGNING IN" has above the picture, in canvas units: its line and the gap under it. */
private const val SIGNING_SLOT = 24f

/** How long each step of the dots after "SIGNING IN" lasts, in milliseconds. */
private const val SIGNING_DOT_MS = 380L

/** The green of "SIGNING IN": lighter than the tiles' green, so it reads on the dark floor. */
private val SigningGreen = Color(0xFF86BB2E)

/**
 * The page, over the dashboard: [players] is null while they are being read. With [holdFloor], the page follows the
 * startup (which has [X360PickerBackdrop] under it, so the dashboard is never seen between the two): its floor is
 * there whole from the first frame, and only the writing and the avatars fade in.
 */
@Composable
internal fun X360ProfilePicker(
    players: List<GameLibraryViewModel.ActivePlayer>?,
    /** The profile signed in now: where the selection starts. */
    activeXuid: String?,
    /** The line under each name ("12 games · 1 min played"), by upper-case xuid: that profile's own play time. */
    profileLines: Map<String, String> = emptyMap(),
    /** Signs [xuid] in, once the page has faded away. */
    onSignIn: (xuid: String) -> Unit,
    /** [xuid] is chosen: the page is about to fade away, and what is under it should be ready for what follows. */
    onChoose: (xuid: String) -> Unit = {},
    /** Keeps who is signed in, once the page has faded away. */
    onBack: () -> Unit,
    holdFloor: Boolean = false,
    /**
     * A profile is chosen (its writing reads "signing in", and its avatar may show off first) or the page is left: the
     * moment to build what is under it, which takes a while and is not seen.
     */
    onLeave: () -> Unit = {},
) {
    val sound = LocalX360Sound.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val repeat = remember { NavRepeat() }
    val show = remember { Animatable(0f) }
    val list = players.orEmpty()
    var selected by remember(players) { mutableIntStateOf(X360Players.startAt(list.map { it.xuid }, activeXuid)) }
    var start by remember(players) { mutableIntStateOf(0) }
    var leaving by remember { mutableStateOf(false) }
    // The profile just chosen, whose avatar is doing its "Check me out!": nothing else is taken until it has played out.
    var cheering by remember { mutableStateOf<String?>(null) }
    // The profile chosen while it has no avatar: asked whether to import one before it is signed in.
    var ask by remember { mutableStateOf<AvatarAsk?>(null) }
    // The profile being signed in, from the moment it is chosen: its writing reads "SIGNING IN" with the dots going.
    var signingIn by remember { mutableStateOf<String?>(null) }
    // The figures that have their pictures up, by profile. The page is shown once all those in view do, so it does not build up
    // piece by piece; until then the console's ring turns on the bare floor.
    var ready by remember(players) { mutableStateOf(emptySet<String>()) }
    var revealed by remember { mutableStateOf(false) }
    val reveal = remember { Animatable(0f) }
    var ringOn by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        runCatching { focus.requestFocus() }
        show.animateTo(1f, tween(320, easing = X360Ease))
    }
    // A figure that never comes up must not keep the page back.
    LaunchedEffect(Unit) {
        delay(LOADING_GIVE_UP_MS)
        revealed = true
    }
    LaunchedEffect(revealed) {
        if (revealed) reveal.animateTo(1f, tween(320, easing = X360Ease))
        else {
            delay(RING_DELAY_MS)
            ringOn = true
        }
    }
    // The question over the page is a window of its own: when it closes the page takes the keys back.
    LaunchedEffect(ask == null) { if (ask == null) runCatching { focus.requestFocus() } }

    fun leave(before: () -> Unit = {}, then: () -> Unit) {
        if (leaving) return
        leaving = true
        before()
        scope.launch {
            show.animateTo(0f, tween(200))
            then()
        }
    }

    fun move(dir: Int) {
        if (cheering != null) return
        val to = X360Players.step(selected, dir, list.size)
        if (to == selected) sound(X360Sound.EDGE) else { sound(X360Sound.MOVE); selected = to }
    }

    fun signIn(xuid: String) {
        if (leaving || cheering != null) return
        sound(X360Sound.SELECT)
        signingIn = xuid
        onLeave()
        // The chosen avatar shows off first (an avatar with no such animation goes straight on).
        if (X360AvatarStore.cheerSeconds(context, xuid) > 0f) cheering = xuid else leave({ onChoose(xuid) }) { onSignIn(xuid) }
    }

    fun choose(i: Int) {
        val p = list.getOrNull(i) ?: return
        if (leaving || cheering != null || ask != null || !revealed) return
        // A profile with no avatar of its own is offered one first: import a file, or go on with the plain figure.
        if (X360Custom.avatar(context, p.xuid) == null) {
            sound(X360Sound.OPEN)
            ask = AvatarAsk(p.xuid, p.gamertag.ifBlank { context.getString(R.string.x360_player) })
            return
        }
        signIn(p.xuid)
    }

    fun back() {
        if (leaving || cheering != null) return
        sound(X360Sound.BACK)
        onLeave()
        leave(then = onBack)
    }

    BackHandler(enabled = !leaving) { back() }

    // Once the chosen avatar has played out its animation (and held its last frame a moment) the page goes on.
    LaunchedEffect(cheering) {
        val xuid = cheering ?: return@LaunchedEffect
        delay((X360AvatarStore.cheerSeconds(context, xuid) * 1000f).toLong() + CHEER_EXTRA_MS)
        leave({ onChoose(xuid) }) { onSignIn(xuid) }
    }

    Box(
        Modifier
            .fillMaxSize()
            .focusRequester(focus)
            .onPreviewKeyEvent { e ->
                val code = e.nativeKeyEvent.keyCode
                // Back (B) goes through to the BackHandler; the volume keys stay the system's.
                if (code == AndroidKeyEvent.KEYCODE_BACK || code == AndroidKeyEvent.KEYCODE_VOLUME_UP ||
                    code == AndroidKeyEvent.KEYCODE_VOLUME_DOWN || code == AndroidKeyEvent.KEYCODE_VOLUME_MUTE ||
                    code == AndroidKeyEvent.KEYCODE_POWER) return@onPreviewKeyEvent false
                if (leaving || cheering != null || list.isEmpty() || !revealed) return@onPreviewKeyEvent true
                val dir = when (code) {
                    AndroidKeyEvent.KEYCODE_DPAD_LEFT -> -1
                    AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> 1
                    else -> 0
                }
                if (dir != 0) {
                    if (e.type == KeyEventType.KeyUp) repeat.release()
                    else if (e.type == KeyEventType.KeyDown && repeat.press(dir, SystemClock.uptimeMillis())) move(dir)
                    return@onPreviewKeyEvent true
                }
                if (e.type != KeyEventType.KeyDown || e.nativeKeyEvent.repeatCount != 0) return@onPreviewKeyEvent true
                when (code) {
                    AndroidKeyEvent.KEYCODE_DPAD_CENTER, AndroidKeyEvent.KEYCODE_ENTER, AndroidKeyEvent.KEYCODE_NUMPAD_ENTER -> choose(selected)
                    else -> when (padButtonOf(e)) {
                        PadButton.LB -> move(-1)
                        PadButton.RB -> move(1)
                        else -> {}
                    }
                }
                // Every other key is the page's while it is up.
                true
            }
            .focusable(),
    ) {
        // The console's dark studio floor; a picture of the player's own (already darkened) keeps its place under it.
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (holdFloor && !leaving) 1f else show.value }) { X360PickerBackdrop() }
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = show.value }
                .windowInsetsPadding(WindowInsets.displayCutout),
        ) {
            val m = remember(maxWidth, maxHeight) { X360Metrics.of(maxWidth, maxHeight) }
            val text = X360Colors.text
            val shade = Shadow(Color.Black.copy(alpha = 0.45f), Offset(0f, 1.5f), 4f)

            // At the top right: what the page is, and what to do.
            val titleW = if (m.portrait) m.canvasW - m.margin * 2 else m.px(700f)
            val rightInset = if (m.portrait) m.margin else m.px(108f)
            Column(
                Modifier
                    .offset(m.canvasX + m.canvasW - rightInset - titleW, m.canvasY + m.px(if (m.portrait) 70f else 50f))
                    .width(titleW),
                horizontalAlignment = Alignment.End,
            ) {
                Text(
                    stringResource(R.string.x360_pick_title),
                    style = x360Style(m.px(41.5f).coerceAtLeast(20.dp), FontWeight.Light).copy(shadow = shade),
                    color = text, textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(R.string.x360_pick_sub),
                    style = x360Style(m.px(20.5f).coerceAtLeast(12.dp), FontWeight.SemiBold).copy(shadow = shade),
                    color = text, textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }

            if (list.isNotEmpty()) {
                // The profiles in full, the selection never leaving them, and on a landscape screen one more half out of view.
                val readable = X360Players.readableCount(list.size, m.portrait)
                val first = X360Players.windowStart(start, selected, readable, list.size)
                SideEffect { if (start != first) start = first }
                val shown = X360Players.shownCount(list.size, first, m.portrait)
                // The page is shown once the figures in view have their pictures up.
                val wanted = (first until first + shown).map { list[it].xuid }
                LaunchedEffect(wanted, ready) { if (wanted.all { it in ready }) revealed = true }
                // In canvas units (1280 across, 720 across when it stands up): where the avatars stand, how far apart,
                // how much room the writing has, and where the heads and the feet fall.
                val pitch = if (m.portrait) 340f else 355f
                val centre0 = if (m.portrait) 100f else 158f
                val textW = if (m.portrait) 176f else 205f
                val headY = if (m.portrait) 502f else 255f
                val feetY = if (m.portrait) 774f else 527f
                for (k in 0 until shown) {
                    val i = first + k
                    val p = list[i]
                    key(p.xuid) {
                        ProfileSlot(
                            m = m,
                            player = p,
                            focused = i == selected,
                            // The one selected zings and floats (and shows off when chosen); the others sleep.
                            mood = when {
                                i != selected -> AvatarMood.ASLEEP
                                cheering == p.xuid -> AvatarMood.CHEERING
                                else -> AvatarMood.SELECTED
                            },
                            signedIn = p.xuid.equals(activeXuid, ignoreCase = true),
                            signingIn = signingIn == p.xuid,
                            info = profileLines[p.xuid.uppercase()].orEmpty(),
                            centre = centre0 + k * pitch,
                            pitch = pitch,
                            textW = textW,
                            headY = headY,
                            feetY = feetY,
                            shade = shade,
                            onReady = { ready = ready + p.xuid },
                            onTap = { if (cheering == null) { if (i == selected) choose(i) else { sound(X360Sound.MOVE); selected = i } } },
                        )
                    }
                }
                // Earlier profiles out of view: an arrow at the left; and on a portrait screen, which shows no half
                // profile, later ones: an arrow at the right.
                val arrowY = m.canvasY + m.px((headY + feetY) / 2f - 40f)
                if (first > 0) PickArrow(m, "‹", stringResource(R.string.x360_pick_previous), text,
                    Modifier.offset(m.canvasX + m.px((centre0 - 110f).coerceAtLeast(2f)), arrowY)) { move(-1) }
                if (m.portrait && first + shown < list.size) PickArrow(m, "›", stringResource(R.string.x360_pick_next), text,
                    Modifier.offset(m.canvasX + m.canvasW - m.px(46f), arrowY)) { move(1) }
            }

            // The pad's buttons along the foot, each a tap as well.
            val swap = LocalSwapConfirm.current
            val select = stringResource(R.string.x360_select)
            val back = stringResource(R.string.x360_back)
            X360Legend(
                m,
                listOf(
                    Triple(if (swap) "B" else "A", select, { choose(selected) }),
                    Triple(if (swap) "A" else "B", back, { back() }),
                ),
                modifier = Modifier.zIndex(2f).offset(m.canvasX + m.margin, m.canvasY + m.canvasH - m.px(56f)),
            )
        }
        // Until the figures are up the page stands behind a floor of its own (they are drawn all the while, under it), with the
        // console's ring turning on it; the floor fades away as the page shows. After the startup it is whole from the first
        // frame (the same floor is under it), so the page is not seen fading in under it.
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = (if (holdFloor && !leaving) 1f else show.value) * (1f - reveal.value) }) { X360PickerBackdrop() }
        val ringAlpha by animateFloatAsState(if (ringOn && !revealed) 1f else 0f, tween(if (revealed) 140 else 220), label = "x360-pick-ring")
        if (ringAlpha > 0.01f) BoxWithConstraints(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).graphicsLayer { alpha = ringAlpha * show.value },
            contentAlignment = Alignment.Center,
        ) {
            val m = remember(maxWidth, maxHeight) { X360Metrics.of(maxWidth, maxHeight) }
            X360LoadingRing(Modifier.size(m.px(RING_SIZE)))
        }
    }

    ask?.let { a ->
        X360AvatarAskSheet(
            name = a.name,
            xuid = a.xuid,
            onImported = { ask = null; signIn(a.xuid) },
            onContinue = { ask = null; signIn(a.xuid) },
            onDismiss = { sound(X360Sound.BACK); ask = null },
        )
    }
}

/** A profile with no avatar that was chosen, waiting for the answer. */
private class AvatarAsk(val xuid: String, val name: String)

/**
 * What the page stands on, alone: the console's dark floor, or the player's own picture. It holds the screen between
 * the startup and the page, so the dashboard does not show for a moment in between.
 */
@Composable
internal fun X360PickerBackdrop() {
    val context = LocalContext.current
    val onPicture = remember(X360Custom.revision) { X360Custom.background(context) != null }
    if (onPicture) X360Background() else PickerFloor()
}

/**
 * The floor of the console's sign-in page: near black at the top, lightening to a pale grey at the floor line the
 * avatars stand on, and dark again toward the foot; darker at both sides, as a light fell on the middle.
 */
@Composable
private fun PickerFloor() {
    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0f to Color(0xFF1A1A1C),
                    0.09f to Color(0xFF242426),
                    0.22f to Color(0xFF343638),
                    0.37f to Color(0xFF424448),
                    0.52f to Color(0xFF58595C),
                    0.62f to Color(0xFF78787A),
                    0.71f to Color(0xFF969698),
                    0.77f to Color(0xFF8B8A8D),
                    0.83f to Color(0xFF6F6E71),
                    0.89f to Color(0xFF4F4F51),
                    1f to Color(0xFF2C2C2E),
                ),
            )
            .background(
                Brush.horizontalGradient(
                    0f to Color.Black.copy(alpha = 0.45f),
                    0.15f to Color.Black.copy(alpha = 0.13f),
                    0.35f to Color.Transparent,
                    0.65f to Color.Transparent,
                    0.85f to Color.Black.copy(alpha = 0.13f),
                    1f to Color.Black.copy(alpha = 0.45f),
                ),
            ),
    )
}

/**
 * One profile in the row: its avatar standing (floating, and the writing with it, when selected), and to the right of it
 * its picture, whether it is signed in and its name.
 */
@Composable
private fun ProfileSlot(
    m: X360Metrics,
    player: GameLibraryViewModel.ActivePlayer,
    focused: Boolean,
    /** What the avatar is doing: asleep, selected (zing, then floating) or chosen (check me out). */
    mood: AvatarMood,
    /** The profile signed in now: only a screen reader says so (nothing is written for it on the page). */
    signedIn: Boolean,
    /** The profile was just chosen: its writing reads "SIGNING IN", in green, with the dots going. */
    signingIn: Boolean,
    /** The line written under the name. */
    info: String,
    /** Where the avatar stands across the page, in canvas units. */
    centre: Float,
    /** How far apart the slots are, which is how wide this one is. */
    pitch: Float,
    textW: Float,
    headY: Float,
    feetY: Float,
    shade: Shadow,
    /** The figure has its picture up. */
    onReady: () -> Unit,
    onTap: () -> Unit,
) {
    val lift = rememberX360Lift(focused)
    // The avatar hovers higher here than on the social page.
    val hover = remember(lift) { { lift() * PICK_HOVER } }
    // The touch handler below keeps one lambda for as long as the slot lives; it must call the latest.
    val tap by rememberUpdatedState(onTap)
    // When the row moves, the slot slides to its new place.
    val across by animateFloatAsState(centre, tween(260, easing = X360Ease), label = "x360-pick-slot")
    val name = player.gamertag.ifBlank { stringResource(R.string.x360_player) }
    // Only one state is written, and only once a profile is chosen: "SIGNING IN". Which one is signed in is left to a
    // screen reader, which says it with the name.
    val signing = stringResource(R.string.x360_pick_signing_in)
    val spokenState = when {
        signingIn -> signing
        signedIn -> stringResource(R.string.x360_pick_signed_in)
        else -> ""
    }
    val spokenName = if (spokenState.isEmpty()) name else stringResource(R.string.x360_pick_spoken, name, spokenState)
    val spoken = if (info.isEmpty()) spokenName else stringResource(R.string.x360_pick_spoken, spokenName, info)
    val text = X360Colors.text
    Box(
        Modifier
            .offset { IntOffset((m.canvasX + m.px(across - AVATAR_LEFT)).roundToPx(), m.canvasY.roundToPx()) }
            .size(m.px(pitch), m.canvasH)
            .zIndex(if (focused) 1f else 0f),
    ) {
        // The shadow the floating one casts on the floor, darker than the avatar's own: it is what shows it is off the ground.
        Canvas(Modifier.fillMaxSize()) {
            val rise = (lift() / X360_FLOAT).coerceIn(0f, 1f)
            if (rise > 0.01f) {
                val centreAt = Offset(m.px(AVATAR_LEFT).toPx(), m.px(feetY + 4f).toPx())
                val rx = m.px(58f).toPx()
                val ry = m.px(9f).toPx()
                scale(1f, ry / rx, pivot = centreAt) {
                    drawCircle(
                        Brush.radialGradient(
                            0f to Color.Black.copy(alpha = 0.34f * rise),
                            0.55f to Color.Black.copy(alpha = 0.2f * rise),
                            1f to Color.Transparent,
                            center = centreAt, radius = rx,
                        ),
                        radius = rx, center = centreAt,
                    )
                }
            }
        }
        X360StandingAvatar(player.xuid, m.px(AVATAR_LEFT), m.px(headY), m.px(feetY), hover, mood, onReady = onReady)

        // To the right of the avatar, level with its chest: "SIGNING IN" once chosen, the picture, the name, its line. The
        // writing's slot stands above the picture, so the picture and the name keep the places they had.
        Column(
            Modifier
                .align(Alignment.TopStart)
                .offset(m.px(AVATAR_LEFT + TEXT_GAP), m.px(feetY - 242f - SIGNING_SLOT))
                .width(m.px(textW))
                .graphicsLayer { translationY = -(lift() / X360_FLOAT).coerceIn(0f, 1.3f) * m.px(TEXT_RISE).toPx() }
                .clearAndSetSemantics { },
        ) {
            Box(Modifier.defaultMinSize(minHeight = m.px(18f)), contentAlignment = Alignment.CenterStart) {
                if (signingIn) SigningInWriting(m, signing, shade)
            }
            Spacer(Modifier.height(m.px(6f)))
            Gamerpic(player, name, m.px(33f).coerceAtLeast(22.dp), m)
            Spacer(Modifier.height(m.px(32f)))
            Box(Modifier.defaultMinSize(minHeight = m.px(30f)), contentAlignment = Alignment.CenterStart) {
                Text(
                    name, style = x360Style(m.px(21.6f).coerceAtLeast(12.dp)).copy(shadow = shade),
                    color = text.copy(alpha = 0.94f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            // Under the name: how many games, and how long this profile has played.
            if (info.isNotEmpty()) Text(
                info, style = x360Style(m.px(14.5f).coerceAtLeast(10.dp)).copy(shadow = shade),
                color = text.copy(alpha = 0.66f), maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }

        // What a touch lands on, and what a screen reader reads: the avatar and its writing as one button.
        Box(
            Modifier
                .offset(y = m.px(headY - 40f))
                .size(m.px(pitch), m.px(feetY - headY + 100f))
                .pointerInput(Unit) { detectTapGestures { tap() } }
                .semantics {
                    role = Role.Button
                    contentDescription = spoken
                    selected = focused
                    onClick { tap(); true }
                },
        )
    }
}

/** "SIGNING IN" in green, with one, two, three dots after it and then none again, for as long as it is on the page. */
@Composable
private fun SigningInWriting(m: X360Metrics, label: String, shade: Shadow) {
    var dots by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(SIGNING_DOT_MS)
            dots = (dots + 1) % 4
        }
    }
    Text(
        label.uppercase() + ".".repeat(dots),
        style = x360Style(m.px(14.5f).coerceAtLeast(10.dp), FontWeight.SemiBold).copy(shadow = shade),
        color = SigningGreen, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

/** The profile's picture as the profile screen saved it, in a hairline frame whether or not its profile is the one selected; its first letter on green if it has none. */
@Composable
private fun Gamerpic(player: GameLibraryViewModel.ActivePlayer, name: String, size: Dp, m: X360Metrics) {
    val context = LocalContext.current
    // The picture's stamp changes with the file, so a new one replaces the old at once.
    val request = remember(player.xuid, player.avatarStamp) {
        if (!player.hasAvatar) null else {
            val file = xendroid.compose.core.ProfilePaths.tile64Path(player.xuid)
            coil.request.ImageRequest.Builder(context).data(file).memoryCacheKey("x360-gamerpic:${file.path}:${player.avatarStamp}").build()
        }
    }
    Box(
        Modifier
            .size(size)
            .background(X360Colors.green)
            .border(m.px(1.2f), Color.White.copy(alpha = 0.35f)),
        contentAlignment = Alignment.Center,
    ) {
        if (request != null) AsyncImage(request, null, Modifier.fillMaxSize())
        else Text(
            name.firstOrNull()?.uppercaseChar()?.toString() ?: "?",
            style = x360Style(size * 0.5f, FontWeight.SemiBold), color = Color.White,
        )
    }
}

/** A tap target at an end of the row, to move the selection toward profiles out of view. */
@Composable
private fun PickArrow(m: X360Metrics, glyph: String, spoken: String, color: Color, modifier: Modifier, onStep: () -> Unit) {
    val step by rememberUpdatedState(onStep)
    Box(
        modifier
            .size(m.px(42f).coerceAtLeastDp(30.dp), m.px(80f).coerceAtLeastDp(48.dp))
            .pointerInput(Unit) { detectTapGestures { step() } }
            .semantics { role = Role.Button; contentDescription = spoken; onClick { step(); true } },
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, style = x360Style(m.px(56f).coerceAtLeastDp(30.dp), FontWeight.Light), color = color.copy(alpha = 0.8f))
    }
}

private fun Dp.coerceAtLeastDp(min: Dp): Dp = if (this < min) min else this
