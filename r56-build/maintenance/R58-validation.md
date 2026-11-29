# R58 / 0.1.45 maintenance candidate — R58.2 validation checkpoint

Base maintenance branch: maintenance/r56-source-of-truth
R58.2 commit: 77d8d6f0b68162789bc962000eff608e16328c91
R58.2 GitHub Actions run: 45975498068
Run URL: https://github.com/1092679281/Android-/actions/runs/45975498068
Artifact ID: 15187905369
Artifact URL: https://github.com/1092679281/Android-/actions/runs/45975498068/artifacts/15187905369

## Source integrity

- R56 reconstructed baseline: 827 files, tree SHA-256 29bd33771f52538d918b8f9c2a66e6822b84d3e2c65a9817aff926dcde5fbec5.
- R57 candidate: 827 files, tree SHA-256 c0a92358ca8a283ad73f041274ef7915b15f7a10e5c9c45640f0e5f82ed91318.
- R58 candidate: 830 files, tree SHA-256 125ec362a2b4766fe1db4c7a63adaf26fe48afe4e893a078850662e893051fcb.
- R58.1 candidate: 832 files, tree SHA-256 4a3c8abacc5800c6d09059f1d4fde4ea99323c0eb105300cfa77e9d63d337501.
- R58.2 candidate: 832 files, tree SHA-256 2158c86e835dfa4a3c249554934374a2a6d399e4d7f5d0e3d1ca436afab799d9.
- R58.2 is an incremental continuation of the verified R56 reconstruction plus R57/R58/R58.1; no historical patch was replaced.
- R58.2 corrected the invalid function reference in Iap2SenderSession.kt and normalized Kotlin formatting. Spotless check is now a blocking gate after spotlessApply and the explicit MFi guard formatting correction.

## R58.2 GitHub Actions result

Run 45975498068 completed successfully on 2026-11-27T09:46:46Z.

- Source reconstruction and R57/R58/R58.1/R58.2 patch steps: passed.
- Spotless formatting check: passed.
- Standard unit tests: 1,482 tests; 0 failures, 0 errors, 0 skipped.
- Remote unit tests: 1,507 tests; 0 failures, 0 errors, 0 skipped.
- Standard Lint: passed.
- Standard Debug APK: built and APK signature verified.
  - package: com.mcarplay.app
  - versionName: 0.1.45-debug
  - versionCode: 1450000
  - SHA-256: f990efff0cd6ce301551e473ae311bd336a5c3ae59259212f4bd97974a101ef2
- Remote Debug APK: built and APK signature verified.
  - package: com.mcarplay.app.rd
  - versionName: 0.1.45-rd-debug
  - versionCode: 1450000
  - SHA-256: 1b75069cc8be780499733238db73cb31c30509bfdfbff7b59378a4c862c34ad0
- Artifact upload: passed; 58,630,326 bytes; retention 90 days.
- Build and signing verification do not constitute physical-device installation or launch validation.

## R58.2 source audit — remaining hard blockers

### MFi production verifier is intentionally unavailable

Exact source:
- app/src/main/java/com/mcarplay/app/iap2/MfiAuthenticationVerifier.kt
- app/src/main/java/com/mcarplay/app/iap2/Iap2SenderSession.kt
- app/src/main/java/com/mcarplay/app/bt/BtSession.kt
- app/src/main/java/com/mcarplay/app/airplay/VirtualIap2Link.kt
- app/src/main/java/com/mcarplay/app/airplay/AirPlayClient.kt

Findings:
- MfiAuthenticationVerifier.UNAVAILABLE returns TRUST_MATERIAL_UNAVAILABLE.
- Iap2SenderSession defaults to UNAVAILABLE.
- BtSession.runSenderSession constructs Iap2SenderSession without an authorized verifier.
- VirtualIap2Link also defaults to UNAVAILABLE and its production construction in AirPlayClient does not inject a verifier.
- Both production paths correctly fail closed: no 0xAA05, no authenticated milestone, no auth callback or MIB3 burst on an unverified response.
- Therefore real MFi authentication is not merely awaiting a test; there is currently no production verifier implementation or production injection path.
- Do not implement guessed certificate roots, bypass checks, or infer the MFi signature profile. Required input: authorized MFi trust anchors/certificate profile, licensed algorithm and message canonicalization specification, and known-good/known-bad challenge-response vectors. Private signing keys must not be added to the repository.

### 0x4300 ACK and vehicle SYN restart

