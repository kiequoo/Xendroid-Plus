package xendroid.compose.patches

import xendroid.compose.Utils
import xendroid.compose.core.ContentPaths
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

data class PluginEntry(
    val name: String,
    val file: String,
    val hash: String? = null,
    val isEnabled: Boolean = false,
    val fileExists: Boolean = false,
)

data class PluginListState(
    val titleId: String,
    val titleName: String? = null,
    val entries: List<PluginEntry>,
    val tomlFile: File,
)

/**
 * Manages Xenia `plugins.toml` and `.xex` plugin/trainer files under `<storage_root>/plugins/<TITLE_ID>/`,
 * matching native `PluginLoader` (`storage_root() / "plugins"`).
 */
object PluginManager {

    private val TITLE_ID_REGEX = Regex("(?i)[0-9a-f]{8}")
    private val KV_REGEX = Regex("^\\s*([A-Za-z0-9_]+)\\s*=\\s*(.+)$")

    fun defaultStorageRoot(): File =
        File(ContentPaths.contentRoot().parentFile?.absolutePath ?: Utils.get_storage_root_path())

    fun pluginsDir(storageRoot: File = defaultStorageRoot()): File =
        File(storageRoot, "plugins")

    fun normalizeTitleId(titleId: String): String {
        val trimmed = titleId.trim()
        require(TITLE_ID_REGEX.matches(trimmed)) { "Invalid Title ID: $titleId" }
        return trimmed.uppercase()
    }

    /**
     * Resolves `<storageRoot>/plugins/<TITLE_ID>`, scanning case-insensitively on Android FS
     * if the uppercase folder does not exist yet.
     */
    fun resolveTitleDir(storageRoot: File, titleId: String): File {
        val upper = normalizeTitleId(titleId)
        val root = pluginsDir(storageRoot)
        val exact = File(root, upper)
        if (exact.exists()) return exact
        val matched = root.listFiles()?.firstOrNull {
            it.isDirectory && it.name.equals(upper, ignoreCase = true)
        }
        return matched ?: exact
    }

    fun resolveTomlFile(titleDir: File): File {
        val exact = File(titleDir, "plugins.toml")
        if (exact.exists()) return exact
        return titleDir.listFiles()?.firstOrNull {
            it.isFile && it.name.equals("plugins.toml", ignoreCase = true)
        } ?: exact
    }

    fun load(storageRoot: File = defaultStorageRoot(), titleId: String): PluginListState {
        val upper = normalizeTitleId(titleId)
        val titleDir = resolveTitleDir(storageRoot, upper)
        val tomlFile = resolveTomlFile(titleDir)
        if (!tomlFile.isFile) {
            return PluginListState(
                titleId = upper,
                titleName = null,
                entries = emptyList(),
                tomlFile = tomlFile,
            )
        }
        val text = tomlFile.readText(Charsets.UTF_8)
        return parseToml(text, upper, tomlFile, titleDir)
    }

    fun toggle(
        storageRoot: File = defaultStorageRoot(),
        titleId: String,
        entry: PluginEntry,
        enabled: Boolean,
    ): PluginListState {
        val current = load(storageRoot, titleId)
        val existingText = current.tomlFile.takeIf { it.isFile }?.readText(Charsets.UTF_8)
        val updatedEntries = current.entries.map {
            if (it.file == entry.file && it.name == entry.name) it.copy(isEnabled = enabled) else it
        }
        val updated = current.copy(entries = updatedEntries)
        writeAtomically(current.tomlFile, serializeToml(updated, existingText))
        return load(storageRoot, titleId)
    }

