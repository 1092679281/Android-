package com.mcarplay.app.iap2

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 两个链路引擎通过直接交换输出字节完成握手与数据往返（无线程、无 I/O）。 */
class Iap2LinkEngineTest {
    @Test
    fun conservativeWindowQueuesExtraFramesAndIgnoresFutureAck() {
        val phone = normalHandshake(peerWindow = 5).phone
        phone.takeOutput()
        val syncSeq =
            phone.javaClass
                .getDeclaredField("sentSequence")
                .apply { isAccessible = true }
                .getInt(phone)
        phone.feed(ackFor(syncSeq), tick())
        phone.takeOutput()
        phone.enableConservativeStartup()
        repeat(7) { assertTrue(phone.sendControl(Iap2Csm.encode(0x5000 + it), tick())) }
        val first = parseFrames(phone.takeOutput())
        assertEquals(5, first.size)
        phone.feed(ackFor(first.last().sequence + 1), tick())
        assertTrue(phone.takeOutput().isEmpty())
        phone.feed(ackFor(first[1].sequence), tick())
        val next = parseFrames(phone.takeOutput())
        assertEquals(2, next.size)
        assertEquals((first.last().sequence + 1) and 255, next.first().sequence)
        phone.feed(ackFor(next.last().sequence), tick())
        assertTrue(phone.takeOutput().isEmpty())
    }

    @Test
    fun observedControlRefusesPeerThatNegotiatedNoRetransmissions() {
        val phone = normalHandshake(peerWindow = 5, peerRetransmissions = 0).phone
        phone.takeOutput()
        assertNull(phone.sendObservedControl(Iap2Csm.encode(0x4300), tick()))
        assertTrue(phone.takeOutput().isEmpty())
    }

    @Test
    fun conservativeWindowDoesNotChangeZeroRetransmissionLink() {
        val phone = normalHandshake(peerWindow = 5, peerRetransmissions = 0).phone
        phone.takeOutput()
        phone.enableConservativeStartup()
        repeat(7) { assertTrue(phone.sendControl(Iap2Csm.encode(0x5000 + it), tick())) }
        assertEquals(7, parseFrames(phone.takeOutput()).size)
    }

    @Test
    fun probeRepliesAreBoundedAndNeverReplayControl() {
        val phone = normalHandshake().phone
        phone.takeOutput()
        phone.enableConservativeStartup()
        phone.feed(Iap2LinkEngine.MARKER, 100L)
        assertTrue(phone.takeOutput().isEmpty())
        val receipt = phone.sendObservedControl(Iap2Csm.encode(0x4300), 200L)!!
        val seq = parseFrames(phone.takeOutput()).single().sequence
        repeat(8) { phone.feed(Iap2LinkEngine.MARKER, 1_000L + it * 1_000L) }
        assertArrayEquals(Iap2LinkEngine.MARKER + Iap2LinkEngine.MARKER, phone.takeOutput())
        assertEquals(2, phone.startupProbeReplies)
        assertEquals(Iap2LinkEngine.State.NORMAL, phone.state)
        assertEquals(Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED, receipt.state)
        phone.feed(ackFor(seq), 10_000L)
        assertEquals(Iap2LinkEngine.ControlReceipt.State.PEER_ACKED, receipt.state)
        phone.feed(Iap2LinkEngine.MARKER, 11_000L)
        assertTrue(phone.takeOutput().isEmpty())
    }

    @Test
    fun e2lbCanDisableSpeculativeDetectMarkerRepliesWithoutDisablingReliableAck() {
        val phone = normalHandshake().phone
        phone.takeOutput()
        phone.enableConservativeStartup(replyToDetect = false)
        val receipt = phone.sendObservedControl(Iap2Csm.encode(0x4300), tick())!!
        val sent = parseFrames(phone.takeOutput()).single()

        repeat(9) { phone.feed(Iap2LinkEngine.MARKER, 1_000L + it * 1_000L) }

        assertTrue("E2LB must not inject a standalone marker while awaiting 0x4300 ACK", phone.takeOutput().isEmpty())
        assertEquals(Iap2LinkEngine.State.NORMAL, phone.state)
        assertEquals(Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED, receipt.state)

        phone.feed(ackFor(sent.sequence), 11_000L)
        assertEquals(Iap2LinkEngine.ControlReceipt.State.PEER_ACKED, receipt.state)
    }

    @Test
    fun validAckInSameReadCancelsProbeAndUnscopedEngineDoesNotReply() {
        val phone = normalHandshake().phone
        phone.takeOutput()
        val sentAt = tick()
        val receipt = phone.sendObservedControl(Iap2Csm.encode(0x4300), sentAt)!!
        val seq = parseFrames(phone.takeOutput()).single().sequence
        repeat(8) { phone.feed(Iap2LinkEngine.MARKER, tick()) }
        assertTrue(phone.takeOutput().isEmpty())
        phone.enableConservativeStartup()
        val burst = Iap2LinkEngine.MARKER + Iap2LinkEngine.MARKER + Iap2LinkEngine.MARKER
        phone.feed(burst + ackFor(seq), 10_000L)
        assertEquals(Iap2LinkEngine.ControlReceipt.State.PEER_ACKED, receipt.state)
        assertEquals(0, phone.startupProbeReplies)
        assertTrue(phone.takeOutput().isEmpty())
    }

    @Test
    fun corruptedProbeStreakCannotTriggerReply() {
        val phone = normalHandshake().phone
        phone.takeOutput()
        phone.enableConservativeStartup()
        phone.sendObservedControl(Iap2Csm.encode(0x4300), tick())!!
        phone.takeOutput()
        repeat(2) { phone.feed(Iap2LinkEngine.MARKER, tick()) }
        // Noise splits the streak; only complete consecutive markers are evidence.
        phone.feed(byteArrayOf(1, 2) + Iap2LinkEngine.MARKER, tick())
        assertTrue(phone.takeOutput().isEmpty())
        phone.feed(Iap2LinkEngine.MARKER, tick())
        assertTrue(phone.takeOutput().isEmpty())
        phone.feed(Iap2LinkEngine.MARKER, tick())
        assertArrayEquals(Iap2LinkEngine.MARKER, phone.takeOutput())
    }

