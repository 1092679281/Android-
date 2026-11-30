# R55 — Strict CSM TLV parsing for endpoint handoff

## Finding

The compatibility `Iap2Csm.parseParams()` parser stops at the first malformed parameter and returns the successfully parsed prefix. That behavior is retained for legacy paths, but R54 still used it for `0x4301` and `0x5703`. A valid prefix followed by a 1–3 byte fragment, an invalid length, or an overrun could therefore be treated as a complete endpoint/credential set. `associateBy` also hid duplicate critical IDs by selecting one value.

## Change

- Add `Iap2Csm.parseParamsStrict()`; it returns an error instead of a partial parameter list for malformed tails and invalid lengths.
- Optional `uniqueParameterIds` rejects duplicate IDs only for fields whose semantics are singular.
- Migrate `0x4301`, its nested wireless group, and `0x5703` to strict parsing.
- Reject duplicate top-level IDs 1–5 and duplicate wireless IDs 0, 1, 2, 4. Wireless ID 3 remains repeatable because existing fixtures encode multiple IP addresses under it.
- Reject empty `0x4301` parameter streams and explicitly empty nested wireless groups.
- Initial malformed `0x4301` aborts endpoint handoff. Malformed late `0x4301` is ignored and does not invoke `onEndpointUpdate`.

## Compatibility boundary

The original permissive `parseParams()` remains unchanged for other message paths. This is deliberate: this patch does not silently redefine all existing iAP2 message parsing.

## Verification limits

Focused JVM parser tests and deterministic malformed-input tests are run against the exact production parser source. The Android Gradle suite and `Iap2SenderSessionTest` integration cases require the project Gradle distribution and Android dependencies; they must be run by CI. No MFi cryptographic verification, E2LB root-cause fix, APK build, or real vehicle result is claimed.
