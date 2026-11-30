# R52 — bounded receiver-store readiness

## Finding

R51 intentionally disables persisted E2LB fallback when `receiverBinding` is missing. That isolation rule is correct. However, the private receiver store was initialized asynchronously from `SessionController.ensure()`. The inbound server path can create a `ReceiverObservation` immediately after `accept()`, and the outbound client path evaluates the default observation before entering the sender session. If either arrives before the asynchronous store load completes, the observation is null for that entire attempt and R51 cannot persist the per-receiver A/B result even if the store becomes ready moments later.

## Change

- Initialize `ReceiverDetectionRuntime` from `SenderApp.onCreate()` immediately after diagnostics initialization. The existing `SessionController.ensure()` call remains idempotent.
- Add a one-shot `ReceiverStoreReadiness` gate. It publishes success only after both the HMAC-backed store and environment fingerprint are available; initialization failure also releases waiters as not-ready.
- In the shared `runSenderSession` path, if the early observation is null, retry observation creation after a maximum 1.5-second wait on the Bluetooth session worker.
- On timeout, failed initialization, or unavailable peer address, continue the Bluetooth session without a persistent receiver binding and log that per-receiver experiment memory is disabled. No unbounded wait, raw MAC key, or empty-binding fingerprint is introduced.

## Regression coverage

- already-ready fast path;
- wait succeeds when initialization completes;
- initialization failure releases waiters as not-ready;
- timeout returns without indefinite blocking and later completion remains observable;
- completion is one-shot;
- interrupted waiters return not-ready and preserve the interrupt flag;
- multiple concurrent waiters are released by a single completion.

## Non-claims

This fixes a cold-start availability race for R51's receiver-scoped experiment memory only. It does not prove DUAL_GROUP caused the peer SYN restart, does not change iAP2 wire format, and does not implement MFi authentication. Full Android Gradle build, APK signing/installability, and E2LB vehicle validation remain required.
