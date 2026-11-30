# R54 — iAP2 synchronization and MFi parameter structure

## Scope

R54 is a source-level protocol-hardening candidate based on R53 / 0.1.40. It does not alter the iAP2 wire format, challenge sizes, retransmission policy, E2LB SINGLE_GROUP/DUAL_GROUP selection, or Wi-Fi/AirPlay handoff policy.

## Finding 1: synchronization payload adoption was inconsistent

`SynchronizationPayload.decode()` previously accepted any payload with at least ten bytes and silently ignored a trailing one- or two-byte partial session descriptor. The first negotiation path adopted the decoded table without the same invariant checks that the live-link restart path applied. This allowed a malformed initial table to be adopted and echoed.

## Change

- Require the descriptor tail `(payloadSize - 10)` to be divisible by three.
- Validate `maxOutgoing` in `1..127`, `maxLength >= 64`, exactly one control session (`kind=0`), non-zero session IDs, kinds in `0..2`, non-zero versions, and unique session IDs.
- Apply the same decoder/validator to initial SYN, SYN-ACK and later renegotiation.
- Accept synchronization frames only with exact control values SYN (`0x80`) or SYN|ACK (`0xC0`) and session ID zero.
- Ignore invalid synchronization frames before peer-table adoption, acknowledgement handling or SYN-ACK response. The link remains in negotiation and can follow its existing bounded timeout/retry path.

The validation invariants mirror the checks that already existed in the old `NORMAL`-state restart branch; R54 moves them earlier and shares them rather than introducing a new, looser rule.

## Finding 2: MFi response TLVs were not structurally checked

The sender previously treated any `0xAA01` frame as a certificate response and any `0xAA03` frame as a challenge response, regardless of whether parameter 0 existed or had a non-empty value. A malformed/empty response could therefore reach the compatibility `0xAA05` path.

## Change

- Add `MfiParameterEvidence.inspectNonEmptyParameter()` to validate the entire TLV stream, require exactly one non-empty parameter 0, and reject malformed lengths, truncated headers/values, missing parameters and duplicate parameter 0.
- Apply it to `0xAA01` and `0xAA03`.
- Abort before sending `0xAA05` if either structure is malformed.
- Keep the state and logs explicit: a structurally present `0xAA03` is still **not** a cryptographically verified signature; the certificate chain is still not validated.

## Verification

- 58 focused Kotlin/JVM tests compiled and executed with `kotlinc-jvm 1.9.0` and a minimal JUnit-compatible runner.
- Includes the existing `Iap2LinkEngineTest`, synchronization payload invariants, MFi TLV parser edge cases, and bring-up state tests.
- Includes 10,000 deterministic malformed-input fuzz iterations across the synchronization payload and MFi TLV parsers.
- 8 source-contract checks passed.
- `git diff --check` passed.

## Not verified / blockers

- Full Android Gradle test/lint/Spotless/build gate: attempted, but wrapper could not download Gradle 8.10.2 because DNS lookup for `services.gradle.org` failed (`UnknownHostException`).
- Android SDK is not configured (`ANDROID_HOME` and `ANDROID_SDK_ROOT` are unset).
- `Iap2SenderSession.kt` Android application integration was reviewed in source but not compiled by the standalone JVM harness.
- No APK was packaged, signed, installed or tested.
- No real E2LB vehicle test, MFi certificate-chain/signature verification, 0x4300 acceptance, 0x4301 delivery, Wi-Fi handoff, AirPlay SETUP/RECORD, video/audio/touch test was performed.

R54 is a source candidate, not a release-ready APK and not a claim that the original Bluetooth/CarPlay connection failure is fixed.