    @Test
    fun malformedInitialSynCannotBeAdoptedOrEchoed() {
        val phone = Iap2LinkEngine()
        phone.start(0)
        phone.takeOutput()

        phone.feed(synFrameWithMaxOutgoing(peerSequence = 161, maxOutgoing = 0), tick())

        assertEquals(Iap2LinkEngine.State.NEGOTIATING, phone.state)
        assertTrue(phone.peerSynchronization == null)
        assertTrue(phone.takeOutput().isEmpty())
    }

    @Test
    fun synchronizationFrameOnNonZeroSessionIsRejected() {
        val phone = Iap2LinkEngine()
        phone.start(0)
        phone.takeOutput()

        phone.feed(mutateSynFrame(synFrame(161), sessionId = 1), tick())

        assertEquals(Iap2LinkEngine.State.NEGOTIATING, phone.state)
        assertTrue(phone.peerSynchronization == null)
        assertTrue(phone.takeOutput().isEmpty())
    }

    @Test
    fun synchronizationFrameWithUnexpectedControlFlagsIsRejected() {
        val phone = Iap2LinkEngine()
        phone.start(0)
        phone.takeOutput()

        phone.feed(mutateSynFrame(synFrame(161), control = 0xA0), tick())

        assertEquals(Iap2LinkEngine.State.NEGOTIATING, phone.state)
        assertTrue(phone.peerSynchronization == null)
        assertTrue(phone.takeOutput().isEmpty())
    }

    @Test
    fun malformedRestartSynCannotRetireNormalLink() {
        val phone = normalHandshake().phone
        phone.rebuildOnNewSyn = true
        phone.sendControl(Iap2Csm.encode(0x5000), tick())
        phone.takeOutput()
        phone.feed(synFrameWithMaxOutgoing(peerSequence = 161, maxOutgoing = 0), tick())
        assertFalse(phone.isDead)
        assertTrue(phone.takeOutput().isEmpty())
        phone.feed(synFrame(peerSequence = 162), tick())
        assertTrue(phone.isDead)
    }

    @Test
    fun boundedBacklogEndsWithoutUnboundedMemoryGrowth() {
        val phone = normalHandshake().phone
        phone.takeOutput()
        phone.enableConservativeStartup()
        repeat(270) { phone.sendControl(Iap2Csm.encode(0x5000), tick()) }
        assertTrue(phone.isDead)
        assertTrue(phone.takeOutput().isEmpty())
        assertFalse(phone.sendControl(Iap2Csm.encode(0x5000), tick()))
    }

    @Test
    fun threeR44DetectThenNewSynWindowsRetireWithoutFalseAck() {
        // Synthetic replay of log ordering, not captured wire bytes.
        for (peerSequence in listOf(118, 165, 187)) {
            val phone = normalHandshake().phone
            phone.rebuildOnNewSyn = true
            phone.enableConservativeStartup()
            phone.takeOutput()
            val receipt = phone.sendObservedControl(Iap2Csm.encode(0x4300), 100L)!!
            assertEquals(1, parseFrames(phone.takeOutput()).size)
            repeat(3) { phone.feed(Iap2LinkEngine.MARKER, 300L + it * 1_000L) }
            assertArrayEquals(Iap2LinkEngine.MARKER, phone.takeOutput())
            phone.feed(synFrame(peerSequence), 2_350L)
            assertTrue(phone.isDead)
            assertEquals(Iap2LinkEngine.ControlReceipt.State.ENDED, receipt.state)
            assertEquals(Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED, receipt.endedFrom)
            assertTrue(phone.takeOutput().isEmpty())
            assertFalse(phone.sendControl(Iap2Csm.encode(0x4300), 2_400L))
        }
    }

    private fun ackFor(seq: Int): ByteArray =
        ackFrame().apply {
            this[6] = seq.toByte()
            this[8] = (-take(8).sumOf { it.toInt() and 255 }).toByte()
        }

    @Test
    fun observedControlNeedsItsOwnValidCumulativeAck() {
        val phone = normalHandshake().phone
        phone.takeOutput()
        val sentAt = tick()
        val receipt = phone.sendObservedControl(Iap2Csm.encode(0x4300), sentAt)!!
        val seq = parseFrames(phone.takeOutput()).single().sequence

        fun ack(value: Int) =
            ackFrame().apply {
                this[6] = (value and 255).toByte()
                this[8] = (-take(8).sumOf { it.toInt() and 255 }).toByte()
            }
        assertEquals(Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED, receipt.state)
        phone.feed(ack(seq - 1), tick())
        phone.feed(ack(seq + 1), tick())
        repeat(8) { phone.feed(Iap2LinkEngine.MARKER, tick()) }
        assertEquals(Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED, receipt.state)
        assertEquals(sentAt + 4_000L, phone.nextDeadlineMillis())
        phone.advanceTime(sentAt + 4_000L)
        val retry = parseFrames(phone.takeOutput()).single()
        assertEquals(seq, retry.sequence)
        assertEquals(Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED, receipt.state)
        phone.feed(ack(seq), sentAt + 4_001L)
        assertEquals(Iap2LinkEngine.ControlReceipt.State.PEER_ACKED, receipt.state)
        assertEquals(null, phone.nextDeadlineMillis())
    }

    @Test
    fun observedAvailabilityUsesBoundedReliableRetransmissionBudget() {
        val phone = normalHandshake().phone
        phone.takeOutput()
        val receipt = phone.sendObservedControl(Iap2Csm.encode(0x4300), 100L)!!
        val first = parseFrames(phone.takeOutput()).single()
        repeat(4) {
            val deadline = phone.nextDeadlineMillis()!!
            phone.advanceTime(deadline)
            val retry = parseFrames(phone.takeOutput()).single()
            assertEquals(first.sequence, retry.sequence)
            assertEquals(first.frameLength, retry.frameLength)
            assertEquals(Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED, receipt.state)
        }
        val finalDeadline = phone.nextDeadlineMillis()!!
        phone.advanceTime(finalDeadline)
        assertTrue(phone.isDead)
        assertTrue(phone.takeOutput().isEmpty())
        assertEquals(Iap2LinkEngine.ControlReceipt.State.ENDED, receipt.state)
        assertEquals(Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED, receipt.endedFrom)
    }

