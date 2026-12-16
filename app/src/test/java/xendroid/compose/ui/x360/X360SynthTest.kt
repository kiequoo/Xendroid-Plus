package xendroid.compose.ui.x360

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class X360SynthTest {
    @Test fun everySoundIsShortAudibleAndNeverClips() {
        for (sound in X360Sound.entries) {
            val samples = X360Synth.render(sound)
            val seconds = samples.size.toDouble() / X360Synth.RATE
            val peak = samples.maxOf { kotlin.math.abs(it) }
            assertTrue("$sound lasts $seconds s", seconds > 0.02 && seconds <= 5.0)
            assertTrue("$sound peaks at $peak", peak in 0.05f..0.95f)
            assertTrue("$sound has no NaN", samples.none { it.isNaN() })
        }
    }

    @Test fun theUiSoundsAreBriefAndTheStartupIsLong() {
        assertTrue(X360Synth.render(X360Sound.MOVE).size < X360Synth.RATE * 3 / 10)
        assertTrue(X360Synth.render(X360Sound.STARTUP).size > X360Synth.RATE * 2)
    }

    @Test fun channelsSoundDifferentEachWayAndEverySoundEndsInSilence() {
        val next = X360Synth.render(X360Sound.CHANNEL_NEXT)
        val prev = X360Synth.render(X360Sound.CHANNEL_PREV)
        assertTrue(next.indices.any { kotlin.math.abs(next[it] - prev[it]) > 0.01f })
        for (sound in X360Sound.entries) assertEquals(0f, X360Synth.render(sound).last(), 1e-4f)
    }

    @Test fun wavHasAPlayableHeader() {
        val samples = floatArrayOf(0f, 0.5f, -0.5f, 2f)
        val wav = X360Synth.wav(samples)
        assertEquals(44 + samples.size * 2, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
        fun int(at: Int) = (wav[at].toInt() and 255) or (wav[at + 1].toInt() and 255 shl 8) or
            (wav[at + 2].toInt() and 255 shl 16) or (wav[at + 3].toInt() and 255 shl 24)
        assertEquals(X360Synth.RATE, int(24))
        assertEquals(samples.size * 2, int(40))
        // Out-of-range samples are clipped to full scale, not wrapped.
        assertEquals(32767, (wav[50].toInt() and 255) or (wav[51].toInt() shl 8))
    }
}
