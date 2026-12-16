package xendroid.compose.core

import android.app.ActivityManager
import android.content.Context
import androidx.core.content.getSystemService
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File

data class NatProbeResult(
    val natType: String,
    val xboxNat: Int,
    val ipv4Reachable: Boolean,
    val ipv6Reachable: Boolean,
    val rttMs: Int,
    val localV4: String,
    val localV6: String,
    val mappedV4: String,
    val mappedV4Port: Int,
    val mappedV6: String,
    val error: String,
    val upnpStatus: String = "not_searched",
    val upnpAvailable: Boolean = false,
    val upnpDoubleNat: Boolean = false,
    val upnpWanIp: String = "",
    val upnpError: String = "",
)

data class P2pPeerStatus(
    val virtualIp: String,
    val state: String,
    val local: String,
    val remote: String,
    val bytesSent: Long,
    val bytesRecv: Long,
)

data class P2pStatusSnapshot(
    val active: Boolean,
    val role: String,
    val virtualIp: String,
    val portOffset: Int,
    val injectorPort: Int,
    val peers: List<P2pPeerStatus>,
    val lastInvite: String = "",
)

data class NetplayStatusSnapshot(
    val networkEnabled: Boolean,
    val networkMode: Int,
    val initState: String,
    val connected: Boolean,
    val apiAddress: String,
    val onlineIp: String,
    val playerPort: Int,
    val natType: Int,
    val upnpEnabled: Boolean,
    val systemlinkActive: Boolean,
    val p2pActive: Boolean,
    val upnpStatus: String,
)

object NativeNetworkStatus {
    fun parseNatProbe(rawJson: String?): NatProbeResult? {
        if (rawJson.isNullOrBlank()) return null
        return runCatching {
            val obj = Json.parseToJsonElement(rawJson).jsonObject
            NatProbeResult(
                natType = obj.jStr("nat_type", "unknown"),
                xboxNat = obj.jInt("xbox_nat", 2),
                ipv4Reachable = obj.jBool("ipv4_reachable", false),
                ipv6Reachable = obj.jBool("ipv6_reachable", false),
                rttMs = obj.jInt("rtt_ms", 0),
                localV4 = obj.jStr("local_v4"),
                localV6 = obj.jStr("local_v6"),
                mappedV4 = obj.jStr("mapped_v4"),
                mappedV4Port = obj.jInt("mapped_v4_port", 0),
                mappedV6 = obj.jStr("mapped_v6"),
                error = obj.jStr("error"),
                upnpStatus = obj.jStr("upnp_status", "not_searched"),
                upnpAvailable = obj.jBool("upnp_available", false),
                upnpDoubleNat = obj.jBool("upnp_double_nat", false),
                upnpWanIp = obj.jStr("upnp_wan_ip"),
                upnpError = obj.jStr("upnp_error"),
            )
        }.getOrNull()
    }

    fun parseP2pStatus(rawJson: String?): P2pStatusSnapshot? {
        if (rawJson.isNullOrBlank()) return null
        return runCatching {
            val obj = Json.parseToJsonElement(rawJson).jsonObject
            val peers = obj.jArr("peers").orEmpty().mapNotNull { elem ->
                val p = elem as? JsonObject ?: return@mapNotNull null
                P2pPeerStatus(
                    virtualIp = p.jStr("virtual_ip"),
                    state = p.jStr("state", "disconnected"),
                    local = p.jStr("local"),
                    remote = p.jStr("remote"),
                    bytesSent = p.jLong("bytes_sent", 0L),
                    bytesRecv = p.jLong("bytes_recv", 0L),
                )
            }
            P2pStatusSnapshot(
                active = obj.jBool("active", false),
                role = obj.jStr("role", "none"),
                virtualIp = obj.jStr("virtual_ip", "0.0.0.0"),
                portOffset = obj.jInt("port_offset", 0),
                injectorPort = obj.jInt("injector_port", 0),
                peers = peers,
                lastInvite = obj.jStr("last_invite"),
            )
        }.getOrNull()
    }

    fun parseNetplayStatus(rawJson: String?): NetplayStatusSnapshot? {
        if (rawJson.isNullOrBlank()) return null
        return runCatching {
            val obj = Json.parseToJsonElement(rawJson).jsonObject
            val natObj = obj.jObj("nat")
            NetplayStatusSnapshot(
                networkEnabled = obj.jBool("network_enabled", false),
                networkMode = obj.jInt("network_mode", 0),
                initState = obj.jStr("init_state", "pending"),
                connected = obj.jBool("connected", false),
                apiAddress = obj.jStr("api_address"),
                onlineIp = obj.jStr("online_ip", "0.0.0.0"),
                playerPort = obj.jInt("player_port", 0),
                natType = obj.jInt("nat_type", 2),
                upnpEnabled = obj.jBool("upnp_enabled", false),
                systemlinkActive = obj.jBool("systemlink_active", false),
                p2pActive = obj.jBool("p2p_active", false),
                upnpStatus = natObj?.jStr("upnp_status", "idle").orEmpty(),
            )
        }.getOrNull()
    }

