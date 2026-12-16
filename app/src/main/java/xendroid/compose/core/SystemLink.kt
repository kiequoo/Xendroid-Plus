package xendroid.compose.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom

/**
 * What the core's system link (xenia/kernel/systemlink.cc) and Netplay need from Android:
 * - IPv4 address + broadcast (supporting Wi-Fi, Android Wi-Fi Hotspot/tethering, Ethernet, and VPN)
 * - Deduplicated local IPv4 + global IPv6 host addresses for ICE (`--systemlink_local_addrs`)
 * - Locally administered Ethernet MAC (`--systemlink_mac`)
 * - Wi-Fi multicast lock (`MulticastLock`)
 * - Compact P2P invite tokens (`XDP2O:` / `XDP2A:`) and `xendroid://join?...` deep-links.
 */
object SystemLink {
    const val SECTION = "Network"
    const val ENABLED = "systemlink"
    const val MODE = "systemlink_mode"
    const val UPNP = "systemlink_upnp"
    const val PORT_OFFSET = "systemlink_port_offset"
    const val SIGNALING_URL = "systemlink_signaling_url"
    const val STUN_SERVER = "systemlink_stun_server"
    const val PEERS = "systemlink_peers"
    const val RELAY = "systemlink_relay"
    const val ROOM = "systemlink_room"

    const val LIVE_SECTION = "Live"
    const val LIVE_NETWORK_MODE = "network_mode"
    const val LIVE_API_ADDRESS = "api_address"
    const val LIVE_API_LIST = "api_list"
    const val LIVE_UPNP = "upnp"
    const val LIVE_XHTTP = "xhttp"
    const val DEFAULT_API_ADDRESS = "https://xenia-netplay-2a0298c0e3f4.herokuapp.com/"

    const val DEFAULT_RELAY_PORT = 30740
    const val ROOM_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    const val P2P_OFFER_PREFIX = "XDP2O:"
    const val P2P_ANSWER_PREFIX = "XDP2A:"
    const val JOIN_SCHEME = "xendroid"
    const val JOIN_HOST = "join"

