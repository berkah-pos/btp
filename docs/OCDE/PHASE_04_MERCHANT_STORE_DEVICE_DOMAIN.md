# Phase 04 — Merchant, Store and Device Domain

**Scope:** Android domain model, lifecycle transition policy, capability policy, local serialization, validation tests, Room schema proposal and data dictionary.

## 1. Boundary preserved

- One common APK remains suitable for Inventory Authority and replica terminals.
- Each installation keeps an independent Room database and its own Android Keystore identity.
- Merchant/store/device IDs are opaque identifiers. They are not derived from IMEI, Android serial, Wi-Fi MAC/IP/SSID, advertising ID, phone number or device name.
- The website remains the owner/admin control plane for enrollment and trust metadata only. Operational inventory and transaction data remain on devices.
- Replicas may read catalog and stock projections and submit typed stock commands. They cannot hold canonical stock-write or command-acceptance capabilities.
- No Internet/local-network permission, socket, TLS/mTLS client, remote API, backend, analytics, telemetry, new dependency, Room entity, Room migration or database version change is introduced.
- Existing POS, QRIS, costing, Profit Intelligence, backup/restore and schema-v6 behavior is outside this phase and unchanged.

Phase 03 still records unresolved HTTPS enrollment, mTLS certificate issuance/verification, local-network permission and transport/handover blockers. Phase 04 does not claim to resolve those blockers and does not enable production multi-terminal operation.

## 2. Typed identity values

| Type | Representation | Validation and meaning |
|---|---|---|
| MerchantId | opaque string | 8–128 URL-safe characters; trust-group scope |
| StoreId | opaque string | 8–128 URL-safe characters; one store under a merchant |
| DeviceId | opaque string | 8–128 URL-safe characters; enrolled terminal identity |
| InstallationId | opaque string | 8–128 URL-safe characters; one APK installation |
| CertificateId | opaque string | 8–128 URL-safe characters; reference to credential/certificate metadata, never key material |
| EventId | opaque string | 8–128 URL-safe characters; immutable event/audit identity |
| RequestId | opaque string | 8–128 URL-safe characters; request/idempotency identity |
| AuthorityEpoch | positive Long | ordered generation starting at 1; checked increment rejects overflow |

Opaque IDs use UUIDv4 from java.util.UUID.randomUUID(), backed by the platform secure random source. IDs are references and do not authenticate peers. Device authentication still requires the non-exportable Android Keystore private key and an owner-issued credential.

The existing AndroidKeystoreDeviceKeyStore remains the owner of private-key generation/signing. The domain layer has no dependency on Android Keystore, UI or network APIs.

## 3. Enrollment lifecycle and immutable audit history

The lifecycle aggregate accepts only these transitions:

| From | To | Required actor and audit reason |
|---|---|---|
| initial | UNENROLLED | SYSTEM / INITIALIZED |
| UNENROLLED | PENDING_APPROVAL | DEVICE / ENROLLMENT_REQUESTED |
| UNENROLLED | RETIRED | OWNER / OWNER_RETIRED |
| PENDING_APPROVAL | APPROVED | OWNER / OWNER_APPROVED |
| PENDING_APPROVAL | UNENROLLED | DEVICE or OWNER / REQUEST_CANCELLED |
| PENDING_APPROVAL | REVOKED | OWNER / OWNER_REVOKED |
| PENDING_APPROVAL | RETIRED | OWNER / OWNER_RETIRED |
| APPROVED | SUSPENDED | OWNER / OWNER_SUSPENDED |
| APPROVED | REVOKED | OWNER / OWNER_REVOKED |
| APPROVED | RETIRED | OWNER / OWNER_RETIRED |
| SUSPENDED | APPROVED | OWNER / OWNER_REACTIVATED |
| SUSPENDED | REVOKED | OWNER / OWNER_REVOKED |
| SUSPENDED | RETIRED | OWNER / OWNER_RETIRED |
| REVOKED | RETIRED | OWNER / OWNER_RETIRED |
| RETIRED | — | terminal state |

The aggregate appends immutable audit records, rejects duplicate event IDs and regressing timestamps, and validates the entire chain when persisted state is rehydrated. REVOKED cannot return to APPROVED; replacement requires a fresh installation/device identity and owner-controlled enrollment. The current status is not accepted independently from the final event.

## 4. Roles and capability grants

| Capability | Inventory Authority | POS Replica |
|---|---:|---:|
| READ_CATALOG | yes | yes |
| READ_STOCK_PROJECTION | yes | yes |
| SUBMIT_STOCK_COMMAND | no | yes |
| WRITE_CANONICAL_STOCK | yes | no |
| ACCEPT_STOCK_COMMANDS | yes | no |

Every approved role needs its complete minimum grant set. A grant is scoped to merchant, store, device and capability. Revocation retains the original grant identity, a revocation event ID and a timestamp. Non-approved devices cannot have active grants.

StoreDeviceRoster represents one active store snapshot and rejects zero or multiple approved Inventory Authorities, assignment scope/authority mismatch, devices from another merchant/store, duplicate device/installation/credential references, missing or mismatched lifecycle aggregates, cross-scope/duplicate/disallowed grants, active grants for non-approved devices and role-escalating capabilities.

This aggregate enforces domain invariants for validation and testing. A later persistence phase must repeat critical checks inside a single database transaction and bind stock commands to authenticated keys, credential claims and the current authority epoch. A domain object alone is not a network security boundary.

## 5. Serialization contract

