package xendroid.compose.ui.x360

import java.io.ByteArrayOutputStream
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/**
 * The dashboard's sounds, one for each kind of moment: moving (on the settings channel too, which has its own), reaching the channel names, bumping
 * an edge, changing channel (up going right, down going left), opening and going back, drilling
 * into a panel and closing it, pinning and unpinning, starting a game, typing a search, flipping a
 * switch, news arriving, signing in, and the startup.
 */
enum class X360Sound {
    MOVE, MOVE_SETTINGS, HEADER, EDGE, CHANNEL_NEXT, CHANNEL_PREV, SELECT, BACK, OPEN, CLOSE,
    PIN, UNPIN, LAUNCH, KEY, TOGGLE, NOTIFY, LOGIN, STARTUP,
}

/**
 * The dashboard's sounds, made here rather than recorded (all but five, which are recordings in
 * res/raw: see X360SoundPlayer). Each layers a crisp attack over a warm
 * body and sits in a small room (a Freeverb-style reverb), which is what makes a UI sound feel
 * solid: a plucked tick for the selection, an airy swoosh that rises or falls with the channel's
 * direction, bell-like pairs of notes to open and go back, and a chord that swells under the
 * startup. Rendered in code as 16-bit mono PCM.
 * Pure, so it is tested without a device.
 */
object X360Synth {
    const val RATE = 44_100
    private const val TWO_PI = 2 * PI

    /** The samples of [sound], between -1 and 1. */
    fun render(sound: X360Sound): FloatArray = when (sound) {
        X360Sound.MOVE, X360Sound.MOVE_SETTINGS -> move()
        X360Sound.CHANNEL_NEXT -> channel(up = true)
        X360Sound.CHANNEL_PREV -> channel(up = false)
        X360Sound.SELECT -> select()
        X360Sound.BACK -> back()
        X360Sound.STARTUP -> startup()
        X360Sound.HEADER -> header()
        X360Sound.EDGE -> edge()
        X360Sound.OPEN -> openPanel()
        X360Sound.CLOSE -> closePanel()
        X360Sound.PIN -> pin()
        X360Sound.UNPIN -> unpin()
        X360Sound.LAUNCH -> launch()
        X360Sound.KEY -> key()
        X360Sound.TOGGLE -> toggle()
        X360Sound.NOTIFY, X360Sound.LOGIN -> notify()
    }

    // ------------------------------------------------------------ the sounds

    /** A pluck: a quick downward glide, a little body under it and a bright click on top. */
    private fun move(): FloatArray {
        val random = Random(1)
        val dry = DoubleArray((0.06 * RATE).toInt())
        var phase = 0.0
        var previous = 0.0
        for (i in dry.indices) {
            val t = i.toDouble() / RATE
            val f = 1900 + 700 * exp(-t / 0.006)
            phase += TWO_PI * f / RATE
            val n = random.nextGaussian()
            val click = (n - previous) * env(t, 0.0002, 0.0012) * 0.25
            previous = n
            dry[i] = sin(phase) * env(t, 0.0008, 0.016) * 0.7 + sin(TWO_PI * 940 * t) * env(t, 0.001, 0.009) * 0.35 + click
        }
        return finish(dry, wet = 0.32, room = 0.62, damp = 0.45, tail = 0.16, peak = 0.34)
    }

    /** Air through a resonant filter sweeping up ([up]) or down, over a soft tone that follows it. */
    private fun channel(up: Boolean): FloatArray {
        val random = Random(7)
        val length = 0.34
        val dry = DoubleArray((length * RATE).toInt())
        val air = Svf()
        val shine = Svf()
        var phase = 0.0
        for (i in dry.indices) {
            val t = i.toDouble() / RATE
            val p = t / length
            val rise = sin(PI * min(1.0, p / 0.42) / 2)
            val a = rise * rise * exp(-max(0.0, p - 0.42) * 5.5)
            val sweep = if (up) p else 1 - p
            val fc = 500 + 2600 * sweep.pow(1.4)
            val n = random.nextGaussian()
            val noise = air.bandPass(n, fc, 0.55) * 0.55 + shine.bandPass(n, fc * 2.1, 0.9) * 0.18
            phase += TWO_PI * (170 + 120 * sweep) / RATE
            dry[i] = (noise + sin(phase) * 0.22) * a
        }
        return finish(dry, wet = 0.3, room = 0.7, damp = 0.4, tail = 0.3, peak = 0.42)
    }

