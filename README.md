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
- Koneksi printer thermal Bluetooth Classic untuk perangkat yang sudah dipasangkan di Android, pemilihan printer, status koneksi, dan tes cetak ESC/POS lokal. Batas dukungan dan cara pemasangan dijelaskan pada [docs/BLUETOOTH_PRINTER.md](docs/BLUETOOTH_PRINTER.md).
- Ringkasan dapat dibuat menjadi PDF dari state dashboard saat ini dan dibagikan melalui tombol **Bagikan Ringkasan**. File sementara disimpan di cache/reports dan dibagikan menggunakan AndroidX FileProvider sebagai content URI dengan izin baca sementara; pengguna memilih aplikasi tujuan melalui Sharesheet Android.
- Backup/restore lokal melalui Android Storage Access Framework. Ekspor baru memakai file `.btpbackup` terenkripsi; file JSON plaintext versi lama tetap didukung untuk pemulihan.
- Rekonsiliasi QRIS offline tersedia pada main: status pembayaran pending, pencatatan statement manual, validasi, audit Room, backup/restore, layar Compose, dan route **Riwayat transaksi → Rekonsiliasi QRIS**. Integrasi data dan layar telah digabung melalui [PR #81](https://github.com/berkah-pos/btp/pull/81) dan [PR #80](https://github.com/berkah-pos/btp/pull/80).
- Informasi pemilik dan kontak resmi aplikasi: Berkah Tiga Puteri, admin@berkahtigaputeri.co.id, +6288298980621, dan https://berkahtigaputeri.co.id/.
- Katalog contoh dasar tiga produk yang tidak membuat transaksi palsu.
- Interactive Demo Mode terisolasi dengan 24 produk, enam kategori, 120 hari kalender lengkap histori sintetis, lebih dari 500 transaksi demo, dan data yang memadai untuk memperlihatkan kesiapan analitik Sales Growth dan Predictive Intelligence. Mode ini memakai file Room, DataStore, repository, serta backup service terpisah; data usaha utama tidak dicampur. Lihat [docs/DEMO_MODE.md](docs/DEMO_MODE.md).

## Validasi cloud terkini

- **Source main:** commit [585f5ac86fd0e3e53089b6d0512098e39161cbb2](https://github.com/berkah-pos/btp/commit/585f5ac86fd0e3e53089b6d0512098e39161cbb2), tree `d594636a6c994ce2f690cbf5353539211450b126`.
- **Android CI #871** pada push ke main: **success** — [workflow](https://github.com/berkah-pos/btp/actions/runs/48736491563).
- **Android CI #870**: **success** — [workflow](https://github.com/berkah-pos/btp/actions/runs/48735024073). Head PR yang diuji berbeda, tetapi tree SHA sama persis dengan tree main saat ini (`d594636a6c994ce2f690cbf5353539211450b126`). Quality gates terhadap dependency hashes yang ditinjau lulus; merged release manifest dan runtime dependency inventory berhasil dikumpulkan; debug build serta audit alignment 16 KB berhasil.
- Run #870 membangun dan memvalidasi kandidat release AAB unsigned dengan Bundletool; `PAGE_ALIGNMENT_16K` dan audit native ELF 16 KB lulus. SHA-256 kandidat: `ef8783448a8290ec255ebc4701d74bd54cfa13e800f4acf36e998b7962895916`. **Upload kandidat AAB dan signing dilewati pada event pull request**; file tersebut bukan artefak release bertanda tangan atau siap Play Console.
- **POS and Room Instrumentation #687**: **success** pada emulator API 36 — [workflow](https://github.com/berkah-pos/btp/actions/runs/48735024192). Job POS/Room lulus dan mengunggah laporan migrasi Room serta screenshot emulator.
- Artefak #870: [debug APK, JUnit/lint reports dan audit](https://github.com/berkah-pos/btp/actions/runs/48735024073/artifacts/16496661405), [Play Store assets](https://github.com/berkah-pos/btp/actions/runs/48735024073/artifacts/16496681349), dan [Room v5 KSP schema](https://github.com/berkah-pos/btp/actions/runs/48735024073/artifacts/16497120093).
- Artefak #687: [screenshot emulator](https://github.com/berkah-pos/btp/actions/runs/48735024192/artifacts/16496787834) dan [laporan Room migration](https://github.com/berkah-pos/btp/actions/runs/48735024192/artifacts/16496722977).

Validasi ini membuktikan workflow pada tree source yang sama dengan main; validasi CI bukan pengganti signing, pemeriksaan perangkat fisik, atau pengajuan Play Console.

## Keputusan teknis

- Room memakai schema versi 8 dengan migrasi berantai `1 → 2 → 3 → 4 → 5 → 6 → 7 → 8`. Migrasi 7 → 8 menambahkan `previousInventoryValueRupiah` dan `nextInventoryValueRupiah`, mempertahankan HPP historis yang tidak diketahui sebagai `NULL`, dan membuat `STOCK_BASELINE` satu kali untuk stok positif yang belum mempunyai catatan `OPENING`. Penghapusan produk ditolak selama kuantitas atau nilai persediaan masih tersisa.
- Checkout menyimpan header transaksi, item snapshot, pengurangan stok, dan snapshot profil toko dalam satu transaksi Room.
- Backup JSON versi 10 mengekspor status pembayaran, batch/entri statement QRIS, catatan rekonsiliasi, dan nilai carrying persediaan sebelum/sesudah. Restore menerima format versi 2–10; backup legacy tanpa `paymentStatus` dipulihkan sebagai `PAID`. Field carrying baru opsional pada backup v2–v9. Validator memeriksa relasi, nominal, duplikasi ID/SKU/barcode/nomor transaksi, dan overflow sebelum restore.
- Room dan Preferences DataStore tidak berbagi satu transaksi ACID. Restore memakai kompensasi preference dan satu operation gate aplikasi untuk menyerialkan backup/restore dengan mutasi profil dan ambang stok.
- Backup baru `.btpbackup` memakai AES-256-GCM dengan kunci PBKDF2-HMAC-SHA256 600.000 iterasi dan kata sandi 12–128 karakter. Kata sandi tidak disimpan dan tidak dapat dipulihkan. JSON legacy versi 2–10 tetap dapat dipulihkan tetapi tidak dienkripsi.

## Identitas aplikasi

Application ID yang ditetapkan pemilik untuk build berikutnya: `id.co.berkahtigaputeri.btp` (reverse-domain dari `berkahtigaputeri.co.id`); ketersediaan package tetap harus dikonfirmasi di Play Console sebelum publikasi pertama. Namespace Kotlin internal tetap `id.berkahtigaputeri.basicpos` agar tidak perlu memindahkan source package. Pastikan ID tersedia dan belum dipakai aplikasi yang sudah dipublikasikan di Play Console; set GitHub Actions Repository Variable `BTP_APPLICATION_ID` persis ke ID tersebut sebelum signed release. Jangan mengubah applicationId setelah publikasi pertama.

## Riwayat dan review

- [PR #1 — Android foundation](https://github.com/berkah-pos/btp/pull/1), [PR #2 — koreksi dokumentasi pasca-merge](https://github.com/berkah-pos/btp/pull/2), dan [PR #3 — koreksi Android SDK/CI](https://github.com/berkah-pos/btp/pull/3) telah merged pada 27 November 2026.
- [PR #4 — hardening fondasi, backup, Room migration, POS checkout, dan aksesibilitas](https://github.com/berkah-pos/btp/pull/4) tetap **open, draft, dan belum merged**.
- [PR #81 — fondasi data Offline QRIS Reconciliation](https://github.com/berkah-pos/btp/pull/81) dan [PR #80 — layar Compose serta route navigasi](https://github.com/berkah-pos/btp/pull/80) telah merged.
- [PR #85 — Prompts 1–4: PDF Ringkasan, secure sharing, dan verifikasi](https://github.com/berkah-pos/btp/pull/85) telah merged; implementasi PDF saat ini berada di main. [PR #82](https://github.com/berkah-pos/btp/pull/82) dan [PR #83](https://github.com/berkah-pos/btp/pull/83) ditutup sebagai duplikat yang telah digantikan PR #85.
- [PR #86 — status pembayaran pending QRIS di Ringkasan](https://github.com/berkah-pos/btp/pull/86) telah merged. Tree main saat ini tervalidasi oleh Android CI #871 serta #870 dan POS/Room #687 pada tree SHA yang sama.
- PR #4 tetap draft dan belum merged.

## Cloud build

Workflow memakai GitHub-hosted `ubuntu-24.04`, JDK 17, AGP 9.3.1, Kotlin/Compose Compiler 2.4.21, KSP 2.3.14, Android SDK API 37.1, Build Tools 36.0.0, dan Gradle 9.7.0.

Toolchain CI yang terkonfigurasi menggunakan GitHub-hosted ubuntu-24.04, JDK 17, AGP 9.3.1, Kotlin/Compose Compiler 2.4.21, KSP 2.3.14, Android SDK API 37.1, Build Tools 36.0.0, dan Gradle 9.7.0. Run #870 memvalidasi build pada tree yang sama dengan main; Android CI #125 dan POS/Room #75 adalah bukti historis dari source head sebelumnya.

Catatan lint tiga warning dan nol error berasal dari Run #125 dan merupakan bukti historis, bukan hasil lint terbaru.

Dependency verification: gradle/verification-metadata.xml sekarang berada dalam version control. Konfigurasinya verify-metadata=true dan verify-signatures=false; checksum pinning bukan autentikasi tanda tangan publisher. Android CI #870 berhasil menjalankan quality gates terhadap dependency hashes yang ditinjau. Job terpisah Clean strict dependency verification dilewati pada event pull request; status job tersebut belum terverifikasi.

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

Payload JSON schema versi 10 diekspor ke file `.btpbackup` terenkripsi AES-256-GCM. Kunci diturunkan melalui PBKDF2-HMAC-SHA256 600.000 iterasi dari kata sandi 12–128 karakter yang dipilih pengguna; aplikasi tidak menyimpan atau memulihkan kata sandi. Payload memuat profil toko, kategori, produk, stok/nilai persediaan, transaksi beserta status pembayaran, pembelian, biaya, penyesuaian, retur, batch/entri statement QRIS yang dinormalisasi, catatan rekonsiliasi, dan ambang stok rendah. Restore menerima backup versi 2–10; transaksi legacy tanpa `paymentStatus` dipulihkan sebagai `PAID`. File JSON plaintext lama masih dapat dipulihkan tetapi tidak dienkripsi. Data QRIS dan transaksi demo tetap dipisahkan dari data produksi. Rekonsiliasi QRIS V1 menggunakan pencatatan statement manual; aplikasi tidak mengimpor file laporan atau menyimpan kredensial bank. Automatic Android backup dan transfer perangkat dikecualikan melalui manifest serta aturan backup legacy/Android 12+. File backup dan kata sandi harus disimpan secara terpisah.

## Repository public

Repository ini public. Standard GitHub-hosted runners untuk public repository tidak dikenai biaya menit runner, tetapi artifact storage tetap memiliki kuota dan retensi. Jangan commit signing keystore, password, token, atau data usaha nyata.
