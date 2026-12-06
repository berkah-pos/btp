# Prompt 06 — Owner Web Authentication

**Project:** BERKAH POS OCDE  
**Stage:** 06 / 35  
**Repositories:** `berkah-pos/btp` and `berkah-pos/Berkahtigaputeri`

## Mission
Provide secure owner/admin login for the website control plane without creating a SaaS reporting dashboard.

## Required work
Choose Cloudflare Pages Functions-compatible sessions, secure HttpOnly/Secure/SameSite cookies, hashed opaque session IDs, password hashing via Web Crypto, logout/revocation, CSRF and strict Origin validation. Bootstrap first admin through a one-time environment-secret process or reviewed identity provider; no default credentials.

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
Separate platform administrator from merchant owner membership. Owners administer only their own merchants/stores. No route may return operational transaction or inventory data.

## Completion gate
Test session expiry, logout, brute-force limiting, CSRF, foreign Origin, IDOR and cross-merchant denial. Missing secrets must fail closed.

## Report
List exact paths changed, migration/protocol/API impact, commands and tests actually run, GitHub workflow run IDs/URLs, CI results, unresolved risks, manual Cloudflare configuration still required, and next safe stage. Do not state that a task is complete unless its acceptance gate is proven. Do not use browser automation.
