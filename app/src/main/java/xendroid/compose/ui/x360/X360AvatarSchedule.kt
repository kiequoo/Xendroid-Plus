package xendroid.compose.ui.x360

import kotlin.random.Random

/*
 * What a standing avatar does and when, as the console's avatars do it: the greeting once, then the
 * standing-around loop, and every few rounds of that loop a gesture out of the file's own animations (a look
 * round, a stretch, a yawn, a check of its bling), after which it settles back to standing. Pure arithmetic over
 * clip lengths, so it is tested without a model or a screen; AvatarPlayer poses the figure from what it says.
 */

/**
 * Which clip plays at what time. [durations] is each clip's length in seconds; [hello] the greeting (-1 for none)
 * and [idle] the standing loop (-1 when the file has no animations); [gestures] what it may do now and then, each
 * one clip or several played one straight after another (a nap, then waking with a start). [random] picks the
 * gestures and how long it stands between them. [opening], one of [gestures], is the first one it does, so a thing
 * the player has brought (a prop's performance) is seen soon; after it, it takes its place in the rounds like the rest.
 */
internal class AvatarSchedule(
    private val durations: FloatArray,
    private val hello: Int,
    private val idle: Int,
    private val gestures: List<IntArray>,
    private val random: Random = Random.Default,
    private var opening: IntArray? = null,
) {
    /** The clip playing now; -1 when the file has none. */
    var clip: Int = if (hello >= 0) hello else idle
        private set

    private var started = Double.NaN
    /** What is still to play of the gesture under way, after the clip playing now. */
    private val pending = ArrayDeque<Int>()
    /** Gestures not yet done in this round of them, so every one comes up before any comes up again. */
    private val bag = ArrayList<IntArray>()
    private var last: IntArray? = null
    private var settled = false
    /** How many rounds of the standing loop to finish before the next gesture (set when it starts standing). */
    private var loops = if (clip == idle) rollLoops() else 0

    private fun length(i: Int) = durations.getOrElse(i) { 0f }

    /** Seconds into the clip playing now at [now]: the standing loop goes round, the others hold their last frame. */
    fun time(now: Double): Float {
        if (started.isNaN()) return 0f
        val t = (now - started).toFloat().coerceAtLeast(0f)
        val d = length(clip)
        return if (clip == idle) (if (d > 0f) t % d else 0f) else t.coerceAtMost(d)
    }

    /**
     * Moves on to the next clip when the one playing has run its course at [now]: the greeting or a gesture ends,
     * or the standing loop has gone round enough times for a gesture. True when [clip] changed, so the figure
     * should blend from the pose it was in. At most one change a call, however long it has been.
     */
    fun advance(now: Double): Boolean {
        if (clip < 0) return false
        if (started.isNaN()) {
            started = now
            return false
        }
        val elapsed = now - started
        val d = length(clip)
        val next = when {
            clip == idle -> if (gestures.isNotEmpty() && d > 0f && elapsed >= d * loops) startGesture() else -1
            elapsed >= d -> pending.removeFirstOrNull() ?: settle()
            else -> -1
        }
        if (next < 0) return false
        clip = next
        started = now
        return true
    }

    /**
     * Starts over at the standing loop at [now], with the short first stretch of it as after the greeting, as when
     * something else had the figure for a while (it was asleep) and the schedule's own clock ran on without it.
     */
    fun resume(now: Double) {
        if (idle < 0) return
        pending.clear()
        clip = idle
        started = now
        settled = false
        loops = rollLoops()
    }

    /** Back to standing, for a few rounds of it. */
    private fun settle(): Int {
        loops = rollLoops()
        return idle
    }

    /** The first stretch of standing is short, so there is something to see soon after the greeting; later ones are longer. */
    private fun rollLoops(): Int {
        if (!settled) {
            settled = true
            return 1 + random.nextInt(2)
        }
        return 2 + random.nextInt(3)
    }

    private fun startGesture(): Int {
        val first = opening
        opening = null
        if (first != null && bag.isEmpty() && last == null) {
            // The opening gesture counts as done in the first round, which holds all the others.
            bag.addAll(gestures.filter { it !== first })
            bag.shuffle(random)
            return begin(first)
        }
        if (bag.isEmpty()) {
            bag.addAll(gestures)
            bag.shuffle(random)
            // The one that has just been done does not open the next round.
            if (bag.size > 1 && bag.last() === last) java.util.Collections.swap(bag, bag.lastIndex, random.nextInt(bag.lastIndex))
        }
        return begin(bag.removeAt(bag.lastIndex))
    }

    private fun begin(gesture: IntArray): Int {
        last = gesture
        pending.clear()
        for (i in 1 until gesture.size) pending.addLast(gesture[i])
        return gesture[0]
    }
}

