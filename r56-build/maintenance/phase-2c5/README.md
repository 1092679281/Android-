# Phase 2c.5 — Known-SSID manual WLAN handoff waiting

Base candidate: Phase 2c.4 at PR #21 commit `ea6dc679cac2658464b4e2a1c31894314fc0b51b` (861 files, SHA-256 `5d7067081e9c62d1c25050317e75790b8464fc12d3c5fdc7248a4ccd42df11d0`).

- Moves the remaining known-SSID manual-WLAN poll from `SessionController` into `CarWifiJoiner`.
- Preserves the 120-second wait budget, 1-second polling, 8-second unknown-current confirmation delay, and 5-second progress hints.
- Normalizes quoted SSIDs and treats Android's unreadable SSID sentinels as unknown instead of waiting blindly.
- A user confirmation still binds only the exact Network shown in the confirmation token; no wildcard Wi-Fi binding is introduced.
- A complete late `0x4301` for the same RFCOMM observation is checked before/after SSID reads, before binding after confirmation, and again at the timeout boundary. The late endpoint takes over without reporting the stale manual wait as a successful bind.
- Seven JVM regressions cover quoted SSIDs, unknown SSID handling, cancellation, timeout-boundary delivery, and late-endpoint priority during confirmation.

Canonical source after pinned Spotless formatting: 861 files, SHA-256 `cb3df838320237e00c500aa28131422626960ace8ea65827528f83fd8b8c2760`. Android CI and the OTA workflow verify the same tree.

- Uncompressed patch SHA-256: `3c547ff60ac0dcedc659e339d842306ef77ee2b8beabbcaab262cf9b662a7b31`
- Compressed patch SHA-256: `7dff669d74d461bf43b4eaa70b23a0da8124d08f0f2cfbe40171d1aee93244bf`

Local targeted Kotlin check: 30/30 tests passed. Full Android CI, OTA rehearsal, and physical phone/vehicle validation remain separate gates.
