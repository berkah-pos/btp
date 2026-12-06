# BERKAH POS OCDE — Phase 03: Architecture and Protocol Decisions

**Status:** Architecture contract drafted; **Phase gate: FAIL — owner decision and protocol prerequisites remain unresolved**  
**Date:** 6 December 2026  
**Scope:** Documentation only; no Android runtime, website API, Room schema, manifest, dependency, Cloudflare, or deployment changes in this phase.

## 1. Decision summary

This document freezes the intended component boundaries and stock protocol for Owner-Controlled Device Enrollment (OCDE). It does not claim multi-terminal operation is already available.

The controlling invariants are:

1. One common Android APK. Each installation has its own private Room database and a unique Keystore-backed device identity.
2. An Owner explicitly enrolls devices and designates exactly one Inventory Authority per store and authority epoch. There is no automatic election.
3. Android terminals communicate operational inventory data directly over the store's local Wi-Fi. There is no shared SQLite, cloud relay, dedicated merchant server, or remote operational database.
4. The website is a control plane for human authentication, merchant/store metadata, enrollment approval, trust metadata, authority handover, revocation, and administrative audit only.
5. Replica terminals hold a read-only projection of canonical stock. They submit typed commands; they do not mutate canonical stock.
6. Existing POS, QRIS, purchases, inventory costing, returns, Profit Intelligence, backup/restore, single-device behavior, and offline checkout remain intact.
7. Replication is deliberately narrow: product/catalog identifiers and stock snapshot/movement state only. Transaction, payment, receipt, customer, HPP, cost/profit, and employee-private data are excluded.
8. Discovery is not authentication. Every peer connection and every command must be cryptographically authenticated, scoped to one merchant/store, checked against the current authority epoch, bounded, replay-resistant, and idempotent.
9. No source code or schema migration is authorized by this phase. Implementation remains gated by the unresolved Android network-permission decision and transport/certificate prerequisites.

## 2. Baseline inspected

### 2.1 Repository snapshots

| Repository | Branch inspected | Exact main SHA | Relevant existing foundation |
|---|---|---|---|
| Android — berkah-pos/btp | main | 5c6135fa6bef403b70dd34624a3dd292711e1116 | Identity types, Keystore P-256 key manager, stock command policy and movement-intent model |
| Website — berkah-pos/Berkahtigaputeri | main | 6ff19fdf8e4e6cf4ea9a1f7f0f955a49d620f31a | Astro admin page, Pages Function API, D1 administrative migrations |

The earlier Phase 02 threat report cites a different Android main SHA. That reference is historical and must not be treated as the current Android baseline. The current snapshot above is the baseline for this Phase 03 contract.

### 2.2 Android evidence

Inspected source paths:

- app/src/main/AndroidManifest.xml
- app/build.gradle.kts
- app/src/main/java/id/berkahtigaputeri/basicpos/BerkahPosApplication.kt
- app/src/main/java/id/berkahtigaputeri/basicpos/data/multiterminal/AndroidKeystoreDeviceKeyStore.kt
- app/src/main/java/id/berkahtigaputeri/basicpos/data/multiterminal/OpaqueIdentityGenerator.kt
- app/src/main/java/id/berkahtigaputeri/basicpos/domain/multiterminal/TerminalIdentity.kt
- app/src/main/java/id/berkahtigaputeri/basicpos/domain/multiterminal/InventoryAuthorityPolicy.kt
- app/src/main/java/id/berkahtigaputeri/basicpos/domain/multiterminal/InventoryMovementIntent.kt
- app/src/main/java/id/berkahtigaputeri/basicpos/data/local/BerkahPosDatabase.kt
- app/src/main/java/id/berkahtigaputeri/basicpos/data/local/dao/PosDao.kt
- app/src/main/java/id/berkahtigaputeri/basicpos/data/local/entity/PosEntities.kt
- existing domain/multiterminal JVM tests

Verified facts:

- The Android manifest declares CAMERA only. It does not declare INTERNET, NEARBY_WIFI_DEVICES, or ACCESS_LOCAL_NETWORK.
- Current targetSdk is 36; minSdk is 24. The existing toolchain is JDK 17, AGP 9.3.1, Gradle 9.7.0, Kotlin 2.4.21 and Room 2.8.5.
- BerkahPosApplication wires production and demo Room runtimes through the manual AppContainer. No terminal network runtime, outbox/inbox, enrollment repository, or sync worker is wired there.
- The production Room database is version 6. Existing entities cover store profile, categories, products, sales transactions and transaction lines, purchases, operating expenses, stock adjustments, and sales returns. No OCDE ledger, reservation, replica projection, inbox, or outbox tables are present.
- AndroidKeystoreDeviceKeyStore creates a P-256 key pair in AndroidKeyStore and returns only public SPKI plus a SHA-256 fingerprint. Its private key is not exported by the API.
- OpaqueIdentityGenerator creates random opaque IDs. IDs scope data; they are not authentication.
- InventoryAuthorityPolicy checks approval, roles, merchant/store match, sender/target, authority epoch, message ID, nonce and time window. It explicitly requires transport authentication and message-signature verification before policy evaluation.
- InventoryMovementIntent is stock-only. It does not carry customer, receipt line, payment, HPP, or profit fields.
- Existing unit tests cover same-store acceptance and rejection cases for foreign merchant/store, revoked or non-replica sender, wrong authority, stale epoch, expired/future message, and malformed nonce. These are source-presence findings, not test executions performed in this phase.

### 2.3 Website evidence

Inspected source paths:

- docs/OCDE_CONTROL_PLANE_SPEC.md
- docs/OCDE_IMPLEMENTATION_STATUS.md
- docs/OCDE_CLOUDFLARE_PROVISIONING.md
- functions/api/ocde/[[path]].ts
- migrations/0001_ocde_control_plane.sql
- migrations/0002_ocde_enrollment_security.sql
- src/pages/admin/perangkat.astro

Verified facts:

