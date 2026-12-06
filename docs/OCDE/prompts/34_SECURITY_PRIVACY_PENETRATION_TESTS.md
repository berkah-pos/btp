# Prompt 34 — Security and Privacy Verification

**Project:** BERKAH POS OCDE  
**Stage:** 34 / 35  
**Repositories:** `berkah-pos/btp` and `berkah-pos/Berkahtigaputeri`

## Mission
Audit the completed OCDE boundary before any release candidate.

## Required work
Attack enrollment token replay, forged/expired certificate, stolen session, cross-merchant IDOR, replayed stock command, unauthorized role, old authority epoch, oversized frame and stale trust bundle. Inspect logs/backups for private keys/secrets. Verify no operational D1 endpoints or tables.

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
Update Android and website privacy disclosures to accurately describe minimal enrollment metadata sent to the control plane and operational data that stays local. Do not claim data never leaves the device if public keys/device metadata are transmitted.

## Completion gate
No unresolved critical/high security finding. Medium findings have explicit mitigation and owner disposition.

## Report
List exact paths changed, migration/protocol/API impact, commands and tests actually run, GitHub workflow run IDs/URLs, CI results, unresolved risks, manual Cloudflare configuration still required, and next safe stage. Do not state that a task is complete unless its acceptance gate is proven. Do not use browser automation.