    fun delete(
        storageRoot: File = defaultStorageRoot(),
        titleId: String,
        entry: PluginEntry,
    ): PluginListState {
        val upper = normalizeTitleId(titleId)
        val titleDir = resolveTitleDir(storageRoot, upper)
        val current = load(storageRoot, upper)
        val existingText = current.tomlFile.takeIf { it.isFile }?.readText(Charsets.UTF_8)
        var removed = false
        val remaining = current.entries.filter {
            if (!removed && it.file == entry.file && it.name == entry.name) {
                removed = true
                false
            } else {
                true
            }
        }
        val updated = current.copy(entries = remaining)
        writeAtomically(current.tomlFile, serializeToml(updated, existingText))

        val normalizedFile = normalizeRelPath(entry.file)
        if (normalizedFile.isNotEmpty() && !hasPathTraversal(normalizedFile)) {
            val stillReferenced = remaining.any { normalizeRelPath(it.file).equals(normalizedFile, ignoreCase = true) }
            if (!stillReferenced) {
                val target = File(titleDir, normalizedFile)
                if (isInsideDir(titleDir, target) && target.isFile) {
                    target.delete()
                }
            }
        }
        return load(storageRoot, upper)
    }

    fun importXex(
        storageRoot: File = defaultStorageRoot(),
        titleId: String,
        gameName: String,
        fileName: String,
        inputStream: InputStream,
    ): PluginListState {
        val upper = normalizeTitleId(titleId)
        val titleDir = resolveTitleDir(storageRoot, upper)
        val safeName = sanitizeLeafFileName(fileName)
        require(safeName.isNotEmpty() && !hasPathTraversal(safeName)) { "Invalid plugin filename: $fileName" }

        titleDir.mkdirs()
        val destFile = File(titleDir, safeName)
        if (!isInsideDir(titleDir, destFile)) {
            throw SecurityException("Invalid plugin destination: $fileName")
        }
        writeStreamAtomically(destFile, inputStream)

        val current = load(storageRoot, upper)
        val existingText = current.tomlFile.takeIf { it.isFile }?.readText(Charsets.UTF_8)
        val alreadyExists = current.entries.any { it.file.equals(safeName, ignoreCase = true) }
        val newEntries = if (alreadyExists) {
            current.entries
        } else {
            val displayName = safeName.substringBeforeLast('.').ifBlank { safeName }
            current.entries + PluginEntry(
                name = displayName,
                file = safeName,
                hash = null,
                isEnabled = true,
                fileExists = true,
            )
        }
        val updated = current.copy(
            titleName = current.titleName ?: gameName.takeIf { it.isNotBlank() },
            entries = newEntries,
        )
        writeAtomically(current.tomlFile, serializeToml(updated, existingText))
        return load(storageRoot, upper)
    }