- Website is Astro static output with Cloudflare Pages Functions and a proposed D1 administrative binding.
- D1 schema contains admin users/sessions, merchant/store metadata, owner memberships, device public keys and status, invitations, device challenges, login-attempt throttling, and administrative audit. It does not define tables for operational stock, products, sales, customers, purchases, payments, HPP, expenses, or profit.
- The Pages Function implements bootstrap, login/logout/session, merchant/store administration, invitation issue/claim, device challenge/proof and JWS credential issue, device approval/denial/revocation, authority handover, and audit retrieval.
- The current device credential is an ES256 JWS. It is not an X.509 certificate and cannot itself be installed as a standard mTLS client certificate.
- The source status/runbook explicitly say D1 binding, issuer/session secrets, admin bootstrap, deployed runtime, API security integration tests, and Android interoperability are not yet proven.
- The website's current MANAGER membership is present in the schema but the current requireOwner authorization helper accepts OWNER (or PLATFORM_ADMIN) for owner actions. MANAGER is therefore not an active authority-bearing role today.

### 2.4 Repository policy applied

Both repositories' AGENTS.md and README were inspected, along with the relevant architecture, OCDE, workflow and build files. Applicable policy:

- Dedicated feature branch and pull request; do not write to main, force-push, merge or deploy from this phase.
- No browser automation.
- Preserve Android offline-first operation, existing database/data, CI, toolchain, and Cloudflare Pages Git deployment.
- Do not add Android INTERNET permission or a backend/network dependency without separate owner authorization.
- Do not make unverified claims about workflow, provisioning, test, or deployment results.

## 3. Architecture Decision Records

### ADR-03-01 — Control plane and data plane

**Decision**

Separate administrative control from operational stock processing.

**Control plane — website / Cloudflare**

Permitted responsibilities:

- Human admin authentication and session state.
- Merchant and store display metadata.
- Owner membership and scoped administrative permissions.
- One-time enrollment invitation hashes and expiry.
- Device ID, installation ID, public key, public-key fingerprint, device role, protocol version, approval/revocation state.
- Owner-authorized authority assignment and monotonically increasing epoch.
- Device credential and trust-bundle metadata.
- Administrative audit events.

The website MUST NOT receive, relay, query, or persist sales transactions, receipt contents, customer identities, payment/QRIS records, stock quantities, stock movements, purchases, supplier invoices, cost/HPP, expenses, profit reports, or predictive results.

**Data plane — Android local network**

- Every installation has an independent Room database.
- One explicitly designated authority is the canonical stock writer for one store/epoch.
- Approved replicas maintain local read-only stock/catalog projections.
- Inventory messages travel directly between approved terminals over the store's Wi-Fi LAN.
- No message is relayed through Pages Functions, D1, a SaaS service, or a dedicated shop server.

**Rejected alternatives**

- Shared SQLite or shared Room database: rejected because it destroys independent-device ownership and creates a shared mutable database boundary.
- Cloud operational database or cloud relay: rejected because operational data must remain on terminals and replication is LAN-only.
- Generic peer-to-peer database replication: rejected; protocol messages are typed inventory commands and projections only.
- Automatic authority election: rejected; authority designation and handover are Owner-controlled.

### ADR-03-02 — Human roles and device roles are separate namespaces

**Human/admin roles**

| Role | Scope | Contract |
|---|---|---|
| PLATFORM_ADMIN | Website platform operations | Bootstrap/support role; not automatically a merchant Owner and not a terminal role |
| OWNER | One or more merchant scopes through explicit membership | May create stores, issue invitations, approve/deny/revoke devices, designate first authority, hand over authority, and inspect administrative audit |
| MANAGER | Optional merchant-scoped human role | Least-privilege administrative role only. Default permissions: read device/administrative status and create non-privileged operational metadata only if explicitly granted. No approve, revoke, credential, or authority-handover permission by default |

A Manager permission must be expressed as an explicit server-side capability allowlist. UI hiding is not authorization. The existing schema contains MANAGER, but the current owner guard does not grant manager actions; no current Manager access is implied by this ADR.

**Device roles**

| Device role | Canonical stock write | Catalog/stock view | Command submission |
|---|---:|---:|---:|
| INVENTORY_AUTHORITY | Yes, for its assigned store and epoch only | Yes | Receives and validates typed commands |
| POS_REPLICA | No | Yes, local projection | Yes, subject to authority policy |

A device role is not a human role. A phone owned by the Owner is not automatically the Inventory Authority. Human authorization selects a device identity; the device identity authenticates the terminal.

**Invariant:** exactly one approved INVENTORY_AUTHORITY per store at a given epoch. Zero authority is an allowed degraded state during handover or revocation; two active authorities are not.

### ADR-03-03 — Identity and tenant isolation

Use these opaque identifiers:

- merchantId
- storeId
- deviceId
- installationId
- productSyncId
- categorySyncId
- messageId / eventId
- reservationId
- authorityDeviceId
- authorityEpoch

IDs are random, stable for their intended lifetime, and never treated as proof of identity. A local Room auto-increment product ID MUST NOT be used as a cross-device product identity.

Every terminal is bound to exactly one merchant and one store. A message is accepted only when its authenticated sender, credential, message envelope, current assignment, and local store scope agree.

Never use SSID, Wi-Fi password, IP, MAC, IMEI, device model, display label, QR possession alone, or proximity as a trust credential. Merchant X and Merchant Y remain isolated even on the same LAN.

### ADR-03-04 — Owner-controlled enrollment and revocation

**Intended lifecycle**

1. Owner authenticates to the website and selects a merchant/store.
2. Owner creates a short-lived one-time invitation bound to merchantId, storeId, intended device role, label, and expiry.
3. Server stores only a cryptographic hash of the invitation token.
4. The APK generates or loads the installation's Android Keystore P-256 signing key and sends the public SPKI, fingerprint, opaque deviceId and installationId as a claim.
5. The server atomically consumes the invitation and creates a PENDING_APPROVAL device.
6. Pending devices cannot participate in LAN discovery or operational commands.
7. Owner explicitly approves or denies the claim.
8. An approved device proves private-key possession using a short-lived server challenge.
9. The control plane issues scoped authorization material and a same-store trust bundle.
10. The Android app validates issuer, merchant/store scope, device identity, role, authority epoch, validity period, and key binding before persisting the enrollment state locally.

**Existing behavior:** current website invitation TTL is 10 minutes; claim creates pending device; challenge TTL is 2 minutes; P-256 proof is verified; Owner approval is required; credential JWS validity is 30 days in current code.

**Revocation:** revocation blocks new authorization and must be propagated to every online peer/trust bundle. A terminal that is offline cannot learn revocation immediately; peers MUST check the latest locally available trust state and fail closed when credential expiry or epoch policy requires it. Revocation MUST NOT delete local POS records, Room data, or backups.

