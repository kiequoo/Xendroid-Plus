package xendroid.compose.ui.x360

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class X360AvatarScheduleTest {
    /** The names of the clips in an avatar exported from 360sona, in the order of the file. */
    private val names = listOf(
        "Hello there!", "Applause", "Hooray!", "Just... standing around", "What's that down there?", "Ahhh...",
        "Grrrrrrrr!", "Hahaha!", "*Tear*", "*Yawn*", "Whuh?", "Shocked", "Zzzzzzzzzz", "Bling check", "Stretch",
        "Look around", "...", "Yes!", "Enter stage left", "Exit stage right", "Awww yeah!", "BAM!", "Check me out!", "Boing!", "Zing!",
    )
    private val lengths = FloatArray(names.size) { 3f + (it % 5) }
    private val hello = 0
    private val idle = 3

    private fun gestures() = AvatarGestures.of(names, lengths, setOf(hello, idle))

    /** The gestures, and one of two clips played one straight after the other (the schedule keeps that ability). */
    private fun gesturesWithAPair() = gestures() + intArrayOf(names.indexOf("Zzzzzzzzzz"), names.indexOf("Whuh?"))

    /** Runs a schedule at 60 steps a second for [seconds] and returns each clip it switched to, with the time it did. */
    private fun run(schedule: AvatarSchedule, seconds: Int): List<Pair<Int, Double>> {
        val out = ArrayList<Pair<Int, Double>>()
        out += schedule.clip to 0.0
        var now = 0.0
        while (now < seconds) {
            if (schedule.advance(now)) out += schedule.clip to now
            now += 1.0 / 60.0
        }
        return out
    }

    private fun schedule(seed: Int, gestures: List<IntArray> = gestures()) =
        AvatarSchedule(lengths, hello, idle, gestures, Random(seed))

    @Test
    fun gesturesAreTheIdleOnesByNameAndNotTheGreetingTheStandingLoopOrTheCheering() {
        val picked = gestures().map { g -> g.map { names[it] } }
        assertEquals(
            listOf("Look around", "Stretch", "*Yawn*", "Bling check", "What's that down there?", "Ahhh...", "..."),
            picked.map { it.first() },
        )
        assertTrue(picked.all { it.size == 1 })
        val all = picked.flatten()
        // The nap, and the clips of the sign-in page, are not for standing around.
        for (not in listOf("Hello there!", "Just... standing around", "Applause", "Hooray!", "Yes!", "Enter stage left", "Zing!",
            "Zzzzzzzzzz", "Whuh?", "Boing!", "Check me out!")) {
            assertFalse(not, not in all)
        }
    }

    @Test
    fun theStandingLoopsNameIsNotMistakenForTheSighOfDots() {
        val list = AvatarGestures.of(listOf("Just... standing around", "Look around"), floatArrayOf(4f, 4f), emptySet())
        assertEquals(listOf(1), list.map { it[0] })
    }

    @Test
    fun theNapIsNotAGestureWhereTheFigureStandsAround() {
        // Not on its own, nor with its waking: it is only for the sign-in page.
        assertTrue(AvatarGestures.of(listOf("Zzzzzzzzzz"), floatArrayOf(3f), emptySet()).isEmpty())
        val both = AvatarGestures.of(listOf("Zzzzzzzzzz", "Whuh?", "Stretch"), floatArrayOf(3f, 3f, 3f), emptySet())
        assertEquals(listOf(listOf(2)), both.map { it.toList() })
    }

    @Test
    fun aClipWithNoLengthIsNotAGesture() {
        assertTrue(AvatarGestures.of(listOf("Stretch"), floatArrayOf(0f), emptySet()).isEmpty())
    }

    @Test
    fun aFileWithNoneOfThemGivesNoGestures() {
        assertTrue(AvatarGestures.of(listOf("Walk", "Run", "Idle"), floatArrayOf(1f, 1f, 1f), emptySet()).isEmpty())
    }

    @Test
    fun itGreetsFirstThenStands() {
        val s = schedule(1)
        assertEquals(hello, s.clip)
        assertFalse(s.advance(10.0))
        assertEquals(hello, s.clip)
        assertFalse(s.advance(10.0 + lengths[hello] - 0.01))
        assertTrue(s.advance(10.0 + lengths[hello]))
        assertEquals(idle, s.clip)
    }

    @Test
    fun theGreetingHoldsItsLastFrameAndTheStandingLoopGoesRound() {
        val s = schedule(1)
        s.advance(0.0)
        assertEquals(1.5f, s.time(1.5), 1e-4f)
        assertEquals(lengths[hello], s.time(lengths[hello] + 0.3), 1e-4f)
        s.advance(lengths[hello].toDouble())
        val d = lengths[idle]
        assertEquals(0.5f, s.time(lengths[hello] + d + 0.5), 1e-3f)
    }

    @Test
    fun itStandsAFewRoundsThenDoesAGestureAndComesBack() {
        for (seed in 1..20) {
            val seen = run(schedule(seed), 900)
            assertEquals(hello, seen[0].first)
            assertEquals(idle, seen[1].first)
            // From the greeting on it is standing, a gesture, standing, a gesture...
            var standingSince = seen[1].second
            for (i in 2 until seen.size - 1) {
                val (clip, at) = seen[i]
                if (clip == idle) {
                    standingSince = at
                } else if (seen[i - 1].first == idle) {
                    val rounds = (at - standingSince) / lengths[idle]
                    val first = i == 2
                    assertTrue("seed $seed: $rounds rounds before the gesture at $at", rounds >= (if (first) 1 else 2) - 0.05)
                    assertTrue("seed $seed: $rounds rounds before the gesture at $at", rounds <= (if (first) 2 else 4) + 0.05)
                    // It starts at the end of a round, not partway through one.
                    assertEquals(Math.rint(rounds), rounds, 0.05)
                }
            }
        }
    }

    @Test
    fun theFirstGestureComesSoonAfterTheGreeting() {
        for (seed in 1..40) {
            val seen = run(schedule(seed), 60)
            val firstGesture = seen.first { it.first != hello && it.first != idle }
            assertTrue("seed $seed: first gesture at ${firstGesture.second}", firstGesture.second <= lengths[hello] + 2 * lengths[idle] + 0.1)
        }
    }

    @Test
    fun noGestureComesUpTwiceRunningAndEveryOneComesUpBeforeAnyAgain() {
        val all = gestures()
        for (seed in 1..30) {
            val started = run(schedule(seed), 4000).map { it.first }
                .filter { c -> all.any { it[0] == c } }
            assertTrue(started.size >= all.size * 3)
            for (i in 1 until started.size) assertTrue("seed $seed repeated ${started[i]}", started[i] != started[i - 1])
            for (round in started.chunked(all.size).filter { it.size == all.size }) {
                assertEquals("seed $seed: $round", all.size, round.toSet().size)
            }
        }
    }

    @Test
    fun aGestureOfTwoClipsPlaysThemOneStraightAfterTheOther() {
        val sleep = names.indexOf("Zzzzzzzzzz")
        val wake = names.indexOf("Whuh?")
        var naps = 0
        for (seed in 1..10) {
            val seen = run(schedule(seed, gesturesWithAPair()), 3000).map { it.first }
            for (i in seen.indices) {
                if (seen[i] == sleep) {
                    naps++
                    assertEquals("seed $seed", wake, seen[i + 1])
                    assertEquals("seed $seed", idle, seen[i + 2])
                }
                if (seen[i] == wake) assertEquals("seed $seed: woke without sleeping", sleep, seen[i - 1])
            }
        }
        assertTrue(naps > 10)
    }

    @Test
    fun aGestureRunsItsFullLengthBeforeTheNextClip() {
        for (seed in 1..10) {
            val seen = run(schedule(seed), 600)
            for (i in 1 until seen.size - 1) {
                val (clip, at) = seen[i]
                if (clip == idle) continue
                assertTrue("seed $seed: clip $clip lasted ${seen[i + 1].second - at}", seen[i + 1].second - at >= lengths[clip] - 0.02)
            }
        }
    }

    @Test
    fun withNoGesturesItStandsForever() {
        val seen = run(schedule(3, emptyList()), 600)
        assertEquals(listOf(hello, idle), seen.map { it.first })
    }

    @Test
    fun withNoGreetingItStartsStanding() {
        val s = AvatarSchedule(lengths, -1, idle, gestures(), Random(5))
        assertEquals(idle, s.clip)
    }

    @Test
    fun withNoAnimationsThereIsNothingToPlay() {
        val s = AvatarSchedule(FloatArray(0), -1, -1, emptyList(), Random(5))
        assertEquals(-1, s.clip)
        assertFalse(s.advance(1.0))
        assertFalse(s.advance(100.0))
    }

    @Test
    fun aLongPauseChangesOnlyOneClipNotAWholeSequence() {
        val s = schedule(2)
        s.advance(0.0)
        assertTrue(s.advance(1000.0))
        assertEquals(idle, s.clip)
        assertFalse(s.advance(1000.0))
        assertTrue(s.advance(2000.0))
        assertTrue(s.clip != idle)
    }

    // --- an avatar with a prop

    /** The clips of an avatar holding a prop: 360sona puts the prop's performance first, as "Prop: " and its name. */
    private val propNames = listOf("Prop: Portal 2 Companion Cube") + names
    private val propLengths = FloatArray(propNames.size) { if (it == 0) 16.7f else 3f + ((it - 1) % 5) }
    private val propHello = 1
    private val propIdle = 4

    private fun propGestures() = AvatarGestures.of(propNames, propLengths, setOf(propHello, propIdle))

    @Test
    fun thePropsPerformanceIsFoundByItsNameAndIsAGesture() {
        assertEquals(0, AvatarGestures.propClip(propNames, propLengths))
        assertEquals(-1, AvatarGestures.propClip(names, lengths))
        assertEquals(-1, AvatarGestures.propClip(propNames, FloatArray(propNames.size)))
        val picked = propGestures()
        assertEquals(listOf(0), picked.last().toList())
        // The others are as without a prop.
        assertEquals(gestures().size + 1, picked.size)
        // It does not take the place of the standing loop or the greeting.
        assertFalse(AvatarGestures.of(propNames, propLengths, setOf(0)).any { 0 in it })
    }

    @Test
    fun theOpeningGestureIsTheFirstAndThenTakesItsPlaceInTheRounds() {
        val gestures = propGestures()
        val prop = gestures.last()
        for (seed in 1..30) {
            val s = AvatarSchedule(propLengths, propHello, propIdle, gestures, Random(seed), opening = prop)
            val seen = run(s, 1500).map { it.first }.filter { it != propHello && it != propIdle }
            assertEquals("seed $seed: opens with the prop", 0, seen.first())
            // Counting the opening, the first round has every gesture once.
            val firstRound = gestures.size
            val heads = seen.filter { c -> gestures.any { it[0] == c } }
            assertEquals("seed $seed", gestures.map { it[0] }.toSet(), heads.take(firstRound).toSet())
            // Never the same twice running.
            for (i in 1 until heads.size) assertTrue("seed $seed at $i", heads[i] != heads[i - 1])
            // It comes up again in a later round.
            assertTrue("seed $seed: the prop comes round again", heads.drop(1).contains(0))
        }
    }

    @Test
    fun withoutAnOpeningGestureItIsAsBefore() {
        val a = run(schedule(3), 300)
        val b = run(AvatarSchedule(lengths, hello, idle, gestures(), Random(3), opening = null), 300)
        assertEquals(a, b)
    }

    private val sleepClip = 12
    private val zingClip = 24
    private val cheerClip = 22
    private val boingClip = 23
    /** The waking that follows the nap among the gestures. */
    private val wakeClip = 10

    @Test
    fun theSleepZingAndCheerClipsAreFoundByNameAndOnlyWhenTheyHaveLength() {
        assertEquals(sleepClip, AvatarGestures.sleepClip(names, lengths))
        assertEquals(zingClip, AvatarGestures.zingClip(names, lengths))
        assertEquals(cheerClip, AvatarGestures.cheerClip(names, lengths))
        assertEquals(boingClip, AvatarGestures.boingClip(names, lengths))
        assertEquals(-1, AvatarGestures.boingClip(listOf("Boing!"), floatArrayOf(0f)))
        assertEquals(-1, AvatarGestures.sleepClip(listOf("Stretch", "Whuh?"), floatArrayOf(3f, 3f)))
        assertEquals(-1, AvatarGestures.sleepClip(listOf("Zzzzzzzzzz"), floatArrayOf(0f)))
        assertEquals(-1, AvatarGestures.zingClip(listOf("Boing!", "Zing"), floatArrayOf(1f, 0f)))
        // Not mistaken for the clips that are named alike.
        assertEquals(-1, AvatarGestures.cheerClip(listOf("Bling check", "Check me", "Check me out! Again"), floatArrayOf(3f, 3f, 3f)))
        assertEquals(-1, AvatarGestures.zingClip(listOf("Zinger"), floatArrayOf(3f)))
    }

    @Test
    fun resumingStartsTheStandingLoopOverWithItsShortFirstStretchAndNoGreeting() {
        for (seed in 1..20) {
            val s = schedule(seed)
            run(s, 40)
            s.resume(500.0)
            assertEquals(idle, s.clip)
            assertEquals(0f, s.time(500.0), 0f)
            assertFalse(s.advance(500.0))
            // It stands for its whole first loop at least, then a gesture, never the greeting again.
            assertFalse("seed $seed", s.advance(500.0 + lengths[idle] * 0.99))
            var now = 500.0
            var changed = -1
            while (now < 560 && changed < 0) {
                now += 1.0 / 60.0
                if (s.advance(now)) changed = s.clip
            }
            assertTrue("seed $seed: a gesture follows", changed >= 0 && changed != hello && changed != idle)
            assertTrue("seed $seed: after one or two loops", now - 500.0 <= lengths[idle] * 2 + 0.05)
        }
    }

    @Test
    fun resumingDropsWhatWasLeftOfAGestureUnderWay() {
        val s = schedule(5, gesturesWithAPair())
        val log = run(s, 200)
        // Stop in the middle of the pair, which has its waking still to come.
        val nap = log.first { it.first == sleepClip }
        s.resume(nap.second + 1.0)
        assertEquals(idle, s.clip)
        var now = nap.second + 1.0
        while (now < nap.second + 1.0 + lengths[idle] * 2) {
            now += 1.0 / 60.0
            s.advance(now)
            assertTrue("no waking without its nap", s.clip != wakeClip || now - (nap.second + 1.0) > lengths[idle] * 2)
        }
    }

    private fun moods(sleep: Int = sleepClip, zing: Int = zingClip, cheer: Int = cheerClip, boing: Int = boingClip) =
        AvatarMoods(lengths, sleep, zing, cheer, boing)

    @Test
    fun aFigureLivesItsOwnLifeUntilAPageAsksForAMood() {
        val m = moods()
        assertEquals(AvatarMood.NORMAL, m.mood)
        assertEquals(-1, m.clip)
        assertFalse(m.update(0.0, AvatarMood.NORMAL))
        assertFalse(m.update(5.0, AvatarMood.NORMAL))
    }

    @Test
    fun asleepGoesRoundInTheSleepClip() {
        val m = moods()
        assertTrue(m.update(2.0, AvatarMood.ASLEEP))
        assertEquals(AvatarMood.ASLEEP, m.mood)
        assertEquals(sleepClip, m.clip)
        assertEquals(0f, m.time(2.0), 0f)
        assertEquals(1f, m.time(3.0), 1e-5f)
        // The clip is 5 s long here.
        assertEquals(2f, m.time(2.0 + 5 + 2), 1e-4f)
        assertFalse(m.update(30.0, AvatarMood.ASLEEP))
    }

    @Test
    fun selectedPlaysTheZingOnceAndHoldsItsLastFrameForAsLongAsItIsSelected() {
        val m = moods()
        assertTrue(m.update(10.0, AvatarMood.SELECTED))
        assertEquals(zingClip, m.clip)
        assertEquals(0f, m.time(10.0), 0f)
        val length = lengths[zingClip].toDouble()
        assertEquals((length / 2).toFloat(), m.time(10.0 + length / 2), 1e-4f)
        // After it, the floating pose it ends in is held, however long that is, and nothing changes.
        for (later in listOf(length + 0.01, length * 2, 600.0)) {
            assertEquals(length.toFloat(), m.time(10.0 + later), 1e-3f)
            assertFalse(m.update(10.0 + later, AvatarMood.SELECTED))
        }
    }

    @Test
    fun cheeringPlaysTheCheckMeOutQuickenedAndHoldsItWhereItIsCut() {
        val m = moods()
        m.update(0.0, AvatarMood.SELECTED)
        assertTrue(m.update(7.0, AvatarMood.CHEERING))
        assertEquals(cheerClip, m.clip)
        assertEquals(0f, m.time(7.0), 0f)
        val length = lengths[cheerClip]
        // Faster than the clip's own pace.
        assertEquals(AvatarMoods.CHEER_SPEED * 0.5f, m.time(7.5), 1e-4f)
        // It reaches the cut at the time the sign-in page waits for, and stays there.
        val cut = length * AvatarMoods.CHEER_PART
        val takes = AvatarMoods.cheerSeconds(length).toDouble()
        assertEquals(cut, m.time(7.0 + takes), 1e-3f)
        assertEquals(cut, m.time(7.0 + takes * 4), 1e-6f)
        assertTrue(m.time(7.0 + takes - 0.1) < cut)
        // Shorter than the clip, by about half, and not a wait.
        assertTrue(takes < length * 0.6)
    }

    @Test
    fun theWaitForTheCheerIsTheCutPartOverTheSpeedOfTheClip() {
        // The console's own check-me-out is 6.67 s: a bit under 3 s here.
        assertEquals(2.93f, AvatarMoods.cheerSeconds(6.67f), 0.01f)
        assertEquals(0f, AvatarMoods.cheerSeconds(0f), 0f)
    }

    @Test
    fun movingTheSelectionSendsOneToSleepAndTheOtherSelectedEachStartingItsClipAfresh() {
        val a = moods()
        val b = moods()
        a.update(0.0, AvatarMood.SELECTED)
        b.update(0.0, AvatarMood.ASLEEP)
        assertTrue(a.update(20.0, AvatarMood.ASLEEP))
        assertTrue(b.update(20.0, AvatarMood.SELECTED))
        assertEquals(0f, a.time(20.0), 0f)
        assertEquals(0f, b.time(20.0), 0f)
        // The one let go of drops out of its float first, and falls asleep after.
        assertEquals(boingClip, a.clip)
        assertEquals(zingClip, b.clip)
        // And back again: the zing plays from its start every time.
        assertTrue(a.update(30.0, AvatarMood.SELECTED))
        assertEquals(0f, a.time(30.0), 0f)
    }

    @Test
    fun blendingIsSlowIntoSleepAndQuickIntoTheRest() {
        val m = moods()
        m.update(0.0, AvatarMood.ASLEEP)
        val sleep = m.blendSeconds
        m.update(1.0, AvatarMood.SELECTED)
        val zing = m.blendSeconds
        m.update(2.0, AvatarMood.CHEERING)
        val cheer = m.blendSeconds
        assertTrue(sleep > zing && sleep > cheer)
        assertTrue(zing > 0.0 && cheer > 0.0)
    }

    @Test
    fun aMoodTheFileHasNoClipForLeavesTheFigureLivingItsOwnLife() {
        val noZing = moods(zing = -1)
        assertFalse(noZing.update(0.0, AvatarMood.SELECTED))
        assertEquals(AvatarMood.NORMAL, noZing.mood)
        val noSleep = moods(sleep = -1)
        assertFalse(noSleep.update(0.0, AvatarMood.ASLEEP))
        val noCheer = moods(cheer = -1)
        assertFalse(noCheer.update(0.0, AvatarMood.CHEERING))
        assertEquals(AvatarMood.NORMAL, noCheer.mood)
        // A clip of no length is as good as none.
        val empty = AvatarMoods(floatArrayOf(0f, 3f, 3f), 0, 1, 2)
        assertFalse(empty.update(0.0, AvatarMood.ASLEEP))
        assertTrue(empty.update(0.0, AvatarMood.SELECTED))
    }

    @Test
    fun askingForItsOwnLifeAgainEndsTheMood() {
        val m = moods()
        m.update(0.0, AvatarMood.ASLEEP)
        assertTrue(m.update(9.0, AvatarMood.NORMAL))
        assertEquals(AvatarMood.NORMAL, m.mood)
        assertEquals(-1, m.clip)
        assertEquals(0f, m.time(9.5), 0f)
    }

    @Test
    fun aSelectedFigureLetGoOfBouncesFirstAndThenFallsAsleep() {
        val m = moods()
        m.update(0.0, AvatarMood.SELECTED)
        assertTrue(m.update(10.0, AvatarMood.ASLEEP))
        assertEquals(AvatarMood.BOUNCING, m.mood)
        assertEquals(boingClip, m.clip)
        assertEquals(0f, m.time(10.0), 0f)
        // Still asked to sleep, it does the boing first (faster than the console's, and only as far as it has landed).
        val wait = AvatarMoods.boingSeconds(lengths[boingClip])
        assertTrue(wait < lengths[boingClip] / 1.5)
        assertFalse(m.update(10.0 + wait / 2, AvatarMood.ASLEEP))
        assertEquals(AvatarMood.BOUNCING, m.mood)
        assertEquals((wait / 2 * AvatarMoods.BOING_SPEED).toFloat(), m.time(10.0 + wait / 2), 1e-4f)
        assertEquals(lengths[boingClip] * AvatarMoods.BOING_PART, m.time(10.0 + wait - 1e-6), 1e-3f)
        assertFalse(m.update(10.0 + wait - 0.01, AvatarMood.ASLEEP))
        assertTrue(m.update(10.0 + wait, AvatarMood.ASLEEP))
        val length = wait
        assertEquals(AvatarMood.ASLEEP, m.mood)
        assertEquals(sleepClip, m.clip)
        assertEquals(0f, m.time(10.0 + length), 0f)
        // And it stays asleep, going round.
        assertFalse(m.update(100.0, AvatarMood.ASLEEP))
        assertEquals(AvatarMood.ASLEEP, m.mood)
    }

    @Test
    fun aFigureThatWasNeverSelectedFallsAsleepWithoutABoing() {
        val m = moods()
        assertTrue(m.update(0.0, AvatarMood.ASLEEP))
        assertEquals(AvatarMood.ASLEEP, m.mood)
        assertEquals(sleepClip, m.clip)
    }

    @Test
    fun selectedAgainWhileItBouncesZingsAtOnce() {
        val m = moods()
        m.update(0.0, AvatarMood.SELECTED)
        m.update(10.0, AvatarMood.ASLEEP)
        assertTrue(m.update(10.3, AvatarMood.SELECTED))
        assertEquals(AvatarMood.SELECTED, m.mood)
        assertEquals(zingClip, m.clip)
        assertEquals(0f, m.time(10.3), 0f)
        // And let go of again, it bounces again from its start.
        assertTrue(m.update(20.0, AvatarMood.ASLEEP))
        assertEquals(AvatarMood.BOUNCING, m.mood)
        assertEquals(0f, m.time(20.0), 0f)
    }

    @Test
    fun aFileWithNoBoingFallsAsleepAtOnceWhenLetGoOf() {
        val m = moods(boing = -1)
        m.update(0.0, AvatarMood.SELECTED)
        assertTrue(m.update(10.0, AvatarMood.ASLEEP))
        assertEquals(AvatarMood.ASLEEP, m.mood)
        // A boing of no length is as good as none.
        val empty = AvatarMoods(floatArrayOf(0f, 3f, 3f, 3f), 0, 1, 2, 3)
        empty.update(0.0, AvatarMood.SELECTED)
        val flat = AvatarMoods(floatArrayOf(3f, 3f, 3f, 0f), 0, 1, 2, 3)
        flat.update(0.0, AvatarMood.SELECTED)
        assertTrue(flat.update(5.0, AvatarMood.ASLEEP))
        assertEquals(AvatarMood.ASLEEP, flat.mood)
    }

    @Test
    fun theBoingBlendsQuicklyAndTheSleepAfterItSlowly() {
        val m = moods()
        m.update(0.0, AvatarMood.SELECTED)
        m.update(10.0, AvatarMood.ASLEEP)
        val bounce = m.blendSeconds
        m.update(10.0 + AvatarMoods.boingSeconds(lengths[boingClip]), AvatarMood.ASLEEP)
        assertTrue(bounce > 0.0 && bounce < m.blendSeconds)
    }

    @Test
    fun askingForItsOwnLifeWhileItBouncesEndsTheBoing() {
        val m = moods()
        m.update(0.0, AvatarMood.SELECTED)
        m.update(1.0, AvatarMood.ASLEEP)
        assertTrue(m.update(1.2, AvatarMood.NORMAL))
        assertEquals(AvatarMood.NORMAL, m.mood)
        assertEquals(-1, m.clip)
    }

    private val enterClip = 18
    private val exitClip = 19

    @Test
    fun theStageClipsAreFoundByNameAndOnlyWhenTheyHaveLength() {
        assertEquals(enterClip, AvatarGestures.enterClip(names, lengths))
        assertEquals(exitClip, AvatarGestures.exitClip(names, lengths))
        assertEquals(-1, AvatarGestures.enterClip(listOf("Enter stage left"), floatArrayOf(0f)))
        assertEquals(-1, AvatarGestures.exitClip(listOf("Stretch"), floatArrayOf(3f)))
        // Neither is something to do while standing around.
        val all = AvatarGestures.of(names, lengths, setOf(hello, idle)).flatMap { it.toList() }
        assertFalse(enterClip in all)
        assertFalse(exitClip in all)
    }

    @Test
    fun theHomeVisitorWavesQuicklyAndLeavesAsSoonAsItHas() {
        val speed = AvatarHomeAct.HELLO_SPEED
        assertTrue(speed > 1f)
        val act = AvatarHomeAct(lengths, hello, idle, exitClip)
        // The greeting is 3 s in the file, so it takes 3 / speed here, and the clip runs speed times as fast.
        val over = lengths[hello] / speed.toDouble()
        assertEquals(over, act.leavesAt, 1e-9)
        assertEquals(hello, act.clip(0.0))
        assertEquals(0f, act.time(0.0), 0f)
        assertEquals(hello, act.clip(over - 0.01))
        assertEquals(((over - 0.01) * speed).toFloat(), act.time(over - 0.01), 1e-4f)
        assertFalse(act.leaving(over - 0.01))
        assertTrue(act.leaving(over))
    }

    @Test
    fun theGreetingNeverRunsPastTheEndOfItsClip() {
        val act = AvatarHomeAct(lengths, hello, idle, exitClip, speed = 1f)
        assertEquals(lengths[hello], act.time(lengths[hello] - 1e-6), 1e-3f)
        assertTrue(act.time(1000.0) <= lengths[idle])
    }

    @Test
    fun aSlowerGreetingTakesLongerAndThenTheVisitorLeaves() {
        val act = AvatarHomeAct(lengths, hello, idle, exitClip, speed = 0.5f)
        assertEquals(6.0, act.leavesAt, 1e-9)
        assertEquals(1.5f, act.time(3.0), 1e-4f)
    }

    @Test
    fun aFileWithNoExitKeepsTheVisitorForGood() {
        val act = AvatarHomeAct(lengths, hello, idle, -1)
        assertFalse(act.leaving(1e9))
        assertEquals(Double.POSITIVE_INFINITY, act.leavesAt, 0.0)
        // After the greeting it stands.
        assertEquals(idle, act.clip(60.0))
        // And a zero-length one is no exit either.
        val flat = FloatArray(names.size) { 3f }.also { it[exitClip] = 0f }
        assertFalse(AvatarHomeAct(flat, hello, idle, exitClip).leaving(1e9))
    }

    @Test
    fun aFileWithNoGreetingStandsForAMomentAndThenLeaves() {
        val act = AvatarHomeAct(lengths, -1, idle, exitClip)
        assertEquals(idle, act.clip(0.0))
        assertEquals(AvatarHomeAct.NO_GREETING_STAY, act.leavesAt, 0.0)
        assertEquals(1f, act.time(7.0), 1e-4f)
        // A greeting with no length is none.
        val flat = FloatArray(names.size) { 3f }.also { it[hello] = 0f }
        assertEquals(AvatarHomeAct.NO_GREETING_STAY, AvatarHomeAct(flat, hello, idle, exitClip).leavesAt, 0.0)
    }
}
