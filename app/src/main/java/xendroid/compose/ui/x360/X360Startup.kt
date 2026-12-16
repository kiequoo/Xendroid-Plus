package xendroid.compose.ui.x360

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import android.widget.VideoView
import android.media.AudioAttributes
import android.media.audiofx.LoudnessEnhancer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import xendroid.compose.ui.design.XdLogo
import kotlin.math.PI
import kotlin.math.sin

/** How long the startup runs before it hands over to the dashboard. */
private const val STARTUP_MS = 3000f

/**
 * When the mark has risen and only the glow still moves. The dashboard behind the startup is built then, not before:
 * built in the first second, while the streaks cross, it froze the screen for a tenth of a second or more a few
 * times; here it freezes a still screen instead.
 */
private const val QUIET_MS = 2100f

/** A streak of light: which side it comes from, its height and thickness, when it starts. */
private class Streak(val fromRight: Boolean, val y: Float, val thickness: Float, val delayMs: Float, val length: Float)

private val streaks = listOf(
    Streak(fromRight = false, y = -0.14f, thickness = 5f, delayMs = 0f, length = 0.6f),
    Streak(fromRight = true, y = 0.09f, thickness = 3f, delayMs = 110f, length = 0.5f),
    Streak(fromRight = false, y = 0.05f, thickness = 9f, delayMs = 220f, length = 0.45f),
    Streak(fromRight = true, y = -0.06f, thickness = 2f, delayMs = 320f, length = 0.7f),
    Streak(fromRight = false, y = 0.17f, thickness = 3f, delayMs = 420f, length = 0.4f),
)

/**
 * The Xbox 360 Experience starting up, before the dashboard's tiles fly in: streaks of green light
 * cross a dark screen from both sides and meet in a line, the line flashes, and the app's own mark
 * rises out of the glow, over a swelling chord ([X360Sound.STARTUP]). An original sequence; any
 * button or a tap skips it.
 *
 * Or the player's own video. Its sound is the video's own, unless the player has a startup sound
 * of their own (Settings → Interface → sounds): that one plays in its place, the video silent.
 */
@Composable
internal fun X360Startup(soundsOn: Boolean, skipSignal: Int = 0, onQuiet: () -> Unit = {}, onDone: () -> Unit) {
    // The player's own startup video (Settings → Interface), if there is one and it plays.
    val context = LocalContext.current
    val video = remember { X360Custom.bootVideo(context) }
    var videoFailed by remember { mutableStateOf(false) }
    val useVideo = video != null && !videoFailed
    val boostDb = remember { X360Custom.bootBoostDb(context) }
    // A startup sound of the player's own takes the video's place (with the dashboard's sounds on).
    val ownSound = remember { soundsOn && X360Custom.soundFile(context, X360Sound.STARTUP) != null }
    val overVideo = video != null && ownSound
    // The startup's sound (own or built in), on a player of its own; ready or given up on.
    var audio by remember { mutableStateOf<X360StartupAudio?>(null) }
    var audioSettled by remember { mutableStateOf(!soundsOn) }
    val enhancer = remember { arrayOfNulls<LoudnessEnhancer>(1) }
    val clock = remember { Animatable(0f) }
    val fade = remember { Animatable(1f) }
    var leaving by remember { mutableStateOf(false) }
    val done by rememberUpdatedState(onDone)
    val onQuietNow by rememberUpdatedState(onQuiet)
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }

    // [skipped]: a button, a tap or Back; the sound fades with the screen. At its natural end
    // the sound plays on to its own end over the dashboard, as the console's did.
    fun finish(skipped: Boolean) {
        if (leaving) return
        leaving = true
        // Left early, the dashboard is built behind the fade (at the natural end it is built already).
        onQuietNow()
        scope.launch {
            fade.animateTo(0f, tween(340, easing = X360Ease)) { if (skipped) audio?.volume(value) }
            if (skipped) audio?.release()
            done()
        }
    }

    // A button the dashboard saw (it counts them up) skips it, wherever the focus is.
    LaunchedEffect(skipSignal) { if (skipSignal > 0) finish(skipped = true) }
    // Keep the key focus here for the first moments: a video view or the dashboard behind can take it.
    LaunchedEffect(Unit) {
        repeat(8) {
            runCatching { focus.requestFocus() }
            delay(150)
        }
    }
    LaunchedEffect(Unit) {
        // Waited for, so picture and sound start together; never long (the first start renders the chord).
        if (soundsOn) audio = withTimeoutOrNull(2500) { X360StartupAudio.prepare(context, if (overVideo) boostDb else 0) }
        audioSettled = true
    }
    LaunchedEffect(audioSettled, useVideo) {
        // A video of the player's runs to its end (or a button, a tap); it starts its sound itself.
        // A video the dashboard is not held back for: it is built behind it at once.
        if (useVideo) { onQuietNow(); return@LaunchedEffect }
        if (!audioSettled) return@LaunchedEffect
        audio?.start()
        // The dashboard behind may be built once the mark is in and only the glow still moves.
        launch { snapshotFlow { clock.value >= QUIET_MS }.first { it }; onQuietNow() }
        clock.animateTo(STARTUP_MS, tween(STARTUP_MS.toInt(), easing = LinearEasing))
        finish(skipped = false)
    }
    // Not played (the video's own sound ran instead): let go. One that played goes on to its end.
    DisposableEffect(Unit) { onDispose { audio?.releaseUnlessPlaying() } }
    BackHandler { finish(skipped = true) }

    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = fade.value }
            .background(Color.Black)
            .focusRequester(focus)
            .onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown) finish(skipped = true)
                true
            }
            .focusable()
            .pointerInput(Unit) { detectTapGestures { finish(skipped = true) } }
            .drawBehind { if (!useVideo) drawLight(clock.value) },
    ) {
        // The video waits for its sound to be ready (a moment of black), so they start together.
        if (useVideo && video != null && audioSettled) {
            AndroidView(
                factory = { ctx ->
                    VideoView(ctx).apply {
                        // A VideoView asks for the key focus when made, which left no key (A included) for the skip.
                        isFocusable = false
                        isFocusableInTouchMode = false
                        // On the media volume, like any video player.
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                                .build(),
                        )
                        setVideoPath(video.path)
                        setOnPreparedListener { player ->
                            player.isLooping = false
                            val own = if (overVideo) audio else null
                            if (own != null) {
                                // The player's startup sound in place of the video's own.
                                player.setVolume(0f, 0f)
                                own.start()
                            } else if (boostDb > 0) {
                                // Louder by the setting's dB (Settings → Interface), where the device allows it.
                                enhancer[0] = runCatching {
                                    LoudnessEnhancer(player.audioSessionId).apply {
                                        setTargetGain(boostDb * 100)
                                        setEnabled(true)
                                    }
                                }.getOrNull()
                            }
                            start()
                        }
                        setOnCompletionListener { finish(skipped = false) }
                        // A video Android cannot play: the built-in startup runs instead.
                        setOnErrorListener { _, _, _ -> videoFailed = true; true }
                    }
                },
                onRelease = {
                    it.stopPlayback()
                    enhancer[0]?.release()
                    enhancer[0] = null
                },
                modifier = Modifier.align(Alignment.Center).fillMaxSize(),
            )
            // Taps skip it here too (the video view would take them otherwise).
            Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { finish(skipped = true) } })
        } else Column(
            Modifier.align(Alignment.Center).graphicsLayer {
                val p = X360Ease.transform(phase(clock.value, 1300f, 750f))
                alpha = p
                scaleX = 1.1f - 0.1f * p
                scaleY = 1.1f - 0.1f * p
            },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            XdLogo(size = 72.dp)
            Text("xendroid+", style = x360Style(34.dp, FontWeight.Light), color = Color.White)
        }
    }
}