    fun importZip(
        storageRoot: File = defaultStorageRoot(),
        titleId: String,
        gameName: String,
        inputStream: InputStream,
    ): PluginListState {
        val upper = normalizeTitleId(titleId)
        val titleDir = resolveTitleDir(storageRoot, upper)
        titleDir.mkdirs()
        val rootCanonical = titleDir.canonicalPath

        val importedXex = mutableListOf<String>()
        var zipTomlState: PluginListState? = null

        ZipInputStream(BufferedInputStream(inputStream)).use { zis ->
            val buffer = ByteArray(8192)
            while (true) {
                val entry = zis.nextEntry ?: break
                val rawName = entry.name.replace('\\', '/').trimStart('/')
                if (rawName.isBlank()) {
                    zis.closeEntry()
                    continue
                }
                if (entry.name.startsWith("/") || entry.name.startsWith("\\") || hasPathTraversal(rawName)) {
                    throw SecurityException("Zip Slip entry rejected: ${entry.name}")
                }
                val outFile = File(titleDir, rawName)
                val outCanonical = outFile.canonicalPath
                if (outCanonical != rootCanonical && !outCanonical.startsWith(rootCanonical + File.separator)) {
                    throw SecurityException("Zip Slip entry rejected: ${entry.name}")
                }

                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    if (rawName.equals("plugins.toml", ignoreCase = true)) {
                        val tomlText = zis.readBytes().toString(Charsets.UTF_8)
                        zipTomlState = parseToml(tomlText, upper, resolveTomlFile(titleDir), titleDir)
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            while (true) {
                                val read = zis.read(buffer)
                                if (read <= 0) break
                                fos.write(buffer, 0, read)
                            }
                        }
                        if (rawName.endsWith(".xex", ignoreCase = true)) {
                            importedXex.add(normalizeRelPath(rawName))
                        }
                    }
                }
                zis.closeEntry()
            }
        }

        val current = load(storageRoot, upper)
        val existingText = current.tomlFile.takeIf { it.isFile }?.readText(Charsets.UTF_8)
        val merged = current.entries.toMutableList()

        zipTomlState?.entries?.forEach { zipEntry ->
            val normFile = normalizeRelPath(zipEntry.file)
            if (normFile.isNotEmpty() && !hasPathTraversal(normFile)) {
                val idx = merged.indexOfFirst { it.file.equals(normFile, ignoreCase = true) }
                val normalizedEntry = zipEntry.copy(file = normFile)
                if (idx >= 0) {
                    merged[idx] = normalizedEntry
                } else {
                    merged.add(normalizedEntry)
                }
            }
        }

        for (xexPath in importedXex) {
            if (merged.none { it.file.equals(xexPath, ignoreCase = true) }) {
                val leaf = File(xexPath).nameWithoutExtension.ifBlank { xexPath }
                merged.add(
                    PluginEntry(
                        name = leaf,
                        file = xexPath,
                        hash = null,
                        isEnabled = true,
                        fileExists = true,
                    ),
                )
            }
        }

        val updated = current.copy(
            titleName = current.titleName ?: zipTomlState?.titleName ?: gameName.takeIf { it.isNotBlank() },
            entries = merged,
        )
        writeAtomically(current.tomlFile, serializeToml(updated, existingText))
        return load(storageRoot, upper)
    }

    // ---- Pure TOML parser & comment-preserving serializer ----

    fun parseToml(
        text: String,
        titleId: String,
        tomlFile: File,
        titleDir: File? = null,
    ): PluginListState {
        val doc = parseDocument(text)
        val entries = doc.blocks.map { block ->
            val normFile = normalizeRelPath(block.file)
            val exists = if (titleDir != null && normFile.isNotEmpty() && !hasPathTraversal(normFile)) {
                val candidate = File(titleDir, normFile)
                candidate.isFile && isInsideDir(titleDir, candidate)
            } else {
                false
            }
            PluginEntry(
                name = block.name,
                file = normFile,
                hash = block.hash,
                isEnabled = block.isEnabled,
                fileExists = exists,
            )
        }
        return PluginListState(
            titleId = doc.titleId?.takeIf { it.isNotBlank() } ?: titleId.uppercase(),
            titleName = doc.titleName,
            entries = entries,
            tomlFile = tomlFile,
        )
    }

    fun serializeToml(state: PluginListState, existingText: String? = null): String {
        val sb = StringBuilder()
        if (existingText.isNullOrBlank()) {
            state.titleName?.takeIf { it.isNotBlank() }?.let {
                sb.append("title_name = \"").append(escapeTomlString(it)).append("\"\n")
            }
            sb.append("title_id = \"").append(escapeTomlString(state.titleId.uppercase())).append("\"\n")
            for (entry in state.entries) {
                sb.append('\n')
                appendNewBlock(sb, entry)
            }
            return sb.toString()
        }

        val doc = parseDocument(existingText)
        val remainingBlocks = doc.blocks.toMutableList()
        val headerLines = doc.headerLines.toMutableList()
        if (headerLines.none { KV_REGEX.matchEntire(it)?.groupValues?.get(1) == "title_id" }) {
            headerLines.add("title_id = \"${escapeTomlString(state.titleId.uppercase())}\"")
        }
        if (state.titleName != null && headerLines.none { KV_REGEX.matchEntire(it)?.groupValues?.get(1) == "title_name" }) {
            headerLines.add(0, "title_name = \"${escapeTomlString(state.titleName)}\"")
        }

        val outLines = mutableListOf<String>()
        outLines.addAll(headerLines)

        for (entry in state.entries) {
            val normFile = normalizeRelPath(entry.file)
            val matchIdx = remainingBlocks.indexOfFirst {
                normalizeRelPath(it.file).equals(normFile, ignoreCase = true) && it.name == entry.name
            }.let { idx ->
                if (idx >= 0) idx else remainingBlocks.indexOfFirst {
                    normalizeRelPath(it.file).equals(normFile, ignoreCase = true)
                }
            }
            if (matchIdx >= 0) {
                val block = remainingBlocks.removeAt(matchIdx)
                outLines.addAll(updateBlockLines(block.lines, entry.copy(file = normFile)))
            } else {
                if (outLines.lastOrNull()?.isNotBlank() == true) outLines.add("")
                val blockSb = StringBuilder()
                appendNewBlock(blockSb, entry.copy(file = normFile))
                outLines.addAll(blockSb.toString().trimEnd('\n').split('\n'))
            }
        }

        return outLines.joinToString("\n").trimEnd('\n') + "\n"
    }

    private data class ParsedBlock(
        val lines: List<String>,
        val name: String,
        val file: String,
        val hash: String?,
        val isEnabled: Boolean,
    )

    private data class ParsedDocument(
        val headerLines: List<String>,
        val titleName: String?,
        val titleId: String?,
        val blocks: List<ParsedBlock>,
    )

    private fun parseDocument(text: String): ParsedDocument {
        val lines = text.replace("\r\n", "\n").split("\n")
        val headerLines = mutableListOf<String>()
        val rawBlocks = mutableListOf<MutableList<String>>()
        var currentBlock: MutableList<String>? = null

        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("[[plugin]]")) {
                currentBlock = mutableListOf(line)
                rawBlocks.add(currentBlock)
            } else if (currentBlock != null) {
                currentBlock.add(line)
            } else {
                headerLines.add(line)
            }
        }

        var titleName: String? = null
        var titleId: String? = null
        for (line in headerLines) {
            val m = KV_REGEX.matchEntire(stripComment(line)) ?: continue
            val key = m.groupValues[1]
            val value = m.groupValues[2].trim()
            when (key) {
                "title_name" -> titleName = unquoteTomlString(value)
                "title_id" -> titleId = unquoteTomlString(value)
            }
        }

        val blocks = rawBlocks.map { blockLines ->
            var name = ""
            var file = ""
            var hash: String? = null
            var isEnabled = false
            for (line in blockLines.drop(1)) {
                val m = KV_REGEX.matchEntire(stripComment(line)) ?: continue
                val key = m.groupValues[1]
                val value = m.groupValues[2].trim()
                when (key) {
                    "name" -> name = unquoteTomlString(value)
                    "file" -> file = normalizeRelPath(unquoteTomlString(value))
                    "hash" -> hash = parseHashValue(value)
                    "is_enabled" -> isEnabled = value.equals("true", ignoreCase = true)
                }
            }
            ParsedBlock(blockLines, name, file, hash, isEnabled)
        }

        return ParsedDocument(headerLines, titleName, titleId, blocks)
    }

    private fun updateBlockLines(lines: List<String>, entry: PluginEntry): List<String> {
        val result = lines.toMutableList()
        var hasName = false
        var hasFile = false
        var hasHash = false
        var hasEnabled = false

        for (i in 1 until result.size) {
            val line = result[i]
            val commentSplit = splitTrailingComment(line)
            val m = KV_REGEX.matchEntire(commentSplit.first) ?: continue
            val indent = line.takeWhile { it == ' ' || it == '\t' }
            val key = m.groupValues[1]
            val suffix = commentSplit.second
            when (key) {
                "name" -> {
                    hasName = true
                    result[i] = "${indent}name = \"${escapeTomlString(entry.name)}\"$suffix"
                }
                "file" -> {
                    hasFile = true
                    result[i] = "${indent}file = \"${escapeTomlString(normalizeRelPath(entry.file))}\"$suffix"
                }
                "hash" -> {
                    hasHash = true
                    if (entry.hash != null) {
                        val origVal = m.groupValues[2].trim()
                        // Preserve array form if original was an array and hash matches first element
                        if (!origVal.startsWith("[")) {
                            result[i] = "${indent}hash = \"${escapeTomlString(entry.hash)}\"$suffix"
                        }
                    }
                }
                "is_enabled" -> {
                    hasEnabled = true
                    result[i] = "${indent}is_enabled = ${entry.isEnabled}$suffix"
                }
            }
        }

        val insertAt = 1.coerceAtMost(result.size)
        if (!hasEnabled) result.add(insertAt, "is_enabled = ${entry.isEnabled}")
        if (!hasHash && entry.hash != null) result.add(insertAt, "hash = \"${escapeTomlString(entry.hash)}\"")
        if (!hasFile) result.add(insertAt, "file = \"${escapeTomlString(normalizeRelPath(entry.file))}\"")
        if (!hasName) result.add(insertAt, "name = \"${escapeTomlString(entry.name)}\"")
        return result
    }

    private fun appendNewBlock(sb: StringBuilder, entry: PluginEntry) {
        sb.append("[[plugin]]\n")
        sb.append("name = \"").append(escapeTomlString(entry.name)).append("\"\n")
        sb.append("file = \"").append(escapeTomlString(normalizeRelPath(entry.file))).append("\"\n")
        entry.hash?.takeIf { it.isNotBlank() }?.let {
            sb.append("hash = \"").append(escapeTomlString(it)).append("\"\n")
        }
        sb.append("is_enabled = ").append(entry.isEnabled).append('\n')
    }

    private fun stripComment(line: String): String = splitTrailingComment(line).first

    private fun splitTrailingComment(line: String): Pair<String, String> {
        var inQuotes = false
        var escaped = false
        for (i in line.indices) {
            val ch = line[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && inQuotes) {
                escaped = true
                continue
            }
            if (ch == '"') {
                inQuotes = !inQuotes
                continue
            }
            if (ch == '#' && !inQuotes) {
                val code = line.substring(0, i).trimEnd()
                val ws = line.substring(code.length, i)
                return code to (ws + line.substring(i))
            }
        }
        return line to ""
    }

    private fun unquoteTomlString(raw: String): String {
        val t = raw.trim()
        if (t.length >= 2 && t.startsWith('"') && t.endsWith('"')) {
            return t.substring(1, t.length - 1)
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")
        }
        if (t.length >= 2 && t.startsWith('\'') && t.endsWith('\'')) {
            return t.substring(1, t.length - 1)
        }
        return t
    }

    private fun escapeTomlString(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun parseHashValue(raw: String): String? {
        val t = raw.trim()
        if (t.startsWith("[")) {
            val inner = t.trimStart('[').trimEnd(']').trim()
            val first = inner.split(',').firstOrNull()?.trim() ?: return null
            return unquoteTomlString(first).takeIf { it.isNotBlank() }
        }
        return unquoteTomlString(t).takeIf { it.isNotBlank() }
    }

    fun normalizeRelPath(path: String): String =
        path.trim().replace('\\', '/').trimStart('/')

    fun hasPathTraversal(path: String): Boolean {
        val normalized = path.replace('\\', '/')
        return normalized.split('/').any { it == ".." }
    }

    private fun sanitizeLeafFileName(name: String): String =
        name.replace('\\', '/').substringAfterLast('/').trim()

    private fun isInsideDir(dir: File, child: File): Boolean {
        val root = dir.canonicalPath
        val target = child.canonicalPath
        return target.startsWith(root + File.separator)
    }

    private fun writeAtomically(target: File, content: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.${System.nanoTime()}.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    private fun writeStreamAtomically(target: File, input: InputStream) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.${System.nanoTime()}.tmp")
        try {
            FileOutputStream(tmp).use { fos ->
                input.copyTo(fos)
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }
}
