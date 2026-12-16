package xendroid.compose.data

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit

/**
 * Finds a game's box art online by its Title ID, for the cover of its tile. [candidates] lists
 * what there is, for the player to pick from (the Xbox 360 Experience's "find box art online"):
 * every cover XboxUnity's library (the one Aurora uses) has for it, official and best rated first.
 *
 * [find] takes the first that downloads ("find box art for all games").
 *
 * XboxUnity keeps whole case wraps (back, spine, front side by side); [frontCover] keeps the front.
 * Nothing is downloaded unless the player asks for it; the result goes to [CoverStore] as the
 * game's own chosen cover, which they can drop again ("use the game's own icon").
 */
object BoxArtScraper {
    private const val MAX_BYTES = 12L * 1024 * 1024
    private const val MAX_CANDIDATES = 24
    /** The longest side a hero is kept at. */
    const val WIDE_SIDE = 1280
    /** An Xbox 360 case front: 129 x 183 mm. */
    private const val FRONT_RATIO = 129f / 183f

    internal val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    /** Where a picture comes from. */
    enum class Source { STEAMGRIDDB, UNITY }

    /**
     * One picture to pick from: [url] is the full picture (a cover is often a whole case wrap; see
     * [frontCover]), [thumb] a smaller one to show while picking.
     */
    data class Candidate(
        val url: String,
        val source: Source,
        val official: Boolean = false,
        val rating: Int? = null,
        val thumb: String = url,
        val size: String? = null,
    )

    /** The User-Agent the covers are asked for with (thumbnails too). */
    const val USER_AGENT = "Xendroid+"

    /**
     * Every cover of [titleId] (8 hex digits) XboxUnity lists, official and best rated first.
     * Blocking; only the list is downloaded (the pictures are loaded by whoever shows them).
     */
    fun candidates(titleId: String): List<Candidate> = unity(titleId.uppercase())

    /** A wide picture (a hero) as JPEG bytes, at most [WIDE_SIDE] across, or null. Blocking. */
    fun downloadWide(url: String): ByteArray? = get(url)?.takeIf { isImage(it) }?.let { wide(it) }

    /** [bytes] (any picture) as JPEG at most [WIDE_SIDE] across, or null. */
    fun wide(bytes: ByteArray): ByteArray? {
        return runCatching {
            val full = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
                CoverPolicy.validate(info.size.width, info.size.height)
                val scale = minOf(1f, WIDE_SIDE.toFloat() / maxOf(info.size.width, info.size.height))
                decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            try {
                val out = ByteArrayOutputStream()
                check(full.compress(Bitmap.CompressFormat.JPEG, 90, out))
                out.toByteArray()
            } finally { full.recycle() }
        }.getOrNull()
    }

    /** How wide a hero cut from a cover is: a little wider than square. */
    const val BAND_RATIO = 1.15f

    /**
     * The top of an image's front, a little wider than square, for a hero made from a cover
     * (XboxUnity's covers are box pictures, not wide art): the title and the
     * art under it, the foot of the box left out. A picture already that wide is kept whole.
     */
    fun bandOf(image: Bitmap): Bitmap {
        val front = frontOf(image)
        if (front.width >= front.height * BAND_RATIO) return front
        val h = (front.width / BAND_RATIO).toInt().coerceIn(1, front.height)
        val band = Bitmap.createBitmap(front, 0, 0, front.width, h)
        if (front !== image && front !== band) front.recycle()
        return band
    }

    /** A hero cut from the cover at [url] (see [bandOf]), as JPEG bytes, or null. Blocking. */
    fun downloadBand(url: String): ByteArray? {
        val bytes = get(url)?.takeIf { isImage(it) } ?: return null
        return runCatching {
            val full = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
                CoverPolicy.validate(info.size.width, info.size.height)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            val band = bandOf(full)
            try {
                val out = ByteArrayOutputStream()
                check(band.compress(Bitmap.CompressFormat.JPEG, 90, out))
                out.toByteArray()
            } finally {
                if (band !== full) band.recycle()
                full.recycle()
            }
        }.getOrNull()
    }

    /** The front of [candidate] as PNG bytes ready for [CoverStore.setCustom], or null. Blocking. */
    fun download(candidate: Candidate): ByteArray? =
        get(candidate.url)?.takeIf { isImage(it) }?.let { runCatching { frontCover(it) }.getOrNull() }

    /** The first of [titleId]'s covers that downloads, as PNG bytes, or null. Blocking. */
    fun find(titleId: String): ByteArray? {
        // XboxUnity's first few: official and best rated first (some are gone or not a picture).
        return candidates(titleId).take(8).firstNotNullOfOrNull { download(it) }
    }

