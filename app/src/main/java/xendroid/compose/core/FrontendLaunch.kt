package xendroid.compose.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.io.InputStream
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

typealias ShortcutTarget = FrontendLaunch.ShortcutTarget

/**
 * Resolves the game to boot from a launch intent: the `game_uri` extra, the
 * `AutoStartFile` extra (Dolphin convention used by frontends like ES-DE), or
 * the intent data URI. content:// is translated to a real path when possible,
 * with an open-fd /proc/self/fd passthrough as last resort.
 *
 * Also resolves `.xendroid` text shortcuts (UTF-8 key=value files up to 8 KB)
 * pointing to XBLA / STFS content packages or disc/XEX paths, with a strict
 * single-hop depth guard (`depth <= 1`) so shortcut loops are impossible.
 */
object FrontendLaunch {
    private const val TAG = "FrontendLaunch"
    const val SHORTCUT_EXTENSION = ".xendroid"
    const val MAX_SHORTCUT_BYTES = 8 * 1024
    private const val MAX_SHORTCUT_DEPTH = 1

    private val UNSAFE_FILENAME_CHARS = Regex("""[\\/:*?"<>|\u0000-\u001F]+""")
    private val COLLAPSE_SPACES = Regex("""\s+""")

    data class ShortcutTarget(
        val path: String,
        val titleId: String? = null,
        val name: String? = null,
    )

    // /proc/self/fd/<n> must stay valid until process exit.
    private var heldFd: ParcelFileDescriptor? = null

    fun parseShortcut(text: String): ShortcutTarget? {
        if (text.indexOf('\u0000') >= 0) return null
        val cleaned = text.removePrefix("\uFEFF")
        var path: String? = null
        var titleId: String? = null
        var name: String? = null
        for (rawLine in cleaned.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val key = line.substring(0, eq).trim().lowercase(Locale.ROOT)
            val value = unquote(line.substring(eq + 1))
            when (key) {
                "path" -> path = value
                "title_id" -> titleId = value.takeIf { it.isNotEmpty() }
                "name" -> name = value.takeIf { it.isNotEmpty() }
            }
        }
        val targetPath = path?.takeIf { it.isNotBlank() } ?: return null
        if (isShortcutReference(targetPath)) return null
        if (hasUnsupportedScheme(targetPath)) return null
        return ShortcutTarget(path = targetPath, titleId = titleId, name = name)
    }

    fun formatShortcut(path: String, titleId: String? = null, name: String? = null): String {
        val cleanPath = sanitizeLineValue(path)
        require(cleanPath.isNotEmpty()) { "Shortcut path must not be blank" }
        require(!isShortcutReference(cleanPath)) { "Shortcut path must not reference another .xendroid file" }
        val cleanTitleId = titleId?.let(::sanitizeLineValue)?.takeIf { it.isNotEmpty() }
        val cleanName = name?.let(::sanitizeLineValue)?.takeIf { it.isNotEmpty() }
        return buildString {
            append("# Xendroid frontend shortcut\n")
            if (cleanName != null) append("name=").append(cleanName).append('\n')
            if (cleanTitleId != null) append("title_id=").append(cleanTitleId).append('\n')
            append("path=").append(cleanPath).append('\n')
        }
    }

    fun suggestShortcutFileName(name: String?, fallback: String = "game"): String {
        var cleaned = name.orEmpty()
            .replace(UNSAFE_FILENAME_CHARS, " ")
            .replace(COLLAPSE_SPACES, " ")
            .trim()
            .trimEnd('.')
            .trim()
        if (cleaned.endsWith(SHORTCUT_EXTENSION, ignoreCase = true)) {
            cleaned = cleaned.dropLast(SHORTCUT_EXTENSION.length).trim().trimEnd('.').trim()
        }
        val stem = cleaned.take(120).trim().ifEmpty {
            fallback.replace(UNSAFE_FILENAME_CHARS, "_").trim().ifEmpty { "game" }
        }
        return "$stem$SHORTCUT_EXTENSION"
    }

    fun resolveGamePath(context: Context, intent: Intent?): String? {
        intent ?: return null
        intent.getStringExtra("game_uri")?.takeIf { it.isNotBlank() }?.let {
            return resolveRaw(it, context, forHandOff = false, depth = 0)
        }
        intent.getStringExtra("AutoStartFile")?.takeIf { it.isNotBlank() }?.let {
            logInfo("Launching via AutoStartFile extra")
            return resolveRaw(it, context, forHandOff = false, depth = 0)
        }
        intent.data?.let {
            logInfo("Launching via intent data (${it.scheme})")
            return resolveUri(context, it, forHandOff = false, depth = 0)
        }
        return null
    }