Exact source:
- app/src/main/java/com/mcarplay/app/iap2/Iap2LinkEngine.kt
- app/src/main/java/com/mcarplay/app/iap2/Iap2SenderSession.kt
- app/src/main/java/com/mcarplay/app/transport/Iap2LinkChannel.kt

Findings:
- 0x4300 is sent through sendObservedControl, tracked in the reliable unacknowledged queue, and associated with an exact sequence receipt.
- PEER_ACKED requires a valid cumulative ACK advancing over the exact sent sequence; local write completion is recorded separately.
- If a new pure peer SYN arrives on an established Bluetooth link after the control session has begun, rebuildOnNewSyn causes the old link to be retired rather than carrying old authentication/endpoint state into a new negotiation.
- The current unit tests include synthetic new-SYN/ACK and retransmission cases. They are not a captured replay of the user's vehicle.
- No vehicle-side raw RX/TX capture has been supplied for the failing 0x4300 sequence. The current source can distinguish an observed peer SYN from a local close in its frame/termination records, but cannot prove why the head unit initiated it or whether the actual head unit's ACK encoding/sequence differs from the synthetic model.
- Required input: a privacy-scrubbed raw RX/TX byte trace with monotonic timestamps, from the first SYNC through 0x4300, any ACK, subsequent DETECT/SYN, and socket close. Preserve control, sequence, ACK, session ID, lengths, checksums and frame boundaries. Redact MACs, serials, keys and credentials without changing frame structure.

### 0x4301 / Wi-Fi / AirPlay

- R58.1 added a control-frame pump so 0x4301 is retained while waiting for the exact 0x4300 ACK; unrelated frames are deferred and duplicate 0x4301 is ignored in the same wait window.
- The corresponding unit test proves queue behavior, not actual head-unit delivery.
- Real 0x4301 receive, endpoint trust, Wi-Fi join, AirPlay SETUP/RECORD, video/audio/touch and reconnect remain unverified.

## Adversarial review status

- Six technical perspectives were reviewed by one assistant; this is not six independently executing agents or external reviewer sign-off.
- CI and unit-test evidence is available for the candidate.
- Independent protocol review and real vehicle trace review remain outstanding.

## Release status

Candidate only. No stable release or formal Release was created. No physical-device install/launch/crash validation and no real-vehicle protocol validation are claimed.


## R58.3 targeted E2LB probe experiment (2026-11-27)

R58.3 patch: r56-build/maintenance/R58.3-disable-speculative-detect-probe.patch.bz2
Compressed patch SHA-256: 39d49444fb1371e16f7d14b6bcef46e05f292a77302bb5080d78a5b675b6e203.
Uncompressed patch SHA-256: 37192a930a3b66d6bf2d359088263b9459ba141e0da6e4d7d5640f31aa8c5b9b.
Candidate tree: 832 files, SHA-256 ed5634d5b98a93da9fb7365d43415502e1f290d8eea76bb4df54cbf03a0b6ea0.

### Original R44 trace evidence (粘贴的文本 (1).txt)

The three failures have the same sequence:
- 0x4300 was sent as `awaitAck=false` / passive receipt (seq 110); this directly confirms the original sender did not request link-layer acknowledgement/retransmission for this request.
- The phone then observed repeated DETECT markers.
- The phone emitted a standalone DETECT marker reply (reply=1/2).
- A new pure SYN arrived from the peer roughly 18 ms after that reply in all three attempts:
  - 11:29:19.082 marker reply -> 11:29:19.100 peer SYN seq 118.
  - 11:29:27.539 marker reply -> 11:29:27.618 peer SYN seq 165.
  - 11:29:36.115 marker reply -> 11:29:36.190 peer SYN seq 187.
- Therefore the peer initiated the observed renegotiation. The temporal correlation between our standalone marker reply and the peer SYN is strong and repeatable, but the log omits raw wire bytes; it does not prove that the marker reply caused the peer restart.

### R58.3 change

- Keep E2LB conservative reliable send-window behavior.
- Disable only the speculative standalone marker echo for E2LB while an observed control request is awaiting ACK.
- Other engine users retain the previous default unless they explicitly disable the probe.
- Add regression coverage proving repeated DETECT markers do not produce outbound marker replies when disabled, and that the exact cumulative ACK still advances the 0x4300 receipt to PEER_ACKED.
- This is a targeted mitigation/experiment based on the repeated trace timing, not a proven root-cause fix. The vehicle must be retested to determine whether the SYN restart stops.

### R58.3 local focused validation