    @Test
    fun laterReliableSendDoesNotPostponeOldestRetransmission() {
        val phone = normalHandshake().phone
        phone.takeOutput()
        assertTrue(phone.sendControl(Iap2Csm.encode(0x5001), 100L))
        val first = parseFrames(phone.takeOutput()).single()
        assertTrue(phone.sendControl(Iap2Csm.encode(0x5002), 3_900L))
        phone.takeOutput()
        assertEquals(4_100L, phone.nextDeadlineMillis())
        phone.advanceTime(4_100L)
        val retried = parseFrames(phone.takeOutput()).single()
        assertEquals(first.sequence, retried.sequence)
        assertEquals(first.frameLength, retried.frameLength)
        phone.feed(ackFor(first.sequence), 4_101L)
        assertEquals(7_900L, phone.nextDeadlineMillis())
    }

    @Test
    fun lateSynchronizationAckCannotConfirmObservedAvailability() {
        val handshake = normalHandshake()
        val phone = handshake.phone
        phone.takeOutput()
        val receipt = phone.sendObservedControl(Iap2Csm.encode(0x4300), tick())!!
        val sequence = parseFrames(phone.takeOutput()).single().sequence
        val lateSynAck = mutateSynFrame(handshake.accessorySyn, control = 0xC0)
        // Valid checksum, session table, and in-window ACK; wrong protocol phase.
        lateSynAck[12] = sequence.toByte()
        lateSynAck[14] = (-lateSynAck.sliceArray(6..13).sumOf { it.toInt() and 255 }).toByte()
        phone.feed(lateSynAck, tick())
        assertEquals(Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED, receipt.state)
        assertEquals(Iap2LinkEngine.State.NORMAL, phone.state)
        phone.feed(ackFor(sequence), tick())
        assertEquals(Iap2LinkEngine.ControlReceipt.State.PEER_ACKED, receipt.state)
    }

    @Test
    fun observedControlDoesNotConfirmWhileStillQueued() {
        val phone = normalHandshake().phone
        phone.takeOutput()
        val syncSeq =
            phone.javaClass
                .getDeclaredField("sentSequence")
                .apply { isAccessible = true }
                .getInt(phone)
        phone.feed(
            ackFrame().apply {
                this[6] = syncSeq.toByte()
                this[8] = (-take(8).sumOf { it.toInt() and 255 }).toByte()
            },
            tick(),
        )
        val window =
            phone.javaClass
                .getDeclaredField("declaredMaxOutgoing")
                .apply { isAccessible = true }
                .getInt(phone)
        repeat(window) { assertTrue(phone.sendControl(Iap2Csm.encode(0x5000), tick())) }
        val sent = parseFrames(phone.takeOutput())
        assertEquals(window, sent.size)
        val last = sent.last().sequence
        val receipt = phone.sendObservedControl(Iap2Csm.encode(0x4300), tick())!!
        assertEquals(Iap2LinkEngine.ControlReceipt.State.QUEUED, receipt.state)
        assertTrue(phone.takeOutput().isEmpty())

        fun ack(value: Int) =
            ackFrame().apply {
                this[6] = (value and 255).toByte()
                this[8] = (-take(8).sumOf { it.toInt() and 255 }).toByte()
            }
        phone.feed(ack(last), tick())
        assertEquals(Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED, receipt.state)
        val seq = parseFrames(phone.takeOutput()).single().sequence
        phone.feed(ack(last), tick())
        assertEquals(Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED, receipt.state)
        phone.feed(ack(seq), tick())
        assertEquals(Iap2LinkEngine.ControlReceipt.State.PEER_ACKED, receipt.state)
    }

    @Test
    fun observedControlRemainsCorrectAcrossSequenceWrapAndLinkEnd() {
        val phone = normalHandshake().phone
        phone.takeOutput()
        repeat(300) {
            val receipt = phone.sendObservedControl(Iap2Csm.encode(0x4300), tick())!!
            val seq = parseFrames(phone.takeOutput()).single().sequence
            val ack =
                ackFrame().apply {
                    this[6] = seq.toByte()
                    this[8] = (-take(8).sumOf { it.toInt() and 255 }).toByte()
                }
            phone.feed(ack, tick())
            assertEquals(Iap2LinkEngine.ControlReceipt.State.PEER_ACKED, receipt.state)
        }
        val outstanding = phone.sendObservedControl(Iap2Csm.encode(0x4300), tick())!!
        phone.feedEof()
        assertEquals(Iap2LinkEngine.ControlReceipt.State.ENDED, outstanding.state)
        assertEquals(Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED, outstanding.endedFrom)
    }

    @Test
    fun restartedStartupPreservesUnacknowledgedGeneratedEvidence() {
        val phone = normalHandshake().phone
        phone.rebuildOnNewSyn = true
        phone.enableConservativeStartup()
        phone.takeOutput()
        val receipt = phone.sendObservedControl(Iap2Csm.encode(0x4300), tick())!!
        phone.takeOutput()
        repeat(3) { phone.feed(Iap2LinkEngine.MARKER, 1000L * (it + 1)) }
        assertArrayEquals(Iap2LinkEngine.MARKER, phone.takeOutput())
        phone.feed(synFrame(187), 3100L)
        assertTrue(phone.isDead)
        assertEquals(Iap2LinkEngine.ControlReceipt.State.ENDED, receipt.state)
        assertEquals(Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED, receipt.endedFrom)
        phone.feedEof()
        assertEquals(Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED, receipt.endedFrom)
    }

    @Test
    fun queuedReceiptEndDoesNotPretendFrameWasGenerated() {
        val phone = normalHandshake().phone
        phone.enableConservativeStartup()
        phone.takeOutput()
        repeat(4) { assertTrue(phone.sendControl(Iap2Csm.encode(0x5000), tick())) }
        val receipt = phone.sendObservedControl(Iap2Csm.encode(0x4300), tick())!!
        assertEquals(Iap2LinkEngine.ControlReceipt.State.QUEUED, receipt.state)
        phone.feedEof()
        assertEquals(Iap2LinkEngine.ControlReceipt.State.ENDED, receipt.state)
        assertEquals(Iap2LinkEngine.ControlReceipt.State.QUEUED, receipt.endedFrom)
    }