    /** A rising pair of bell notes with a low one under the first. */
    private fun select(): FloatArray {
        val dry = DoubleArray((0.32 * RATE).toInt())
        for (i in dry.indices) {
            val t = i.toDouble() / RATE
            dry[i] = bell(1318.5, t, 1.6, 0.085) * 0.55 + bell(1975.5, t - 0.048, 1.3, 0.12) * 0.7 + bell(659.25, t, 0.6, 0.06) * 0.35
        }
        return finish(dry, wet = 0.34, room = 0.72, damp = 0.35, tail = 0.35, peak = 0.40)
    }

    /** A falling pair, lower and softer than [select]. */
    private fun back(): FloatArray {
        val dry = DoubleArray((0.3 * RATE).toInt())
        for (i in dry.indices) {
            val t = i.toDouble() / RATE
            dry[i] = bell(1174.7, t, 1.0, 0.07) * 0.55 + bell(784.0, t - 0.05, 0.9, 0.1) * 0.65 + bell(392.0, t - 0.05, 0.4, 0.07) * 0.3
        }
        return finish(dry, wet = 0.3, room = 0.7, damp = 0.4, tail = 0.3, peak = 0.32)
    }

    /**
     * An open D chord that swells and brightens, air rising into it, a bell blooming when the
     * startup's line flashes (about 1.15 s in) and high glints around it, all in a larger room.
     */
    private fun startup(): FloatArray {
        val random = Random(2012)
        val dry = DoubleArray((3.4 * RATE).toInt())
        val chord = doubleArrayOf(146.83, 220.0, 293.66, 369.99, 440.0, 659.25)
        val glints = listOf(1.15 to 1174.66, 1.3 to 1479.98, 1.45 to 1760.0, 1.62 to 2217.46)
        var air = 0.0
        var lowPass = 0.0
        for (i in dry.indices) {
            val t = i.toDouble() / RATE
            val pad = smooth(t / 1.25) * exp(-max(0.0, t - 1.6) * 1.1)
            var v = 0.0
            chord.forEachIndexed { k, f ->
                var voice = 0.0
                for (detune in DETUNE) {
                    val g = f * detune
                    voice += sin(TWO_PI * g * t + k) + 0.28 * sin(TWO_PI * 2 * g * t) + 0.1 * sin(TWO_PI * 3 * g * t)
                }
                v += voice * (0.5 / (k + 1.5))
            }
            // The chord's brightness opens as it swells.
            lowPass += (0.03 + 0.25 * smooth(t / 1.4)) * (v - lowPass)
            v = lowPass * pad * 0.2
            air += (0.015 + 0.12 * smooth(t / 1.1)) * (random.nextGaussian() * 0.5 - air)
            v += air * smooth(t / 1.0) * exp(-max(0.0, t - 1.05) * 4) * 0.3
            for ((at, f) in glints) v += bell(f, t - at, 1.2, 0.25) * 0.05
            v += bell(587.33, t - 1.15, 0.8, 0.6) * 0.08
            dry[i] = v
        }
        return finish(dry, wet = 0.45, room = 0.8, damp = 0.3, tail = 1.2, peak = 0.5)
    }

    private val DETUNE = doubleArrayOf(1.0, 1.0035)

