package xendroid.compose.ui.x360

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import android.media.audiofx.LoudnessEnhancer
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt
import xendroid.compose.R
import xendroid.compose.ui.design.LocalFocusMove
import xendroid.compose.ui.design.LocalSelectSound

/**
 * Plays [X360Synth]'s sounds with little delay: each is rendered once into the app's cache as a
 * WAV (kept for the next start) and loaded into a [SoundPool] on the game (media) stream, so they
 * follow the volume buttons like the startup does. (As sonification they played on the system
 * stream, which the buttons do not change: turned all the way down they were still loud.)
 */
internal class X360SoundPlayer(private val context: Context) {
    private val pool = SoundPool.Builder()
        .setMaxStreams(6)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .build()
    private val ids = HashMap<X360Sound, Int>()
    private val ready = HashSet<Int>()
    /** The built-in file of each sound, for a player's file that will not load. */
    private val builtIn = HashMap<X360Sound, File>()
    /** The player's own sounds (Settings → Interface), by the id they were loaded as. */
    private val custom = HashMap<Int, X360Sound>()

    init {
        pool.setOnLoadCompleteListener { _, id, status ->
            if (status == 0) { synchronized(ready) { ready += id }; return@setOnLoadCompleteListener }
            // A file of the player's that SoundPool cannot read: the built-in sound plays instead.
            val sound = synchronized(custom) { custom.remove(id) } ?: return@setOnLoadCompleteListener
            val file = synchronized(builtIn) { builtIn[sound] } ?: return@setOnLoadCompleteListener
            val again = pool.load(file.path, 1)
            synchronized(ids) { ids[sound] = again }
        }
    }

    /** Renders what is missing from the cache and loads everything (or just [only]); off the main thread. */
    suspend fun load(only: Set<X360Sound>? = null) = withContext(Dispatchers.IO) {
        for (sound in X360Sound.entries) {
            // The startup has a player of its own ([X360StartupAudio]).
            if (sound == X360Sound.STARTUP) continue
            if (only != null && sound !in only) continue
            runCatching {
                val file = builtInFile(context, sound)
                synchronized(builtIn) { builtIn[sound] = file }
                val own = X360Custom.soundFile(context, sound)
                val id = pool.load((own ?: file).path, 1)
                if (own != null) synchronized(custom) { custom[id] = sound }
                synchronized(ids) { ids[sound] = id }
            }.onFailure { Log.w("X360Sounds", "Preparing ${sound.name} failed", it) }
        }
    }

    /** Plays [sound]; false while it is not loaded yet. */
    fun play(sound: X360Sound): Boolean {
        val id = synchronized(ids) { ids[sound] } ?: return false
        if (!synchronized(ready) { id in ready }) return false
        // The player's own sounds play at their own level.
        val v = if (synchronized(custom) { id in custom }) 1f else volume(sound)
        return pool.play(id, v, v, 1, 0, 1f) != 0
    }

    fun release() = pool.release()

    private fun volume(sound: X360Sound): Float = when (sound) {
        X360Sound.MOVE, X360Sound.HEADER -> 1f
        X360Sound.MOVE_SETTINGS -> 0.9f
        X360Sound.KEY -> 0.8f
        X360Sound.EDGE -> 0.7f
        X360Sound.CHANNEL_NEXT, X360Sound.CHANNEL_PREV -> 0.6f
        X360Sound.SELECT, X360Sound.BACK, X360Sound.OPEN, X360Sound.CLOSE, X360Sound.TOGGLE, X360Sound.PIN, X360Sound.UNPIN -> 0.8f
        X360Sound.NOTIFY, X360Sound.LOGIN -> 0.9f
        X360Sound.LAUNCH, X360Sound.STARTUP -> 1f
    }

