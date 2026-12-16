package xendroid.compose.core

import android.content.Context
import java.io.File
import java.nio.file.Files

enum class CacheBudgetPreset(val mib: Int, val bytes: Long) {
    GB_2(2048, 2L * 1024L * 1024L * 1024L),
    GB_4(4096, 4L * 1024L * 1024L * 1024L),
    GB_8(8192, 8L * 1024L * 1024L * 1024L),
    UNLIMITED(0, 0L);

    companion object {
        fun fromMib(mib: Int): CacheBudgetPreset = entries.firstOrNull { it.mib == mib } ?: GB_4
    }
}

/**
 * Process-safe store for the user's automatic LRU cache budget. Uses an atomic file under
 * [filesDir] instead of single-process DataStore so both the main UI and `:emu` processes
 * read and update the same setting safely.
 */
object CacheBudgetStore {
    private const val FILE_NAME = "cache_budget_mib.txt"

    fun read(context: Context): CacheBudgetPreset = read(context.filesDir)

    fun read(filesDir: File): CacheBudgetPreset {
        val file = File(filesDir, FILE_NAME)
        val raw = runCatching { if (file.isFile) file.readText().trim().toIntOrNull() else null }.getOrNull()
        return raw?.let(CacheBudgetPreset::fromMib) ?: CacheBudgetPreset.GB_4
    }

    fun write(context: Context, preset: CacheBudgetPreset) = write(context.filesDir, preset)

    fun write(filesDir: File, preset: CacheBudgetPreset) {
        filesDir.mkdirs()
        val target = File(filesDir, FILE_NAME)
        val tmp = File(filesDir, "$FILE_NAME.tmp")
        tmp.writeText(preset.mib.toString())
        if (!tmp.renameTo(target)) {
            target.writeText(preset.mib.toString())
            tmp.delete()
        }
    }
}

/**
 * One game's shader and pipeline caches, as the core lays them out under its cache root
 * (gpu/shader_storage.h, vulkan_pipeline_cache.cc): shaders/shareable/<ID>.xsh (the guest's
 * shader microcode), shaders/shareable/<ID>.fsi|fbo.vk.xpso (pipeline descriptions) and
 * shaders/local/<ID>.vk.bin, with other drivers' copies kept aside as <ID>.<tag>.vk.bin.
 * Clearing removes only those files: they are rebuilt on the next start. The guest's own
 * cache partitions (cache0/cache1) and saves (content/) are never touched.
 */
object ShaderCaches {
    private val titlePattern = Regex("[0-9A-F]{8}")
    private val cacheFileTitle = Regex("^([0-9A-F]{8})\\.")
    /** 4 GiB soft cap across all titles' caches to prevent unbounded storage growth. */
    const val DEFAULT_BUDGET_BYTES: Long = 4L * 1024L * 1024L * 1024L

    data class CacheUsage(
        val shadersBytes: Long,
        val utilityDriveBytes: Long,
        val modulesBytes: Long,
    ) {
        val totalBytes: Long get() = shadersBytes + utilityDriveBytes + modulesBytes
    }

    /** The core's cache root (xendroid_emu.cpp): <storage root>/cache, or Storage|cache_root,
     *  a relative one under the storage root. */
    fun cacheRoot(storageRoot: File, configured: String?): File {
        val value = configured?.trim()?.removeSurrounding("\"")?.trim().orEmpty()
        if (value.isEmpty()) return File(storageRoot, "cache")
        val path = File(value)
        return if (path.isAbsolute) path else File(storageRoot, value)
    }

    /** The title's cache files, regular files only (never a link out of the cache). */
    fun files(cacheRoot: File, titleId: String): List<File> {
        val id = titleId.uppercase()
        require(titlePattern.matches(id)) { "Invalid Title ID" }
        val shaders = File(cacheRoot, "shaders")
        return listOf("shareable", "local").flatMap { folder ->
            File(shaders, folder).listFiles().orEmpty().filter { file ->
                file.name.startsWith("$id.", ignoreCase = true) && !Files.isSymbolicLink(file.toPath()) && file.isFile
            }
        }.sortedBy { it.path }
    }