**Open enrollment transport gate:** the current website claim/challenge/credential endpoints require HTTPS access from Android, but Android currently has no INTERNET permission. A manual QR handoff could avoid app-to-website HTTP during enrollment, but the current Android UI and website page do not implement that flow. This phase does not silently choose either path. Owner decision is required before implementation.

### ADR-03-05 — Device certificate and peer trust

**Decision target:** mutual TLS (mTLS) for LAN transport, with device authorization checked separately at the application layer.

The security layers have separate purposes:

1. X.509 peer certificate proves possession of a private key for a TLS connection.
2. Pinned issuer trust and a store-scoped trust bundle bind the peer certificate public key to an approved device identity.
3. A signed device authorization credential (currently JWS) carries merchant/store/device role, authority epoch and validity claims.
4. The message signature/idempotency/envelope and InventoryAuthorityPolicy authorize each business command.

The existing JWS is NOT an X.509 certificate. It MUST NOT be passed to a TLS certificate API or described as mTLS.

**Required certificate contract for a later implementation**

- X.509 leaf public key must exactly match the device's Android Keystore public SPKI.
- Certificate subject/SAN must unambiguously bind the opaque device identity. The peer must not trust CN or display label alone.
- Certificate chain must terminate at an issuer public key pinned in the APK/trust policy. Key ID and rotation overlap must be explicit.
- Certificate validity is short enough for the revocation/refresh model; expiry and issuer rotation must fail closed.
- For terminals that act as both TLS client and server, certificate EKU and key usage must permit the required client/server authentication operations.
- Application authorization MUST still compare merchantId, storeId, deviceId, role, authorityDeviceId and authorityEpoch. A valid TLS peer is not automatically authorized to move stock.

**Current implementation gap:** website currently signs JWS with an ES256 issuer JWK; no X.509 issuance, client certificate storage/rotation, or Android TLS key manager is implemented. A later stage must implement and interoperability-test this contract before mTLS can be claimed.

### ADR-03-06 — LAN discovery with Android NSD/mDNS

Use Android Network Service Discovery (NSD) to locate the current authority and approved peers on the same store Wi-Fi.

Proposed service type: _berkahpos-ocde._tcp

Discovery metadata is a hint only. It may expose a protocol major version and a dynamic service endpoint; it MUST NOT contain invitation tokens, private keys, credentials, stock quantity, merchant secrets, or transaction/customer data.

Discovery flow:

1. Start discovery only while the app is in an authorized multi-terminal LAN mode.
2. Resolve candidates using NSD.
3. Establish TLS to the resolved endpoint.
4. Validate certificate chain/pinning and signed device credential.
5. Confirm merchant/store scope, peer approval state, role and authority epoch.
6. Only then negotiate protocol features or send stock messages.

Do not accept a peer just because it advertises the service name, shares an SSID, or resolves to a private IP. Avoid cellular/WAN/VPN fallback for operational replication.

### ADR-03-07 — LAN transport and message framing

**Decision target:** mTLS over TCP, with TLS 1.3 preferred and TLS 1.2 as the minimum compatibility floor if a supported device requires it. Cleartext transport is prohibited. Port selection is dynamic and advertised through NSD; do not hard-code a public port or open an Internet listener.

Each frame has:

- A bounded length prefix.
- A protocol envelope with explicit message type and schema version.
- A bounded payload.
- A cryptographic message signature or authenticated TLS peer binding.
- A replay/idempotency identifier.

A receiver MUST reject oversized, truncated, malformed, expired, wrong-scope, wrong-epoch, unsupported-version, or unauthorized frames before mutation. A conservative initial frame limit is 64 KiB; larger catalog/stock snapshots are paginated. This is a protocol design limit and must be exercised in later tests.

### ADR-03-08 — One Inventory Authority and authority epoch

- Owner explicitly assigns the first authority to an approved device.
- The authority is an ordinary Android terminal running the same APK.
- The authority is the only canonical stock writer for that store/epoch.
- Authority epoch starts at 1 and increases monotonically on every successful Owner-approved handover.
- Every command, ledger event, receipt, reservation and projection cursor is associated with the authority epoch.
- A peer with an older epoch is fenced and cannot commit stock.
- No heartbeat timeout, app restart, network loss, device ranking, or discovery result may automatically elect a replacement.

**Handover contract**

1. Owner selects an already-approved POS_REPLICA in the same store.
2. The control plane validates expected current authority and expected epoch.
3. A single atomic operation fences the old authority, promotes the target, updates the store assignment, and advances the epoch.
4. New authority must obtain/verify the canonical stock ledger checkpoint before accepting commands.
5. Old authority becomes a replica and may not accept commands for the new epoch.
6. If the former authority cannot hand off its final checkpoint, Owner must explicitly select the recovery/reconciliation path; the new terminal must not invent a balance.

The current D1 handover handler uses a multi-statement batch followed by row-change checks. Zero-row compare-and-swap failures do not automatically roll back earlier successful statements. That implementation needs atomicity hardening before concurrent handover is safe; this ADR specifies the required invariant, not a claim that the current handler already satisfies it.

### ADR-03-09 — Canonical stock ledger

The authority maintains an append-only stock movement ledger in its own Room database.

Each canonical event includes at least:

- eventId
- merchantId and storeId
- productSyncId
- movementType
- quantityDelta
- occurredAtEpochMillis
- originatingDeviceId
- authorityDeviceId
- authorityEpoch
- authoritySequence
- idempotencyKey
- acceptedAtEpochMillis

The authority assigns a strictly increasing authoritySequence within the active epoch. Enforce uniqueness for eventId/idempotencyKey and (storeId, authorityEpoch, authoritySequence).

**Atomicity:** appending the ledger event, updating canonical product stock, updating the sequence/checkpoint, and recording the idempotency result MUST occur in one Room transaction.

Events are immutable. Corrections are compensating events, not edits or deletes. Never replay a financial transaction to recreate stock and never infer old stock history from current balance.

The authority ledger is not a general database change log. Only typed stock movements enter it.

### ADR-03-10 — Replica projection and synchronization

Each replica has its own Room tables and maintains a read-only canonical stock projection.