    private const val PREFS = "system_link"
    private const val KEY_MAC = "mac"
    private val TITLE_ID_REGEX = Regex("^[0-9A-Fa-f]{8}$")
    private val MAC = Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}")

    /** Interface name prefixes by preference: Wi-Fi client first, then Hotspot, Ethernet, tethering. */
    private val INTERFACE_KINDS = listOf(
        "wlan" to "Wi-Fi",
        "swlan" to "Hotspot",
        "ap" to "Hotspot",
        "softap" to "Hotspot",
        "wifi" to "Wi-Fi",
        "eth" to "Ethernet",
        "rndis" to "USB tethering",
        "usb" to "USB tethering",
        "bt-pan" to "Bluetooth tethering",
    )

    data class LocalInterfaceAddress(
        val interfaceName: String,
        val kind: String,
        val address: InetAddress,
        val ip: String,
        val prefixLength: Int,
        val isIpv6: Boolean,
    )

    sealed interface JoinInvite {
        val titleId: String?

        data class P2pOffer(val invite: String, override val titleId: String? = null) : JoinInvite
        data class P2pAnswer(val invite: String, override val titleId: String? = null) : JoinInvite
        data class WorkerRoom(
            val room: String,
            val signalingUrl: String? = null,
            override val titleId: String? = null,
        ) : JoinInvite

        data class RelayRoom(
            val relay: String,
            val room: String,
            override val titleId: String? = null,
        ) : JoinInvite
    }

    /**
     * Launch cvars passed to native core.
     */
    fun launchArgs(
        context: Context,
        overVpn: Boolean,
        pendingP2pInvite: String? = null,
    ): List<String> = buildList {
        add("--systemlink_mac=${macAddress(context)}")

        val localIfaces = collectLocalInterfaceAddresses()
        val localCsv = formatLocalAddrsCsv(localIfaces)
        if (localCsv.isNotEmpty()) {
            add("--systemlink_local_addrs=$localCsv")
        }

        val cleanInvite = pendingP2pInvite?.trim()?.takeIf { isValidP2pToken(it) }
        if (cleanInvite != null) {
            add("--systemlink_p2p_invite=$cleanInvite")
        }

        val v4 = activeIpv4AndPrefix(context, overVpn, localIfaces) ?: return@buildList
        val address = v4.first.address
        val bits = v4.second.coerceIn(0, 32)
        add("--systemlink_address=${dotted(address)}")
        add("--systemlink_broadcast=${dotted(broadcast(address, bits))}/$bits")
    }

    /** The Wi-Fi multicast lock, held while a game runs with LAN/UPnP/Auto; null without Wi-Fi. */
    fun multicastLock(context: Context): WifiManager.MulticastLock? =
        context.applicationContext.getSystemService(WifiManager::class.java)
            ?.createMulticastLock("Xendroid+ system link")
            ?.apply { setReferenceCounted(false) }

    /**
     * This device's Ethernet address for its XNADDR, made once and kept.
     */
    fun macAddress(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(KEY_MAC, null)?.let { if (MAC.matches(it)) return it }
        val tail = ByteArray(3).also { SecureRandom().nextBytes(it) }
        val mac = (byteArrayOf(0x02, 0x22, 0x48) + tail).joinToString(":") { "%02X".format(it.toInt() and 0xFF) }
        prefs.edit().putString(KEY_MAC, mac).apply()
        return mac
    }

    /** A new Ethernet address, for a device whose data was copied from another one. */
    fun resetMacAddress(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_MAC).apply()
    }

    internal fun rankInterface(interfaceName: String): Int {
        val name = interfaceName.lowercase()
        return INTERFACE_KINDS.indexOfFirst { (prefix, _) -> name.startsWith(prefix) }
    }

    internal fun interfaceKindOf(interfaceName: String): String? =
        INTERFACE_KINDS.getOrNull(rankInterface(interfaceName))?.second

    /** Collects active non-loopback local IPv4 (private) and global IPv6 addresses across interfaces. */
    fun collectLocalInterfaceAddresses(): List<LocalInterfaceAddress> = runCatching {
        val raw = mutableListOf<Pair<Int, LocalInterfaceAddress>>()
        val ifaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        for (nif in ifaces) {
            val up = runCatching { nif.isUp }.getOrDefault(false)
            val loopback = runCatching { nif.isLoopback }.getOrDefault(true)
            if (!up || loopback || nif.isVirtual) continue
            val rank = rankInterface(nif.name)
            val kind = interfaceKindOf(nif.name) ?: if (nif.name.startsWith("tun") || nif.name.startsWith("wg")) "VPN" else "Other"
            val sortRank = if (rank >= 0) rank else 100
            for (ia in nif.interfaceAddresses) {
                val addr = ia.address ?: continue
                if (addr.isLoopbackAddress || addr.isAnyLocalAddress || addr.isMulticastAddress) continue
                when (addr) {
                    is Inet4Address -> {
                        if (rank >= 0 && addr.isSiteLocalAddress) {
                            val prefix = ia.networkPrefixLength.toInt().let { if (it in 1..32) it else 24 }
                            raw.add(
                                sortRank to LocalInterfaceAddress(
                                    interfaceName = nif.name,
                                    kind = kind,
                                    address = addr,
                                    ip = addr.hostAddress.orEmpty(),
                                    prefixLength = prefix,
                                    isIpv6 = false,
                                )
                            )
                        }
                    }
                    is Inet6Address -> {
                        if (!addr.isLinkLocalAddress && !addr.isSiteLocalAddress) {
                            val cleanIp = addr.hostAddress.orEmpty().substringBefore('%')
                            if (cleanIp.isNotEmpty() && !cleanIp.equals("::1", ignoreCase = true)) {
                                raw.add(
                                    sortRank to LocalInterfaceAddress(
                                        interfaceName = nif.name,
                                        kind = kind,
                                        address = addr,
                                        ip = cleanIp,
                                        prefixLength = ia.networkPrefixLength.toInt().coerceIn(0, 128),
                                        isIpv6 = true,
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
        raw.sortedWith(compareBy({ it.first }, { it.second.isIpv6 }, { it.second.interfaceName }))
            .map { it.second }
            .distinctBy { it.ip }
    }.getOrDefault(emptyList())

    internal fun formatLocalAddrsCsv(addresses: List<LocalInterfaceAddress>): String =
        addresses.map { it.ip }.filter { it.isNotBlank() }.distinct().joinToString(",")

    fun collectLocalAddrsCsv(): String = formatLocalAddrsCsv(collectLocalInterfaceAddresses())

    private fun activeIpv4AndPrefix(
        context: Context,
        overVpn: Boolean,
        localIfaces: List<LocalInterfaceAddress>,
    ): Pair<InetAddress, Int>? {
        val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java)
        if (cm != null) {
            @Suppress("DEPRECATION")
            val networks = cm.allNetworks
            if (overVpn) {
                val vpnV4 = networks.firstNotNullOfOrNull { net ->
                    if (cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) {
                        cm.getLinkProperties(net)?.linkAddresses?.firstOrNull { it.address is Inet4Address }
                    } else null
                }
                if (vpnV4 != null) return vpnV4.address to vpnV4.prefixLength
            }
            val wifiV4 = networks.firstNotNullOfOrNull { net ->
                if (cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
                    cm.getLinkProperties(net)?.linkAddresses?.firstOrNull { it.address is Inet4Address }
                } else null
            }
            if (wifiV4 != null) return wifiV4.address to wifiV4.prefixLength
        }

        // Fallback to ranked NetworkInterface scan (covers Android Wi-Fi Hotspot / tethering).
        val rankedV4 = localIfaces.firstOrNull { !it.isIpv6 && rankInterface(it.interfaceName) >= 0 }
        if (rankedV4 != null) {
            return rankedV4.address to rankedV4.prefixLength
        }

        if (cm != null) {
            val activeV4 = cm.getLinkProperties(cm.activeNetwork)?.linkAddresses
                ?.firstOrNull { it.address is Inet4Address }
            if (activeV4 != null) return activeV4.address to activeV4.prefixLength
        }
        return null
    }

    /** Generates a 6-character unambiguous room code (no 0/O/1/I). */
    fun generateRoomCode(length: Int = 6, random: SecureRandom = SecureRandom()): String {
        val len = length.coerceIn(1, 8)
        return buildString(len) {
            repeat(len) {
                append(ROOM_ALPHABET[random.nextInt(ROOM_ALPHABET.length)])
            }
        }
    }

    /** Normalizes user input into an uppercase ASCII alphanumeric room code (max 8 chars). */
    fun normalizeRoomCode(raw: String): String = buildString(8) {
        for (ch in raw) {
            val up = ch.uppercaseChar()
            if (up in 'A'..'Z' || up in '0'..'9') {
                append(up)
                if (length == 8) break
            }
        }
    }

    /** Parses "host" or "host:port" (optional "udp://" prefix) into (host, port). */
    fun parseRelayHostPort(raw: String): Pair<String, Int>? {
        var trimmed = raw.trim().trim('"').trim()
        if (trimmed.startsWith("udp://", ignoreCase = true)) {
            trimmed = trimmed.substring(6)
        }
        if (trimmed.isEmpty()) return null
        val colon = trimmed.lastIndexOf(':')
        val host: String
        val port: Int
        if (colon >= 0) {
            host = trimmed.substring(0, colon)
            val portStr = trimmed.substring(colon + 1)
            port = portStr.toIntOrNull() ?: return null
            if (port !in 1..65535) return null
        } else {
            host = trimmed
            port = DEFAULT_RELAY_PORT
        }
        if (host.isEmpty() || host.any { it <= ' ' || it == '/' }) return null
        return host to port
    }

    /** Formats a shareable invite string with relay server and normalized room code. */
    fun formatInvite(relay: String, room: String): String {
        val normRoom = normalizeRoomCode(room)
        val parsed = parseRelayHostPort(relay)
        val relayText = if (parsed != null) "${parsed.first}:${parsed.second}" else relay.trim()
        return if (relayText.isEmpty()) {
            "Xendroid+ System Link Room: $normRoom"
        } else {
            "Xendroid+ System Link — Room: $normRoom | Relay: $relayText"
        }
    }

    fun isValidP2pToken(raw: String): Boolean {
        val t = raw.trim().trim('"')
        if (t.startsWith(P2P_OFFER_PREFIX)) return t.length > P2P_OFFER_PREFIX.length
        if (t.startsWith(P2P_ANSWER_PREFIX)) return t.length > P2P_ANSWER_PREFIX.length
        return false
    }

    fun normalizeTitleId(raw: String?): String? =
        raw?.trim()?.uppercase()?.takeIf { TITLE_ID_REGEX.matches(it) && it != "00000000" }

    /** Builds a shareable `xendroid://join?...` deep-link for P2P invites, Worker rooms, or relay rooms. */
    fun buildJoinUri(invite: JoinInvite): String {
        val params = mutableListOf<Pair<String, String>>()
        when (invite) {
            is JoinInvite.P2pOffer -> {
                val payload = invite.invite.trim().removePrefix(P2P_OFFER_PREFIX)
                params += "v" to "2"
                params += "t" to "o"
                params += "d" to payload
            }
            is JoinInvite.P2pAnswer -> {
                val payload = invite.invite.trim().removePrefix(P2P_ANSWER_PREFIX)
                params += "v" to "2"
                params += "t" to "a"
                params += "d" to payload
            }
            is JoinInvite.WorkerRoom -> {
                params += "room" to normalizeRoomCode(invite.room)
                invite.signalingUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { params += "sig" to it }
            }
            is JoinInvite.RelayRoom -> {
                params += "relay" to invite.relay.trim()
                params += "room" to normalizeRoomCode(invite.room)
            }
        }
        normalizeTitleId(invite.titleId)?.let { params += "titleId" to it }
        val query = params.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        return "$JOIN_SCHEME://$JOIN_HOST?$query"
    }

    /** Parses `xendroid://join?...` deep-links or pasted `XDP2O:` / `XDP2A:` tokens. */
    fun parseJoinInput(raw: String?): JoinInvite? {
        val trimmed = raw?.trim()?.trim('"').orEmpty()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith(P2P_OFFER_PREFIX)) {
            val payload = trimmed.removePrefix(P2P_OFFER_PREFIX).trim()
            return if (payload.isNotEmpty()) JoinInvite.P2pOffer("$P2P_OFFER_PREFIX$payload") else null
        }
        if (trimmed.startsWith(P2P_ANSWER_PREFIX)) {
            val payload = trimmed.removePrefix(P2P_ANSWER_PREFIX).trim()
            return if (payload.isNotEmpty()) JoinInvite.P2pAnswer("$P2P_ANSWER_PREFIX$payload") else null
        }
        return parseJoinUri(trimmed)
    }

    fun parseJoinUri(rawUri: String?): JoinInvite? {
        val trimmed = rawUri?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!JOIN_SCHEME.equals(uri.scheme, ignoreCase = true)) return null
        if (!JOIN_HOST.equals(uri.host, ignoreCase = true)) return null
        val query = parseQueryParams(uri.rawQuery.orEmpty())
        val titleId = normalizeTitleId(query["titleId"] ?: query["tid"])

        val v = query["v"]
        val t = query["t"]?.lowercase()
        val d = query["d"]?.trim()
        if (v == "2" && !d.isNullOrEmpty()) {
            return when (t) {
                "o" -> JoinInvite.P2pOffer("$P2P_OFFER_PREFIX$d", titleId)
                "a" -> JoinInvite.P2pAnswer("$P2P_ANSWER_PREFIX$d", titleId)
                else -> null
            }
        }

        val room = query["room"]?.let(::normalizeRoomCode)?.takeIf { it.isNotEmpty() }
        val relay = query["relay"]?.trim()?.takeIf { it.isNotEmpty() }
        val sig = (query["sig"] ?: query["signaling"])?.trim()?.takeIf { it.isNotEmpty() }

        if (relay != null) {
            return if (room != null && parseRelayHostPort(relay) != null) {
                JoinInvite.RelayRoom(relay = relay, room = room, titleId = titleId)
            } else {
                null
            }
        }
        if (room != null) {
            return JoinInvite.WorkerRoom(room = room, signalingUrl = sig, titleId = titleId)
        }
        return null
    }

    private fun parseQueryParams(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val key = if (eq >= 0) pair.substring(0, eq) else pair
            val value = if (eq >= 0) pair.substring(eq + 1) else ""
            val dk = runCatching { URLDecoder.decode(key, "UTF-8") }.getOrDefault(key)
            val dv = runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
            if (dk.isNotEmpty()) out[dk] = dv
        }
        return out
    }

    internal fun broadcast(address: ByteArray, bits: Int): ByteArray {
        val ip = address.fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xFF) }
        val mask = if (bits == 0) 0L else (0xFFFFFFFFL shl (32 - bits)) and 0xFFFFFFFFL
        val b = (ip and mask) or (mask.inv() and 0xFFFFFFFFL)
        return ByteArray(4) { i -> (b shr (24 - 8 * i)).toByte() }
    }

    internal fun dotted(address: ByteArray): String = address.joinToString(".") { (it.toInt() and 0xFF).toString() }
}

/** Holds an optional P2P invite staged in main process until the next :emu game launch consumes it. */
object StagedP2pInviteStore {
    private const val PREFS = "system_link"
    private const val KEY_PENDING_INVITE = "pending_p2p_invite"

    fun stage(context: Context, invite: String?) {
        val clean = invite?.trim()?.takeIf { SystemLink.isValidP2pToken(it) }
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (clean == null) prefs.edit().remove(KEY_PENDING_INVITE).apply()
        else prefs.edit().putString(KEY_PENDING_INVITE, clean).apply()
    }

    fun peek(context: Context): String? =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PENDING_INVITE, null)
            ?.takeIf { SystemLink.isValidP2pToken(it) }

    fun consume(context: Context): String? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val value = prefs.getString(KEY_PENDING_INVITE, null)?.takeIf { SystemLink.isValidP2pToken(it) }
        if (value != null) prefs.edit().remove(KEY_PENDING_INVITE).apply()
        return value
    }
}