DeviceDomainCodec maps domain objects to versioned primitive-only records and validates them during rehydration. DeviceDomainBinaryCodec provides actual bounded local encode/decode for a StoreDeviceRoster using Java standard-library data streams. The binary record has a BTPD magic header, explicit version, deterministic field order, collection bounds and a 4 MiB encoded-size limit. Decode rejects truncated input, unknown format versions, trailing bytes, unsupported enum/schema values and invalid lifecycle/roster state.

This binary representation is for local persistence only. It is not a LAN wire protocol and must not be used as a cryptographic canonicalization format. Protocol framing, canonical wire bytes, signatures, credential binding, replay controls and cross-language vectors remain separate work. No JSON/serialization runtime dependency is added.

## 6. Proposed Room schema — not applied

The production Room database remains at **version 6**. No migration, entity, schema JSON or fallback behavior is changed in this phase. A future separately reviewed additive migration may use:

### local_device_identity

| Column | SQLite type | Constraint |
|---|---|---|
| deviceId | TEXT | PRIMARY KEY; opaque DeviceId |
| merchantId | TEXT | NOT NULL; MerchantId |
| storeId | TEXT | NOT NULL; StoreId |
| installationId | TEXT | NOT NULL UNIQUE |
| certificateId | TEXT | NULL before credential issuance; UNIQUE when present |
| displayLabel | TEXT | NOT NULL; presentation-only, max 64 |
| role | TEXT | NOT NULL; closed TerminalRole enum |
| enrollmentStatus | TEXT | NOT NULL; closed lifecycle enum |
| updatedAtEpochMillis | INTEGER | NOT NULL |

### store_authority_assignment

| Column | SQLite type | Constraint |
|---|---|---|
| storeId | TEXT | PRIMARY KEY; one current assignment row per store |
| merchantId | TEXT | NOT NULL |
| authorityDeviceId | TEXT | NOT NULL; FK to local_device_identity.deviceId |
| authorityEpoch | INTEGER | NOT NULL; CHECK authorityEpoch >= 1 |
| assignedAtEpochMillis | INTEGER | NOT NULL |

The storeId primary key limits the table to one current assignment row. A transaction must additionally confirm that the selected device is approved, its role is INVENTORY_AUTHORITY, its merchant/store scope matches, and there is exactly one approved authority. Historical handovers belong in an append-only authority-assignment audit table if the later persistence design requires them.

### device_capability_grants

| Column | SQLite type | Constraint |
|---|---|---|
| grantEventId | TEXT | PRIMARY KEY; immutable grant event |
| merchantId | TEXT | NOT NULL |
| storeId | TEXT | NOT NULL |
| deviceId | TEXT | NOT NULL; FK to local_device_identity |
| capability | TEXT | NOT NULL; closed DeviceCapability enum |
| grantedAtEpochMillis | INTEGER | NOT NULL |
| revokedAtEpochMillis | INTEGER | NULL until revoked |
| revocationEventId | TEXT | NULL until revoked |

### device_lifecycle_audit

| Column | SQLite type | Constraint |
|---|---|---|
| eventId | TEXT | PRIMARY KEY; immutable event identity |
| deviceId | TEXT | NOT NULL; FK to local_device_identity |
| fromStatus | TEXT | NULL only for initial event |
| toStatus | TEXT | NOT NULL |
| actor | TEXT | NOT NULL; DEVICE/OWNER/SYSTEM |
| reason | TEXT | NOT NULL; closed audit reason enum |
| occurredAtEpochMillis | INTEGER | NOT NULL; non-decreasing per device |

Do not put stock quantities, product/catalog content, sales transactions, checkout payloads, customer details, purchase lines, HPP or financial reports in these metadata tables. The stock ledger, reservation, outbox/inbox and replica projection have separate later-phase schema decisions.

## 7. Data dictionary and ownership

| Data | Authority/source | Device-side location | Backup and replacement rule |
|---|---|---|---|
| MerchantId / StoreId | owner control plane | local enrollment metadata | re-fetch/revalidate; a local copy is not proof of approval |
| DeviceId / InstallationId | app-generated CSPRNG | per-installation metadata | replacement gets fresh IDs |
| CertificateId / public-key fingerprint | credential issuer / Keystore public key | credential metadata only | never include private key in backup; re-enroll replacement |
| AuthorityEpoch / assignment | explicit Owner approval | local current assignment metadata | monotonic; reject stale epochs and revalidate restored metadata |
| Enrollment status / audit history | owner actions and device enrollment request | lifecycle aggregate/audit projection | append-only; revalidate with current trust metadata |
| Capability grants | owner-approved role policy | scoped local grant projection | retain revocation history; do not restore revoked privilege from stale backup |
| Display label | merchant/operator | presentation metadata | non-secret and never used as identity |

## 8. Test and execution evidence

Unit tests cover typed IDs and epoch overflow, legal/illegal lifecycle transitions, immutable audit history and corrupt-chain rejection, authority uniqueness, multiple replicas, merchant/store isolation, duplicate identities, role capability enforcement, grant revocation, record round trips, binary serialization round trips and corrupt-input rejection.

The test source is included in this Phase 04 pull request. The Android CI result for the final PR head is the authoritative build/test evidence. Local Gradle execution was unavailable in this environment and is not claimed.

## 9. Phase boundary

Phase 04 includes domain code, deterministic validation, local serialization, tests and a schema/data-dictionary proposal only. No Room migration or runtime enrollment/transport feature is activated. Phase 05 is not started by this phase.