- Catalog/stock rows are keyed by productSyncId, not a local auto-increment ID.
- Replicas cannot directly write the canonical stock quantity through normal product CRUD paths.
- The projection records authorityDeviceId, authorityEpoch, lastAppliedAuthoritySequence and snapshot version.
- Apply deltas strictly in sequence. Duplicate event IDs/sequences are no-ops only when their immutable content matches.
- A sequence gap, unknown productSyncId, epoch mismatch, invalid negative resulting balance, or conflicting duplicate moves the replica to an explicit stale/conflict state.
- On gap or unknown checkpoint, request a paginated snapshot; never guess missing changes.
- Catalog metadata changes use versioned, typed catalog messages; they do not permit replica-side catalog authority.

**Catalog field boundary:** identifiers and presentation labels may be replicated: productSyncId, SKU/barcode identifiers, display name, categorySyncId and category label. Selling price, discount rules, HPP/cost, inventory value, supplier, margin, profit and tax policy are not in the default replication allowlist. A later implementation must not assume prices are synchronized. Replica checkout needs a separately defined local pricing rule and stale-catalog behavior before it may be described as price-consistent across terminals.

### ADR-03-11 — Reservation and checkout protocol

Connected replica checkout uses a reservation/commit saga, not direct stock writes.

**Prepare/reserve**

- Replica sends a typed STOCK_RESERVE request with request ID, productSyncId/quantity lines, authority epoch, expiry, nonce and idempotency key.
- Authority checks peer identity, store scope, current epoch, product state, available canonical stock and duplicate request.
- Authority atomically creates a short-lived reservation and returns reservationId, reserved lines, epoch and expiry.
- Repeated identical request returns the original result; same idempotency key with different content is rejected.

**Local commit and authority commit**

- Replica performs its existing local Room checkout transaction and persists a pending replication state.
- After local checkout succeeds, replica sends STOCK_COMMIT with reservationId and the same idempotency key.
- Authority atomically converts the reservation into canonical SALE movement events, applies stock deltas, appends ledger sequence(s), and stores the receipt.
- Authority returns an idempotent commit acknowledgement containing reservationId, event IDs, authority epoch/sequence and resulting stock values.
- Replica marks the pending stock movement confirmed only after a valid acknowledgement.

**Cancel and recovery**

- If local checkout fails before commit, replica sends STOCK_CANCEL.
- Expired reservations are released by the authority using an idempotent expiry transition.
- If the client times out after sending commit, it queries/retries with the same idempotency key; it MUST NOT create a second sale command with a new key.
- Never treat a timeout as proof that commit did not occur.
- If the replica process stops after local sale but before commit, its persisted outbox resumes on reconnect. If the authority has no matching reservation/commit, the event enters explicit reconciliation instead of disappearing.

This saga must be integrated with the existing checkout and QRIS state machine without changing receipt/payment semantics. QRIS confirmation and money amounts remain local; stock messages communicate only item identity and quantity.

### ADR-03-12 — Offline and degraded mode

Offline-first behavior takes precedence over cross-terminal stock freshness.

- A terminal continues its existing local POS behavior when no authority is reachable.
- A replica may record local sales and local stock movements only as pending/unconfirmed replication state.
- UI must disclose stale stock, pending movements and conflicts.
- A partitioned replica can oversell relative to another terminal. No strict no-oversell guarantee is made while disconnected.
- On reconnect, the replica submits typed pending stock intents. Authority validates them in order; accepted movements receive canonical sequence numbers; conflicts remain visible for Owner review.
- Never delete local sales, silently overwrite stock, or rewrite event history to force totals to match.
- If the authority is offline, replicas do not claim canonical stock commits. Local sales can continue subject to the existing POS policy, but stock sync remains pending.
- No background upload to the website is permitted.

### ADR-03-13 — Protocol compatibility and feature negotiation

**Initial proposed protocol:** major 1, minor 0.

The current D1 column protocol_version is an integer with default 1; it can represent the major version only. Minor version and feature capabilities need explicit additions to the device/trust metadata contract in a later migration. Do not assume current JWS already carries those fields.

During connection setup, peers exchange:

- protocolMajor
- protocolMinor
- minSupportedMajor
- maxSupportedMajor
- supportedFeatures
- requiredFeatures
- deviceRole
- authorityEpoch
- maximumFrameBytes

Rules:

1. Select only a mutually supported major version.
2. Minor additions are backward-compatible only when unknown fields are optional and ignored safely.
3. If no major version overlaps, close the connection without mutation.
4. Reject unknown required features; optional unknown features may be ignored.
5. A sender may use a feature only after both peers negotiate it.
6. No downgrade to unauthenticated, unencrypted, non-idempotent or replica-write behavior.
7. Rollback must be explicit and must not reinterpret already-committed ledger events.
8. Initial feature identifiers: inventory.catalog-identifiers.v1, inventory.stock-snapshot.v1, inventory.stock-delta.v1, inventory.reserve.v1, inventory.commit.v1, inventory.cancel.v1.

### ADR-03-14 — Data replication allowlist and denylist

**Allowlist — only what is needed for product identification and stock state**

| Group | Fields allowed |
|---|---|
| Envelope/security | protocolMajor, protocolMinor, schemaVersion, messageType, messageId, correlationId, idempotencyKey, merchantId, storeId, senderDeviceId, targetDeviceId, authorityDeviceId, authorityEpoch, authoritySequence, issuedAt, expiresAt, nonce, feature identifiers |
| Catalog identity | productSyncId, SKU, barcode, displayName, categorySyncId, categoryLabel, active/inactive state |
| Stock snapshot | productSyncId, canonical quantity, authorityEpoch, authoritySequence, snapshotVersion |
| Stock movement | eventId, productSyncId, movementType, quantityDelta, occurredAt, originatingDeviceId, authorityEpoch, authoritySequence |
| Reservation | reservationId, requestId, productSyncId/quantity lines, expiry, status, idempotencyKey |

Cryptographic signatures and certificates are transport/authentication material and must never include private keys.

**Denylist — never replicate to peers or website through OCDE**

- Full sales transaction, transaction number, payment method, payment reference, paid amount, change, tax, discount, receipt text, receipt sharing target, or receipt-line details.
- Customer name, phone, address, contact details, or customer history.
- HPP, unit/line cost, inventory carrying value, purchase cost, supplier invoices, expense, loss value, gross margin, profit, or Profit Intelligence results.
- Employee/private account data, owner passwords, session cookies, bootstrap secrets, invitation token hashes exposed to peers, issuer secrets, private keys.
- QRIS payment payload, bank/merchant account data, or external payment credentials.
- Arbitrary Room entities, database files, backups, SQL statements, or generic table mutations.

