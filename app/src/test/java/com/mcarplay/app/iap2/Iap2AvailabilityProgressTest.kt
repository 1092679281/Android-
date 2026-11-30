package com.mcarplay.app.iap2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Iap2AvailabilityProgressTest {
    private val baseline = Iap2LinkEngine.ParserStats(1L, 0L, 0L, 0L, 0L)

    private fun classify(
        markers: Long = 8L,
        frames: Long = 0L,
        errors: Long = 0L,
        receipt: Iap2LinkEngine.ControlReceipt.State? = Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED,
        alive: Boolean = true,
        start: Boolean = false,
        endedFrom: Iap2LinkEngine.ControlReceipt.State? = null,
        localWrite: Boolean? = true,
        payloadFrames: Long = 0L,
        ackOnlyFrames: Long = 0L,
    ) = Iap2AvailabilityProgress.classifyWindow(
        8L,
        baseline,
        8L + frames,
        baseline.copy(detectMarkers = 1L + markers, invalidPayloadChecksums = errors),
        receipt,
        alive,
        start,
        receiptEndedFrom = endedFrom,
        receiptLocalWriteCompleted = localWrite,
        peerPayloadFramesDelta = payloadFrames,
        peerAckOnlyFramesDelta = ackOnlyFrames,
    )

    @Test
    fun repeatedCleanDetectsAfterWrittenFrameAreDetectOnly() {
        repeat(5) { assertEquals(Iap2AvailabilityProgress.State.DETECT_ONLY, classify()) }
    }

    @Test
    fun isolatedMarkerOrCorruptFramesAreNotDetectOnlyEvidence() {
        assertEquals(Iap2AvailabilityProgress.State.LINK_SILENT, classify(markers = 1L))
        assertEquals(Iap2AvailabilityProgress.State.LINK_SILENT, classify(errors = 1L))
    }

    @Test
    fun queuedAndEndedBeforeGenerationAreNotTransmitted() {
        assertEquals(Iap2AvailabilityProgress.State.NOT_TRANSMITTED, classify(receipt = Iap2LinkEngine.ControlReceipt.State.QUEUED))
        assertEquals(
            Iap2AvailabilityProgress.State.NOT_TRANSMITTED,
            classify(
                receipt = Iap2LinkEngine.ControlReceipt.State.ENDED,
                endedFrom = Iap2LinkEngine.ControlReceipt.State.QUEUED,
                alive = false,
            ),
        )
    }

    @Test
    fun generatedButNotLocallyWrittenIsDistinct() {
        assertEquals(
            Iap2AvailabilityProgress.State.LOCAL_WRITE_INCOMPLETE,
            classify(receipt = Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED, localWrite = false),
        )
        assertEquals(
            Iap2AvailabilityProgress.State.LOCAL_WRITE_INCOMPLETE,
            classify(
                receipt = Iap2LinkEngine.ControlReceipt.State.ENDED,
                endedFrom = Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED,
                localWrite = false,
                alive = false,
            ),
        )
    }

    @Test
    fun transportAckIsNotCarPlayStart() {
        assertEquals(
            Iap2AvailabilityProgress.State.TRANSPORT_ACKED_NO_START,
            classify(receipt = Iap2LinkEngine.ControlReceipt.State.PEER_ACKED),
        )
    }

    @Test
    fun ackOnlyAndPayloadFramesAreSeparated() {
        assertEquals(Iap2AvailabilityProgress.State.LINK_ACK_ONLY_NO_START, classify(frames = 2L, ackOnlyFrames = 2L))
        assertEquals(Iap2AvailabilityProgress.State.PEER_PAYLOAD_NO_START, classify(frames = 1L, payloadFrames = 1L))
    }

    @Test
    fun linkEndAndExplicitStartRemainDistinct() {
        assertEquals(Iap2AvailabilityProgress.State.LINK_ENDED, classify(alive = false))
        assertEquals(
            Iap2AvailabilityProgress.State.START_SESSION,
            classify(start = true, alive = false, receipt = Iap2LinkEngine.ControlReceipt.State.PEER_ACKED),
        )
    }

    @Test
    fun startSessionWithoutExactAvailabilityAckIsNotAccepted() {
        val stats = Iap2LinkEngine.ParserStats(0, 0, 0, 0, 0)
        assertEquals(
            Iap2AvailabilityProgress.State.START_SESSION_WITHOUT_LINK_ACK,
            Iap2AvailabilityProgress.classifyWindow(
                beforeFrames = 0,
                before = stats,
                afterFrames = 1,
                after = stats,
                receipt = Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED,
                alive = true,
                startSessionReceived = true,
            ),
        )
        assertEquals(
            Iap2AvailabilityProgress.State.START_SESSION,
            Iap2AvailabilityProgress.classifyWindow(
                beforeFrames = 0,
                before = stats,
                afterFrames = 1,
                after = stats,
                receipt = Iap2LinkEngine.ControlReceipt.State.PEER_ACKED,
                alive = true,
                startSessionReceived = true,
            ),
        )
    }

    @Test
    fun onlyTargetCarWithoutAlternativeEvidenceIsStopped() {
        val unacknowledgedStates =
            listOf(
                Iap2AvailabilityProgress.State.START_SESSION_WITHOUT_LINK_ACK,
                Iap2AvailabilityProgress.State.DETECT_ONLY,
                Iap2AvailabilityProgress.State.LINK_SILENT,
                Iap2AvailabilityProgress.State.LINK_ACK_ONLY_NO_START,
                Iap2AvailabilityProgress.State.PEER_PAYLOAD_NO_START,
                Iap2AvailabilityProgress.State.LINK_ACTIVITY_NO_START,
                Iap2AvailabilityProgress.State.NOT_TRANSMITTED,
                Iap2AvailabilityProgress.State.LOCAL_WRITE_INCOMPLETE,
                Iap2AvailabilityProgress.State.LINK_ENDED,
            )
        for (state in unacknowledgedStates) {
            for (invite in listOf(false, true)) {
                for (wifi in listOf(false, true)) {
                    assertTrue(Iap2AvailabilityProgress.shouldStopBeforeEndpoint(true, state, invite, wifi))
                }
            }
        }
        assertFalse(Iap2AvailabilityProgress.shouldStopBeforeEndpoint(false, Iap2AvailabilityProgress.State.NOT_TRANSMITTED, false, false))
        assertFalse(Iap2AvailabilityProgress.shouldStopBeforeEndpoint(true, Iap2AvailabilityProgress.State.START_SESSION, false, false))
        assertFalse(
            Iap2AvailabilityProgress.shouldStopBeforeEndpoint(true, Iap2AvailabilityProgress.State.TRANSPORT_ACKED_NO_START, true, false),
        )
        assertFalse(
            Iap2AvailabilityProgress.shouldStopBeforeEndpoint(true, Iap2AvailabilityProgress.State.TRANSPORT_ACKED_NO_START, false, true),
        )
        assertTrue(
            Iap2AvailabilityProgress.shouldStopBeforeEndpoint(true, Iap2AvailabilityProgress.State.TRANSPORT_ACKED_NO_START, false, false),
        )
    }

    @Test
    fun unacknowledgedOrDeadLinkCannotUseAlternativeEvidenceToBypass4300Ack() {
        assertEquals(true, Iap2AvailabilityProgress.shouldStopBeforeEndpoint(true, Iap2AvailabilityProgress.State.LINK_ENDED, true, true))
        assertEquals(
            true,
            Iap2AvailabilityProgress.shouldStopBeforeEndpoint(true, Iap2AvailabilityProgress.State.LOCAL_WRITE_INCOMPLETE, false, false),
        )
        assertEquals(
            true,
            Iap2AvailabilityProgress.shouldStopBeforeEndpoint(true, Iap2AvailabilityProgress.State.LOCAL_WRITE_INCOMPLETE, true, false),
        )
        assertEquals(
            true,
            Iap2AvailabilityProgress.shouldStopBeforeEndpoint(true, Iap2AvailabilityProgress.State.LOCAL_WRITE_INCOMPLETE, false, true),
        )
    }

    @Test
    fun silentLinkDoesNotCountAsCarPlayStart() {
        assertEquals(Iap2AvailabilityProgress.State.LINK_SILENT, Iap2AvailabilityProgress.classify(0L, false))
    }

    @Test
    fun genericLinkActivityDoesNotCountAsCarPlayStart() {
        assertEquals(Iap2AvailabilityProgress.State.LINK_ACTIVITY_NO_START, Iap2AvailabilityProgress.classify(11L, false))
    }

    @Test
    fun explicitStartSessionIsStrongEvidenceEvenWithNoOtherFrames() {
        assertEquals(
            Iap2AvailabilityProgress.State.START_SESSION,
            Iap2AvailabilityProgress.classify(0L, true, Iap2LinkEngine.ControlReceipt.State.PEER_ACKED),
        )
        assertEquals(
            Iap2AvailabilityProgress.State.START_SESSION_WITHOUT_LINK_ACK,
            Iap2AvailabilityProgress.classify(0L, true),
        )
    }
}
