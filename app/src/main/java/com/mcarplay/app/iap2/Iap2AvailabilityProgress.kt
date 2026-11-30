package com.mcarplay.app.iap2

/** Separates local submission, link-layer acknowledgement and a verified CarPlay-start signal. */
internal object Iap2AvailabilityProgress {
    enum class State {
        START_SESSION,
        START_SESSION_WITHOUT_LINK_ACK,
        NOT_TRANSMITTED,
        LOCAL_WRITE_INCOMPLETE,
        LINK_ENDED,
        TRANSPORT_ACKED_NO_START,
        DETECT_ONLY,
        LINK_ACK_ONLY_NO_START,
        PEER_PAYLOAD_NO_START,
        LINK_ACTIVITY_NO_START,
        LINK_SILENT,
    }

    /**
     * Classify only what the local transport observed. A bare ACK is not an application response,
     * and a successful stream.write is not proof that the receiver accepted 0x4300.
     */
    fun classifyWindow(
        beforeFrames: Long,
        before: Iap2LinkEngine.ParserStats,
        afterFrames: Long,
        after: Iap2LinkEngine.ParserStats,
        receipt: Iap2LinkEngine.ControlReceipt.State?,
        alive: Boolean,
        startSessionReceived: Boolean,
        receiptEndedFrom: Iap2LinkEngine.ControlReceipt.State? = null,
        receiptLocalWriteCompleted: Boolean? = null,
        peerPayloadFramesDelta: Long = 0L,
        peerAckOnlyFramesDelta: Long = 0L,
    ): State {
        if (startSessionReceived) {
            return if (receipt == Iap2LinkEngine.ControlReceipt.State.PEER_ACKED) {
                State.START_SESSION
            } else {
                State.START_SESSION_WITHOUT_LINK_ACK
            }
        }

        val progressBeforeEnd = if (receipt == Iap2LinkEngine.ControlReceipt.State.ENDED) receiptEndedFrom else receipt
        if (progressBeforeEnd == Iap2LinkEngine.ControlReceipt.State.QUEUED || receipt == Iap2LinkEngine.ControlReceipt.State.QUEUED) {
            return State.NOT_TRANSMITTED
        }
        if (progressBeforeEnd == Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED && receiptLocalWriteCompleted == false) {
            return State.LOCAL_WRITE_INCOMPLETE
        }
        if (!alive) return State.LINK_ENDED
        if (receipt == Iap2LinkEngine.ControlReceipt.State.PEER_ACKED) return State.TRANSPORT_ACKED_NO_START

        val frameDelta = (afterFrames - beforeFrames).coerceAtLeast(0L)
        if (receipt == Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED &&
            receiptLocalWriteCompleted == true &&
            frameDelta == 0L &&
            after.detectMarkers - before.detectMarkers >= 3 &&
            after.invalidHeaderChecksums == before.invalidHeaderChecksums &&
            after.invalidPayloadChecksums == before.invalidPayloadChecksums &&
            after.invalidLengths == before.invalidLengths &&
            after.discardedNoiseBytes == before.discardedNoiseBytes
        ) {
            return State.DETECT_ONLY
        }
        if (peerPayloadFramesDelta > 0L) return State.PEER_PAYLOAD_NO_START
        if (peerAckOnlyFramesDelta > 0L) return State.LINK_ACK_ONLY_NO_START
        if (frameDelta > 0L) return State.LINK_ACTIVITY_NO_START
        return State.LINK_SILENT
    }

    /** E2LB must deliver 0x4301, or provide an independently verified invite/Wi-Fi handoff. */
    fun shouldStopBeforeEndpoint(
        isE2lb: Boolean,
        state: State,
        verifiedInvite: Boolean,
        accessoryWifi: Boolean,
    ): Boolean {
        if (!isE2lb) return false
        // A 0x4301 application response is not a substitute for the exact 0x4300 link ACK.
        if (state == State.START_SESSION_WITHOUT_LINK_ACK) return true
        if (state == State.START_SESSION) return false
        // Alternative invite/Wi-Fi evidence is allowed only after the 0x4300 request itself
        // has been cumulatively ACKed; it cannot rescue an unsent or unacknowledged request.
        if (state != State.TRANSPORT_ACKED_NO_START) return true
        return !verifiedInvite && !accessoryWifi
    }

    fun classify(
        framesReceivedAfterAvailability: Long,
        startSessionReceived: Boolean,
        receipt: Iap2LinkEngine.ControlReceipt.State? = null,
    ): State =
        when {
            startSessionReceived && receipt == Iap2LinkEngine.ControlReceipt.State.PEER_ACKED -> State.START_SESSION
            startSessionReceived -> State.START_SESSION_WITHOUT_LINK_ACK
            framesReceivedAfterAvailability == 0L -> State.LINK_SILENT
            else -> State.LINK_ACTIVITY_NO_START
        }
}