The website is even narrower: only control-plane identity and administration metadata. Stock snapshot and movement state remain exclusively on Android devices.

## 4. Component boundaries and contracts

### 4.1 Android module boundaries

| Layer/component | Owns | Contract |
|---|---|---|
| UI — Compose/ViewModels | Enrollment status, terminal label/role display, authority health, stale/pending/conflict indicators | Observes use-case state; never opens sockets or writes canonical replica stock |
| Domain — identity/authorization | Merchant/store/device identities, human/device roles, authority assignment, epoch policy, protocol models, validators | Pure Kotlin; no Android Context, Room, socket, HTTP, or UI dependency |
| Domain — use cases | Enroll device, approve-state refresh, discover peers, negotiate, request snapshot/delta, reserve/commit/cancel, submit pending stock movement, reconcile, handover validation | Explicit typed interfaces; all state-changing use cases return accepted/rejected/pending/conflict outcomes |
| Data — local Room | Existing POS entities plus later ledger/reservation/outbox/inbox/replica projection | DAOs own persistence; migrations additive and tested; no destructive fallback |
| Data — device identity | AndroidKeyStore key lifecycle, SPKI, signature, certificate binding | Private key remains non-exportable; only public material and signatures leave the device |
| Data — enrollment client | HTTPS control-plane calls or an explicitly approved out-of-band flow | Carries administrative identity metadata only; no operational stock/transaction payload |
| Data — LAN discovery | NSD advertise/resolve lifecycle | Discovery returns candidate endpoint metadata; never returns a trusted peer solely from discovery |
| Data — secure transport | TLS socket lifecycle, certificate pinning, bounded frame codec | No cleartext; no generic database RPC; transport authenticates before domain authorization |
| Data — protocol repository | Version negotiation, message validation, request correlation, idempotency, retry/backoff | Typed message allowlist only; no reflection-based Room sync |
| Data — sync coordinator | Transactional outbox/inbox, sequence cursors, snapshot/delta, reservation saga, reconciliation | Work is durable and restartable; all local DB state transitions are transactional |
| AppContainer | Manual construction of repositories, DAOs, keystore, discovery, transport and use cases | No Hilt/Dagger; runtime wired only after platform/network approval |

**Key interfaces (contract-level, not present as complete implementation today)**

- DeviceIdentityStore: getOrCreateInstallationIdentity(), sign(payload), publicKey(), deleteOrRotateAfterOwnerReset().
- EnrollmentRepository: createClaim(invitation, publicKey, installationId), pollApproval(deviceId), obtainCredential(deviceProof), refreshCredential(), fetchTrustBundle().
- PeerDiscovery: start(serviceType), stop(), resolvedPeers().
- SecurePeerTransport: connect(peer, credential), receiveFrames(), send(frame), close().
- ProtocolNegotiator: negotiate(localCapabilities, peerHello) → NegotiatedProtocol | IncompatiblePeer.
- InventoryAuthorityRepository: reserve(request), commit(reservation), cancel(reservation), applyMovement(intent), stockSnapshot(cursor), stockDelta(cursor).
- InventoryReplicaRepository: applySnapshot(snapshot), applyDelta(delta), markStale(reason), pendingOutbox(), acknowledge(receipt), reconcile(conflict).
- InventorySyncCoordinator: synchronize(peer), drainOutbox(), reconcilePending(), handleAuthorityEpochChange().

Interfaces are directional contracts. Do not implement a universal PeerDatabaseRepository or generic entity sync abstraction.

### 4.2 Website component boundaries

| Website component | Owns | Explicitly does not own |
|---|---|---|
| Astro admin UI | Human login form and owner actions; device ID suffix/label/role/status/fingerprint suffix/authority epoch/audit | Stock levels, catalog details, sales totals, receipts, payment, HPP/profit |
| Pages Function API | Authentication, membership authorization, invitation, device claim/proof, approval/revocation, authority designation/handover, trust metadata | LAN traffic, peer relaying, inventory state |
| D1 repository | Admin user/session, merchant/store metadata, memberships, device public identity/status, invitation/challenge, authority pointer/epoch, admin audit | Operational POS tables or encrypted blobs containing business records |
| Cloudflare secrets | Bootstrap/session/issuer key material | Any device private key or Android Keystore material |
| Pages Git integration | Static and Functions deployment from approved branch/PR flow | Runtime stock replication or a separate GitHub Actions deployer |

### 4.3 Cross-repository API contract

Existing route names are shown as they are implemented today; a separate column identifies future gaps.

| Purpose | Current route | Contract notes |
|---|---|---|
| Health | GET /api/ocde/health | Service status only; must not imply D1 has been provisioned merely because code route exists |
| Initial administrator | POST /api/ocde/bootstrap | One-use bootstrap secret; disable secret/path after bootstrap |
| Human session | POST /api/ocde/login, GET /api/ocde/session, POST /api/ocde/logout | Secure HttpOnly session cookie; CSRF/Origin protection on writes |
| Merchant | GET/POST /api/ocde/merchants | Admin metadata only; membership-scoped |
| Store creation | POST /api/ocde/stores | Owner membership required |
| Device listing | GET /api/ocde/stores/:storeId | Returns device administrative metadata; route name does not represent stock |
| Invitation | POST /api/ocde/stores/:storeId/invitations | Single-use, hashed token, expiry, intended role and label |
| Device claim | POST /api/ocde/device/claim | Public SPKI and opaque IDs; creates PENDING_APPROVAL; requires a secure enrollment channel |
| Device challenge | POST /api/ocde/device/challenge | Short-lived nonce challenge |
| Device credential | POST /api/ocde/device/credential | Verifies P-256 proof and issues JWS plus approved same-store trust metadata |
| Approve/deny/revoke | POST /api/ocde/devices/:deviceId/approve, /deny, /revoke | Owner-only in current authorization implementation |
| Authority handover | POST /api/ocde/stores/:storeId/authority/handover | Requires expected epoch and approved target replica; atomicity must be hardened |
| Admin audit | GET /api/ocde/stores/:storeId/audit | Owner-scoped administrative events only |

**Documented but not currently implemented route names:** /api/device/enrollment/status, /api/device/trust-bundle, /api/device/credential/refresh, and the separate /api/admin/... route family in the earlier specification. Do not call these routes from Android until they are implemented or the client contract is updated. The current routes are under /api/ocde/.

