# mcarplay source index / 源码索引

## Canonical source

- Current candidate: **R58 / 0.1.45** (`app/build.gradle.kts` -> `appVersionName = "0.1.45"`).
- This is a source candidate, not a stable release. R57 / 0.1.44 passed full Android CI and both debug APK verification; R58 CI is the next gate. No vehicle acceptance is claimed. Production MFi authentication is fail-closed until authorized trust anchors and the licensed signature profile are integrated.
- The immutable full R56 candidate archive is `mcarplay-0.1.43-R56-source-CANDIDATE.zip` (SHA-256: `686f1968b5846fe49e55f9b96032c21d77e5408f281d13434b79831d34afcbff`).
- Verified historical baseline: R44 / 0.1.31. Its source archive is retained separately; do not overwrite it with a newer candidate.

## Where the GitHub source lives

- `1092679281/Android-` is the user's build/reconstruction repository. It stores versioned patch chains and GitHub Actions workflows; it is not a normal Android project at the repository root.
- The immutable R56 source is reconstructed from the R44 verified source artifact by applying ordered R45→R56 patches under `r56-build/patches/`; R57 and R58 are separate maintenance deltas under `r56-build/maintenance/` and do not rewrite that history.
- The upstream project is `https://github.com/wangxso/mcarplay`. The R56 candidate changes are local maintenance changes and must not be represented as an upstream release.

## Folder rules

- `app/`, `gradle/`, `tools/`: application and build source.
- `docs/`: maintained technical documentation and review notes.
- `docs/provenance/source-fingerprints/`: historical source fingerprints; the GitHub reconstruction workflow moves them here after applying the version patches. Retained for provenance, not required for builds.
- `archive/`: legacy build scripts and historical test XML; the GitHub reconstruction workflow creates this directory with `r56-build/organize-source.sh`. Retained for audit and excluded from clean upload packages.
- `dist/`, `build/`, `.gradle/`, local SDK files, logs, APKs and signing material are generated/private and must not be committed.

## Rebuild

Requirements: JDK 21, Android SDK Platform 35, Build Tools 35.0.0.

```bash
./gradlew --no-daemon --console=plain spotlessCheck \
  :app:testStandardDebugUnitTest :app:lintStandardDebug :app:assembleStandardDebug \
  :app:testRemoteDebugUnitTest --tests 'com.mcarplay.app.bridge.*'
```

To prepare a clean source-only upload package:

```bash
python3 tools/prepare_upload.py
```

The script uses an explicit allowlist, excludes `archive/`, fingerprints, test evidence, caches, APKs, logs, local SDK settings and signing material, and checks selected files for PEM private-key markers.

## Security and release rules

- Never commit `keystore.properties`, `.jks`, `.p12`, passwords, `.env`, `local.properties`, or APKs.
- Put release signing material only in GitHub Actions Secrets after verifying the signing key and keeping a separate offline backup.
- Do not push a release tag until the full CI and device acceptance gates pass. R58 currently remains a candidate; MFi and real-vehicle protocol acceptance are still open.