    @Test
    fun malformedDetectPrefixDoesNotHideFollowingValidFrame() {
        val (phone, accessory) = normalHandshake()
        phone.takeOutput()
        accessory.takeOutput()
        assertTrue(accessory.sendControl(Iap2Csm.encode(0x5000), tick()))
        val valid = accessory.takeOutput()
        val before = phone.parserStats().detectMarkers
        phone.feed(byteArrayOf(0xFF.toByte(), 0x55, 0xFF.toByte()), tick())
        phone.feed(valid, tick())
        assertEquals(1, pollControls(phone).size)
        assertEquals(before, phone.parserStats().detectMarkers)
    }

    @Test
    fun invalidAcknowledgementsNeverRemoveUnsentOrUnconfirmedPackets() {
        val phone = normalHandshake().phone

        fun field(name: String): Any? =
            phone.javaClass
                .getDeclaredField(name)
                .apply { isAccessible = true }
                .get(phone)

        fun outstanding(): Int = (field("unacknowledged") as List<*>).size

        fun watermark(): Int = field("lastSentAcknowledged") as Int

        fun ack(sequence: Int) =
            ackFrame().apply {
                this[6] = sequence.toByte()
                this[8] = (-take(8).sumOf { it.toInt() and 255 }).toByte()
            }
        val initial = watermark()
        repeat(20) { assertTrue(phone.sendControl(Iap2Csm.encode(0x5000), tick())) }
        val lastSent = field("sentSequence") as Int
        phone.takeOutput()
        assertEquals(20, outstanding())
        phone.feed(ack(initial), tick())
        phone.feed(ack((lastSent + 1) and 255), tick())
        phone.feed(ack((initial - 1) and 255), tick())
        assertEquals(20, outstanding())
        assertEquals(initial, watermark())
        phone.feed(ack(lastSent), tick())
        assertEquals(0, outstanding())
        assertEquals(lastSent, watermark())
    }

    @Test
    fun cumulativeAcknowledgementSurvivesSequenceWrap() {
        val phone = normalHandshake().phone

        fun watermark(): Int =
            phone.javaClass
                .getDeclaredField("lastSentAcknowledged")
                .apply { isAccessible = true }
                .get(phone) as Int
        repeat(300) {
            assertTrue(phone.sendControl(Iap2Csm.encode(0x5000), tick()))
            val sent = parseFrames(phone.takeOutput()).single().sequence
            val ack =
                ackFrame().apply {
                    this[6] = sent.toByte()
                    this[8] = (-take(8).sumOf { it.toInt() and 255 }).toByte()
                }
            phone.feed(ack, tick())
            assertEquals(sent, watermark())
        }
    }

    @Test
    fun corruptPayloadFollowedByValidFrameDoesNotLoseTheValidFrame() {
        val sender = Iap2LinkEngine()
        val receiver = Iap2LinkEngine()
        sender.start(0)
        receiver.start(0)
        exchangeUntilNormal(sender, receiver)
        assertTrue(sender.sendControl(Iap2Csm.encode(0x5000), 10))
        val good = sender.takeOutput()
        val corrupt = good.clone().apply { this[lastIndex] = (this[lastIndex].toInt() xor 0x01).toByte() }
        receiver.feed(corrupt + good, 11)
        val messages = pollControls(receiver)
        assertEquals(1, messages.size)
        assertArrayEquals(Iap2Csm.encode(0x5000), messages.single())
        assertEquals(1L, receiver.parserStats().invalidPayloadChecksums)
    }

    @Test
    fun partialDetectAndValidControlFrameRemainAligned() {
        val sender = Iap2LinkEngine()
        val receiver = Iap2LinkEngine()
        sender.start(0)
        receiver.start(0)
        exchangeUntilNormal(sender, receiver)
        assertTrue(sender.sendControl(Iap2Csm.encode(0x5001), 10))
        val good = sender.takeOutput()
        val marker = Iap2LinkEngine.MARKER
        val markersBefore = receiver.parserStats().detectMarkers
        receiver.feed(marker.copyOfRange(0, 2), 11)
        receiver.feed(marker.copyOfRange(2, marker.size) + good, 12)
        assertEquals(markersBefore + 1, receiver.parserStats().detectMarkers)
        assertEquals(1, pollControls(receiver).size)
    }

    @Test
    fun handshakeReachesNormalOnBothSides() {
        val phone = Iap2LinkEngine()
        val accessory = Iap2LinkEngine()

        phone.start(0)
        accessory.start(0)

        exchange(phone, accessory)
        exchange(phone, accessory)
        exchange(phone, accessory)

        assertEquals(Iap2LinkEngine.State.NORMAL, phone.state)
        assertEquals(Iap2LinkEngine.State.NORMAL, accessory.state)
        assertEquals(4, accessory.peerSynchronization?.maxOutgoing)
        assertTrue(phone.peerSynchronization?.sessions?.any { it.id == Iap2LinkEngine.SESSION_CONTROL } == true)
    }

    /**
     * 事件通道形态：车机只反复发 marker、一条同步包都不发（Honda HFT 2026-10-20 实测
     * 60 秒 60 个 marker），说明它卡在探测态、在等**我们**的会话表。
     * 已处于 NEGOTIATING 时 [Iap2LinkEngine.initiate] 必须仍能发出「marker + FF5A SYN」，
     * 双方随即收敛到 NORMAL——这是切歌按键通路的入口。
     */
    @Test
    fun initiateFromNegotiatingSendsMarkerAndSynThenReachesNormal() {
        val phone = Iap2LinkEngine()
        val accessory = Iap2LinkEngine()
        // 双方都是静默待命（只发 marker 不发起协商）
        phone.enterNegotiating()
        accessory.enterNegotiating()

        phone.initiate(0)
        val out = phone.takeOutput()
        assertArrayEquals("首帧必须是 marker", Iap2LinkEngine.MARKER, out.copyOfRange(0, 6))
        val frames = parseFrames(out)
        assertEquals("marker 之后必须紧跟一条同步包", 1, frames.size)
        assertTrue("同步包 control 必须带 SYN 位（0x80）", frames[0].control and 0x80 != 0)

        // 车机侧收到「marker + 本表 SYN」→ 回 SYN|ACK（这就是日志里应当出现的推进）
        accessory.feed(out, tick())
        assertEquals("车机侧收到我们的会话表后必须进入 NORMAL", Iap2LinkEngine.State.NORMAL, accessory.state)
        phone.feed(accessory.takeOutput(), tick())
        assertEquals("实际 phone=${phone.state}", Iap2LinkEngine.State.NORMAL, phone.state)
        assertTrue(
            "双方都必须采纳对方的会话表",
            phone.peerSynchronization != null && accessory.peerSynchronization != null,
        )
    }

