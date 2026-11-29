# Phase 2c.5 — Known-SSID manual WLAN handoff waiting

Baseline: PR #21 at `ea6dc679cac2658464b4e2a1c31894314fc0b51b`.

- Moves the remaining known-SSID manual-WLAN poll from `SessionController` into `CarWifiJoiner`.
- Preserves the 120-second wait budget, 1-second polling, 8-second unknown-current confirmation delay, and 5-second progress hints.
- Normalizes quoted SSIDs and treats Android's unreadable SSID sentinels as unknown instead of waiting blindly.
- A user confirmation still binds only the exact Network shown in the confirmation token; no wildcard Wi-Fi binding is introduced.
- A complete late `0x4301` for the same RFCOMM observation is checked before/after SSID reads, before binding after confirmation, and again at the timeout boundary. The late endpoint takes over without reporting the stale manual wait as a successful bind.
- Seven JVM regressions cover quoted SSIDs, unknown SSID handling, cancellation, timeout-boundary delivery, and late-endpoint priority during confirmation.

Canonical source: 861 files, SHA-256 `4a9f5210c717e341592c9cc39314c64652d116e068f97e3dbd79f20802f16428`. Android CI and the OTA workflow verify the same tree.

- Uncompressed patch SHA-256: `75411f2b39364cdcd28017c590c8b611e80218d45d3be48cb23b60239f69b4b6`
- Compressed patch SHA-256: `0589cb69bc41c4f4e6b1fc3f66a723ad72cc314a2ed82535aba6722a2ffc343e`

Local targeted Kotlin check: 30/30 tests passed. Full Android CI, OTA rehearsal, and physical phone/vehicle validation remain separate gates.
