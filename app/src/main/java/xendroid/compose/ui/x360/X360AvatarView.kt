package xendroid.compose.ui.x360

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.opengl.GLUtils
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.TextureView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/*
 * The player's 3D avatar on the social page: the figure from the .glb they imported (see
 * AvatarModel), drawn unlit (the file has its lighting baked into the textures) on a TextureView, so
 * it moves and fades with the page like any other part of it. Without a file, or when the file
 * cannot be read, the page keeps its plain figure.
 */

private const val TAG = "X360Avatar"

/** A figure read from a file, and where its head and feet fall in the view that frames it. */
internal class AvatarFigure(val model: AvatarModel, val fit: AvatarFit, private val fitAt: (Float) -> AvatarFit = { fit }) {
    /**
     * Where the head and feet fall in a picture [aspect] wide to tall. The home and social pages draw a wider one,
     * so the figure has room to run in from the edge of the screen and out of it again.
     */
    fun fitFor(aspect: Float): AvatarFit = if (aspect == X360_AVATAR_ASPECT) fit else fitAt(aspect)

    /** How long its "Check me out!" takes on the sign-in page, in seconds: the page lets it play before it goes on. 0 when it has none. */
    val cheerSeconds: Float = run {
        val lengths = FloatArray(model.clips.size) { model.clips[it].duration }
        val clip = AvatarGestures.cheerClip(model.clips.map { it.name }, lengths)
        if (clip >= 0) AvatarMoods.cheerSeconds(lengths[clip]) else 0f
    }
}

/**
 * Reads an avatar once and keeps it while its file stays the same. The profile picker shows several at once and
 * the social page one of them, so a few are kept: the one used longest ago is let go when another comes.
 */
internal object X360AvatarStore {
    private const val KEPT = 5
    private val figures = object : LinkedHashMap<String, AvatarFigure>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AvatarFigure>?) = size > KEPT
    }
    /** Files that could not be read, as they were then: not tried again until the file changes. */
    private val unreadable = HashSet<String>()

    @Synchronized
    fun cached(file: File): AvatarFigure? = figures[keyOf(file)]

    /** True for a file that was tried and is not a figure this can draw. */
    @Synchronized
    fun failed(file: File): Boolean = keyOf(file) in unreadable

    /** Null when the file is not a figure this can draw. */
    @Synchronized
    fun load(file: File): AvatarFigure? {
        val k = keyOf(file)
        figures[k]?.let { return it }
        if (k in unreadable) return null
        val loaded = runCatching {
            require(file.length() in 1..AvatarGlb.MAX_BYTES) { "the file is empty or too big" }
            val model = AvatarGlb.parse(file.readBytes())
            val player = AvatarPlayer(model)
            AvatarFigure(model, player.fit) { player.fitFor(it) }
        }.onFailure { Log.w(TAG, "could not read ${file.name}: ${it.message}") }.getOrNull()
        if (loaded != null) figures[k] = loaded else unreadable += k
        return loaded
    }

    /** How long the "Check me out!" of [xuid]'s avatar runs, in seconds; 0 when it has none or has not been read. */
    fun cheerSeconds(context: Context, xuid: String): Float {
        val file = X360Custom.avatar(context, xuid) ?: return 0f
        return cached(file)?.cheerSeconds ?: 0f
    }

    private fun keyOf(file: File) = "${file.absolutePath}:${file.lastModified()}:${file.length()}"
}

/**
 * How a figure that comes and goes is cast: its [role], whether it is [present] now (hidden until it is, and on again
 * for good once it is), whether it [enters] by running in from the left (the first time only), and what it tells
 * the page ([onEvent], on the main thread). [fadeMillis] is how long it takes to fade in.
 */
internal class AvatarCast(
    val role: AvatarRole,
    val present: Boolean,
    val enters: Boolean = false,
    val fadeMillis: Int = 200,
    val onEvent: (AvatarEvent) -> Unit = {},
)

/**
 * The player's avatar where the plain figure stood, drawn in [modifier]'s box. The picture is wider than the
 * box so arms held out are not cut, and taller than the figure, which does not fill it (it keeps room for
 * every pose); [onFit] says where the standing figure's head and feet fall in it, so the page can put them
 * where it wants them.
 *
 * [lift] is how far the figure hovers above the floor, as a fraction of its own height (0 standing). It is
 * read while drawing, not while composing, so a hover animates without recomposing the page.
 */
