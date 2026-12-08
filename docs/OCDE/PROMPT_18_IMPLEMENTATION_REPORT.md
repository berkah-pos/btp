# Prompt 18 implementation report — Authority Sequence and Idempotency

**Repository:** `berkah-pos/btp` (Android only)  
**Branch:** `feat/ocde-prompt-18-authority-sequence-idempotency`  
**Base:** Prompt 17 branch `feat/ocde-prompt-17-transactional-outbox`  
**Scope:** Prompt 18 / 35

## Implemented

- Added one Room v10 authority sequence checkpoint per merchant/store/authority epoch, with the designated authority device pinned to the row. A second device cannot create a parallel sequence stream in the same epoch.
- The authority sequence increments atomically through a SQL update inside the caller's stock Room transaction. A new unique ledger index enforces `(merchantId, storeId, authorityEpoch, authoritySequence)`. The immutable ledger append, request hash and stored result are part of that same transaction. A failed stock transaction therefore rolls back the checkpoint and event together.
- Added a stable SHA-256 fingerprint over immutable request fields. Sequence, resulting stock and local record time are outcomes, not request identity.
- Added durable idempotency behavior: a repeated key with the same fingerprint returns the original ledger event/outcome; a repeated key with a different fingerprint returns an explicit conflict and does not consume a sequence.
- Preserved existing ledger immutability. Room v9→v10 adds nullable-by-migration metadata using safe defaults and seeds sequence checkpoints from committed authority sequences. It does not UPDATE historical ledger rows; a legacy row's request fingerprint is derived in memory when queried or exported.
- Added replica-side canonical event storage and an authority-epoch-scoped cursor. Signed bounded pages contain the authority epoch, cursor, high-water sequence, immutable events and a SHA-256 checksum.
- Added replica-initiated catch-up over the existing foreground same-Wi-Fi mutual-TLS connection. The authority signs the canonical page bytes with its enrolled Android Keystore key; the replica verifies the signature and checksum, preflights the full page, and persists event rows plus cursor atomically.
- Bounded catch-up is limited to 50 events per page and five pages per foreground session. Gaps, cursor mismatch, epoch mismatch, conflicting duplicate events, invalid checksum or invalid signature fail closed and do not advance the cursor.
- Added pure sequence policy tests and API 36 emulator tests for concurrent sequence writers, same-key replay, changed-payload conflict, transaction rollback, and multi-page catch-up. Added migration coverage for v9→v10 checkpoint backfill while the immutable ledger trigger remains active.

## Deliberate stage boundaries

- No replica product-stock projection is applied; Prompt 20 owns that behavior.
- No reservation, checkout prepare/commit or sale saga was introduced; Prompt 19 owns that behavior.
- No website source, D1 schema/API, Cloudflare configuration, cloud relay, new Internet permission, WorkManager or background LAN service was added.
- Operational inventory data remains local to Android installations and is exchanged only over the store LAN.
- The version 10 Room schema JSON must be committed only from an authentic KSP CI artifact. It is not hand-authored; the schema export/commit remains pending CI verification.

## Changed paths

- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/BerkahPosDatabase.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/dao/InventoryAuthoritySyncDao.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/dao/InventoryLedgerDao.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/entity/InventoryAuthorityEntities.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/entity/InventoryLedgerEventEntity.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/multiterminal/InventoryAuthoritySequencePolicy.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/multiterminal/InventoryAuthoritySyncRepository.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/multiterminal/InventoryLedgerFingerprint.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/multiterminal/LocalRevocationLanCoordinator.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/multiterminal/DeviceEnrollmentManager.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/repository/PosRepositoryImpl.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/BerkahPosApplication.kt`
- `app/src/test/java/id/berkahtigaputeri/basicpos/data/multiterminal/InventoryAuthoritySequencePolicyTest.kt`
- `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/local/InventoryAuthoritySyncRepositoryTest.kt`
- `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/local/BerkahPosDatabaseMigrationTest.kt`
- Existing Room instrumentation builders now include `MIGRATION_9_10`.
- `.github/workflows/android-ci.yml`, `.github/workflows/room-migration-tests.yml`, and `.github/workflows/ci-admission-check.yml` allow the Prompt 17 branch as a stacked PR base so the existing quality gates run unchanged.
- `app/schemas/README.md` records Room v10 schema export as pending authentic KSP CI output.

## Verification status

- Source/patch review completed through GitHub API.
- JVM, Android emulator, Room KSP, lint, debug/release build, dependency verification and 16 KiB checks have **not yet been run on this Prompt 18 head**. The stacked Draft PR is the execution gate.
- Prompt 17 PR #72 remains Draft and has not been merged. Its Android CI and Room instrumentation status must be checked independently; Prompt 18 must not be merged ahead of Prompt 17.
- Physical multi-device Wi-Fi interoperability, process-kill recovery on physical hardware, and actual owner-device authority handover were not tested.
- No production deployment or website change was made.

## Next safe stage

Complete Prompt 18 CI, review the authentic Room v10 KSP schema artifact and commit it with artifact provenance verification, then obtain review approval. Prompt 19 may begin only after Prompt 17 and Prompt 18 gates pass in sequence.