- Kotlin/JVM loopback smoke using the exact Iap2LinkEngine source: passed; marker replies remained suppressed and exact 0x4300 ACK was accepted.
- Full Gradle test execution could not be run in the local container because the Gradle 8.10.2 distribution was not cached and outbound DNS/network access was unavailable. GitHub Actions is the authoritative full Android validation gate for this patch.
- R58.3 Spotless, Standard/Remote tests, Lint and APK builds: pending the new GitHub Actions run.

## Important interaction with MFi gate

The historical R44 trace shows an unverified 0xAA03 response followed by a compatibility 0xAA05. R58 intentionally removed that unsafe behavior. In R58.2/R58.3 production construction, both Bluetooth Iap2SenderSession and AirPlay VirtualIap2Link still use MfiAuthenticationVerifier.UNAVAILABLE. Consequently the current candidate correctly aborts before sending 0xAA05 and will not reach 0x4300 on a real vehicle until an authorized MFi verifier and trust/profile material are integrated. Do not use test doubles or an authentication bypass to test around this blocker.

## R58.5 maintenance candidate

R58.5 applies after the formatted R58.4 source from commit
`2a24ebcd2d1b39f650aca767b7b7edbf4301a469`.
The R58.4 CI source has 834 files and tree SHA-256
`506c6b7ca9fd2f668730b88782245df9f1cf249903d380e76aa41da4c3d5a4dd`.
Replaying the R58.5 patch on that source produced 837 files and tree SHA-256
`ee63699431fde032169ee3bc33cdf6aa6dfa16c0bc7097766c0fbb3e26dc5173`.

- Network discovery releases its multicast lock after resolution, stop or failure. Network loss stops the old discovery and releases the
  video sender's streaming Wi-Fi lock. The streaming lock follows actual video output and is released on suspension or teardown.
- Audio sockets, recorder and codec have an idempotent shutdown path. A stopped negotiated stream cannot restart with the same key and
  counter. Projection revocation stops only its matching audio capture.
- Shizuku touch gestures are serialized and can send CANCEL on failure, replacement or display teardown. The new Binder transaction is appended.
- Projection grants are passed directly to the foreground service. Service teardown clears and stops the owned projection.
- The AirPlay controller's Ed25519 seed migrates to Android Keystore-backed AES-GCM storage while preserving the pairing ID. SRP server
  proofs use a timing-resistant comparison.
- The session's serial RTSP control worker bounds its pending queue and times out when idle. Decoder rate hints use a supported nominal
  frame rate with a fallback to the base configuration.
- CI builds both R8 Release variants as a separate verification gate and checks the Shizuku service name in the mapping. The application
  keeps R8 opt-in pending device verification. The build rejects dynamic or changing Release runtime versions when this gate is enabled.
  Linux CI pins and checks SHA-256 for 685 artifacts and metadata files across 388 resolved Gradle components.
  The checked-in manifest covers Debug tests and lint, APK packaging, and the optimized Release builds.

A local JVM run passed 46 focused audio and AirPlay tests, including the identity envelope and retired audio stream regressions.
Android Keystore migration on an actual device, Android 17 runtime behavior, real-vehicle 0x4300 ACK and renewed SYN timing, mDNS
reliability, and decoder behavior still require device or vehicle evidence. The production MFi trust material and verifier are still
required before this candidate can reach the authenticated 0x4300 exchange on the vehicle.


## R58.5.1 terminal MFi failure handling (2026-11-28)

Patch: `r56-build/maintenance/R58.5.1-mfi-auth-failure-stop.patch.bz2`

