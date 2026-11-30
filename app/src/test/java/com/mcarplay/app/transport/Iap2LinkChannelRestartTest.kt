package com.mcarplay.app.transport

import com.mcarplay.app.iap2.Iap2LinkEngine
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Iap2LinkChannelRestartTest {
    @Test
    fun closeDiscardsAlreadyBufferedControls() {
        val pair = InMemoryStreamPair()
        val phone = Iap2LinkChannel(pair.sideA, name = "close-phone")
        val peer = Iap2LinkChannel(pair.sideB, name = "close-peer")
        try {
            assertTrue(phone.awaitReady(5_000))
            assertTrue(peer.awaitReady(5_000))
            val baseline = phone.peerFrameCount()
            assertTrue(peer.sendControl(byteArrayOf(9, 9, 9)))
            val deadline = System.nanoTime() + 2_000_000_000L
            while (phone.peerFrameCount() <= baseline && System.nanoTime() < deadline) Thread.sleep(5)
            assertTrue(phone.peerFrameCount() > baseline)
            phone.close()
            assertTrue(phone.recvControl(0) == null)
            assertTrue(phone.recvControl(2_000) == null)
        } finally {
            phone.close()
            peer.close()
        }
    }

    @Test
    fun cancellationInterruptsBlockedWriteWithoutWaitingForChannelMonitor() {
        val pair = InMemoryStreamPair()
        val blockWrites =
            java.util.concurrent.atomic
                .AtomicBoolean(false)
        val writeEntered = java.util.concurrent.CountDownLatch(1)
        val transportClosed = java.util.concurrent.CountDownLatch(1)
        val writeFinished = java.util.concurrent.CountDownLatch(1)
        val closeFinished = java.util.concurrent.CountDownLatch(1)
        val accepted =
            java.util.concurrent.atomic
                .AtomicBoolean(true)
        val blockedStream =
            object : DuplexStream by pair.sideA {
                override fun write(bytes: ByteArray) {
                    if (blockWrites.get()) {
                        writeEntered.countDown()
                        transportClosed.await(5, java.util.concurrent.TimeUnit.SECONDS)
                        throw java.io.IOException("cancelled blocked write")
                    }
                    pair.sideA.write(bytes)
                }

                override fun close() {
                    transportClosed.countDown()
                    pair.sideA.close()
                }
            }
        val phone = Iap2LinkChannel(blockedStream, name = "cancel-phone")
        val peer = Iap2LinkChannel(pair.sideB, name = "cancel-peer")
        try {
            assertTrue(phone.awaitReady(5_000))
            assertTrue(peer.awaitReady(5_000))
            blockWrites.set(true)
            Thread {
                accepted.set(phone.sendControl(byteArrayOf(9, 9, 9)))
                writeFinished.countDown()
            }.apply {
                isDaemon = true
                start()
            }
            assertTrue(writeEntered.await(2, java.util.concurrent.TimeUnit.SECONDS))
            Thread {
                phone.close()
                closeFinished.countDown()
            }.apply {
                isDaemon = true
                start()
            }
            assertTrue(closeFinished.await(2, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue(writeFinished.await(2, java.util.concurrent.TimeUnit.SECONDS))
            assertFalse(accepted.get())
            assertTrue(phone.awaitTerminated(2_000))
            assertTrue(phone.terminationReason == null)
        } finally {
            transportClosed.countDown()
            phone.close()
            peer.close()
        }
    }

    @Test
    fun sendFailsImmediatelyWhenTransportWriteFails() {
        val pair = InMemoryStreamPair()
        val failWrites =
            java.util.concurrent.atomic
                .AtomicBoolean(false)
        val failingStream =
            object : DuplexStream by pair.sideA {
                override fun write(bytes: ByteArray) {
                    if (failWrites.get()) throw java.io.IOException("injected write failure")
                    pair.sideA.write(bytes)
                }
            }
        val phone = Iap2LinkChannel(failingStream, name = "write-failure-phone")
        val peer = Iap2LinkChannel(pair.sideB, name = "write-failure-peer")
        try {
            assertTrue(phone.awaitReady(5_000))
            assertTrue(peer.awaitReady(5_000))
            failWrites.set(true)
            assertFalse(phone.sendControl(byteArrayOf(9, 9, 9)))
            assertTrue(phone.awaitTerminated(2_000))
            assertTrue(phone.terminationReason?.contains("injected write failure") == true)
        } finally {
            phone.close()
            peer.close()
        }
    }

    @Test
    fun reliableReceiptTracksRealPeerAckAndSequenceAcrossThreadedLoopback() {
        val pair = InMemoryStreamPair()
        val phone = Iap2LinkChannel(pair.sideA, name = "receipt-phone")
        val peer = Iap2LinkChannel(pair.sideB, name = "receipt-peer")
        try {
            assertTrue(phone.awaitReady(5_000))
            assertTrue(peer.awaitReady(5_000))
            val submission = phone.submitObservedControl(byteArrayOf(9, 9, 9))!!
            assertNotNull(peer.recvControl(2_000))
            val deadline = System.nanoTime() + 2_000_000_000L
            while (phone.snapshot(submission.second).receiptState != Iap2LinkEngine.ControlReceipt.State.PEER_ACKED &&
                System.nanoTime() < deadline
            ) {
                Thread.sleep(5)
            }
            val after = phone.snapshot(submission.second)
            assertTrue(after.receiptState == Iap2LinkEngine.ControlReceipt.State.PEER_ACKED)
            assertTrue(after.peerFrames > submission.first.peerFrames)
            assertTrue(after.receiptLocalWriteCompleted == true)
            assertTrue(after.receiptSequence != null)
            assertTrue(after.receiptSequence == submission.second.sequence)
        } finally {
            phone.close()
            peer.close()
        }
    }

    @Test
    fun awaitObservedAckReturnsOnlyAfterTheExactPeerAcknowledgement() {
        val pair = InMemoryStreamPair()
        val phone = Iap2LinkChannel(pair.sideA, name = "await-ack-phone")
        val peer = Iap2LinkChannel(pair.sideB, name = "await-ack-peer")
        try {
            assertTrue(phone.awaitReady(5_000))
            assertTrue(peer.awaitReady(5_000))
            val submission = phone.submitObservedControl(byteArrayOf(9, 8, 7))!!
            val state = phone.awaitObservedAck(submission.second, 2_000L)
            assertTrue(state == Iap2LinkEngine.ControlReceipt.State.PEER_ACKED)
            assertTrue(submission.second.sequence != null)
            assertTrue(submission.second.firstSentAtMillis != null)
            assertTrue(phone.remainingObservedAckBudgetMillis(submission.second) == 0L)
        } finally {
            phone.close()
            peer.close()
        }
    }

    @Test
    fun observedSubmissionPreservesEvidenceWhenWriteThrows() {
        val pair = InMemoryStreamPair()
        val failWrites =
            java.util.concurrent.atomic
                .AtomicBoolean(false)
        val stream =
            object : DuplexStream by pair.sideA {
                override fun write(bytes: ByteArray) {
                    if (failWrites.get()) throw java.io.IOException("injected observed write failure")
                    pair.sideA.write(bytes)
                }
            }
        val phone = Iap2LinkChannel(stream)
        val peer = Iap2LinkChannel(pair.sideB)
        try {
            assertTrue(phone.awaitReady(5_000))
            assertTrue(peer.awaitReady(5_000))
            failWrites.set(true)
            val submission = phone.submitObservedControl(byteArrayOf(9, 9, 9))!!
            val after = phone.snapshot(submission.second)
            assertFalse(after.alive)
            assertTrue(after.receiptState == Iap2LinkEngine.ControlReceipt.State.ENDED)
            assertTrue(after.receiptEndedFrom == Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED)
            assertTrue(after.receiptLocalWriteCompleted == false)
            assertTrue(after.terminationReason?.contains("injected observed write failure") == true)
        } finally {
            phone.close()
            peer.close()
        }
    }

    @Test
    fun snapshotSeparatesPeerAckOnlyFromPeerPayloadFrames() {
        val pair = InMemoryStreamPair()
        val phone = Iap2LinkChannel(pair.sideA, name = "evidence-phone")
        val peer = Iap2LinkChannel(pair.sideB, name = "evidence-peer")
        try {
            assertTrue(phone.awaitReady(5_000))
            assertTrue(peer.awaitReady(5_000))
            val baseline = phone.snapshot()

            assertTrue(phone.sendControl(byteArrayOf(9, 8, 7)))
            assertNotNull(peer.recvControl(2_000))
            val ackDeadline = System.nanoTime() + 2_000_000_000L
            while (phone.snapshot().peerAckOnlyFrames == baseline.peerAckOnlyFrames && System.nanoTime() < ackDeadline) {
                Thread.sleep(5)
            }
            val afterAck = phone.snapshot()
            assertTrue(afterAck.peerAckOnlyFrames > baseline.peerAckOnlyFrames)
            assertTrue(afterAck.peerPayloadFrames == baseline.peerPayloadFrames)

            assertTrue(peer.sendControl(byteArrayOf(6, 5, 4)))
            assertNotNull(phone.recvControl(2_000))
            val payloadDeadline = System.nanoTime() + 2_000_000_000L
            while (phone.snapshot().peerPayloadFrames == baseline.peerPayloadFrames && System.nanoTime() < payloadDeadline) {
                Thread.sleep(5)
            }
            val afterPayload = phone.snapshot()
            assertTrue(afterPayload.peerPayloadFrames > baseline.peerPayloadFrames)
        } finally {
            phone.close()
            peer.close()
        }
    }

    @Test
    fun newSynClosesTheChannelAndSurfacesTheRestartReason() {
        val pair = InMemoryStreamPair()
        val phoneChannel = Iap2LinkChannel(pair.sideA, name = "phone-restart")
        val accessoryChannel = Iap2LinkChannel(pair.sideB, name = "accessory-restart")
        try {
            assertTrue(phoneChannel.awaitReady(5_000))
            assertTrue(accessoryChannel.awaitReady(5_000))
            // 链路先承载一条控制消息：此后的新 SYN 不再可能只是协商期重试
            // （协商期同表重试应重新回显，见 Iap2LinkEngineTest）。
            assertTrue(phoneChannel.sendControl(byteArrayOf(9, 9, 9)))
            assertNotNull("控制消息应先送达", accessoryChannel.recvControl(2_000))

            // 车机侧用新的 SYN 序号重开协商。链路必须明确终止，而不是让上层请求
            // 继续排队到未确认超时。
            pair.sideB.write(synFrame(peerSequence = 161))

            assertTrue("新 SYN 应关闭旧链路", phoneChannel.awaitTerminated(2_000))
            assertTrue(
                "关闭原因必须可被上层看到：${phoneChannel.terminationReason}",
                phoneChannel.terminationReason?.contains("restarted iAP2 negotiation") == true,
            )
            assertFalse("旧链路不能继续发送", phoneChannel.sendControl(byteArrayOf(1, 2, 3)))
        } finally {
            phoneChannel.close()
            accessoryChannel.close()
        }
    }

    @Test
    fun retiredLinkCannotPublishEndpointEvenAfterEarlierLiveSnapshot() {
        val pair = InMemoryStreamPair()
        val phone = Iap2LinkChannel(pair.sideA)
        val peer = Iap2LinkChannel(pair.sideB)
        try {
            assertTrue(phone.awaitReady(5_000))
            assertTrue(peer.awaitReady(5_000))
            phone.requireLiveForHandoff()
            assertTrue(phone.sendControl(byteArrayOf(9, 9, 9)))
            assertNotNull(peer.recvControl(2_000))
            assertTrue(phone.snapshot().alive)
            pair.sideB.write(synFrame(peerSequence = 161))
            assertTrue(phone.awaitTerminated(2_000))
            val error = runCatching { phone.requireLiveForHandoff() }.exceptionOrNull()
            assertTrue(error is java.io.IOException)
            assertTrue(error?.message?.contains("restarted iAP2 negotiation") == true)
        } finally {
            phone.close()
            peer.close()
        }
    }

    /** Construct a marker + SYN frame with a changed sequence and repaired header checksum. */
    private fun synFrame(peerSequence: Int): ByteArray {
        val template = Iap2LinkEngine()
        template.start(0)
        val raw = template.takeOutput()
        val synOffset = Iap2LinkEngine.MARKER.size
        raw[synOffset + 5] = peerSequence.toByte()
        var sum = 0
        for (index in synOffset until synOffset + 8) sum += raw[index].toInt() and 0xFF
        raw[synOffset + 8] = (-sum and 0xFF).toByte()
        return raw
    }
}
