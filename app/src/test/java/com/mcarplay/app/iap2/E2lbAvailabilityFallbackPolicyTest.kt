package com.mcarplay.app.iap2

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class E2lbAvailabilityFallbackPolicyTest {
    private fun shouldFallback(
        isE2lb: Boolean = true,
        shape: E2lbAvailabilityBodyPolicy.Shape? = E2lbAvailabilityBodyPolicy.Shape.DUAL_GROUP,
        state: Iap2AvailabilityProgress.State = Iap2AvailabilityProgress.State.LINK_ENDED,
        reason: String? = "peer restarted iAP2 negotiation (seq=118 oldSeq=204)",
        receipt: Iap2LinkEngine.ControlReceipt.State? = Iap2LinkEngine.ControlReceipt.State.ENDED,
        endedFrom: Iap2LinkEngine.ControlReceipt.State? = Iap2LinkEngine.ControlReceipt.State.FRAME_GENERATED,
        localWrite: Boolean? = true,
        start: Boolean = false,
        receiptSequence: Int? = 110,
    ) = E2lbAvailabilityFallbackPolicy.shouldFallbackToSingleGroup(
        isE2lb,
        shape,
        state,
        reason,
        receipt,
        endedFrom,
        localWrite,
        start,
        receiptSequence,
    )

    @Test
    fun missingOrInvalidBindingCannotActivateRememberedFallback() {
        assertFalse(
            E2lbAvailabilityFallbackPolicy.shouldUseRememberedSingleGroup(
                isE2lb = true,
                experimentEnabled = true,
                contextAvailable = true,
                receiverFingerprint = null,
                remembered = true,
            ),
        )
        assertFalse(
            E2lbAvailabilityFallbackPolicy.shouldUseRememberedSingleGroup(
                isE2lb = true,
                experimentEnabled = true,
                contextAvailable = true,
                receiverFingerprint = "e2lb4300_invalid",
                remembered = true,
            ),
        )
    }

    @Test
    fun rememberedFallbackRequiresE2lbOptInAndValidReceiverFingerprint() {
        val fingerprint = "e2lb4300_" + "a".repeat(64)
        assertTrue(
            E2lbAvailabilityFallbackPolicy.shouldUseRememberedSingleGroup(
                isE2lb = true,
                experimentEnabled = true,
                contextAvailable = true,
                receiverFingerprint = fingerprint,
                remembered = true,
            ),
        )
        assertFalse(
            E2lbAvailabilityFallbackPolicy.shouldUseRememberedSingleGroup(
                isE2lb = false,
                experimentEnabled = true,
                contextAvailable = true,
                receiverFingerprint = fingerprint,
                remembered = true,
            ),
        )
        assertFalse(
            E2lbAvailabilityFallbackPolicy.shouldUseRememberedSingleGroup(
                isE2lb = true,
                experimentEnabled = false,
                contextAvailable = true,
                receiverFingerprint = fingerprint,
                remembered = true,
            ),
        )
    }

    @Test
    fun onlyWrittenDualGroupFollowedByPeerRestartTriggersFallback() {
        assertTrue(shouldFallback())
    }

    @Test
    fun exactAvailabilitySequenceRetryExhaustionAlsoTriggersFallback() {
        assertTrue(shouldFallback(reason = "packet 110 not acknowledged", receiptSequence = 110))
        assertFalse(shouldFallback(reason = "packet 109 not acknowledged", receiptSequence = 110))
        assertFalse(shouldFallback(reason = "packet 110 not acknowledged", receiptSequence = 109))
        assertFalse(shouldFallback(reason = "peer restarted iAP2 negotiation", receiptSequence = null))
    }

    @Test
    fun otherReceiversAndSingleGroupNeverFallback() {
        assertFalse(shouldFallback(isE2lb = false))
        assertFalse(shouldFallback(shape = E2lbAvailabilityBodyPolicy.Shape.SINGLE_GROUP))
        assertFalse(shouldFallback(shape = null))
    }

    @Test
    fun incompleteOrUnrelatedFailuresNeverFallback() {
        assertFalse(shouldFallback(localWrite = false))
        assertFalse(shouldFallback(endedFrom = Iap2LinkEngine.ControlReceipt.State.QUEUED))
        assertFalse(shouldFallback(reason = "packet 109 not acknowledged", receiptSequence = 110))
        assertFalse(shouldFallback(state = Iap2AvailabilityProgress.State.DETECT_ONLY))
        assertFalse(shouldFallback(receipt = Iap2LinkEngine.ControlReceipt.State.PEER_ACKED))
        assertFalse(shouldFallback(start = true))
    }
}
