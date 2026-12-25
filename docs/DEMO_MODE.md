# BERKAH POS — Interactive Demo Mode

## Purpose

Interactive Demo Mode lets someone preview the dashboard, synthetic catalogue and transaction history, and the on-device AI Insight Level 1 and Level 2 features without entering or changing merchant data. It is a read-only product preview when no valid write entitlement is present; it does not promise that every cashier or transaction workflow is available without activation.

The demo uses the same production Room schema, repository implementation, business rules, Compose screens and predictive engine. Only its database and preferences are separate. The real licence entitlement and trusted-clock gate remain active in both merchant and demo runtime.

## Dataset

The deterministic synthetic seed contains:

- 24 products across six categories.
- 120 complete historical local calendar days for predictive analytics, plus three transactions on the current partial day.
- More than 500 historical transactions with item snapshots, quantities, subtotal, discounts, payment totals and change.
- Products with varied current stock, including out-of-stock, low-stock and healthy-stock examples.
- A controlled high-activity day intended to demonstrate statistical anomaly candidates.
- A demo store profile and receipt footer that clearly identify the data as synthetic.

The synthetic transaction history is generated locally and deterministically. It is not imported from customers, merchants or production systems. The data must never be presented as real merchant performance or as proof of forecast accuracy.

## Enter, reset and exit

1. Open **Pengaturan**.
2. Select **Mulai demonstrasi AI Insight**.
3. The application seeds or reuses the local demo database and opens the existing POS navigation with the synthetic dataset.
4. A persistent **MODE DEMO • DATA SINTETIS** banner identifies the active mode. Use **Keluar demo** to return to the merchant database.
5. In Pengaturan while demo mode is active, **Reset data demonstrasi** restores the deterministic initial dataset.

The mode selection is persisted locally. On app launch, the UI waits for the persisted mode selection before rendering a database-backed screen, avoiding a transient display of the wrong database.

## Data isolation

| Resource | Merchant mode | Demo mode |
|---|---|---|
| Room file | berkah-pos.db | berkah-pos-demo.db |
| Preferences DataStore | berkah_pos_settings | berkah_pos_demo_settings |
| Appearance DataStore | Shared app-wide appearance preference | Shared app-wide appearance preference |
| Repository | Merchant Room instance | Demo Room instance |
| Backup service | Merchant Room instance | Demo Room instance |

Demo seeding and reset execute in a Room transaction against the demo database only. Exiting demo mode does not copy, merge or delete records in the merchant database. The demo database remains available locally for the next demonstration and can be reset. Theme selection is stored in a separate app-wide appearance DataStore and intentionally remains consistent when switching between merchant and demo modes.

Instrumentation uses a distinct application package/runtime setup and does not open or clear the ordinary merchant/demo stores. Its production-like Room database is `berkah-pos-instrumentation.db`; its demo Room database is `berkah-pos-instrumentation-demo.db`; its merchant-like, demo and appearance DataStores use the `*_instrumentation` names defined in `BerkahPosTestRunner.kt`. Test setup deletes only these dedicated instrumentation names before each run. This does not change normal merchant or demo storage names.

Backup and restore actions operate on the currently selected runtime. A backup made while the demo banner is visible contains demo data only. A merchant backup made after exiting demo mode contains merchant data only. New exports use the encrypted `.btpbackup` envelope with AES-256-GCM; the encryption key is derived using PBKDF2-HMAC-SHA256 (600,000 iterations) from the user-selected 12–128 character password. The application does not store or recover that password. Restore continues to support legacy plaintext JSON backup schemas v2–v10 for compatibility; legacy files are not encrypted retroactively and must be stored securely.

## License and write-access boundary

Demo Mode does not issue, simulate, or bypass a licence. Both merchant and demo runtimes use the same real `LicenseManager` and `LicenseEnforcingPosRepository`. The Cashier route is rendered only when entitlement status is `ACTIVE` or `TRIAL_ACTIVE` and trusted-clock write readiness is true. Repository write features remain default-deny until those same conditions pass.

Consequences:

- Without a valid active/trial entitlement and trusted clock, users can inspect the synthetic dashboard, catalogue, transaction history, and eligible read-only analytics, but Cashier/checkout and POS write operations remain locked.
- Demo Mode is not a substitute for the legitimate licence activation flow and must not inject a fake entitlement or suppress a licence denial.
- With a legitimate entitlement already active and the trusted clock ready, normal code gates continue to apply; Demo Mode does not remove or widen them.
- The demo database remains isolated from merchant data. The demo seeder/reset capability is a local demo-data operation and does not grant permission to mutate merchant data.

The UI must describe Demo Mode as an analytics/data preview, not as an assurance that all POS workflows can be tested without activation. Tests: `LicenseFeatureGateTest` and `PosNavigationSelectionTest` cover the real entitlement/write boundary; Settings UI disclosure tests cover the customer-facing copy.

## Predictive readiness and interpretation

The seeded history intentionally exceeds the current engine readiness thresholds:

- Seven-day sales forecast: at least 56 complete ordered calendar days.
- Product velocity and stock coverage: 28 complete days, with sales evidence on at least three distinct dates for eligible estimates.
- Same-weekday anomaly comparison: at least eight historical observations and a modified Z-score threshold strictly greater than 3.5.

The current engine remains deterministic and on-device. Demo mode does not introduce a trained ML model, generative AI service, backend, INTERNET permission, cloud sync, Firebase, analytics or telemetry.

The forecast is an estimate. Stock coverage is conditional on the synthetic stock and sales inputs. Anomaly candidates are statistical signals that require human review.

## Verification

Instrumented tests verify:

- Entering demo mode writes demo catalog records without writing to the merchant database.
- Seeding is idempotent.
- Predictive history reaches at least 120 complete days.
- The seven-day forecast becomes available.
- Multiple products receive eligible stock coverage estimates.
- The controlled outlier produces one or more anomaly candidates.
- Reset rebuilds the deterministic dataset without changing its transaction count.
