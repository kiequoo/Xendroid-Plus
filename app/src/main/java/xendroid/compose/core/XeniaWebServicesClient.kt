package xendroid.compose.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * OkHttp 4.12 client querying `GET /v1/sessions` on the configured Xenia-WebServices
 * (`Live|api_address`) server with TTL caching and graceful offline fallback.
 */
class XeniaWebServicesClient(
    private val client: OkHttpClient = defaultClient(),
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val cacheTtlMs: Long = DEFAULT_CACHE_TTL_MS,
) {
    data class LiveSessionInfo(
        val sessionId: String,
        val mediaId: String,
        val version: String,
        val hostGamertag: String,
        val players: Int,
        val total: Int,
        val hostPresence: String = "",
        val playerGamertags: List<String> = emptyList(),
    )

    data class WhoamiResult(
        val address: String,
        val rttMs: Int,
    )

    data class LiveTitleSessions(
        val titleId: String,
        val name: String,
        val sessions: List<LiveSessionInfo>,
    ) {
        val lobbyCount: Int get() = sessions.size
        val activePlayers: Int get() = sessions.sumOf { it.players }
    }

    data class TitleLiveStats(
        val titleId: String,
        val lobbyCount: Int,
        val playerCount: Int,
    )

    private data class CachedEntry(
        val fetchedAtMs: Long,
        val titles: List<LiveTitleSessions>,
    )

    private val cache = ConcurrentHashMap<String, CachedEntry>()

    suspend fun fetchSessions(
        apiAddress: String = SystemLink.DEFAULT_API_ADDRESS,
        forceRefresh: Boolean = false,
    ): Result<List<LiveTitleSessions>> = withContext(Dispatchers.IO) {
        val base = normalizeBaseUrl(apiAddress)
        val now = clockMs()
        if (!forceRefresh) {
            val hit = cache[base]
            if (hit != null && now - hit.fetchedAtMs <= cacheTtlMs) {
                return@withContext Result.success(hit.titles)
            }
        }
        runCatching {
            val httpUrl = base.toHttpUrlOrNull()
                ?.newBuilder()
                ?.addPathSegment("v1")
                ?.addPathSegment("sessions")
                ?.build()
                ?: throw IllegalArgumentException("Invalid API server URL: $apiAddress")
            val req = Request.Builder()
                .url(httpUrl)
                .header("Accept", "application/json")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IOException("HTTP ${resp.code}")
                }
                val parsed = parseSessionsResponse(body)
                cache[base] = CachedEntry(clockMs(), parsed)
                parsed
            }
        }
    }

    suspend fun fetchTitleStats(
        apiAddress: String = SystemLink.DEFAULT_API_ADDRESS,
        forceRefresh: Boolean = false,
    ): Map<String, TitleLiveStats> =
        fetchSessions(apiAddress, forceRefresh)
            .getOrDefault(emptyList())
            .associate { title ->
                val tid = title.titleId.uppercase()
                tid to TitleLiveStats(
                    titleId = tid,
                    lobbyCount = title.lobbyCount,
                    playerCount = title.activePlayers,
                )
            }

    suspend fun testConnection(
        apiAddress: String = SystemLink.DEFAULT_API_ADDRESS,
    ): Result<WhoamiResult> = withContext(Dispatchers.IO) {
        val base = normalizeBaseUrl(apiAddress)
        runCatching {
            val httpUrl = base.toHttpUrlOrNull()
                ?.newBuilder()
                ?.addPathSegment("v1")
                ?.addPathSegment("whoami")
                ?.build()
                ?: throw IllegalArgumentException("Invalid API server URL: $apiAddress")
            val req = Request.Builder()
                .url(httpUrl)
                .header("Accept", "application/json")
                .get()
                .build()
            val t0 = System.nanoTime()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                val rttMs = ((System.nanoTime() - t0) / 1_000_000L).toInt().coerceAtLeast(1)
                if (!resp.isSuccessful) {
                    throw IOException("HTTP ${resp.code}")
                }
                val address = runCatching {
                    cleanGuestText(Json.parseToJsonElement(body).jsonObject.jStr("address"))
                }.getOrDefault("")
                if (address.isBlank()) {
                    throw IOException("Unexpected /v1/whoami response")
                }
                WhoamiResult(address = address, rttMs = rttMs)
            }
        }
    }

    fun clearCache() {
        cache.clear()
    }

    companion object {
        const val DEFAULT_CACHE_TTL_MS = 25_000L

        private val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(6, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .build()
        }

        fun defaultClient(): OkHttpClient = sharedClient

        internal fun normalizeBaseUrl(raw: String): String {
            val trimmed = raw.trim().trim('"').trim()
            val chosen = if (trimmed.isEmpty()) SystemLink.DEFAULT_API_ADDRESS else trimmed
            return chosen.trimEnd('/') + "/"
        }

        internal fun parseSessionsResponse(rawJson: String): List<LiveTitleSessions> {
            val trimmed = rawJson.trim()
            if (trimmed.isEmpty()) return emptyList()
            val elem = runCatching { Json.parseToJsonElement(trimmed) }.getOrNull() ?: return emptyList()
            val titlesArray: JsonArray = when (elem) {
                is JsonArray -> elem
                is JsonObject -> elem.jArr("Titles")
                    ?: elem.jArr("titles")
                    ?: elem.jArr("sessions")
                    ?: elem.jArr("Sessions")
                    ?: return emptyList()
                else -> return emptyList()
            }

            // Two possible shapes: array of titles (each containing `sessions`/`Sessions`),
            // or a flat array of sessions grouped by `titleId`.
            val out = mutableListOf<LiveTitleSessions>()
            val flatByTitle = LinkedHashMap<String, MutableList<LiveSessionInfo>>()
            val flatNames = LinkedHashMap<String, String>()

            for (rawItem in titlesArray) {
                val item = rawItem as? JsonObject ?: continue
                val titleId = item.jStr("titleId")
                    .ifBlank { item.jStr("titleID") }
                    .ifBlank { item.jStr("id") }
                    .trim()
                    .uppercase()
                if (titleId.isBlank()) continue
                val titleName = item.jStr("name")
                    .ifBlank { item.jStr("title") }
                    .ifBlank { item.jStr("gameName") }
                    .ifBlank { titleId }

                val nestedSessions = item.jArr("sessions") ?: item.jArr("Sessions")
                if (nestedSessions != null) {
                    val sessions = nestedSessions.mapNotNull { (it as? JsonObject)?.let(::parseSessionObject) }
                    if (sessions.isNotEmpty()) {
                        out += LiveTitleSessions(titleId, titleName, sessions)
                    }
                } else {
                    flatNames.putIfAbsent(titleId, titleName)
                    flatByTitle.getOrPut(titleId) { mutableListOf() }.add(parseSessionObject(item))
                }
            }

            for ((tid, list) in flatByTitle) {
                out += LiveTitleSessions(tid, flatNames[tid] ?: tid, list)
            }
            return out
        }

        internal fun cleanGuestText(raw: String): String =
            raw.replace("\u0000", "").trim()

        private fun parseSessionObject(obj: JsonObject): LiveSessionInfo {
            val sessionId = obj.jStr("id")
                .ifBlank { obj.jStr("sessionId") }
                .ifBlank { obj.jStr("sessionID") }
                .ifBlank { obj.jStr("host_xuid") }
                .ifBlank { obj.jStr("hostXuid") }
            val mediaId = obj.jStr("mediaId")
                .ifBlank { obj.jStr("mediaID") }
                .ifBlank { obj.jStr("media") }
                .uppercase()
            val version = cleanGuestText(
                obj.jStr("version").ifBlank { obj.jStr("titleVersion") }
            ).ifBlank { "1.0" }
            val hostGamertag = cleanGuestText(
                obj.jStr("host_gamertag")
                    .ifBlank { obj.jStr("hostGamertag") }
                    .ifBlank { obj.jStr("gamertag") }
                    .ifBlank { obj.jStr("host") }
            ).ifBlank { "Xbox 360 Host" }
            val hostPresence = cleanGuestText(
                obj.jStr("host_presence").ifBlank { obj.jStr("hostPresence") }
            )

            val total = when {
                "total" in obj -> obj.jInt("total", 0)
                "publicSlotsCount" in obj -> obj.jInt("publicSlotsCount", 0)
                "maxPublicSlots" in obj -> obj.jInt("maxPublicSlots", 0)
                "maxPlayers" in obj -> obj.jInt("maxPlayers", 0)
                else -> 0
            }.coerceAtLeast(0)

            val playersArray = obj.jArr("players")
            val playerGamertags = playersArray.orEmpty().mapNotNull { elem ->
                when (elem) {
                    is JsonObject -> cleanGuestText(elem.jStr("gamertag")).takeIf { it.isNotEmpty() }
                    is JsonPrimitive -> cleanGuestText(elem.contentOrNull.orEmpty()).takeIf { it.isNotEmpty() }
                    else -> null
                }
            }
            val members = obj.jArr("SessionMembers")
            val players = when {
                playersArray != null -> playersArray.size
                "players" in obj -> obj.jInt("players", 1)
                "filledPublicSlotsCount" in obj -> obj.jInt("filledPublicSlotsCount", 1)
                "filledPublicSlots" in obj -> obj.jInt("filledPublicSlots", 1)
                "playerCount" in obj -> obj.jInt("playerCount", 1)
                "openPublicSlotsCount" in obj && total > 0 -> (total - obj.jInt("openPublicSlotsCount", 0)).coerceAtLeast(1)
                members != null -> members.size.coerceAtLeast(1)
                else -> 1
            }.coerceAtLeast(0)

            return LiveSessionInfo(
                sessionId = sessionId,
                mediaId = mediaId,
                version = version,
                hostGamertag = hostGamertag,
                players = players,
                total = if (total > 0) total else players.coerceAtLeast(1),
                hostPresence = hostPresence,
                playerGamertags = playerGamertags,
            )
        }
    }
}
