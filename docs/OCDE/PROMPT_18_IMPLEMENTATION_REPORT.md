# Prompt 18 implementation report — Authority Sequence and Idempotency

**Repository:** `berkah-pos/btp` (Android only)  
**Branch:** `feat/ocde-prompt-18-authority-sequence-idempotency`  
**Base:** Prompt 17 branch `feat/ocde-prompt-17-transactional-outbox`  
**Scope:** Prompt 18 / 35  
**Status:** Draft implementation; CI acceptance pending.

## Implemented

- Added Room v10 authority sequence state keyed by merchant, store and authority epoch. The sequence checkpoint pins one authority device for that epoch; a competing authority cannot create a second sequence stream.
- Authority-side sequence allocation is a conditional SQL increment in the caller's existing stock Room transaction. The event append, request SHA-256, stored result and sequence checkpoint commit or roll back together.
- Added a unique per-store/per-epoch ledger sequence index and retained the previous authority-scoped index. Sequence order is numeric and monotonic; timestamps are not used to determine order.
- Added a deterministic SHA-256 fingerprint over immutable request fields. A repeated idempotency key with the same fingerprint returns the original event/outcome; a different fingerprint is an explicit conflict and consumes no sequence.
- Reused message-ID, sequence and nonce fields are checked as part of inbox idempotency. Rebinding an idempotency key to a different envelope is rejected even if its payload hash is unchanged.
- Preserved ledger immutability. Migration 9→10 adds metadata with safe defaults and seeds sequence checkpoints from existing committed sequence high-water marks. It does not UPDATE old ledger rows; legacy hashes are derived in memory when needed.
- Added replica-side authority-event storage and an authority-epoch-scoped sequence cursor. Catch-up pages include store/authority scope, epoch, after-sequence, high-water sequence, immutable event fields, SHA-256 and the authority's Android-Keystore signature.
- Added bounded same-Wi-Fi catch-up over the existing foreground mutually authenticated TLS transport. Pages are limited to 50 events and five pages per foreground session. Each page uses a fresh TLS connection to match the existing one-request-per-connection server lifecycle.
- Added signed stock-only snapshot cutover. The payload contains stable product sync IDs, names/SKU snapshots and stock quantities only. It is bounded to 500 products and 48 KiB, signed by the enrolled authority key, verified by the replica, and stored as an epoch/high-water staging anchor. It deliberately does not mutate the replica product table; Prompt 20 owns applying the read-only stock projection.
- A sequence gap, checkpoint drift, cursor mismatch, epoch mismatch, conflicting duplicate, invalid checksum, invalid signature or oversized/unavailable snapshot fails closed. Where the authority reports a ledger gap, the replica requests a signed snapshot and resumes bounded catch-up from its high-water mark. If the snapshot is too large, the replica falls back to bounded ledger catch-up from its existing cursor.
- Added JVM policy tests for contiguous ordering, gaps, cursor mismatch, page bounds, high-water regression and epoch changes.
- Added API 36 instrumentation tests for concurrent writers, same-key replay, changed-payload conflict, competing authority rejection, transaction rollback without sequence consumption, multi-page catch-up and signed snapshot cutover.
- Added a Room v10 KSP artifact validation/commit job with artifact provenance, source-head, digest, schema entity/index contract checks and narrowly scoped write permissions. The security checker explicitly allowlists that single writer job.

## Deliberate stage boundaries

- No replica product-stock projection is applied; Prompt 20 owns consuming the staged snapshot/events.
- No reservation, checkout prepare/commit or sale saga was introduced; Prompt 19 owns that behavior.
- The authority still durably records P17 inbound inventory requests in its inbox; this stage does not turn a received replica request into a canonical stock mutation.
- No website source, D1 schema/API, Cloudflare configuration, cloud relay, new Internet permission, WorkManager or background LAN service was added.
- Operational inventory data remains local to Android installations and is exchanged only over the store LAN.

## Changed paths

- `.github/scripts/check-actions-security.py`
- `.github/workflows/android-ci.yml`
- `.github/workflows/ci-admission-check.yml`
- `.github/workflows/room-migration-tests.yml`
- `app/schemas/README.md`
- `app/src/main/java/id/berkahtigaputeri/basicpos/BerkahPosApplication.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/BerkahPosDatabase.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/dao/InventoryAuthoritySyncDao.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/dao/InventoryLedgerDao.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/entity/InventoryAuthorityEntities.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/local/entity/InventoryLedgerEventEntity.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/multiterminal/DeviceCommandReplayRepository.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/multiterminal/DeviceEnrollmentManager.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/multiterminal/InventoryAuthoritySequencePolicy.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/multiterminal/InventoryAuthoritySyncRepository.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/multiterminal/InventoryLedgerFingerprint.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/multiterminal/LocalRevocationLanCoordinator.kt`
- `app/src/main/java/id/berkahtigaputeri/basicpos/data/repository/PosRepositoryImpl.kt`
- `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/local/BerkahPosDatabaseMigrationTest.kt`
- `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/local/DeviceCommandReplayRepositoryTest.kt`
- `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/local/InventoryAuthoritySyncRepositoryTest.kt`
- `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/local/InventoryOutboxRepositoryTest.kt`
- `app/src/test/java/id/berkahtigaputeri/basicpos/data/multiterminal/InventoryAuthoritySequencePolicyTest.kt`

## Verification status

- Source and GitHub patch review completed through the GitHub API.
- No local Gradle/Android SDK execution was available in this repository API session.
- JVM tests, API 36 instrumentation, Room KSP, lint, debug/release build, strict dependency verification and 16 KiB checks have **not yet been run on this Prompt 18 head**. The Draft PR's CI is the acceptance gate.
- The authentic Room v10 schema JSON is intentionally not hand-authored. The new scoped schema job will extract and validate it from the exact current-run KSP artifact.
- Prompt 17 PR #72 remains Draft and unmerged. Its latest observed Android CI quality job passed, but the workflow failed in the inherited Room v9 schema commit stage; its Room instrumentation workflow also failed on legacy migration-fixture and replay-conflict tests. Prompt 18 includes fixes for the duplicate `syncId` migration and replay-envelope conflict, but Prompt 17 still needs its own green acceptance run before either stage can be merged.
- Physical multi-terminal Wi-Fi interoperability, power-loss/process-kill recovery on physical hardware and actual owner-controlled authority handover were not tested.
- No production deployment, website change or Cloudflare change was made.

## Next safe stage

Complete Prompt 17's prerequisite gates, then pass Prompt 18 Android CI, Room instrumentation, CI Admission and authentic Room v10 KSP schema validation. Review the resulting PR before merge. Prompt 19 may begin only after Prompt 17 and Prompt 18 gates pass in sequence.
