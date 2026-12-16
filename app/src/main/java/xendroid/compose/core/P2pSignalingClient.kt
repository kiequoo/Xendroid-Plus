package xendroid.compose.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * OkHttp 4.12 HTTPS client for the optional Cloudflare Worker P2P signaling server.
 * Exchanges SDP/ICE invite tokens only; zero gameplay traffic ever touches this client.
 */
class P2pSignalingClient(
    private val client: OkHttpClient = defaultClient(),
) {
    data class PeerSummary(
        val peerId: String,
        val virtualIp: String,
        val mac: String,
        val titleId: String,
        val natType: String,
        val hasIpv6: Boolean,
    )

    data class SignalMessage(
        val seq: Long,
        val from: String,
        val to: String,
        val kind: String,
        val sdp: String,
    )

    data class CreateRoomResult(
        val room: String,
        val peerId: String,
        val virtualIp: String,
        val token: String,
        val stunServers: List<String>,
        val ttlSec: Int,
    )

    data class JoinRoomResult(
        val peerId: String,
        val virtualIp: String,
        val token: String,
        val peers: List<PeerSummary>,
    )

    data class PollResult(
        val seq: Long,
        val peers: List<PeerSummary>,
        val signals: List<SignalMessage>,
    )

    suspend fun createRoom(
        baseUrl: String,
        mac: String,
        titleId: String?,
        natType: String,
        hasIpv6: Boolean,
    ): Result<CreateRoomResult> = withContext(Dispatchers.IO) {
        runCatching {
            val url = buildUrl(baseUrl, listOf("v1", "rooms"))
            val body = buildJsonObject {
                put("mac", mac)
                put("titleId", titleId.orEmpty())
                put("natType", natType)
                put("hasIpv6", hasIpv6)
            }.toString().toRequestBody(JSON_MEDIA_TYPE)
            val req = Request.Builder().url(url).post(body).build()
            executeJson(req) { json -> parseCreateRoomJson(json) }
        }
    }

    suspend fun joinRoom(
        baseUrl: String,
        roomCode: String,
        mac: String,
        titleId: String?,
        natType: String,
        hasIpv6: Boolean,
    ): Result<JoinRoomResult> = withContext(Dispatchers.IO) {
        runCatching {
            val normRoom = SystemLink.normalizeRoomCode(roomCode)
            require(normRoom.length in 4..8) { "Invalid room code" }
            val url = buildUrl(baseUrl, listOf("v1", "rooms", normRoom, "join"))
            val body = buildJsonObject {
                put("mac", mac)
                put("titleId", titleId.orEmpty())
                put("natType", natType)
                put("hasIpv6", hasIpv6)
            }.toString().toRequestBody(JSON_MEDIA_TYPE)
            val req = Request.Builder().url(url).post(body).build()
            executeJson(req) { json -> parseJoinRoomJson(json) }
        }
    }

    suspend fun sendSignal(
        baseUrl: String,
        roomCode: String,
        token: String,
        to: String,
        kind: String,
        sdp: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val normRoom = SystemLink.normalizeRoomCode(roomCode)
            val url = buildUrl(baseUrl, listOf("v1", "rooms", normRoom, "signal"))
            val body = buildJsonObject {
                put("to", to)
                put("kind", kind)
                put("sdp", sdp)
            }.toString().toRequestBody(JSON_MEDIA_TYPE)
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .post(body)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("HTTP ${resp.code}: ${resp.body?.string().orEmpty()}")
                }
            }
        }
    }

    suspend fun poll(
        baseUrl: String,
        roomCode: String,
        token: String,
        since: Long,
    ): Result<PollResult> = withContext(Dispatchers.IO) {
        runCatching {
            val normRoom = SystemLink.normalizeRoomCode(roomCode)
            val base = buildUrl(baseUrl, listOf("v1", "rooms", normRoom, "poll"))
            val url = base.newBuilder().addQueryParameter("since", since.coerceAtLeast(0).toString()).build()
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            executeJson(req) { json -> parsePollJson(json) }
        }
    }

    suspend fun leaveRoom(
        baseUrl: String,
        roomCode: String,
        token: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val normRoom = SystemLink.normalizeRoomCode(roomCode)
            val url = buildUrl(baseUrl, listOf("v1", "rooms", normRoom, "leave"))
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .delete()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 404) {
                    throw IOException("HTTP ${resp.code}")
                }
            }
        }
    }

    private fun <T> executeJson(req: Request, parser: (String) -> T): T {
        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val msg = runCatching {
                    Json.parseToJsonElement(raw).jsonObject.jStr("message").ifBlank { raw }
                }.getOrDefault(raw)
                throw IOException("HTTP ${resp.code}: $msg")
            }
            return parser(raw)
        }
    }

    private fun buildUrl(baseUrl: String, segments: List<String>) =
        baseUrl.trim().trimEnd('/').toHttpUrlOrNull()
            ?.newBuilder()
            ?.apply { segments.forEach { addPathSegment(it) } }
            ?.build()
            ?: throw IllegalArgumentException("Invalid signaling server URL")

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .writeTimeout(8, TimeUnit.SECONDS)
                .build()
        }

        fun defaultClient(): OkHttpClient = sharedClient

        internal fun parseCreateRoomJson(raw: String): CreateRoomResult {
            val obj = Json.parseToJsonElement(raw).jsonObject
            val stuns = obj.jArr("stunServers")
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { s -> s.isNotBlank() } }
                .orEmpty()
            val room = obj.jStr("room")
            val peerId = obj.jStr("peerId")
            val virtualIp = obj.jStr("virtualIp")
            val token = obj.jStr("token")
            require(room.isNotEmpty() && peerId.isNotEmpty() && token.isNotEmpty()) {
                "Malformed room response"
            }
            return CreateRoomResult(
                room = room,
                peerId = peerId,
                virtualIp = virtualIp,
                token = token,
                stunServers = stuns,
                ttlSec = obj.jInt("ttlSec", 300),
            )
        }

        internal fun parseJoinRoomJson(raw: String): JoinRoomResult {
            val obj = Json.parseToJsonElement(raw).jsonObject
            val peerId = obj.jStr("peerId")
            val token = obj.jStr("token")
            require(peerId.isNotEmpty() && token.isNotEmpty()) { "Malformed join response" }
            return JoinRoomResult(
                peerId = peerId,
                virtualIp = obj.jStr("virtualIp"),
                token = token,
                peers = parsePeers(obj),
            )
        }

        internal fun parsePollJson(raw: String): PollResult {
            val obj = Json.parseToJsonElement(raw).jsonObject
            val signals = obj.jArr("signals").orEmpty().mapNotNull { elem ->
                val s = elem as? JsonObject ?: return@mapNotNull null
                SignalMessage(
                    seq = s.jLong("seq", 0L),
                    from = s.jStr("from"),
                    to = s.jStr("to"),
                    kind = s.jStr("kind"),
                    sdp = s.jStr("sdp"),
                )
            }
            return PollResult(
                seq = obj.jLong("seq", 0L),
                peers = parsePeers(obj),
                signals = signals,
            )
        }

        private fun parsePeers(obj: JsonObject): List<PeerSummary> =
            obj.jArr("peers").orEmpty().mapNotNull { elem ->
                val p = elem as? JsonObject ?: return@mapNotNull null
                PeerSummary(
                    peerId = p.jStr("peerId"),
                    virtualIp = p.jStr("virtualIp"),
                    mac = p.jStr("mac"),
                    titleId = p.jStr("titleId"),
                    natType = p.jStr("natType", "unknown"),
                    hasIpv6 = p.jBool("hasIpv6", false),
                )
            }
    }
}
