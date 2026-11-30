package com.mcarplay.app.airplay

import com.mcarplay.app.iap2.Iap2SenderSession
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/**
 * First-use 403 replay with no remembered receiver identity. An untrusted receiver
 * must not be retried or promoted to Pair-Verify on an advertised public key.
 * The existing PairingRejectionTest separately checks the 5 s transient-403 backoff.
 */
class ForbiddenAudiReplayTest {
    @Test
    fun `first use 403 without saved identity fails closed`() {
        val server = ServerSocket(0, 16, InetAddress.getLoopbackAddress())
        val requestLines = ArrayList<String>()
        val lock = Any()
        val acceptor =
            thread(isDaemon = true, name = "forbidden-audi") {
                while (!server.isClosed) {
                    val sock =
                        try {
                            server.accept()
                        } catch (_: Exception) {
                            return@thread
                        }
                    sock.use { s ->
                        s.tcpNoDelay = true
                        s.soTimeout = 4_000
                        val input = BufferedInputStream(s.getInputStream())
                        val out = s.getOutputStream()
                        try {
                            while (true) {
                                val head = readHead(input) ?: break // 连接关闭：回到 accept 等下一连接
                                val length =
                                    Regex("Content-Length: *(\\d+)", RegexOption.IGNORE_CASE)
                                        .find(head)
                                        ?.groupValues
                                        ?.get(1)
                                        ?.toIntOrNull() ?: 0
                                if (length > 0) skipFully(input, length)
                                synchronized(lock) { requestLines.add(head.lineSequence().first()) }
                                // 必须回显 CSeq：客户端按 CSeq 派发应答，缺了会当 10s 超时
                                val cseq =
                                    Regex("CSeq: *(\\d+)", RegexOption.IGNORE_CASE)
                                        .find(head)
                                        ?.groupValues
                                        ?.get(1) ?: "1"
                                out.write(
                                    "HTTP/1.1 403 Forbidden\r\nCSeq: $cseq\r\nContent-Length: 0\r\n\r\n"
                                        .toByteArray(Charsets.ISO_8859_1),
                                )
                                out.flush()
                            }
                        } catch (_: Exception) {
                            // 客户端断开换新连接（403 快路径行为），继续服务
                        }
                    }
                }
            }

        val endpoint =
            Iap2SenderSession.CarPlayEndpoint(
                ssid = "Audi_MMI_3315_5GHz",
                passphrase = "",
                channel = 0,
                securityType = 0,
                airPlayPort = server.localPort,
                deviceIdentifier = null,
                publicKey = null,
                sourceVersion = null,
                ipAddresses = listOf("127.0.0.1"),
            )
        val client = AirPlayClient(endpoint, log = {}, context = null)
        val keys =
            try {
                client.runPairing(windowMillis = 12_000)
            } finally {
                runCatching { server.close() }
                runCatching { acceptor.join(1_000) }
            }

        assertNull("403 窗口内不可能建立密钥", keys)
        assertTrue("首次 Pair-Setup 403 必须置位 pairingForbidden", client.pairingForbidden)
        assertTrue(client.attemptedPairing)

        val requests = synchronized(lock) { requestLines.toList() }
        assertTrue("Expected a single Pair-Setup request, got $requests", requests.size == 1)
        assertTrue("Must not fall back to Pair-Verify: $requests", requests.single().contains("/pair-setup"))
    }

    /** 读到 HTTP 头结束（\r\n\r\n）；连接关闭返回 null。 */
    private fun readHead(input: InputStream): String? {
        val buf = StringBuilder()
        val chunk = ByteArray(1)
        while (true) {
            val n = input.read(chunk)
            if (n < 0) return if (buf.isEmpty()) null else buf.toString()
            buf.append(chunk[0].toInt().toChar())
            if (buf.length >= 4 && buf.endsWith("\r\n\r\n")) return buf.toString()
            if (buf.length > 16_384) return buf.toString()
        }
    }

    private fun skipFully(
        input: InputStream,
        count: Int,
    ) {
        var left = count
        val buf = ByteArray(4096)
        while (left > 0) {
            val n = input.read(buf, 0, minOf(left, buf.size))
            if (n < 0) return
            left -= n
        }
    }
}
