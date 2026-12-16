package xendroid.compose.core

import java.io.File
import java.util.Locale

/** GPU load as the drivers publish it in sysfs. Android has no API for it, and many phones let no app read these files. */
object GpuLoad {
    /**
     * A percent file's text: "37", "37 %", "37.5", or MediaTek's "37 0 63" (loading, blocked,
     * idle), whose first number is the load. Null when it is not a number.
     */
    fun percent(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        val value = FIRST_NUMBER.find(raw.trim())?.groupValues?.get(1)?.toFloatOrNull() ?: return null
        if (!value.isFinite() || value < 0f) return null
        return Math.round(value.coerceIn(0f, 100f))
    }

    /**
     * KGSL's "gpubusy": the microseconds the GPU was busy and the length of the driver's last
     * window (about a second), "busy total". Not running counters: each read is already one
     * window's share, so nothing is subtracted between reads. "0 0" is an idle (powered down) GPU.
     */
    fun kgslBusy(raw: String?): Int? {
        val values = raw?.trim()?.split(SPACES).orEmpty()
        if (values.size < 2) return null
        val busy = values[0].toLongOrNull() ?: return null
        val total = values[1].toLongOrNull() ?: return null
        if (busy < 0L || total < 0L) return null
        if (total == 0L) return 0
        return Math.round(busy.coerceAtMost(total) * 100f / total)
    }

    private val FIRST_NUMBER = Regex("(-?\\d+(?:\\.\\d+)?)")
    private val SPACES = Regex("\\s+")
}

/** Reads the GPU's load: the file is looked for once (never again when there is none), then only read. */
class GpuLoadReader(
    private val percentFiles: List<File> = PERCENT_FILES.map(::File),
    private val devfreqDir: File = File("/sys/class/devfreq"),
    private val kgslBusyFile: File = File("/sys/class/kgsl/kgsl-3d0/gpubusy"),
) {
    private class Source(val file: File, val parse: (String?) -> Int?)

    private val source: Source? by lazy { runCatching { find() }.getOrNull() }

    /** Percent of the last window; null where the phone publishes none an app may read. */
    fun read(): Int? = source?.let { s -> s.parse(runCatching { s.file.readText() }.getOrNull()) }

    private fun find(): Source? {
        fun readable(file: File) = file.isFile && file.canRead()
        // A file that is there but does not hold a number is no source.
        fun percentFile(file: File) =
            Source(file, GpuLoad::percent).takeIf { readable(file) && GpuLoad.percent(runCatching { file.readText() }.getOrNull()) != null }

        percentFiles.forEach { file -> percentFile(file)?.let { return it } }
        devfreqDir.listFiles()?.forEach { node ->
            val name = node.name.lowercase(Locale.ROOT)
            if (DEVFREQ_GPU.any { it in name }) DEVFREQ_LOAD.forEach { leaf -> percentFile(File(node, leaf))?.let { return it } }
        }
        if (readable(kgslBusyFile) && GpuLoad.kgslBusy(runCatching { kgslBusyFile.readText() }.getOrNull()) != null) {
            return Source(kgslBusyFile, GpuLoad::kgslBusy)
        }
        return null
    }

    internal companion object {
        /** Qualcomm (KGSL), Samsung, Mali (ARM's driver, then MediaTek's GED). */
        val PERCENT_FILES = listOf(
            "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
            "/sys/class/kgsl/kgsl-3d0/devfreq/gpu_load",
            "/sys/kernel/gpu/gpu_busy",
            "/sys/class/misc/mali0/device/utilization",
            "/sys/devices/platform/soc/mali0/utilization",
            "/sys/module/ged/parameters/gpu_loading",
            "/sys/kernel/ged/hal/gpu_utilization",
        )
        val DEVFREQ_GPU = listOf("gpu", "kgsl", "3d", "mali", "sgpu", "xclipse")
        val DEVFREQ_LOAD = listOf("load", "utilization", "cur_load")
    }
}