    /** Two tiny high glints: the selection reaching the channel names. */
    private fun header(): FloatArray = tones(0.08, wet = 0.28, room = 0.6, damp = 0.5, tail = 0.14, peak = 0.26) { t ->
        bell(2637.0, t, 0.6, 0.02) * 0.5 + bell(3520.0, t - 0.022, 0.5, 0.025) * 0.35
    }

    /** A soft, dull knock: nothing further that way. */
    private fun edge(): FloatArray {
        val random = Random(3)
        val dry = DoubleArray((0.12 * RATE).toInt())
        var phase = 0.0
        var low = 0.0
        for (i in dry.indices) {
            val t = i.toDouble() / RATE
            phase += TWO_PI * (110 + 90 * exp(-t / 0.02)) / RATE
            low += 0.08 * (random.nextGaussian() - low)
            dry[i] = sin(phase) * env(t, 0.001, 0.05) * 0.8 + low * env(t, 0.0005, 0.012) * 0.5
        }
        return finish(dry, wet = 0.15, room = 0.5, damp = 0.6, tail = 0.1, peak = 0.3)
    }

    /** Air rushing in, then a bell: drilling into a panel or opening the keyboard. */
    private fun openPanel(): FloatArray {
        val dry = DoubleArray((0.42 * RATE).toInt())
        whoosh(dry, 0.0, 0.2, up = true, gain = 0.5, seed = 11)
        for (i in dry.indices) {
            val t = i.toDouble() / RATE
            dry[i] += bell(1318.5, t - 0.16, 1.4, 0.11) * 0.55 + bell(659.25, t - 0.16, 0.5, 0.08) * 0.3
        }
        return finish(dry, wet = 0.32, room = 0.72, damp = 0.35, tail = 0.35, peak = 0.42)
    }

    /** The reverse of [openPanel]: air falling away and a lower bell. */
    private fun closePanel(): FloatArray {
        val dry = DoubleArray((0.4 * RATE).toInt())
        whoosh(dry, 0.0, 0.2, up = false, gain = 0.45, seed = 12)
        for (i in dry.indices) {
            val t = i.toDouble() / RATE
            dry[i] += bell(987.77, t - 0.15, 1.0, 0.09) * 0.5 + bell(493.88, t - 0.15, 0.4, 0.07) * 0.28
        }
        return finish(dry, wet = 0.3, room = 0.7, damp = 0.4, tail = 0.3, peak = 0.36)
    }

    /** A quick rising sparkle of four notes. */
    private fun pin(): FloatArray {
        val notes = listOf(0.0 to 1760.0, 0.04 to 2217.46, 0.08 to 2637.02, 0.12 to 3520.0)
        return tones(0.4, wet = 0.36, room = 0.74, damp = 0.32, tail = 0.4, peak = 0.38) { t ->
            var v = bell(880.0, t, 0.5, 0.08) * 0.25
            notes.forEachIndexed { k, (at, f) -> v += bell(f, t - at, 1.1, 0.09) * (0.5 - 0.06 * k) }
            v
        }
    }

    /** Two notes falling, softer than [pin]. */
    private fun unpin(): FloatArray = tones(0.3, wet = 0.3, room = 0.7, damp = 0.4, tail = 0.3, peak = 0.3) { t ->
        bell(2637.02, t, 0.9, 0.07) * 0.45 + bell(1760.0, t - 0.06, 0.8, 0.09) * 0.5
    }

    /** A game starting: air and a tone climbing together into a warm, ringing D major chord. */
    private fun launch(): FloatArray {
        val climb = 0.5
        val dry = DoubleArray((1.0 * RATE).toInt())
        whoosh(dry, 0.0, climb, up = true, gain = 0.55, seed = 21)
        val chord = doubleArrayOf(587.33, 739.99, 880.0, 1174.66)
        for (i in dry.indices) {
            val t = i.toDouble() / RATE
            var v = sin(TWO_PI * (220 + 220 * smooth(t / climb)) * t) * env(t, 0.25, 0.35) * 0.12
            chord.forEachIndexed { k, f -> v += bell(f, t - 0.42 - k * 0.03, 1.0, 0.35) * (0.32 - 0.03 * k) }
            v += bell(293.66, t - 0.42, 0.4, 0.4) * 0.25
            dry[i] += v
        }
        return finish(dry, wet = 0.42, room = 0.8, damp = 0.3, tail = 0.9, peak = 0.5)
    }