    companion object {
        /** Bump when [X360Synth] or a recording changes a sound, so the cached WAVs are made again. */
        private const val VERSION = "v13"

        /**
         * The sounds that are recordings (res/raw): moving (also onto the channel names), moving in settings, select
         * (also opening and pinning), back (also closing and unpinning), launch, changing channel left and right, signing in,
         * news (the achievement) and typing on the on-screen keyboard. The others are rendered by [X360Synth].
         */
        private fun recordingOf(sound: X360Sound): Int? = when (sound) {
            X360Sound.MOVE, X360Sound.HEADER -> R.raw.x360_move
            X360Sound.MOVE_SETTINGS -> R.raw.x360_move_settings
            X360Sound.SELECT, X360Sound.OPEN, X360Sound.PIN -> R.raw.x360_select
            X360Sound.BACK, X360Sound.CLOSE, X360Sound.UNPIN -> R.raw.x360_back
            X360Sound.LAUNCH -> R.raw.x360_launch
            X360Sound.NOTIFY -> R.raw.x360_notify
            X360Sound.LOGIN -> R.raw.x360_login
            X360Sound.CHANNEL_PREV -> R.raw.x360_page_left
            X360Sound.CHANNEL_NEXT -> R.raw.x360_page_right
            X360Sound.KEY -> R.raw.x360_key
            else -> null
        }

        /** How loud a recording is made, its loudest sample as a share of full scale: the same as the rendered sound it stands in for. */
        private fun recordingPeak(sound: X360Sound): Float = when (sound) {
            X360Sound.MOVE, X360Sound.HEADER -> 0.90f
            X360Sound.MOVE_SETTINGS -> 0.50f
            X360Sound.SELECT, X360Sound.OPEN, X360Sound.PIN -> 0.40f
            X360Sound.BACK, X360Sound.CLOSE, X360Sound.UNPIN -> 0.32f
            X360Sound.LAUNCH -> 0.50f
            X360Sound.NOTIFY -> 0.50f
            X360Sound.LOGIN -> 0.45f
            X360Sound.CHANNEL_NEXT -> 0.42f
            else -> 0.36f
        }

        /** A recording of two or more beats of which only the first is kept: moving about the settings screens. */
        private fun recordingFirstBeat(sound: X360Sound): Boolean = sound == X360Sound.MOVE_SETTINGS

        /** The built-in [sound] as a WAV in the cache, made the first time. Blocking. */
        fun builtInFile(context: Context, sound: X360Sound): File {
            val dir = File(context.cacheDir, "x360-sounds").apply { mkdirs() }
            val file = File(dir, "${sound.name.lowercase()}-$VERSION.wav")
            if (!file.isFile) {
                val tmp = File(dir, file.name + ".tmp")
                val recording = recordingOf(sound)
                if (recording != null) tmp.writeBytes(X360Wav.levelled(context.resources.openRawResource(recording).use { it.readBytes() }, recordingPeak(sound), firstBeatOnly = recordingFirstBeat(sound)))
                else tmp.writeBytes(X360Synth.wav(X360Synth.render(sound)))
                tmp.renameTo(file)
            }
            return file
        }
    }
}

/**
 * The startup's sound, on a MediaPlayer of its own and the media volume like the startup video:
 * the player's own startup sound when there is one, else the built-in chord. In the dashboard's
 * SoundPool it was the last of the sixteen to load and the startup waited half a second for it, so
 * it mostly started silent; SoundPool also cuts a sound longer than a few seconds. It plays to its
 * end even once the dashboard is up, and releases itself then.
 */
internal class X360StartupAudio private constructor(private val player: MediaPlayer, private val enhancer: LoudnessEnhancer?) {
    private var released = false
    private var started = false

    fun start() {
        if (released || started) return
        started = true
        runCatching { player.start() }
    }

    /** Its level, 0 to 1 (a fade as the startup is skipped). */
    fun volume(v: Float) {
        if (!released) runCatching { player.setVolume(v, v) }
    }

    fun release() {
        if (released) return
        released = true
        runCatching { enhancer?.release() }
        runCatching { player.release() }
    }

    /** Released if it never played; one that plays goes on to its end. */
    fun releaseUnlessPlaying() {
        if (!started) release()
    }

    companion object {
        /**
         * Ready to play: the player's startup sound, or the built-in chord when there is none or it
         * will not play. [boostDb] makes it louder (the startup video's setting, when it plays over
         * the video). Null if neither plays. Off the main thread.
         */
        suspend fun prepare(context: Context, boostDb: Int = 0): X360StartupAudio? = withContext(Dispatchers.IO) {
            val own = X360Custom.soundFile(context, X360Sound.STARTUP)
            val files = listOfNotNull(own) + listOfNotNull(runCatching { X360SoundPlayer.builtInFile(context, X360Sound.STARTUP) }.getOrNull())
            for (file in files) {
                val player = MediaPlayer()
                val ok = runCatching {
                    player.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build(),
                    )
                    player.setDataSource(file.path)
                    player.prepare()
                }.isSuccess
                if (!ok) {
                    Log.w("X360Sounds", "The startup sound ${file.name} will not play")
                    player.release()
                    continue
                }
                // Given up on meanwhile (the startup did not wait): not kept.
                if (!isActive) { player.release(); return@withContext null }
                val enhancer = if (boostDb > 0) runCatching {
                    LoudnessEnhancer(player.audioSessionId).apply {
                        setTargetGain(boostDb * 100)
                        setEnabled(true)
                    }
                }.getOrNull() else null
                val audio = X360StartupAudio(player, enhancer)
                player.setOnCompletionListener { audio.release() }
                return@withContext audio
            }
            null
        }
    }
}