@Composable
internal fun X360Avatar(
    modifier: Modifier = Modifier,
    lift: () -> Float = NO_LIFT,
    /** Whose avatar: a profile's id; the profile signed in on the dashboard unless said. */
    xuid: String? = LocalX360PlayerXuid.current,
    /** What the page asks the figure to be doing: its own life, or on the sign-in page asleep, selected, or chosen. */
    mood: AvatarMood = AvatarMood.NORMAL,
    /** How wide the picture is to tall: wide enough for the figure's poses, and wider where it runs in or out of the page. */
    aspect: Float = X360_AVATAR_ASPECT,
    /** Set for a figure that comes and goes (the home and social pages); null for one that stays where it is put. */
    cast: AvatarCast? = null,
    /** The figure is up: its picture is on the screen (the plain figure and one that could not be read are up at once). The sign-in page waits for it. */
    onReady: () -> Unit = {},
    onFit: (AvatarFit) -> Unit = {},
) {
    val context = LocalContext.current
    val revision = X360Custom.revision
    val ready by rememberUpdatedState(onReady)
    val file = remember(revision, xuid) { X360Custom.avatar(context, xuid) }
    if (file == null) {
        SideEffect { onFit(AvatarFit.FIGURE) }
        LaunchedEffect(xuid) { ready() }
        X360Figure(modifier, lift)
        return
    }
    // Another profile's avatar never shows in this one's place: the figure is read again for the file it stands for.
    var figure by remember(revision, xuid) { mutableStateOf(X360AvatarStore.cached(file)) }
    var failed by remember(revision, xuid) { mutableStateOf(X360AvatarStore.failed(file)) }
    LaunchedEffect(revision, xuid) {
        if (figure == null && !failed) {
            val loaded = withContext(Dispatchers.Default) { X360AvatarStore.load(file) }
            if (loaded == null) failed = true else figure = loaded
        }
    }
    val shown = figure
    when {
        failed -> {
            SideEffect { onFit(AvatarFit.FIGURE) }
            LaunchedEffect(Unit) { ready() }
            X360Figure(modifier, lift)
        }
        shown == null -> androidx.compose.foundation.layout.Box(modifier)
        else -> {
            val fit = shown.fitFor(aspect)
            SideEffect { onFit(fit) }
            val view = remember { AvatarTextureView(context, cast?.role ?: AvatarRole.LIFE, cast?.enters ?: false) }
            DisposableEffect(view) { onDispose { view.release() } }
            // A figure that comes and goes fades in as it comes on, and its shadow shows only while it stands in its place.
            val staged = cast != null
            val visibility = remember { Animatable(if (staged) 0f else 1f) }
            var grounded by remember { mutableStateOf(!staged) }
            val shadow by animateFloatAsState(if (grounded) 1f else 0f, tween(200), label = "x360-shadow")
            val present = cast?.present ?: true
            val entersNow = cast?.enters ?: false
            // The fade starts when the first picture is on the screen, not when the page asks for the figure: the
            // picture takes a few frames, and a fade that ran meanwhile would be over by the time it showed.
            var drawn by remember { mutableStateOf(!staged) }
            LaunchedEffect(staged, present, drawn) {
                if (staged) visibility.animateTo(if (present && drawn) 1f else 0f, tween(cast?.fadeMillis ?: 200, easing = LinearEasing))
            }
            val told by rememberUpdatedState(cast?.onEvent)
            // How much of the picture's height the figure takes: a hover is a fraction of the figure's.
            val span = fit.feet - fit.head
            BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
                // The soft shadow under its feet; it stays on the floor while the figure hovers.
                Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = shadow * visibility.value }) {
                    // The picture is centred on the box and wider than it: the feet are across the picture.
                    val pictureW = size.height * aspect
                    val feetAcross = (size.width - pictureW) / 2f + fit.feetX * pictureW
                    drawFloorShadow(lift(), fit.feet, span * size.height, feetAcross)
                }
                AndroidView(
                    factory = { view },
                    modifier = Modifier.requiredSize(maxHeight * aspect, maxHeight)
                        .graphicsLayer {
                            translationY = -lift().coerceAtLeast(0f) * span * size.height
                            alpha = visibility.value
                        },
                    update = {
                        it.show(shown.model)
                        it.mood = mood
                        it.enters = entersNow
                        it.present = present
                        it.onEvent = { e ->
                            when (e) {
                                AvatarEvent.SHOWN -> { drawn = true; ready() }
                                AvatarEvent.ENTERING -> Unit
                                AvatarEvent.ARRIVED -> grounded = true
                                AvatarEvent.LEAVING -> grounded = false
                                AvatarEvent.GONE -> Unit
                            }
                            told?.invoke(e)
                        }
                    },
                )
            }
        }
    }
}

/** The picture the avatar is drawn in, wide to tall: wide enough that the camera is set by the figure's height. */
internal const val X360_AVATAR_ASPECT = 1.5f

private val NO_LIFT: () -> Float = { 0f }

/**
 * The soft shadow a figure stands on, drawn in the figure's box with its centre [feetAt] of the way down and
 * [cx] across: a
 * flat oval that fades to nothing at its edge (the radius is a share of the figure's height [figureH]), with a
 * tighter, darker pool right under the feet. It tightens and fades as the figure hovers [hover] of its height
 * off the floor.
 */
