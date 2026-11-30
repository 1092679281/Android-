package com.mcarplay.app.airplay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** 计时服务：NTP 编码往返 + 请求应答构造（对照 catplay rtcp_timesync.rs 的线格式）。 */
class TimingServerTest {
    @Test
    fun concurrentStartsCreateOnlyOneOwnedSocket() {
        val socketCreations = AtomicInteger()
        val server =
            TimingServer(
                socketFactory = {
                    socketCreations.incrementAndGet()
                    // Widen the old check-then-bind race so competing callers overlap.
                    Thread.sleep(25)
                    DatagramSocket().apply { reuseAddress = true }
                },
            )
        val callers = 12
        val ready = CountDownLatch(callers)
        val start = CountDownLatch(1)
        val done = CountDownLatch(callers)
        val ports = ConcurrentLinkedQueue<Int>()
        val failures = ConcurrentLinkedQueue<Throwable>()

        repeat(callers) {
            Thread {
                try {
                    ready.countDown()
                    check(start.await(2, TimeUnit.SECONDS))
                    check(server.start())
                    ports.add(server.port)
                } catch (error: Throwable) {
                    failures.add(error)
                } finally {
                    done.countDown()
                }
            }.start()
        }

        assertTrue("all callers became ready", ready.await(2, TimeUnit.SECONDS))
        start.countDown()
        assertTrue("all starts completed", done.await(5, TimeUnit.SECONDS))
        assertTrue("start failures: $failures", failures.isEmpty())
        assertEquals("one socket is created and owned", 1, socketCreations.get())
        assertEquals("all callers observe the same bound port", 1, ports.toSet().size)
        assertTrue(server.port > 0)
        server.stop()
        assertEquals(0, server.port)
    }

    @Test
    fun stopWaitsForAnInProgressStartAndClosesItsSocket() {
        val factoryEntered = CountDownLatch(1)
        val allowFactoryToFinish = CountDownLatch(1)
        val startDone = CountDownLatch(1)
        val stopStarted = CountDownLatch(1)
        val stopDone = CountDownLatch(1)
        val startResult = AtomicBoolean()
        val failure = AtomicReference<Throwable?>()
        val server =
            TimingServer(
                socketFactory = {
                    factoryEntered.countDown()
                    check(allowFactoryToFinish.await(2, TimeUnit.SECONDS))
                    DatagramSocket().apply { reuseAddress = true }
                },
            )

        Thread {
            try {
                startResult.set(server.start())
            } catch (error: Throwable) {
                failure.set(error)
            } finally {
                startDone.countDown()
            }
        }.start()
        assertTrue("socket factory entered", factoryEntered.await(2, TimeUnit.SECONDS))

        Thread {
            try {
                stopStarted.countDown()
                server.stop()
            } catch (error: Throwable) {
                failure.compareAndSet(null, error)
            } finally {
                stopDone.countDown()
            }
        }.start()
        assertTrue("stop caller started", stopStarted.await(2, TimeUnit.SECONDS))
        assertTrue("stop is serialized behind start", !stopDone.await(100, TimeUnit.MILLISECONDS))

        allowFactoryToFinish.countDown()
        assertTrue("start completed", startDone.await(2, TimeUnit.SECONDS))
        assertTrue("stop completed", stopDone.await(2, TimeUnit.SECONDS))
        assertTrue("start failures: $failure", failure.get() == null)
        assertTrue(startResult.get())
        assertEquals("stop closes the socket published by start", 0, server.port)
    }

