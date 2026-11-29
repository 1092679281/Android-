# Phase 2c.4 — Manual WLAN waiting

Baseline: PR #21 at `28b4280aa610e4c10e7f5151dc7e8f86826cd3e5`.

- Moves the ordinary manual-join poll and the endpoint's manual fallback poll to `CarWifiJoiner`.
- The settings path still waits for up to 120 seconds at 5-second intervals. Endpoint fallback polls immediately, then every second for up to 45 seconds, retaining the WLAN reminder cadence.
- Cancellation is checked again after the SSID read. A cancelled attempt cannot report a match or trigger a WLAN reminder.
- Only an exact target SSID can complete the wait. The session still verifies the Network handle or requests user confirmation before binding.
- Clipboard, WLAN settings launch, and the handoff path that allows a late 0x4301 to take ownership remain in `SessionController`.
- Five JVM regressions cover both timeout budgets, an exact match, and cancellation during a delay or an SSID read.

Canonical source: 861 files, SHA-256 `5d7067081e9c62d1c25050317e75790b8464fc12d3c5fdc7248a4ccd42df11d0`. Android CI and OTA verify the same tree.

- Uncompressed patch SHA-256: `5d62dc3c25d5496d7c0a165d0502e7b014631d2e5ad8507cc1dd888f535c2c0b`
- Compressed patch SHA-256: `e58d56053d2ac952f2e46daed22db4a6eed372ba5a5dc50099bf37870e21c96e`

Physical phone and vehicle validation remain separate.
