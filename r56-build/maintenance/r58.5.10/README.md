# R58.5.10 — Phase 2c.1 Car Wi-Fi binding core

Baseline: `maintenance/r58.5-lifecycle-and-identity` at `90e766c31e07d8f5df8117ee4570a3def3c40aa9`.

This is the first behavior-preserving slice of the planned Phase 2c extraction. It does **not** claim that the full `CarWifiJoiner` extraction is complete.

## Changes

- Introduces `net/CarWifiLink` as the narrow, platform-backed network-binding interface implemented by `WifiCarPlayConnector`.
- Introduces `net/CarWifiState` to own the atomic SSID/passphrase snapshot, bound SSID, one-shot shell fallback cleanup marker, and per-SSID saved-network prompt deduplication.
- Introduces `net/CarWifiJoiner` for verified Network selection, serialized verified binding, and the binding/ctrl-advertiser handoff callback.
- Moves `HandoffWifiGuard` and pure Wi-Fi binding selection/token helpers into `net/`.
- Keeps Shizuku, `WifiNetworkSpecifier`, user prompts, manual WLAN fallback, and high-level 0x5703/0x4301 orchestration in `SessionController` for a later Phase 2c slice.
- Adds JVM tests for atomic credential replacement, including concurrent SSID/passphrase snapshot reads, one-shot cleanup/prompt state, cancellation, and refusal to bind an unverified wildcard Wi-Fi network.

No iAP2, MFi, AirPlay, media, package identity, signing, or release behavior is changed.

## Integrity

- Uncompressed patch SHA-256: `dace9e7fed47bd8598b9356a770dca927529578f4b16625eb7fc9082077992e9`
- Compressed patch SHA-256: `8950139389927358a6b80aa01a558b43fb955757b62f91855ad7a826dd8307c1`
- Canonical formatted source tree: 861 files, SHA-256 `f5906cd7e6fea08949b29e940598bf0365a4740fe4134c256c3ee322cf635a23`.

The CI workflow verifies both digests, applies the patch with `git apply --check`, runs Spotless, and enforces a canonical source-tree fingerprint before Android tests/builds. The source fingerprint and Spotless gates passed in run `46234354746`; full Android T0 tests/builds are pending the follow-up run after pinning this fingerprint. T1/T2 device and vehicle validation remain separate.
