# Google Play Data Safety — source and build review

Status: **NOT SUBMITTED / NOT FINAL**. The evidence below is a source/build review, not a completed Play Console declaration.

## Current source and CI evidence

Proposed Android privacy/backup review is based on main commit `9715132f2aa9527d07103689c52ea35ea4ee0d26` plus the unmerged branch `feat/encrypted-backup-schema-v10`. This document must be rechecked against the final merged commit and release binary.

- Android CI [run #49487835443](https://github.com/berkah-pos/btp/actions/runs/49487835443) passed the base `main` unit-test/lint/debug-build job. The encrypted-backup branch has not yet completed its own CI/instrumentation validation.
- Run #930 was a push validation, not a signed release. Signed release AAB preparation and upload were not performed by this run.
- Android CI #870 and POS/Room Instrumentation #687 are historical evidence for the earlier source tree `d594636a6c994ce2f690cbf5353539211450b126`; they must not be treated as current-main validation.
- PR #101's focused QRIS regression workflows are documented separately in its PR and workflow runs. Do not substitute PR-head tests for a current-main build result.

## Observasi implementasi

- Profil toko, kategori, produk, stok/nilai persediaan, penjualan dan item snapshot, pembelian dan item pembelian, beban operasional, penyesuaian persediaan, retur dan item retur, batch/entri statement QRIS, catatan rekonsiliasi, serta preferensi ambang stok rendah disimpan lokal melalui Room/SQLite dan Preferences DataStore.
- Konfigurasi QRIS merchant (nama, MID bila diisi, status aktif/nonaktif) berada pada Preferences DataStore. Gambar QR merchant disalin ke penyimpanan privat aplikasi. Preferensi tema terang/gelap juga disimpan lokal melalui Preferences DataStore.
- Tidak ada alur akun atau registrasi POS. Mode demonstrasi memakai database, preferensi, dan backup service yang terpisah dari runtime produksi.
- Source manifest mendeklarasikan CAMERA untuk pemindaian barcode offline dan tidak mendeklarasikan INTERNET. Android CI #930 validasi unit tests, lint, dan debug build pada current main; pemeriksaan manifest/release dependency harus tetap diulang pada commit rilis yang sebenarnya.
- QRIS V1 saat ini menggunakan pencatatan statement manual. Aplikasi tidak memiliki alur impor CSV aktif pada current main, tidak menghubungi API bank/penyedia pembayaran, dan tidak menerima callback otomatis. Batch/entri statement historis yang telah tersimpan tetap dapat mempertahankan metadata sumber lama; byte atau salinan isi file CSV asli tidak disimpan. Aplikasi tidak menyimpan kredensial bank atau kata sandi merchant.
- Backup manual menggunakan Android Storage Access Framework. Payload JSON `BERKAH_POS_BACKUP` schema v10 dibungkus dalam file `.btpbackup` terenkripsi AES-256-GCM; kunci diturunkan dari kata sandi 12–128 karakter dengan PBKDF2-HMAC-SHA256 600.000 iterasi. Restore mendukung schema v2–v10 dan JSON plaintext legacy; payload JSON maksimum 25 MiB.
- Backup JSON berisi `storeProfile`, `categories`, `products`, `transactions`, `transactionItems`, `purchases`, `purchaseItems`, `operatingExpenses`, `inventoryAdjustments`, `salesReturns`, `salesReturnItems`, `qrisStatementBatches`, `qrisStatementEntries`, `qrisReconciliations`, dan `settings.lowStockThreshold`. Status pembayaran, snapshot transaksi, data statement QRIS yang dinormalisasi, dan relasi rekonsiliasi ikut dipertahankan. Transaksi legacy tanpa `paymentStatus` dipulihkan sebagai `PAID`.
- File `.btpbackup` baru dienkripsi dan integritasnya diverifikasi saat restore. Kata sandi tidak disimpan dan tidak dapat dipulihkan; simpan file dan kata sandi secara terpisah. JSON plaintext legacy v2–v10 masih dapat dipulihkan tetapi tidak dienkripsi.
- Konfigurasi QRIS merchant dan gambar QR serta preferensi tema tidak termasuk file JSON. Byte file CSV asli juga tidak dimasukkan ke backup; yang disimpan hanya metadata batch yang memang ada pada database dan entri statement ternormalisasi.
- Restore memvalidasi format, versi, struktur, ukuran, nilai, ID, serta hubungan antarcatatan sebelum penggantian database. Penggantian Room dijalankan dalam transaksi Room. DataStore dan Room tidak berbagi satu transaksi ACID: kompensasi preferensi melindungi kegagalan/cancellation yang ditangani kode, tetapi tidak menjamin pemulihan lintas-store setelah process death atau power loss.
- Berbagi struk dimulai pengguna. Fitur Bagikan Ringkasan menghasilkan PDF di cache lokal `cache/reports`, lalu membuka Sharesheet Android. File dibagikan sebagai content URI melalui FileProvider non-exported, yang hanya mengizinkan `cache/reports` dan memberikan izin baca sementara; tidak ada upload otomatis ke layanan pengembang.
- Link informasi SaaS membuka browser eksternal hanya ketika URL HTTPS asli telah dikonfigurasi. Email dukungan membuka aplikasi email yang dipilih pengguna.
- Aplikasi tidak mengunggah data POS atau backup ke backend BERKAH TIGA PUTERI.

## Interpretasi kebijakan untuk diverifikasi

Google Play's Data Safety rules distinguish data processed only on-device from data collected off-device. User-initiated transfers may qualify for a sharing exclusion when the transfer is expected and explicitly initiated by the user. The manual backup export and receipt share appear to be user-initiated, but the final interpretation must be checked against current Play Console wording and the actual release behavior. This document is not a final declaration.

## Candidate declaration, subject to final binary and console review

- Data collected off-device by BERKAH POS: candidate **No**, subject to review of the exact final binary and all SDK behavior.
- Data shared by developer-operated services: candidate **No**; user-directed PDF/receipt sharing and backup export must be assessed under the current user-initiated transfer rule.
- Data processed locally: shop profile; categories/products/SKU/barcodes/prices/stock and inventory value; sales, receipt items and payment status; purchases and purchase items; operating expenses; inventory adjustments/losses; sales returns and return items; QRIS merchant configuration/image, statement batch metadata, normalized statement entries and reconciliation history; and the low-stock threshold.
- Data in transit: the reviewed source manifest does not declare INTERNET. User-selected PDF/receipt sharing transfers content to the app the user selects through Android Sharesheet. Backup export/restore is user-directed through the Android document picker; the app does not upload backup files to a BERKAH POS server. Newly exported backups are encrypted locally; legacy plaintext JSON remains readable.
- Account deletion: not applicable while no account/login exists. The app has no in-app wipe-all-data control; users can clear app storage or uninstall through Android.
- SDKs: release runtime inventory reviewed as above. Re-review all transitive dependencies on every dependency change.

## Verifikasi wajib sebelum release

1. Re-run manifest and dependency capture for the exact release commit.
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
- Dependency verification metadata is committed. Android CI #870 passed its quality gates against reviewed hashes; the separate clean strict verification job was skipped on the pull-request event, and publisher-signature verification remains disabled (`verify-signatures=false`).