    /** Resolves a direct path, `file://`, or `content://` string (including `.xendroid` shortcuts). */
    fun resolveGamePath(rawPath: String, context: Context? = null): String? =
        resolveRaw(rawPath, context, forHandOff = false, depth = 0)

    /**
     * For handing a launch from the main process to the :emu process: a real path when
     * one exists, otherwise the original content:// URI. Never the /proc/self/fd/<n>
     * fallback, whose descriptor number only means something in the process that
     * opened it; :emu opens the URI itself.
     */
    fun resolveForHandOff(context: Context, intent: Intent?): String? {
        intent ?: return null
        val raw = intent.getStringExtra("game_uri")?.takeIf { it.isNotBlank() }
            ?: intent.getStringExtra("AutoStartFile")?.takeIf { it.isNotBlank() }
            ?: intent.dataString?.takeIf { it.isNotBlank() }
            ?: return null
        return resolveRaw(raw, context, forHandOff = true, depth = 0)
    }

    fun resolveForHandOff(rawPath: String, context: Context? = null): String? =
        resolveRaw(rawPath, context, forHandOff = true, depth = 0)

    internal fun isShortcutReference(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        val stripped = raw.trim().substringBefore('?').substringBefore('#')
        if (stripped.endsWith(SHORTCUT_EXTENSION, ignoreCase = true)) return true
        val decoded = runCatching { URLDecoder.decode(stripped, "UTF-8") }.getOrNull()
        return decoded != null && decoded.endsWith(SHORTCUT_EXTENSION, ignoreCase = true)
    }

    internal fun readShortcutStream(stream: InputStream, maxBytes: Int = MAX_SHORTCUT_BYTES): String? {
        val buffer = ByteArray(maxBytes + 1)
        var total = 0
        while (total < buffer.size) {
            val read = stream.read(buffer, total, buffer.size - total)
            if (read <= 0) break
            total += read
        }
        if (total == 0) return ""
        return if (total <= maxBytes) {
            String(buffer, 0, total, Charsets.UTF_8)
        } else {
            // Never parse a partial trailing line if the file exceeded the 8 KB safety cap.
            String(buffer, 0, maxBytes, Charsets.UTF_8).substringBeforeLast('\n', "")
        }
    }