**No stock API exists on the website.** Any future route that receives stock or transaction data would violate the control-plane boundary.

## 5. Message inventory

All messages use a versioned, bounded envelope with sender/target, merchant/store, authority epoch, message/correlation ID, issued/expiry time, nonce and idempotency key where applicable.

| Message type | Direction | Purpose | Mutation rule |
|---|---|---|---|
| PEER_HELLO | Both | Exchange authenticated peer identity and protocol capabilities | None |
| PROTOCOL_ACCEPT / PROTOCOL_REJECT | Both | Agree supported major/minor and required features | None |
| CATALOG_ID_PAGE | Authority → replica | Share paged catalog identifiers/labels | Update catalog projection only |
| STOCK_SNAPSHOT_PAGE | Authority → replica | Initial or recovery stock snapshot | Replace projection only at a validated checkpoint |
| STOCK_DELTA_BATCH | Authority → replica | Deliver canonical sequenced movements | Apply contiguous sequence only |
| STOCK_SYNC_ACK | Replica → authority | Acknowledge applied checkpoint | Advance peer cursor only |
| STOCK_RESYNC_REQUEST | Replica → authority | Request snapshot/delta from a known cursor | None |
| STOCK_RESERVE | Replica → authority | Prepare sale quantity reservation | Creates authority reservation only |
| STOCK_RESERVATION_GRANTED | Authority → replica | Reservation ID, quantity, epoch and expiry | None |
| STOCK_RESERVATION_REJECTED | Authority → replica | Explain insufficient/stale/invalid request | None |
| STOCK_COMMIT | Replica → authority | Commit locally completed sale's stock quantity | Append canonical SALE movement exactly once |
| STOCK_CANCEL | Replica → authority | Release reservation when local checkout fails | Reservation state only |
| STOCK_COMMIT_ACK | Authority → replica | Canonical receipt, sequence and resulting stock | Replica marks matching outbox row confirmed |
| STOCK_MOVEMENT_COMMAND | Replica → authority | Submit a typed offline pending stock movement | Authority validates and appends or returns conflict |
| STOCK_MOVEMENT_RESULT | Authority → replica | Accepted, rejected or conflict outcome | Replica reconciliation state only |
| TRUST_STATE_NOTICE | Control plane → enrolled client through approved refresh path | Updated approval, role, authority epoch, revocation metadata | Update local administrative trust state only |

No message contains a complete POS transaction or a Room entity serialization.

## 6. Sequence diagrams

### 6.1 Owner-controlled enrollment (intended flow; mobile connectivity unresolved)

```mermaid
sequenceDiagram
    actor Owner
    participant Admin as Astro Admin UI
    participant API as Pages Function
    participant D1 as D1 Control Metadata
    participant APK as BERKAH POS APK
    participant KS as Android Keystore

    Owner->>Admin: Login and select store
    Admin->>API: Create scoped one-time invitation
    API->>D1: Store invitation hash and expiry
    API-->>Admin: Display one-time invitation
    APK->>KS: Generate/load installation P-256 key
    APK->>API: Claim invitation + opaque IDs + public SPKI
    API->>D1: Consume invitation; create PENDING_APPROVAL
    Owner->>Admin: Review and approve pending terminal
    Admin->>API: Approve device (Owner session + CSRF)
    API->>D1: Store approval and authority assignment if applicable
    APK->>API: Request challenge
    API-->>APK: Short-lived nonce
    APK->>KS: Sign device challenge
    APK->>API: Submit proof of possession
    API->>D1: Read approved same-store trust metadata
    API-->>APK: Scoped JWS + trust metadata
```

This sequence is the intended API-level flow, not proof it works in the app. The APK currently has no INTERNET permission and no enrollment client. Owner must explicitly choose an approved HTTPS enrollment channel or a separately designed QR-based out-of-band handoff. Neither is silently assumed complete.

### 6.2 Connected replica sale reservation and commit

```mermaid
sequenceDiagram
    participant UI as Replica POS UI
    participant RDB as Replica Room
    participant NET as mTLS LAN Transport
    participant AUTH as Inventory Authority
    participant ADB as Authority Room

    UI->>RDB: Prepare local cart checkout
    RDB->>NET: STOCK_RESERVE (same request ID on retry)
    NET->>AUTH: Authenticated, scoped reserve
    AUTH->>ADB: Validate availability and create reservation atomically
    ADB-->>AUTH: Reservation ID + expiry
    AUTH-->>NET: STOCK_RESERVATION_GRANTED
    NET-->>RDB: Persist reservation reference
    UI->>RDB: Existing local checkout transaction
    RDB-->>UI: Local receipt persisted
    RDB->>NET: STOCK_COMMIT (idempotency key)
    NET->>AUTH: Commit reservation
    AUTH->>ADB: Append ledger event + decrement stock + store idempotency result
    ADB-->>AUTH: Canonical sequence + resulting quantity
    AUTH-->>NET: STOCK_COMMIT_ACK
    NET-->>RDB: Confirm outbox and apply projection
```

### 6.3 Offline sale and later reconciliation

```mermaid
sequenceDiagram
    participant UI as Replica POS
    participant RDB as Replica Room
    participant AUTH as Authority (when reachable)

    UI->>RDB: Existing local checkout
    RDB->>RDB: Persist stock intent as PENDING_RECONCILIATION
    Note over UI,RDB: Local POS remains usable; stock may be stale and oversell is possible
    AUTH-->>RDB: LAN becomes reachable
    RDB->>AUTH: Replay pending typed movement with original idempotency key
    AUTH->>AUTH: Validate store, epoch, product and available policy
    alt Accepted
        AUTH-->>RDB: Canonical event ID and authority sequence
        RDB->>RDB: Mark pending movement accepted
    else Conflict
        AUTH-->>RDB: Explicit conflict result
        RDB->>RDB: Keep local sale; mark conflict for Owner review
    end
```

### 6.4 Owner-authorized authority handover

```mermaid
sequenceDiagram
    actor Owner
    participant Web as Owner Admin UI
    participant API as Pages Function
    participant D1 as D1 Control Metadata
    participant Old as Old Authority
    participant New as Approved Replica

    Owner->>Web: Select target replica and confirm expected epoch
    Web->>API: Handover request (expected epoch)
    API->>D1: Validate Owner, store, target and compare-and-swap epoch
    D1-->>API: Atomic new authority + epoch + old role demotion
    API-->>Web: New authority and epoch
    Old->>New: Transfer/verify final ledger checkpoint over authenticated LAN
    New->>New: Verify snapshot/checkpoint before accepting commands
    Note over Old,New: Old epoch is fenced; no automatic election or dual authority
```