/** 0 before [start], 1 after [start] + [length], linear between. */
private fun phase(t: Float, start: Float, length: Float): Float = ((t - start) / length).coerceIn(0f, 1f)

private fun DrawScope.drawLight(t: Float) {
    val w = size.width
    val h = size.height
    val cx = w / 2f
    val cy = h / 2f
    val green = X360Colors.green
    val glow = Color(0xFF8FE36A)

    // The glow the mark rises from, and the screen lifting from black towards the dashboard's grey.
    val lift = phase(t, 1200f, 1500f)
    if (lift > 0f) {
        drawRect(Brush.verticalGradient(listOf(X360Colors.bgTop.copy(alpha = 0.55f * lift), Color.Transparent)))
        drawCircle(
            Brush.radialGradient(listOf(green.copy(alpha = 0.42f * lift), Color.Transparent), center = Offset(cx, cy), radius = w * 0.42f),
            radius = w * 0.42f, center = Offset(cx, cy),
        )
    }

    // Streaks crossing in from both sides and drawing together on the middle line.
    for (s in streaks) {
        val p = X360Ease.transform(phase(t, s.delayMs, 1150f))
        if (p <= 0f || p >= 1f) continue
        val alpha = sin(PI * p).toFloat()
        val dir = if (s.fromRight) 1f else -1f
        val x = cx + dir * (1f - p) * w * 0.85f
        val y = cy + s.y * h * (1f - p)
        val length = w * s.length * (1f - 0.55f * p)
        val thick = s.thickness.dp.toPx() * (1f - 0.5f * p)
        fun streak(height: Float, a: Float) = drawRect(
            Brush.horizontalGradient(
                0f to Color.Transparent, 0.3f to green.copy(alpha = a), 0.5f to Color.White.copy(alpha = a),
                0.7f to green.copy(alpha = a), 1f to Color.Transparent,
                startX = x - length / 2f, endX = x + length / 2f,
            ),
            topLeft = Offset(x - length / 2f, y - height / 2f), size = Size(length, height),
        )
        streak(thick * 5f, alpha * 0.16f)
        streak(thick, alpha * 0.95f)
    }

    // Where they meet: a line that opens across the screen and fades.
    val line = phase(t, 1150f, 650f)
    if (line > 0f && line < 1f) {
        val a = sin(PI * line).toFloat()
        val half = w * 0.42f * X360Ease.transform(line)
        val thick = 2.dp.toPx()
        drawRect(
            Brush.horizontalGradient(
                0f to Color.Transparent, 0.5f to glow.copy(alpha = a), 1f to Color.Transparent,
                startX = cx - half, endX = cx + half,
            ),
            topLeft = Offset(cx - half, cy - thick * 3f), size = Size(half * 2f, thick * 6f),
        )
        drawRect(Color.White.copy(alpha = 0.12f * a))
    }
}