- Compressed patch SHA-256: `8a74bbcc23918d82a216d3dfacb4b597663f50b12a345304c0e892db82dc0f1a`.
- Uncompressed patch SHA-256: `69abb67dc45b6808bc5639f3b6fc8f527e8784465e99805f344044c78e9e0e34`.
- Candidate adds one Kotlin test file and updates sender-session and auto-reconnect tests (838 files before formatter normalization).
- Bluetooth startup now classifies `RESPONSE_UNVERIFIED` and `CRYPTOGRAPHICALLY_REJECTED` as terminal MFi blockers, reports a dedicated diagnostic, and stops automatic Bluetooth reconnect for that receiver. Manual connection remains available after the missing authorized verifier is supplied.
- The AirPlay virtual iAP2 path now forwards malformed, rejected, timed-out, and unverifiable MFi outcomes to the owning session. The owner tears down the failed attempt instead of silently waiting for a never-authenticated tunnel.
- Regression tests cover stable blocker classification and the virtual-link callback. Both paths remain fail-closed: no unverified `0xAA05`, no authenticated milestone, and no MIB3 burst.
- This patch does **not** implement the production MFi verifier. `Iap2SenderSession` and `VirtualIap2Link` still use `MfiAuthenticationVerifier.UNAVAILABLE` until the project receives authorized MFi trust anchors/certificate profile, licensed signature and canonicalization specification, and known-good/known-bad vectors. Do not add guessed roots, bypasses, or private keys.
- CI determinism finding: the pinned Gradle verification metadata was previously installed only after the Spotless/KtLint formatting steps. That allowed an unpinned formatter dependency to change a single Kotlin line between runs and invalidate the R58.4/R58.5 tree fingerprint. The workflow now installs the pinned metadata before the first formatter invocation and excludes that build-only file from candidate fingerprints and source archives.
- R58.5.1 CI run `46115158849` completed. R56–R58.5.1 reconstruction, patch application, source fingerprints, Debug APK packaging, optimized Release builds, R8 mapping checks, Android 17 install/launch smoke tests, and artifact upload succeeded. The aggregate test gate failed because `LogContractTest.codeAdviceCoversEveryDiagnosticCode` found that `tools/logbot/rules.py` omitted `MFI_AUTH_UNAVAILABLE` and `MFI_AUTH_FAILED`; the standard and remote variants each reported this same single assertion failure. R58.5.2 below adds the missing fail-closed advice and regression coverage.
- 0x4300/0x4301, Wi-Fi, AirPlay SETUP/RECORD, and video/audio/touch still require the authorized MFi gate to be cleared before the complete chain can be exercised on the E2LB vehicle. Existing synthetic tests are not real-vehicle acceptance.


## R58.5.2 MFi diagnostic advice coverage (2026-11-28)

Patch: `r56-build/maintenance/R58.5.2-logbot-mfi-diagnostic-advice.patch.bz2`

- Compressed patch SHA-256: `3b278079205a88525fe6852c546bcaa931ae525ac765f3bf184845192b299fb9`.
- Uncompressed patch SHA-256: `f7d54a9409f66156514c143f10a0b16666250d7076b22280d13fcb3a80244ebe`.
- Adds explicit Chinese diagnosis and remediation guidance for `MFI_AUTH_UNAVAILABLE` and `MFI_AUTH_FAILED` to `tools/logbot/rules.py`, preserving the fail-closed policy and explicitly forbidding authentication bypass.
- Updates the diagnostic code reference table and adds Python regression tests asserting both MFi failure codes return terminal, non-bypass guidance.
- Local Python logbot suite: 16/16 tests passed.
- Canonical source fingerprint: 838 files, `152cc1d2bd5f657fbe071456515956b2207303cc4e39214fb021eb4f8eaee3d3`. Raw formatter variants differ only in one line wrap in `SessionController.kt`; CI normalizes that exact whitespace-only variation before hashing.
- The first R58.5.2 CI attempt `46116628534` stopped before Android tests because the compressed patch archive checksum did not match the stored file. The patch archive and both blocking checksums were regenerated from the exact R58.5.1 formatted source; the next CI run must pass patch checksum, `git apply --check`, the 16-test logbot suite, and the 838-file candidate fingerprint before Android gates can start.


## R58.5.3 full maintenance audit and TimingServer lifecycle fix (2026-11-28)

Patch: `r56-build/maintenance/R58.5.3-full-maintenance-audit.patch.bz2`

- Compressed patch SHA-256: `708b2c31d7edcd77a92fe95f7f9a19a16ff187631611b64faa568e79f9d4582d`.
- Uncompressed patch SHA-256: `8021209128e9e4d167951f9e401f9aa29e69a69b6471df20f607ad94efa9110c`.
- Adds `docs/MAINTENANCE-AUDIT-2026-11-28.md` with measured whole-source risks and evidence. It separates confirmed defects from static-risk candidates.
- Fixes the `TimingServer.start()/stop()` socket ownership race; adds concurrent-start, start-vs-stop, real UDP timesync and restart regression tests. Also fixes target-row layout-param inflation, gates LE Audio to Android 13+, removes duplicate snackbar lookup and a dead API branch, localizes the display-scale percentage, and uses AppCompat drawable loading. Fixes the ReceiverDetectionRuntime check-then-set race: epoch changes and monotonic observation claims are serialized, rejected downstream attaches no longer become owners, and collecting requires exact observation equality.
- Corrects the stale `AirPlayClient` timing-server lifecycle comment.
- Local Kotlin compile and live UDP/concurrency smoke tests passed; fatal-error policy and receiver-observation ownership smoke tests passed; local logbot suite: 16/16 passed. `Bg.run()` now catches ordinary exceptions only; process-level handling delegates fatal `Error` types to Android's original handler, covered by a new unit test.
- Canonical source fingerprint after pinned Spotless formatting: 843 files, `17e35cfc2b2f8f0315b368bb9f66bee5c710d1f7589fb5f06e27ff4bafabba31`. The R58.5.3 patch is formatted with `spotlessApply` before `spotlessCheck` and fingerprinting; the earlier `d549...` value described the pre-format patch. Strict compressed/uncompressed patch SHA-256 checks and the canonical whole-source fingerprint remain enabled.
- GitHub Spotless, Standard/Remote Android tests, lint, Debug/Release/R8 and Android 17 smoke verification: pending.


