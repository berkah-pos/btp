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

## Validasi cloud historis — snapshot 16 Desember 2026

- **Snapshot Android `main` pada 16 Desember 2026:** commit [`638ab9b9ef777fe69d12e18b110fd5c5c7ecf3f6`](https://github.com/berkah-pos/btp/commit/638ab9b9ef777fe69d12e18b110fd5c5c7ecf3f6), tree `11a86a471a7517ed78011198e38a19667420e322`.
- **Android CI #1101** pada push ke commit/tree tersebut: **success** — [workflow run](https://github.com/berkah-pos/btp/actions/runs/49700398424).
- POS/Room Instrumentation berjalan pada pull request atau workflow dispatch, bukan pada setiap push ke main. Run #687 dan hasil Room v5 dari run #870 adalah bukti historis untuk snapshot sebelumnya; keduanya tidak membuktikan hasil pada source tree `11a86a471a7517ed78011198e38a19667420e322`.
- Run #1101 adalah bukti historis untuk snapshot sumber yang disebutkan di atas, bukan bukti build pada HEAD saat ini. Build CI bukan pengganti APK Production bertanda tangan, checksum, uji instalasi/update, atau acceptance perangkat fisik. Distribusi yang dipilih adalah direct signed APK; tidak ada publikasi Google Play.


## Validasi Android main terkini — 26 Desember 2026

- Android `main` setelah merge PR #178: [`437c9182bda75022e26724b91db32f9559761ead`](https://github.com/berkah-pos/btp/commit/437c9182bda75022e26724b91db32f9559761ead).
- Android post-merge CI [run 51937009172](https://github.com/berkah-pos/btp/actions/runs/51937009172): **SUCCESS** pada commit `437c9182bda75022e26724b91db32f9559761ead`.
- Job unit tests, lint, release-bundle, Actions security-policy validation, runtime dependency inventory, unsigned AAB checks dan 16 KB alignment: **SUCCESS** ([job 160578765178](https://github.com/berkah-pos/btp/actions/runs/51937009172/job/160578765178)).
- Clean strict dependency verification: **SUCCESS** ([job 160580873322](https://github.com/berkah-pos/btp/actions/runs/51937009172/job/160580873322)).
- Room v1/v5 historical schema-generation steps and Room v3 baseline writer were **SKIPPED**; signed direct-APK candidate was **SKIPPED**. Skipped jobs are not PASS.
- Hasil ini adalah bukti source/CI. Ini bukan Production Signed APK, bukan bukti sertifikat penanda tangan atau hosting HTTPS, dan bukan acceptance perangkat fisik. Jangan menyatakan APK Production telah dibuat atau dipublikasikan.

## Keputusan teknis

- Room memakai schema versi 8 dengan migrasi berantai `1 → 2 → 3 → 4 → 5 → 6 → 7 → 8`. Migrasi 7 → 8 menambahkan `previousInventoryValueRupiah` dan `nextInventoryValueRupiah`, mempertahankan HPP historis yang tidak diketahui sebagai `NULL`, dan membuat `STOCK_BASELINE` satu kali untuk stok positif yang belum mempunyai catatan `OPENING`. Penghapusan produk ditolak selama kuantitas atau nilai persediaan masih tersisa.
- Checkout menyimpan header transaksi, item snapshot, pengurangan stok, dan snapshot profil toko dalam satu transaksi Room.
- Backup JSON versi 10 mengekspor status pembayaran, batch/entri statement QRIS, catatan rekonsiliasi, dan nilai carrying persediaan sebelum/sesudah. Restore menerima format versi 2–10; backup legacy tanpa `paymentStatus` dipulihkan sebagai `PAID`. Field carrying baru opsional pada backup v2–v9. Validator memeriksa relasi, nominal, duplikasi ID/SKU/barcode/nomor transaksi, dan overflow sebelum restore.
- Riwayat transaksi memakai query terbatas 50 baris per tahap tampilan; tindakan **Muat lebih banyak transaksi** memperluas hasil tanpa menghapus histori. Urutan menggunakan waktu transaksi menurun dengan ID sebagai tie-breaker; jumlah seluruh hasil/status tetap dihitung terpisah dari jumlah baris yang sedang dimuat.
- PDF Ringkasan di `cache/reports` dibersihkan pada startup bila file cocok dengan pola nama laporan dan telah berumur sedikitnya 30 hari. Cleanup tidak dijadwalkan di background, tidak berjalan saat Sharesheet handoff, serta tidak menyentuh backup pilihan pengguna atau gambar QRIS.
- Room dan Preferences DataStore tidak berbagi satu transaksi ACID. Restore memakai kompensasi preference dan satu operation gate aplikasi untuk menyerialkan backup/restore dengan mutasi profil dan ambang stok.
- Backup baru `.btpbackup` memakai AES-256-GCM dengan kunci PBKDF2-HMAC-SHA256 600.000 iterasi dan kata sandi 12–128 karakter. Kata sandi tidak disimpan dan tidak dapat dipulihkan. JSON legacy versi 2–10 tetap dapat dipulihkan tetapi tidak dienkripsi.

## Identitas aplikasi

Application ID Production adalah id.co.berkahtigaputeri.btp; namespace Kotlin internal tetap id.berkahtigaputeri.basicpos. Pertahankan keduanya. Production Signed APK harus mempertahankan sertifikat perusahaan yang sama pada setiap update. QA Preview memakai Application ID yang sama dengan sertifikat QA terpisah dan clean-install-only; QA tidak boleh dipasang di atas Production. Untuk kembali ke Production, uninstall QA terlebih dahulu (data QA terhapus), lalu install Production Signed APK. Tidak diperlukan Google Play Console. Android Developer Verification adalah gate kebijakan terpisah.

## Riwayat dan review

- [PR #1 — Android foundation](https://github.com/berkah-pos/btp/pull/1), [PR #2 — koreksi dokumentasi pasca-merge](https://github.com/berkah-pos/btp/pull/2), dan [PR #3 — koreksi Android SDK/CI](https://github.com/berkah-pos/btp/pull/3) telah merged pada 27 November 2026.
- [PR #4 — hardening fondasi, backup, Room migration, POS checkout, dan aksesibilitas](https://github.com/berkah-pos/btp/pull/4) telah merged pada 29 November 2026.
- [PR #81 — fondasi data Offline QRIS Reconciliation](https://github.com/berkah-pos/btp/pull/81) dan [PR #80 — layar Compose serta route navigasi](https://github.com/berkah-pos/btp/pull/80) telah merged.
- [PR #85 — Prompts 1–4: PDF Ringkasan, secure sharing, dan verifikasi](https://github.com/berkah-pos/btp/pull/85) telah merged; implementasi PDF saat ini berada di main. [PR #82](https://github.com/berkah-pos/btp/pull/82) dan [PR #83](https://github.com/berkah-pos/btp/pull/83) ditutup sebagai duplikat yang telah digantikan PR #85.
- [PR #86 — status pembayaran pending QRIS di Ringkasan](https://github.com/berkah-pos/btp/pull/86) telah merged. Pada 16 Desember 2026, snapshot `main` commit 638ab9b9ef777fe69d12e18b110fd5c5c7ecf3f6 / tree 11a86a471a7517ed78011198e38a19667420e322 tervalidasi oleh Android CI #1101. Run POS/Room #687 berasal dari snapshot terdahulu dan dicatat sebagai bukti historis.
- PR #4 merged pada 29 November 2026; status ini sudah tidak lagi draft atau open.

## Cloud build

Workflow memakai GitHub-hosted `ubuntu-24.04`, JDK 17, AGP 9.3.1, Kotlin/Compose Compiler 2.4.21, KSP 2.3.14, Android SDK API 37.1, Build Tools 36.0.0, dan Gradle 9.7.0.

Toolchain CI yang terkonfigurasi menggunakan GitHub-hosted ubuntu-24.04, JDK 17, AGP 9.3.1, Kotlin/Compose Compiler 2.4.21, KSP 2.3.14, Android SDK API 37.1, Build Tools 36.0.0, dan Gradle 9.7.0. Android CI #1101 memvalidasi debug/unit/lint pipeline pada snapshot main yang dipin di atas. Android CI #870/#125 serta POS/Room #687/#75 adalah bukti historis dari source head sebelumnya dan tidak membuktikan build atau tes pada source saat ini.

Catatan lint tiga warning dan nol error berasal dari Run #125 dan merupakan bukti historis, bukan hasil lint terbaru. Rincian build 16 KB, Bundletool unsigned AAB, dan dependency graph pada run lama tetap berada di laporan workflow masing-masing.

Dependency verification: gradle/verification-metadata.xml berada dalam version control. Konfigurasinya verify-metadata=true dan verify-signatures=false; checksum pinning bukan autentikasi tanda tangan publisher. Android CI #870 berhasil menjalankan quality gates terhadap dependency hashes yang ditinjau pada source terdahulu. Job terpisah Clean strict dependency verification dilewati pada event pull request tersebut; statusnya tetap belum diverifikasi untuk release build yang akan dipublikasikan.

## Konfigurasi promosi dan dukungan

GitHub Actions Repository Variables opsional:
- `BTP_SAAS_URL`: variabel opsional untuk tautan HTTPS eksternal yang ditampilkan aplikasi; bukan endpoint sinkronisasi POS atau aktivasi backend POS.
- `BTP_SUPPORT_EMAIL`: email dukungan resmi. Nomor telepon dukungan publik dikonfigurasi sebagai +6288298980621.

BTP_SAAS_URL tetap kosong secara default. Nilai ini hanya mengatur tautan eksternal opsional; tidak mengaktifkan akun POS, sinkronisasi data, atau layanan cloud POS. BTP_SUPPORT_EMAIL dapat mengganti email dukungan; jika tidak disetel atau kosong, build memakai admin@berkahtigaputeri.co.id. Nomor telepon dukungan publik pada build saat ini: +6288298980621. Pemilik wajib memastikan kedua kanal kontak aktif dan dipantau.

## Dokumentasi

- [Standar permanen instalasi, signing, update APK QA, dan preservasi data](docs/QA_APK_SIGNING_AND_DATA_PRESERVATION.md)
- [Workflow QA Preview clean-install-only](.github/workflows/qa-apk.yml)
- [Arsitektur](docs/ARSITEKTUR.md)
- [Kebijakan Privasi — draf](docs/PRIVACY_POLICY.md)
- [Syarat dan Ketentuan](docs/TERMS_OF_SERVICE.md)
- [Direct APK release process and version ledger](docs/RELEASE_PROCESS.md)
- [Android data handling review — distribusi direct APK](docs/ANDROID_DATA_HANDLING_REVIEW_DIRECT_APK.md)
- [Arsip historis Google Play Data Safety source review — tidak berlaku untuk distribusi saat ini](docs/DATA_SAFETY_REVIEW.md)
- [Release process](docs/RELEASE_PROCESS.md)
- [Android signed direct-APK readiness dan internal version gate](docs/ANDROID_SIGNED_RELEASE_READINESS.md)
- [Agent Prompt Releases — termasuk kajian Android Developer Verification Prompt 11](docs/AGENT_PROMPT_RELEASES.md)

- [Fresh autonomous Android PR Auto-Repair design — BTP only](docs/ANDROID_AUTONOMOUS_PR_AUTO_REPAIR.md)
- [Owner runbook: main-branch protection and GitHub Actions security — both repositories](docs/MAIN_BRANCH_PROTECTION_RUNBOOK.md)
- [Historical Auto-Repair Worker note — superseded, do not deploy](docs/ANDROID_PR_REPAIR_WORKER.md)

## Backup dan privasi

Payload JSON schema versi 10 diekspor ke file `.btpbackup` terenkripsi AES-256-GCM. Kunci diturunkan melalui PBKDF2-HMAC-SHA256 600.000 iterasi dari kata sandi 12–128 karakter yang dipilih pengguna; aplikasi tidak menyimpan atau memulihkan kata sandi. Payload memuat profil toko, kategori, produk, stok/nilai persediaan, transaksi beserta status pembayaran, pembelian, biaya, penyesuaian, retur, batch/entri statement QRIS yang dinormalisasi, catatan rekonsiliasi, dan ambang stok rendah. Restore menerima backup versi 2–10; transaksi legacy tanpa `paymentStatus` dipulihkan sebagai `PAID`. File JSON plaintext lama masih dapat dipulihkan tetapi tidak dienkripsi. Data QRIS dan transaksi demo tetap dipisahkan dari data produksi. Rekonsiliasi QRIS V1 menggunakan pencatatan statement manual; aplikasi tidak mengimpor file laporan atau menyimpan kredensial bank. Automatic Android backup dan transfer perangkat dikecualikan melalui manifest serta aturan backup legacy/Android 12+. File backup dan kata sandi harus disimpan secara terpisah.

## Repository public

Repository ini public. Standard GitHub-hosted runners untuk public repository tidak dikenai biaya menit runner, tetapi artifact storage tetap memiliki kuota dan retensi. Jangan commit signing keystore, password, token, atau data usaha nyata.
