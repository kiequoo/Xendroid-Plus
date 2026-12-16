package xendroid.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import xendroid.compose.core.GpuLoad
import xendroid.compose.core.GpuLoadReader
import java.io.File

class GpuLoadParserTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun percentParsesDirectAndMediatekGedFormats() {
        assertEquals(37, GpuLoad.percent("37 %\n"))
        assertEquals(37, GpuLoad.percent("37"))
        assertEquals(38, GpuLoad.percent("37.5"))
        assertEquals(35, GpuLoad.percent("35 0 65\n")) // MediaTek GED: loading, blocked, idle
        assertEquals(100, GpuLoad.percent("140"))
        assertEquals(0, GpuLoad.percent("0 %"))
        assertNull(GpuLoad.percent(""))
        assertNull(GpuLoad.percent("n/a"))
        assertNull(GpuLoad.percent("-5"))
        assertNull(GpuLoad.percent(null))

        // Compatibility delegate in FpsOverlay.kt
        assertEquals(35, parseDirectGpuPercent("35 0 65\n"))
    }

    @Test
    fun kgslBusyComputesWindowShareWithoutDeltaSubtraction() {
        assertEquals(42, GpuLoad.kgslBusy(" 423516 1000288\n"))
        // Identical successive reads still report 42% (not 0/0 delta).
        assertEquals(42, GpuLoad.kgslBusy(" 423516 1000288\n"))
        assertEquals(0, GpuLoad.kgslBusy("      0       0\n"))
        assertEquals(100, GpuLoad.kgslBusy("1000300 1000288"))
        assertNull(GpuLoad.kgslBusy("423516"))
        assertNull(GpuLoad.kgslBusy("busy total"))
        assertNull(GpuLoad.kgslBusy("-5 100"))
        assertNull(GpuLoad.kgslBusy(null))
    }

    @Test
    fun gpuLoadReaderSupportsMediatekGedSysfsPath() {
        assertTrueContainsGedPath()
        val ged = File(temp.root, "gpu_utilization").apply { writeText("48 12 40\n") }
        val reader = GpuLoadReader(
            percentFiles = listOf(File(temp.root, "missing"), ged),
            devfreqDir = File(temp.root, "devfreq-missing"),
            kgslBusyFile = File(temp.root, "gpubusy-missing"),
        )
        assertEquals(48, reader.read())
        ged.writeText("73 5 22\n")
        assertEquals(73, reader.read())
    }

    @Test
    fun gpuLoadReaderFallsBackToKgslBusyWindowShareAndSkipsJunkPercentFile() {
        val junk = File(temp.root, "gpu_busy_percentage").apply { writeText("n/a\n") }
        val kgslBusy = File(temp.root, "gpubusy").apply { writeText("250000 1000000\n") }
        val reader = GpuLoadReader(
            percentFiles = listOf(junk),
            devfreqDir = File(temp.root, "devfreq"),
            kgslBusyFile = kgslBusy,
        )
        assertEquals(25, reader.read())
        // Same value again: window share stays 25%, not zeroed by delta.
        assertEquals(25, reader.read())
        kgslBusy.writeText("0 0\n")
        assertEquals(0, reader.read())
    }

    @Test
    fun gpuLoadReaderDiscoversDevfreqGpuLoad() {
        val devfreq = File(temp.root, "devfreq").apply { mkdirs() }
        File(devfreq, "1c00000.mali").apply { mkdirs() }.also {
            File(it, "utilization").writeText("64\n")
        }
        val reader = GpuLoadReader(
            percentFiles = emptyList(),
            devfreqDir = devfreq,
            kgslBusyFile = File(temp.root, "gpubusy-missing"),
        )
        assertEquals(64, reader.read())
    }

    private fun assertTrueContainsGedPath() {
        assertEquals(
            true,
            GpuLoadReader.PERCENT_FILES.contains("/sys/kernel/ged/hal/gpu_utilization"),
        )
    }
}
