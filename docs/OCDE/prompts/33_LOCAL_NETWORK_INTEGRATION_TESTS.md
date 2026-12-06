# Prompt 33 — Local Network Integration Tests

**Project:** BERKAH POS OCDE  
**Stage:** 33 / 35  
**Repositories:** `berkah-pos/btp` and `berkah-pos/Berkahtigaputeri`

## Mission
Verify real Android LAN behavior without browser automation.

## Required work
Add instrumentation/loopback tests for NSD lifecycle, secure socket handshake, mutual authentication, request timeouts, disconnect, retry, authority restart, message ordering, deduplication and catch-up. Include manual physical-device matrix for router isolation and actual hardware.

## Immutable project constraints
- Repositories: `berkah-pos/btp` Android and `berkah-pos/Berkahtigaputeri` website.
- Read each repository's complete `AGENTS.md`, README, architecture docs and relevant CI before editing.
- Work only on dedicated feature branches and submit PRs. Never write to `main`, force-push, merge unreviewed code, deploy production or change repository/Cloudflare settings without separate authorization.
- No browser automation, Playwright, Puppeteer, Selenium, headless browser, computer-use or delegated browser control. Use GitHub APIs and normal build/test/CLI verification.
- Preserve Kotlin, Compose, Material 3, MVVM, Repository Pattern, Coroutines/Flow, Room, DataStore and manual AppContainer. No Hilt/Dagger, Firebase, analytics, telemetry or remote AI.
- Every installation owns an independent Room database. The website is a control plane for owner authentication and device enrollment only; it must never store transactions, stock quantities, products, customer data, purchases, adjustments, expenses, HPP or profit reports.
- Operational synchronization occurs only over the store's local Wi-Fi. No cloud relay or merchant server. Every merchant/store has a distinct cryptographic trust group.
- One ordinary Android terminal per store is explicitly selected by the owner as Inventory Authority. No automatic election. Other terminals are replicas with their own database and read-only stock projections.
- Connected replica checkout uses a reservation/commit saga. During LAN outage, local POS remains usable and stock movement is marked pending; possible oversell must be reconciled explicitly, never hidden.
- Preserve all existing checkout, QRIS, costing, returns, Profit Intelligence, backup compatibility, signing, dependency verification, CI and 16 KiB checks unless a tested and documented change is essential.
- Current targetSdk is 36. Do not raise it in this feature. Document Android 17/API 37 ACCESS_LOCAL_NETWORK runtime handling for a future target-SDK change.


## Validation
Create test identities for X-A/X-B/X-C and Y-A/Y-B, deliberately attempt cross-merchant connection on same LAN and prove denial. Test internet-off/LAN-on, LAN-off/internet-on and both-off.

## Completion gate
Report only actual emulator/physical-device tests. Do not claim physical field validation without evidence.

## Report
List exact paths changed, migration/protocol/API impact, commands and tests actually run, GitHub workflow run IDs/URLs, CI results, unresolved risks, manual Cloudflare configuration still required, and next safe stage. Do not state that a task is complete unless its acceptance gate is proven. Do not use browser automation.