    private fun resolveRaw(raw: String, context: Context?, forHandOff: Boolean, depth: Int): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (hasUnsupportedScheme(trimmed)) return null
        return when {
            trimmed.startsWith("content://", ignoreCase = true) -> {
                if (context == null) return null
                val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return null
                resolveContentUri(context, uri, rawUriString = trimmed, forHandOff = forHandOff, depth = depth)
            }
            trimmed.startsWith("file://", ignoreCase = true) -> {
                val path = fileUriToPath(trimmed) ?: return null
                resolveFilePath(path, context, forHandOff = forHandOff, depth = depth)
            }
            else -> resolveFilePath(trimmed, context, forHandOff = forHandOff, depth = depth)
        }
    }

    private fun resolveUri(context: Context, uri: Uri, forHandOff: Boolean, depth: Int): String? = when (uri.scheme?.lowercase(Locale.ROOT)) {
        null, "file" -> uri.path?.let { resolveFilePath(it, context, forHandOff = forHandOff, depth = depth) }
        "content" -> resolveContentUri(context, uri, rawUriString = uri.toString(), forHandOff = forHandOff, depth = depth)
        else -> null
    }

    private fun resolveFilePath(path: String, context: Context?, forHandOff: Boolean, depth: Int): String? {
        if (!isShortcutReference(path)) return path
        if (depth >= MAX_SHORTCUT_DEPTH) {
            logWarn("Rejecting nested .xendroid shortcut at depth $depth")
            return null
        }
        val file = File(path)
        if (!file.isFile) return null
        val text = runCatching { file.inputStream().use(::readShortcutStream) }.getOrNull() ?: return null
        val target = parseShortcut(text) ?: return null
        val nextRaw = resolveRelativeTarget(target.path, file.parentFile)
        return resolveRaw(nextRaw, context, forHandOff = forHandOff, depth = depth + 1)
    }

    private fun resolveContentUri(
        context: Context,
        uri: Uri,
        rawUriString: String,
        forHandOff: Boolean,
        depth: Int,
    ): String? {
        val realPath = contentRealPath(context, uri)
        val isShortcut = isShortcutReference(realPath) ||
            isShortcutReference(rawUriString) ||
            isShortcutReference(uri.path) ||
            isShortcutReference(queryDisplayName(context, uri))
        if (isShortcut) {
            if (depth >= MAX_SHORTCUT_DEPTH) {
                logWarn("Rejecting nested .xendroid content URI at depth $depth")
                return null
            }
            val fileObj = realPath?.let(::File)?.takeIf { it.isFile }
            val text = fileObj?.let { f ->
                runCatching { f.inputStream().use(::readShortcutStream) }.getOrNull()
            } ?: runCatching {
                context.contentResolver.openInputStream(uri)?.use(::readShortcutStream)
            }.getOrNull() ?: return null
            val target = parseShortcut(text) ?: return null
            val nextRaw = resolveRelativeTarget(target.path, fileObj?.parentFile)
            return resolveRaw(nextRaw, context, forHandOff = forHandOff, depth = depth + 1)
        }
        return if (forHandOff) {
            realPath ?: rawUriString
        } else {
            realPath ?: fdPassthrough(context, uri)
        }
    }

    private fun resolveRelativeTarget(targetPath: String, baseDir: File?): String {
        if (baseDir == null) return targetPath
        if (targetPath.startsWith("content://", ignoreCase = true) ||
            targetPath.startsWith("file://", ignoreCase = true)
        ) {
            return targetPath
        }
        val targetFile = File(targetPath)
        return if (targetFile.isAbsolute) targetPath else File(baseDir, targetPath).path
    }

    private fun fileUriToPath(raw: String): String? =
        runCatching { Uri.parse(raw).path }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: runCatching { File(URI(raw)).path }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: runCatching { URLDecoder.decode(raw.substring(7), "UTF-8") }.getOrNull()?.takeIf { it.isNotEmpty() }

    private fun hasUnsupportedScheme(raw: String): Boolean {
        val idx = raw.indexOf("://")
        if (idx <= 0) return false
        val scheme = raw.substring(0, idx).lowercase(Locale.ROOT)
        return scheme != "file" && scheme != "content"
    }

    private fun unquote(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.length >= 2) {
            val first = trimmed.first()
            val last = trimmed.last()
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return trimmed.substring(1, trimmed.length - 1).trim()
            }
        }
        return trimmed
    }

    private fun sanitizeLineValue(value: String): String =
        unquote(value.replace("\r", "").replace("\n", "").replace("\u0000", ""))

    private fun contentRealPath(context: Context, uri: Uri): String? =
        documentsProviderPath(context, uri) ?: smuggledPath(uri) ?: mediaStoreDataPath(context, uri)

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(
            uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    /** com.android.externalstorage.documents: "primary:ROMs/x.iso" -> real path. */
    private fun documentsProviderPath(context: Context, uri: Uri): String? {
        if (uri.authority != "com.android.externalstorage.documents") return null
        val docId = runCatching {
            if (DocumentsContract.isDocumentUri(context, uri)) {
                DocumentsContract.getDocumentId(uri)
            } else {
                DocumentsContract.getTreeDocumentId(uri)
            }
        }.getOrNull() ?: return null
        val split = docId.split(":", limit = 2)
        if (split.size != 2) return null
        val base = if (split[0].equals("primary", ignoreCase = true)) {
            Environment.getExternalStorageDirectory().absolutePath
        } else {
            "/storage/${split[0]}"   // removable volume UUID
        }
        return "$base/${split[1]}".takeIf { File(it).isFile }
    }

    /** Many FileProviders embed the real path in the URI path segment. */
    private fun smuggledPath(uri: Uri): String? {
        val p = uri.path ?: return null
        val candidates = buildList {
            add(p)
            add(p.removePrefix("/root"))
            val idx = p.indexOf("/storage/")
            if (idx > 0) add(p.substring(idx))
            val primary = Environment.getExternalStorageDirectory().absolutePath
            val extIdx = p.indexOf("/external_files/")
            if (extIdx >= 0) add("$primary/${p.substring(extIdx + "/external_files/".length)}")
        }
        return candidates.firstOrNull { File(it).isFile }
    }

    private fun mediaStoreDataPath(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(
            uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()?.takeIf { File(it).isFile }

    /** Last resort: hold the provider fd open, boot from /proc/self/fd/<n>. */
    private fun fdPassthrough(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.openFileDescriptor(uri, "r")?.let { pfd ->
            heldFd = pfd
            val path = "/proc/self/fd/${pfd.fd}"
            logInfo("Serving content URI via $path")
            path
        }
    }.getOrNull()

    private fun logInfo(message: String) {
        runCatching { Log.i(TAG, message) }
    }

    private fun logWarn(message: String) {
        runCatching { Log.w(TAG, message) }
    }
}
