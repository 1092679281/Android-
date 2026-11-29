# R58.5.10 — Phase 2c.1 Car Wi-Fi binding core

Baseline: `maintenance/r58.5-lifecycle-and-identity` at `90e766c31e07d8f5df8117ee4570a3def3c40aa9`.

This is the first behavior-preserving slice of the planned Phase 2c extraction. It does **not** claim that the full `CarWifiJoiner` extraction is complete.

## Changes

- Introduces `net/CarWifiLink` as the narrow, platform-backed network-binding interface implemented by `WifiCarPlayConnector`.
- Introduces `net/CarWifiState` to own the atomic SSID/passphrase snapshot, bound SSID, one-shot shell fallback cleanup marker, and per-SSID saved-network prompt deduplication.
- Introduces `net/CarWifiJoiner` for verified Network selection, serialized verified binding, and the binding/ctrl-advertiser handoff callback.
- Moves `HandoffWifiGuard` and pure Wi-Fi binding selection/token helpers into `net/`.
- Keeps Shizuku, `WifiNetworkSpecifier`, user prompts, manual WLAN fallback, and high-level 0x5703/0x4301 orchestration in `SessionController` for a later Phase 2c slice.
- Adds JVM tests for atomic credential replacement, one-shot cleanup/prompt state, cancellation, and refusal to bind an unverified wildcard Wi-Fi network.

No iAP2, MFi, AirPlay, media, package identity, signing, or release behavior is changed.

## Integrity

- Unified patch SHA-256: `ca74362428cc502ef02fc0ffb65ca7c48f62f0c69de98d636d2f19e75e1f2d25`

The CI workflow verifies the digest, applies the patch with `git apply --check`, runs Spotless, and enforces a canonical source-tree fingerprint before Android tests/builds. T0 is pending until that run succeeds. T1/T2 device and vehicle validation remain separate.