    /** A key of the on-screen keyboard: very short and soft. */
    private fun key(): FloatArray {
        val random = Random(5)
        val dry = DoubleArray((0.03 * RATE).toInt())
        var previous = 0.0
        for (i in dry.indices) {
            val t = i.toDouble() / RATE
            val n = random.nextGaussian()
            dry[i] = sin(TWO_PI * 1300 * t) * env(t, 0.0006, 0.007) * 0.6 + (n - previous) * env(t, 0.0002, 0.001) * 0.2
            previous = n
        }
        return finish(dry, wet = 0.18, room = 0.55, damp = 0.5, tail = 0.08, peak = 0.22)
    }

    /** A switch: a small click and two short notes. */
    private fun toggle(): FloatArray {
        val random = Random(9)
        val dry = DoubleArray((0.1 * RATE).toInt())
        var previous = 0.0
        for (i in dry.indices) {
            val t = i.toDouble() / RATE
            val n = random.nextGaussian()
            dry[i] = (n - previous) * env(t, 0.0002, 0.0015) * 0.35 + bell(1567.98, t - 0.012, 0.7, 0.03) * 0.5 +
                bell(2093.0, t - 0.04, 0.6, 0.035) * 0.4
            previous = n
        }
        return finish(dry, wet = 0.25, room = 0.62, damp = 0.45, tail = 0.16, peak = 0.3)
    }

    /** News: three bell notes climbing an open fifth, with a low one under them. */
    private fun notify(): FloatArray = tones(0.6, wet = 0.4, room = 0.78, damp = 0.32, tail = 0.7, peak = 0.42) { t ->
        bell(880.0, t, 1.2, 0.16) * 0.45 + bell(1318.51, t - 0.09, 1.1, 0.18) * 0.45 +
            bell(1760.0, t - 0.18, 1.0, 0.25) * 0.5 + bell(440.0, t, 0.4, 0.2) * 0.25
    }

    /** [seconds] of [voice] (a function of time) through the room. */
    private inline fun tones(
        seconds: Double, wet: Double, room: Double, damp: Double, tail: Double, peak: Double, voice: (Double) -> Double,
    ): FloatArray {
        val dry = DoubleArray((seconds * RATE).toInt())
        for (i in dry.indices) dry[i] = voice(i.toDouble() / RATE)
        return finish(dry, wet, room, damp, tail, peak)
    }

    /** Noise through a band-pass sweeping up ([up]) or down, added into [dry] from [start] for [length] seconds. */
    private fun whoosh(dry: DoubleArray, start: Double, length: Double, up: Boolean, gain: Double, seed: Long) {
        val random = Random(seed)
        val filter = Svf()
        val count = (length * RATE).toInt()
        val from = (start * RATE).toInt()
        for (i in 0 until count) {
            val j = from + i
            if (j >= dry.size) break
            val p = i.toDouble() / count
            val s = if (up) p else 1 - p
            val a = sin(PI * p).pow(1.5)
            dry[j] += filter.bandPass(random.nextGaussian(), 400 + 3000 * s.pow(1.3), 0.6) * a * gain
        }
    }

    // ------------------------------------------------------------ building blocks

    /** A quick attack and an exponential decay; 0 before the note starts. */
    private fun env(t: Double, attack: Double, decay: Double): Double =
        if (t < 0) 0.0 else min(1.0, t / attack) * exp(-t / decay)