internal fun DrawScope.drawFloorShadow(hover: Float, feetAt: Float, figureH: Float, cx: Float = size.width / 2f) {
    val spread = x360ShadowSpread(hover)
    val strength = x360ShadowStrength(hover)
    val cy = size.height * feetAt
    drawShadowPool(cx, cy, figureH * 0.15f * spread, figureH * 0.026f * spread, 0.20f * strength)
    drawShadowPool(cx, cy, figureH * 0.075f * spread, figureH * 0.017f * spread, 0.26f * strength)
}

/** One oval of shadow: darkest in the middle, fading smoothly to nothing at its rim in both directions. */
private fun DrawScope.drawShadowPool(cx: Float, cy: Float, rx: Float, ry: Float, alpha: Float) {
    if (rx <= 0f || ry <= 0f) return
    val centre = Offset(cx, cy)
    // A round gradient squashed flat, so it fades across the oval's height as it does along its width.
    scale(1f, ry / rx, pivot = centre) {
        drawCircle(
            Brush.radialGradient(
                0f to Color.Black.copy(alpha = alpha),
                0.45f to Color.Black.copy(alpha = alpha * 0.62f),
                0.8f to Color.Black.copy(alpha = alpha * 0.16f),
                1f to Color.Transparent,
                center = centre, radius = rx,
            ),
            radius = rx, center = centre,
        )
    }
}

