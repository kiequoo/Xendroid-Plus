package xendroid.compose.ui.x360

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * The player's own startup video and dashboard sounds for the Xbox 360 Experience (Settings →
 * Interface). The chosen files are copied into the app's own storage, so they keep working without
 * the picker's permission and whatever happens to the originals. None ship with the app.
 */
object X360Custom {
    /** What an import came to. */
    enum class Result { OK, TOO_BIG, FAILED }

    /** Largest sound taken: SoundPool decodes each into memory, so they are meant to be short. */
    const val MAX_SOUND_BYTES = 2L shl 20
    /** Largest startup video taken: a short one at full quality (4K, a high bitrate) runs to hundreds of MB. */
    const val MAX_VIDEO_BYTES = 1024L shl 20

    private val AUDIO = setOf("wav", "ogg", "mp3", "m4a", "aac", "flac", "opus")
    private val VIDEO = setOf("mp4", "webm", "mkv", "3gp", "mov", "m4v")
    private val IMAGE = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")
    /** Largest picture taken for a tile or the background. */
    const val MAX_IMAGE_BYTES = 20L shl 20

    /** Changes whenever the files change, so the dashboard loads them again. */
    var revision by mutableIntStateOf(0)
        private set

    private fun root(context: Context) = File(context.filesDir, "x360-custom")
    private fun soundDir(context: Context) = File(root(context), "sounds")

    /** The file a sound is read from in a pack: its name in lowercase ("move", "channel_next"…). */
    fun fileName(sound: X360Sound): String = sound.name.lowercase()

    /** The names a pack's files go by, for the settings and the docs. */
    val fileNames: String get() = X360Sound.entries.joinToString(", ") { fileName(it) }

    // ---------------------------------------------------------------- startup video

    /** The startup video: "boot.<extension>", nothing else (an import in progress has another name). */
    private val BOOT = Regex("boot\\.[a-z0-9]+")

    fun bootVideo(context: Context): File? =
        root(context).listFiles()?.firstOrNull { it.isFile && BOOT.matches(it.name) }

