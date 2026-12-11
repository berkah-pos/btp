# Google Play Data Safety — source and build review

Status: **NOT SUBMITTED / NOT FINAL**. The evidence below is a source/build review, not a completed Play Console declaration.

## Latest source and release-variant evidence

Current main source: commit `585f5ac86fd0e3e53089b6d0512098e39161cbb2`, tree `d594636a6c994ce2f690cbf5353539211450b126`.

- Android CI [run #871](https://github.com/berkah-pos/btp/actions/runs/48736491563) completed successfully on the current main commit.
- Android CI [run #870](https://github.com/berkah-pos/btp/actions/runs/48735024073) completed successfully on a PR head with the **same tree SHA** as current main. The workflow captured the merged release manifest and release runtime dependency inventory; its quality job passed.
- The debug APK was built and uploaded. The APK 16 KB alignment audit passed.
- An unsigned release AAB candidate was built and validated by Bundletool. `PAGE_ALIGNMENT_16K` was present and the packaged native ELF 16 KB audit passed. Candidate SHA-256: `ef8783448a8290ec255ebc4701d74bd54cfa13e800f4acf36e998b7962895916`. The AAB upload step and signed-release job were skipped on the pull-request event. This candidate is **not** a signed release binary.
- POS and Room Instrumentation [run #687](https://github.com/berkah-pos/btp/actions/runs/48735024192) completed successfully on the API 36 emulator, on the same tree SHA as current main. The instrumentation report and authentic emulator screenshots were uploaded.
- Artifacts: [debug APK, JUnit/lint reports, Room schemas and release audit](https://github.com/berkah-pos/btp/actions/runs/48735024073/artifacts/16496661405); [Play Store assets](https://github.com/berkah-pos/btp/actions/runs/48735024073/artifacts/16496681349); [POS/Room screenshots](https://github.com/berkah-pos/btp/actions/runs/48735024192/artifacts/16496787834); [Room migration report](https://github.com/berkah-pos/btp/actions/runs/48735024192/artifacts/16496722977).

The CI workflow captured the release-variant manifest/dependency inventory, but this is not a substitute for inspecting a signed release binary or completing the Play Console declaration.

## Observasi implementasi

- Profil toko, kategori, produk, stok, header transaksi, item transaksi, batch/entri statement QRIS, catatan rekonsiliasi, dan preferensi ambang stok rendah disimpan lokal menggunakan Room/SQLite dan Preferences DataStore.
- Tidak ada alur akun atau registrasi.
- Source manifest mendeklarasikan CAMERA untuk pemindaian barcode offline dan tidak mendeklarasikan INTERNET. Run #870 berhasil mengumpulkan merged release manifest dan inventory dependency runtime untuk tree source yang sama dengan main.
- Impor statement QRIS dilakukan dari file lokal yang dipilih pengguna melalui Android Storage Access Framework; file CSV asli tidak disimpan. Aplikasi tidak menyimpan kredensial bank.
- Backup JSON manual menggunakan Android Storage Access Framework. Pengguna memilih lokasi ekspor/impor. Backup JSON tidak dienkripsi oleh aplikasi.
- Berbagi struk dimulai pengguna. Fitur Bagikan Ringkasan menghasilkan PDF di cache lokal cache/reports, lalu membuka Sharesheet Android. File dibagikan sebagai content URI melalui FileProvider non-exported, yang hanya mengizinkan cache/reports dan memberikan izin baca sementara; tidak ada upload otomatis ke layanan pengembang.
- Link informasi SaaS membuka browser eksternal hanya ketika URL HTTPS asli telah dikonfigurasi. Email dukungan membuka aplikasi email yang dipilih pengguna.
- Aplikasi tidak mengunggah data POS ke backend BERKAH TIGA PUTERI.

## Interpretasi kebijakan untuk diverifikasi

Google Play's Data Safety rules distinguish data processed only on-device from data collected off-device. User-initiated transfers may qualify for a sharing exclusion when the transfer is expected and explicitly initiated by the user. The manual backup export and receipt share appear to be user-initiated, but the final interpretation must be checked against current Play Console wording and the actual release behavior. This document is not a final declaration.

## Candidate declaration, subject to final binary and console review

- Data collected off-device by BERKAH POS: candidate **No**, subject to review of the exact final binary and all SDK behavior.
- Data shared by developer-operated services: candidate **No**; user-directed PDF/receipt sharing and backup export must be assessed under the current user-initiated transfer rule.
- Data processed locally: shop profile, categories, products, SKU, prices, stock, sales, receipt details, QRIS statement data and reconciliation records, and low-stock preferences.
- Data in transit: source manifest does not declare INTERNET. Run #870 captured the merged release manifest for the current source tree. User-selected PDF/receipt sharing transfers a file to the app the user selects through Android Sharesheet; this is distinct from developer-operated data collection. JSON backups are not encrypted by the app at rest.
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
- The reviewed dependency candidate remains Run #110: 578 components / 960 unique SHA-256 artifact entries, metadata SHA-256 `6d0c1f37295c615c9621fda3b6ea3a32ab0da463c117766ba6b6fe06795a08f3`. Android CI #125 independently regenerated byte-identical metadata. The baseline is still uncommitted and clean strict verification has not passed; Gradle publisher-signature verification remains disabled (`verify-signatures=false`).