/** What the dashboard's parts call to make a sound; silent outside the dashboard and with sounds off. */
internal val LocalX360Sound = staticCompositionLocalOf<(X360Sound) -> Boolean> { { false } }

/** The dashboard's sound player for as long as it is on screen, muted while [enabled] is false. */
@Composable
internal fun rememberX360SoundPlayer(enabled: Boolean): (X360Sound) -> Boolean {
    val context = LocalContext.current
    // Made again when the player's own sounds change.
    val player = remember(X360Custom.revision) { X360SoundPlayer(context.applicationContext) }
    // Let go a moment late: a line that leaves the dashboard (a screen opening, the Experience switching off) is heard to its end.
    DisposableEffect(player) {
        onDispose { android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ player.release() }, 1500L) }
    }
    LaunchedEffect(player) { player.load() }
    val on = rememberUpdatedState(enabled)
    return remember(player) { { sound: X360Sound -> on.value && player.play(sound) } }
}

/** What the in-game Guide plays; the dashboard's other sounds are not loaded for it. */
private val IN_GAME_GUIDE_SOUNDS = setOf(
    X360Sound.OPEN, X360Sound.CLOSE, X360Sound.MOVE_SETTINGS, X360Sound.CHANNEL_NEXT, X360Sound.CHANNEL_PREV,
    X360Sound.SELECT, X360Sound.BACK,
)

/** A tick of the cursor this soon after another sound is left out: touching a row moves the cursor and chooses it together. */
private const val CLICK_MASKS_MOVE_MS = 90L

/**
 * The in-game Guide's sounds, on the game's media stream like the dashboard's. The player is made
 * only while [active] (the Xbox 360 Experience is on) and its sounds are on, with just the sounds
 * the Guide plays loaded, and it is there from the start of the game so the first opening is heard.
 */
@Composable
internal fun rememberInGameGuideSound(active: Boolean): (X360Sound) -> Boolean {
    val context = LocalContext.current
    val live = active && rememberX360Sounds()
    val player = remember(live, X360Custom.revision) { if (live) X360SoundPlayer(context.applicationContext) else null }
    DisposableEffect(player) { onDispose { player?.release() } }
    LaunchedEffect(player) { player?.load(IN_GAME_GUIDE_SOUNDS) }
    return remember(player) {
        val lastClick = LongArray(1)
        val play: (X360Sound) -> Boolean = play@{ sound ->
            if (player == null) return@play false
            val now = SystemClock.uptimeMillis()
            if (sound == X360Sound.MOVE_SETTINGS && now - lastClick[0] < CLICK_MASKS_MOVE_MS) return@play false
            val played = player.play(sound)
            if (played && sound != X360Sound.MOVE_SETTINGS) lastClick[0] = now
            played
        }
        play
    }
}

/** What the screens past the dashboard keep loaded: the Guide's sounds (it opens over them), what its lines play and the keyboard's typing. */
private val SETTINGS_SCREEN_SOUNDS = IN_GAME_GUIDE_SOUNDS + setOf(X360Sound.EDGE, X360Sound.LAUNCH, X360Sound.KEY)

/** A screen taking focus as it opens is not a move: this long after it opens, none sounds. */
private const val OPEN_QUIET_MS = 600L

/** Two moves closer than this are one (a row and the box around it both take focus). */
private const val STEP_MS = 70L

/**
 * Gives the screens that the dashboard's tiles open (settings, profiles, controls, drivers, about…) the
 * move sound of settings, as focus steps from one element to the next in them. [active] is false in
 * the dashboard (which has its own sounds), with the experience off and with sounds off; [screen]
 * changes with each screen, and what takes focus as one opens stays quiet.
 */
@Composable
internal fun ProvideSettingsMove(screen: String?, active: Boolean, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val live = active && rememberX360Sounds()
    val player = remember(live, X360Custom.revision) { if (live) X360SoundPlayer(context.applicationContext) else null }
    // Let go a moment late: a line that leaves for another screen (the dashboard, which this player is not for) is heard to its end.
    DisposableEffect(player) {
        onDispose { player?.let { p -> android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ p.release() }, 1500L) } }
    }
    LaunchedEffect(player) { player?.load(SETTINGS_SCREEN_SOUNDS) }
    val openedAt = rememberUpdatedState(remember(screen) { SystemClock.uptimeMillis() })
    val move: (() -> Unit)? = remember(player) {
        var last = 0L
        player?.let { p ->
            {
                val now = SystemClock.uptimeMillis()
                if (now - openedAt.value > OPEN_QUIET_MS && now - last > STEP_MS) {
                    last = now
                    p.play(X360Sound.MOVE_SETTINGS)
                }
            }
        }
    }
    // A category chosen in a list (A or a tap): the select sound of the dashboard's tiles.
    val select: (() -> Unit)? = remember(player) { player?.let { p -> { p.play(X360Sound.SELECT); Unit } } }
    // The Guide over one of these screens plays through this player, as the dashboard's plays through its own.
    val play: (X360Sound) -> Boolean = remember(player) { { sound: X360Sound -> player?.play(sound) ?: false } }
    CompositionLocalProvider(LocalFocusMove provides move, LocalSelectSound provides select, LocalX360Sound provides play) { content() }
}