## CI formatter fingerprint determinism correction (2026-11-28)

- Repeated CI runs showed two Spotless-accepted layouts for one boolean condition in `SessionController.kt`: a line break before `!connectCancelled` or the same expression on one line. No executable token or behavior changes.
- R58.5.1/R58.5.2/R58.5.3 fingerprint gates now normalize only that exact whitespace-only line-wrap before hashing. The expected canonical hashes remain strict for every other file and byte.
- This avoids a false source-integrity failure without weakening patch SHA-256 checks, source file counts, `spotlessCheck`, or Android test/build gates.


## R58.5.4 terminal MFi peer block and Bluetooth retry stop (2026-11-28)

Patch: `r56-build/maintenance/R58.5.4-terminal-mfi-autoconnect-block.patch.bz2`

- Compressed patch SHA-256: `e86ef9ddd7c07d1c786704dcd0c04c2094c569216ef58ffb8fd8a940ecbffa28`.
- Uncompressed patch SHA-256: `339a10fc92765f8b0660dce82355ba378b9f3bd0f83097b205c4c832b433af56`.
- Adds a terminal per-peer MFi authentication block so a known terminal authentication failure does not keep re-entering the Bluetooth automatic retry loop. It does not bypass MFi verification or manufacture authentication success.
- Canonical source fingerprint after pinned Spotless formatting: 845 files, `5a7eaa91031ef446662d3ec7887df088854db84e6e0b7daf03a731a73f07436d`.
- The R58.5.4 CI gate is ordered after R58.5.3 and the pinned dependency-checksum gate now depends on R58.5.4 success. A diagnostic source snapshot is retained if the strict fingerprint gate fails.
- Current CI established the compressed/uncompressed patch checksums and apply-check. A rerun exposed a stale Gradle Spotless task result: `spotlessApply` reported success but the following `spotlessCheck` still saw the pre-format line layout in `SessionController.kt`. The R58.5.4 step now forces both formatter tasks to rerun and captures the post-format source before the check, so the discrepancy can be inspected without weakening the formatting or fingerprint gates. Android tests/build remain pending.


## R58.5.5 Phase 1a / OTA verified checkpoint (2026-11-28)

