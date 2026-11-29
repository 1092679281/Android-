# R58.5.12 — iOS-inspired glass UI and settings integration

Baseline: the verified R58.5.11 reconstructed Android source produced by `verify-r56-source.yml`.

## Scope

- Reorganizes the main app into the three screenshot-led tabs: Vehicle, Display, and Settings.
- Adds vehicle overview shortcuts and dedicated Sound & Music, Navigation & Location, and Connection & Bluetooth pages.
- Adds a searchable settings shortcut list; searching filters the shortcuts and temporarily collapses long advanced/diagnostic sections.
- Adds three built-in projection wallpaper styles (Starry Blue, Dusk Lake, Deep Sea), live renderer switching, wallpaper visibility, and phone-system day/night following.
- Connects album-art visibility to the projected music renderer.
- Reuses existing ACL auto-connect and navigation-notification preferences.
- Reads the MIUI background-start permission state when available, links to system permission settings, and provides a CarWith entry action.
- Keeps unsupported HUD/navigation injection, phone-location injection, CarLife-ready auto-connect, and call-audio routing explicitly unavailable.

No iAP2, MFi, AirPlay transport, pairing identity, package ID, or signing changes are intended.

## Integrity

- Uncompressed patch SHA-256: `2980b554588d426652089afcd85895da813691a7be3f90acc8a249e41ae2f448`
- BZip2 patch SHA-256: `6a564af5c321e0ce99d36bb5d4593bdc49ab0a3620ba72962b2aadb7dbb2dbf9`
- Base64 transport SHA-256: `866107dce844d8860ae2ca64d663b3bab78b379d43459df47884eeead714d3c0`
- Transport is split into four text parts and concatenated before decoding.

The verification workflow applies the patch only after R58.5.11 succeeds, runs Spotless, verifies source/archive equality, then runs unit tests, lint, both debug APK builds, release/R8 checks, and Android 17 emulator smoke tests. Physical head-unit and vehicle validation remain separate from CI.