The website metadata transaction and the on-LAN stock checkpoint transfer are separate operations. A new authority MUST NOT begin canonical writes until its ledger checkpoint has been verified. If the old terminal is unavailable, the Owner-selected recovery process must be explicit.

## 7. Threat-to-control traceability

| Threat | Required control | Enforcement boundary | Current evidence / gap |
|---|---|---|---|
| Foreign merchant joins same Wi-Fi | mTLS peer trust + merchant/store credential and envelope scope | TLS trust manager + domain policy | Domain policy checks scope; no LAN TLS runtime |
| Rogue NSD advertisement | Discovery is locator only; verify certificate and credential after resolve | Network repository | NSD is not implemented |
| Stolen invitation | High entropy, hash at rest, 10-minute expiry, single consumption, Owner approval | Pages Function + D1 | Hash/expiry/pending/approval exist; consumption race hardening required |
| Unauthorized device claim | P-256 proof-of-possession and Owner approval | Enrollment API + Keystore | P-256 challenge/proof exists server-side; Android client integration absent |
| TLS man-in-the-middle | TLS 1.3 preferred, certificate pinning, no cleartext | Secure transport | No X.509 issuance or mTLS transport exists |
| JWS mistaken for certificate | Keep authorization JWS separate from X.509 peer cert | Credential parser and TLS layer | Current website issues JWS only; contract now separates them |
| Replayed command | nonce, issued/expiry window, idempotency key, immutable event ID | Domain validator + authority DB constraints | Time/nonce policy exists; durable replay/inbox store absent |
| Out-of-order stock delta | Strict authority sequence and checkpoint; request snapshot on gap | Replica projection repository | Not implemented |
| Double commit / retry | Unique idempotency key and persisted result | Authority Room transaction | Not implemented |
| Two active authorities | Owner-only handover, epoch compare-and-swap, unique authority constraint | D1 + Android authority policy | Schema has partial unique index and pointer/epoch; handover transaction needs hardening |
| Old authority after handover | Monotonic epoch fencing | Every LAN command and ledger event | Policy checks epoch; durable ledger absent |
| LAN partition / oversell | Pending local movements and explicit conflict reconciliation | Local Room + UI | Existing state vocabulary exists; runtime and UI absent |
| Admin session theft / CSRF | PBKDF2, opaque hashed session, Secure/HttpOnly/SameSite cookie, Origin+CSRF, rate limit | Website API | Controls visible in source; production configuration/integration tests unproven |
| Admin compromise leaks business data | No operational tables or endpoints in D1 | Website schema/API | Current migration and API are control-plane scoped |
| Sensitive data replicated by mistake | Narrow typed allowlist; deny generic Room serialization | Protocol DTOs and tests | Current movement intent is stock-only; protocol not implemented |
| Protocol downgrade | Authenticated version negotiation; reject no-overlap or missing required features | Negotiator | No negotiator exists |
| Credential revocation while offline | Short-lived credential, refresh, epoch fencing, explicit stale state | Local trust cache and authority | Website revocation exists; push/refresh semantics and offline staleness policy need implementation |

### 7.1 Current API hardening observations

The following are source-level findings for subsequent implementation; this phase does not patch the API:

1. The current handover handler performs multiple D1 statements and checks affected-row counts after the batch. A conditional zero-row update does not by itself roll back earlier successful statements, so concurrent handovers could leave device roles and the store authority pointer inconsistent. Required correction: enforce all compare-and-swap preconditions in one atomic database transaction or a single serialized conditional operation, and test two concurrent handovers.
2. The current invitation claim uses a batch that updates invitation status and inserts a device by selecting the claimed row with the same timestamp. A concurrent claim in the same timestamp window needs a unique claim/consumption identity and a one-row atomic consume check. Required correction: enforce exactly one pending device per invitation using a database constraint or equivalent atomic operation and adversarial concurrency tests.
3. The current credential JWS includes issuer, subject/device, merchant, store, role, epoch, issue time and expiry, but does not carry explicit protocol major/minor or negotiated feature claims. The D1 device row stores only integer protocol_version today.
4. The current server spec lists status/trust-bundle/credential-refresh routes that are not implemented under those names. Android must use an agreed current route contract, not route names copied from a proposal document.
5. The current manager membership is stored but not granted owner action authority by requireOwner. Keep that behavior until an explicit least-privilege role matrix is implemented and tested.
6. The current device claim handler validates installationId but the inspected D1 device schema/insert does not persist it. Add an explicit installation_id field and ensure claim, trust-bundle and revocation logic consistently bind deviceId to installationId before depending on that identity in later phases.
7. The issued JWS is not currently bound with an explicit confirmation-key thumbprint claim (for example, a cnf/SPKI fingerprint). Require an explicit key-binding claim or equivalent receiver-side binding in addition to the one-time enrollment proof, and test token-copy/replay attempts.

## 8. Component interaction diagram

```mermaid
flowchart LR
    subgraph ANDROID_A["Android terminal A — Authority"]
      AUI["Compose UI / ViewModels"]
      ADOM["Domain use cases and authority policy"]
      ADB[("Local Room DB v6 + future ledger")]
      ANET["NSD + mTLS transport (future)"]
      AUI --> ADOM
      ADOM <--> ADB
      ADOM <--> ANET
    end

    subgraph ANDROID_B["Android terminal B — Replica"]
      BUI["Compose UI / ViewModels"]
      BDOM["Domain use cases and replica policy"]
      BDB[("Independent local Room DB + future projection")]
      BNET["NSD + mTLS transport (future)"]
      BENROLL["Enrollment client (not wired)"]
      BUI --> BDOM
      BDOM <--> BDB
      BDOM <--> BNET
    end

    ANET <-->|"Typed inventory messages over store Wi-Fi"| BNET

    subgraph CONTROL["Website control plane"]
      ASTRO["Astro Owner Admin UI"]
      API["Cloudflare Pages Functions"]
      D1[("D1: admin and trust metadata only")]
      ASTRO <--> API
      API <--> D1
    end

    ASTRO -. "Human administration" .-> OWNER["Owner"]
    API -. "HTTPS enrollment / trust metadata only; permission-gated" .-> BENROLL
```

