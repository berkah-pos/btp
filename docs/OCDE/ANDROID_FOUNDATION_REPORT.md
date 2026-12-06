# Android OCDE Foundation — Implementation Report

**Branch:** `feat/owner-controlled-multi-terminal-ocde`  
**Status:** Foundation code only; not yet enabled in the application.

## Added

- Opaque merchant/store/device/installation identity value types.
- Terminal role, enrollment and synchronization state vocabulary.
- Pure, deterministic Inventory Authority command authorization policy.
- Minimal inventory movement intent containing stock-only fields.
- Android Keystore P-256 signing key manager; private key remains non-exportable.
- Unit tests for same-store acceptance, merchant/store isolation, revoked device rejection, replica role, authority target/epoch fencing, time window and nonce checks.

## Deliberately not claimed

This commit does not yet provide Room persistence, owner enrollment API/UI, device certificate issuance, LAN discovery/transport, transactional outbox/inbox, stock reservation/commit integration, website owner admin APIs, or full multi-terminal runtime behavior. These remain subsequent implementation gates.

## Security boundary

The policy is not authentication by itself. A future LAN receiver must verify TLS/device proof and the signed message before calling the policy. No business data is sent to the website. No new network permission or runtime behavior is introduced by this foundation commit.