    data class Cleared(val files: Int, val bytes: Long, val failed: Int)

    fun clear(cacheRoot: File, titleId: String): Cleared {
        var removed = 0
        var bytes = 0L
        var failed = 0
        for (file in files(cacheRoot, titleId)) {
            val size = file.length()
            if (file.delete()) {
                removed++
                bytes += size
            } else {
                failed++
            }
        }
        return Cleared(removed, bytes, failed)
    }

    /**
     * Refreshes `lastModified` on all regular (non-symlink) shader/pipeline cache files for
     * [titleId] when launching it (Guard D2), so a warm cache that is only read on boot does not
     * look cold to subsequent [trimToBudget] LRU runs. Returns the number of files touched.
     */
    fun touchTitle(cacheRoot: File, titleId: String?, nowMs: Long = System.currentTimeMillis()): Int {
        val id = titleId?.uppercase()?.takeIf { titlePattern.matches(it) } ?: return 0
        var touched = 0
        for (file in files(cacheRoot, id)) {
            if (file.setLastModified(nowMs)) touched++
        }
        return touched
    }

    /**
     * Launch-time cache maintenance (Guard D2): refreshes `lastModified` on [launchTitleId]'s
     * cache files and evicts older titles to stay within [budgetBytes]. When [launchTitleId] is
     * unknown (null, malformed, or `00000000`), skips eviction altogether so the launching
     * title's own warm cache can never be evicted unprotected.
     */
    fun trimForLaunch(
        cacheRoot: File,
        launchTitleId: String?,
        budgetBytes: Long = DEFAULT_BUDGET_BYTES,
        nowMs: Long = System.currentTimeMillis(),
    ): Cleared {
        val id = launchTitleId?.trim()?.uppercase()
            ?.takeIf { titlePattern.matches(it) && it != "00000000" }
            ?: return Cleared(0, 0, 0)
        touchTitle(cacheRoot, id, nowMs)
        return trimToBudget(cacheRoot, budgetBytes, keepTitleId = id)
    }

    /**
     * Evicts the least-recently-modified titles' shader/pipeline caches until total size under
     * `<cacheRoot>/shaders/{shareable,local}` fits within [budgetBytes]. Never touches guest cache
     * partitions (`cache0`/`cache1`/`vfs_cache`), saves, symlinks, or [keepTitleId].
     */
    fun trimToBudget(cacheRoot: File, budgetBytes: Long = DEFAULT_BUDGET_BYTES, keepTitleId: String? = null): Cleared {
        if (budgetBytes < 0L) return Cleared(0, 0, 0)
        val keep = keepTitleId?.uppercase()?.takeIf { titlePattern.matches(it) }
        val shaders = File(cacheRoot, "shaders")
        val byTitle = LinkedHashMap<String, MutableList<File>>()
        for (folder in listOf("shareable", "local")) {
            for (file in File(shaders, folder).listFiles().orEmpty()) {
                if (Files.isSymbolicLink(file.toPath()) || !file.isFile) continue
                val id = cacheFileTitle.find(file.name.uppercase())?.groupValues?.get(1) ?: continue
                byTitle.getOrPut(id) { ArrayList() }.add(file)
            }
        }
        var totalBytes = byTitle.values.sumOf { group -> group.sumOf(File::length) }
        if (totalBytes <= budgetBytes) return Cleared(0, 0, 0)

        val candidates = byTitle.entries
            .filter { it.key != keep }
            .sortedBy { entry -> entry.value.maxOfOrNull(File::lastModified) ?: 0L }

        var removed = 0
        var bytes = 0L
        var failed = 0
        for ((_, group) in candidates) {
            if (totalBytes <= budgetBytes) break
            for (file in group) {
                val size = file.length()
                if (file.delete()) {
                    removed++
                    bytes += size
                    totalBytes -= size
                } else {
                    failed++
                }
            }
        }
        return Cleared(removed, bytes, failed)
    }