    fun formatCompactSummary(p2p: P2pStatusSnapshot?, netplay: NetplayStatusSnapshot?): String? {
        val parts = mutableListOf<String>()
        if (netplay != null && netplay.networkMode == 2) {
            val state = if (netplay.connected) "Online" else netplay.initState
            val natLabel = when (netplay.natType) {
                1 -> "Open"
                2 -> "Moderate"
                else -> "Strict"
            }
            parts += "Xbox Live: $state (NAT $natLabel)"
        }
        if (p2p != null && p2p.active) {
            val connectedCount = p2p.peers.count { it.state.equals("connected", ignoreCase = true) }
            parts += "P2P ${p2p.role}: $connectedCount/${p2p.peers.size} peers (${p2p.virtualIp})"
        } else if (netplay?.systemlinkActive == true) {
            parts += "System Link: Active"
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /**
     * Resolves the invite token to show and persist across `:emu` -> `:main` without letting an
     * older in-flight snapshot resurrect a token after an explicit reset ([clearInvite] = true).
     */
    fun resolveEffectiveInvite(
        overrideInvite: String?,
        clearInvite: Boolean,
        currentStateInvite: String?,
        nativeLastInvite: String?,
    ): String {
        if (clearInvite) return ""
        return overrideInvite?.trim()?.takeIf { it.isNotEmpty() }
            ?: currentStateInvite?.trim()?.takeIf { it.isNotEmpty() }
            ?: nativeLastInvite?.trim()?.takeIf { it.isNotEmpty() }
            ?: ""
    }
}

/**
 * Atomic file bridge sharing live P2P + Netplay + Worker status from the `:emu` process
 * to `:main` (`SharedPreferences` is not safe across OS processes).
 */
object LiveP2pBridgeStore {
    private const val FILE_NAME = "p2p_live_bridge.json"
    private const val MAX_STALE_MS = 30_000L

    data class Snapshot(
        val pid: Int,
        val updatedAtMs: Long,
        val p2p: P2pStatusSnapshot?,
        val netplay: NetplayStatusSnapshot?,
        val lastInvite: String,
        val workerRoom: String,
        val workerStatus: String,
    )

    private fun fileFor(context: Context): File =
        File(context.applicationContext.filesDir, FILE_NAME)

    @Synchronized
    fun write(
        context: Context,
        pid: Int,
        p2pJson: String?,
        netplayJson: String?,
        lastInvite: String,
        workerRoom: String,
        workerStatus: String,
    ) {
        runCatching {
            val target = fileFor(context)
            val tmp = File(target.parentFile, "$FILE_NAME.tmp.$pid")
            val payload = buildJsonObject {
                put("pid", pid)
                put("updated_at_ms", System.currentTimeMillis())
                put("p2p_json", p2pJson.orEmpty())
                put("netplay_json", netplayJson.orEmpty())
                put("last_invite", lastInvite)
                put("worker_room", workerRoom)
                put("worker_status", workerStatus)
            }.toString()
            tmp.writeText(payload, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(payload, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    @Synchronized
    fun clear(context: Context) {
        runCatching { fileFor(context).delete() }
    }

    @Synchronized
    fun clearIfPid(context: Context, pid: Int) {
        runCatching {
            val file = fileFor(context)
            if (!file.exists()) return
            val obj = Json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
            if (obj.jInt("pid", -1) == pid) {
                file.delete()
            }
        }
    }

    @Synchronized
    fun readIfEmuAlive(context: Context): Snapshot? = runCatching {
        val file = fileFor(context)
        if (!file.exists()) return null
        val am = context.getSystemService<ActivityManager>()
        val emuPids = am?.runningAppProcesses.orEmpty()
            .filter { it.processName.endsWith(":emu") }
            .map { it.pid }
            .toSet()
        val obj = Json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
        val pid = obj.jInt("pid", -1)
        val updated = obj.jLong("updated_at_ms", 0L)
        if (pid <= 0 || pid !in emuPids || System.currentTimeMillis() - updated > MAX_STALE_MS) {
            file.delete()
            return null
        }
        val p2pRaw = obj.jStr("p2p_json")
        val netplayRaw = obj.jStr("netplay_json")
        val p2p = NativeNetworkStatus.parseP2pStatus(p2pRaw)
        val lastInvite = obj.jStr("last_invite").ifBlank { p2p?.lastInvite.orEmpty() }
        Snapshot(
            pid = pid,
            updatedAtMs = updated,
            p2p = p2p,
            netplay = NativeNetworkStatus.parseNetplayStatus(netplayRaw),
            lastInvite = lastInvite,
            workerRoom = obj.jStr("worker_room"),
            workerStatus = obj.jStr("worker_status"),
        )
    }.getOrNull()
}

internal fun JsonObject.jStr(key: String, default: String = ""): String =
    (this[key] as? JsonPrimitive)?.contentOrNull ?: default

internal fun JsonObject.jBool(key: String, default: Boolean = false): Boolean =
    (this[key] as? JsonPrimitive)?.booleanOrNull ?: default

internal fun JsonObject.jInt(key: String, default: Int = 0): Int =
    (this[key] as? JsonPrimitive)?.intOrNull ?: default

internal fun JsonObject.jLong(key: String, default: Long = 0L): Long =
    (this[key] as? JsonPrimitive)?.longOrNull ?: default

internal fun JsonObject.jArr(key: String): JsonArray? = this[key] as? JsonArray

internal fun JsonObject.jObj(key: String): JsonObject? = this[key] as? JsonObject
