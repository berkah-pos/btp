# BERKAH POS

**Kelola Lebih Cerdas. Berkembang Lebih Luas.**

BERKAH POS dikembangkan oleh **BERKAH TIGA PUTERI**. Versi Android saat ini menyediakan fondasi POS lokal untuk pencatatan produk, stok, penjualan, transaksi, dan struk.

## Status implementasi

Fondasi MVP POS tersedia pada `main` melalui [PR #1](https://github.com/berkah-pos/btp/pull/1). Implementasi mencakup:

- Dashboard penjualan harian, jumlah transaksi, produk, dan stok rendah dari Room.
- Profil usaha dan preferensi ambang stok rendah melalui DataStore.
- CRUD produk, kategori, stok, pencarian nama/SKU/barcode, input barcode manual, serta pemindaian kamera offline pada form produk dan kasir. Pemindaian mendukung EAN-13/EAN-8, UPC-A/UPC-E, Code 128/39, dan ITF.
- Kasir, keranjang, diskon/pajak nominal, pembayaran, kembalian, dan checkout Room atomik.
- Riwayat transaksi, detail item snapshot, dan berbagi struk. Identitas toko dan rincian item disimpan sebagai snapshot saat checkout agar struk historis tidak berubah ketika master data diperbarui.
- Backup/restore JSON lokal melalui Android Storage Access Framework.
- Fondasi rekonsiliasi QRIS offline pada `main` mencakup status pembayaran pending, impor statement lokal, validasi, catatan audit Room, serta backup/restore. PR #80 pada branch ini menambahkan layar Compose dan route **Riwayat transaksi → Rekonsiliasi QRIS**; PR tersebut masih terbuka, belum merged, dan belum termasuk aplikasi yang dirilis.
- Informasi pemilik dan kontak resmi aplikasi: Berkah Tiga Puteri, admin@berkahtigaputeri.co.id, +6288298980621, dan https://berkahtigaputeri.co.id/.
- Katalog contoh dasar tiga produk yang tidak membuat transaksi palsu.
- Interactive Demo Mode terisolasi dengan 24 produk, enam kategori, 120 hari kalender lengkap histori sintetis, lebih dari 500 transaksi demo, dan data yang memadai untuk memperlihatkan kesiapan analitik Sales Growth dan Predictive Intelligence. Mode ini memakai file Room, DataStore, repository, serta backup service terpisah; data usaha utama tidak dicampur. Lihat [docs/DEMO_MODE.md](docs/DEMO_MODE.md).

## Validasi cloud yang teramati

**Android CI [run #125](https://github.com/berkah-pos/btp/actions/runs/46083906927)** completed successfully on source head `1eda0369eedb3d88cff9ba7c3a077cebb24ce8c5`.

- `testDebugUnitTest`: **35 tests, 0 failures, 0 errors, 0 skipped**, verified from seven uploaded JUnit XML reports.
- `compileDebugAndroidTestKotlin`: successful.
- `lintDebug`: **0 errors, 3 warnings**: `OldTargetApi` at target API 36; `AndroidGradlePluginVersion` recommends Gradle 9.9.3 and AGP 9.5.3/9.3.3. The selected Gradle 9.7.0 / AGP 9.3.1 pair stays within Kotlin 2.4.21's fully-supported matrix.
- `assembleDebug`: successful; debug APK uploaded.
- APK ZIP alignment and all four packaged 64-bit native ELF 16 KiB checks passed.
- Merged release manifest and release runtime dependency inventory captured.
- Play Store icon and feature graphic rendered and uploaded.
- Unsigned release AAB candidate built successfully: Bundletool 1.18.3 validation passed, the bundle config contains `PAGE_ALIGNMENT_16K`, and all four packaged 64-bit native ELF LOAD segments passed the 16 KiB audit. The candidate is unsigned and is not a Play-ready release.
- Signed release AAB **SKIPPED** on the pull-request event.
- Strict quality gates against a committed dependency baseline were **SKIPPED** because the baseline is not yet committed.

Artifacts:
- [Debug APK, seven JUnit XML reports, lint, Room schemas, and release audit](https://github.com/berkah-pos/btp/actions/runs/46083906927/artifacts/15238826460).
- [Play Store icon and feature graphic](https://github.com/berkah-pos/btp/actions/runs/46083906927/artifacts/15238596711).
- [Unsigned release AAB candidate](https://github.com/berkah-pos/btp/actions/runs/46083906927/artifacts/15238796397); extracted AAB SHA-256: `1d38a5c4814ebb861b0bf0b695726399c26708c14070248947fb40bb8c4ac336`.

**POS and Room Instrumentation Tests [run #75](https://github.com/berkah-pos/btp/actions/runs/46083906878)** completed successfully on the API 36 GitHub-hosted emulator.

- **5 instrumentation tests, 0 failures, 0 errors, 0 skipped**, verified from the uploaded JUnit XML.
- Two historical SQLite v1 fixtures migrated through production `MIGRATION_1_2`; Room validated schema v2.
- Three checkout tests cover duplicate cart-line aggregation, rollback after a conditional stock-decrement failure, and concurrent attempts to sell the last stock unit.
- [POS/Room instrumentation report and emulator outputs](https://github.com/berkah-pos/btp/actions/runs/46083906878/artifacts/15238442704).

**Dependency verification — candidate from Run #110; not yet approved**

- Source commit: `403fcf21a3b57037f6b24319431727ceda98e36a`; Android CI quality job succeeded.
- Artifact `berkah-pos-debug-110`, ID `15230362895`, archive SHA-256 `93c62c7389f631186775b8c2fcc9345015cbd066fe1bdc990d3b6632c36238fb`.
- `gradle/verification-metadata.xml` SHA-256 `6d0c1f37295c615c9621fda3b6ea3a32ab0da463c117766ba6b6fe06795a08f3`: **578 components / 960 unique SHA-256 artifact entries**. Runs #110, #111, #112, and #125 produced identical metadata. Structural validation found no duplicate coordinates, malformed hashes, or unexpected checksum origins.
- Compared with Run #106's AGP 9.5.3 graph (462/758), the AGP 9.3.1 graph contains 175 additional components, 59 fewer components, and one additional artifact hash on a shared component. Most changes are AGP/build and Android Test Platform dependencies; the separate `releaseRuntimeClasspath` inventory does not show added app runtime SDKs.
- Metadata sets `verify-metadata=true` and `verify-signatures=false`; checksum pinning is not publisher-signature authentication.
- The candidate baseline is not committed and clean `--dependency-verification=strict` **has not passed**. The guarded workflow is pinned to Run #110; its manual baseline dispatch and clean strict verification remain outstanding.

## Keputusan teknis

- Room memakai schema versi 7 dengan migrasi berantai `1 → 2 → 3 → 4 → 5 → 6 → 7`. Migrasi 6 → 7 menambahkan `paymentStatus` dengan default `PAID` untuk penjualan historis dan membuat tabel statement serta audit rekonsiliasi QRIS tanpa mengubah transaksi lama menjadi pending.
- Checkout menyimpan header transaksi, item snapshot, pengurangan stok, dan snapshot profil toko dalam satu transaksi Room.
- Backup JSON versi 8 mengekspor status pembayaran, batch/entri statement QRIS, dan catatan rekonsiliasi. Restore menerima format versi 2–8; backup legacy tanpa `paymentStatus` dipulihkan sebagai `PAID`. Validator memeriksa relasi, nominal, duplikasi ID/SKU/barcode/nomor transaksi, dan overflow sebelum restore.
- Room dan Preferences DataStore tidak berbagi satu transaksi ACID. Restore memakai kompensasi preference dan satu operation gate aplikasi untuk menyerialkan backup/restore dengan mutasi profil dan ambang stok.
- File backup JSON tidak dienkripsi oleh aplikasi; pengguna harus menyimpannya secara aman.

## Identitas aplikasi

Application ID yang ditetapkan pemilik untuk build berikutnya: `id.co.berkahtigaputeri.btp` (reverse-domain dari `berkahtigaputeri.co.id`); ketersediaan package tetap harus dikonfirmasi di Play Console sebelum publikasi pertama. Namespace Kotlin internal tetap `id.berkahtigaputeri.basicpos` agar tidak perlu memindahkan source package. Pastikan ID tersedia dan belum dipakai aplikasi yang sudah dipublikasikan di Play Console; set GitHub Actions Repository Variable `BTP_APPLICATION_ID` persis ke ID tersebut sebelum signed release. Jangan mengubah applicationId setelah publikasi pertama.

## Riwayat dan review

- [PR #1 — Android foundation](https://github.com/berkah-pos/btp/pull/1), [PR #2 — koreksi dokumentasi pasca-merge](https://github.com/berkah-pos/btp/pull/2), dan [PR #3 — koreksi Android SDK/CI](https://github.com/berkah-pos/btp/pull/3) telah merged pada 27 November 2026.
- [PR #4 — hardening fondasi, backup, Room migration, POS checkout, dan aksesibilitas](https://github.com/berkah-pos/btp/pull/4) tetap **open, draft, dan belum merged**.
- [PR #81 — fondasi data Offline QRIS Reconciliation](https://github.com/berkah-pos/btp/pull/81) telah merged; [PR #80 — layar Compose, route navigasi, dan verifikasi integrasi](https://github.com/berkah-pos/btp/pull/80) tetap **open dan belum merged**.
- Perubahan fitur ini berada di `feat/offline-qris-reconciliation-phase-complete`; tidak ada commit langsung ke `main`.
- Android CI #125 dan POS/Room instrumentation #75 lulus pada source head `1eda036`. JUnit XML membuktikan 35 JVM tests dan 5 emulator instrumentation tests lulus. PR #4 tetap draft dan belum merged.

## Cloud build

Workflow memakai GitHub-hosted `ubuntu-24.04`, JDK 17, AGP 9.3.1, Kotlin/Compose Compiler 2.4.21, KSP 2.3.14, Android SDK API 37.1, Build Tools 36.0.0, dan Gradle 9.7.0.

Kombinasi AGP/Gradle berada dalam irisan rentang fully-supported Kotlin 2.4.21: Gradle 7.6.3–9.7.0 dan AGP 8.5.2–9.3.1. AGP 9.3.1 adalah minimum untuk compile SDK API 37.1. Android CI #125 membuktikan 35 JVM tests, Compose plugin resolution, lint, debug build, dan audit APK 16 KiB berhasil pada toolchain tersebut. POS/Room instrumentation #75 membuktikan lima test pada emulator API 36.

Lint menghasilkan tiga warning dan nol error: `OldTargetApi` (target SDK 36), rekomendasi Gradle 9.9.3, dan rekomendasi AGP 9.5.3/9.3.3. Versi yang lebih baru tidak dipilih karena akan keluar dari batas fully-supported Kotlin 2.4.21.

Dependency baseline kandidat dari Run #110: 578 komponen, 960 SHA-256 artifact entries; XML SHA-256 `6d0c1f37295c615c9621fda3b6ea3a32ab0da463c117766ba6b6fe06795a08f3`. Metadata identik pada Run #125. File belum dikomit dan strict dependency verification belum lulus. PR quality workflow menghasilkan unsigned AAB candidate yang lolos Bundletool/16 KiB audit; signed release AAB tetap tidak dibuat pada PR.

## Konfigurasi promosi dan dukungan

GitHub Actions Repository Variables opsional:
- `BTP_SAAS_URL`: URL HTTPS resmi layanan SaaS.
- `BTP_SUPPORT_EMAIL`: email dukungan resmi. Nomor telepon dukungan publik dikonfigurasi sebagai +6288298980621.

BTP_SAAS_URL tetap kosong secara default. BTP_SUPPORT_EMAIL dapat mengganti email dukungan; jika tidak disetel atau kosong, build memakai admin@berkahtigaputeri.co.id. Nomor telepon dukungan publik pada build saat ini: +6288298980621. Pemilik wajib memastikan kedua kanal kontak aktif dan dipantau.

## Dokumentasi

- [Standar permanen instalasi, signing, update APK QA, dan preservasi data](docs/QA_APK_SIGNING_AND_DATA_PRESERVATION.md)
- [Workflow QA APK mandiri](.github/workflows/qa-apk.yml)
- [Arsitektur](docs/ARSITEKTUR.md)
- [Kebijakan Privasi — draf](docs/PRIVACY_POLICY.md)
- [Syarat dan Ketentuan](docs/TERMS_OF_SERVICE.md)
- [Google Play checklist](docs/PLAY_STORE_CHECKLIST.md)
- [Data Safety source review](docs/DATA_SAFETY_REVIEW.md)
- [Release process](docs/RELEASE_PROCESS.md)

## Backup dan privasi

Backup JSON versi 8 berada di lokasi pilihan pengguna dan **tidak dienkripsi oleh aplikasi**. File memuat profil toko, kategori, produk, stok, transaksi beserta status pembayaran, pembelian, biaya, penyesuaian, retur, batch/entri statement QRIS yang dinormalisasi, catatan audit rekonsiliasi, dan preferensi ambang stok rendah. Restore menerima backup versi 2–8; pada versi lama yang tidak memiliki `paymentStatus`, transaksi dipulihkan sebagai `PAID`. Data QRIS dan transaksi demo dipisahkan dari data produksi. Aplikasi tidak menyimpan file CSV asli atau kredensial bank. Automatic Android backup dan transfer perangkat dikecualikan melalui manifest serta aturan backup legacy/Android 12+. Backup POS tetap dilakukan manual melalui file JSON yang dipilih pengguna.

## Repository public

Repository ini public. Standard GitHub-hosted runners untuk public repository tidak dikenai biaya menit runner, tetapi artifact storage tetap memiliki kuota dan retensi. Jangan commit signing keystore, password, token, atau data usaha nyata.
