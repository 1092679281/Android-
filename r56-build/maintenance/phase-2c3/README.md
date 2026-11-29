# Phase 2c.3 — Wi-Fi specifier fallback and saved-network cleanup

Baseline: PR #21 at `8531193bdac096d784ec14bcb360334a7bc2f042`, with both Android CI and OTA rehearsal passed.

- Moves the quick and deep specifier fallback from `SessionController` into `CarWifiJoiner`. Shizuku shell access, user prompts, and the specifier retry windows remain at their existing boundaries.
- Quick fallback still binds only a verified handle for the target SSID. Deep fallback preserves the existing 10-second connect command timeout and the 30 × 300 ms association polling.
- An unreadable saved-network list stops the deep shell fallback. A previously saved network is never marked for automatic cleanup.
- Cleanup tracks a single newly observed network ID following explicit shell acceptance, then rechecks that it is the only ID for the recorded SSID before invoking Android's `forget-network <networkId>`. An explicit shell acceptance is also required to report successful cleanup.
- JVM cases cover exact matching, cancellation, unverifiable lists, previously saved networks, changed IDs and shell failure responses.

Canonical source: 861 files, SHA-256 `e5373357392b19d51bdb7c44018572ca46e66be68eaadb71c7e7c5b93f15eab2`. CI and OTA check the same tree.

- Uncompressed patch SHA-256: `7bc4336f5be0ee4a29f1504f33e5e939a2197457ac5cf1b7cf27d72e66e3cfe3`
- Compressed patch SHA-256: `dbd78fdaedf4336e079e74b27a2ea19619e22600066fd92a3b7fef3c8dd6ebbc`

Manual WLAN fallback and physical-device/vehicle validation remain separate.
