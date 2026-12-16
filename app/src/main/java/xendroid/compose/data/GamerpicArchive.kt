package xendroid.compose.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * The gamerpic archive at xboxgamer.pics: every Xbox 360 gamerpic, by game, for choosing a profile's picture
 * (Profiles, "browse gamerpics online"). The pictures belong to Microsoft and the games' publishers, so none is
 * bundled with the app or kept in this repository: they are fetched here, one at a time, when the player picks one,
 * and kept in the app's cache only.
 *
 * The site's own JSON feeds are used, not its pages: `/api/popular` (the hundred most liked) and `/api/titles?page=N`
 * (twenty games a page, with the id of every gamerpic they have). The whole list is about 3.5 MB over 95 pages, so it is
 * read once, a page at a time with a pause between, and the result is kept for a week ([loadIndex]); the pictures
 * themselves are 64 x 64 PNGs of a few KB each. Nothing is asked of the site until the player opens the browser.
 *
 * Ids come from the site, and they end up in addresses and file names, so only plain hex is ever accepted ([Pic]).
 */
object GamerpicArchive {
    const val SITE = "https://xboxgamer.pics"
    private const val ASSETS = "https://assets.xboxgamer.pics/titles"

    /** The User-Agent the archive is asked with (the same as the box art's). */
    const val USER_AGENT = BoxArtScraper.USER_AGENT

    private const val MAX_LIST_BYTES = 4L * 1024 * 1024
    private const val MAX_PIC_BYTES = 512L * 1024
    private const val MAX_PAGES = 400

    /** How long the list of games is kept before it is read again. */
    private const val INDEX_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

    /** The pause between two pages of the list, so the site is never hurried. */
    private const val PAGE_PAUSE_MS = 150L
    private const val RETRY_PAUSE_MS = 1500L

    private val HEX = Regex("^[0-9a-f]{1,8}$")

    /** One gamerpic: the game's id and its own, both lower-case hex (they become part of an address and a file name). */
    data class Pic(val titleId: String, val imageId: String) {
        init {
            require(HEX.matches(titleId) && HEX.matches(imageId)) { "not a gamerpic id" }
        }

        /** "584109a8-2000d": how the site names it, and the file name it is kept under here. */
        val key: String get() = "$titleId-$imageId"
        val url: String get() = "$ASSETS/$titleId/$imageId.png"
    }

    /** A game (or a disc, a magazine...) and the ids of its gamerpics. */
    data class Title(val id: String, val name: String, val type: String, val imageIds: List<String>) {
        val count: Int get() = imageIds.size

        /** The game's own tile, as the site lists it. */
        val tileUrl: String get() = "$ASSETS/$id/8000.png"

        fun pics(): List<Pic> = imageIds.map { Pic(id, it) }
    }

    /** One page of the list of games: [page] of [pages]. */
    class Page(val titles: List<Title>, val page: Int, val pages: Int)

    /** A gamerpic from its site id ("584109A8-2000D"), or null if it is not one. */
    fun picOf(key: String?): Pic? {
        val parts = key?.trim()?.lowercase()?.split('-') ?: return null
        if (parts.size != 2 || !HEX.matches(parts[0]) || !HEX.matches(parts[1])) return null
        return Pic(parts[0], parts[1])
    }