    /**
     * 轮次用尽后必须能停手：控制通道上无限 500ms 打点会把车机 CarPlay 栈刷懵，
     * 所以上层按轮次重开、轮次用尽后调 [Iap2LinkEngine.stopNegotiationRetries]。
     * 停手后不得再产出任何出站字节，状态保持 NEGOTIATING（等车机自己发 CSM）。
     */
    @Test
    fun stopNegotiationRetriesSilencesResends() {
        val phone = Iap2LinkEngine()
        phone.enterNegotiating()
        phone.initiate(0)
        phone.takeOutput()

        phone.advanceTime(1_000L)
        assertTrue("未停手时必须仍在重发 marker/同步包", phone.takeOutput().isNotEmpty())

        phone.stopNegotiationRetries()
        phone.advanceTime(60_000L)
        assertTrue("停手后不得再有任何出站字节", phone.takeOutput().isEmpty())
        assertEquals(Iap2LinkEngine.State.NEGOTIATING, phone.state)
    }

    @Test
    fun controlPayloadRoundTripBothDirections() {
        val phone = Iap2LinkEngine()
        val accessory = Iap2LinkEngine()
        phone.start(0)
        accessory.start(0)
        exchangeUntilNormal(phone, accessory)

        val phoneToAccessory = Iap2Csm.encode(0x1D00)
        assertTrue(phone.sendControl(phoneToAccessory, 1))
        exchange(phone, accessory)
        val receivedAtAccessory = pollControls(accessory)
        assertEquals(1, receivedAtAccessory.size)
        assertArrayEquals(phoneToAccessory, receivedAtAccessory[0])

        val accessoryToPhone = Iap2Csm.encode(0x1D01, Iap2Csm.string(0, "CarPlay HU"))
        assertTrue(accessory.sendControl(accessoryToPhone, 2))
        exchange(phone, accessory)
        val receivedAtPhone = pollControls(phone)
        assertEquals(1, receivedAtPhone.size)
        assertArrayEquals(accessoryToPhone, receivedAtPhone[0])
    }

    @Test
    fun duplicateFrameIsReAcknowledgedNotRedelivered() {
        val phone = Iap2LinkEngine()
        val accessory = Iap2LinkEngine()
        phone.start(0)
        accessory.start(0)
        exchangeUntilNormal(phone, accessory)

        val payload = Iap2Csm.encode(0x1D02)
        assertTrue(phone.sendControl(payload, 1))
        // 截获 phone 输出的数据帧，重复喂给 accessory 两次
        val dataFrame = phone.takeOutput()
        accessory.feed(dataFrame, 2)
        accessory.feed(dataFrame, 3)

        assertEquals(1, pollControls(accessory).size)
    }

    @Test
    fun windowBacklogFlushesAfterAcknowledgement() {
        val phone = Iap2LinkEngine(maxOutgoing = 2)
        val accessory = Iap2LinkEngine(maxOutgoing = 8)
        phone.start(0)
        accessory.start(0)
        exchangeUntilNormal(phone, accessory)

        val frames = (0 until 5).map { Iap2Csm.encode(0x5000 + it) }
        frames.forEach { assertTrue(phone.sendControl(it, 10)) }
        // Collect across reads and cap the test loop; never silently discard already received frames.
        val delivered = ArrayList<ByteArray>()
        var now = 11L
        repeat(20) {
            exchange(phone, accessory)
            delivered += pollControls(accessory)
            now += 1
            phone.advanceTime(now)
            accessory.advanceTime(now)
            assertTrue(!phone.isDead && !accessory.isDead)
        }
        assertEquals(frames.size, delivered.size)
        frames.zip(delivered).forEach { (expected, actual) -> assertArrayEquals(expected, actual) }
    }

    // ---- 协商细节回归 ----

    /**
     * SYN-ACK 必须使用**新的**发送序号（对端按 `SYN.seq + 1` 校验）。
     *
     * 2026-10-19 BMW 87866 实车日志：我方 SYN 与 SYN-ACK 同为 seq=99，车机判为重复帧
     * 丢弃，14 轮协商全部超时、133 条 SYN 未换回一条 ACK。catplay 用 `take_own_seq()`
     * 消耗新序号，这里锁死该行为。
     */
    @Test
    fun synAckUsesFreshSequenceNumber() {
        val phone = Iap2LinkEngine()
        phone.start(0)
        phone.takeOutput() // marker + 我方 SYN（seq=99）

        phone.feed(synFrame(peerSequence = 161), 1)
        val frames = parseFrames(phone.takeOutput())
        val synAck = frames.single { it.control == 0xC0 }

        assertEquals("ack 必须回显对端 SYN 序号", 161, synAck.ack)
        assertEquals("SYN-ACK 序号必须比 SYN 大 1", 100, synAck.sequence)
    }

    /**
     * 协商期间**每一条** SYN 都要回 SYN|ACK。
     *
     * BMW 每轮重试都用新序号重开协商；旧实现只在首次采纳时回显，其余只回裸 ACK，
     * 车机永远走不完协商。catplay `on_recv_neg_host` 对每条 SYN 都发 SYN+ACK。
     */
    @Test
    fun everySynGetsASynAckReply() {
        val phone = Iap2LinkEngine()
        phone.start(0)
        phone.takeOutput()

        // 车机连续三轮用不同序号重开协商（复刻日志 161 → 191 → 40）
        val sequences = listOf(161, 191, 40)
        val replies = ArrayList<Pair<Int, Int>>() // (synAckSeq, ack)
        sequences.forEachIndexed { index, peerSeq ->
            phone.feed(synFrame(peerSequence = peerSeq), (index + 1).toLong())
            parseFrames(phone.takeOutput())
                .filter { it.control == 0xC0 }
                .forEach { replies += it.sequence to it.ack }
        }

        assertEquals("每条 SYN 都应有 SYN|ACK", sequences.size, replies.size)
        assertEquals(sequences, replies.map { it.second })
        // 序号逐次递增（99 → 100 → 101 → 102）
        assertEquals(listOf(100, 101, 102), replies.map { it.first })
    }