    /**
     * [url]'s body, or null. [minBytes] drops a body too small to be a picture (an error page); the list of covers
     * of a game with only one or two is smaller than that and asks for none.
     */
    internal fun get(url: String, auth: String? = null, minBytes: Int = 512): ByteArray? = runCatching {
        client.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT)
            .apply { if (auth != null) header("Authorization", "Bearer $auth") }.build()).execute().use { r ->
            if (!r.isSuccessful) return@use null
            val body = r.body ?: return@use null
            if (body.contentLength() > MAX_BYTES) return@use null
            body.bytes().takeIf { it.size in minBytes..MAX_BYTES.toInt() }
        }
    }.getOrNull()

    /** XboxUnity's covers of [titleId], official and best rated first; none if the list could not be had. Blocking. */
    fun unity(titleId: String): List<Candidate> = runCatching { unityList(titleId) }.getOrDefault(emptyList())

    /**
     * XboxUnity's covers of [titleId], official and best rated first. Unlike [unity], a list that could not be had (no
     * network, the site refusing, an answer that is not a list) is an [IOException] saying why, so the player is told
     * rather than shown "nothing found". Blocking.
     */
    @Throws(IOException::class)
    fun unityList(titleId: String): List<Candidate> {
        val id = titleId.uppercase()
        val text = client.newCall(Request.Builder().url("https://xboxunity.net/Resources/Lib/CoverInfo.php?titleid=$id")
            .header("User-Agent", USER_AGENT).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val body = r.body ?: throw IOException("empty answer")
            if (body.contentLength() > MAX_BYTES) throw IOException("answer too big")
            body.string()
        }
        val covers = try { JSONObject(text).optJSONArray("Covers") } catch (e: JSONException) { throw IOException("not a cover list") }
        return covers?.let { coverList(it) } ?: emptyList()
    }

    private fun coverList(covers: JSONArray): List<Candidate> =
        (0 until covers.length()).mapNotNull { covers.optJSONObject(it) }
            .mapNotNull { c ->
                val cid = c.optString("CoverID").takeIf { it.isNotBlank() && it.all(Char::isLetterOrDigit) } ?: return@mapNotNull null
                Candidate(
                    url = "https://xboxunity.net/Resources/Lib/Cover.php?size=large&cid=$cid",
                    source = Source.UNITY,
                    official = c.optString("Official") == "1",
                    rating = c.optString("Rating").toIntOrNull() ?: 0,
                )
            }
            .distinctBy { it.url }
            // The official ones first, then the best rated.
            .sortedWith(compareBy<Candidate>({ !it.official }, { -(it.rating ?: 0) }))
            .take(MAX_CANDIDATES)

    /** The front of a case wrap (wider than tall: its right-hand part), or [image] itself. */
    fun frontOf(image: Bitmap): Bitmap {
        if (image.width <= image.height * 1.1f) return image
        val w = (image.height * FRONT_RATIO).toInt().coerceIn(1, image.width)
        return Bitmap.createBitmap(image, image.width - w, 0, w, image.height)
    }

    /** JPEG, PNG or WebP by their first bytes (a missing picture often comes back as a page). */
    private fun isImage(b: ByteArray): Boolean = b.size > 12 && (
        (b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()) ||
            (b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte()) ||
            (b[0] == 'R'.code.toByte() && b[8] == 'W'.code.toByte())
        )

    /**
     * The box front as a PNG, at most [CoverPolicy.TARGET_SIDE] on its longest side: a case wrap
     * (wider than tall) is cut down to its right-hand part, the front.
     */
    fun frontCover(image: ByteArray): ByteArray {
        val full = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(image))) { decoder, info, _ ->
            CoverPolicy.validate(info.size.width, info.size.height)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val front = frontOf(full)
        val scale = minOf(1f, CoverPolicy.TARGET_SIDE.toFloat() / maxOf(front.width, front.height))
        val out = if (scale < 1f) {
            Bitmap.createScaledBitmap(front, (front.width * scale).toInt().coerceAtLeast(1), (front.height * scale).toInt().coerceAtLeast(1), true)
        } else front
        try {
            val bytes = ByteArrayOutputStream()
            check(out.compress(Bitmap.CompressFormat.PNG, 100, bytes)) { "Could not encode the cover" }
            return bytes.toByteArray()
        } finally {
            if (out !== front) out.recycle()
            if (front !== full) front.recycle()
            full.recycle()
        }
    }
}
