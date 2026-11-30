# BERKAH POS AI Insight — Marketing and Screenshot Evidence

## Status

- Android screenshot capture: **PASS**
- Screenshot set: **11 authentic Android UI screenshots**
- Capture workflow: [GitHub Actions run #167](https://github.com/berkah-pos/btp/actions/runs/46369799198)
- Capture implementation: [PR #10](https://github.com/berkah-pos/btp/pull/10)
- Capture commit: `273dda93cf93c9f484436721905eb39cd9ad3393`
- Artifact: `berkah-pos-phone-screenshots-167`
- Artifact ID: `15353938326`
- Artifact size: 1,263,042 bytes
- Retention expiry: 28 February 2027
- Emulator: Android API 36, 1080×1920 viewport
- Screenshot source: Android UI screenshot capture API against the running Compose application.
- Data source: isolated Room instrumentation database with synthetic sample products and sales history. No customer or production database is used.

## Captured screenshot inventory

1. `01-ringkasan-usaha.png`
2. `02-katalog-produk.png`
3. `03-kasir-keranjang.png`
4. `04-pembayaran.png`
5. `05-transaksi-tersimpan.png`
6. `06-riwayat-transaksi.png`
7. `07-detail-struk.png`
8. `08-analisis-pertumbuhan.png`
9. `09-prediksi-omzet-7-hari.png`
10. `10-sales-velocity-cakupan-stok.png`
11. `11-kandidat-anomali-statistik.png`

All 11 images passed the workflow's exact-set, PNG integrity, minimum-size, and 1080×1920 dimension checks. The instrumentation job and artifact upload both completed successfully.

## AI Insight feature claims approved for campaign copy

### Level 1 — Descriptive Intelligence
- Sales Growth Candle compares recorded turnover across selected periods.
- Sales Insight interprets changes in turnover, transaction count, and average turnover per transaction using deterministic rules.

### Level 2 — Predictive Intelligence
- Seven-day turnover forecast; requires at least 56 complete consecutive local calendar days.
- Forecast candidate selection uses chronological rolling-origin backtesting and MAE.
- Product sales velocity uses 28 complete local calendar days; stock coverage is conditional on current product status, positive stock, and sufficient sales evidence.
- Statistical anomaly candidates compare same-weekday historical observations; baseline up to 120 prior local calendar days, at least eight observations, absolute modified Z-score > 3.5.

### Technology disclosure
AI Insight is the product name for local business analytics. The current engine uses deterministic Kotlin rules and statistical methods on-device. It is not a trained machine-learning model, deep-learning model, or generative LLM. Do not claim cloud AI, autonomous business decisions, fraud detection, guaranteed accuracy, or profit prediction.

## Mandatory screenshot disclosure

The 11 screenshots show the real Android application UI, but the transaction values and historical sales are synthetic test fixtures created only for screenshot instrumentation. They are not customer transactions, real merchant performance, or evidence of guaranteed forecast accuracy. Forecast values are estimates; anomaly candidates require human review.

## Campaign deliverables prepared outside this repository

- `BERKAH_POS_AI_Insight_Marketing_Kit.zip`: original 11 PNG screenshots, social feed creative (1080×1350), story creative (1080×1920), website/presentation hero (1920×1080), three carousel panels, campaign captions and fact sheet, provenance manifest, PDF media kit, and short silent demo video.
- `BERKAH_POS_AI_Insight_Media_Kit.pdf`: six-page product/feature evidence deck.
- `BERKAH_POS_AI_Insight_Demo_20s.mp4`: short portrait visual demo assembled from actual application screenshots.

## Google Play listing status

The capture evidence is available, but the Google Play listing is not yet updated. Before upload, review and curate up to eight phone screenshots for the store listing, check text legibility and framing, and ensure all synthetic-data disclosures are retained where the assets are used as promotional material. The complete 11-image set remains useful for campaign and internal evidence.
