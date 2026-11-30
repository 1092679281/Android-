package com.mcarplay.app.iap2

import java.io.IOException

/** Result of validating the accessory certificate and its challenge signature. */
internal enum class MfiVerificationResult {
    VERIFIED,
    COMPATIBILITY_ACCEPTED,
    TRUST_MATERIAL_UNAVAILABLE,
    CERTIFICATE_REJECTED,
    SIGNATURE_REJECTED,
}

/**
 * MFi verifier boundary. The certificate argument is the complete 0xAA01 TLV container and
 * receiverIdentification is the complete 0x1D01 body. Auth-first compatibility uses a separate verifier before that body exists.
 *
 * iAP2 MFi authentication is unidirectional (the phone verifies the accessory and reports 0xAA05).
 * Because an unofficial Android sender does not bundle Apple's proprietary MFi root CA, production
 * defaults to [STRUCTURAL_COMPATIBILITY], which validates non-empty certificate/identification TLV
 * structure and non-zero challenge signature bytes before permitting 0xAA05. [UNAVAILABLE] remains
 * available for strict fail-closed testing or builds that require an external cryptographic verifier.
 */
internal fun interface MfiAuthenticationVerifier {
    fun verify(
        certificateContainer: ByteArray,
        receiverIdentification: ByteArray,
        challenge: ByteArray,
        signature: ByteArray,
    ): MfiVerificationResult

    companion object {
        private const val MIN_SIGNATURE_BYTES = 16

        val STRUCTURAL_COMPATIBILITY =
            MfiAuthenticationVerifier { certificateContainer, receiverIdentification, challenge, signature ->
                val cert = MfiParameterEvidence.inspectNonEmptyParameter(certificateContainer, expectedParameterId = 0)
                when {
                    !cert.valid || cert.value == null || receiverIdentification.isEmpty() ->
                        MfiVerificationResult.CERTIFICATE_REJECTED
                    challenge.isEmpty() || signature.size < MIN_SIGNATURE_BYTES || signature.all { it == 0.toByte() } ->
                        MfiVerificationResult.SIGNATURE_REJECTED
                    else -> MfiVerificationResult.COMPATIBILITY_ACCEPTED
                }
            }


        /** Compatibility verifier for auth-before-identification order (0xAA00..0xAA05 precedes 0x1D00..0x1D02). */
        val PRE_IDENTIFICATION_COMPATIBILITY =
            MfiAuthenticationVerifier { certificateContainer, _, challenge, signature ->
                val cert = MfiParameterEvidence.inspectNonEmptyParameter(certificateContainer, expectedParameterId = 0)
                when {
                    !cert.valid || cert.value == null ->
                        MfiVerificationResult.CERTIFICATE_REJECTED
                    challenge.isEmpty() || signature.size < MIN_SIGNATURE_BYTES || signature.all { it == 0.toByte() } ->
                        MfiVerificationResult.SIGNATURE_REJECTED
                    else -> MfiVerificationResult.COMPATIBILITY_ACCEPTED
                }
            }

        val UNAVAILABLE =
            MfiAuthenticationVerifier { _, _, _, _ ->
                MfiVerificationResult.TRUST_MATERIAL_UNAVAILABLE
            }
    }
}

/** Stable marker passed through the existing pre-endpoint failure callback. */
internal const val MFI_AUTH_BLOCKED_PREFIX = "MFI_AUTH_BLOCKED:"

/** A cryptographic MFi failure that cannot be repaired by reconnecting the same receiver. */
internal class MfiAuthenticationBlockedException(
    val evidence: MfiChallengeEvidence,
) : IOException("$MFI_AUTH_BLOCKED_PREFIX${evidence.name}") {
    init {
        require(
            evidence == MfiChallengeEvidence.RESPONSE_UNVERIFIED ||
                evidence == MfiChallengeEvidence.CRYPTOGRAPHICALLY_REJECTED,
        )
    }
}

/** Recover only the two explicitly terminal cryptographic outcomes from a pre-endpoint reason. */
internal fun mfiAuthenticationBlocker(reason: String): MfiChallengeEvidence? {
    if (!reason.startsWith(MFI_AUTH_BLOCKED_PREFIX)) return null
    val evidence = reason.removePrefix(MFI_AUTH_BLOCKED_PREFIX).substringBefore(':')
    return runCatching { MfiChallengeEvidence.valueOf(evidence) }
        .getOrNull()
        ?.takeIf {
            it == MfiChallengeEvidence.RESPONSE_UNVERIFIED ||
                it == MfiChallengeEvidence.CRYPTOGRAPHICALLY_REJECTED
        }
}

/** Convert parser/provider failures into a hard authentication rejection. */
internal fun MfiAuthenticationVerifier.verifySafely(
    certificateContainer: ByteArray,
    receiverIdentification: ByteArray,
    challenge: ByteArray,
    signature: ByteArray,
): MfiVerificationResult =
    try {
        verify(certificateContainer, receiverIdentification, challenge, signature)
    } catch (_: Exception) {
        MfiVerificationResult.SIGNATURE_REJECTED
    }