- Verified immutable maintenance commit: `1a97ef61107b0bf8a8b38d4e25943ce36ad55b9c`.
- Canonical source: 850 files, SHA-256 `3b704fb8f83ba3c6f354291131be4fbcb9e9b2646e059138a5e0e72863864a7e`.
- Android CI [46150030038](https://github.com/1092679281/Android-/actions/runs/46150030038) passed all gates. The downloaded XML reports contain 1,515 Standard and 1,540 Remote tests, zero failures, errors or skips.
- [OTA run 46150030034](https://github.com/1092679281/Android-/actions/runs/46150030034) passed source/dependency integrity, same disposable rehearsal signer, Android 17 update of existing installation, and evidence upload. The persistent production-signing and release-draft jobs did not run.
- [Verified candidate artifact](https://github.com/1092679281/Android-/actions/runs/46150030038/artifacts/15265612117). This is a verified CI candidate, not a signed production release or vehicle acceptance.
- Phase 1a extracted the log, UI ports and legacy attempt adapter; Phase 1b/1c, T1/T2 and authorized MFi verification remain outstanding.

## R58.5.6 Phase 1b SessionEnvironment (2026-11-29) — T0 verified

- Immutable code commit: `bba192e1a2059a3e338f28ac0d00d792b036ec10`; reconstructed source contains 852 files with canonical SHA-256 `909a93ee1c21acc014515dbe35d5c222e148269ff19828e833c6624abc8be30c`.
- `SessionController` now accesses the diagnostic timeline, Bluetooth session gate, dimmer, screen-lock monitor, streaming Wi-Fi lock and physical screen power through typed `SessionEnvironment` ports. Production ports delegate to the existing singletons; resource owners and protocol sequencing remain unchanged.
- Round-reset extraction preserves the exact order: release the retiring sender's Wi-Fi lock; resolve app context and stop screen monitoring; deactivate dimmer. It does not detach Bluetooth.
- Two focused `SessionEnvironmentTest` cases cover sender-scoped lock release and cleanup order. Full CI also passed both variants: Standard 1,517 tests and Remote 1,542 tests (3,059 total; zero failures, errors or skips).
- [Android CI 46212572796](https://github.com/1092679281/Android-/actions/runs/46212572796) passed reconstruction, source fingerprint, Spotless, strict Gradle dependency verification, tests, Standard lint, Debug APK verification, both optimized R8 Release builds, Android 17 installation/startup and artifact upload.
- [OTA rehearsal 46212572808](https://github.com/1092679281/Android-/actions/runs/46212572808) passed. Android 17 installed versionCode 1450000 / 0.1.45, then `adb install -r` updated to versionCode 1460000 / 0.1.46. The rehearsal retained the same appId (10156), firstInstallTime, signing identity and granted POST_NOTIFICATIONS permission; the updated app launched successfully. Evidence: [rehearsal artifact 15290628876](https://github.com/1092679281/Android-/actions/runs/46212572808/artifacts/15290628876).
- Verified build artifact: [candidate source and Standard/Remote Debug APKs 15291285687](https://github.com/1092679281/Android-/actions/runs/46212572796/artifacts/15291285687). This is a CI candidate artifact, not a persistent-production-signed release.
- This proves same-signer in-place update mechanics with a disposable CI rehearsal key. It does **not** prove compatibility with the user's previously installed R58.5 Debug APK certificate. The production release-signing job is intentionally skipped on PRs; fixed production secrets/certificate continuity must be configured and verified before public OTA release.
- Phase 1a and 1b T0 checks are complete. Phase 1c cleanup unification, subsequent extraction phases, T1/T2 vehicle regression, authorized MFi validation and physical-device Bluetooth/media behavior remain outstanding.


## R58.5.7 Phase 1c unified attempt-end candidate (2026-11-29)

- Adds AttemptEndCoordinator and AttemptEndCoordinatorTest; applies one ordered Attempt cleanup plan to retireSession() / round reset, VideoSender.onEnded / receiver end, and disconnect() / terminal stop.
- The round-reset and terminal attempt-resource list retains the existing order and options. Terminal disconnect still quiesces the video socket, performs iPhone-ordered AirPlay TEARDOWN, then closes the client/sender in the existing asynchronous ConnectionSession teardown.
- Receiver-ended cleanup retains the old sender identity guard immediately after releasing that sender's Wi-Fi lock. It does not stop AudioSender or close AirPlayClient; it preserves screen-monitor, dimmer, physical-screen, shell-network and audio-teardown accounting order.
- Bluetooth detach is deliberately not an Attempt step; it remains only in terminal ConnectionSession teardown. ROUND_RESET cannot detach BT.
- Candidate source tree: 854 files, SHA-256 `b05aa9fd072f16377246c111a406e3f0e87108106fd79a08e3ccf8cc44dfb028`.
- T0 Android CI [46216253034](https://github.com/1092679281/Android-/actions/runs/46216253034) passed reconstruction, exact source fingerprint, Spotless, strict dependency verification, both test variants, Standard lint, Debug APK verification, optimized Release/R8 builds, Android 17 installation/startup and artifact upload. Archived XML test results: Standard 1,522; Remote 1,547; total 3,069, with zero failures, errors or skipped tests. Both variants include `AttemptEndCoordinatorTest`.
- OTA rehearsal [46216253010](https://github.com/1092679281/Android-/actions/runs/46216253010) passed the same-source verification and Android 17 in-place update. Evidence [artifact 15292857351](https://github.com/1092679281/Android-/actions/runs/46216253010/artifacts/15292857351) records appId 10156 updated from versionCode 1450000 to 1460000; firstInstallTime remained `2026-11-29 02:58:28`, POST_NOTIFICATIONS remained granted, and the package launched after update. This is a disposable same-signer rehearsal, not proof of compatibility with the user's old R58.5 Debug certificate.
- Verified CI source and Standard/Remote Debug APK artifact: [15292786580](https://github.com/1092679281/Android-/actions/runs/46216253034/artifacts/15292786580). It is a CI candidate, not a production-signed public release. The production-signing/release-draft job was skipped on this PR run.
- Phase 1c T0 is complete. Phase 2–6, T1/T2 vehicle regression, authorized MFi validation and physical-device Bluetooth/media behavior remain outstanding.


## R58.5.8 Phase 2a EventCommandRouter candidate (2026-11-29)

- Based on the T0-verified R58.5.7 source tree (854 files; canonical fingerprint `b05aa9fd072f16377246c111a406e3f0e87108106fd79a08e3ccf8cc44dfb028`).
- Extracts the event-channel command `when(type)` dispatch into `session/EventCommandRouter`. The existing HID, iAP2, force-keyframe, changeModes, requestUI and unknown-command business bodies remain inline as injected handlers; this phase does not move or rewrite protocol business logic.
- The current-attempt predicate preserves the prior short-circuit guard: first compare `currentClient === client`, then evaluate `!wasCancelled()`. A stale attempt drops the event before any handler is invoked.
- Adds four JVM tests: five supported command routes, unknown/missing type fallback, stale-attempt drop, and exact type matching. An isolated Kotlin compiler smoke test passed locally. The full Gradle/Android suite is not available in the local container (Gradle distribution download is blocked); GitHub CI is authoritative.
- CI run [46219887497](https://github.com/1092679281/Android-/actions/runs/46219887497) completed the Phase 1a/1b/1c replay successfully. Phase 2a `spotlessApply` and `spotlessCheck` both passed; the strict fingerprint gate correctly rejected the pre-format local hash `394446c7521c924fdf0e45e99b9a0df0745e3c62c7c4b3968aff4f42c3d92412`. Recomputing from the uploaded CI diagnostic source confirms the post-Spotless canonical tree is 856 files, SHA-256 `db072a03c4444035b99e3aec0291ad47982ab899520e8ac8e079953b98418a3b`. The Android and OTA gates are now pinned to this post-format value and must pass on rerun.
- T0 Android CI, both Debug variants, Release/R8, Android 17 startup and OTA in-place update are pending. Do not distribute this candidate until the strict source fingerprint and all CI/OTA gates pass. Production signer continuity with the previously installed R58.5 Debug APK remains a separate release gate.


## R58.5.8 Phase 2a — T0 已通过（2026-11-29）

- 最终源码提交：`daabd50304ba92d29b521ef05a2a7dfb10cc9976`；856 文件 CI Spotless 后指纹：`db072a03c4444035b99e3aec0291ad47982ab899520e8ac8e079953b98418a3b`。
- [Android CI 46220704952](https://github.com/1092679281/Android-/actions/runs/46220704952) 全部通过：Standard 1,526、Remote 1,551，共 3,077 个单测；失败、错误、跳过均为 0。Spotless、严格 Gradle 依赖校验、Lint、Debug 两变体、Release/R8 两变体、Android 17 双变体启动通过。
- 新增 `session/EventCommandRouter` 与 4 条测试：五类命令分发、未知/缺失命令回退、过期轮次丢弃、严格 type 匹配。
- [OTA 演练 46220704893](https://github.com/1092679281/Android-/actions/runs/46220704893) 通过：Android 17 上 versionCode 1450000 → 1460000 覆盖安装；appId 10156、firstInstallTime、POST_NOTIFICATIONS 授权与本轮演练签名身份保持，更新后 MainActivity 启动成功。证据：[artifact 15293843312](https://github.com/1092679281/Android-/actions/runs/46220704893/artifacts/15293843312)。
- CI 源码、Debug APK 与测试报告：[artifact 15294377496](https://github.com/1092679281/Android-/actions/runs/46220704952/artifacts/15294377496)。StandardDebug 与 RemoteDebug 仅供 CI 验证，versionName 仍为 0.1.45-debug；它们不是正式 OTA 包。
- OTA PR 演练中的 `Build signed standard OTA package` 与 `Upload verified signed OTA package` 按设计跳过；本次只证明同一临时演练密钥下的覆盖安装机制，不是正式签名发布。
- 当前 CI Debug 证书 SHA-256：`b68a58ec17c0b9664e575c3e3a61921af552fa3965be7f8a8cc6702cb567c5a5`；前一轮 CI Debug 证书为 `ccf90d8e525f23b94c28f04fb917acdc567a907e2c3c0155edb291cd7c934f1b`，两轮不一致。旧 R58.5 用户安装包证书 `24abcd283ba26f3d92c7d1d2d683ac02abc4791c52dc10f55e4f3217e46a6176` 的原始 keystore 未保存，无法用新 Debug APK 直接覆盖。首次迁移到固定签名 StandardRelease 需单独确认数据备份/迁移方案；后续正式版本应持续使用同一 Release keystore。
- 正式 Release Secrets / `OTA_SIGNER_SHA256` 是否已配置，GitHub 普通仓库接口无法确认；未运行正式签名发布，不生成/轮换密钥，不发布 Release。
- Phase 2b 开始前，Phase 2a 的 T0 CI/OTA 演练已通过；T1/T2 实车回归与授权 MFi 验证仍待完成。

## R58.5.9 Phase 2b — T0 Android CI 与 OTA 演练通过（2026-11-29）

- 候选提交：`0f09aef8dddbb60e5ec5afb3d4b247d7fda9baca`。
- [Android CI 46226342429](https://github.com/1092679281/Android-/actions/runs/46226342429) 完成且成功：R56 精确重建、R57 至 R58.5.9 补丁应用、严格依赖校验、两种 Debug 变体单测与 Lint、两种 Release/R8 构建、Android 17 两变体安装启动检查均通过。
- CI 源码、Debug APK 与测试报告：[artifact 15296940223](https://github.com/1092679281/Android-/actions/runs/46226342429/artifacts/15296940223)。这是验证候选产物，不是正式签名发布包。
- [OTA 演练 46226342427](https://github.com/1092679281/Android-/actions/runs/46226342427) 完成且成功。Android 17 上 Standard 包从 versionCode 1450000 / versionName 0.1.45 更新到 versionCode 1460000 / versionName 0.1.46；更新前后 app UID 为 10156，firstInstallTime 保持 `2026-11-29 05:13:42`，签名摘要标识保持 `1f02f5a8`，POST_NOTIFICATIONS 仍为 granted。证据：[OTA rehearsal artifact 15296359776](https://github.com/1092679281/Android-/actions/runs/46226342427/artifacts/15296359776)。
- OTA 使用同一临时 rehearsal key，证明同签名 APK 的覆盖安装机制与本轮模拟器数据/权限保留；不证明旧用户 R58.5 Debug 证书可兼容，也不证明正式 Release keystore 已配置。
- workflow 中正式签名 OTA 包构建/上传步骤按 PR 演练设计跳过；未发布正式包，未创建或轮换签名密钥。
- Phase 2b 的 T0 自动化验证通过。T1/T2 实车回归、真实 MFi 授权设备验证、不同 Android OEM/车机组合仍未完成。

## R58.5.9 Phase 2b — EndpointResolver candidate (2026-11-29)

- 基于 Phase 2a T0 通过的 856 文件源码指纹 `db072a03c4444035b99e3aec0291ad47982ab899520e8ac8e079953b98418a3b`。
- 将 ctrl 邀请等待、mDNS 端点解析/合并、配对期间刷新、TXT 字段解析、晚到 0x4301 优先级合并从 SessionController 移入 `net/EndpointResolver`；SessionController 只保留网络/广播/观测归属的注入适配器。
- 端点解析顺序、IPv6-only 可用判定、网关候选原排序、0x4301 权威字段优先、ACCESSORY 凭据优先、ctrl 新鲜邀请/重公告/mDNS grace 和取消/超时行为均保持原规则；新增纯 JVM DTO `EndpointBrowserInfo`，避免测试依赖 Android NsdServiceInfo。
- 新增 11 条 EndpointResolver JVM 测试，覆盖 mDNS 字段补全、端口权威性、IPv6-only、网关兜底策略、晚到端点凭据/地址优先级、邀请超时/取消/新鲜邀请与 mDNS grace。
- Phase 2b CI 格式化后 858 文件指纹：`820cf069ed572449db03a40fc769f3ad4f9017f31529c3fabcf2f55960e75384`；严格指纹已由 CI 诊断源码复算确认，正在将 Android 与 OTA 两个门禁固定到此值。首轮 Phase 2b CI [46225578619](https://github.com/1092679281/Android-/actions/runs/46225578619) 已完成补丁应用与 Spotless；仅因首次指纹占位值触发 fail-closed 门禁而停止。CI 报告及本地复算一致为 `820cf069ed572449db03a40fc769f3ad4f9017f31529c3fabcf2f55960e75384`，Android 与 OTA 门禁现已同步。下一轮完整测试待运行。此前 5e0/c7 两次运行暴露并修正补丁脚本守卫检查问题，未进入应用编译；另一次 53c2 运行在 Kotlin 插件标记 POM 的严格依赖校验处失败，未更改任何 checksum；f40a 运行已通过该依赖门禁。T1/T2 实车回归和授权 MFi 验证仍待完成.
