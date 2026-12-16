package xendroid.compose.ui.x360

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class X360WavTest {
    /** A 16-bit mono WAV of [samples], with a LIST chunk before the audio and another after it. */
    private fun wav(samples: ShortArray, rate: Int = 44024, channels: Int = 1): ByteArray {
        val extra = "abcd".toByteArray()
        val size = 4 + (8 + 16) + (8 + extra.size) + (8 + samples.size * 2) + (8 + extra.size)
        val b = ByteBuffer.allocate(8 + size).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(size).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(channels.toShort()).putInt(rate).putInt(rate * 2 * channels).putShort((2 * channels).toShort()).putShort(16)
        b.put("LIST".toByteArray()).putInt(extra.size).put(extra)
        b.put("data".toByteArray()).putInt(samples.size * 2)
        for (s in samples) b.putShort(s)
        b.put("C2PA".toByteArray()).putInt(extra.size).put(extra)
        return b.array()
    }

    private fun samplesOf(wav: ByteArray): List<Int> {
        val b = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        return (44 until wav.size step 2).map { b.getShort(it).toInt() }
    }

    @Test fun theLoudestSampleIsBroughtToThePeakAndTheRestScalesWithIt() {
        val out = X360Wav.levelled(wav(shortArrayOf(0, 1000, -2000, 500)), 0.5f, trim = false)
        val s = samplesOf(out)
        assertEquals(4, s.size)
        assertTrue(abs(s[2] + 16384) <= 1)
        assertTrue(abs(s[1] - 8192) <= 1)
        assertEquals(0, s[0])
    }

    @Test fun onlyTheAudioIsKeptAsAPlainWavAtTheSameRate() {
        val out = X360Wav.levelled(wav(shortArrayOf(100, -100, 100, -100)), 0.4f, trim = false)
        val b = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(44 + 8, out.size)
        assertEquals("RIFF", String(out, 0, 4))
        assertEquals(out.size - 8, b.getInt(4))
        assertEquals("data", String(out, 36, 4))
        assertEquals(8, b.getInt(40))
        assertEquals(44024, b.getInt(24))
    }

    @Test fun silenceStaysSilentAndWithoutAudioItIsReturnedAsItIs() {
        assertTrue(samplesOf(X360Wav.levelled(wav(shortArrayOf(0, 0, 0)), 0.5f)).all { it == 0 })
        val junk = ByteArray(20) { it.toByte() }
        assertTrue(X360Wav.levelled(junk, 0.5f) === junk)
    }

    @Test fun silenceBeforeAndAfterTheSoundIsTrimmedAndTheEndFadesOut() {
        val rate = 44024
        val click = ShortArray(400) { if (it % 2 == 0) 8000 else -8000 }
        val samples = ShortArray(rate / 2) + click + ShortArray(rate / 2)
        val out = samplesOf(X360Wav.levelled(wav(samples, rate), 0.5f))
        // The click, 3 ms before it and 20 ms after it: not the second of silence around it.
        val expected = 400 + rate * 3 / 1000 + rate * 20 / 1000
        assertTrue("kept ${out.size}", abs(out.size - expected) <= 2)
        assertEquals(0, out.first())
        assertTrue(out.drop(rate * 3 / 1000).first() != 0)
        assertEquals(0, out.last())
        assertTrue(abs(out[out.size - 2]) < 400)
    }

    @Test fun aSoundWithNoSilenceAroundItIsKeptWhole() {
        val loud = ShortArray(2000) { if (it % 2 == 0) 9000 else -9000 }
        val out = samplesOf(X360Wav.levelled(wav(loud), 0.5f))
        assertEquals(2000, out.size)
        // Only the last few milliseconds fade, so that cutting it off does not click.
        assertTrue(abs(out.last()) < abs(out.first()) / 10)
        assertTrue(abs(out[1000]) >= abs(out.first()) - 1)
    }

    @Test fun stereoIsTrimmedByFrameAndKeepsBothChannels() {
        val rate = 8000
        val frames = ShortArray(2 * 4000) + ShortArray(2 * 100) { if (it % 2 == 0) 6000 else -3000 } + ShortArray(2 * 4000)
        val out = X360Wav.levelled(wav(frames, rate, channels = 2), 0.5f)
        val b = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(2, b.getShort(22).toInt())
        val kept = (out.size - 44) / 4
        assertTrue("kept $kept", kept in 100..100 + rate * 30 / 1000)
        assertEquals(0, (out.size - 44) % 4)
    }

    @Test fun firstBeatOnlyStopsAtTheFirstGapAndLeavesTheRestOut() {
        val rate = 44024
        val beat = ShortArray(300) { if (it % 2 == 0) 8000 else -8000 }
        val samples = ShortArray(500) + beat + ShortArray(rate / 10) + beat + ShortArray(500)
        val one = samplesOf(X360Wav.levelled(wav(samples, rate), 0.5f, firstBeatOnly = true))
        val both = samplesOf(X360Wav.levelled(wav(samples, rate), 0.5f))
        // One beat with its margin, against both beats and the silence between them.
        assertTrue("kept ${one.size}", one.size <= 300 + rate * 3 / 1000 + rate * 20 / 1000 + 2)
        assertTrue("kept ${both.size}", both.size > 600 + rate / 10)
    }

    @Test fun aShortGapInsideABeatDoesNotEndIt() {
        val rate = 44024
        val tone = ShortArray(300) { if (it % 2 == 0) 8000 else -8000 }
        val gap = ShortArray(rate * 10 / 1000)
        val samples = ShortArray(500) + tone + gap + tone + ShortArray(500)
        val out = samplesOf(X360Wav.levelled(wav(samples, rate), 0.5f, firstBeatOnly = true))
        assertTrue("kept ${out.size}", out.size >= 600 + gap.size)
    }
}
