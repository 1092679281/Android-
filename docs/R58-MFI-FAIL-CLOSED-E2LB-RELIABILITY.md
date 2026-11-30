# R58 / 0.1.45 — MFi fail-closed and E2LB reliable availability

## Why this change exists

R57 CI proved the Android build and tests, but source review found that both the Bluetooth sender and virtual iAP2 tunnel could emit `0xAA05` after merely observing a structurally valid `0xAA03`. The diagnostic progress model also allowed the historical `IAP2_AUTH_SIGNAL_UNVERIFIED` milestone to clear the MFi blocker. That behavior conflicts with the project acceptance rule: receiving a signature-shaped response is not authentication.

The repository does not contain an authorized MFi trust anchor, the licensed iAP2 authentication profile, or a verified certificate/signature test vector. The production verifier therefore returns `TRUST_MATERIAL_UNAVAILABLE` and the protocol fails closed. Test-only verifier doubles exist under `src/test` solely to exercise post-authentication orchestration; they are not packaged in the app and do not claim cryptographic validity.

## MFi changes

- Strict TLV parsing now returns the unique parameter value after validating the entire stream.
- Bluetooth and virtual tunnel paths pass the complete `0xAA01` certificate TLV container, complete `0x1D01` receiver-identification body, exact challenge and signature bytes to `MfiAuthenticationVerifier`, so a licensed implementation has the inputs needed for receiver-identity binding.
- Verifier/provider exceptions are converted into a hard rejection; duplicate or out-of-phase certificate responses cannot replace an outstanding challenge.
- Only `MfiVerificationResult.VERIFIED` permits `0xAA05`, authenticated milestones, MFi success memory, authentication callbacks, or the MIB3 burst.
- Invalid, unavailable, malformed, rejected or timed-out verification aborts. No compatibility success signal is sent.
- The diagnostic blocker is cleared only by `IAP2_AUTHENTICATED`; the historical unverified milestone is informational only.

## E2LB changes

- `sendObservedControl` now tracks `0x4300` in the ordinary unacknowledged queue and retransmits the same sequence under the negotiated link policy.
- A real cumulative ACK must cover the exact `0x4300` sequence to set its receipt to `PEER_ACKED`; stale SYN|ACK or local stream writes do not count. The startup path waits through the bounded retry budget before classifying an unacknowledged request.
- A received `0x4301` without the exact `0x4300` link ACK is rejected as `START_SESSION_WITHOUT_LINK_ACK`; it cannot bypass the transport confirmation gate.
- If the peer negotiated zero retransmissions / no ACK-capable path, E2LB `0x4300` is not sent as fire-and-forget.
- If no `0x4301` arrives, E2LB endpoint handoff requires an independently verified invite or Wi-Fi credential handoff. A transport ACK alone is not CarPlay startup.
- The receiver-specific SINGLE_GROUP fallback is recorded only when the written `0x4300` sequence itself is unacknowledged at retry exhaustion, or a peer-initiated SYN ends that same outstanding request; an unrelated packet timeout cannot trigger it.

## Verification plan and limitations

The R58 CI must run the full Standard/Remote unit tests, Standard Lint, Spotless audit, and both debug APK builds. Local test doubles validate orchestration only. No real MFi certificate chain or challenge signature can be accepted until the authorized trust anchor and licensed algorithm profile are integrated. Real vehicle ACK, 0x4301, Wi-Fi, AirPlay SETUP/RECORD, video/audio/touch and reconnect remain vehicle gates.
