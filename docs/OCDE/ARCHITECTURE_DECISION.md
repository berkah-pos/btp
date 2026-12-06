# BERKAH POS — Owner-Controlled Device Enrollment (OCDE)
**Status:** Owner-authorized architecture baseline. **Date:** 6 December 2026.

## Decision

Implement an offline-first multi-terminal system using one common APK. Each installation has its own app-private Room/SQLite database. Approved terminals belonging to the same store exchange authenticated inventory messages only over the store's local Wi-Fi. Website login is the owner control plane for merchant/store metadata, enrollment, explicit approval, authority designation/handover, credential refresh and revocation. It is not an operational data server.

## Example groups

- Merchant X / Bandung: X-A is the owner-designated Inventory Authority; X-B and X-C are independent Room replicas.
- Merchant Y / Bekasi: Y-A is the authority; Y-B is an independent Room replica.
- Each device has a different database file, device key, installation identity and trust bundle. X and Y cannot pair, read or write each other's data even if placed on the same LAN.

## Identity and control plane

Use opaque merchantId, storeId, deviceId, installationId, eventId, authorityDeviceId and monotonic authorityEpoch. Terminal labels A/B/C are presentation-only. Never use IMEI, MAC, IP, SSID or device model as security identity. Android Keystore holds non-exportable per-installation private keys. Owner enrollment uses a short-lived, single-use invitation token scoped to merchant/store/role; device claims with public key; owner explicitly approves; only then is a signed device credential issued.

Cloudflare Pages Functions + D1 is the preferred implementation candidate. D1 stores only owner/admin sessions, merchant/store registry, memberships, device public keys and credential metadata, invitation hashes, authority assignment, revocation and administrative audit. No sales, stock, product, purchase, customer, cost or profit data belongs centrally. Actual D1 database creation, bindings and secrets require owner-controlled Cloudflare provisioning and must not be reported complete until verified.

## Local data plane and stock model

One ordinary Android terminal is explicitly selected as Inventory Authority. It runs the same APK, holds its own Room DB and coordinates canonical stock changes. No auto-election or dedicated shop server. Replicas hold their own DB and a read-only projection of authority stock. Connected replica sales use a reserve → local Room checkout → commit/cancel saga with idempotency. Authority assigns monotonic sequence numbers and appends immutable stock events atomically with balance updates.

When LAN is unavailable, all terminals retain local POS behavior. Replicas queue stock movements as pending and show stale-stock state. On reconnect, events are reconciled; oversell conflicts are explicit and auditable. No sale is deleted, no event silently overwritten, and no strict no-oversell guarantee is claimed during partitions.

## Network and platform

Use Android NSD/mDNS for discovery only; discovery is not authorization. Use TLS/mTLS or reviewed signed challenge protocol, bounded message frames, merchant/store/device/role/epoch checks, replay protection and idempotency. No cloud relay or operational upload. Current targetSdk is 36 and remains unchanged. Document future Android 17/API 37 ACCESS_LOCAL_NETWORK runtime permissions for a later target SDK bump.

## Non-goals

No shared SQLite, shared merchant operational database, dedicated merchant server, remote transaction dashboard, cloud inventory, remote screen/camera/checkout control, Firebase, analytics, telemetry, remote AI, Hilt or Dagger.

## Acceptance invariants

1. Same APK works as authority or replica.
2. Every installation keeps its own independent Room database.
3. Only explicitly approved devices join a store.
4. X and Y are cryptographically and logically isolated.
5. Exactly one authority exists per store/epoch; handover is owner-approved.
6. LAN messages are authenticated, encrypted, bounded, versioned and idempotent.
7. Existing checkout/QRIS/HPP/profit/backup semantics remain correct.
8. Offline sales persist; pending movements and conflicts remain visible.
9. Website stores administrative metadata only.
10. No browser automation; work is branch + PR + verified CI.
