# R58.5.11 — Phase 2c.2 silent Wi-Fi join extraction

Baseline: the R58.5.10 reconstructed source tree (861 files, canonical normalized SHA-256 `f5906cd7e6fea08949b29e940598bf0365a4740fe4134c256c3ee322cf635a23`).

This is the second behavior-preserving slice of the planned Phase 2c Wi-Fi join extraction. It moves the silent Shizuku system-Wi-Fi join sequence into `CarWifiJoiner`; it does **not** claim that all Wi-Fi join, specifier, prompt, or handoff behavior has been extracted.

## Changes

- Moves the silent join critical section from `SessionController` into `CarWifiJoiner`.
- Adds `CarWifiJoinRuntime` as the narrow platform boundary for Wi-Fi enabled state, Shizuku shell commands, phase hints, elapsed time, and cancellable waiting.
- Moves the existing WLAN-enable wait and exact-SSID association wait into the joiner while preserving the 8 s enable command, 20 s connect command, 10 s WLAN-enable window, 25 s SSID window, 500 ms polling, and 3 s progress logging cadence.
- Keeps Shizuku readiness gating, `WifiNetworkSpecifier`, saved-network prompts, manual WLAN fallback, WEP compatibility flow, and 0x5703/0x4301 orchestration in `SessionController`.
- Adds focused unit coverage for the verified silent-join path, already-connected target, shell failure, WLAN-enable failure, cancellation before and after shell execution, timeout, and refusal to bind an unverified network.

No iAP2, MFi, AirPlay, media, package identity, signing, or release behavior is changed.

## Integrity

- Uncompressed patch SHA-256: `fe6c37f67730d0b51fb3d85c45334df7f939bf081ea8d69be32ad73d564415c8`
- Compressed patch SHA-256: `0ee98322fe5af5ad8d73b78852ebded11750db145f16c0ec46d3d485e03efff1`
- Canonical formatted source tree: 861 files, SHA-256 `534b8be6466e143ed593278c8999d7fb2913473d651a44a329b030ab9e23ed8d`. Both CI and OTA pin this Phase 2c.2 tree.
- The verification workflow applies the patch only after R58.5.10 passes, runs Spotless, checks the reconstructed source and OTA archive against each other, and then runs the existing Android test, lint, APK, R8, and Android 17 smoke-test gates.

T1/T2 phone, head-unit, and vehicle validation remain separate from CI.
