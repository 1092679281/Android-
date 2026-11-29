# Phase 2c.5 — Known-SSID manual WLAN handoff waiting

Baseline: PR #21 at `7ba0745c8f46a8e12512f5d69f74666297cfffea`.

- Moves the remaining known-SSID manual-WLAN poll from `SessionController` into `CarWifiJoiner`.
- Preserves the 120-second wait budget, 1-second polling, 8-second unknown-current confirmation delay, and 5-second progress hints.
- Normalizes quoted SSIDs and treats Android's unreadable SSID sentinels as unknown instead of waiting blindly.
- A user confirmation still binds only the exact Network shown in the confirmation token; no wildcard Wi-Fi binding is introduced.
- A complete late `0x4301` for the same RFCOMM observation is checked before/after SSID reads, before binding after confirmation, and again at the timeout boundary. The late endpoint takes over without reporting the stale manual wait as a successful bind.
- Seven JVM regressions cover quoted SSIDs, unknown SSID handling, cancellation, timeout-boundary delivery, and late-endpoint priority during confirmation.

Canonical source: 861 files, SHA-256 `8630a4284236c08a35edf3f297e95b7aa11a70dcb70bf611e1ecd5c3169c0ab1`. Android CI and the OTA workflow verify the same tree.

- Uncompressed patch SHA-256: `ffd4329eac49e7817eb7856203800b3c8dd038eecb7363b8479f0bc569688d6a`
- Compressed patch SHA-256: `5e2ef085c8736c4d3ca0d3193d3d1e74957782200eed500819866365d2134e5c`

Local targeted Kotlin check: 30/30 tests passed. Full Android CI, OTA rehearsal, and physical phone/vehicle validation remain separate gates.
