# Phase 08 Addendum — LAN Revocation Distribution and Durable Room Replay

**Branch:** `feat/ocde-phase-08-lan-revocation-room-replay`  
**Base:** `main` (PR #67 is not yet stacked on the open Part 08.1/08.2 branches)  
**Database:** Room v6 → v7 (additive)

## Scope

This addendum completes the two Phase 08 gaps: same-store issuer-signed trust/revocation snapshot delivery over the local network, and durable replay/idempotency state in Room.

Prompt 16 adds an append-only inventory movement ledger to each terminal's local Room database. The existing Phase 08 LAN wire handler still distributes signed trust snapshots only; ledger events are persisted locally and are not yet sent between terminals. Inventory command transport and replication remain later implementation stages. Operational inventory data is not sent to the website or cloud control plane.

## LAN transport

- A foreground-only coordinator starts with the production POS lifecycle and stops on `ON_STOP`. Demo mode never advertises a terminal or opens the LAN listener.
- Android NSD/DNS-SD advertises a non-sensitive service type and protocol purpose. DNS-SD is only a locator; service names, addresses, ports, and TXT attributes never establish trust.
- Devices use mutually authenticated TLS 1.2/1.3. Both sides present the enrolled P-256 Android Keystore certificate. The peer certificate SPKI SHA-256 fingerprint must match a device entry in the same-store issuer-signed trust snapshot.
- TLS transport pinning has a bounded 24-hour monotonic anchor so a terminal whose five-minute command trust lease is stale can still receive a new revocation snapshot. This transport-only pin does not authorize stock commands.
- The transport-only roster pin deliberately accepts a previously enrolled `APPROVED`, `SUSPENDED`, or `REVOKED` peer for the purpose of receiving trust refreshes. The message policy still allows a snapshot relay only from the previous Inventory Authority or an explicitly issuer-approved successor during authority handover. Revoked/suspended peers cannot become a trusted command sender.
- The sender is the issuer-confirmed Inventory Authority. Before each broadcast, Android verifies the sender's currently cached issuer credential against the fresh snapshot, including exact merchant/store/device/installation, P-256 key fingerprint, INVENTORY_AUTHORITY role, current authority epoch and `ACCEPT_STOCK_COMMANDS` capability. A roster-only identity or expired/missing credential may still receive a trust refresh over its bounded transport pin but cannot relay. It sends a bounded length-prefixed JSON frame containing protocol version, scope, sender/recipient identity, sender fingerprint, authority ID/epoch, sequence, nonce, snapshot JTI/idempotency key, payload hash, expiry and the signed JWS.
- Frames are limited to 64 KiB. Connection, accept and read operations are time-bounded; inbound concurrent TLS sessions are capped. On supported older Android releases, the Wi-Fi multicast lock is acquired only for the foreground NSD lifecycle and released on stop.
- An ACK is emitted only after Room commits the trust snapshot, inbox receipt and sequence cursor in one transaction. An ACK-loss retry returns the original stored result.
- Every LAN trust message carries a complete issuer-signed roster snapshot, not a delta. On startup, foreground restart, newly discovered peer, reconnect, or the one-minute foreground poll, the Authority sends its latest complete snapshot. A replica may advance from version N to any higher signed version only after independently verifying the entire outer JWS and every nested revocation statement; it never applies a partial sequence or infers missing versions as clean. A lower high-watermark or lower authority epoch is rejected. A missing/unknown issuer key or bad signature rejects the whole snapshot and leaves the prior cache unchanged (there is no remote-key fallback).
- Same-store authority handover is supported only when the issuer-signed incoming snapshot explicitly advances the authority epoch and promotes the pre-approved successor. There is no peer auto-election.

## Canonical signed revocation and offline cache (Part 08.3)

The control plane emits a separately signed compact JWS for each currently suspended or revoked terminal and embeds those original statements in the issuer-signed trust snapshot as `revocation_statements[]`. The Inventory Authority transports the complete outer snapshot JWS unchanged; it has no signing path and cannot edit a statement. Each nested statement uses `typ=ocde-revocation-statement+jwt`, the issuer-controlled `kid`, and the `berkah-pos-revocation-statement` audience.

A statement binds issuer, statement/audit ID, merchant/store, target device and installation, credential serial, public-key SHA-256 fingerprint, `SUSPENDED` or `REVOKED` state, fixed Owner reason code, monotonic revocation version, current authority epoch, original credential authority epoch, issue time and effective time. The fixed reasons are `OWNER_SUSPENDED_TERMINAL` and `OWNER_REVOKED_TERMINAL`; caller-provided reason text is not accepted. The statement is permanent (no independent expiry); the enclosing trust snapshot has a short issuer validity lease.

The store's existing `trust_version` counter is the monotonic authorization/revocation high-watermark. The signed snapshot explicitly carries `revocation_version` and requires equality with `trust_version`; each statement carries the version captured by the Owner lifecycle event and cannot exceed the outer high-watermark. This reuses the existing D1 trust-version trigger and avoids a second counter that could diverge.

Room v7 persists the complete original outer JWS, including the nested statements and signed issuer key ID, together with merchant/store scope, trust/revocation high-watermark, authority epoch, issuer issue/not-before/expiry times, and monotonic elapsed-realtime receipt. No destructive migration or plaintext revocation-only cache is used. Freshness is derived from the monotonic receipt and signed lease: no receipt is `UNKNOWN`, age beyond the five-minute threshold is `STALE`, issuer expiry is `EXPIRED`, otherwise it is `FRESH`. Clock reset and not-yet-valid state remain explicit fail-closed conditions. High-risk commands require a fresh cache and independently match the credential's serial, key fingerprint, role, store and authority epoch against the verified roster; a signed revoked/suspended entry remains in the durable JWS while offline.

Android verifies every nested statement signature and pinned `kid` before Room persistence, then validates one-to-one correspondence with each inactive roster entry. Duplicate statement IDs/devices, wrong issuer/key/scope, mismatched serial or fingerprint, unsupported reason/status, impossible epoch, malformed timing, and version rollback are rejected. A missing, stale, expired or unknown cache cannot authorize privileged writes. An approved peer may relay only the original issuer JWS using the current same-store authority/handover rules already enforced by the relay policy.

## Room v7

Migration `MIGRATION_6_7` is additive. It creates:

| Table | Purpose |
|---|---|
| `device_trust_snapshots` | Last issuer-signed snapshot and monotonic receipt per merchant/store |
| `device_command_sequences` | Outbound/inbound monotonic sequence cursor per device pair and authority epoch |
| `device_command_inbox` | Durable message, nonce, sequence, idempotency hash and original result receipt |

The inbox adds unique indexes for sender/recipient/epoch/sequence, sender/idempotency key, sender/nonce, and server-anchored envelope expiry. Sequence cursor rows survive inbox cleanup and database restart. Inbox result receipts are retained for 90 days after the signed envelope's server-anchored `expiresAtEpochSeconds`. Local `receivedAtEpochMillis` is audit metadata only and is not used for security retention, so wall-clock changes cannot prematurely prune deduplication receipts. Message expiry controls first delivery, not the lifetime of a previously committed idempotency result.

## Phase 08.4 verification note — generated Room schema

The current source/migration now includes `senderCredentialSerial` on `device_command_inbox` so a replay receipt binds the authenticated peer's current issuer credential serial. The checked-in Room v7 JSON was generated before that source change and does **not** yet contain this column. Do not hand-edit the schema JSON or treat this branch as mergeable: the PR's hosted KSP export job must regenerate the authentic v7 schema/identity hash from the final source head, and the migration test plus complete Room instrumentation must pass against that exact generated schema.

## Durable replay semantics

1. Validate merchant/store, sender/installation, sender key fingerprint and credential serial against the issuer-signed roster, recipient Inventory Authority, authority epoch, typed stock-command message/capability, sequence, nonce, idempotency key, payload SHA-256 and expiry. Derive trusted server time from the Room-persisted issuer time plus Android elapsedRealtime; wall-clock changes do not extend a message lease.
2. Look up the globally unique message ID and the scoped idempotency receipt before invoking the callback. An exact retry returns its stored result; reusing a message ID with changed envelope metadata/payload is a message-ID conflict; changing payload under one idempotency key is an idempotency conflict.
3. Reject a reused nonce or a sequence that is not greater than the durable per-peer cursor.
4. Run the typed command application callback and write its result receipt plus sequence cursor in the same Room transaction. The callback is restricted to writes on that same Room database; a uniqueness conflict throws out of the transaction so its Room writes roll back.
5. Send the transport ACK only after the transaction returns.

The trust-snapshot LAN message uses this durable inbox directly and persists the authenticated sender's credential serial in its receipt. The generic `acceptIncomingCommand` API requires a current Room-persisted, fresh trust snapshot and a typed `StockCommandType` message from an approved POS_REPLICA. The current LAN wire transport intentionally handles `TRUST_SNAPSHOT` only; a stock-command network envelope/parser and its domain-specific canonical Room application handler still need to be introduced together before claiming inventory command replication end to end.

## Android compatibility and lifecycle

- The existing target SDK remains 36; no target SDK upgrade is made in this addendum.
- New P-256 terminal keys authorize both `SHA-256` (application ES256) and `DIGEST_NONE` (raw ECDSA operation requested by Android TLS after the TLS stack computes its digest). The Android Keystore private key remains non-exportable. Existing aliases created before this key profile change are not modified or silently recreated; they require the existing Owner-approved key rotation/re-enrollment lifecycle before they can be used for mTLS. Verify that lifecycle on physical devices before LAN rollout.
- For target SDK 36, local network access remains available under the existing `INTERNET` permission. Android 17/API 37+ requires a separate local-network permission strategy if/when target SDK is raised.
- DNS-SD multicast reception on Android 12 and Android 13 before T-extension 7 uses a scoped foreground multicast lock. Newer supported extension levels rely on system-managed foreground multicast reception.
- The coordinator selects a Wi-Fi network with an IPv4 link address, binds the listener to that address, and uses that same network's socket factory for outbound peer connections.
- Wall-clock time is used only for Room audit timestamps. Trust freshness and relay-anchor ageing use `SystemClock.elapsedRealtime()`; a reboot resets the monotonic anchor and fails closed until a new HTTPS issuer snapshot is obtained.

## Verification added

- Room v6→v7 migration assertions verify the new tables and unique indexes while existing POS rows remain intact.
- Room instrumentation covers durable snapshot/inbox/sequence persistence across a database close/reopen, duplicate ACK after ACK loss, idempotent command retry, nonce replay, sequence replay, and changed-payload idempotency conflict.
- Android instrumentation covers real Android Keystore P-256 mutual-TLS handshake between enrolled identities and rejects an unregistered peer certificate.
- Unit tests cover same-store Authority relay, Owner-authorized authority handover, status-revocation transport reachability, and the separation between the 24-hour trust-refresh transport anchor and five-minute high-risk authorization lease.

## Issuer interoperability dependency

The Android receiver requires a JWS with header type `ocde-trust-snapshot+jwt`, audience `berkah-pos-trust-snapshot`, issuer `https://berkahtigaputeri.co.id`, a `jti` snapshot ID, monotonic `trust_version` and `authority_epoch`, requester/challenge binding, and a bounded `devices[]` roster.

The matching website implementation is tracked separately in `berkah-pos/Berkahtigaputeri` PR #41, branch `feat/ocde-phase-08-device-credential-lifecycle`. That PR adds the signed trust snapshot builder and includes `trustSnapshotJws` in enrollment status and credential responses. It is still open and has not been merged to website `main` at the time of this addendum. Website `main` currently returns the basic enrollment status without the signed snapshot JWS required by this Android transport.

Therefore this Android branch is not independently deployable. Before end-to-end Preview verification or release, the website PR must be reviewed/merged, D1 migration `0005_ocde_credential_lifecycle.sql` applied in the intended non-production environment, the same issuer key ID/public JWK pinned in Android Preview build configuration, and the matching private JWK configured only in the Pages environment. No production binding, secret, D1 database or deployment is modified here.

A Preview acceptance test must:
1. Enroll two devices in the same merchant/store and verify the issuer-signed snapshot claims against the pinned public JWK.
2. Revoke or suspend one replica using the Owner control plane and obtain a newer signed `trust_version`.
3. Deliver that snapshot over LAN to the revoked/suspended device, verify the JWS and Room commit, and prove the terminal can no longer authorize a high-risk stock command.
4. Verify another merchant's key, a forged JWS, an old authority epoch and a rollback trust version are rejected.

## Verification boundaries

The emulator TLS loopback test proves the Android Keystore mutual-TLS handshake and SPKI roster pinning, including rejection of an unregistered key. It does not prove NSD discovery across two physical Android devices, router multicast behavior, AP/client isolation, or a real Wi-Fi outage/reconnect matrix. Those remain explicit physical-device checks.

Room replay coverage here applies to trust-snapshot delivery and a generic typed-command transaction callback. It does not implement the Phase 17 transactional stock outbox, canonical inventory ledger, reservation/commit saga, replica projection catch-up, or Phase 18 sequence allocation in the same transaction as a stock ledger event. Do not claim full multi-terminal stock replication from this Phase 08 continuation.

## Deployment gate

No production migration is applied and no production key or merchant data is touched by this branch. CI, Cloudflare D1 migration, Preview issuer configuration, and physical multi-terminal testing must all pass before the extension is merged. Room schema v7 JSON must be generated by Room KSP in CI; it must not be fabricated manually.


**Device-key fingerprint encoding:** `device_key_sha256` in credentials, trust-roster entries, revocation statements and TLS peer-certificate comparisons is the lowercase 64-character hexadecimal SHA-256 digest of the DER-encoded public-key SPKI. Base64URL is retained for binary JWS/SPKI material and challenge-nonce hashes; it is not the device-key fingerprint representation.


## Conflict reconciliation with Android main — 7 December 2026

- Android main commit `50630960f839c54c861747505c8be64259eaefa9` is now included as the second parent of the PR branch merge commit; strict credential JWS validation, duplicate-JSON rejection, the `DeviceCredentialVerifier` boundary and Phase 08.1 profile documentation are retained.
- The same verifier also retains Part 08.3's nested signed-revocation-statement validation and `DeviceTrustPolicy` roster binding.
- Device-key SPKI SHA-256 fingerprints are unified to the Phase 08.1 contract: lowercase 64-character hexadecimal in credentials, trust-roster entries, revocation statements and TLS peer checks. Base64URL remains for encoded binary material and nonce hashes.
- PR #67 remains unmerged. Mergeability is not a substitute for fresh Android CI, authentic Room v7 KSP schema export, Room instrumentation, deployed signer/D1 readiness, or physical-terminal tests.
