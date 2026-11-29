# R58.5.12 iOS glass UI refactor

This directory stores the compressed source patch payload applied by `.github/workflows/verify-r56-source.yml` after R58.5.11.

The payload is split into base64 text segments to keep each GitHub Contents API write small. The workflow concatenates the segments in order, verifies the compressed and decompressed SHA-256 digests, applies the patch with `git apply --check`, then runs Spotless before tests, lint, APK builds and source archive verification.

The patch keeps the existing application ID, package names, connection protocol paths and persisted preference keys. See `docs/UI-REDESIGN.md` in the reconstructed source for implemented features and explicit receiver-capability limitations.