    /** 同一个 SYN 的字节级重发必须幂等：整对帧原样重放，不推进序号、不产生新序号。 */
    @Test
    fun retransmittedSynKeepsTheSameEcho() {
        val phone = Iap2LinkEngine()
        phone.start(0)
        phone.takeOutput()

        phone.feed(synFrame(peerSequence = 77), 1)
        val first = phone.takeOutput()
        phone.feed(synFrame(peerSequence = 77), 2)
        val again = phone.takeOutput()

        assertArrayEquals("重传同一 SYN 应原样重放", first, again)
        assertEquals(100, parseFrames(first).single { it.control == 0xC0 }.sequence)
    }

    /**
     * 普通蓝牙链路已 NORMAL 时，对端重放**同一条**已采纳 SYN 必须收到同一份
     * SYN|ACK，而不是被静默丢弃拖到控制请求超时。重放不得回退数据序号或重置控制会话。
     */
    @Test
    fun normalLinkReplaysTheSameAdoptedSynWithoutResettingTheSession() {
        val handshake = normalHandshake()
        val phone = handshake.phone
        val accessory = handshake.accessory
        phone.rebuildOnNewSyn = true
        val adopted = phone.peerSynchronization
        val originalAck = parseFrames(handshake.firstEcho).single { it.control == 0xC0 }.ack

        // 先让接收序号前进，再重放旧 SYN：回包仍应确认原 SYN 序号，而不是当前数据序号。
        accessory.sendControl(Iap2Csm.encode(0x5003), tick())
        phone.feed(accessory.takeOutput(), tick())
        phone.takeOutput()

        phone.feed(handshake.accessorySyn, tick())

        assertFalse(phone.isDead)
        assertEquals(Iap2LinkEngine.State.NORMAL, phone.state)
        val replay = phone.takeOutput()
        assertArrayEquals(handshake.firstEcho, replay)
        assertEquals(originalAck, parseFrames(replay).single { it.control == 0xC0 }.ack)
        assertEquals(adopted, phone.peerSynchronization)

        // 旧 SYN 回放后，控制通道仍可用且序号没有退回。
        val payload = Iap2Csm.encode(0x5001)
        assertTrue(phone.sendControl(payload, tick()))
        accessory.feed(phone.takeOutput(), tick())
        assertArrayEquals(payload, pollControls(accessory).single())
    }

    /**
     * 普通蓝牙链路在 NORMAL 收到不同序号/会话表的新 SYN：当前没有足够证据安全地
     * 原地复用旧认证与热点状态。选择有界重建——立即结束本轮链路，而不是忽略后
     * 让上层控制请求等到未确认超时。
     */
    @Test
    fun newSynInNormalEndsTheOldLinkForBoundedRebuild() {
        val handshake = normalHandshake()
        val phone = handshake.phone
        phone.rebuildOnNewSyn = true
        val adopted = phone.peerSynchronization
        // 链路已承载过控制数据：此后的新 SYN 无法再当作协商重试。
        assertTrue(phone.sendControl(Iap2Csm.encode(0x5001), tick()))
        handshake.accessory.feed(phone.takeOutput(), tick())
        phone.takeOutput()

        phone.feed(synFrame(peerSequence = 161), tick())

        assertTrue("新协商必须结束旧链路", phone.isDead)
        assertEquals("旧端点的会话表不能被新 SYN 覆盖", adopted, phone.peerSynchronization)
        val dead =
            generateSequence { phone.pollEvent() }
                .filterIsInstance<Iap2LinkEngine.Event.Dead>()
                .firstOrNull()
        assertTrue("必须记录有界重建原因，实际 ${dead?.reason}", dead?.reason?.contains("restarted iAP2 negotiation") == true)
        assertFalse("链路死后旧控制请求不能继续排队", phone.sendControl(Iap2Csm.encode(0x5002), tick()))
        assertTrue("链路死时不得输出半截回复", phone.takeOutput().isEmpty())
    }

    @Test
    fun virtualLinkDoesNotTearDownOnNewSynWithoutRebuildCapability() {
        val handshake = normalHandshake()
        val phone = handshake.phone

        phone.feed(synFrame(peerSequence = 161), tick())

        assertFalse("无重建能力的虚拟链路不能因新 SYN 死亡", phone.isDead)
        assertEquals(Iap2LinkEngine.State.NORMAL, phone.state)
        assertTrue("旧语义下新 SYN 不应产生半截响应", phone.takeOutput().isEmpty())
    }

    /**
     * BMW 式重试：对端每次重发 SYN 都换新序号（会话表不变）。若这条重试与我方 SYN|ACK
     * 交叉、而双方此后都还没发过数据，链路上只发生过协商——必须按新序号回显，不能拆链。
     */
    @Test
    fun crossedSynRetryWithSameTableBeforeAnyDataIsReEchoed() {
        val phone = Iap2LinkEngine()
        phone.rebuildOnNewSyn = true
        phone.start(0)
        phone.takeOutput()
        phone.feed(synFrame(peerSequence = 161), tick())
        phone.takeOutput()
        phone.feed(ackFrame(), tick())
        assertEquals(Iap2LinkEngine.State.NORMAL, phone.state)
        val adopted = phone.peerSynchronization

        phone.feed(synFrame(peerSequence = 191), tick())

        assertFalse("协商期交叉的同表重试不能拆链", phone.isDead)
        assertEquals(Iap2LinkEngine.State.NORMAL, phone.state)
        assertEquals("同一张会话表，不应被替换", adopted, phone.peerSynchronization)
        val echo = parseFrames(phone.takeOutput()).single { it.control == 0xC0 }
        assertEquals("回显必须确认最新的对端 SYN 序号", 191, echo.ack)
        assertTrue(phone.sendControl(Iap2Csm.encode(0x5001), tick()))
    }

