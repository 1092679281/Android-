package com.mcarplay.app.iap2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MfiAuthenticationFailureTest {
    @Test
    fun unavailableTrustMaterialIsAStableTerminalBlocker() {
        val failure = MfiAuthenticationBlockedException(MfiChallengeEvidence.RESPONSE_UNVERIFIED)
        assertEquals(MfiChallengeEvidence.RESPONSE_UNVERIFIED, mfiAuthenticationBlocker(failure.message.orEmpty()))
    }

    @Test
    fun rejectedCertificateOrSignatureIsAStableTerminalBlocker() {
        val failure = MfiAuthenticationBlockedException(MfiChallengeEvidence.CRYPTOGRAPHICALLY_REJECTED)
        assertEquals(MfiChallengeEvidence.CRYPTOGRAPHICALLY_REJECTED, mfiAuthenticationBlocker(failure.message.orEmpty()))
    }

    @Test
    fun transientOrUnstructuredFailuresAreNotMisclassifiedAsPermanentMfiBlocks() {
        assertNull(mfiAuthenticationBlocker("MFi authentication timed out"))
        assertNull(mfiAuthenticationBlocker("$MFI_AUTH_BLOCKED_PREFIX${MfiChallengeEvidence.TIMED_OUT.name}"))
        assertNull(mfiAuthenticationBlocker("$MFI_AUTH_BLOCKED_PREFIX${MfiChallengeEvidence.LINK_LOST.name}"))
    }
}
