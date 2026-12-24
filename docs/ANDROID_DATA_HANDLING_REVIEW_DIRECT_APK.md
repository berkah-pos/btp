# Android Data Handling and Permission Review — Direct APK

**Review date:** 24 December 2026 (Asia/Jakarta)  
**Repository:** berkah-pos/btp  
**Reviewed main SHA:** 30fd4131605bafc625366ec36181fa0da35bd0a9  
**Scope:** source/manifest review for owner-selected direct signed-APK distribution; not a signed-binary or physical-device review.

## 1. Distribution and interpretation

The owner-selected customer distribution model is a Production Signed APK served from company-controlled HTTPS hosting. Approved social-commerce channels are for promotion, communication, and order coordination; they are not canonical APK hosting. The current internal release ledger does not confirm a first customer release, final APK SHA-256, or canonical customer APK URL, so this document does not claim that a customer APK has already been published or is available to download. Google Play publication, Play Console onboarding, Play Billing, and Play Store Data Safety submission are outside this distribution decision.

This document records source-level data categories and permissions for customer transparency. It is not proof of a signed APK, a completed physical-device test, a live Production service acceptance, or an Android Developer Verification policy decision. Prompt 11 remains the separate platform-policy review. Do not create/pay/register a developer account or bypass platform controls as part of this source review.

## 2. Android source and manifest facts

- Application ID: id.co.berkahtigaputeri.btp.
- Kotlin namespace: id.berkahtigaputeri.basicpos.
- Build configuration: minSdk 24 (Android 7.0), targetSdk 36.
- Declared permissions in app/src/main/AndroidManifest.xml:
  - INTERNET — HTTPS licensing/configuration and user-initiated version/APK checks/downloads.
  - REQUEST_INSTALL_PACKAGES — starts the user-confirmed Android APK installer flow.
  - CAMERA — optional barcode/QR scanning when the user opens the scanner.
  - BLUETOOTH and BLUETOOTH_ADMIN through API 30, and BLUETOOTH_CONNECT — access to already-paired Bluetooth Classic printers and local RFCOMM/SPP test connection.
- Camera and Bluetooth are declared as optional hardware features. No claim is made that every camera, printer, Android version, or OEM ROM has been physically certified.

## 3. Local POS data

The application stores POS and operational records in Room/SQLite and Preferences DataStore on the Android device. The reviewed categories include store profile, catalog/categories, SKU/barcode, selling price, stock and inventory values, purchase records, transaction headers and item snapshots, payment/status/reference fields, operating expenses, inventory adjustments/loss, returns, QRIS merchant configuration, manually recorded statement/reconciliation data, preferences, and demo data in its separated demo store.

The application does not provide general POS-account login, cloud POS sync, remote transaction storage, remote access to the POS database, or automatic upload of POS backups. Source does not show catalogue, stock, sales, cashier activity, reports, financial data, or analytics being sent to the licensing Worker.

Local Room/SQLite, DataStore, and private QR image storage do not have an identified BERKAH POS app-layer encryption implementation in the reviewed source. AES-256-GCM encryption of newly exported .btpbackup files does not mean that the active database or all local data is encrypted by the app.

## 4. Network processing and licence data

The manifest declares INTERNET. The Android source uses HTTPS for:

- GET /api/config to obtain public configuration and trusted server time; the request body contains no customer email, HWID, or POS data.
- POST /api/license/trial-request, /api/license/verification/resend, /api/license/resend, and /api/license/check. These requests carry the customer's email and HWID V2 value (a SHA-256 hash).
- POST /api/license/clock-recovery/redeem for a one-time clock recovery token, email, and HWID V2.
- User-initiated version checks using /version.json and /api/version. When both manifests validate and are identical, the app may download the APK at the manifest URL and validate SHA-256, Application ID, version, and signing-certificate continuity before opening the Android installer.

Website purchase/order processing separately receives email, HWID, and the selected term; the Worker records necessary commercial metadata, including the order snapshot, price/term, payment state/reference, licence state/expiry, verification and audit records. The payment provider processes payment details according to its own terms. Transactional email providers are used for verification, licence delivery, receipts, and service notices. Hosting/network providers may process technical request metadata such as IP address and request time. Actual provider configuration and current Production D1 values are not established by this source review.

The Android permission and licence network operations do not transmit POS catalogue, stock, transactions, sales reports, analytics, cashier activity, or backup files to the licensing service. User-selected sharing/export is different: a receipt/PDF can be handed to another app via Android Sharesheet, and a backup can be written to a user-selected document provider. The receiving app/provider may process the content according to the user's action and that provider's policy.

## 5. Camera, Bluetooth, QRIS, and analytics

- Barcode/QR camera frames are processed locally while the scanner is active; the source review did not identify saving the scanner frames as photos/videos.
- Printer access uses paired Bluetooth Classic RFCOMM/SPP. Current output is a test ESC/POS page. Automatic sales-receipt printing and model certification are not established. BLE, USB, and cloud printing are not claimed.
- QRIS V1 uses local/manual confirmation and manual statement entry. No bank/PJP API, automatic callback, active CSV/XLS/XLSX statement import, or bank credential storage is established by current source.
- Sales Insight and Level 2 calculations are deterministic local statistics; not an external LLM, cloud AI, or trained remote model. Anomaly output is a candidate for human review, not a fraud finding.

## 6. Backup, retention, and user responsibility

New backups use .btpbackup with AES-256-GCM and PBKDF2-HMAC-SHA256 (600,000 iterations); the user chooses a 12–128 character password. The app does not store or recover that password. Restore accepts schemas v2–v10, including legacy plaintext JSON. Legacy plaintext backup files are not encrypted by the app. The user must store the file and password separately and protect both.

POS data stays on the device until the user changes/deletes it, clears app data, or uninstalls the app. The manager cannot remotely read, change, or delete local POS data. Exported backup files remain in the user-selected location and must be managed/deleted by the user. Receipt/PDF sharing transfers the chosen content to the receiving app/service.

Refund-review requests may require the customer to voluntarily submit device model, Android version, HWID V2, and brief relevant photo/video evidence through an official contact channel. Customers should not send POS database files, backup files, backup passwords, or unrelated customer data.

## 7. Evidence classification and limitations

| Dimension | Result |
|---|---|
| Source/manifest review | Completed at the Android main SHA identified above |
| Unit/lint/release-bundle CI | Latest prior main CI #1194 / run 51553430586 was SUCCESS on the previous main SHA; it is not attributed to this docs-only SHA |
| Current docs-only main SHA | No push workflow/check-run was returned for 30fd4131605bafc625366ec36181fa0da35bd0a9; Android PR #168 dependency metadata refresh was SKIPPED by path filter |
| Signed Production APK | Not evidenced by this review; internal release ledger has unconfirmed distribution history and blank next_approved_version_code |
| HTTPS customer APK / checksum | Not established; no canonical Production APK URL or final APK SHA-256 is asserted |
| Physical-device verification | D1–D5 remain NOT_PROVIDED absent newer owner-held evidence |
| Android Developer Verification | Separate Prompt 11 review; no approval or exemption is claimed |
| Live Worker/payment/email/Admin | Not established by static source inspection or CI alone |

## 8. Revalidation triggers

Re-review this source inventory only when the app manifest, network endpoints, SDK/dependency set, data categories, payment/email provider, backup schema, or customer release binary materially changes. A new report date alone does not require repeating previously completed Production, staging, archive/restore, RPO/RTO, key, payment/email, or device operations.

No Production configuration, D1 data, Worker secret, key, staging deployment, signing workflow, APK publication, device installation, payment/email provider, or traffic setting was read or changed by this document review.