    /**
     * 协商期间可收到多条不同会话表的 SYN；lastEchoPeerSequence 指向最新一条，
     * 因此 NORMAL 的幂等判断也必须比较最新回显载荷，而不是首次 adoptedSynchronization。
     */
    @Test
    fun normalLinkRecognizesTheLatestNegotiationSynPayload() {
        val phone = Iap2LinkEngine()
        phone.rebuildOnNewSyn = true
        phone.start(0)
        phone.takeOutput()
        phone.feed(synFrame(peerSequence = 161), tick())
        phone.takeOutput()

        phone.feed(synFrameWithMaxOutgoing(peerSequence = 191, maxOutgoing = 8), tick())
        val latestEcho = phone.takeOutput()
        phone.feed(ackFrame(), tick())
        assertEquals(Iap2LinkEngine.State.NORMAL, phone.state)

        phone.feed(synFrameWithMaxOutgoing(peerSequence = 191, maxOutgoing = 8), tick())

        assertFalse("最新 SYN 的重传不能被误判为链路重启", phone.isDead)
        assertEquals(Iap2LinkEngine.State.NORMAL, phone.state)
        assertArrayEquals(latestEcho, phone.takeOutput())
    }

    /** 裸 ACK 不能与已发出的 SYN|ACK 撞序号（BMW 会把同序号帧当重复丢弃）。 */
    @Test
    fun ackSequenceNeverDuplicatesTheSynAck() {
        val phone = Iap2LinkEngine()
        phone.start(0)
        phone.takeOutput()

        val emitted = ArrayList<Int>()
        listOf(161, 191, 40).forEachIndexed { index, peerSeq ->
            phone.feed(synFrame(peerSequence = peerSeq), (index + 1).toLong())
            emitted += parseFrames(phone.takeOutput()).map { it.sequence }
        }
        assertEquals("序号必须严格递增且无重复", emitted.size, emitted.distinct().size)
        assertEquals(emitted.sorted(), emitted)
    }

    @Test
    fun initialSynResendBacksOffAfterFastBurst() {
        val phone = Iap2LinkEngine()
        phone.start(0L)
        phone.takeOutput()
        var now = 0L
        repeat(6) {
            now += 500L
            phone.advanceTime(now)
            val synCount = parseFrames(phone.takeOutput()).count { it.control == 0x80 }
            assertEquals("前 6 次 500ms 快速试探应发出 SYN", 1, synCount)
        }
        // 第 6 次重发后进入 2000ms 退避：500ms/1500ms 时不再狂发 SYN
        phone.advanceTime(now + 500L)
        assertEquals(0, parseFrames(phone.takeOutput()).count { it.control == 0x80 })
        phone.advanceTime(now + 1_500L)
        assertEquals(0, parseFrames(phone.takeOutput()).count { it.control == 0x80 })
        phone.advanceTime(now + 2_000L)
        assertEquals(1, parseFrames(phone.takeOutput()).count { it.control == 0x80 })
    }

    // ---- 工具 ----

    private class ParsedFrame(
        val control: Int,
        val sequence: Int,
        val ack: Int,
        val frameLength: Int,
    )

    /** 解析一段输出里的所有 FF5A 帧（跳过前置 marker）。 */
    private fun parseFrames(bytes: ByteArray): List<ParsedFrame> {
        val frames = ArrayList<ParsedFrame>()
        var offset = 0
        while (offset + 9 <= bytes.size) {
            if (bytes[offset] != 0xFF.toByte() || bytes[offset + 1] != 0x5A.toByte()) {
                offset++
                continue
            }
            val frame = parseFrame(bytes, offset)
            frames += frame
            offset += frame.frameLength
        }
        return frames
    }

    /** 解析一帧 FF5A（长度含 9 字节头 + 载荷 + 载荷校验和）。 */
    private fun parseFrame(
        bytes: ByteArray,
        offset: Int,
    ): ParsedFrame {
        require(bytes[offset] == 0xFF.toByte() && bytes[offset + 1] == 0x5A.toByte()) {
            "offset=$offset 不是 FF5A 帧头"
        }
        val length = ((bytes[offset + 2].toInt() and 0xFF) shl 8) or (bytes[offset + 3].toInt() and 0xFF)
        return ParsedFrame(
            control = bytes[offset + 4].toInt() and 0xFF,
            sequence = bytes[offset + 5].toInt() and 0xFF,
            ack = bytes[offset + 6].toInt() and 0xFF,
            frameLength = length,
        )
    }

    /**
     * 构造车机侧的 SYN 帧（含 marker）。
     *
     * 帧头是 **9 字节**：`FF5A | u16 长度 | u8 控制 | u8 seq | u8 ack | u8 会话 | u8 头校验和`，
     * 所以 seq 在帧内偏移 5、头校验和在偏移 8（不是 7——那一位是会话 ID）。
     */
    private fun mutateSynFrame(
        source: ByteArray,
        control: Int? = null,
        sessionId: Int? = null,
    ): ByteArray {
        val frame = source.copyOf()
        val offset = 6 // leading marker
        control?.let { frame[offset + 4] = it.toByte() }
        sessionId?.let { frame[offset + 7] = it.toByte() }
        var sum = 0
        for (index in offset until offset + 8) sum += frame[index].toInt() and 0xFF
        frame[offset + 8] = (-sum and 0xFF).toByte()
        return frame
    }

    private fun synFrame(peerSequence: Int): ByteArray = synFrameWithMaxOutgoing(peerSequence, maxOutgoing = 4)

    private fun synFrameWithMaxOutgoing(
        peerSequence: Int,
        maxOutgoing: Int,
    ): ByteArray {
        val engine = Iap2LinkEngine(maxOutgoing = maxOutgoing)
        engine.start(0)
        val raw = engine.takeOutput()
        val synOffset = 6 // 前置 marker 6 字节
        raw[synOffset + 5] = peerSequence.toByte()
        // 头校验和 = 前 8 字节之和的补码
        var sum = 0
        for (index in synOffset until synOffset + 8) sum += raw[index].toInt() and 0xFF
        raw[synOffset + 8] = (-sum and 0xFF).toByte()
        return raw
    }

    /** Bare ACK frame with no payload, enough to complete negotiation after a SYN echo. */
    private fun ackFrame(): ByteArray {
        val frame = ByteArray(Iap2LinkEngine.HEADER_BYTES)
        frame[0] = 0xFF.toByte()
        frame[1] = 0x5A
        frame[2] = 0
        frame[3] = Iap2LinkEngine.HEADER_BYTES.toByte()
        frame[4] = 0x40
        frame[5] = 0
        frame[6] = 0
        frame[7] = 0
        var sum = 0
        for (index in 0 until Iap2LinkEngine.HEADER_BYTES - 1) sum += frame[index].toInt() and 0xFF
        frame[Iap2LinkEngine.HEADER_BYTES - 1] = (-sum and 0xFF).toByte()
        return frame
    }

