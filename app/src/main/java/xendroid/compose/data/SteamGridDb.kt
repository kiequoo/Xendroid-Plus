package xendroid.compose.data

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject

/**
 * SteamGridDB (steamgriddb.com), a library of game art made by its community: box art ("grids",
 * 600 x 900) and wide "heroes" for a game found by its name. Its API needs a key of the player's
 * own, free from their SteamGridDB account (Preferences → API); it is kept on the device only.
 */
object SteamGridDb {
    /** The page where a player gets their API key. */
    const val KEY_PAGE = "https://www.steamgriddb.com/profile/preferences/api"
    private const val API = "https://www.steamgriddb.com/api/v2"
    private const val MAX = 30

    enum class Kind { GRID, HERO }

    /** The key was refused (wrong, or taken back). */
    class BadKey : Exception("SteamGridDB refused the API key")

    /** Pictures of [kind] for the game called [name], best scored first. Blocking. */
    fun find(key: String, name: String, kind: Kind): List<BoxArtScraper.Candidate> {
        val id = search(key, name) ?: return emptyList()
        val url = when (kind) {
            Kind.GRID -> "$API/grids/game/$id?dimensions=600x900,342x482,660x930&types=static&nsfw=false&humor=false"
            Kind.HERO -> "$API/heroes/game/$id?types=static&nsfw=false&humor=false"
        }
        val data = json(key, url)?.optJSONArray("data") ?: return emptyList()
        return (0 until data.length()).mapNotNull { data.optJSONObject(it) }.mapNotNull { a ->
            val full = a.optString("url").takeIf { it.startsWith("https://") } ?: return@mapNotNull null
            BoxArtScraper.Candidate(
                url = full,
                source = BoxArtScraper.Source.STEAMGRIDDB,
                rating = a.optInt("score", 0),
                thumb = a.optString("thumb").takeIf { it.startsWith("https://") } ?: full,
                size = if (a.has("width")) "${a.optInt("width")} x ${a.optInt("height")}" else null,
            )
        }.take(MAX)
    }

    /** SteamGridDB's id of the game best matching [name], or null. */
    private fun search(key: String, name: String): Int? {
        val term = clean(name).ifBlank { return null }
        val url = "$API/search/autocomplete".toHttpUrl().newBuilder().addPathSegment(term).build().toString()
        val data = json(key, url)?.optJSONArray("data") ?: return null
        return data.optJSONObject(0)?.optInt("id")?.takeIf { it > 0 }
    }

    /** A game's name without what dumps add to it: (USA), [!], disc numbers and the like. */
    internal fun clean(name: String): String = name
        .replace(Regex("""[(\[][^)\]]*[)\]]"""), " ")
        .replace(Regex("""(?i)\b(disc|disk)\s*\d+\b"""), " ")
        .replace(Regex("""[_]+"""), " ")
        .replace(Regex("""\s+"""), " ").trim()

    private fun json(key: String, url: String): JSONObject? {
        val request = Request.Builder().url(url)
            .header("User-Agent", BoxArtScraper.USER_AGENT)
            .header("Authorization", "Bearer $key").build()
        BoxArtScraper.client.newCall(request).execute().use { r ->
            if (r.code == 401 || r.code == 403) throw BadKey()
            if (!r.isSuccessful) return null
            val text = r.body?.string() ?: return null
            return runCatching { JSONObject(text) }.getOrNull()?.takeIf { it.optBoolean("success") }
        }
    }
}