    /**
     * Measures all volatile emulator caches under [cacheRoot]: compiled shaders/pipelines,
     * per-title utility drive scratch caches (`<TITLE_ID>/` + `Headers/<TITLE_ID>.header`),
     * and translated host modules (`modules/`). Never follows symlinks or touches saves.
     */
    fun measureAllCaches(cacheRoot: File): CacheUsage {
        val shaders = File(cacheRoot, "shaders")
        val shadersBytes = listOf("shareable", "local").sumOf { folder ->
            collectRegularFiles(File(shaders, folder)).sumOf(File::length)
        }

        var utilityDriveBytes = 0L
        for (entry in cacheRoot.listFiles().orEmpty()) {
            if (Files.isSymbolicLink(entry.toPath()) || !entry.isDirectory) continue
            if (!titlePattern.matches(entry.name.uppercase())) continue
            utilityDriveBytes += collectRegularFiles(entry).sumOf(File::length)
        }
        for (header in File(cacheRoot, "Headers").listFiles().orEmpty()) {
            if (Files.isSymbolicLink(header.toPath()) || !header.isFile) continue
            if (!header.name.endsWith(".header", ignoreCase = true)) continue
            val stem = header.name.substringBeforeLast('.').uppercase()
            if (titlePattern.matches(stem)) {
                utilityDriveBytes += header.length()
            }
        }

        val modulesBytes = collectRegularFiles(File(cacheRoot, "modules")).sumOf(File::length)
        return CacheUsage(shadersBytes = shadersBytes, utilityDriveBytes = utilityDriveBytes, modulesBytes = modulesBytes)
    }