/** A transparent view that draws the avatar on its own thread while it has a surface. */
internal class AvatarTextureView(
    context: Context,
    private val role: AvatarRole = AvatarRole.LIFE,
    enters: Boolean = false,
) : TextureView(context), TextureView.SurfaceTextureListener {
    private var worker: AvatarRenderer? = null
    private var model: AvatarModel? = null

    /** Whether the figure is on stage: one that comes and goes ([AvatarRole]) is not drawn until it is. */
    var present: Boolean = role == AvatarRole.LIFE
        set(value) {
            field = value
            worker?.present = value
        }

    /**
     * Whether a figure that comes and goes runs in when it comes on (see [AvatarCast.enters]). It follows the page until
     * the figure is on stage, and is then held, so a page that marks the entrance as made the moment the figure is
     * asked for cannot take it back from the run that is just starting; a new session on stage sets it again.
     */
    var enters: Boolean = enters
        set(value) {
            if (present) return
            field = value
            worker?.enters = value
        }

    /** What the figure tells its page (see [AvatarEvent]); called on the main thread. */
    var onEvent: ((AvatarEvent) -> Unit)? = null

    /** What the page asks the figure to be doing. */
    var mood: AvatarMood = AvatarMood.NORMAL
        set(value) {
            field = value
            worker?.mood = value
        }

    init {
        isOpaque = false
        surfaceTextureListener = this
    }

    fun show(model: AvatarModel?) {
        this.model = model
        worker?.model = model
    }

    fun release() {
        worker?.stopAndJoin()
        worker = null
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        worker?.stopAndJoin()
        worker = AvatarRenderer(surface, role, enters).also {
            it.model = model
            it.mood = mood
            it.present = present
            it.events = { e -> post { onEvent?.invoke(e) } }
            it.start()
        }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = Unit

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        release()
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
}

/**
 * Plays the figure's animations: a greeting once when it appears, then its standing-around loop, with a gesture from
 * the file (a look round, a stretch, a yawn, a nap) now and then; see [AvatarSchedule]. Each change of clip blends
 * from the pose the figure was in, so nothing jumps.
 */
internal class AvatarPlayer(
    private val model: AvatarModel,
    private val role: AvatarRole = AvatarRole.LIFE,
    /** For [AvatarRole.SOCIAL]: whether it runs in from the left when it comes on, or is simply there. */
    enters: Boolean = false,
) {
    /** Read when the figure comes on: it runs in from the left, or is simply there. */
    @Volatile var enters: Boolean = enters
    val rig = AvatarRig(model)
    /** What the camera frames (see [AvatarRig.framing]). */
    val frame = FloatArray(6)
    /** Where the standing figure's head and feet fall in the picture that frames it. */
    val fit: AvatarFit
    private val standing = FloatArray(6)
    private var footX = 0f
    /** What a figure that comes and goes tells its page; called on the render thread. */
    var emit: (AvatarEvent) -> Unit = {}

    private val names = model.clips.map { it.name }
    private val lengths = FloatArray(model.clips.size) { model.clips[it].duration }
    /** The clip in which the avatar acts with its prop, if it has one (the prop shows only then). */
    private val prop = AvatarGestures.propClip(names, lengths)
    private val idle = model.clipNamed("standing").let { if (it >= 0) it else model.clips.indices.firstOrNull { c -> c != prop } ?: -1 }
    private val hello = model.clipNamed("hello")
    private val enter = AvatarGestures.enterClip(names, lengths)
    private val exit = AvatarGestures.exitClip(names, lengths)
    private val homeAct = AvatarHomeAct(lengths, hello, idle, exit)
    private val schedule = run {
        val gestures = AvatarGestures.of(names, lengths, setOf(hello, idle))
        // A prop's performance comes first, so it is seen soon after the greeting. The social page's figure has
        // already had its greeting on the home page (or runs in), so it does not greet.
        AvatarSchedule(
            lengths, if (role == AvatarRole.SOCIAL) -1 else hello, idle, gestures,
            opening = gestures.firstOrNull { it.size == 1 && it[0] == prop },
        )
    }
    /** The moods the sign-in page asks for: asleep, selected (zing), chosen (check me out), and the boing between selected and asleep. */
    private val moods = AvatarMoods(
        lengths, AvatarGestures.sleepClip(names, lengths), AvatarGestures.zingClip(names, lengths), AvatarGestures.cheerClip(names, lengths),
        AvatarGestures.boingClip(names, lengths),
    )
    private var from: FloatArray? = null
    private var fadeStart = 0.0
    private var fadeLength = FADE_SECONDS
    /** Whether the figure has been posed yet: one asleep from its first picture is simply asleep, not blended from the unposed rig. */
    private var posed = false

    // Coming and going (the home and social roles).
    private var stageStart = Double.NaN
    private var entering = false
    private var enterFrom = 0f
    private var arriveAt = 0f
    private var arrived = false
    private var leaving = false
    private var leaveStart = 0.0
    private var gone = false
    private var shownClip = -1
    private var reachAspect = 0f
    private var reachLeft = -Float.MAX_VALUE
    private var reachRight = Float.MAX_VALUE
    private val scratch = FloatArray(6)

    init {
        // The gestures are not part of the frame: they stay within what the greeting already needs. A prop's
        // performance does not (the prop swings out and the figure leans in to it), so it is.
        // The zing and the check-me-out rise well above the standing figure, and are done on the sign-in page.
        rig.framing(listOf(hello, idle, prop, AvatarGestures.zingClip(names, lengths), AvatarGestures.cheerClip(names, lengths))
            .filter { it >= 0 }.distinct().toIntArray(), frame)
        rig.rest()
        if (idle >= 0) rig.apply(model.clips[idle], 0f)
        rig.update()
        rig.bounds(standing)
        footX = rig.footX(standing)
        rig.rest()
        rig.update()
        fit = AvatarCamera.fit(frame, standing, X360_AVATAR_ASPECT, footX)
    }

    /** Where the head and feet fall in a picture [aspect] wide to tall. */
    fun fitFor(aspect: Float): AvatarFit = AvatarCamera.fit(frame, standing, aspect, footX)

    /**
     * Tells a figure that comes and goes how wide a picture it is drawn in, which says where the picture's edges
     * are: the social one runs in from the left edge, and the home one is gone once it is past the right.
     */
    fun picture(aspect: Float) {
        if (role == AvatarRole.LIFE || aspect <= 0f || aspect == reachAspect) return
        reachAspect = aspect
        val half = AvatarCamera.halfWidth(frame, aspect)
        val middle = (frame[0] + frame[3]) / 2f
        reachLeft = middle - half
        reachRight = middle + half
        if (role == AvatarRole.SOCIAL && enter >= 0) scanEnter()
    }

    /**
     * Finds where in "Enter stage left" the figure first shows at the picture's left edge (the clip starts with it
     * running in from ten metres out, which would be seconds of nothing), and when it has all but stopped in its place.
     */
    private fun scanEnter() {
        val clip = model.clips[enter]
        val b = scratch
        rig.rest(); rig.apply(clip, clip.duration); rig.update(); rig.bounds(b)
        val end = (b[0] + b[3]) / 2f
        var from = -1f
        var arrive = clip.duration
        var t = 0f
        while (t <= clip.duration) {
            rig.rest(); rig.apply(clip, t); rig.update(); rig.bounds(b)
            if (from < 0f && b[3] > reachLeft) from = maxOf(0f, t - ENTER_SCAN_STEP)
            if (from >= 0f && kotlin.math.abs((b[0] + b[3]) / 2f - end) < ARRIVE_REACH) {
                arrive = t
                break
            }
            t += ENTER_SCAN_STEP
        }
        enterFrom = maxOf(from, 0f)
        arriveAt = maxOf(arrive, enterFrom)
        rig.rest(); rig.update()
    }

    /** Blends from the pose the figure is in now to whatever it takes up next, over [seconds]. */
    private fun blend(now: Double, seconds: Double) {
        from = rig.snapshot()
        fadeStart = now
        fadeLength = seconds
    }

    /**
     * Poses the figure for [now] seconds into its life, in the [mood] its page asks for. A figure that comes and goes
     * is posed only while it is [present]; false when there is nothing to draw (not on yet, or gone).
     */
    fun step(now: Double, mood: AvatarMood = AvatarMood.NORMAL, present: Boolean = true): Boolean = when (role) {
        AvatarRole.LIFE -> {
            life(now, mood)
            true
        }
        AvatarRole.SOCIAL -> social(now, present)
        AvatarRole.HOME -> home(now, present)
    }

    /** The social page's figure: runs in from the left the first time (and tells its page when it stands), then lives its own life. */
    private fun social(now: Double, present: Boolean): Boolean {
        if (!present) return false
        if (stageStart.isNaN()) {
            stageStart = now
            entering = enters && enter >= 0 && model.clips[enter].duration > 0f
            if (entering) emit(AvatarEvent.ENTERING)
            else {
                arrived = true
                emit(AvatarEvent.ARRIVED)
            }
        }
        if (entering) {
            val length = model.clips[enter].duration
            val t = enterFrom + (now - stageStart).toFloat()
            if (!arrived && t >= arriveAt) {
                arrived = true
                emit(AvatarEvent.ARRIVED)
            }
            if (t < length) {
                pose(now, enter, t)
                return true
            }
            // It has run in and stopped: on to its own life from the pose it ended in.
            entering = false
            schedule.resume(now)
            blend(now, FADE_SECONDS)
        }
        life(now, AvatarMood.NORMAL)
        return true
    }

    /** The home page's figure: the greeting, standing, and then, if the player stays, off to the right until it is out of the picture. */
    private fun home(now: Double, present: Boolean): Boolean {
        if (gone || !present || idle < 0) return false
        if (stageStart.isNaN()) {
            stageStart = now
            emit(AvatarEvent.ARRIVED)
        }
        val t = now - stageStart
        if (!leaving && homeAct.leaving(t)) {
            leaving = true
            leaveStart = now
            blend(now, FADE_SECONDS)
            emit(AvatarEvent.LEAVING)
        }
        if (leaving) {
            val length = model.clips[exit].duration
            pose(now, exit, (now - leaveStart).toFloat().coerceAtMost(length))
            rig.bounds(scratch)
            if (scratch[0] > reachRight || now - leaveStart > length) {
                gone = true
                emit(AvatarEvent.GONE)
                return false
            }
            return true
        }
        val clip = homeAct.clip(t)
        if (clip != shownClip) {
            if (shownClip >= 0) blend(now, FADE_SECONDS)
            shownClip = clip
        }
        pose(now, clip, homeAct.time(t))
        return true
    }

    /** Lays [clip] at [time] over the rest pose, blended from the pose before it while a blend is under way. */
    private fun pose(now: Double, clip: Int, time: Float) {
        rig.rest()
        rig.apply(model.clips[clip], time)
        from?.let { f ->
            val a = ((now - fadeStart) / fadeLength).toFloat()
            if (a >= 1f) from = null else rig.blendFrom(f, a)
        }
        rig.update()
        posed = true
    }

    private fun life(now: Double, mood: AvatarMood) {
        if (schedule.clip < 0) return
        if (moods.update(now, mood)) {
            // One that is in a mood from its first picture is simply in it, not blended from the unposed rig.
            if (posed) blend(now, moods.blendSeconds)
            // Back to its own life: it starts over standing, as the time spent in the mood is not time it stood.
            if (moods.mood == AvatarMood.NORMAL) schedule.resume(now)
        }
        val clip: Int
        val time: Float
        if (moods.mood != AvatarMood.NORMAL) {
            clip = moods.clip
            time = moods.time(now)
        } else {
            if (schedule.advance(now)) blend(now, FADE_SECONDS)
            clip = schedule.clip
            time = schedule.time(now)
        }
        pose(now, clip, time)
    }

    private companion object {
        const val FADE_SECONDS = 0.3
        /** How finely "Enter stage left" is searched for where it comes into the picture, in seconds. */
        const val ENTER_SCAN_STEP = 0.1f
        /** How near (in the model's units, metres) its place the running figure's middle must be for it to count as arrived. */
        const val ARRIVE_REACH = 0.3f
    }
}

/**
 * The render thread: EGL on the view's surface, and one picture for every refresh of the screen, on the same
 * Choreographer tick the page itself is drawn on, until stopped. Posing the figure takes about a millisecond, so
 * there is no reason to draw it less often than the page round it moves (at 30 a second beside a page at 120 it
 * looked like it lagged) and none to draw it more often: a swap never waits for the view, so a loop free of the
 * tick made 160 pictures a second, 120 of them seen, each at a slightly different point in the animation. The tick's
 * own time says where the animation is, so frames land evenly and a late one catches up.
 */
private class AvatarRenderer(
    private val surface: SurfaceTexture,
    private val role: AvatarRole = AvatarRole.LIFE,
    enters: Boolean = false,
) : Thread("x360-avatar"), Choreographer.FrameCallback {
    @Volatile var model: AvatarModel? = null
    /** Whether a figure that comes on runs in (see [AvatarTextureView.enters]); read when it does. */
    @Volatile var enters: Boolean = enters
    @Volatile var mood = AvatarMood.NORMAL
    /** Whether a figure that comes and goes is on stage; the others always are. */
    @Volatile var present = role == AvatarRole.LIFE
    /** What the figure tells its page, called on the render thread. */
    @Volatile var events: ((AvatarEvent) -> Unit)? = null
    @Volatile private var running = true
    @Volatile private var looper: Looper? = null

    private var egl: AvatarEgl? = null
    private var scene: AvatarGlScene? = null
    private var player: AvatarPlayer? = null
    private var shown: AvatarModel? = null
    private var epoch = 0L
    /** The last picture swapped in was empty: nothing to draw, so nothing more is swapped until there is. */
    private var blank = false
    /** A figure that comes and goes has told its page it is on the screen. */
    private var told = false
    private val mvp = FloatArray(16)
    private var frames = 0
    private var reportFrom = 0L
    private var late = 0L
    private var work = 0L

    init {
        isDaemon = true
    }

    fun stopAndJoin() {
        running = false
        looper?.quit()
        runCatching { join(1000) }
    }

    override fun run() {
        // Drawn on time like the page's own frames: a late picture is a stutter, and this one is cheap.
        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY) }
        Looper.prepare()
        looper = Looper.myLooper()
        val gl = AvatarEgl.create(surface)
        if (gl == null || !running) {
            gl?.release()
            return
        }
        egl = gl
        try {
            Choreographer.getInstance().postFrameCallback(this)
            Looper.loop()
        } catch (t: Throwable) {
            Log.w(TAG, "the avatar stopped drawing: $t")
        } finally {
            runCatching { scene?.release() }
            gl.release()
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        val gl = egl
        if (!running || gl == null) {
            Looper.myLooper()?.quit()
            return
        }
        val started = System.nanoTime()
        val m = model
        if (m !== shown) {
            // A new figure: its textures take a while to make, so its clock starts at the next tick (the greeting
            // used to skip ahead by that long on its first frame).
            scene?.release()
            scene = null
            player = null
            shown = m
            epoch = 0L
            told = false
            if (m != null) {
                player = AvatarPlayer(m, role, enters).also { pl -> pl.emit = { e -> events?.invoke(e) } }
                scene = AvatarGlScene(m)
            }
            if (TRACE) Log.i(TAG, "figure built in ${(System.nanoTime() - started) / 1_000_000} ms")
            Choreographer.getInstance().postFrameCallback(this)
            return
        }
        if (epoch == 0L) epoch = frameTimeNanos
        val w = gl.width()
        val h = gl.height()
        GLES30.glViewport(0, 0, w, h)
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        val p = player
        val s = scene
        var visible = false
        if (p != null && s != null && w > 0 && h > 0) {
            p.picture(w.toFloat() / h)
            p.enters = enters
            visible = p.step((frameTimeNanos - epoch) / 1e9, mood, present)
            if (visible) {
                AvatarCamera.viewProjection(p.frame, w.toFloat() / h, 0f, mvp)
                s.draw(p.rig, mvp)
            }
        }
        val drawn = System.nanoTime()
        if (visible || !blank) {
            if (!gl.swap()) {
                Looper.myLooper()?.quit()
                return
            }
            blank = !visible
        }
        if (visible && !told) {
            told = true
            events?.invoke(AvatarEvent.SHOWN)
        }
        // A figure that is not on stage is looked at again a few times a second, not on every refresh of the screen.
        if (!visible && role != AvatarRole.LIFE && p != null) {
            Choreographer.getInstance().postFrameCallbackDelayed(this, IDLE_MILLIS)
            return
        }
        if (TRACE) {
            if (frames == 0) reportFrom = started
            frames++
            late += started - frameTimeNanos
            work += drawn - started
            if (drawn - reportFrom >= REPORT_NANOS) {
                val secs = (drawn - reportFrom) / 1e9
                Log.i(TAG, "%.1f frames/s, %.2f ms drawing, started %.2f ms after the tick".format(frames / secs, work / 1e6 / frames, late / 1e6 / frames))
                frames = 0; late = 0; work = 0
            }
        }
        Choreographer.getInstance().postFrameCallback(this)
    }

    private companion object {
        const val REPORT_NANOS = 2_000_000_000L
        const val IDLE_MILLIS = 100L
    }
}

