# Prompt 17 implementation report — Transactional Outbox and Inbox

**Repository:** `berkah-pos/btp` (Android only)  
**Branch:** `feat/ocde-prompt-17-transactional-outbox`  
**Base:** Prompt 16 branch `feat/ocde-prompts-16-23-inventory-sync`

## Implemented

- Room v9 migration adds `inventory_event_outbox` and the retained `requestPayload` field on `device_command_inbox`. The migration is additive and leaves existing POS, ledger, trust, replay and backup rows intact.
- Replica stock movements enqueue their minimal inventory-only payload in the same Room transaction as the product stock change and immutable ledger event. The payload includes event ID, stable product sync ID/name/SKU snapshot, movement type, signed whole-unit quantity delta and occurred time; it excludes transaction headers, receipts, payment, customer and financial data.
- Each outbound event has a stable message ID, sequence, nonce, idempotency key, authority scope and payload hash. An outbox row remains until an authenticated ACK is validated and its result is persisted.
- The receiver uses the existing mutually authenticated same-store TLS transport and issuer-signed trust roster. It persists the original bounded request payload, replay/deduplication receipt, sequence cursor and deterministic result in one Room transaction before emitting ACK.
- A duplicate with the same scope, sender credential, idempotency key and payload hash returns the original stored result without invoking the handler again. A retry may extend only the envelope expiry; message identity and payload remain stable.
- Foreground delivery uses persistent leases, ordered per-authority sequence processing and exponential retry capped at 15 minutes. An expired in-flight lease becomes eligible after process death or reboot. No WorkManager, background LAN service or cloud relay was added.

## Deliberate stage boundary

The authority durably records an accepted inventory event as `INVENTORY_EVENT_STORED`; it does not apply the event to canonical stock. Stock reservation/commit and replica projection semantics belong to the following OCDE stages and are not silently introduced here. Authority-originated catalog/stock projection broadcast is also not added by this prompt.

## Verification

- Android CI and Room emulator instrumentation are triggered by the stacked draft PR. Authentic Room v9 KSP schema export is guarded by the workflow and is not hand-authored.
- Instrumentation coverage was added for atomic ledger/outbox rollback, outbox persistence after database reopen, retry/backoff, expired-lease reclaim after simulated process death, sequence-order blocking and the 15-minute backoff cap.
- Replay instrumentation verifies the original request payload survives database reopen and a renewed-expiry duplicate returns the stored result without rerunning the handler.
- Physical multi-terminal Wi-Fi testing, power-loss hardware testing and manual UI sync are not claimed by repository instrumentation.

## Architecture and operations

- Only Android source and Android CI/schema documentation are changed. Website source, Cloudflare configuration, repository settings, secrets, runner class, artifact retention and production deployment are unchanged.
- Operational inventory data remains local to each installation and moves only over the store LAN.
- The website remains an owner/device-enrollment control plane. No inventory, sale, customer or financial payload is sent to the website.