/** A recording as the dashboard plays it: 16-bit PCM, silence trimmed off, its loudest sample brought to a level, written as a plain WAV. */
internal object X360Wav {
    /** What counts as sound when trimming: a share of the loudest sample (about -36 dB). */
    private const val FLOOR = 0.015f
    private const val LEAD_MS = 3
    private const val TAIL_MS = 20
    private const val FADE_MS = 10
    /** Silence this long ends a beat. */
    private const val GAP_MS = 40

    /**
     * [wav] (16-bit PCM, any extra chunks) with its loudest sample scaled to [peak] (0 to 1) and
     * nothing else kept but the audio: recordings are quiet beside the rendered sounds (a SoundPool
     * plays no louder than 1), and this makes them the same whichever file is put in. With [trim],
     * the silence before the first sound and after the last goes too (a recording that waits half a
     * second before its click would make every move late), the end fading out over a few
     * milliseconds. With [firstBeatOnly] it stops at the first silence of [GAP_MS] after the sound
     * begins: one beat of a recording of several. Returned as it is when it holds no audio chunk.
     */
    fun levelled(wav: ByteArray, peak: Float, trim: Boolean = true, firstBeatOnly: Boolean = false): ByteArray {
        val src = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        var channels = 1
        var rate = 44100
        var dataAt = -1
        var dataLen = 0
        var at = 12
        while (at + 8 <= wav.size) {
            val id = String(wav, at, 4, Charsets.US_ASCII)
            val len = src.getInt(at + 4)
            if (id == "fmt " && at + 20 <= wav.size) {
                channels = src.getShort(at + 10).toInt().coerceAtLeast(1)
                rate = src.getInt(at + 12)
            }
            if (id == "data") {
                dataAt = at + 8
                dataLen = if (len < 0) wav.size - dataAt else minOf(len, wav.size - dataAt)
                break
            }
            if (len < 0 || len > wav.size) break
            at += 8 + len + (len and 1)
        }
        if (dataAt < 0) return wav
        val frames = dataLen / 2 / channels
        var loudest = 1
        for (i in 0 until frames * channels) loudest = maxOf(loudest, abs(src.getShort(dataAt + 2 * i).toInt()))
        var from = 0
        var to = frames
        if (trim) {
            val floor = (loudest * FLOOR).toInt()
            val gap = rate * GAP_MS / 1000
            var first = -1
            var last = -1
            for (f in 0 until frames) {
                var heard = false
                for (c in 0 until channels) if (abs(src.getShort(dataAt + 2 * (f * channels + c)).toInt()) > floor) heard = true
                if (heard) {
                    if (first < 0) first = f
                    last = f
                } else if (firstBeatOnly && first >= 0 && f - last >= gap) break
            }
            if (first >= 0) {
                from = maxOf(0, first - rate * LEAD_MS / 1000)
                to = minOf(frames, last + 1 + rate * TAIL_MS / 1000)
            }
        }
        val kept = to - from
        val fade = minOf(rate * FADE_MS / 1000, kept / 4)
        val gain = peak.coerceIn(0f, 1f) * 32767f / loudest
        val bytes = kept * channels * 2
        val out = ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray(Charsets.US_ASCII)).putInt(36 + bytes).put("WAVE".toByteArray(Charsets.US_ASCII))
        out.put("fmt ".toByteArray(Charsets.US_ASCII)).putInt(16).putShort(1).putShort(channels.toShort())
            .putInt(rate).putInt(rate * channels * 2).putShort((channels * 2).toShort()).putShort(16)
        out.put("data".toByteArray(Charsets.US_ASCII)).putInt(bytes)
        for (f in 0 until kept) {
            val left = kept - f
            val fadeOut = if (trim && left <= fade) left.toFloat() / fade else 1f
            for (c in 0 until channels) {
                val v = src.getShort(dataAt + 2 * ((from + f) * channels + c)) * gain * fadeOut
                out.putShort(v.roundToInt().coerceIn(-32768, 32767).toShort())
            }
        }
        return out.array()
    }
}
