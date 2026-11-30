package com.mcarplay.app.iap2

/** Synthetic orchestration seam only; this does not perform or claim real MFi cryptography. */
internal object TestMfiVerifier {
    val VERIFIED =
        MfiAuthenticationVerifier { certificate, receiverIdentification, challenge, signature ->
            if (certificate.isNotEmpty() && receiverIdentification.isNotEmpty() && challenge.isNotEmpty() && signature.isNotEmpty()) {
                MfiVerificationResult.VERIFIED
            } else {
                MfiVerificationResult.SIGNATURE_REJECTED
            }
        }
}