    /** An FM bell: its brightness ([index]) fades fast, and its pitch drops a hair at the strike. */
    private fun bell(f: Double, t: Double, index: Double, decay: Double): Double {
        if (t < 0) return 0.0
        val mod = index * exp(-t / 0.05)
        val strike = 1 + 0.04 * exp(-t / 0.006)
        return env(t, 0.0015, decay) * sin(TWO_PI * f * strike * t + mod * sin(TWO_PI * f * 2 * t))
    }

    private fun smooth(x: Double): Double {
        val c = x.coerceIn(0.0, 1.0)
        return c * c * (3 - 2 * c)
    }

    /** [dry] through the room, a [tail] of reverb after it, gently saturated to [peak] and faded out at the end. */
    private fun finish(dry: DoubleArray, wet: Double, room: Double, damp: Double, tail: Double, peak: Double): FloatArray {
        val n = dry.size + (tail * RATE).toInt()
        val reverb = Reverb(room, damp)
        val out = DoubleArray(n)
        for (i in 0 until n) {
            val d = if (i < dry.size) dry[i] else 0.0
            out[i] = d + reverb.process(d) * wet
        }
        val max = out.maxOf { abs(it) }.takeIf { it > 0 } ?: 1.0
        val norm = tanh(1.1)
        val result = FloatArray(n) { (tanh(out[it] * peak / max * 1.1) / norm).toFloat() }
        val fade = min(n, (0.03 * RATE).toInt())
        for (j in 0 until fade) result[n - fade + j] *= 1f - (j + 1).toFloat() / fade
        return result
    }

    /** Freeverb's shape at small size: four damped combs in parallel, two allpasses in series. */
    private class Reverb(private val room: Double, private val damp: Double) {
        private val combs = intArrayOf(1116, 1188, 1277, 1356).map { DoubleArray(it) }
        private val combAt = IntArray(4)
        private val combStore = DoubleArray(4)
        private val alls = intArrayOf(556, 441).map { DoubleArray(it) }
        private val allAt = IntArray(2)

        fun process(x: Double): Double {
            var out = 0.0
            for (c in combs.indices) {
                val buf = combs[c]
                val i = combAt[c]
                val y = buf[i]
                combStore[c] = y * (1 - damp) + combStore[c] * damp
                buf[i] = x + combStore[c] * room
                combAt[c] = (i + 1) % buf.size
                out += y
            }
            for (a in alls.indices) {
                val buf = alls[a]
                val i = allAt[a]
                val b = buf[i]
                val y = -out + b
                buf[i] = out + b * 0.5
                allAt[a] = (i + 1) % buf.size
                out = y
            }
            return out * 0.25
        }
    }

    /** A Chamberlin state-variable filter, used for its band-pass. */
    private class Svf {
        private var low = 0.0
        private var band = 0.0

        fun bandPass(x: Double, cutoff: Double, damping: Double): Double {
            val f = 2 * sin(PI * min(cutoff, RATE / 6.0) / RATE)
            low += f * band
            val high = x - low - damping * band
            band += f * high
            return band
        }
    }

    /** [samples] as a WAV file: RIFF header, 16-bit little-endian mono PCM at [RATE]. */
    fun wav(samples: FloatArray): ByteArray {
        val data = samples.size * 2
        val out = ByteArrayOutputStream(44 + data)
        fun int(v: Int) { out.write(v and 255); out.write(v shr 8 and 255); out.write(v shr 16 and 255); out.write(v shr 24 and 255) }
        fun short(v: Int) { out.write(v and 255); out.write(v shr 8 and 255) }
        out.write("RIFF".toByteArray(Charsets.US_ASCII)); int(36 + data)
        out.write("WAVE".toByteArray(Charsets.US_ASCII))
        out.write("fmt ".toByteArray(Charsets.US_ASCII)); int(16); short(1); short(1); int(RATE); int(RATE * 2); short(2); short(16)
        out.write("data".toByteArray(Charsets.US_ASCII)); int(data)
        for (s in samples) short((s.coerceIn(-1f, 1f) * 32767f).toInt())
        return out.toByteArray()
    }
}