/** Which of a file's animations are gestures to do while standing around, found by name (the console's own). */
internal object AvatarGestures {
    private val SINGLES = listOf("look around", "stretch", "yawn", "bling check", "whats that down there", "ahhh")

    /** A name without its punctuation, in lower case: "*Yawn*" is "yawn". */
    fun keyOf(name: String): String = name.lowercase().filter { it.isLetterOrDigit() || it == ' ' }.trim()

    /**
     * The clip in which the avatar acts with its prop: 360sona names it "Prop: " and the prop's own name. Besides
     * the avatar's joints it moves the prop's, which are folded away to nothing in every other clip, so the prop
     * shows only while this one plays. -1 when the file has none.
     */
    fun propClip(names: List<String>, durations: FloatArray): Int =
        names.indices.firstOrNull { names[it].trim().startsWith("prop:", ignoreCase = true) && durations.getOrElse(it) { 0f } > 0f } ?: -1

    /** The clip of dozing off (the console's "Zzzzzzzzzz"), which loops seamlessly while the figure sleeps; -1 when the file has none. */
    fun sleepClip(names: List<String>, durations: FloatArray): Int =
        names.indices.firstOrNull { keyOf(names[it]).startsWith("zzz") && durations.getOrElse(it) { 0f } > 0f } ?: -1

    /** The console's "Zing!", which a selected figure does on the sign-in page and ends floating; -1 when the file has none. */
    fun zingClip(names: List<String>, durations: FloatArray): Int = named(names, durations, "zing")

    /** The console's "Check me out!", which a figure does when it is chosen on the sign-in page; -1 when the file has none. */
    fun cheerClip(names: List<String>, durations: FloatArray): Int = named(names, durations, "check me out")

    /** The console's "Boing!", the drop out of the float to the ground, which a figure that is let go of does on the sign-in page; -1 when the file has none. */
    fun boingClip(names: List<String>, durations: FloatArray): Int = named(names, durations, "boing")

    /** The console's "Enter stage left": the figure runs in from beyond the left edge and stops where it stands; -1 when the file has none. */
    fun enterClip(names: List<String>, durations: FloatArray): Int = named(names, durations, "enter stage left")

    /** The console's "Exit stage right": the figure turns and runs off beyond the right edge; -1 when the file has none. */
    fun exitClip(names: List<String>, durations: FloatArray): Int = named(names, durations, "exit stage right")

    private fun named(names: List<String>, durations: FloatArray, key: String): Int =
        names.indices.firstOrNull { keyOf(names[it]) == key && durations.getOrElse(it) { 0f } > 0f } ?: -1

    /**
     * The gestures among the clips called [names] (with their [durations]), each a list of the clips it plays one
     * straight after another (all of these are a single clip). [skip] are clips used for something else (the
     * greeting, the standing loop). The nap is not one: it is only for the sign-in page, where the figures that
     * are not selected are asleep ([AvatarMoods]). Empty when the file has none of them, and the avatar then just
     * stands.
     */
    fun of(names: List<String>, durations: FloatArray, skip: Set<Int>): List<IntArray> {
        fun usable(i: Int) = i !in skip && durations.getOrElse(i) { 0f } > 0f
        fun find(match: (String) -> Boolean) = names.indices.firstOrNull { usable(it) && match(names[it]) }
        val out = ArrayList<IntArray>()
        for (key in SINGLES) find { keyOf(it) == key }?.let { out += intArrayOf(it) }
        // A sigh with no words: its name is only dots, which is not the same as the standing loop's "Just... standing around".
        find { it.trim() == "..." }?.let { out += intArrayOf(it) }
        // The prop's performance, when the avatar has a prop.
        propClip(names, durations).takeIf { usable(it) }?.let { out += intArrayOf(it) }
        return out
    }
}

/** Where a figure belongs in the dashboard's cast. */
internal enum class AvatarRole {
    /** It stays where it is put and lives its own life (the sign-in page, the profile list). */
    LIFE,
    /** The home page's visitor: it comes on at the right with the greeting, and leaves stage right if the player stays ([AvatarHomeAct]). */
    HOME,
    /** The social page's resident: it runs in from the left when the player first comes to the page, then lives its own life. */
    SOCIAL,
}