    @Test
    fun boundServerAnswersARealUdpTimesyncRequest() {
        val server = TimingServer()
        assertTrue(server.start())
        try {
            val request = ByteArray(32)
            request[0] = (2 shl 6).toByte()
            request[1] = 0xD2.toByte()
            request[3] = 7
            val transmitTime = TimingServer.ntpNow()
            transmitTime.copyInto(request, destinationOffset = 24)

            DatagramSocket().use { client ->
                client.soTimeout = 2_000
                client.send(
                    DatagramPacket(
                        request,
                        request.size,
                        InetAddress.getLoopbackAddress(),
                        server.port,
                    ),
                )
                val response = DatagramPacket(ByteArray(64), 64)
                client.receive(response)
                assertEquals(32, response.length)
                assertEquals(0xD3.toByte(), response.data[1])
                assertArrayEquals(transmitTime, response.data.copyOfRange(8, 16))
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun stopAllowsTheSameServerToRestart() {
        val server = TimingServer()

        assertTrue(server.start())
        assertTrue(server.port > 0)
        server.stop()
        assertEquals(0, server.port)

        assertTrue(server.start())
        assertTrue(server.port > 0)
        server.stop()
        assertEquals(0, server.port)
    }

    @Test
    fun ntpEncodingRoundTrips() {
        val values = listOf(0L, 123_456_789L, 999_999_999L, 1_000_000_000L, 12_345_678_901_234L)
        for (nanos in values) {
            val packed = ByteBuffer.wrap(TimingServer.ntpFromNanos(nanos)).long
            val secs = packed shr 32
            val fracNanos = ((packed and 0xFFFF_FFFFL) * 1_000_000_000L) shr 32
            val back = secs * 1_000_000_000L + fracNanos
            // 分数位定点化有截断：catplay 同款测试允许 ±1ns
            assertTrue("nanos=$nanos back=$back", Math.abs(back - nanos) <= 1)
        }
    }

    @Test
    fun ntpNowUsesNtpEpoch() {
        // 使用 NTP 纪元，同时覆盖 DiPlay 对较短 BigInteger 编码越界的兼容场景。
        val packed = ByteBuffer.wrap(TimingServer.ntpNow()).long
        val secs = packed ushr 32
        val expected = System.currentTimeMillis() / 1000L + 2_208_988_800L
        assertTrue("packed=$packed", packed < 0)
        assertTrue("secs=$secs expected=$expected", Math.abs(secs - expected) <= 2)
    }

    @Test
    fun respondsToTimesyncRequestEchoingT3() {
        val request = ByteArray(32)
        request[0] = (2 shl 6).toByte()
        request[1] = 0xD2.toByte()
        request[2] = 0
        request[3] = 7
        val clientNanos = 987_654_321L
        val packed = ByteBuffer.wrap(TimingServer.ntpFromNanos(clientNanos)).long
        for (index in 0 until 8) {
            request[24 + index] = (packed ushr (8 * (7 - index))).toByte()
        }

        val response = TimingServer.buildResponse(request, nowNanos = 5_000_000_000L)
        assertNotNull(response)
        response!!
        assertEquals(32, response.size)
        assertEquals((2 shl 6).toByte(), response[0])
        assertEquals(0xD3.toByte(), response[1])
        assertEquals(7, ((response[2].toInt() and 0xFF) shl 8) or (response[3].toInt() and 0xFF))
        // t1 = 回显请求的 t3
        assertArrayEquals(request.copyOfRange(24, 32), response.copyOfRange(8, 16))
        // t2 = t3 = 本地 5s 的 NTP 编码
        val expected = TimingServer.ntpFromNanos(5_000_000_000L)
        assertArrayEquals(expected, response.copyOfRange(16, 24))
        assertArrayEquals(expected, response.copyOfRange(24, 32))
    }

    @Test
    fun rejectsNonTimesyncPackets() {
        assertNull(TimingServer.buildResponse(ByteArray(8), 0))
        assertNull(TimingServer.buildResponse(ByteArray(32), 0)) // 全零：version=0

        val badVersion = ByteArray(32)
        badVersion[0] = (3 shl 6).toByte()
        badVersion[1] = 0xD2.toByte()
        assertNull(TimingServer.buildResponse(badVersion, 0))

        val responsePt = ByteArray(32)
        responsePt[0] = (2 shl 6).toByte()
        responsePt[1] = 0xD3.toByte() // 应答类型不该被再应答
        assertNull(TimingServer.buildResponse(responsePt, 0))
    }
}