    private fun exchange(
        a: Iap2LinkEngine,
        b: Iap2LinkEngine,
    ) {
        b.feed(a.takeOutput(), tick())
        a.feed(b.takeOutput(), tick())
    }

    private fun exchangeUntilNormal(
        a: Iap2LinkEngine,
        b: Iap2LinkEngine,
    ) {
        var guard = 0
        while ((a.state != Iap2LinkEngine.State.NORMAL || b.state != Iap2LinkEngine.State.NORMAL) &&
            guard++ < 10
        ) {
            exchange(a, b)
        }
    }

    private data class NormalHandshake(
        val phone: Iap2LinkEngine,
        val accessory: Iap2LinkEngine,
        val accessorySyn: ByteArray,
        val firstEcho: ByteArray,
    )

    private fun normalHandshake(
        peerWindow: Int = 4,
        peerRetransmissions: Int = 4,
    ): NormalHandshake {
        val phone = Iap2LinkEngine()
        val accessory = Iap2LinkEngine(maxOutgoing = peerWindow, maxRetransmissions = peerRetransmissions)
        phone.start(0)
        accessory.start(0)
        val phoneSyn = phone.takeOutput()
        val accessorySyn = accessory.takeOutput()
        accessory.feed(phoneSyn, tick())
        phone.feed(accessorySyn, tick())
        val firstEcho = phone.takeOutput()
        accessory.feed(firstEcho, tick())
        exchangeUntilNormal(phone, accessory)
        assertEquals(Iap2LinkEngine.State.NORMAL, phone.state)
        assertEquals(Iap2LinkEngine.State.NORMAL, accessory.state)
        return NormalHandshake(phone, accessory, accessorySyn, firstEcho)
    }

    private fun pollControls(engine: Iap2LinkEngine): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        while (true) {
            when (val event = engine.pollEvent() ?: return out) {
                is Iap2LinkEngine.Event.Control -> out += event.bytes
                is Iap2LinkEngine.Event.Dead -> error("engine died: ${event.reason}")
            }
        }
    }

    @Test
    fun fireAndForgetFramesDoNotExhaustConservativeSendWindowForReliableControl() {
        val handshake = normalHandshake(peerWindow = 2, peerRetransmissions = 4)
        val phone = handshake.phone
        phone.enableConservativeStartup(replyToDetect = false)

        repeat(4) { i ->
            assertTrue(phone.sendControl(byteArrayOf(0x40, 0x40, 0x00, 0x06, 0x10, i.toByte()), tick(), awaitAck = false))
        }
        val receipt = checkNotNull(phone.sendObservedControl(byteArrayOf(0x40, 0x40, 0x00, 0x06, 0x43, 0x00), tick()))

        assertEquals(Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED, receipt.state)
        assertTrue(phone.takeOutput().isNotEmpty())
    }

    @Test
    fun adoptedPeerEaSessionDeliversPayloadAndAdvancesReceiveWatermark() {
        val phone = Iap2LinkEngine()
        val eaPayloads = mutableListOf<ByteArray>()
        phone.onEaData = { eaPayloads += it }
        phone.start(0)
        phone.takeOutput()

        // Peer proposes session table {1: control (kind=0), 2: EA (kind=2)}
        val peerSyn =
            Iap2LinkEngine
                .SynchronizationPayload(
                    maxOutgoing = 4,
                    maxLength = 1024,
                    retransmissionTimeoutMillis = 2_000,
                    acknowledgementTimeoutMillis = 1_000,
                    maxRetransmissions = 4,
                    maxAcknowledgements = 4,
                    sessions =
                        listOf(
                            Iap2LinkEngine.SessionDescriptor(id = 1, kind = 0, version = 1),
                            Iap2LinkEngine.SessionDescriptor(id = 2, kind = 2, version = 1),
                        ),
                ).encode()

        fun buildPacket(
            control: Int,
            seq: Int,
            ack: Int,
            sessionId: Int,
            payload: ByteArray,
        ): ByteArray {
            val totalLen = Iap2LinkEngine.HEADER_BYTES + payload.size + 1
            val out = ByteArray(totalLen)
            out[0] = 0xFF.toByte()
            out[1] = 0x5A
            out[2] = (totalLen ushr 8).toByte()
            out[3] = (totalLen and 0xFF).toByte()
            out[4] = control.toByte()
            out[5] = seq.toByte()
            out[6] = ack.toByte()
            out[7] = sessionId.toByte()
            var hsum = 0
            for (i in 0 until 8) hsum += out[i].toInt() and 0xFF
            out[8] = (-hsum and 0xFF).toByte()
            payload.copyInto(out, 9)
            var psum = 0
            for (b in payload) psum += b.toInt() and 0xFF
            out[totalLen - 1] = (-psum and 0xFF).toByte()
            return out
        }

        phone.feed(buildPacket(control = 0x80, seq = 10, ack = 0, sessionId = 0, payload = peerSyn), tick())
        phone.takeOutput() // SYN|ACK echo (seq=100)
        // Bare ACK completing negotiation
        val bareAck = ByteArray(Iap2LinkEngine.HEADER_BYTES)
        bareAck[0] = 0xFF.toByte()
        bareAck[1] = 0x5A
        bareAck[3] = 9
        bareAck[4] = 0x40
        bareAck[5] = 10
        bareAck[6] = 100
        var bsum = 0
        for (i in 0 until 8) bsum += bareAck[i].toInt() and 0xFF
        bareAck[8] = (-bsum and 0xFF).toByte()
        phone.feed(bareAck, tick())
        assertEquals(Iap2LinkEngine.State.NORMAL, phone.state)

        // Peer sends EA data on adopted session ID 2 with seq=11
        val eaBytes = byteArrayOf(0x01, 0x02, 0x03)
        phone.feed(buildPacket(control = 0x40, seq = 11, ack = 100, sessionId = 2, payload = eaBytes), tick())
        val ackOut = phone.takeOutput()

        assertEquals(1, eaPayloads.size)
        assertArrayEquals(eaBytes, eaPayloads.single())
        assertTrue("ACK frame must acknowledge EA seq=11", ackOut.size >= 9 && (ackOut[6].toInt() and 0xFF) == 11)
    }

    private var clock = 0L

    private fun tick(): Long = ++clock
}