    /**
     * Evicts the least-recently-modified cache groups across shaders/pipelines, per-title utility
     * drive caches (paired with `Headers/<TITLE_ID>.header`), and compiled host modules until total
     * cache usage under [cacheRoot] fits within [budgetBytes].
     *
     * A [budgetBytes] <= 0L disables automatic eviction (Unlimited). Never follows symlinks,
     * never evicts [keepTitleId], and never touches anything outside [cacheRoot] (such as saves).
     */
    fun trimAllCachesToBudget(
        cacheRoot: File,
        budgetBytes: Long = DEFAULT_BUDGET_BYTES,
        keepTitleId: String? = null,
    ): Cleared {
        if (budgetBytes <= 0L) return Cleared(0, 0, 0)
        val keep = keepTitleId?.uppercase()?.takeIf { titlePattern.matches(it) }

        class CacheGroup(
            val evictable: Boolean,
            val lastModified: Long,
            val bytes: Long,
            val delete: () -> Cleared,
        )

        val groups = ArrayList<CacheGroup>()

        // 1. Per-title utility drive caches (<cacheRoot>/<TITLE_ID>/ paired with Headers/<TITLE_ID>.header).
        val headersByTitle = HashMap<String, File>()
        for (header in File(cacheRoot, "Headers").listFiles().orEmpty()) {
            if (Files.isSymbolicLink(header.toPath()) || !header.isFile) continue
            if (!header.name.endsWith(".header", ignoreCase = true)) continue
            val id = header.name.substringBeforeLast('.').uppercase()
            if (titlePattern.matches(id)) headersByTitle[id] = header
        }
        val utilityDirsByTitle = HashMap<String, File>()
        for (entry in cacheRoot.listFiles().orEmpty()) {
            if (Files.isSymbolicLink(entry.toPath()) || !entry.isDirectory) continue
            val id = entry.name.uppercase()
            if (titlePattern.matches(id)) utilityDirsByTitle[id] = entry
        }
        for (id in (utilityDirsByTitle.keys + headersByTitle.keys)) {
            val dir = utilityDirsByTitle[id]
            val header = headersByTitle[id]
            val files = if (dir != null) collectRegularFiles(dir) else emptyList()
            val allFiles = files + listOfNotNull(header)
            if (allFiles.isEmpty() && dir == null) continue
            val totalSize = allFiles.sumOf(File::length)
            val mtime = allFiles.maxOfOrNull(File::lastModified) ?: dir?.lastModified() ?: 0L
            groups += CacheGroup(
                evictable = id != keep,
                lastModified = mtime,
                bytes = totalSize,
                delete = { deleteFilesAndPruneDir(allFiles, dir) },
            )
        }

        // 2. Per-title shader & pipeline caches (<cacheRoot>/shaders/{shareable,local}/<TITLE_ID>.*).
        val shaders = File(cacheRoot, "shaders")
        val shadersByTitle = LinkedHashMap<String, MutableList<File>>()
        for (folder in listOf("shareable", "local")) {
            for (file in File(shaders, folder).listFiles().orEmpty()) {
                if (Files.isSymbolicLink(file.toPath()) || !file.isFile) continue
                val id = cacheFileTitle.find(file.name.uppercase())?.groupValues?.get(1) ?: continue
                shadersByTitle.getOrPut(id) { ArrayList() }.add(file)
            }
        }
        for ((id, files) in shadersByTitle) {
            groups += CacheGroup(
                evictable = id != keep,
                lastModified = files.maxOfOrNull(File::lastModified) ?: 0L,
                bytes = files.sumOf(File::length),
                delete = { deleteFilesAndPruneDir(files, null) },
            )
        }

        // 3. Per-hash compiled host modules (<cacheRoot>/modules/<hash>/).
        for (dir in File(cacheRoot, "modules").listFiles().orEmpty()) {
            if (Files.isSymbolicLink(dir.toPath()) || !dir.isDirectory) continue
            val files = collectRegularFiles(dir)
            val totalSize = files.sumOf(File::length)
            val mtime = files.maxOfOrNull(File::lastModified) ?: dir.lastModified()
            groups += CacheGroup(
                evictable = true,
                lastModified = mtime,
                bytes = totalSize,
                delete = { deleteFilesAndPruneDir(files, dir) },
            )
        }

        var totalBytes = groups.sumOf { it.bytes }
        if (totalBytes <= budgetBytes) return Cleared(0, 0, 0)

        val candidates = groups.filter { it.evictable }.sortedBy { it.lastModified }
        var removed = 0
        var bytesFreed = 0L
        var failed = 0
        for (group in candidates) {
            if (totalBytes <= budgetBytes) break
            val cleared = group.delete()
            removed += cleared.files
            bytesFreed += cleared.bytes
            failed += cleared.failed
            totalBytes -= cleared.bytes
        }
        return Cleared(removed, bytesFreed, failed)
    }

    private fun collectRegularFiles(root: File): List<File> {
        if (!root.exists() || Files.isSymbolicLink(root.toPath()) || !root.isDirectory) return emptyList()
        val out = ArrayList<File>()
        val stack = ArrayDeque<File>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            for (child in dir.listFiles().orEmpty()) {
                if (Files.isSymbolicLink(child.toPath())) continue
                if (child.isFile) out.add(child)
                else if (child.isDirectory) stack.add(child)
            }
        }
        return out
    }

    private fun deleteFilesAndPruneDir(files: List<File>, rootDir: File?): Cleared {
        var removed = 0
        var bytes = 0L
        var failed = 0
        for (file in files) {
            val size = file.length()
            if (file.delete()) {
                removed++
                bytes += size
            } else {
                failed++
            }
        }
        if (rootDir != null && rootDir.isDirectory && !Files.isSymbolicLink(rootDir.toPath())) {
            pruneEmptyDirs(rootDir)
        }
        return Cleared(removed, bytes, failed)
    }

    private fun pruneEmptyDirs(dir: File) {
        if (Files.isSymbolicLink(dir.toPath()) || !dir.isDirectory) return
        for (child in dir.listFiles().orEmpty()) {
            if (child.isDirectory && !Files.isSymbolicLink(child.toPath())) {
                pruneEmptyDirs(child)
            }
        }
        if (dir.listFiles().orEmpty().isEmpty()) {
            dir.delete()
        }
    }
}
