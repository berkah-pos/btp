# CHILD 02 — Android Activation / Licensing UI / Update Checker Test Report

Branch: `feature/child-02-activation-ui-update-p0`  
Base: `feature/child-01-licensing-engine-p0`  
Scope: Android only. No Worker, Cloudflare, Production key, or release configuration changes.

## Implemented Android coverage

| # | Child 02 scenario | Android implementation / test evidence | Status |
|---|---|---|---|
| 1 | Trial remains pending until email confirmation; expiry uses the config snapshot | Android trial request produces a pending-verification UI state. Android no longer exposes a code-verification call; confirmation is the website email-confirmation page. API-envelope parsing tests cover pending verification. Trial issuance / expiry snapshot requires the Worker contract and is not end-to-end verified. | PARTIAL — backend blocked |
| 2 | License status check does not create a trial | Android client uses JSON POST `/api/license/check`, with email and HWID in the body. Endpoint contract constants and response-envelope tests added. | ANDROID IMPLEMENTED — backend route mismatch |
| 3 | Active import accepted; invalid signature, key version, HWID, or format rejected | Existing Child 01 parser, Ed25519 verifier, and `LicenseManager` remain the validation authority. Existing parser/signature/HWID tests are retained; Child 02 import UI adds an explicit confirmation step. | IMPLEMENTED — existing unit coverage |
| 4 | Expired valid import is archived and never replaces an active license | Existing `LicenseManager.activate` archive/no-downgrade logic is retained; existing manager tests cover expired and shorter/equal-expiry imports. Import UI now requests confirmation before invoking it. | IMPLEMENTED — existing unit coverage |
| 5 | Purchase / renewal URL encodes email and HWID correctly | Existing `LicensePurchaseLinkBuilderTest` covers plus-tag email and HWID query encoding. | IMPLEMENTED — existing unit coverage |
| 6 | Update checker rejects bad SHA-256 and only accepts Production Signed APK | Existing updater retained: manifest validation, byte-identical `/version.json` and `/api/version`, bounded download, SHA-256, application ID, version, debuggable flag, and signing-certificate checks. Existing manifest/integrity tests cover checksum and QA/debug metadata rejection. Device installation remains a real-device check. | IMPLEMENTED — unit coverage; device test pending |
| 7 | Expired / grace / clock-tampered writes are locked; read-only records / backup remain accessible | Existing Child 01 default-deny repository / navigation gates retained. Licensing screen now displays locked state and read-only availability; backup action leads to Settings. Existing LicenseManager write-denial tests retained. | IMPLEMENTED — existing unit coverage |
| 8 | UI displays “Aktif sampai” as exp minus one UTC calendar day | Screen formats `LicenseEntitlement.activeUntilUtc` (already calculated as exp minus one day) using a UTC date-only Indonesian formatter. Added formatter regression assertion. | IMPLEMENTED — unit test added |
| 9 | Prices and trial duration follow GET /api/config; fallback is labelled as estimate | Added strict config-envelope parsing, separate public config cache, source state SERVER/CACHE/FALLBACK, and explicit fallback estimate labels. Added parsing, incomplete-config rejection, and fallback-value tests. | ANDROID IMPLEMENTED — Worker config route absent |
| 10 | CLOCK_TAMPERED recovers only after clock repair and successful online owner-token redemption; no local HWM reset | Existing Child 01 recovery ordering is retained: server redeem must succeed before local owner-recovery alignment. Child 02 adds token entry, Android Date & Time Settings shortcut, online check, and redeem UI; no local reset action exists. Existing clock-store tests retained. Offline redemption behavior still requires a real API integration test. | ANDROID IMPLEMENTED — backend route mismatch |

## Shared email normalization

Android now normalizes user-entered email input by removing only ASCII SPACE/TAB/CR/LF from the edges, applying Unicode NFC, lowercasing with `Locale.ROOT`, and preserving plus-addressing. Regression tests cover each rule, including preservation of non-ASCII edge whitespace (which input validation rejects). The normalizer is not applied to an already-received signed license payload.

## External integration blockers found on Worker main

Inspection of `berkah-pos/Berkahtigaputeri` `main` showed that the current Worker is not yet aligned with the Child 02 P0 contract:

- `GET /api/config` is not routed.
- `POST /api/license/check` is not routed; current `/api/license/check` is GET with query parameters.
- `POST /api/license/verification/resend` is not routed.
- The current website confirmation is `POST /api/license/verify`, not the Child 02 P0 `POST /api/license/verify/confirm` contract.
- Current Worker responses use legacy top-level `status` or `error` bodies rather than the Child 02 standard `ok/data` and `ok/error` envelope.
- Trial issuance currently uses the existing legacy license payload/plan and a fixed seven-day term; the Worker has not yet adopted the Child 01/02 config snapshot, plan, and payload contract.
- Current trial request reports email delivery as unavailable in its response path. End-to-end email confirmation delivery therefore cannot be demonstrated from this Android change.

These Worker gaps are recorded, not silently patched in Child 02. They require coordinated backend work under the applicable frozen Worker prompt. No Production key, Worker secret, D1 database, or live deployment has been changed.

## CI failure follow-up — Android JSON test runtime

The first Android CI attempt (`Android CI #1154`, head `836b925`) compiled application, unit-test, and Android-test Kotlin sources successfully, then failed 6 tests because `org.json.JSONObject` Android platform methods are stubs in the local JVM test runtime (`Method optBoolean/optJSONObject ... not mocked`). This was a test-source-set mismatch, not an application compile failure.

Corrective change:
- Moved `LicenseActivationApiEnvelopeTest` and `PublicLicenseConfigTest` from `app/src/test` to `app/src/androidTest`.
- Added `AndroidJUnit4` instrumentation runner annotations.
- Kept the same parsing, error-envelope, config validation, fallback, endpoint, and retry-after assertions.
- Added no library dependencies and changed no production parsing behavior.

The normal JVM unit suite no longer invokes Android's stub `org.json`; the moved tests are now executed on the API 36 emulator by `connectedDebugAndroidTest`. The follow-up Android CI and POS/Room instrumentation results must be checked on the new head SHA before marking the correction verified.

## Follow-up CI results — head `68a3b75`

- Android CI #1156: **PASSED**. Strict dependency verification and the Android quality job completed successfully, including the corrected JVM test suite.
- POS/Room instrumentation #908: **FAILED — 1 of 260 tests**. 259 tests passed. The single failure was `ProductsScreenHppTest.selectedProductEditDraftRestoresByIdWithoutSavingProductEntityInUiState` at the initial product-card lookup; it could not find `product.card.RESTORE-EDIT-001`.
- Root cause indicated by the test sequence: the test writes a Room entity, then waits only for Compose idleness before checking a node driven by an asynchronous Room Flow. Compose idleness does not guarantee the Flow emission and recomposition have completed.
- Verified that both `ProductsScreenHppTest.kt` and `ProductsScreen.kt` are unchanged from `main` (same Git blob SHA for each). The failure is outside Child 02's changed source files.
- Opened the separate test-only correction PR #155: `test/android-product-list-room-flow-sync`. It adds a bounded Compose `waitUntil` for the expected product-card test tag before interaction. This does not change POS production behavior or Child 02 files. Its Android CI and instrumentation reruns are pending.

The JSON parser test relocation is therefore verified by Android CI #1156. The full emulator suite is not green until PR #155's separate test synchronization correction is validated.

## Follow-up CI after product-test synchronization merge

The first combined stack validation after the Room-card synchronization change was `POS/Room instrumentation #910` on head `999c374`, with a merge checkout based on the pre-fix `main` baseline. It ran 260 tests and failed one existing test:
`ProductsScreenHppTest.blankNameValidationFocusesRequiredFieldAndDoesNotPersist`, assertion at line 123: `product.validation.message` was present in the semantics query but was not displayed after `performScrollTo()`.

The separate synchronization PR #155 was merged to `main` as `3c544d27a90d3f48959202112dfd212b85e1425c`. Its own POS/Room run #909 passed, including the Room-product tests that originally failed in #908.

The earlier #910 merge checkout did not include the #155 test fix because it was generated before the merge. To verify the actual Child 01 + Child 02 stack against the updated `main`, temporary validation PR #154 was closed and reopened. New runs are queued:
- Android CI #1160.
- POS/Room instrumentation #911.

The blank-name test has not been changed in Child 02. Treat the #910 failure as an outstanding, potentially timing-sensitive product-editor test until #911 confirms the result. No product-editor production UI change has been made.

## Verification status

This report records implementation and existing/new automated test coverage. It does **not** claim all ten scenarios passed end-to-end. Final CI and device verification are required before this Child 02 PR can be considered complete.