    /** One page of `/api/titles`; a game or picture with an unusable id is left out, and null is a page that is not one. */
    fun parsePage(text: String): Page? {
        return try {
            val root = Json.parseToJsonElement(text).jsonObject
            val titles = root["titles"]?.jsonArray?.mapNotNull { e ->
                val o = e.jsonObject
                val id = o["id"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase()?.takeIf { HEX.matches(it) } ?: return@mapNotNull null
                val ids = o["gamerpics"]?.jsonArray?.mapNotNull { g ->
                    picOf(g.jsonObject["id"]?.jsonPrimitive?.contentOrNull)?.takeIf { it.titleId == id }?.imageId
                }.orEmpty().distinct()
                if (ids.isEmpty()) return@mapNotNull null
                val name = o["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { id.uppercase() }
                Title(id, name, o["type"]?.jsonPrimitive?.contentOrNull.orEmpty(), ids)
            } ?: return null
            Page(titles, root["page"]?.jsonPrimitive?.intOrNull ?: 1, root["pages"]?.jsonPrimitive?.intOrNull ?: 1)
        } catch (e: Exception) {
            null
        }
    }

    /** `/api/popular`: the most liked gamerpics, most liked first. */
    fun parsePopular(text: String): List<Pic> {
        return try {
            Json.parseToJsonElement(text).jsonArray
                .mapNotNull { picOf(it.jsonObject["id"]?.jsonPrimitive?.contentOrNull) }
                .distinctBy { it.key }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** The games whose names have every word of [query] in them (any case), in the order given; all of them for no query. */
    fun search(titles: List<Title>, query: String): List<Title> {
        val words = query.lowercase().split(' ', '\t').filter { it.isNotBlank() }
        if (words.isEmpty()) return titles
        return titles.filter { t ->
            val name = t.name.lowercase()
            words.all { name.contains(it) }
        }
    }

    /** The list of games as kept on disk, with the time it was read. */
    fun encodeIndex(titles: List<Title>, fetchedAt: Long): String = buildJsonObject {
        put("fetched", fetchedAt)
        put("titles", buildJsonArray {
            titles.forEach { t ->
                add(buildJsonObject {
                    put("i", t.id)
                    put("n", t.name)
                    put("t", t.type)
                    put("p", t.imageIds.joinToString(","))
                })
            }
        })
    }.toString()

    /** What [encodeIndex] wrote (the time it was read, the games), or null if [text] is not that. */
    fun decodeIndex(text: String): Pair<Long, List<Title>>? {
        return try {
            val root = Json.parseToJsonElement(text).jsonObject
            val fetched = root["fetched"]?.jsonPrimitive?.longOrNull ?: return null
            val titles = root["titles"]?.jsonArray?.mapNotNull { e ->
                val o = e.jsonObject
                val id = o["i"]?.jsonPrimitive?.contentOrNull?.takeIf { HEX.matches(it) } ?: return@mapNotNull null
                val ids = o["p"]?.jsonPrimitive?.contentOrNull.orEmpty().split(',').filter { HEX.matches(it) }
                if (ids.isEmpty()) return@mapNotNull null
                Title(id, o["n"]?.jsonPrimitive?.contentOrNull ?: id, o["t"]?.jsonPrimitive?.contentOrNull.orEmpty(), ids)
            } ?: return null
            fetched to titles
        } catch (e: Exception) {
            null
        }
    }

    // The network. Each call is one request (or one pass over the pages), and asks for nothing the player did not open.

    /** The most liked gamerpics, or none if the archive cannot be reached. */
    suspend fun popular(): List<Pic> = withContext(Dispatchers.IO) {
        fetch("$SITE/api/popular", MAX_LIST_BYTES)?.let { parsePopular(it.decodeToString()) }.orEmpty()
    }

    /** Page [n] of the list of games, or null. */
    suspend fun page(n: Int): Page? = withContext(Dispatchers.IO) {
        fetch("$SITE/api/titles?page=$n", MAX_LIST_BYTES)?.let { parsePage(it.decodeToString()) }
    }

    /**
     * Every game in the archive. Kept in [cache] for a week; else read page by page (each call to [onProgress] has
     * everything so far and how many pages are done of how many), and kept at the end. False if a page could not be
     * read twice over: [onProgress] has had what came before it.
     */
    suspend fun loadIndex(
        cache: File,
        now: () -> Long = System::currentTimeMillis,
        onProgress: (titles: List<Title>, done: Int, total: Int) -> Unit,
    ): Boolean {
        val kept = withContext(Dispatchers.IO) { readIndex(cache, now()) }
        if (kept != null) {
            onProgress(kept, 1, 1)
            return true
        }
        val all = ArrayList<Title>()
        var pages = 1
        var n = 1
        while (n <= pages) {
            currentCoroutineContext().ensureActive()
            val got = page(n) ?: run { delay(RETRY_PAUSE_MS); page(n) } ?: return false
            pages = got.pages.coerceIn(1, MAX_PAGES)
            all.addAll(got.titles)
            onProgress(all.toList(), n, pages)
            n++
            if (n <= pages) delay(PAGE_PAUSE_MS)
        }
        withContext(Dispatchers.IO) { writeIndex(cache, all, now()) }
        return true
    }

    /** [pic] as a PNG file in [dir] (kept there once fetched), or null if it could not be had. */
    suspend fun download(pic: Pic, dir: File): File? = withContext(Dispatchers.IO) {
        val file = File(dir, "${pic.key}.png")
        if (file.isFile && file.length() > 0) return@withContext file
        val bytes = fetch(pic.url, MAX_PIC_BYTES)?.takeIf { isPng(it) } ?: return@withContext null
        try {
            dir.mkdirs()
            val part = File(dir, "${pic.key}.part")
            part.writeBytes(bytes)
            if (part.renameTo(file)) file else { part.delete(); null }
        } catch (e: IOException) {
            null
        }
    }

    private fun readIndex(file: File, now: Long): List<Title>? {
        if (!file.isFile) return null
        val text = try { file.readText() } catch (e: IOException) { return null }
        val (fetched, titles) = decodeIndex(text) ?: return null
        return titles.takeIf { it.isNotEmpty() && (now - fetched) in 0L..INDEX_MAX_AGE_MS }
    }

    private fun writeIndex(file: File, titles: List<Title>, now: Long) {
        try {
            file.parentFile?.mkdirs()
            val part = File(file.path + ".part")
            part.writeText(encodeIndex(titles, now))
            if (!part.renameTo(file)) part.delete()
        } catch (e: IOException) {
            // Not kept: it is read again next time.
        }
    }

    private fun isPng(bytes: ByteArray): Boolean =
        bytes.size > 8 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() && bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte()

    private fun fetch(url: String, limit: Long): ByteArray? {
        return try {
            val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
            BoxArtScraper.client.newCall(request).execute().use { r ->
                val body = r.body
                if (!r.isSuccessful || body == null || body.contentLength() > limit) null
                else body.byteStream().use { readBounded(it, limit) }
            }
        } catch (e: IOException) {
            null
        }
    }

    private fun readBounded(input: InputStream, limit: Long): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > limit) return null
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }
}
