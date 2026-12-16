package xendroid.compose.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.security.SecureRandom

/**
 * Lightweight UDP PING/PONG probe for XDR1 System Link relay servers.
 */
object RelayProbe {
    const val PACKET_SIZE = 13
    private const val MSG_PING: Byte = 0x04
    private const val MSG_PONG: Byte = 0x05
    private val MAGIC = byteArrayOf('X'.code.toByte(), 'D'.code.toByte(), 'R'.code.toByte(), '1'.code.toByte())

    sealed class ProbeResult {
        data class Ok(val rttMs: Long) : ProbeResult()
        data class Error(val message: String) : ProbeResult()
    }

    fun buildPingPacket(token: ByteArray): ByteArray {
        require(token.size == 8) { "PING token must be 8 bytes" }
        val buf = ByteArray(PACKET_SIZE)
        System.arraycopy(MAGIC, 0, buf, 0, 4)
        buf[4] = MSG_PING
        System.arraycopy(token, 0, buf, 5, 8)
        return buf
    }

    fun parsePongPacket(data: ByteArray, length: Int, expectedToken: ByteArray): Boolean {
        if (length < PACKET_SIZE || data.size < PACKET_SIZE || expectedToken.size != 8) return false
        for (i in 0 until 4) {
            if (data[i] != MAGIC[i]) return false
        }
        if (data[4] != MSG_PONG) return false
        for (i in 0 until 8) {
            if (data[5 + i] != expectedToken[i]) return false
        }
        return true
    }

    suspend fun probe(host: String, port: Int, timeoutMs: Int = 1500): ProbeResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val addr = InetAddress.getByName(host)
                val token = ByteArray(8).also { SecureRandom().nextBytes(it) }
                val ping = buildPingPacket(token)
                val rx = ByteArray(64)
                DatagramSocket().use { sock ->
                    sock.soTimeout = timeoutMs.coerceIn(100, 10_000)
                    val startNs = System.nanoTime()
                    sock.send(DatagramPacket(ping, ping.size, addr, port))
                    val reply = DatagramPacket(rx, rx.size)
                    sock.receive(reply)
                    val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
                    if (parsePongPacket(reply.data, reply.length, token)) {
                        ProbeResult.Ok(elapsedMs)
                    } else {
                        ProbeResult.Error("Invalid relay response")
                    }
                }
            }.getOrElse { err ->
                when (err) {
                    is SocketTimeoutException -> ProbeResult.Error("Timed out (${timeoutMs} ms)")
                    else -> ProbeResult.Error(err.message ?: err.javaClass.simpleName)
                }
            }
        }
}