/** Logs the frame rate and what a frame costs, every two seconds: for looking into lag, off otherwise. */
private const val TRACE = false

/** An EGL context and window surface on the view's SurfaceTexture. */
private class AvatarEgl private constructor(
    private val display: EGLDisplay,
    private val context: EGLContext,
    private val surface: EGLSurface,
) {
    private val size = IntArray(1)

    fun width(): Int { EGL14.eglQuerySurface(display, surface, EGL14.EGL_WIDTH, size, 0); return size[0] }
    fun height(): Int { EGL14.eglQuerySurface(display, surface, EGL14.EGL_HEIGHT, size, 0); return size[0] }
    fun swap(): Boolean = EGL14.eglSwapBuffers(display, surface)

    fun release() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, surface)
        EGL14.eglDestroyContext(display, context)
    }

    companion object {
        fun create(texture: SurfaceTexture): AvatarEgl? {
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == EGL14.EGL_NO_DISPLAY) return null
            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null
            fun attributes(samples: Int) = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 16,
                *(if (samples > 0) intArrayOf(EGL14.EGL_SAMPLE_BUFFERS, 1, EGL14.EGL_SAMPLES, samples) else IntArray(0)),
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            var ok = EGL14.eglChooseConfig(display, attributes(4), 0, configs, 0, 1, count, 0) && count[0] > 0
            if (!ok) ok = EGL14.eglChooseConfig(display, attributes(0), 0, configs, 0, 1, count, 0) && count[0] > 0
            val config = configs[0]
            if (!ok || config == null) return null
            val context = EGL14.eglCreateContext(
                display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0,
            )
            if (context == EGL14.EGL_NO_CONTEXT) return null
            val surface = EGL14.eglCreateWindowSurface(display, config, texture, intArrayOf(EGL14.EGL_NONE), 0)
            if (surface == EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroyContext(display, context)
                return null
            }
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) {
                EGL14.eglDestroySurface(display, surface)
                EGL14.eglDestroyContext(display, context)
                return null
            }
            EGL14.eglSwapInterval(display, 1)
            return AvatarEgl(display, context, surface)
        }
    }
}