/** What a figure that comes and goes tells its page. */
internal enum class AvatarEvent {
    /** It has been drawn on stage for the first time: it can fade in now (not before, or the fade is spent on nothing). */
    SHOWN,
    /** It has begun to run in from the left (each time it does: a new avatar on the page runs in again). */
    ENTERING,
    /** It stands in its place (the greeting has begun, or it has run in and stopped): its shadow can show. */
    ARRIVED,
    /** It has begun to run off: its shadow should go. */
    LEAVING,
    /** It is out of the picture for good. */
    GONE,
}

/**
 * What the home page's visitor does, from the moment it comes on: the greeting, played faster than the file has it
 * ([speed] times), and the moment it is over the console's "Exit stage right". Pure arithmetic over clip lengths, like
 * [AvatarSchedule]; [AvatarPlayer] poses the figure from it and decides, by where the figure is in the picture,
 * when it has gone. A file with no exit clip never leaves; one with no greeting stands for a moment first.
 */
internal class AvatarHomeAct(
    private val durations: FloatArray,
    private val hello: Int,
    private val idle: Int,
    private val exit: Int,
    private val speed: Float = HELLO_SPEED,
) {
    private fun length(i: Int) = durations.getOrElse(i) { 0f }

    /** How long the greeting takes, at its speed: 0 when the file has none. */
    private val greeting: Double = if (hello >= 0 && length(hello) > 0f) length(hello) / speed.toDouble() else 0.0

    /** Seconds after it came on at which it starts to leave: when the greeting is over; never when it has no exit. */
    val leavesAt: Double = when {
        exit < 0 || length(exit) <= 0f -> Double.POSITIVE_INFINITY
        greeting > 0.0 -> greeting
        else -> NO_GREETING_STAY
    }

    /** Whether it is time to leave, [t] seconds after it came on. */
    fun leaving(t: Double): Boolean = t >= leavesAt

    /** The clip it is in [t] seconds after it came on, before it leaves: the greeting, then (with none, or no exit) standing. */
    fun clip(t: Double): Int = if (greeting > 0.0 && t < greeting) hello else idle

    /** Seconds into [clip] at [t]. */
    fun time(t: Double): Float {
        if (greeting > 0.0 && t < greeting) return (t * speed).toFloat().coerceIn(0f, length(hello))
        val d = length(idle)
        val into = (t - greeting).toFloat().coerceAtLeast(0f)
        return if (d > 0f) into % d else 0f
    }

    companion object {
        /** How much faster than the file the greeting is played: the wave is quick, as the visitor has somewhere to be. */
        const val HELLO_SPEED = 1.6f

        /** How long a visitor with no greeting stands before it leaves. */
        const val NO_GREETING_STAY = 1.5
    }
}

/** What the page a figure stands on asks it to be doing. */
internal enum class AvatarMood {
    /** Its own life: the greeting, then standing around with a gesture now and then ([AvatarSchedule]). */
    NORMAL,
    /** Dozing, the figure that is not selected on the sign-in page. */
    ASLEEP,
    /** Selected, hovering: the console's "Zing!", then the floating pose it ends in, held for as long as it is selected. */
    SELECTED,
    /** Chosen: the console's "Check me out!", quickened and played as far as its pose with the arms out, which is held. */
    CHEERING,
    /**
     * Let go of, on the way to sleep: the console's "Boing!", the drop out of the float to the ground. A page does not
     * ask for it; a selected figure that is asked to be [ASLEEP] does it first, and then falls asleep.
     */
    BOUNCING,
}

/**
 * Poses a figure by the [AvatarMood] its page asks for, over clip lengths: sleeping goes round in the sleep clip,
 * selecting plays the zing and holds its last frame (the floating pose the zing ends in, which is what keeps the
 * figure floating however long it stays selected), cheering plays the check-me-out once, faster than the console
 * does and only as far as its pose with the arms out ([CHEER_SPEED], [CHEER_PART]), and holds that. A selected
 * figure that is asked to sleep first does the boing, which drops it out of the float, quickened and cut as it
 * lands ([BOING_SPEED], [BOING_PART]), and falls asleep straight after.
 * A figure whose file has no clip for the mood asked for stays [AvatarMood.NORMAL], living its own life. [sleep],
 * [zing] and [cheer] are clip numbers, -1 for none. Pure arithmetic, as [AvatarSchedule] is, so it is tested
 * without a model or a screen.
 */
