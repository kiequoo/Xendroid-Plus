package xendroid.compose.core

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File

/**
 * Cross-process store (`:main` -> `:emu`) for an active Cloudflare Worker signaling room.
 */
object StagedP2pWorkerStore {
    private const val FILE_NAME = "p2p_worker_session.json"

    data class WorkerSession(
        val baseUrl: String,
        val room: String,
        val peerId: String,
        val token: String,
        val virtualIp: String,
        val isHost: Boolean,
    )

    private fun fileFor(context: Context): File =
        File(context.applicationContext.filesDir, FILE_NAME)

    fun save(context: Context, session: WorkerSession) {
        runCatching {
            val target = fileFor(context)
            val tmp = File(target.parentFile, "$FILE_NAME.tmp")
            val json = buildJsonObject {
                put("base_url", session.baseUrl.trim())
                put("room", SystemLink.normalizeRoomCode(session.room))
                put("peer_id", session.peerId)
                put("token", session.token)
                put("virtual_ip", session.virtualIp)
                put("is_host", session.isHost)
            }.toString()
            tmp.writeText(json, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(json, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    fun load(context: Context): WorkerSession? = runCatching {
        val file = fileFor(context)
        if (!file.exists()) return null
        val obj = Json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
        val baseUrl = obj.jStr("base_url")
        val room = SystemLink.normalizeRoomCode(obj.jStr("room"))
        val peerId = obj.jStr("peer_id")
        val token = obj.jStr("token")
        if (baseUrl.isBlank() || room.length < 4 || peerId.isBlank() || token.isBlank()) {
            return null
        }
        WorkerSession(
            baseUrl = baseUrl,
            room = room,
            peerId = peerId,
            token = token,
            virtualIp = obj.jStr("virtual_ip"),
            isHost = obj.jBool("is_host", false),
        )
    }.getOrNull()

    fun clear(context: Context) {
        runCatching { fileFor(context).delete() }
    }
}

/**
 * Pure JVM-testable coordinator that automates end-to-end ICE offer/answer exchange over
 * the Cloudflare Worker signaling room:
 * - Host discovers new room peers, calls [createOffer], and sends `offer` signals to each.
 * - Client receives `offer`, calls [acceptOffer], and sends `answer` back to `sig.from`.
 * - Host receives `answer` and calls [applyAnswer].
 */
class P2pWorkerCoordinator(
    private val client: P2pSignalingClient,
    private val baseUrl: String,
    private val room: String,
    private val myPeerId: String,
    private val token: String,
    val isHost: Boolean,
    private val createOffer: suspend () -> String?,
    private val acceptOffer: suspend (String) -> String?,
    private val applyAnswer: suspend (String) -> Boolean,
) {
    data class StepSummary(
        val seq: Long,
        val peers: List<P2pSignalingClient.PeerSummary>,
        val offersSent: Int,
        val answersSent: Int,
        val answersApplied: Int,
    )

    var sinceSeq: Long = 0L
        private set
    var peers: List<P2pSignalingClient.PeerSummary> = emptyList()
        private set

    private val offeredPeerIds = HashSet<String>()
    private val acceptedOfferKeys = HashSet<String>()
    private val appliedAnswerKeys = HashSet<String>()

    suspend fun stepOnce(): Result<StepSummary> {
        val pollRes = client.poll(baseUrl, room, token, sinceSeq)
        val poll = pollRes.getOrElse { return Result.failure(it) }
        sinceSeq = poll.seq
        peers = poll.peers

        var offersSent = 0
        var answersSent = 0
        var answersApplied = 0

        if (isHost) {
            for (peer in poll.peers) {
                if (peer.peerId.isBlank() || peer.peerId == myPeerId || peer.peerId in offeredPeerIds) {
                    continue
                }
                val offer = createOffer()?.trim().orEmpty()
                if (offer.startsWith(SystemLink.P2P_OFFER_PREFIX) && SystemLink.isValidP2pToken(offer)) {
                    val sent = client.sendSignal(
                        baseUrl = baseUrl,
                        roomCode = room,
                        token = token,
                        to = peer.peerId,
                        kind = "offer",
                        sdp = offer,
                    )
                    if (sent.isSuccess) {
                        offeredPeerIds += peer.peerId
                        offersSent++
                    }
                }
            }
            for (sig in poll.signals) {
                if (!sig.kind.equals("answer", ignoreCase = true)) continue
                val key = "${sig.seq}:${sig.from}"
                if (key in appliedAnswerKeys) continue
                val sdp = sig.sdp.trim()
                if (sdp.startsWith(SystemLink.P2P_ANSWER_PREFIX) && SystemLink.isValidP2pToken(sdp)) {
                    if (applyAnswer(sdp)) {
                        appliedAnswerKeys += key
                        answersApplied++
                    }
                }
            }
        } else {
            for (sig in poll.signals) {
                if (!sig.kind.equals("offer", ignoreCase = true)) continue
                val key = "${sig.seq}:${sig.from}"
                if (key in acceptedOfferKeys) continue
                val sdp = sig.sdp.trim()
                if (sdp.startsWith(SystemLink.P2P_OFFER_PREFIX) && SystemLink.isValidP2pToken(sdp)) {
                    val answer = acceptOffer(sdp)?.trim().orEmpty()
                    if (answer.startsWith(SystemLink.P2P_ANSWER_PREFIX) && SystemLink.isValidP2pToken(answer)) {
                        val sent = client.sendSignal(
                            baseUrl = baseUrl,
                            roomCode = room,
                            token = token,
                            to = sig.from,
                            kind = "answer",
                            sdp = answer,
                        )
                        if (sent.isSuccess) {
                            acceptedOfferKeys += key
                            answersSent++
                        }
                    }
                }
            }
        }

        return Result.success(
            StepSummary(
                seq = sinceSeq,
                peers = peers,
                offersSent = offersSent,
                answersSent = answersSent,
                answersApplied = answersApplied,
            )
        )
    }

    suspend fun leave(): Result<Unit> = client.leaveRoom(baseUrl, room, token)
}