/** The figure's GL objects: shaders, vertex and index buffers, textures; draws a posed [AvatarRig]. */
private class AvatarGlScene(private val model: AvatarModel) {
    private val program: Int
    private val uMvp: Int
    private val uColor: Int
    private val uMode: Int
    private val uCutoff: Int
    private val positionBuffers = IntArray(model.vertexSets.size)
    private val uvBuffers = IntArray(model.vertexSets.size)
    private val indexBuffers = IntArray(model.primitives.size)
    private val arrays = IntArray(model.primitives.size)
    private val textures = IntArray(model.textures.size)
    private val white: Int
    private val upload: FloatBuffer

    init {
        program = link(VERTEX, FRAGMENT)
        uMvp = GLES30.glGetUniformLocation(program, "uMvp")
        uColor = GLES30.glGetUniformLocation(program, "uColor")
        uMode = GLES30.glGetUniformLocation(program, "uMode")
        uCutoff = GLES30.glGetUniformLocation(program, "uCutoff")
        GLES30.glUseProgram(program)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uTex"), 0)

        GLES30.glGenBuffers(positionBuffers.size, positionBuffers, 0)
        GLES30.glGenBuffers(uvBuffers.size, uvBuffers, 0)
        var most = 0
        for ((i, vs) in model.vertexSets.withIndex()) {
            most = maxOf(most, vs.positions.size)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, positionBuffers[i])
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, vs.positions.size * 4, null, GLES30.GL_DYNAMIC_DRAW)
            val uv = floats(vs.uvs)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, uvBuffers[i])
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, vs.uvs.size * 4, uv, GLES30.GL_STATIC_DRAW)
        }
        upload = ByteBuffer.allocateDirect(maxOf(most, 3) * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

        GLES30.glGenBuffers(indexBuffers.size, indexBuffers, 0)
        GLES30.glGenVertexArrays(arrays.size, arrays, 0)
        for ((i, p) in model.primitives.withIndex()) {
            GLES30.glBindVertexArray(arrays[i])
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, positionBuffers[p.vertices])
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 0, 0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, uvBuffers[p.vertices])
            GLES30.glEnableVertexAttribArray(1)
            GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 0, 0)
            val idx = ByteBuffer.allocateDirect(p.indices.size * 4).order(ByteOrder.nativeOrder()).asIntBuffer()
            idx.put(p.indices).position(0)
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, indexBuffers[i])
            GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, p.indices.size * 4, idx, GLES30.GL_STATIC_DRAW)
        }
        GLES30.glBindVertexArray(0)

        GLES30.glGenTextures(textures.size, textures, 0)
        for ((i, t) in model.textures.withIndex()) {
            val bytes = model.images.getOrNull(t.image)?.bytes
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[i])
            val bitmap = bytes?.let { decode(it) }
            if (bitmap != null) {
                GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
                bitmap.recycle()
                GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
            } else {
                solid(0xFFFFFFFF.toInt())
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            }
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, t.wrapS)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, t.wrapT)
        }
        val one = IntArray(1)
        GLES30.glGenTextures(1, one, 0)
        white = one[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, white)
        solid(0xFFFFFFFF.toInt())
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
    }

    private fun solid(argb: Int) {
        val px = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        px.setPixel(0, 0, argb)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, px, 0)
        px.recycle()
    }

    /** A picture decoded without premultiplying, so partly clear texels keep their colour. */
    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_TEXTURE) sample *= 2
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPremultiplied = false
            inSampleSize = sample
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private fun floats(a: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().also { it.put(a).position(0) }

    fun draw(rig: AvatarRig, mvp: FloatArray) {
        GLES30.glUseProgram(program)
        GLES30.glUniformMatrix4fv(uMvp, 1, false, mvp, 0)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glFrontFace(GLES30.GL_CCW)
        GLES30.glCullFace(GLES30.GL_BACK)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        for ((i, pos) in rig.positions.withIndex()) {
            upload.clear()
            upload.put(pos).position(0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, positionBuffers[i])
            GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, pos.size * 4, upload)
        }
        // Solid parts first, then see-through ones over them.
        for (pass in 0..1) {
            for ((i, p) in model.primitives.withIndex()) {
                val blend = p.alpha == AvatarAlpha.BLEND
                if (blend != (pass == 1)) continue
                if (p.doubleSided) GLES30.glDisable(GLES30.GL_CULL_FACE) else GLES30.glEnable(GLES30.GL_CULL_FACE)
                if (blend) {
                    GLES30.glEnable(GLES30.GL_BLEND)
                    GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
                    GLES30.glDepthMask(false)
                } else {
                    GLES30.glDisable(GLES30.GL_BLEND)
                    GLES30.glDepthMask(true)
                }
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, if (p.texture >= 0) textures[p.texture] else white)
                GLES30.glUniform4f(uColor, p.color[0], p.color[1], p.color[2], p.color[3])
                GLES30.glUniform1i(uMode, p.alpha.ordinal)
                GLES30.glUniform1f(uCutoff, p.cutoff)
                GLES30.glBindVertexArray(arrays[i])
                GLES30.glDrawElements(GLES30.GL_TRIANGLES, p.indices.size, GLES30.GL_UNSIGNED_INT, 0)
            }
        }
        GLES30.glBindVertexArray(0)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    fun release() {
        GLES30.glDeleteProgram(program)
        GLES30.glDeleteBuffers(positionBuffers.size, positionBuffers, 0)
        GLES30.glDeleteBuffers(uvBuffers.size, uvBuffers, 0)
        GLES30.glDeleteBuffers(indexBuffers.size, indexBuffers, 0)
        GLES30.glDeleteVertexArrays(arrays.size, arrays, 0)
        GLES30.glDeleteTextures(textures.size, textures, 0)
        GLES30.glDeleteTextures(1, intArrayOf(white), 0)
    }

    private companion object {
        /** Pictures bigger than this are shrunk (halved) when read, to keep memory small. */
        const val MAX_TEXTURE = 2048

        const val VERTEX = """#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec2 aUv;
uniform mat4 uMvp;
out vec2 vUv;
void main() {
    vUv = aUv;
    gl_Position = uMvp * vec4(aPos, 1.0);
}
"""

        // The file's lighting is in its textures, so this only looks them up. Colours are written
        // premultiplied, which is what a TextureView composes.
        const val FRAGMENT = """#version 300 es
precision mediump float;
in vec2 vUv;
uniform sampler2D uTex;
uniform vec4 uColor;
uniform int uMode;
uniform float uCutoff;
out vec4 outColor;
void main() {
    vec4 c = texture(uTex, vUv) * uColor;
    if (uMode == 1 && c.a < uCutoff) discard;
    if (uMode != 2) c.a = 1.0;
    outColor = vec4(c.rgb * c.a, c.a);
}
"""

        fun link(vertex: String, fragment: String): Int {
            val v = compile(GLES30.GL_VERTEX_SHADER, vertex)
            val f = compile(GLES30.GL_FRAGMENT_SHADER, fragment)
            val p = GLES30.glCreateProgram()
            GLES30.glAttachShader(p, v)
            GLES30.glAttachShader(p, f)
            GLES30.glLinkProgram(p)
            GLES30.glDeleteShader(v)
            GLES30.glDeleteShader(f)
            val ok = IntArray(1)
            GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
            check(ok[0] != 0) { "avatar shader did not link: " + GLES30.glGetProgramInfoLog(p) }
            return p
        }

        fun compile(type: Int, source: String): Int {
            val s = GLES30.glCreateShader(type)
            GLES30.glShaderSource(s, source)
            GLES30.glCompileShader(s)
            val ok = IntArray(1)
            GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "avatar shader did not compile: " + GLES30.glGetShaderInfoLog(s) }
            return s
        }
    }
}