The dashed control-plane relation is not active in Android today. No line from D1 to Room represents data replication. No operational stock/transaction path reaches the website.

## 9. Migration and implementation constraints

- Do not change Room version 6 in Phase 03.
- Future Room changes must be additive, versioned, schema-exported, and tested against historical v1–v6 fixtures as applicable. Destructive fallback is prohibited.
- Future persistence requires explicit tables/contracts for stock ledger, reservation, outbox, inbox/idempotency, replica projection, sequence/checkpoint, and catalog sync metadata. Do not merge these into current sales or transaction-line tables.
- Preserve the existing checkout's local atomicity and receipt snapshots. The reservation saga must coordinate around that transaction; it must not replace or weaken it.
- Existing backup/restore formats must remain compatible. Decide explicitly whether OCDE trust keys, credentials, pending movements, reservations and ledger checkpoints are excluded or restored with secure device-rebinding. Never copy a private key into a backup. Device replacement requires owner re-enrollment and revalidation.
- Do not add INTERNET, NEARBY_WIFI_DEVICES, ACCESS_LOCAL_NETWORK, sockets, NSD, a TLS library, or another runtime dependency in Phase 03.
- Target SDK remains 36. If a future release targets API 37+, implement and test Android 17 ACCESS_LOCAL_NETWORK runtime permission before LAN access. Do not preemptively add the API 37-only runtime permission to this target 36 build.
- No Hilt/Dagger, Firebase, analytics, telemetry, remote AI, remote operational database, or automatic authority election.

## 10. Exit gate and unresolved blockers

| Gate | Required proof | Phase 03 status |
|---|---|---|
| Control/data-plane boundary | No operational D1 tables, endpoint, relay or cloud persistence | PASS at contract/source-schema level |
| Human/device role separation | Explicit role matrix and Owner-only authority operations | PASS as contract; Manager implementation remains limited |
| Merchant isolation | Credential and command scope checked for merchant/store/device | PARTIAL; domain policy exists, no transport |
| Identity | Per-installation non-exportable key and opaque IDs | PASS at foundation-source level |
| X.509/mTLS | Issuance, chain pinning, Android key binding and socket handshake | FAIL — JWS exists; X.509 and mTLS do not |
| LAN discovery/transport | NSD + bounded secure LAN communication | FAIL — no implementation and network permission unresolved |
| Enrollment client flow | App-to-control-plane or QR flow with proof | FAIL — API/UI foundation only; no Android client and connectivity path unresolved |
| Authority/handover atomicity | One authority, monotonic epoch, atomic compare-and-swap, concurrent tests | FAIL — current handover needs hardening |
| Stock ledger and replica projection | Room ledger/projection plus tested ordering/idempotency | FAIL — no schema/runtime yet |
| Reservation saga | Integrated local checkout + authority reservation/commit/cancel | FAIL — no implementation |
| Offline reconciliation | Durable pending outbox, visible conflict, explicit Owner review | FAIL — runtime not implemented |
| Protocol compatibility | Negotiation, feature gates, downgrade rejection, golden vectors | FAIL — no negotiator |
| Cross-module contracts | Every module has agreed route, type, version and trust semantics | PARTIAL — documented target exists; route/version/certificate gaps remain |

**Hard blocker:** the current Android manifest has no INTERNET permission, and repository policy forbids adding it without separate Owner authorization. Android local-network communication through TCP/NSD at target SDK 36 requires the app's network permission model to be explicitly resolved. Android 17/API 37 introduces ACCESS_LOCAL_NETWORK as a runtime permission for local network access; this project remains targetSdk 36 and must not add that future permission prematurely. Enrollment HTTPS access to the website has the same missing permission issue.

**Second blocker:** website issues JWS, not X.509. The mTLS certificate issuer, TLS key manager, trust manager, peer credential parser, and end-to-end cross-language test vectors do not exist.

**Additional implementation risks:** atomic handover/claim concurrency; missing app enrollment API client; absent Room ledger/outbox/inbox/projection/reservation; D1 binding and secrets not provisioned; no LAN test evidence.

## 11. Phase report

```text
BERKAH POS OCDE — PHASE 03 REPORT
Phase: 03 — Architecture And Protocol Decisions
Status: FAIL
Repositories/branches/commits inspected:
  - berkah-pos/btp — main — 5c6135fa6bef403b70dd34624a3dd292711e1116
  - berkah-pos/Berkahtigaputeri — main — 6ff19fdf8e4e6cf4ea9a1f7f0f955a49d620f31a
Files changed:
  - Documentation-only Phase 03 contract on dedicated feature branches (see PRs)
Implementation completed:
  - ADR set, human/device role boundaries, Android/website component contracts,
    actual API route map, protocol/message inventory, data allowlist/denylist,
    component/sequence diagrams, threat-to-control traceability and exit gate.
  - No runtime implementation, API/schema/manifest/dependency changes.
Tests executed (exact commands):
  - None. GitHub source/API inspection only; no local Gradle, npm, emulator,
    D1, LAN, TLS, or device commands were executed.
Actual results:
  - Existing source files and tests inspected.
  - No Phase 03 runtime tests claimed.
Security/privacy review:
  - Website D1/API source remains control-plane-only in inspected files.
  - Android Keystore foundation keeps private key non-exportable.
  - JWS/X.509 distinction and network permission conflict recorded.
  - Handover and invitation-consumption concurrency hardening recorded.
Migration/compatibility notes:
  - Room remains version 6; no migration created.
  - D1 schema unchanged; no API implementation changed.
  - targetSdk remains 36; no permission or dependency changed.
Known limitations/blockers:
  - INTERNET/enrollment/LAN permission decision requires separate Owner approval.
  - X.509 mTLS issuer and Android TLS implementation are absent.
  - No NSD, LAN transport, ledger, outbox/inbox, projection or reservation runtime.
  - D1 bindings/secrets/bootstrap/runtime are not proven provisioned.
  - Handover and invitation claim concurrency paths need hardening.
Phase 04 permitted: NO
```

## 12. Phase boundary

This document is the output of Phase 03 only. Phase 04 and all subsequent implementation phases remain prohibited until the Phase 03 FAIL gate is resolved, the cross-repository contracts are accepted, and the missing permission/certificate/atomicity decisions have implementation-ready acceptance tests.