internal class AvatarMoods(
    private val durations: FloatArray,
    private val sleep: Int,
    private val zing: Int,
    private val cheer: Int,
    private val boing: Int = -1,
) {
    /** The mood the figure is in (what was asked for, or NORMAL where the file has no clip for it). */
    var mood = AvatarMood.NORMAL
        private set
    private var since = 0.0

    private fun clipOf(m: AvatarMood) = when (m) {
        AvatarMood.ASLEEP -> sleep
        AvatarMood.SELECTED -> zing
        AvatarMood.CHEERING -> cheer
        AvatarMood.BOUNCING -> boing
        AvatarMood.NORMAL -> -1
    }

    private fun length(i: Int) = durations.getOrElse(i) { 0f }

    /** The clip that poses the figure in its mood; -1 for NORMAL, where its schedule does. */
    val clip: Int get() = clipOf(mood)

    /**
     * Takes up the mood [asked] at [now]. True when the figure's mood changed, so it should blend from the pose it
     * was in, over [blendSeconds].
     */
    fun update(now: Double, asked: AvatarMood): Boolean {
        // The boing runs its course, and then the figure falls asleep.
        if (mood == AvatarMood.BOUNCING && asked == AvatarMood.ASLEEP) {
            if (now - since < boingSeconds(length(boing))) return false
            mood = AvatarMood.ASLEEP
            since = now
            return true
        }
        val c = clipOf(asked)
        var next = if (asked == AvatarMood.NORMAL || c < 0 || length(c) <= 0f) AvatarMood.NORMAL else asked
        // One that was selected does not drop off to sleep floating: it lands first.
        if (next == AvatarMood.ASLEEP && mood == AvatarMood.SELECTED && boing >= 0 && length(boing) > 0f) next = AvatarMood.BOUNCING
        if (next == mood) return false
        mood = next
        since = now
        return true
    }

    /** Seconds into [clip] at [now]: sleeping goes round, the zing plays out and holds its last frame, the cheer and the boing are quickened and held where they are cut. */
    fun time(now: Double): Float {
        val d = length(clip)
        if (mood == AvatarMood.NORMAL || d <= 0f) return 0f
        val t = (now - since).toFloat().coerceAtLeast(0f)
        return when (mood) {
            AvatarMood.ASLEEP -> t % d
            AvatarMood.CHEERING -> (t * CHEER_SPEED).coerceAtMost(d * CHEER_PART)
            AvatarMood.BOUNCING -> (t * BOING_SPEED).coerceAtMost(d * BOING_PART)
            else -> t.coerceAtMost(d)
        }
    }

    companion object {
        /**
         * The check-me-out is 6.7 s on the console: a jump and a turn, the arms thrown out, and then the figure
         * relaxing. Choosing a profile should not be that long a wait, so it is played faster and only as far as
         * the arms-out pose (a bit under 3 s), which is held while the page goes on.
         */
        const val CHEER_SPEED = 1.5f
        const val CHEER_PART = 0.66f

        /** How long, in seconds, a check-me-out [length] seconds long takes on the sign-in page. */
        fun cheerSeconds(length: Float): Float = length * CHEER_PART / CHEER_SPEED

        /**
         * The boing is 1.33 s on the console: the drop out of the float, the landing by about 0.8 s, and then the
         * figure standing. One let go of should be asleep at once, not stand about awake, so it is played faster and
         * cut where it has all but landed; the slump into sleep blends from there.
         */
        const val BOING_SPEED = 1.5f
        const val BOING_PART = 0.7f

        /** How long, in seconds, a boing [length] seconds long takes before the figure falls asleep. */
        fun boingSeconds(length: Float): Double = (length * BOING_PART / BOING_SPEED).toDouble()
    }

    /** How long the figure takes to blend from the pose it was in into the mood it is in: nodding off is slow, the rest are quick. */
    val blendSeconds: Double get() = when (mood) {
        AvatarMood.ASLEEP -> 0.5
        AvatarMood.SELECTED -> 0.3
        AvatarMood.CHEERING -> 0.25
        AvatarMood.BOUNCING -> 0.25
        AvatarMood.NORMAL -> 0.3
    }
}
