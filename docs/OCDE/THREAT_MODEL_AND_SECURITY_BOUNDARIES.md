# BERKAH POS OCDE — Threat Model And Security Boundaries

**Document:** Phase 02 — Threat Model And Security Boundaries  
**Assessment date:** 6 December 2026  
**Scope:** Android app, owner/admin website control plane, Cloudflare Pages Functions + D1, and local store-Wi-Fi device communication  
**Classification:** Internal security architecture  
**Status:** Threat-model deliverable; not a penetration-test report or production security certification

## 1. Executive decision

BERKAH POS OCDE has two distinct planes which must never be conflated:

1. **Control plane — website / Cloudflare:** owner authentication, merchant/store registration, enrollment invitations, explicit device approval, public-key and credential metadata, authority designation/handover, revocation metadata and administrative audit.
2. **Data plane — local store network:** one Inventory Authority and approved POS replicas exchange only the minimum inventory/catalog protocol data over the store LAN. Each installation owns its own Room database. There is no website relay, cloud stock database, transaction upload or cross-merchant data path.

Merchant/store IDs are scope selectors, not credentials. SSID, Wi-Fi password, IP address, MAC address, device model, display label and QR possession are not proof of device identity. A peer is trusted only after cryptographic device authentication, issuer/owner authorization, matching merchant/store scope, role/authority checks and replay/idempotency checks.

**Current state is a foundation, not a running multi-terminal security system.** Android main contains identity types, an Android Keystore P-256 key manager, a deterministic authority policy and unit tests. Its own implementation report explicitly says Room persistence, enrollment UI/API integration, certificate issuance, LAN discovery/transport and outbox/inbox are not present yet. The website main contains a Cloudflare Pages Function, D1 schema and an administrative page, but its status/runbook explicitly leave D1 bindings, secrets, administrator bootstrap, deployed workflow and security integration tests unproven.

Phase 02 therefore defines required controls and tests without enabling multi-terminal runtime behavior. The High/Critical findings below are release blockers until the relevant implementation phases close them.

## 2. Assessment basis and verified source state

The assessment inspected these main heads and merged pull requests:

| Repository | Branch / commit | Relevant evidence |
|---|---|---|
| berkah-pos/btp | main — 28f4d144d29e6f7b53ae84794cc161ab8ac07d57 (PR #60) | Android identity/key/policy foundation and tests; Android foundation report; architecture decision |
| berkah-pos/Berkahtigaputeri | main — 6ff19fdf8e4e6cf4ea9a1f7f0f955a49d620f31a (PR #37) | Pages Function, D1 migrations, owner admin page, control-plane specification, provisioning and implementation-status reports |

Primary inspected files:

- Android: app/src/main/java/id/berkahtigaputeri/basicpos/data/multiterminal/AndroidKeystoreDeviceKeyStore.kt
- Android: app/src/main/java/id/berkahtigaputeri/basicpos/domain/multiterminal/InventoryAuthorityPolicy.kt
- Android: app/src/main/java/id/berkahtigaputeri/basicpos/domain/multiterminal/InventoryMovementIntent.kt
- Android: app/src/main/java/id/berkahtigaputeri/basicpos/domain/multiterminal/TerminalIdentity.kt
- Android: app/src/test/java/id/berkahtigaputeri/basicpos/domain/multiterminal/InventoryAuthorityPolicyTest.kt
- Android: docs/OCDE/ANDROID_FOUNDATION_REPORT.md
- Website: functions/api/ocde/[[path]].ts
- Website: migrations/0001_ocde_control_plane.sql
- Website: migrations/0002_ocde_enrollment_security.sql
- Website: src/pages/admin/perangkat.astro
- Website: docs/OCDE_CONTROL_PLANE_SPEC.md
- Website: docs/OCDE_IMPLEMENTATION_STATUS.md
- Website: docs/OCDE_CLOUDFLARE_PROVISIONING.md

The inspected Android merge commit has a successful Android CI result and the inspected website commit has a successful Website CI result. These are repository CI results, not evidence that the OCDE abuse-case tests in this document have been implemented or executed.

### 2.1 Controls already visible in source

**Android foundation**

- Opaque merchant/store/device/installation identifiers and explicit INVENTORY_AUTHORITY / POS_REPLICA roles.
- P-256 ECDSA key-pair generation through AndroidKeyStore. The implementation returns public SPKI and SHA-256 fingerprint material, not the private key.
- InventoryAuthorityPolicy checks approved state, role, merchant/store scope, sender identity, target authority, authority epoch, message ID shape, nonce length and a bounded time window (maximum message lifetime 5 minutes; default clock skew 2 minutes).
- InventoryMovementIntent is deliberately inventory-only and carries no customer, receipt-line, price, HPP or profit fields.
- Existing unit tests cover matching-scope acceptance, foreign merchant/store rejection, revoked sender, replica role, authority target/epoch, expiry/future time and malformed nonce.

**Website control plane**

- PBKDF2-HMAC-SHA-256 password derivation with 310,000 iterations and a random 16-byte salt; minimum password length is 14 characters.
- Opaque session tokens are hashed at rest. Session lifetime is 12 hours. The session cookie is Secure, HttpOnly, SameSite=Strict and uses the __Host- prefix. Cookie-authenticated writes require same-origin validation and a double-submit CSRF token.
- Login attempts are throttled at 8 failures per 10-minute window for the source-IP-and-email key.
- Enrollment invitations are generated from 32 random bytes, only their SHA-256 hash is stored, and the invitation is scoped to merchant/store/role with a 10-minute expiry.
- Device claim stores public key and fingerprint and leaves the device PENDING_APPROVAL; owner approval is required before a device credential is issued.
- Device proof-of-possession uses a short-lived server challenge and P-256 ECDSA verification. The website issues an ES256-signed device credential with a 30-day expiry and returns approved public identities for the same store.
- The D1 schema separates owner/admin sessions, merchant/store membership, device identities, invitations, challenges, login attempts and administrative audit events. It has a partial unique index for one approved Inventory Authority per store.
- The inspected control-plane routes do not provide operational transaction, stock-balance, product, customer, purchase, QRIS, HPP, expense or profit storage.

### 2.2 Material gaps found during source review

These are findings, not assumed future behavior:

1. Android currently has no Room persistence or runtime enrollment/transport integration for OCDE. Its foundation report explicitly lists these as subsequent work.
2. Android's authority policy is not authentication. Its own comment requires callers to verify device authentication and message signatures first. The nonce is only shape-checked in the current pure policy; there is no durable replay cache or inbox uniqueness implementation in this foundation.
3. The Android Keystore key is created with user authentication not required. The source does not prove that the key is hardware-backed, enforce StrongBox, or verify key attestation. A compromised process may still ask the Keystore to sign.
4. The website provisioning runbook explicitly states that D1, bindings, production secrets, administrator credentials and deployment verification are not proven. The implementation-status report also says API security integration tests and cross-language signature interoperability are not yet proven.
5. The website currently issues a 30-day device credential. A D1 revocation cannot automatically reach an offline LAN peer; the current source has no demonstrated LAN revocation dissemination or immediate offline invalidation.
6. Credential issuance checks that a challenge is unused, verifies the signature, then later marks it consumed in a batch. The consume operation's affected-row count is not checked before the credential is returned. Concurrent submissions need an atomic single-use test and implementation hardening.
7. Approval and authority-handover handlers use D1 batch operations and inspect affected-row counts after the batch. A zero-row conditional update is not necessarily a SQL exception; remaining statements may have executed before the handler returns a conflict. These operations need a transaction-level all-or-nothing invariant and concurrency test.
8. During authority handover, the current handler updates the old authority's role, the target's role/epoch and the store assignment. It does not visibly advance every approved replica's stored authority epoch or invalidate/re-issue every affected credential in that same operation. Stale peers must fail closed and be explicitly refreshed before writes resume.
9. The challenge endpoint has no visible per-device or per-IP request throttle. Login throttling exists, but it does not protect challenge creation, invitation issuance or device-credential refresh from resource abuse.
10. The audit helper records successful administrative actions with an empty details_json; denied/failed attempts and before/after authority state are not consistently recorded. The audit trail is not yet sufficient for complete incident reconstruction.
11. The admin page requests GET /api/ocde/stores/{storeId}/devices; the inspected Worker route condition appears to match GET /api/ocde/stores/{storeId} instead. Verify and correct this API/UI contract before relying on the device-management list.
12. The inspected Android manifest declares camera permission but no INTERNET permission. A future HTTPS enrollment/credential exchange therefore needs an explicit architecture and privacy decision. This does not justify adding transaction sync or an operational cloud channel.

## 3. Assets and data classification

| Asset | Classification | Required protection |
|---|---|---|
| Merchant, store, device and installation IDs | Internal metadata | Opaque scope identifiers; never treat as authentication |
| Owner/admin email, membership and account status | Confidential control-plane metadata | Least privilege, secure session, access audit |
| Admin raw session cookie, CSRF token, bootstrap secret | Restricted secret | Never log/store raw; hash where persisted; short lifetime; revoke/rotate |
| Enrollment invitation token and challenge nonce | Restricted short-lived secret | High entropy, scoped, single-use, expiry, no URL/log exposure |
| Device private key | Restricted cryptographic secret | Android Keystore; non-exportable; never backup/export/upload |
| Device public key, fingerprint and signed credential | Confidential trust material | Authenticated delivery, strict scope/issuer/expiry checks, rotation/revocation |
| Issuer signing private key and key-rotation material | Restricted root secret | Cloudflare secret store only; tightly limited operators; rotate and audit |
| Authority assignment and authority epoch | Confidential security state | Owner-approved; monotonic; durable; stale-epoch rejection |
| Stock ledger, reservations and canonical stock receipts | Confidential business data | Local data plane only; signed/authorized events; durable replay prevention |
| Replica stock/catalog projection | Confidential business data | Read-only projection; only authority-issued snapshots/deltas accepted |
| Transactions, receipts, customer details, purchase/supplier data, QRIS data, HPP, expenses, profit and predictive results | Confidential/highly confidential operational data | Remain in local Room by default; no website upload or telemetry |
| JSON backup/export files | Confidential operational data | Treat as unencrypted unless a separate encryption layer is proven; never send to control plane |
| Owner approval, denial, revocation and authority handover | Security-critical administrative event | Explicit confirmation, actor identity, before/after state, timestamp and immutable audit trail |

### 3.1 Data-minimization rules

The control plane may store only the minimum metadata required to authenticate and authorize devices:

- Admin identity and account status; owner-to-merchant membership and role.
- Merchant/store IDs and display metadata needed by the owner.
- Device ID, installation ID if required, display label, role, status, public key, public-key fingerprint, protocol version and credential key ID.
- Invitation token hash, intended scope/role, creator, creation/expiry/claim/consume state.
- Challenge ID, challenge nonce hash, creation/expiry/consumption state.
- Authority device ID, monotonic authority epoch, approval/revocation actor and timestamps.
- Administrative audit event identifiers, actor, scope, subject, action, outcome and correlation metadata.

The control plane must never receive or retain operational records: sales, transaction headers/items, receipt contents, product prices, stock balances, stock movements, reservations, purchase receipts, supplier invoices, customer identity/contact, QRIS payload/payment details, HPP, expenses, profit/loss, analytics, anomaly candidates or forecasts.

Do not put raw invitation tokens, raw challenges, signatures, session cookies, private keys, passwords, QR images, receipt payloads, customer details or business amounts in logs, analytics, crash reports, screenshots or GitHub artifacts. The local network protocol should carry inventory intent only; financial/customer details remain in the originating terminal's Room database.

## 4. Security invariants

The following invariants are mandatory:

1. One APK may be installed on many devices, but each installation has its own independent Room database, unique installation identity and unique Keystore key.
2. A merchant and store scope is assigned during owner-authorized enrollment and is immutable for that enrollment identity. Moving a device to another store requires revocation/re-enrollment, not editing IDs in place.
3. A store has one owner-designated Inventory Authority at a time. Authority handover is explicit and increments a monotonic epoch.
4. A replica never writes directly to the canonical stock projection. It submits a typed, authorized inventory command; the authority validates and commits it.
5. A device ID, display name, QR token, IP address, SSID, MAC address or mDNS service name never authenticates a peer.
6. mDNS/NSD is discovery only. A discovered endpoint is untrusted until cryptographic peer authentication and scope checks succeed.
7. A peer is accepted only when its device key, issuer-signed credential, merchant ID, store ID, device ID, role, approval/revocation state, protocol version and authority epoch all match the receiver's trusted state.
8. All stock-changing messages are signed over a canonical, domain-separated envelope. The receiver validates signature and authorization before parsing or applying the stock payload.
9. Nonce, message ID, event ID and idempotency key are durably deduplicated. A retry must return the original canonical receipt; it must not apply stock twice.
10. Authority sequence numbers are monotonic and durable. Old epochs, old sequences, expired credentials, revoked identities and stale projections fail closed.
11. Loss of the authority or LAN never promotes an arbitrary replica automatically. Offline sales may remain local/pending, but the system must clearly expose stale stock and cannot claim a strict no-oversell guarantee during a partition.
12. Website revocation is control-plane intent, not instantaneous offline revocation. The local authority must receive and persist an authenticated revocation update or the affected store must perform a controlled local recovery/handover before relying on revocation.
13. Operational data remains local. No cloud relay, central transaction store, shared database or cross-merchant endpoint is permitted.
14. Rooted or compromised devices are not cryptographically trustworthy merely because a private key is non-exportable. The system must expose residual risk rather than claiming tamper-proof operation.

## 5. Trust boundaries and data-flow diagram

\`\`\`mermaid
flowchart LR
    OWNER["Human Owner / Admin"]
    BROWSER["Owner browser<br/>HTTPS session + CSRF"]
    CF["Cloudflare Pages<br/>static admin UI + Functions"]
    D1[("D1<br/>identity / enrollment metadata only")]
    ISSUER["Issuer signing key<br/>Cloudflare secret"]
    X_A["Merchant X<br/>Inventory Authority"]
    X_B["Merchant X<br/>POS Replica"]
    Y_A["Merchant Y<br/>Inventory Authority"]
    Y_B["Merchant Y<br/>POS Replica"]
    NSD["Store Wi-Fi LAN<br/>NSD / mDNS discovery<br/>untrusted hints"]
    KEY["Android Keystore<br/>per-installation private key"]
    ROOM["Independent Room DB<br/>local operational records"]

    OWNER <-->|"review, approve, revoke, handover"| BROWSER
    BROWSER <-->|"same-origin authenticated control API"| CF
    CF <-->|"scoped metadata queries / writes"| D1
    CF -->|"sign scoped device credential"| ISSUER
    ISSUER --> CF

    X_A --- KEY
    X_B --- KEY
    Y_A --- KEY
    Y_B --- KEY
    X_A --- ROOM
    X_B --- ROOM
    Y_A --- ROOM
    Y_B --- ROOM

    X_A <-->|"authenticated, signed inventory protocol"| X_B
    Y_A <-->|"authenticated, signed inventory protocol"| Y_B
    X_A -.->|"discovery only; no trust"| NSD
    X_B -.-> NSD
    Y_A -.-> NSD
    Y_B -.-> NSD

    X_A -.->|"same LAN does not authorize X↔Y"| Y_A
\`\`\`

### 5.1 Boundary descriptions

| Boundary | Untrusted input | Required control |
|---|---|---|
| Owner ↔ browser | Credentials, browser state, user actions, shared device | HTTPS, strong owner authentication, secure session cookies, CSRF + exact Origin check, step-up authentication for high-impact actions |
| Browser ↔ Pages Function | IDs, roles, request bodies, cookies, headers | Server-side schema validation, body bounds, session validation, membership derived from authenticated principal, no caller-supplied scope trust |
| Pages Function ↔ D1 | SQL parameters, concurrent operations, state transitions | Bound parameters, foreign keys/compound constraints, atomic conditional transitions, uniqueness constraints, affected-row verification inside the transaction |
| Pages Function ↔ issuer key | Signing requests and key configuration | Secret store only, pinned key ID/public key, key rotation, no secret in source/logs, fail closed |
| Android app ↔ Keystore | Alias, payload, lifecycle events | Non-exportable per-installation key, controlled key lifecycle, proof-of-possession, no secret in backup |
| LAN discovery ↔ device listener | mDNS record, hostname, address, advertised role | Treat discovery as attacker-controlled; authenticate key/certificate after connection |
| Peer ↔ peer authenticated channel | Frames, certificates, signed command and payload | TLS with peer identity verification or reviewed equivalent; signature verification; bounded frames; scope, role, epoch, freshness and replay checks |
| Authority ↔ canonical stock state | Replica intents, duplicates, stale commands, concurrent updates | Transactional inbox/outbox, unique idempotency constraints, authority sequence, atomic ledger+projection+receipt commit |
| App ↔ local Room / backup | Local DB edits, restore/import, device compromise | App-private storage, input validation, integrity/reconciliation checks, explicit backup warning; do not treat local DB as tamper-proof |

## 6. Threat analysis and abuse-case matrix

Severity refers to business impact if the attack succeeds. Every High/Critical case has a defined prevention/detection test and an accountable role. These tests are specifications until implemented and executed.

| ID | Threat / attacker objective | Preconditions and impact | Prevention / detection requirement | Required abuse-case test | Owner |
|---|---|---|---|---|---|
| AB-01 | **Cross-merchant pairing on the same Wi-Fi** — Merchant X terminal attempts to pair with Merchant Y | Both merchants share an access point; could expose or mutate another merchant's inventory | Bind every signed credential, peer key, command and authority assignment to exact merchant + store. Never trust discovery, IP or Wi-Fi identity. Reject mismatch before accepting a snapshot or command. | OCDE-XTENANT-01: run X-A/X-B and Y-A/Y-B on one LAN; advertise spoofed Y services from X; attempt X→Y snapshot, command and receipt replay. Assert zero accepted frames and no database mutation for the other tenant. | Android Security Engineer + Security QA |
| AB-02 | **Device spoofing** — attacker copies device ID, label, IP or MAC | Identifiers are observable or user-editable | Require key proof-of-possession plus issuer credential and pinned public key. IDs are selectors only. | OCDE-IDENTITY-02: clone a legitimate device's public identifiers but sign with another key; receiver rejects every request. | Android Security Engineer |
| AB-03 | **Stolen/replayed enrollment QR** — attacker claims a valid invitation first | QR is photographed, forwarded or displayed publicly; attacker can consume invitation or create a malicious pending device | Keep token high-entropy, one-use, short-lived, hash-only at rest, scoped to store/role. Claim creates only Pending state. Owner must compare a short authentication string/fingerprint shown by the physical terminal before approval. Never auto-approve because QR was scanned. | OCDE-INVITE-03: claim with stolen token, race two claims, reuse after claim, use after expiry and attempt data-plane connection while Pending. At most one claim succeeds; Pending has no trust; wrong fingerprint cannot be approved. | Website Security Engineer + Android Security Engineer |
| AB-04 | **Challenge or message replay** — attacker reuses a signed enrollment challenge or stock command | Captured traffic or retry after timeout | Challenge consumption must be atomic and single-use. Stock event/message/idempotency keys must be persisted with unique constraints; authority sequence prevents old-event acceptance. | OCDE-REPLAY-04: submit identical challenge concurrently and replay it later; submit one stock command 2+ times after simulated timeout. One credential issue and one stock commit maximum; retries return same receipt. | Website Security Engineer + Android Data Engineer |
| AB-05 | **Rogue LAN host / mDNS spoofing** — attacker advertises a fake authority | Shared or hostile LAN; may redirect clients or cause denial of service | NSD is a locator only. Authenticate the endpoint using pinned device identity and authenticated encryption before sending sensitive frames. Do not auto-trust a host because its service name resembles the store. | OCDE-LAN-05: spoof mDNS service name, endpoint, IP and role; MITM and redirect a replica. No inventory payload is sent before authentication and no forged host is accepted. | Android Network Engineer + Security QA |
| AB-06 | **Forged stock command** — attacker changes quantity, product, sender or target | Listener accepts unauthenticated or weakly validated frames | Sign a canonical, versioned, domain-separated envelope. Verify signature first, then issuer/scope/role/target/epoch/type and payload constraints. A replica cannot submit authority-only operations. | OCDE-COMMAND-06: alter each signed field and payload byte; use an unapproved sender, mismatched sender ID, wrong target, wrong role and invalid quantity. All are rejected with no ledger/projection change. | Android Security Engineer |
| AB-07 | **Duplicate stock command** — retry applies a sale or adjustment twice | Lost response or malicious resend | Durable idempotency key and event ID uniqueness; atomic inbox + stock ledger + projection + canonical receipt transaction. | OCDE-IDEMPOTENCY-07: deliver same command concurrently, after process restart and after network timeout. Exactly one ledger event; all responses share the original authority sequence/receipt. | Android Data Engineer + QA |
| AB-08 | **Stale authority / split brain** — former authority continues after handover or partition | Replicas have old credential/trust bundle/epoch; stock may diverge | Monotonic authority epoch; all peers reject stale epochs. Handover must atomically fence old authority, update store assignment and define refresh/reconciliation for every replica. No automatic promotion during partition. | OCDE-EPOCH-08: hand over from epoch N to N+1; replay old authority credentials and old replica commands; disconnect devices during handover. Old epoch cannot commit; writes resume only after explicit synchronization. | Android Architecture Owner + Website Security Engineer |
| AB-09 | **Device credential theft** — attacker copies a signed credential | Credential is exposed in backup, logs or device storage | Private key never exported; credential bound to device/key/scope/role/epoch, short-lived, issuer/audience validated, never placed in URL/log/backup. Credential alone must not authenticate without private-key proof. | OCDE-CREDENTIAL-09: copy credential to another installation/key; modify claims; use expired, wrong issuer, wrong audience, wrong key ID and revoked credential. Every attempt fails. | Android Security Engineer |
| AB-10 | **Lost or stolen terminal** — thief attempts to operate as approved device | Device remains powered/unlocked or stays on store Wi-Fi | Owner can revoke through control plane; LAN authority must persist and enforce a signed revocation update or controlled local block. Re-enrollment creates a new installation/key; never restore the old private key from backup. | OCDE-LOSS-10: revoke a replica, reconnect it to LAN, restart authority and replica, attempt stock writes and credential refresh. Rejection is recorded; local sales records are preserved for owner recovery. | Owner Operations + Android Security Engineer |
| AB-11 | **Admin API IDOR / cross-merchant metadata access** | Attacker guesses or obtains another merchant/store/device ID | Derive membership from session; load target record then authorize against its persisted merchant scope; compound merchant/store constraints; uniform denial; no caller-provided merchant ID as identity. | OCDE-IDOR-11: Owner X calls every merchant/store/device/invitation/approval/revocation/audit route with Y IDs. All reads/writes fail and produce no side effect. Also test PLATFORM_ADMIN access is separately audited. | Website Security Engineer |
| AB-12 | **Admin session theft / CSRF / brute force** | Phishing, shared browser, stolen session or XSS | Preserve Secure/HttpOnly/SameSite cookies, token hashing, exact Origin + CSRF for writes, expiry/revocation and login throttle. Add MFA and step-up authentication for approval, revocation and handover. Add CSP/frame protection and session lifecycle tests. | OCDE-ADMIN-12: wrong Origin, missing/wrong CSRF token, expired/revoked session, login brute force, login-CSRF, session fixation and attempted sensitive action without step-up. | Website Security Engineer + Control Plane Operator |
| AB-13 | **Malicious or compromised Owner / manager action** | Owner account can approve a rogue device or change authority; platform admin has cross-merchant reach | Owner approval is a trusted high-impact action, not cryptographic proof of benevolence. Require re-auth/MFA, explicit target/fingerprint/role confirmation, immutable before/after audit and notification. Managers must not approve or hand over authority. | OCDE-OWNER-13: manager attempts approve/revoke/handover; Owner handover without re-auth; tamper with audit; repeat or race two handovers. Denials and successful state changes are attributable. | Product Owner + Website Security Engineer |
| AB-14 | **Clock manipulation** — attacker moves device clock backward/forward to revive or expire messages | Local wall clock is not a trusted time source | Keep bounded message lifetime/skew as defense-in-depth, but rely on nonce, durable dedupe and authority sequence for replay resistance. Detect large clock drift and avoid accepting a future-issued command. | OCDE-CLOCK-14: move clock backward/forward, change timezone, suspend/resume and reboot; expired/replayed sequence never commits. | Android Domain Engineer + QA |
| AB-15 | **Local DB tampering / rooted device** | Attacker modifies Room rows, app process or backup | Do not claim local data is tamper-proof. Validate imported data; use append-only ledger and signed authority receipts; reconcile projections to ledger; flag impossible sequence/receipt state. Consider device integrity signals as risk signals, not absolute proof. | OCDE-DB-15: alter stock projection, delete/duplicate local events, restore an edited backup and patch identity metadata. Detect inconsistency or require explicit owner reconciliation; never silently overwrite canonical authority state. | Android Data Engineer + Security QA |
| AB-16 | **Challenge/API resource exhaustion** | Public device endpoints can be called repeatedly with known device IDs | Rate-limit challenge and credential endpoints; cap outstanding challenges per device; expire/delete old challenges; bound request sizes and response work; monitor abuse. | OCDE-RATE-16: burst invalid challenge, proof and credential requests across one and many devices. Service returns controlled 429/limits without unbounded D1 growth or cross-tenant data leakage. | Website Security Engineer |
| AB-17 | **D1 race / partial owner transition** | Concurrent approve, revoke or authority handover requests | Enforce all state transitions atomically. Affected-row mismatch must abort the transaction, not merely return 409 after other statements commit. Enforce unique authority and monotonic epoch at the database layer. | OCDE-ATOMIC-17: race two first-authority approvals and two handovers; inject a zero-row condition at each update. State must be exactly the old valid state or new valid state, never an intermediate combination. | Website Data Engineer + Security QA |
| AB-18 | **Issuer key or bootstrap secret compromise** | Secret appears in source, logs, build output or shared operator environment | Cloudflare secrets only; separate production/preview keys; least privilege; bootstrap secret one-use and promptly disabled; key IDs, rotation and emergency revocation documented. | OCDE-KEYOPS-18: scan repo/build/log artifacts; rotate issuer key; verify old key rejection after overlap window; repeat bootstrap after first admin creation. | Control Plane Operator + Security Owner |
| AB-19 | **Administrative audit evasion** | Failed/denied actions or before/after state are missing | Audit all approval/deny/revoke/handover/invite/credential changes and denials with actor, scope, subject, correlation ID, outcome and before/after state. Never log secrets or operational data. Restrict audit mutation/deletion. | OCDE-AUDIT-19: perform success, denied, race-conflict and failed transitions; verify complete audit event set and absence of secrets/stock/finance fields. | Website Security Engineer + QA |
| AB-20 | **Sensitive operational data leakage to control plane** | Future API/UI accidentally sends stock, transaction or finance records | Explicit endpoint/schema allowlist; contract tests reject forbidden fields and unknown properties; no relay, telemetry or analytics. | OCDE-MINIMIZE-20: submit transaction, customer, product, stock, QRIS, HPP and profit fields to every control endpoint; reject/ignore with no D1 persistence. Inspect D1 schema and logs. | Privacy Owner + Website Security Engineer |

## 7. Risk register and disposition

Risk levels are initial qualitative assessments. Current disposition distinguishes source-level controls from runtime proof.

| Risk | Severity | Current disposition | Required closure evidence |
|---|---|---|---|
| R-01 Cross-merchant pairing on a shared LAN | **Critical** | Not implemented at runtime; no Android LAN transport | AB-01, AB-05 and AB-06 pass on real devices/emulator network; signed merchant/store scoping is enforced on every frame |
| R-02 Forged identity / command | **Critical** | Foundation policy exists, but caller-side signature/credential verification and transport are absent | AB-02 and AB-06 pass; negative signature and tenant-scope tests |
| R-03 Replay / duplicate inventory mutation | **Critical** | Policy checks nonce shape/time only; no durable replay/inbox evidence | AB-04 and AB-07 pass under concurrency, process restart and retry |
| R-04 Stale authority / split brain | **Critical** | Epoch concept exists; complete handover, replica refresh and reconciliation are absent | AB-08 and AB-17 pass; old epoch is rejected by every peer |
| R-05 D1 partial state transition | **High** | Source-level concern in affected-row handling after batches | AB-17 demonstrates atomic old-or-new state under injected conflicts |
| R-06 Revocation not reaching offline peers | **High** | Website status changes exist; local revocation propagation is not implemented | AB-09 and AB-10 pass with offline/reconnect and credential-cache scenarios |
| R-07 Enrollment QR takeover | **High** | High-entropy hashed one-use invitation and owner approval exist; terminal fingerprint comparison is not evidenced | AB-03 passes, including concurrent claim and incorrect fingerprint |
| R-08 Owner/admin account compromise | **High** | Secure session and CSRF controls exist; MFA/step-up is not evidenced | AB-12 and AB-13 pass; MFA and sensitive-action re-auth enabled |
| R-09 API IDOR across merchants | **High** | Server membership checks exist in inspected owner routes; exhaustive endpoint tests absent | AB-11 passes against every owner API and resource type |
| R-10 Rooted/compromised terminal and local DB tampering | **High residual** | Keystore key is non-exportable by design, but hardware-backed attestation and runtime integrity are unproven | AB-15 passes as detection/reconciliation control; residual risk explicitly accepted by owner |
| R-11 Issuer/bootstrap secret compromise | **High** | Runbook describes secret storage; production provisioning and rotation are unverified | AB-18 passes; secret scan clean; production configuration owner signs evidence |
| R-12 Challenge endpoint abuse | **Medium** | No visible per-device/IP throttle in inspected Worker | AB-16 passes with bounded D1 growth |
| R-13 Audit trail gaps | **Medium** | Success audit exists but details are empty and failed/denied coverage is incomplete | AB-19 passes with complete event coverage |
| R-14 Website API/UI route mismatch | **Medium** | Admin page and inspected Worker route shape do not appear to match for device listing | Contract test proves the documented UI path works and enforces owner scope |
| R-15 Control-plane data minimization drift | **High** | Current schema is metadata-only by design; future schema/API drift remains possible | AB-20 and schema allowlist checks pass |
| R-16 Unencrypted/local backup exposure | **Medium** | Website README describes JSON backup as not encrypted by the app | Clear user disclosure, backup-handling guidance and no automatic upload |

### 7.1 Immediate security blockers before production enrollment

Do not enable owner enrollment or local multi-terminal writes in production until all of the following are true:

- D1 production database, binding, issuer secret, session/bootstrap secrets and administrator bootstrap have been provisioned and independently verified.
- Android and Worker use reviewed, identical signature/canonicalization test vectors. Android verifies issuer, key ID, signature, issuer/subject, audience, device key binding, merchant/store, role, epoch, protocol version and expiry.
- Owner approval is bound to the public-key fingerprint shown by the physical terminal; QR possession alone is insufficient.
- LAN listener and client authenticate each other. Discovery never authorizes.
- Replay/idempotency, authority sequence, ledger and replica projection are durable and transactionally enforced.
- Approval, revocation and authority handover are atomic. Every stale peer fails closed; revocation and handover propagation behavior is documented for offline stores.
- All High/Critical abuse tests are implemented, executed and attached as CI evidence.
- Privacy disclosure is updated to describe transmission of minimal administrative metadata; it must not say that no information is ever transmitted.

## 8. Required protocol and operational controls

### 8.1 Enrollment

1. Owner authenticates to the website and selects a specific merchant, store and role.
2. Website generates a high-entropy, one-time, short-lived invitation and stores only its hash.
3. Android creates a per-installation Keystore key pair. Only public key material and non-secret enrollment metadata leave the device.
4. Device claims the invitation and remains PENDING_APPROVAL. Pending devices cannot enter the trusted LAN peer set or mutate stock.
5. The device displays a human-verifiable short fingerprint/authentication string. The owner compares it with the website's pending-device record in person or over a separately authenticated channel.
6. Owner explicitly approves the matching key and role. Only then may the issuer create a signed credential.
7. Android validates the credential against a pinned issuer public key and strict claim schema before persisting enrollment state.
8. A device is assigned exactly one merchant/store. Reassignment requires revoke + fresh enrollment.

### 8.2 LAN discovery and authenticated channel

- Advertisements contain only non-secret locator metadata and protocol version. Do not advertise invitation tokens, private identifiers beyond what is operationally required, credentials or business data.
- Treat every mDNS/NSD record, hostname, address, port, service name and peer-provided label as attacker-controlled.
- Establish an authenticated encrypted channel before exchanging stock/catalog messages. Prefer mutually authenticated TLS using device-bound peer identities; where Android platform constraints require an application-layer handshake, it must be separately reviewed and prove possession of the same pinned key.
- Bind the channel transcript to protocol version, merchant ID, store ID, sender/receiver device IDs, roles and authority epoch. Reject downgrade, unknown critical fields and protocol ambiguity.
- Apply strict frame-size, nesting, string-length and collection limits. Do not deserialize arbitrary classes or accept unknown command types.

### 8.3 Stock command envelope

Every stock-changing envelope must include, at minimum:

- Protocol/schema version and domain-separation context.
- Message ID, event ID and durable idempotency key.
- Merchant ID, store ID, sender device ID, receiver authority device ID.
- Sender role, approved device credential/key ID and authority epoch.
- Command type and only the inventory fields needed for the operation.
- Issued/expiry metadata and a cryptographically random nonce.
- Canonical payload hash and device signature.

The authority must authenticate the channel, verify the device key signature and credential, compare all scope/role/epoch values, verify time bounds, check durable replay/idempotency state, validate business invariants, then atomically commit the stock ledger, stock projection, inbox receipt and authority sequence. No partial mutation is allowed.

A retry with the same idempotency key returns the original canonical receipt. A duplicate or expired command never causes a second stock movement. A replica projection is never accepted as canonical solely because it came from a LAN peer.

### 8.4 Revocation, handover and offline behavior

- Website revocation stops future credential issuance and records owner intent, but cannot instantly notify a fully offline LAN. The product must state this limitation.
- For a connected store, distribute a signed revocation/update event to the current authority and require a durable acknowledgement before claiming the local store has enforced it.
- For an offline store, mark revocation as **control-plane pending local enforcement**. Require a controlled owner-assisted local revocation or authority recovery when connectivity returns. Do not present remote revocation as instantaneous.
- Handover is a single owner-approved state transition. It increments the epoch, fences the prior authority, defines how every replica receives the new assignment and invalidates stale credentials/trust. If peers are unavailable, the store must not silently operate with conflicting authorities.
- If the authority is unavailable, do not elect a replica automatically. Continue only the explicitly defined local/degraded behavior, show stock freshness and preserve pending movements for reconciliation.

## 9. Rooted and compromised-device residual risks

Cryptography reduces impersonation and network tampering; it cannot fully restore trust in a compromised endpoint.

- Root access, runtime instrumentation, a patched APK or a compromised Android OS can read app-private Room data, alter local projections, inspect process memory, call application APIs and potentially invoke a Keystore private key even when the key is non-exportable.
- Keystore hardware backing varies by device. The current source does not verify StrongBox/TEE backing or key attestation. Do not claim hardware isolation for every supported handset.
- A compromised Inventory Authority can lie about its local database or issue validly signed but malicious stock receipts. Signatures prove which key produced a message, not that the business event is truthful.
- A thief holding an unlocked approved device may operate as that device until local controls/revocation take effect.
- A malicious or compromised Owner can approve a rogue device, revoke a legitimate terminal or deliberately hand over authority. The owner is an administrative trust principal; MFA, step-up confirmation, audit and notifications limit but do not eliminate this risk.
- Physical access, OS vulnerabilities, malicious keyboard/accessibility services, screen capture and user-shared backups remain endpoint risks.
- Local backup files must be treated as unencrypted sensitive data unless encryption is implemented and independently verified.

Residual risk is accepted only through an explicit owner/product security decision. Never describe the system as tamper-proof or guarantee no inventory fraud on rooted devices.

## 10. Security acceptance criteria and ownership

Phase 02 exit requires every High/Critical scenario to have a defined prevention/detection test and an accountable owner. The following are mandatory release gates for the later implementation and release phases.

| Acceptance ID | Pass condition | Evidence required | Accountable owner |
|---|---|---|---|
| SEC-01 Tenant isolation | X and Y cannot pair or exchange any trusted frame on the same Wi-Fi | AB-01, AB-05 and AB-06 pass on real devices/emulator network; signed merchant/store scoping is enforced on every frame | Android Security Engineer |
| SEC-02 Cryptographic identity | Copied IDs cannot impersonate a device; private key never leaves Keystore | AB-02, key lifecycle tests and Android/Worker golden vectors | Android Security Engineer |
| SEC-03 Owner-bound enrollment | Stolen, expired or replayed QR cannot auto-enroll; owner approves the verified key | AB-03 and owner-flow API/UI test | Website Security Engineer |
| SEC-04 Authenticated LAN | Spoofed NSD/mDNS endpoints and MITM cannot receive or inject trusted data | AB-05 network integration test on shared LAN | Android Network Engineer |
| SEC-05 Signed authorization | Any altered field, signature, scope, role, target or epoch is rejected | AB-06 unit/property/integration tests | Android Security Engineer |
| SEC-06 Exactly-once stock effect | Concurrent duplicate/retry produces one canonical ledger event and one receipt identity | AB-04 and AB-07 concurrency tests | Android Data Engineer |
| SEC-07 Single authority | Old epoch cannot commit after handover; partial transitions are impossible | AB-08 and AB-17 D1/Room concurrency tests | Android Architecture Owner + Website Data Engineer |
| SEC-08 Effective revocation | Revoked peer cannot issue or renew credentials; local enforcement is acknowledged or visibly pending | AB-09 and AB-10 offline/reconnect test | Owner Operations + Security Engineer |
| SEC-09 Server-side authorization | Cross-merchant IDOR and role escalation fail on every API path | AB-11 API integration suite | Website Security Engineer |
| SEC-10 Admin hardening | MFA/step-up, session/CSRF/Origin, expiry, revocation and rate limits are effective | AB-12 and AB-13 security test report | Control Plane Operator |
| SEC-11 Tamper detection | Local DB/backup inconsistency is detected and not silently treated as canonical | AB-15 restore/tamper test | Android Data Engineer |
| SEC-12 Abuse resistance | Public challenge/credential endpoints are throttled and bounded | AB-16 load/abuse test | Website Security Engineer |
| SEC-13 Secret lifecycle | No secret in repository/artifacts/logs; rotation and bootstrap shutdown are verified | AB-18 secret scan and operational evidence | Control Plane Operator |
| SEC-14 Audit completeness | Admin success, denial, failure and handover transitions are attributable; no secrets/business data in audit | AB-19 audit tests | Website Security Engineer |
| SEC-15 Data minimization | D1/API persist only approved metadata; operational payloads are rejected | AB-20 contract/schema tests | Privacy Owner |
| SEC-16 Production readiness | Real D1 binding, secrets, HTTPS deployment, backup/recovery and owner bootstrap are verified | Signed provisioning record and deployed API smoke/security test | Control Plane Operator |

**Test execution rule:** a test specification in this document is not a passing test. Each future phase must report exact commands, CI run links, environment, result and evidence. Any High/Critical failure blocks production enablement.

## 11. Phase 02 disposition

- Threat model, assets, classifications, trust boundaries, threat scenarios, risk-ranked mitigations, abuse-case tests, owners and acceptance criteria are defined.
- No application code, Android manifest, Room schema, D1 migration, website route or production configuration is changed by Phase 02.
- Existing CI success on the inspected Android and website merge commits is recorded only as baseline CI evidence. No Phase 02 abuse-case test was executed during this documentation-only phase.
- High/Critical risks remain implementation and production-enablement blockers. They are not silently treated as mitigated by the presence of a design or a green general CI run.

### Phase gate

**Phase 02 status:** PASS WITH NON-BLOCKING WARNINGS — the threat-model deliverable and exit criteria are complete.  
**Phase 03 permitted:** YES, for the next isolated implementation phase only.  
**Production enrollment / multi-terminal stock writes permitted:** NO, until all applicable High/Critical acceptance criteria above pass.

## 12. Mandatory execution report

\`\`\`text
BERKAH POS OCDE — PHASE 02 REPORT
Phase: 02 — Threat Model And Security Boundaries
Status: PASS WITH NON-BLOCKING WARNINGS
Repositories/branches/commits inspected:
- berkah-pos/btp: main @ 28f4d144d29e6f7b53ae84794cc161ab8ac07d57
- berkah-pos/Berkahtigaputeri: main @ 6ff19fdf8e4e6cf4ea9a1f7f0f955a49d620f31a
Files changed:
- docs/OCDE/THREAT_MODEL_AND_SECURITY_BOUNDARIES.md (documentation only)
Implementation completed:
- Assets and data classifications
- Trust-boundary diagram
- 20 abuse cases with prevention/detection tests and accountable owners
- Risk register and security acceptance criteria
Tests executed (exact commands):
- None in Phase 02; this phase is documentation-only and does not modify executable code.
Actual results:
- Android CI on the inspected merge commit: success
- Website CI on the inspected merge commit: success
- OCDE abuse-case tests: specified, not yet implemented/executed
Security/privacy review:
- Website control plane is metadata-only by current schema/design; operational business data remains local by requirement.
- High/Critical implementation gaps are listed and block production enablement.
Migration/compatibility notes:
- No Room or D1 migration changes.
Known limitations/blockers:
- Android OCDE persistence, enrollment integration, LAN transport, transactional inbox/outbox and complete signature verification are not yet implemented.
- D1/secrets/admin bootstrap and deployed security integration tests remain unverified.
- Atomic approval/handover, credential revocation propagation, challenge replay and API/UI route contract require follow-up.
Phase 03 permitted: YES — implementation only; production activation remains blocked.
\`\`\`