    /** Copies the video at [uri] as the startup, replacing the previous one. */
    suspend fun importBootVideo(context: Context, uri: Uri): Result = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val ext = extension(resolver, uri)?.takeIf { it in VIDEO } ?: "mp4"
        val dir = root(context).apply { mkdirs() }
        // Copied under another name first, so the old video is only replaced once this one is whole.
        val dest = File(dir, "incoming.$ext")
        val result = copy(resolver, uri, dest, MAX_VIDEO_BYTES)
        if (result == Result.OK) {
            bootVideo(context)?.delete()
            if (!dest.renameTo(File(dir, "boot.$ext"))) { dest.delete(); return@withContext Result.FAILED }
            revision++
        }
        result
    }

    /** How much louder the startup video plays, in dB (0 to [MAX_BOOST_DB]). */
    const val MAX_BOOST_DB = 12
    private const val BOOST_KEY = "x360_boot_boost_db"
    private fun prefs(context: Context) = context.getSharedPreferences("ui_look", Context.MODE_PRIVATE)

    /** By default a little louder: video players often raise loudness, and a plain one sounds quiet beside them. */
    fun bootBoostDb(context: Context): Int = prefs(context).getInt(BOOST_KEY, 6).coerceIn(0, MAX_BOOST_DB)
    fun setBootBoostDb(context: Context, db: Int) = prefs(context).edit().putInt(BOOST_KEY, db.coerceIn(0, MAX_BOOST_DB)).apply()

    fun clearBootVideo(context: Context) {
        bootVideo(context)?.delete()
        revision++
    }

    // ---------------------------------------------------------------- sounds

    /** The player's file for [sound], or null where the built-in one plays. */
    fun soundFile(context: Context, sound: X360Sound): File? =
        soundDir(context).listFiles()?.firstOrNull { it.isFile && it.nameWithoutExtension == fileName(sound) }

    fun soundCount(context: Context): Int = X360Sound.entries.count { soundFile(context, it) != null }

    /**
     * Takes every audio file in the folder [tree] that is named after a sound ("move.wav",
     * "Channel-Next.ogg"…) as that sound, replacing the previous pack. Returns how many were taken;
     * with none, the previous pack stays.
     */
    suspend fun importSounds(context: Context, tree: Uri): Int = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val staging = File(root(context), "sounds.new").apply { deleteRecursively(); mkdirs() }
        val taken = HashSet<X360Sound>()
        runCatching {
            resolver.query(
                children,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    val ext = name.substringAfterLast('.', "").lowercase()
                    if (ext !in AUDIO) continue
                    val sound = soundNamed(name.substringBeforeLast('.')) ?: continue
                    if (sound in taken) continue
                    val doc = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                    if (copy(resolver, doc, File(staging, "${fileName(sound)}.$ext"), MAX_SOUND_BYTES) == Result.OK) taken += sound
                }
            }
        }
        if (taken.isEmpty()) {
            staging.deleteRecursively()
            return@withContext 0
        }
        val dest = soundDir(context)
        dest.deleteRecursively()
        if (!staging.renameTo(dest)) { staging.deleteRecursively(); return@withContext 0 }
        revision++
        taken.size
    }

    /** Copies the audio file at [uri] as [sound] alone, replacing only that sound's previous file. */
    suspend fun importSound(context: Context, sound: X360Sound, uri: Uri): Result = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val ext = extension(resolver, uri)?.takeIf { it in AUDIO } ?: return@withContext Result.FAILED
        val dir = soundDir(context).apply { mkdirs() }
        // Another name first, so the previous file is only replaced once this one is whole.
        val dest = File(dir, "incoming-${fileName(sound)}.$ext")
        val result = copy(resolver, uri, dest, MAX_SOUND_BYTES)
        if (result == Result.OK) {
            soundFile(context, sound)?.delete()
            if (!dest.renameTo(File(dir, "${fileName(sound)}.$ext"))) { dest.delete(); return@withContext Result.FAILED }
            revision++
        }
        result
    }

    /** [sound] back to the built-in one. */
    fun clearSound(context: Context, sound: X360Sound) {
        soundFile(context, sound)?.delete()
        revision++
    }

    fun clearSounds(context: Context) {
        soundDir(context).deleteRecursively()
        revision++
    }

    /** The sound a file's name stands for, ignoring case, spaces, dashes and underscores. */
    internal fun soundNamed(base: String): X360Sound? {
        val key = base.lowercase().filter { it.isLetterOrDigit() }
        return X360Sound.entries.firstOrNull { s -> s.name.lowercase().filter { it.isLetterOrDigit() } == key }
    }

    // ---------------------------------------------------------------- tiles

    private fun tileDir(context: Context) = File(root(context), "tiles")
    private fun tileName(key: String) = key.replace(Regex("[^A-Za-z0-9_-]"), "_")
    private fun titleKey(key: String) = "x360_tile_title_" + tileName(key)

    /** The player's picture for the tile [key], or null. */
    fun tileImage(context: Context, key: String): File? =
        tileDir(context).listFiles()?.firstOrNull { it.isFile && it.nameWithoutExtension == tileName(key) }

    /** The player's name for the tile [key], or null. */
    fun tileTitle(context: Context, key: String): String? = prefs(context).getString(titleKey(key), null)?.takeIf { it.isNotBlank() }

    fun setTileTitle(context: Context, key: String, title: String?) {
        prefs(context).edit().apply { if (title.isNullOrBlank()) remove(titleKey(key)) else putString(titleKey(key), title.trim()) }.apply()
        revision++
    }

    suspend fun importTileImage(context: Context, key: String, uri: Uri): Result = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val ext = extension(resolver, uri)?.takeIf { it in IMAGE } ?: "png"
        val dir = tileDir(context).apply { mkdirs() }
        val dest = File(dir, "incoming-${tileName(key)}.$ext")
        val result = copy(resolver, uri, dest, MAX_IMAGE_BYTES)
        if (result == Result.OK) {
            tileImage(context, key)?.delete()
            if (!dest.renameTo(File(dir, "${tileName(key)}.$ext"))) { dest.delete(); return@withContext Result.FAILED }
            revision++
        }
        result
    }

    /** The tile [key] as the dashboard makes it again: its own picture and name. */
    fun clearTile(context: Context, key: String) {
        tileImage(context, key)?.delete()
        prefs(context).edit().remove(titleKey(key)).apply()
        revision++
    }

    // ---------------------------------------------------------------- heroes

    /**
     * A game's hero: a wide picture of its own for the big tiles of home. Kept as
     * heroes/<TITLEID>-<time>.jpg, a new name each time so a replaced picture never shows stale.
     */
    private fun heroDir(context: Context) = File(root(context), "heroes")

    fun hero(context: Context, titleId: String?): File? {
        val id = xendroid.compose.data.CoverStore.normalize(titleId) ?: return null
        return heroDir(context).listFiles()?.filter { it.isFile && it.name.startsWith("$id-") }?.maxByOrNull { it.name }
    }

    /** Makes [jpeg] the hero of [titleId]. Blocking. */
    fun setHero(context: Context, titleId: String?, jpeg: ByteArray): Boolean {
        val id = xendroid.compose.data.CoverStore.normalize(titleId) ?: return false
        val dir = heroDir(context).apply { mkdirs() }
        val tmp = File(dir, "incoming-$id.tmp")
        return try {
            tmp.writeBytes(jpeg)
            val old = hero(context, id)
            val ok = tmp.renameTo(File(dir, "$id-${System.currentTimeMillis()}.jpg"))
            if (ok) { old?.delete(); revision++ }
            ok
        } catch (e: IOException) {
            false
        } finally {
            tmp.delete()
        }
    }

    /** A picture of the player's as the hero of [titleId], made at most [BoxArtScraper.WIDE_SIDE] across. */
    suspend fun importHero(context: Context, titleId: String?, uri: Uri): Result = withContext(Dispatchers.IO) {
        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_IMAGE_BYTES) return@withContext Result.TOO_BIG
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        }.getOrNull() ?: return@withContext Result.FAILED
        val jpeg = xendroid.compose.data.BoxArtScraper.wide(bytes) ?: return@withContext Result.FAILED
        if (setHero(context, titleId, jpeg)) Result.OK else Result.FAILED
    }

    fun clearHero(context: Context, titleId: String?) {
        val id = xendroid.compose.data.CoverStore.normalize(titleId) ?: return
        heroDir(context).listFiles()?.filter { it.name.startsWith("$id-") }?.forEach { it.delete() }
        revision++
    }

    // ---------------------------------------------------------------- SteamGridDB

    /** The player's SteamGridDB API key: encrypted, kept out of every backup ([SecretStore]). */
    private const val SGDB_SECRET = "sgdb_api_key"
    // Where an earlier build kept it in the clear; moved into SecretStore the first time it is read.
    private const val SGDB_OLD_KEY = "sgdb_api_key"

    fun steamGridDbKey(context: Context): String? {
        val old = prefs(context).getString(SGDB_OLD_KEY, null)
        if (old != null) {
            xendroid.compose.data.SecretStore.set(context, SGDB_SECRET, old)
            prefs(context).edit().remove(SGDB_OLD_KEY).apply()
        }
        return xendroid.compose.data.SecretStore.get(context, SGDB_SECRET)?.takeIf { it.isNotBlank() }
    }

    fun setSteamGridDbKey(context: Context, key: String?) {
        xendroid.compose.data.SecretStore.set(context, SGDB_SECRET, key?.trim())
    }

    // ---------------------------------------------------------------- background

    private val BACKGROUND = Regex("background\\.[a-z0-9]+")
    private const val DIM_KEY = "x360_background_dim"

    /** The player's picture behind the dashboard, or null for the built-in grey. */
    fun background(context: Context): File? = root(context).listFiles()?.firstOrNull { it.isFile && BACKGROUND.matches(it.name) }

    /** How much the picture is darkened under the tiles, 0 to 80 (%). */
    fun backgroundDim(context: Context): Int = prefs(context).getInt(DIM_KEY, 45).coerceIn(0, 80)

    fun setBackgroundDim(context: Context, percent: Int) {
        prefs(context).edit().putInt(DIM_KEY, percent.coerceIn(0, 80)).apply()
        revision++
    }

    suspend fun importBackground(context: Context, uri: Uri): Result = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val ext = extension(resolver, uri)?.takeIf { it in IMAGE } ?: "png"
        val dir = root(context).apply { mkdirs() }
        val dest = File(dir, "incoming-background.$ext")
        val result = copy(resolver, uri, dest, MAX_IMAGE_BYTES)
        if (result == Result.OK) {
            background(context)?.delete()
            if (!dest.renameTo(File(dir, "background.$ext"))) { dest.delete(); return@withContext Result.FAILED }
            revision++
        }
        result
    }

    fun clearBackground(context: Context) {
        background(context)?.delete()
        revision++
    }

    // ---------------------------------------------------------------- avatar

    /** Each profile's avatar is a file of its own in here, named by the profile's id (see [X360Players.avatarFileName]). */
    private const val AVATAR_DIR = "avatars"

    /** What this build kept for everyone, before each profile had its own. */
    private const val SHARED_AVATAR = "avatar.glb"

    private fun avatarFile(context: Context, xuid: String?): File? =
        X360Players.avatarFileName(xuid)?.let { File(File(root(context), AVATAR_DIR), it) }

    /** The 3D avatar of profile [xuid] (a .glb, for instance exported from 360sona.com), or null for the plain figure. */
    fun avatar(context: Context, xuid: String?): File? = avatarFile(context, xuid)?.takeIf { it.isFile }

    /** Copies a .glb in as [xuid]'s avatar, if it is a rigged figure the experience can draw. */
    suspend fun importAvatar(context: Context, xuid: String?, uri: Uri): Result = withContext(Dispatchers.IO) {
        val target = avatarFile(context, xuid) ?: return@withContext Result.FAILED
        val dir = root(context).apply { mkdirs() }
        val dest = File(dir, "incoming-avatar.glb")
        val result = copy(context.contentResolver, uri, dest, AvatarGlb.MAX_BYTES)
        if (result != Result.OK) return@withContext result
        // Only a figure that can be drawn takes the place of the one in use.
        val usable = runCatching { AvatarGlb.parse(dest.readBytes()).primitives.isNotEmpty() }.getOrDefault(false)
        if (!usable) { dest.delete(); return@withContext Result.FAILED }
        target.parentFile?.mkdirs()
        target.delete()
        if (!dest.renameTo(target)) { dest.delete(); return@withContext Result.FAILED }
        revision++
        Result.OK
    }

    fun clearAvatar(context: Context, xuid: String?) {
        avatar(context, xuid)?.delete()
        revision++
    }

    /**
     * The avatar this build once kept for everyone becomes [xuid]'s, the profile signed in when it is first looked for
     * (and a backup made before each profile had its own brings it back the same way). It goes to nobody else, and
     * it never replaces an avatar the profile already has. True when something was moved.
     */
    suspend fun adoptSharedAvatar(context: Context, xuid: String?): Boolean = withContext(Dispatchers.IO) {
        val shared = File(root(context), SHARED_AVATAR)
        if (!shared.isFile) return@withContext false
        val target = avatarFile(context, xuid) ?: return@withContext false
        if (target.isFile) return@withContext false
        target.parentFile?.mkdirs()
        val moved = shared.renameTo(target) || runCatching { shared.copyTo(target, overwrite = true); shared.delete() }.getOrDefault(false)
        if (moved) revision++
        moved
    }

    // ---------------------------------------------------------------- backup

    private const val BACKUP_SETTINGS = "settings.json"

    /**
     * Writes everything the player made the experience into one file at [uri]: the startup video,
     * sounds, tile pictures, background, and the experience's settings (style, loudness, tile
     * names, dimming, sounds on or off). Not whether the experience is on.
     */
    suspend fun exportTo(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val out = context.contentResolver.openOutputStream(uri) ?: return@runCatching false
            ZipOutputStream(out.buffered()).use { zip ->
                val settings = JSONObject()
                for ((k, v) in prefs(context).all) {
                    if (!k.startsWith("x360_") || k == X360ExperienceStore.KEY) continue
                    when (v) {
                        is Boolean -> settings.put(k, JSONObject().put("b", v))
                        is Int -> settings.put(k, JSONObject().put("i", v))
                        is String -> settings.put(k, JSONObject().put("s", v))
                    }
                }
                zip.putNextEntry(ZipEntry(BACKUP_SETTINGS))
                zip.write(settings.toString(2).toByteArray())
                zip.closeEntry()
                val base = root(context)
                base.walkTopDown().filter { it.isFile && !it.name.endsWith(".tmp") && !it.name.startsWith("incoming") }.forEach { f ->
                    zip.putNextEntry(ZipEntry("files/" + f.relativeTo(base).invariantSeparatorsPath))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
            true
        }.getOrDefault(false)
    }

    /** Replaces the player's files and the experience's settings with a file [exportTo] wrote. */
    suspend fun importFrom(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val base = root(context)
        val staging = File(context.filesDir, "x360-custom.new").apply { deleteRecursively(); mkdirs() }
        var settings: JSONObject? = null
        val ok = runCatching {
            val input = context.contentResolver.openInputStream(uri) ?: return@runCatching false
            ZipInputStream(input.buffered()).use { zip ->
                var total = 0L
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    if (entry.name == BACKUP_SETTINGS) {
                        settings = JSONObject(zip.readBytes().decodeToString())
                        continue
                    }
                    if (!entry.name.startsWith("files/")) continue
                    val dest = File(staging, entry.name.removePrefix("files/"))
                    // Nothing may land outside the folder ("../" in a name).
                    if (!dest.canonicalPath.startsWith(staging.canonicalPath + File.separator)) continue
                    dest.parentFile?.mkdirs()
                    dest.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = zip.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_VIDEO_BYTES + 200L * MAX_SOUND_BYTES) error("too large")
                            out.write(buf, 0, n)
                        }
                    }
                }
            }
            settings != null
        }.getOrDefault(false)
        if (!ok) {
            staging.deleteRecursively()
            return@withContext false
        }
        base.deleteRecursively()
        if (!staging.renameTo(base)) {
            staging.deleteRecursively()
            return@withContext false
        }
        val edit = prefs(context).edit()
        for (k in prefs(context).all.keys) if (k.startsWith("x360_") && k != X360ExperienceStore.KEY) edit.remove(k)
        settings?.let { json ->
            for (k in json.keys()) {
                if (!k.startsWith("x360_") || k == X360ExperienceStore.KEY) continue
                val v = json.optJSONObject(k) ?: continue
                when {
                    v.has("b") -> edit.putBoolean(k, v.getBoolean("b"))
                    v.has("i") -> edit.putInt(k, v.getInt("i"))
                    v.has("s") -> edit.putString(k, v.getString("s"))
                }
            }
        }
        edit.apply()
        revision++
        true
    }

    // ---------------------------------------------------------------- files

    private fun extension(resolver: ContentResolver, uri: Uri): String? {
        val name = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
        name?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.isNotEmpty() }?.let { return it }
        return resolver.getType(uri)?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
    }

    /** Copies [uri] to [dest] through a temporary file, refusing anything over [limit] bytes. */
    private fun copy(resolver: ContentResolver, uri: Uri, dest: File, limit: Long): Result {
        val tmp = File(dest.parentFile, dest.name + ".tmp")
        return try {
            val input = resolver.openInputStream(uri) ?: return Result.FAILED
            var total = 0L
            input.use { inp ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > limit) return Result.TOO_BIG
                        out.write(buf, 0, n)
                    }
                }
            }
            if (total == 0L || !tmp.renameTo(dest)) Result.FAILED else Result.OK
        } catch (e: IOException) {
            Result.FAILED
        } catch (e: SecurityException) {
            Result.FAILED
        } finally {
            tmp.delete()
        }
    }
}
