package xendroid.compose.multiplayer

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xendroid.compose.core.MultiplayerDesyncGuard
import xendroid.compose.core.NativeNetworkStatus
import xendroid.compose.core.P2pSignalingClient
import xendroid.compose.core.P2pWorkerCoordinator
import xendroid.compose.core.SystemLink
import xendroid.compose.core.XeniaWebServicesClient
import xendroid.compose.patches.PatchEntry
import xendroid.compose.patches.PatchFile
import java.io.BufferedInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class MultiplayerP2pTest {

    @Test fun joinUriRoundTripCoversAllInviteKinds() {
        val offer = SystemLink.JoinInvite.P2pOffer("XDP2O:abc+123/xyz=", "4D5307E6")
        val offerUri = SystemLink.buildJoinUri(offer)
        assertTrue(offerUri.startsWith("xendroid://join?"))
        assertEquals(offer, SystemLink.parseJoinUri(offerUri))

        val answer = SystemLink.JoinInvite.P2pAnswer("XDP2A:reply987", "4d5307e6")
        val answerParsed = SystemLink.parseJoinUri(SystemLink.buildJoinUri(answer))
        assertEquals(SystemLink.JoinInvite.P2pAnswer("XDP2A:reply987", "4D5307E6"), answerParsed)

        val worker = SystemLink.JoinInvite.WorkerRoom("ab23cd", "https://sig.example.workers.dev", "5454082B")
        val workerUri = SystemLink.buildJoinUri(worker)
        assertEquals(
            SystemLink.JoinInvite.WorkerRoom("AB23CD", "https://sig.example.workers.dev", "5454082B"),
            SystemLink.parseJoinUri(workerUri),
        )

        val relay = SystemLink.JoinInvite.RelayRoom("relay.example.com:36000", "9x8k2p", null)
        val relayUri = SystemLink.buildJoinUri(relay)
        assertEquals(
            SystemLink.JoinInvite.RelayRoom("relay.example.com:36000", "9X8K2P", null),
            SystemLink.parseJoinUri(relayUri),
        )
    }

    @Test fun parseJoinInputAcceptsTokensAndRejectsMalformed() {
        assertEquals(
            SystemLink.JoinInvite.P2pOffer("XDP2O:hello"),
            SystemLink.parseJoinInput("  \"XDP2O:hello\" "),
        )
        assertEquals(
            SystemLink.JoinInvite.P2pAnswer("XDP2A:world"),
            SystemLink.parseJoinInput("XDP2A:world"),
        )
        assertNull(SystemLink.parseJoinInput("XDP2O:"))
        assertNull(SystemLink.parseJoinUri("https://example.com/join?room=AB23CD"))
        assertNull(SystemLink.parseJoinUri("xendroid://other?room=AB23CD"))
        assertNull(SystemLink.parseJoinUri("xendroid://join?v=2&t=o&d="))
        assertNull(SystemLink.parseJoinUri("xendroid://join?room=AB23CD&relay=bad%20host"))
    }

    @Test fun interfaceRankingAndLocalAddrsCsvDeduplicates() {
        assertTrue(SystemLink.rankInterface("wlan0") < SystemLink.rankInterface("swlan0"))
        assertTrue(SystemLink.rankInterface("swlan0") < SystemLink.rankInterface("eth0"))
        assertTrue(SystemLink.rankInterface("eth0") < SystemLink.rankInterface("rndis0"))
        assertTrue(SystemLink.rankInterface("rndis0") < SystemLink.rankInterface("bt-pan"))
        assertEquals(-1, SystemLink.rankInterface("rmnet_data0"))
        assertEquals("Hotspot", SystemLink.interfaceKindOf("ap0"))

        val addrs = listOf(
            SystemLink.LocalInterfaceAddress("wlan0", "Wi-Fi", InetAddress.getByName("192.168.1.5"), "192.168.1.5", 24, false),
            SystemLink.LocalInterfaceAddress("wlan0", "Wi-Fi", InetAddress.getByName("192.168.1.5"), "192.168.1.5", 24, false),
            SystemLink.LocalInterfaceAddress("wlan0", "Wi-Fi", InetAddress.getByName("2001:db8::1"), "2001:db8::1", 64, true),
        )
        assertEquals("192.168.1.5,2001:db8::1", SystemLink.formatLocalAddrsCsv(addrs))
    }

    @Test fun webServicesParsesNestedAndFlatSessionsAndCachesByTtl() = runTest {
        val nested = """
            {
              "Titles": [
                {
                  "id": "4d5307e6",
                  "name": "Halo 3",
                  "sessions": [
                    {
                      "id": "sess-1",
                      "mediaId": "75f2f9a1",
                      "version": "1.2",
                      "hostGamertag": "MasterChief",
                      "players": 4,
                      "total": 16
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val parsed = XeniaWebServicesClient.parseSessionsResponse(nested)
        assertEquals(1, parsed.size)
        assertEquals("4D5307E6", parsed[0].titleId)
        assertEquals("Halo 3", parsed[0].name)
        assertEquals(1, parsed[0].lobbyCount)
        assertEquals(4, parsed[0].activePlayers)
        assertEquals("75F2F9A1", parsed[0].sessions[0].mediaId)

        val flat = """[{"titleId":"5454082b","gameName":"Red Dead","sessionId":"s2","filledPublicSlots":3,"maxPublicSlots":16}]"""
        val flatParsed = XeniaWebServicesClient.parseSessionsResponse(flat)
        assertEquals(1, flatParsed.size)
        assertEquals("5454082B", flatParsed[0].titleId)
        assertEquals(3, flatParsed[0].sessions[0].players)
        assertEquals(16, flatParsed[0].sessions[0].total)

        assertTrue(XeniaWebServicesClient.parseSessionsResponse("not-json").isEmpty())

        val calls = AtomicInteger(0)
        var nowMs = 1_000L
        LocalHttpServer {
            calls.incrementAndGet()
            200 to nested
        }.use { server ->
            val client = XeniaWebServicesClient(clockMs = { nowMs }, cacheTtlMs = 20_000L)
            val first = client.fetchTitleStats(server.baseUrl)
            assertEquals(4, first["4D5307E6"]?.playerCount)
            assertEquals(1, calls.get())

            nowMs += 5_000L
            val cached = client.fetchTitleStats(server.baseUrl)
            assertEquals(1, cached["4D5307E6"]?.lobbyCount)
            assertEquals(1, calls.get())

            nowMs += 30_000L
            client.fetchTitleStats(server.baseUrl)
            assertEquals(2, calls.get())
        }
    }

    @Test fun signalingClientParsesAndRoundTripsHttpWithBearerToken() = runTest {
        val client = P2pSignalingClient()
        LocalHttpServer { req ->
            when {
                req.method == "POST" && req.path == "/v1/rooms" ->
                    201 to """{"room":"AB23CD","peerId":"p1","virtualIp":"10.251.0.1","token":"tok-1","stunServers":["stun:stun.l.google.com:19302"],"ttlSec":300}"""
                req.method == "POST" && req.path == "/v1/rooms/AB23CD/join" ->
                    200 to """{"peerId":"p2","virtualIp":"10.251.0.2","token":"tok-2","peers":[{"peerId":"p1","virtualIp":"10.251.0.1","mac":"02:22:48:01:02:03","titleId":"4D5307E6","natType":"cone","hasIpv6":true}]}"""
                req.method == "POST" && req.path == "/v1/rooms/AB23CD/signal" ->
                    if (req.headers["authorization"] == "Bearer tok-2") 204 to "" else 401 to """{"message":"Unauthorized"}"""
                req.method == "GET" && req.path == "/v1/rooms/AB23CD/poll?since=0" ->
                    200 to """{"seq":1,"peers":[],"signals":[{"seq":1,"from":"p2","to":"p1","kind":"answer","sdp":"XDP2A:xyz"}]}"""
                req.method == "DELETE" && req.path == "/v1/rooms/AB23CD/leave" ->
                    204 to ""
                else -> 404 to "{}"
            }
        }.use { server ->
            val created = client.createRoom(server.baseUrl, "02:22:48:01:02:03", "4D5307E6", "cone", true).getOrThrow()
            assertEquals("AB23CD", created.room)
            assertEquals("10.251.0.1", created.virtualIp)
            assertEquals(1, created.stunServers.size)

            val joined = client.joinRoom(server.baseUrl, "ab23cd", "02:22:48:04:05:06", "4D5307E6", "cone", false).getOrThrow()
            assertEquals("p2", joined.peerId)
            assertEquals(1, joined.peers.size)
            assertTrue(joined.peers[0].hasIpv6)

            client.sendSignal(server.baseUrl, "AB23CD", joined.token, "p1", "answer", "XDP2A:xyz").getOrThrow()
            val polled = client.poll(server.baseUrl, "AB23CD", created.token, 0).getOrThrow()
            assertEquals(1L, polled.seq)
            assertEquals("XDP2A:xyz", polled.signals.single().sdp)

            client.leaveRoom(server.baseUrl, "AB23CD", joined.token).getOrThrow()
            assertEquals("Bearer tok-2", server.requests.last { it.path.endsWith("/signal") }.headers["authorization"])
        }
    }

    @Test fun desyncGuardFlagsFramerateAndCheatPatchesAndPlugins() {
        val patches = listOf(
            PatchFile(
                fileName = "4D5307E6.patch.toml",
                titleName = "Halo 3",
                titleId = "4D5307E6",
                hashes = emptyList(),
                variantLabel = "Default",
                entries = listOf(
                    PatchEntry(0, "60 FPS Unlock", "Unlocks frame rate", null, isEnabled = true),
                    PatchEntry(1, "Disable Motion Blur", "Visual cleanup", null, isEnabled = true),
                    PatchEntry(2, "Infinite Ammo", "Cheat", null, isEnabled = false),
                ),
            )
        )
        val flagged = MultiplayerDesyncGuard.evaluate(
            titleId = "4d5307e6",
            mediaId = "75f2f9a1",
            patchFiles = patches,
            activePluginCount = 2,
            allowPlugins = true,
            installedTuVersions = listOf("TU3"),
            applyTitleUpdate = true,
            allowIncompatibleTu = false,
        )
        assertTrue(flagged.hasPatchWarning)
        assertEquals(listOf("60 FPS Unlock"), flagged.flaggedPatches)
        assertTrue(flagged.hasPluginWarning)
        assertFalse(flagged.isReady)
        assertEquals("4D5307E6", flagged.titleId)
        assertEquals("75F2F9A1", flagged.mediaId)

        val clean = MultiplayerDesyncGuard.evaluate(
            titleId = "4D5307E6",
            mediaId = "75F2F9A1",
            patchFiles = listOf(
                patches[0].copy(
                    entries = listOf(PatchEntry(0, "Disable Motion Blur", null, null, isEnabled = true))
                )
            ),
            activePluginCount = 1,
            allowPlugins = false,
            installedTuVersions = emptyList(),
            applyTitleUpdate = true,
            allowIncompatibleTu = true,
        )
        assertFalse(clean.hasPatchWarning)
        assertFalse(clean.hasPluginWarning)
        assertTrue(clean.isReady)
    }

    @Test fun nativeNetworkStatusParsesProbeAndFormatsCompactSummary() {
        val probe = NativeNetworkStatus.parseNatProbe(
            """{"nat_type":"cone","xbox_nat":2,"ipv4_reachable":true,"ipv6_reachable":true,"rtt_ms":42,"local_v4":"192.168.1.9","local_v6":"2001:db8::9","mapped_v4":"203.0.113.5","mapped_v4_port":3074,"mapped_v6":"2001:db8::9","error":""}"""
        )
        assertNotNull(probe)
        assertEquals("cone", probe!!.natType)
        assertEquals(42, probe.rttMs)
        assertTrue(probe.ipv6Reachable)

        val p2p = NativeNetworkStatus.parseP2pStatus(
            """{"active":true,"role":"host","virtual_ip":"10.251.0.1","port_offset":50,"injector_port":36050,"peers":[{"virtual_ip":"10.251.0.2","state":"connected","local":"192.168.1.9:36050","remote":"203.0.113.8:36000","bytes_sent":1200,"bytes_recv":900}]}"""
        )
        val netplay = NativeNetworkStatus.parseNetplayStatus(
            """{"network_enabled":true,"network_mode":2,"init_state":"ready","connected":true,"api_address":"https://xenia.example/","online_ip":"10.0.0.1","player_port":3074,"nat_type":1,"upnp_enabled":true,"systemlink_active":true,"p2p_active":true,"nat":{"upnp_status":"mapped"}}"""
        )
        val summary = NativeNetworkStatus.formatCompactSummary(p2p, netplay)
        assertEquals("Xbox Live: Online (NAT Open) · P2P host: 1/1 peers (10.251.0.1)", summary)
        assertNull(NativeNetworkStatus.parseNatProbe("bad"))
    }

    @Test fun xeniaWebServicesParsesRealHerokuPlayersArrayAndNullTerminators() {
        val raw = """
            {
              "Titles": [
                {
                  "titleId": "4D53082D",
                  "name": "Gears of War 2",
                  "sessions": [
                    {
                      "id": "sess-1",
                      "mediaId": "63AF211E",
                      "version": "0.0.0.5",
                      "players": [
                        {"gamertag": "Faerfax\u0000", "gamerpic": ""}
                      ],
                      "total": 2,
                      "host_presence": "Waiting in the campaign lobby\u0000",
                      "host_gamertag": "Faerfax\u0000",
                      "host_xuid": "0009000074CB70A5"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val parsed = XeniaWebServicesClient.parseSessionsResponse(raw)
        assertEquals(1, parsed.size)
        val title = parsed.single()
        assertEquals("4D53082D", title.titleId)
        assertEquals(1, title.lobbyCount)
        assertEquals(1, title.activePlayers)
        val session = title.sessions.single()
        assertEquals("Faerfax", session.hostGamertag)
        assertEquals("Waiting in the campaign lobby", session.hostPresence)
        assertEquals(1, session.players)
        assertEquals(2, session.total)
        assertEquals(listOf("Faerfax"), session.playerGamertags)
    }

    @Test fun xeniaWebServicesTestConnectionReadsWhoami() = runTest {
        LocalHttpServer { req ->
            if (req.path == "/v1/whoami") {
                200 to """{"address":"203.0.113.42"}"""
            } else {
                404 to "{}"
            }
        }.use { srv ->
            val client = XeniaWebServicesClient()
            val res = client.testConnection(srv.baseUrl)
            assertTrue(res.isSuccess)
            val whoami = res.getOrThrow()
            assertEquals("203.0.113.42", whoami.address)
            assertTrue(whoami.rttMs >= 1)
        }
    }

    @Test fun nativeNetworkStatusParsesUpnpFieldsAndLastInvite() {
        val probe = NativeNetworkStatus.parseNatProbe(
            """{"nat_type":"open","xbox_nat":1,"ipv4_reachable":true,"ipv6_reachable":false,"rtt_ms":18,"local_v4":"192.168.0.10","local_v6":"","mapped_v4":"198.51.100.7","mapped_v4_port":3074,"mapped_v6":"","error":"","upnp_status":"mapped","upnp_available":true,"upnp_double_nat":false,"upnp_wan_ip":"198.51.100.7","upnp_error":""}"""
        )
        assertNotNull(probe)
        assertEquals("mapped", probe!!.upnpStatus)
        assertTrue(probe.upnpAvailable)
        assertFalse(probe.upnpDoubleNat)
        assertEquals("198.51.100.7", probe.upnpWanIp)
        assertEquals("", probe.upnpError)

        val p2p = NativeNetworkStatus.parseP2pStatus(
            """{"active":true,"role":"host","virtual_ip":"10.251.0.1","port_offset":0,"injector_port":36000,"last_invite":"XDP2O:hostOffer123","peers":[]}"""
        )
        assertNotNull(p2p)
        assertEquals("XDP2O:hostOffer123", p2p!!.lastInvite)
    }

    @Test fun nativeNetworkStatusResolveEffectiveInvitePreventsStaleResurrection() {
        assertEquals(
            "XDP2O:freshOffer",
            NativeNetworkStatus.resolveEffectiveInvite(
                overrideInvite = "XDP2O:freshOffer",
                clearInvite = false,
                currentStateInvite = null,
                nativeLastInvite = "",
            ),
        )
        assertEquals(
            "",
            NativeNetworkStatus.resolveEffectiveInvite(
                overrideInvite = null,
                clearInvite = true,
                currentStateInvite = "XDP2O:oldOffer",
                nativeLastInvite = "XDP2O:oldOffer",
            ),
        )
        assertEquals(
            "XDP2A:bootAnswer",
            NativeNetworkStatus.resolveEffectiveInvite(
                overrideInvite = null,
                clearInvite = false,
                currentStateInvite = "",
                nativeLastInvite = "XDP2A:bootAnswer",
            ),
        )
    }

    @Test fun workerCoordinatorCompletesHostClientOfferAnswerAndLeave() = runTest {
        val signalsForClient = mutableListOf<String>()
        val signalsForHost = mutableListOf<String>()
        var leftCount = 0

        LocalHttpServer { req ->
            when {
                req.path.startsWith("/v1/rooms/AB12CD/poll") -> {
                    val auth = req.headers["authorization"].orEmpty()
                    if (auth == "Bearer tok-host") {
                        val sigJson = signalsForHost.mapIndexed { idx, sdp ->
                            """{"seq":${idx + 10},"from":"peer-client","to":"peer-host","kind":"answer","sdp":"$sdp"}"""
                        }.joinToString(",")
                        200 to """{"seq":${signalsForHost.size + 1},"peers":[{"peerId":"peer-host","virtualIp":"10.251.0.1","mac":"00:11","titleId":"4D5307E6","natType":"cone","hasIpv6":false},{"peerId":"peer-client","virtualIp":"10.251.0.2","mac":"00:22","titleId":"4D5307E6","natType":"cone","hasIpv6":false}],"signals":[$sigJson]}"""
                    } else {
                        val sigJson = signalsForClient.mapIndexed { idx, sdp ->
                            """{"seq":${idx + 1},"from":"peer-host","to":"peer-client","kind":"offer","sdp":"$sdp"}"""
                        }.joinToString(",")
                        200 to """{"seq":${signalsForClient.size + 1},"peers":[],"signals":[$sigJson]}"""
                    }
                }
                req.path == "/v1/rooms/AB12CD/signal" -> {
                    val body = req.body
                    when {
                        body.contains("\"kind\":\"offer\"") -> signalsForClient += "XDP2O:hostOfferPayload"
                        body.contains("\"kind\":\"answer\"") -> signalsForHost += "XDP2A:clientAnswerPayload"
                    }
                    200 to """{"ok":true}"""
                }
                req.path == "/v1/rooms/AB12CD/leave" -> {
                    leftCount++
                    200 to """{"ok":true}"""
                }
                else -> 404 to "{}"
            }
        }.use { srv ->
            val sigClient = P2pSignalingClient()
            val appliedAnswers = mutableListOf<String>()

            val hostCoord = P2pWorkerCoordinator(
                client = sigClient,
                baseUrl = srv.baseUrl,
                room = "AB12CD",
                myPeerId = "peer-host",
                token = "tok-host",
                isHost = true,
                createOffer = { "XDP2O:hostOfferPayload" },
                acceptOffer = { null },
                applyAnswer = { ans -> appliedAnswers += ans; true },
            )
            val clientCoord = P2pWorkerCoordinator(
                client = sigClient,
                baseUrl = srv.baseUrl,
                room = "AB12CD",
                myPeerId = "peer-client",
                token = "tok-client",
                isHost = false,
                createOffer = { null },
                acceptOffer = { offer ->
                    assertEquals("XDP2O:hostOfferPayload", offer)
                    "XDP2A:clientAnswerPayload"
                },
                applyAnswer = { false },
            )

            val hostStep1 = hostCoord.stepOnce().getOrThrow()
            assertEquals(1, hostStep1.offersSent)
            assertEquals(0, hostStep1.answersApplied)

            val clientStep1 = clientCoord.stepOnce().getOrThrow()
            assertEquals(1, clientStep1.answersSent)

            val hostStep2 = hostCoord.stepOnce().getOrThrow()
            assertEquals(0, hostStep2.offersSent) // idempotent per peerId
            assertEquals(1, hostStep2.answersApplied)
            assertEquals(listOf("XDP2A:clientAnswerPayload"), appliedAnswers)

            assertTrue(hostCoord.leave().isSuccess)
            assertTrue(clientCoord.leave().isSuccess)
            assertEquals(2, leftCount)
        }
    }

    private class LocalHttpServer(private val handler: (Req) -> Pair<Int, String>) : AutoCloseable {
        data class Req(val method: String, val path: String, val headers: Map<String, String>, val body: String)

        private val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        val baseUrl = "http://127.0.0.1:${socket.localPort}"
        val requests = CopyOnWriteArrayList<Req>()

        init {
            thread(isDaemon = true) {
                while (!socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    runCatching { serve(client) }
                }
            }
        }

        private fun serve(client: Socket) {
            client.use { s ->
                val input = BufferedInputStream(s.getInputStream())
                val first = readLine(input) ?: return
                val parts = first.split(' ')
                if (parts.size < 2) return
                val headers = LinkedHashMap<String, String>()
                while (true) {
                    val line = readLine(input) ?: return
                    if (line.isEmpty()) break
                    headers[line.substringBefore(':').trim().lowercase()] = line.substringAfter(':').trim()
                }
                val len = headers["content-length"]?.toIntOrNull() ?: 0
                val bodyBytes = ByteArray(len)
                var read = 0
                while (read < len) {
                    val n = input.read(bodyBytes, read, len - read)
                    if (n < 0) break
                    read += n
                }
                val req = Req(parts[0], parts[1], headers, String(bodyBytes, Charsets.UTF_8))
                requests += req
                val (status, respBody) = handler(req)
                val bytes = respBody.toByteArray(Charsets.UTF_8)
                val out = s.getOutputStream()
                val header = "HTTP/1.1 $status OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                out.write(header.toByteArray(Charsets.US_ASCII))
                if (bytes.isNotEmpty()) out.write(bytes)
                out.flush()
            }
        }

        private fun readLine(input: BufferedInputStream): String? {
            val sb = StringBuilder()
            while (true) {
                val b = input.read()
                if (b == -1) return if (sb.isEmpty()) null else sb.toString()
                if (b == '\n'.code) return sb.toString()
                if (b != '\r'.code) sb.append(b.toChar())
            }
        }

        override fun close() {
            runCatching { socket.close() }
        }
    }
}
