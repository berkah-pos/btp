# Google Play Data Safety — source and build review

Status: **NOT SUBMITTED / NOT FINAL**. The evidence below is a source/build review, not a completed Play Console declaration.

## Latest release-variant evidence

Android CI [run #125](https://github.com/berkah-pos/btp/actions/runs/46083906927) completed successfully on source head `1eda0369eedb3d88cff9ba7c3a077cebb24ce8c5`. Its uploaded artifact was downloaded and independently inspected:
- Historical Run #125 evidence (source head recorded above) had no `INTERNET` permission. Phase 06 adds `INTERNET` only for HTTPS OCDE enrollment/status/credential; the exact merged release manifest for this PR must be captured and reviewed before release.
- Release runtime dependency inventory captured; no Firebase, analytics, Crashlytics, advertising SDK, OkHttp, Retrofit, or other HTTP client was identified by the targeted dependency review.
- `testDebugUnitTest`: **35 tests, 0 failures, 0 errors, 0 skipped**, verified from seven JUnit XML reports.
- `compileDebugAndroidTestKotlin`: successful; `lintDebug`: **0 errors, 3 warnings** (`OldTargetApi` and two `AndroidGradlePluginVersion` recommendations).
- Debug APK built and uploaded. APK ZIP alignment and all four packaged 64-bit native ELF 16 KiB checks passed.
- Play Store icon and feature graphic rendered and uploaded.
- Unsigned release AAB candidate was built, validated by Bundletool 1.18.3, and passed the `PAGE_ALIGNMENT_16K` plus four 64-bit native ELF checks. It is not signed or release-ready.
- Signed release AAB and clean strict dependency-verification jobs were skipped on the pull-request event; this is not signed-AAB or strict-verification evidence.

Artifacts:
- [Debug APK, JUnit/lint reports, Room schemas, and release audit](https://github.com/berkah-pos/btp/actions/runs/46083906927/artifacts/15238826460).
- [Play Store listing graphics](https://github.com/berkah-pos/btp/actions/runs/46083906927/artifacts/15238596711).
- [Unsigned AAB candidate](https://github.com/berkah-pos/btp/actions/runs/46083906927/artifacts/15238796397), extracted AAB SHA-256 `1d38a5c4814ebb861b0bf0b695726399c26708c14070248947fb40bb8c4ac336`.

POS and Room Instrumentation Tests [run #75](https://github.com/berkah-pos/btp/actions/runs/46083906878) completed successfully on the API 36 GitHub-hosted emulator:
- **5 tests, 0 failures, 0 errors, 0 skipped**, verified from the uploaded JUnit XML; instrumentation exit code 0.
- Two original/historical Room v1 SQLite fixtures migrated through production `MIGRATION_1_2`.
- Three repository-level checkout tests cover duplicate-line aggregation and receipt snapshots, rollback after a conditional stock-decrement failure, and concurrent checkout of the final stock unit (one receipt, one rejection, zero stock, one transaction).
- [POS/Room instrumentation report and emulator artifacts](https://github.com/berkah-pos/btp/actions/runs/46083906878/artifacts/15238442704).

The debug release-variant manifest and dependency inventory are inspection evidence for this source head, not a signed release binary or a completed Play Console declaration.

## Observasi implementasi

- Profil toko, kategori, produk, stok, header transaksi, item transaksi, dan preferensi ambang stok rendah disimpan lokal menggunakan Room/SQLite dan Preferences DataStore.
- Tidak ada akun pengguna toko atau pendaftaran publik di aplikasi Android; login Owner/Admin berada di control plane website.
- Android meminta izin `INTERNET` hanya untuk HTTPS enrollment/status/credential. Alur POS dan stok tetap offline-first.
- Metadata enrollment yang dikirim: token undangan sekali-pakai, device ID, installation ID, label/peran terminal, public P-256 key/fingerprint, nonce challenge, signature proof, serta status/credential request. Private key tidak dikirim.
- Aplikasi tidak mengunggah data POS, penjualan, katalog, stok, pelanggan, pembelian, QRIS, biaya, laporan, backup JSON atau hasil analitik ke control plane.
- Manual JSON backup menggunakan Android Storage Access Framework dan tidak dienkripsi oleh aplikasi.
- Receipt sharing menggunakan Android system chooser setelah pengguna memilih Share.
- Control plane menyimpan metadata admin/perangkat dan audit administratif saja, bukan data operasional POS.


## Interpretasi kebijakan untuk diverifikasi

Google Play's Data Safety rules distinguish data processed only on-device from data collected off-device. User-initiated transfers may qualify for a sharing exclusion when the transfer is expected and explicitly initiated by the user. The manual backup export and receipt share appear to be user-initiated, but the final interpretation must be checked against current Play Console wording and the actual release behavior. This document is not a final declaration.

## Candidate declaration, subject to final binary and console review

- Data collected off-device by BERKAH POS: **Yes for limited OCDE enrollment metadata**. Verify the applicable Play Console categories against the exact final binary and current declaration wording.
- Enrollment metadata includes generated device/installation identifiers, public-key fingerprint, terminal role/label and merchant/store scope identifiers. The private key is not transmitted.
- Operational POS data, sales, product catalogue, stock, purchases, customer records, QRIS/payment records, expenses, profit data, receipts, backups and analytic results remain on-device and are not uploaded to the control plane.
- Data in transit: enrollment metadata is transmitted over HTTPS. JSON backups are not encrypted by the app at rest and are not uploaded by the app.
- Website Owner/Admin accounts are administrative identities; there is no store-user account sign-up or login in the Android POS application.
- SDKs: re-review all transitive dependencies on every dependency change.


## Verifikasi wajib sebelum release

1. Re-run manifest and dependency capture for the exact release commit; verify INTERNET is used only for HTTPS OCDE enrollment/status/credential and audit every network destination.
2. Review source code for any new network-capable APIs, external intents, and URI grants.
3. Inspect export/restore and receipt-sharing behavior on a device.
4. Confirm Privacy Policy wording and legal controller details.
5. Complete and save the Data Safety form in Play Console; this document is not a substitute for the form.
6. Complete the Ads declaration based on the final binary and informational SaaS page.
7. Revisit these declarations for every release that changes data flows or dependencies.

## Blocker privasi yang diketahui

- URL HTTPS kebijakan privasi publik belum tersedia.
- Kontak privasi dan alamat resmi pengendali belum tersedia.
- Data Safety and Ads declarations have not yet been submitted in Play Console.
- Signed release AAB, upload-certificate verification, and physical-device verification remain outstanding. The unsigned PR candidate is not a substitute.
- The reviewed dependency candidate remains Run #110: 578 components / 960 unique SHA-256 artifact entries, metadata SHA-256 `6d0c1f37295c615c9621fda3b6ea3a32ab0da463c117766ba6b6fe06795a08f3`. Android CI #125 independently regenerated byte-identical metadata. The baseline is still uncommitted and clean strict verification has not passed; Gradle publisher-signature verification remains disabled (`verify-signatures=false`).
