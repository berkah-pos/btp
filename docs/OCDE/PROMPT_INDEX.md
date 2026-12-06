# OCDE Prompt Suite

**36 separate prompts**, executed sequentially. The suite is the implementation contract for Android and website changes.

## Prompt files
- [00_MASTER_EXECUTION_CONTRACT.md](prompts/00_MASTER_EXECUTION_CONTRACT.md) — Master Execution Contract
- [01_BASELINE_FORENSIC_DISCOVERY.md](prompts/01_BASELINE_FORENSIC_DISCOVERY.md) — Baseline Forensic Discovery
- [02_ARCHITECTURE_DECISION_RECORD.md](prompts/02_ARCHITECTURE_DECISION_RECORD.md) — Architecture Decision Record
- [03_DOMAIN_IDENTITY_AND_TENANCY.md](prompts/03_DOMAIN_IDENTITY_AND_TENANCY.md) — Domain Identity and Merchant Isolation
- [04_THREAT_MODEL_AND_TRUST_BOUNDARIES.md](prompts/04_THREAT_MODEL_AND_TRUST_BOUNDARIES.md) — Threat Model and Trust Boundaries
- [05_ANDROID_KEYSTORE_DEVICE_KEYS.md](prompts/05_ANDROID_KEYSTORE_DEVICE_KEYS.md) — Android Keystore Device Keys
- [06_OWNER_WEB_AUTHENTICATION.md](prompts/06_OWNER_WEB_AUTHENTICATION.md) — Owner Web Authentication
- [07_CENTRAL_MERCHANT_STORE_REGISTRY.md](prompts/07_CENTRAL_MERCHANT_STORE_REGISTRY.md) — Central Merchant and Store Registry
- [08_OWNER_CONTROLLED_ENROLLMENT_FLOW.md](prompts/08_OWNER_CONTROLLED_ENROLLMENT_FLOW.md) — Owner-Controlled Enrollment Flow
- [09_DEVICE_CERTIFICATE_AND_TRUST_BUNDLE.md](prompts/09_DEVICE_CERTIFICATE_AND_TRUST_BUNDLE.md) — Device Certificates and Trust Bundle
- [10_DEVICE_REVOCATION_AND_AUTHORITY_HANDOVER.md](prompts/10_DEVICE_REVOCATION_AND_AUTHORITY_HANDOVER.md) — Device Revocation and Authority Handover
- [11_LOCAL_NETWORK_DISCOVERY_NSD.md](prompts/11_LOCAL_NETWORK_DISCOVERY_NSD.md) — Local Network Discovery with NSD
- [12_LOCAL_TLS_TRANSPORT.md](prompts/12_LOCAL_TLS_TRANSPORT.md) — Local TLS Transport and Socket Lifecycle
- [13_PROTOCOL_ENVELOPE_AND_COMPATIBILITY.md](prompts/13_PROTOCOL_ENVELOPE_AND_COMPATIBILITY.md) — Versioned Protocol Envelope
- [14_INVENTORY_AUTHORITY_ROLE_AND_EPOCH.md](prompts/14_INVENTORY_AUTHORITY_ROLE_AND_EPOCH.md) — Inventory Authority Role and Epoch
- [15_ROOM_SCHEMA_AND_MIGRATION_STRATEGY.md](prompts/15_ROOM_SCHEMA_AND_MIGRATION_STRATEGY.md) — Room Schema and Migration
- [16_IMMUTABLE_INVENTORY_LEDGER.md](prompts/16_IMMUTABLE_INVENTORY_LEDGER.md) — Immutable Inventory Ledger
- [17_TRANSACTIONAL_OUTBOX_AND_INBOX.md](prompts/17_TRANSACTIONAL_OUTBOX_AND_INBOX.md) — Transactional Outbox and Inbox
- [18_AUTHORITY_SEQUENCE_AND_IDEMPOTENCY.md](prompts/18_AUTHORITY_SEQUENCE_AND_IDEMPOTENCY.md) — Authority Sequence and Idempotency
- [19_STOCK_RESERVATION_PREPARE_COMMIT_SAGA.md](prompts/19_STOCK_RESERVATION_PREPARE_COMMIT_SAGA.md) — Stock Reservation Prepare/Commit Saga
- [20_REPLICA_PROJECTION_AND_CATALOG_SYNC.md](prompts/20_REPLICA_PROJECTION_AND_CATALOG_SYNC.md) — Replica Stock Projection and Catalog Sync
- [21_CHECKOUT_AND_QRIS_INTEGRATION.md](prompts/21_CHECKOUT_AND_QRIS_INTEGRATION.md) — Checkout and QRIS Integration
- [22_PURCHASE_ADJUSTMENTS_RETURNS_COSTING.md](prompts/22_PURCHASE_ADJUSTMENTS_RETURNS_COSTING.md) — Purchases, Adjustments, Returns and Costing
- [23_OFFLINE_DEGRADED_MODE_AND_RECONCILIATION.md](prompts/23_OFFLINE_DEGRADED_MODE_AND_RECONCILIATION.md) — Offline-Degraded Mode and Reconciliation
- [24_BACKUP_RESTORE_AND_DEVICE_REPLACEMENT.md](prompts/24_BACKUP_RESTORE_AND_DEVICE_REPLACEMENT.md) — Backup, Restore and Device Replacement
- [25_ANDROID_ENROLLMENT_AND_TERMINAL_UI.md](prompts/25_ANDROID_ENROLLMENT_AND_TERMINAL_UI.md) — Android Enrollment and Terminal UI
- [26_OWNER_DEVICE_MANAGEMENT_WEB_UI.md](prompts/26_OWNER_DEVICE_MANAGEMENT_WEB_UI.md) — Owner Device Management Web UI
- [27_CLOUDFLARE_PAGES_FUNCTIONS_D1.md](prompts/27_CLOUDFLARE_PAGES_FUNCTIONS_D1.md) — Cloudflare Pages Functions and D1
- [28_ADMIN_API_AUTH_SESSION_CSRF.md](prompts/28_ADMIN_API_AUTH_SESSION_CSRF.md) — Admin API Auth, Session and CSRF
- [29_ENROLLMENT_APPROVAL_CREDENTIAL_API.md](prompts/29_ENROLLMENT_APPROVAL_CREDENTIAL_API.md) — Enrollment, Approval and Credential API
- [30_ADMIN_AUDIT_AND_API_HARDENING.md](prompts/30_ADMIN_AUDIT_AND_API_HARDENING.md) — Admin Audit and API Hardening
- [31_PROTOCOL_UPGRADE_ROLLBACK.md](prompts/31_PROTOCOL_UPGRADE_ROLLBACK.md) — Protocol Upgrade and Rollback Compatibility
- [32_DOMAIN_UNIT_PROPERTY_TESTS.md](prompts/32_DOMAIN_UNIT_PROPERTY_TESTS.md) — Domain Unit and Property Tests
- [33_LOCAL_NETWORK_INTEGRATION_TESTS.md](prompts/33_LOCAL_NETWORK_INTEGRATION_TESTS.md) — Local Network Integration Tests
- [34_SECURITY_PRIVACY_PENETRATION_TESTS.md](prompts/34_SECURITY_PRIVACY_PENETRATION_TESTS.md) — Security and Privacy Verification
- [35_FINAL_QA_RELEASE_ROLLOUT.md](prompts/35_FINAL_QA_RELEASE_ROLLOUT.md) — Final QA, Release and Rollout

## Execution rules
1. Read both repositories' AGENTS.md and README before edits.
2. Use dedicated feature branches and pull requests; never commit to main.
3. No browser automation. Use GitHub APIs, CLI, builds, tests and API-level checks.
4. Run stages in order; stop at failed gates.
5. D1 stores enrollment/admin metadata only, never operational merchant data.
6. Every terminal owns its own Room DB. Local Wi-Fi is the operational replication path.
7. Owner chooses the single Inventory Authority; no automatic election.
8. Offline checkout stays local and any pending or conflicting stock movement is visible.
9. Never claim test, Cloudflare provisioning, deployment or physical-device validation without evidence.
10. No merge or production deployment until applicable CI gates pass and owner authorization is available.

See [Architecture Decision](ARCHITECTURE_DECISION.md).
