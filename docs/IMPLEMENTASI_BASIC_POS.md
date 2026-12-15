# Implementasi BERKAH POS — BERKAH TIGA PUTERI

Status: blueprint teknis untuk proyek Android yang ada, bukan spesifikasi aplikasi baru dari nol.

## 1. Identitas dan stack

- Nama aplikasi: **BERKAH POS**
- Tagline merek: **Kelola Lebih Cerdas. Berkembang Lebih Luas.**
- Brand/penerbit: **BERKAH TIGA PUTERI**
- Domain perusahaan: `berkahtigaputeri.co.id`
- Android application ID: `id.co.berkahtigaputeri.btp`
- Kotlin namespace: `id.berkahtigaputeri.basicpos`
- Native Android: Kotlin, Jetpack Compose, Material 3
- Architecture: MVVM + Repository
- Database utama: Room / SQLite lokal
- Preferences: Preferences DataStore
- Minimum Android: API 24
- Target Android: API 36
- Compile SDK: API 37.1
- Build: AGP 9.3.1, Gradle 9.7.0, JDK 17, Kotlin 2.4.21

Application ID domain-based sudah menjadi konfigurasi build. Ini **belum membuktikan** ID sudah dibuat/direservasi di Play Console; verifikasi ketersediaan tetap harus dilakukan saat akun developer yang sah membuat aplikasi pertama kali. Jangan mengganti application ID setelah publikasi.

## 2. Arsitektur dan alur data

`Compose Screen → ViewModel → PosRepository → PosRepositoryImpl → PosDao → Room`

Room adalah source of truth untuk profil toko, kategori, produk, stok, header transaksi, dan item struk. Preferences DataStore hanya menyimpan preferensi ringan, saat ini ambang stok rendah. AppContainer manual menghubungkan dependency; belum perlu Hilt/Dagger.

BERKAH POS adalah **offline-first**. Tidak ada login, signup SaaS, remote sync, atau API backend yang diaktifkan saat ini. Bagian SaaS di Pengaturan adalah informasi yang hanya membuka URL HTTPS jika URL asli sudah dikonfigurasi; itu bukan signup flow palsu.

## 3. Perilaku POS yang sudah ada

- CRUD produk: nama wajib, SKU opsional, harga Rupiah, stok, kategori.
- Kategori sederhana.
- Kasir dan keranjang; baris produk duplikat diagregasi.
- Subtotal, diskon nominal Rupiah, pajak nominal Rupiah, total, pembayaran, dan kembalian.
- Checkout memvalidasi stok terkini dan menyimpan pengurangan stok, header transaksi, serta item struk pada satu transaksi Room.
- Snapshot nama/SKU/harga produk dan profil toko menjaga struk lama tidak berubah saat master data diperbarui.
- Dashboard: penjualan hari ini, jumlah transaksi, produk, dan stok rendah.
- Riwayat transaksi dan detail/berbagi struk.
- Backup/restore manual melalui Android Storage Access Framework; ekspor baru menggunakan `.btpbackup` terenkripsi AES-256-GCM dan restore tetap menerima JSON plaintext legacy v2–v10 setelah validasi payload.

Diskon dan pajak yang ada berupa nominal, bukan persen dan bukan perhitungan pajak otomatis. Nilai uang disimpan sebagai integer Long Rupiah; arithmetic overflow ditolak.

## 4. Privasi dan Data Safety

Data toko, produk, kategori, SKU, harga, stok, transaksi, item struk, dan preferensi disimpan lokal di Room/DataStore. Release manifest yang diaudit tidak meminta INTERNET; dependency review tidak menemukan Firebase, analytics, crash-reporting, ad SDK, atau HTTP client.

Ekspor backup baru dilakukan setelah pengguna memilih lokasi dan menetapkan kata sandi 12–128 karakter. Payload JSON schema v10 dienkripsi AES-256-GCM dengan kunci PBKDF2-HMAC-SHA256 600.000 iterasi. Kata sandi tidak disimpan dan tidak dapat dipulihkan; simpan file dan kata sandi secara terpisah. JSON plaintext legacy tetap didukung tetapi tidak dienkripsi. Berbagi struk diteruskan melalui chooser Android ke aplikasi yang dipilih pengguna.

Dokumen Syarat dan Ketentuan versi 1.2 telah diperbarui pada `docs/TERMS_OF_SERVICE.md` dan dipublikasikan di https://berkahtigaputeri.co.id/syarat-ketentuan/. Dokumen Kebijakan Privasi di repository Android ini masih berupa draf; gunakan kebijakan privasi publik versi terbaru pada website sampai dokumen internal diselaraskan. Data Safety form harus sesuai binary final dan seluruh SDK transitif; dokumen review bukan pengganti form Play Console.


## 4. Costing persediaan dan laporan laba-rugi

- Form Produk memisahkan **modal rata-rata** dan **harga jual kasir**. Produk baru dengan stok awal wajib memiliki modal awal; baseline untuk stok warisan hanya dapat diisi selama nilai persediaannya belum diketahui.
- Harga modal rata-rata adalah nilai tampilan yang diturunkan dari `inventoryValueRupiah / stockQuantity`. Nilai persediaan total disimpan sebagai integer Rupiah. Setiap checkout mengeluarkan proporsi nilai persediaan dan menyimpan snapshot `lineCostRupiah` yang exact pada baris transaksi; unit average yang dibulatkan bukan dasar HPP.
- Pembelian stok dan landed cost menambah nilai aset persediaan. Biaya tambahan dialokasikan proporsional pada nilai baris pembelian. Pembelian bukan biaya laba-rugi sampai barang terjual.
- Diskon dan pajak transaksi dialokasikan dan disimpan per item untuk perhitungan retur parsial. Pajak yang dipungut tidak dianggap pendapatan.
- Retur dapat mengembalikan sebagian jumlah. HPP hanya dibalik ketika item benar-benar direstock; jika tidak restock, HPP tetap sebagai biaya barang yang tidak kembali ke persediaan.
- Biaya operasional dapat dicatat dan dibatalkan secara audit (soft void). Kehilangan/rusak stok dicatat terpisah sebagai kerugian persediaan.
- Laporan mendukung periode harian, mingguan, bulanan, dan rentang kustom. Laba yang ditampilkan adalah laba operasional sebelum pajak penghasilan dan belum mencakup biaya yang tidak dicatat pengguna.
- Produk/penjualan lama yang tidak memiliki nilai modal tetap ditandai belum diketahui. Checkout legacy tetap bisa berlangsung, tetapi laporan menampilkan status sementara sampai baseline stok yang masih ada dilengkapi; HPP historis tidak dibuat-buat.

Rumus operasional:

- Penjualan bersih = penjualan kotor − diskon − retur.
- Laba kotor = penjualan bersih − HPP bersih.
- Laba operasional = laba kotor − biaya operasional − kerugian persediaan.

Semua nominal uang menggunakan integer Rupiah `Long` dan pemeriksaan overflow. Semua data tersimpan lokal di Room; tidak ada model AI generatif atau layanan jarak jauh dalam modul finansial.

## 5. Struktur proyek pada blueprint awal

```text
btp/
├── .github/workflows/
│   ├── android-ci.yml
│   ├── ci-admission-check.yml
│   └── room-migration-tests.yml
├── app/
│   ├── build.gradle.kts
│   ├── proguard-rules.pro
│   ├── schemas/
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── java/id/berkahtigaputeri/basicpos/
│       │   │   ├── BerkahPosApplication.kt
│       │   │   ├── MainActivity.kt
│       │   │   ├── core/money/
│       │   │   │   ├── Rupiah.kt
│       │   │   │   └── RupiahFormatter.kt
│       │   │   ├── data/
│       │   │   │   ├── backup/
│       │   │   │   │   ├── PosBackupOperationGate.kt
│       │   │   │   │   ├── PosBackupPayloadDecoder.kt
│       │   │   │   │   ├── PosBackupRestoreCoordinator.kt
│       │   │   │   │   ├── PosBackupService.kt
│       │   │   │   │   └── PosBackupValidator.kt
│       │   │   │   ├── local/
│       │   │   │   │   ├── BerkahPosDatabase.kt
│       │   │   │   │   ├── dao/PosDao.kt
│       │   │   │   │   └── entity/PosEntities.kt
│       │   │   │   ├── preferences/UserPreferencesRepository.kt
│       │   │   │   └── repository/PosRepositoryImpl.kt
│       │   │   ├── domain/
│       │   │   │   ├── model/
│       │   │   │   │   ├── CheckoutCalculator.kt
│       │   │   │   │   └── PosModels.kt
│       │   │   │   └── repository/PosRepository.kt
│       │   │   ├── navigation/PosNavigation.kt
│       │   │   └── ui/
│       │   │       ├── cashier/{CashierScreen.kt,CashierViewModel.kt}
│       │   │       ├── dashboard/{DashboardScreen.kt,DashboardViewModel.kt}
│       │   │       ├── products/{ProductsScreen.kt,ProductsViewModel.kt}
│       │   │       ├── settings/{SettingsScreen.kt,SettingsViewModel.kt}
│       │   │       ├── transactions/{TransactionsScreen.kt,TransactionsViewModel.kt}
│       │   │       └── theme/{Color.kt,Theme.kt,Type.kt}
│       │   └── res/
│       │       ├── drawable/
│       │       ├── mipmap-anydpi/
│       │       ├── mipmap-anydpi-v26/
│       │       ├── values/{colors.xml,strings.xml,styles.xml}
│       │       └── xml/{backup_rules.xml,data_extraction_rules.xml}
│       ├── test/java/id/berkahtigaputeri/basicpos/
│       │   ├── core/money/{RupiahTest.kt,RupiahFormatterTest.kt}
│       │   ├── data/backup/
│       │   │   ├── PosBackupOperationGateTest.kt
│       │   │   ├── PosBackupPayloadDecoderTest.kt
│       │   │   ├── PosBackupRestoreCoordinatorTest.kt
│       │   │   └── PosBackupValidatorTest.kt
│       │   └── domain/model/CheckoutCalculatorTest.kt
│       └── androidTest/java/id/berkahtigaputeri/basicpos/
│           ├── data/local/BerkahPosDatabaseMigrationTest.kt
│           └── data/repository/PosRepositoryCheckoutTest.kt
├── docs/
│   ├── ARSITEKTUR.md
│   ├── DATA_SAFETY_REVIEW.md
│   ├── IMPLEMENTASI_BASIC_POS.md
│   ├── PLAY_STORE_CHECKLIST.md
│   ├── PRIVACY_POLICY.md
│   ├── RELEASE_PROCESS.md
│   ├── STORE_LISTING.md
│   ├── TERMS_OF_SERVICE.md
│   └── store-assets/{app-icon.svg,feature-graphic.svg}
├── gradle/
│   ├── libs.versions.toml
│   └── wrapper/gradle-wrapper.properties
├── scripts/
│   ├── check-native-libraries-16kb.sh
│   └── validate-dependency-baseline.py
├── build.gradle.kts
├── gradle.properties
├── settings.gradle.kts
└── README.md
```

Pohon di atas adalah snapshot struktur POS saat blueprint awal ditulis, bukan inventaris lengkap `main` pada 4 Desember 2026. Modul tambahan Profit Intelligence yang sekarang terintegrasi dijelaskan pada bagian “Profit Intelligence — status implementasi terintegrasi” di bawah. File inti tersebut sudah berisi implementasi utuh; bukan skeleton yang menunggu ditulis ulang:

- Domain dan checkout: `domain/model/PosModels.kt`, `CheckoutCalculator.kt`
- Room: `data/local/entity/PosEntities.kt`, `dao/PosDao.kt`, `BerkahPosDatabase.kt`
- Repository dan checkout atomik: `data/repository/PosRepositoryImpl.kt`
- UI/logic: seluruh screen dan ViewModel pada `ui/`
- Backup: semua file dalam `data/backup/`
- Pengujian POS/Profit Intelligence kini mencakup test domain, DAO/repository, migration Room, ViewModel, Compose UI, checkout, expense persistence, QRIS Static, dan navigasi; daftar serta hasil current-head dicatat pada laporan Tahap 7.

## 6. Validasi yang teramati — source terkini

- Source main saat ini: commit `585f5ac86fd0e3e53089b6d0512098e39161cbb2`, tree `d594636a6c994ce2f690cbf5353539211450b126`.
- Android CI [#871](https://github.com/berkah-pos/btp/actions/runs/48736491563) pada push ke main selesai **success**.
- Android CI [#870](https://github.com/berkah-pos/btp/actions/runs/48735024073) selesai **success** pada commit PR `9c8aa253f70fbbb779c02840a6ff21ea3430456a`, dengan tree SHA yang sama persis dengan main. Quality gates terhadap dependency hashes yang ditinjau lulus, debug build/lint job sukses, merged release manifest dan runtime dependency inventory terkumpul, serta audit alignment 16 KB lulus.
- Run #870 membangun kandidat AAB unsigned dan Bundletool memvalidasinya; konfigurasi `PAGE_ALIGNMENT_16K` hadir dan pemeriksaan native ELF 16 KB berhasil. SHA-256 kandidat: `ef8783448a8290ec255ebc4701d74bd54cfa13e800f4acf36e998b7962895916`. Upload AAB dan signing dilewati pada event pull request. Kandidat unsigned bukan release siap Play Console.
- POS and Room Instrumentation [#687](https://github.com/berkah-pos/btp/actions/runs/48735024192) selesai **success** pada emulator API 36 dan tree SHA yang sama. Job pengujian berhasil serta mengunggah [laporan migrasi Room](https://github.com/berkah-pos/btp/actions/runs/48735024192/artifacts/16496722977) dan [screenshot emulator](https://github.com/berkah-pos/btp/actions/runs/48735024192/artifacts/16496787834).
- Artefak Android CI: [debug APK, JUnit/lint reports dan audit](https://github.com/berkah-pos/btp/actions/runs/48735024073/artifacts/16496661405), [Play Store assets](https://github.com/berkah-pos/btp/actions/runs/48735024073/artifacts/16496681349), serta [Room v5 KSP schema](https://github.com/berkah-pos/btp/actions/runs/48735024073/artifacts/16497120093).

Hasil historis Android CI #125 dan instrumentation #75 tetap merupakan bukti untuk source head lama, bukan validasi terbaru. CI pada tree saat ini tidak membuktikan signed release, instalasi perangkat fisik, atau status submission Play Console.

## 7. Batch pekerjaan lanjutan

### Batch 2 — onboarding dan uji UI
- First-run profile setup dan panduan input produk pertama.
- Empty-state yang eksplisit untuk katalog, keranjang, riwayat.
- UI/instrumentation flow: launch → create product → checkout → receipt → history.
- Uji layout pada layar kecil, rotasi, process recreation, dan accessibility.

### Batch 3 — promosi SaaS yang nyata
- Aktifkan external link hanya setelah URL HTTPS resmi hidup dan kontennya diverifikasi.
- Landing page menjelaskan perbedaan Basic vs SaaS, manfaat, proses pendaftaran, kontak resmi, dan biaya yang berlaku.
- Jangan tampilkan signup atau pembayaran yang tidak benar-benar berfungsi.

### Batch 4 — integrasi SaaS (setelah API tersedia)
- OpenAPI contract, auth/token lifecycle, tenant/store identity, sync outbox, idempotency, retry/backoff, cursor, conflict policy, dan opt-in.
- Retensi, penghapusan akun/data, TLS, dan Data Safety review sebelum menambah jalur data jaringan.

### Batch 5 — rilis Google Play
- Privacy Policy publik HTTPS dan Syarat dan Ketentuan v1.1 sudah tersedia. Untuk kesiapan Google Play, lanjutkan sinkronisasi dokumen privasi internal serta kelengkapan Data Safety, Ads, content rating, target audience, dan screenshot aktual.
- Buat akun developer Organization melalui perwakilan resmi perusahaan yang memenuhi persyaratan usia Google; siapkan D-U-N-S, dokumen legal, identitas authorized representative, payments profile, email, telepon, dan website organisasi.
- Konfirmasi application ID saat membuat app di Play Console.
- Buat upload key dan simpan hanya di GitHub Environment Secrets; bangun signed AAB, periksa signature/certificate, lalu internal testing dan Pre-launch Report.

## 8. Blocker yang belum boleh dianggap selesai

- Application ID sudah dipatok di Gradle dan tercantum di merged release manifest, tetapi belum dikonfirmasi tersedia/terdaftar di Play Console.
- Developer Organization account dan identitas organisasi belum diverifikasi.
- D-U-N-S serta dokumen badan usaha/perwakilan belum diverifikasi.
- Kebijakan Privasi publik dan email/telepon dukungan sudah tersedia; alamat korespondensi tidak dipublikasikan dan URL SaaS belum dikonfigurasi. Dokumen Kebijakan Privasi internal masih perlu diselaraskan dengan versi publik.
- Build #125 mencatat `BTP_SAAS_URL` dan `BTP_SUPPORT_EMAIL` kosong, jadi tautan SaaS/email tidak aktif.
- Upload keystore belum disiapkan; AAB masih unsigned.
- Screenshot perangkat fisik dan Pre-launch Report belum tersedia.

## 9. Referensi resmi

- Android application ID / namespace: https://developer.android.com/build/configure-app-module
- Google Play target API: https://support.google.com/googleplay/android-developer/answer/11926878
- Play Data Safety and Privacy Policy: https://support.google.com/googleplay/android-developer/answer/10144311
- Organization account information: https://support.google.com/googleplay/android-developer/answer/13628312
- Developer identity verification: https://support.google.com/android-developer-console/answer/16641416


## Analisis Pertumbuhan Penjualan — implementasi lokal

Dashboard menampilkan indikator Open–Close Harian (7 candle), Mingguan (8 candle), atau Bulanan (12 candle). Candle menggunakan skala Rupiah bersama untuk seluruh riwayat dan hanya menggambar badan di antara posisi Open dan Close. Tidak ada wick High/Low. Pemilihan candle menampilkan rentang waktu lokal eksklusif, omzet pembanding/terpilih, selisih, pertumbuhan, jumlah transaksi, dan rata-rata omzet per transaksi bila tersedia.

Definisi analitik: `omzet = subtotalRupiah - discountRupiah`, yakni omzet setelah diskon sebelum pajak. Definisi KPI dashboard lama yang menjumlahkan `totalRupiah` tetap dipertahankan dan labelnya menjelaskan total transaksi termasuk pajak. Agregasi omzet baru dan hitungan transaksi berasal dari query Room yang sama, memakai filter waktu `[startInclusive, endExclusive)` dan indeks `createdAtEpochMillis`.

Semua kalender menggunakan zona waktu lokal perangkat. Minggu dimulai Senin. Hari/minggu/bulan yang masih berjalan dibandingkan sampai cutoff lokal yang ekuivalen; cutoff memakai batas eksklusif dan transaksi tepat pada waktu pengamatan disertakan. Untuk bulan berjalan yang melampaui panjang bulan pembanding, kedua sisi dibatasi pada jumlah hari penuh yang sama. Perhitungan periode dapat diberi waktu dan zona waktu eksplisit untuk pengujian.

Persentase menggunakan `BigDecimal` satu desimal dengan `HALF_UP`; nominal menggunakan integer Rupiah `Long`. Baseline nol menghasilkan status tidak berlaku, bukan infinity atau pertumbuhan palsu. Nilai Close nol terhadap Open positif menghasilkan -100%.

Mesin **Insight Penjualan / Analisis Otomatis lokal** adalah aturan deterministik, tidak memakai model generatif dan tidak membutuhkan internet. Ia menggunakan omzet, jumlah transaksi, nilai rata-rata per transaksi, dan arah histori yang didukung data. Rekomendasi harus merujuk pada metrik terukur. Sistem menampilkan “Data belum cukup untuk menghasilkan analisis yang dapat diandalkan.” ketika bukti belum memadai.

Batasan: data transaksi belum memiliki status pembatalan, retur/refund, HPP, kategori historis pada item, atau distribusi diskon per item. Maka metrik ini bukan laba/keuntungan, bukan omzet setelah retur, dan tidak dapat menjelaskan penyebab kenaikan maupun mengatribusikan omzet pada produk. Tidak ada data transaksi contoh yang dibuat oleh fitur ini; katalog produk contoh tidak dihitung sebagai penjualan.

Pada saat modul analitik ini pertama kali ditambahkan, perubahan hanya menambah query baca Room, projection, model, repository Flow, ViewModel, Canvas Compose, dan pengujian; entity, migrasi, serta backup JSON tidak diubah. Versi Room/backup saat ini tercantum pada bagian keputusan teknis terkini.

## Level 2 — Prediksi & Pemantauan Penjualan

Dashboard menambahkan prediksi omzet tujuh hari lengkap berikutnya, estimasi laju penjualan dan cakupan stok bersyarat, serta kandidat pola penjualan tidak biasa. Fitur menghitung secara lokal dari transaksi tersimpan; tidak menggunakan API AI generatif, model ML terlatih, backend, Firebase, analytics, maupun izin INTERNET. Detail metode, aturan kesiapan data, batasan, dan pengujian dijelaskan dalam PREDIKSI_PEMANTAUAN_PENJUALAN.md.

Omzet Level 2 tetap subtotalRupiah - discountRupiah, setelah diskon dan sebelum pajak. Definisi KPI lama yang menggunakan total transaksi tidak berubah. Prediksi tidak dibuat saat data kurang dari 56 hari kalender lengkap dan berurutan. Estimasi cakupan stok memerlukan jendela transaksi lengkap 28 hari dan penjualan pada minimal tiga tanggal berbeda; perhitungan tidak mengetahui penerimaan stok maupun koreksi stok. Kandidat anomali hanya menunjukkan deviasi statistik dan harus ditafsirkan manusia.

Pada saat fitur ini pertama kali ditambahkan, implementasi hanya menambah query baca/proyeksi Room; entity, file schema, migrasi, dan JSON backup tidak diubah. Versi Room/backup saat ini tercantum pada bagian keputusan teknis terkini.


## Profit Intelligence — status implementasi terintegrasi

Modul Profit Intelligence sudah menjadi bagian dari aplikasi Android BERKAH POS; bukan layanan SaaS terpisah. Jalur aplikasi adalah `DashboardScreen` → `PosNavigation` route `profit-intelligence` → `ProfitIntelligenceViewModel` → `ProfitIntelligenceUseCases` → `ProfitIntelligenceRepositoryImpl` → `PosDao` → Room. `BerkahPosApplication` mendaftarkan use case pada runtime produksi dan demo dengan database terpisah.

Komponen domain yang bertanggung jawab:
- `ProfitCalculator`: penjualan bersih, HPP historis, retur, biaya operasional, laba kotor, dan status kelengkapan.
- `DiscountAllocationPolicy`: alokasi diskon baris deterministik dengan largest remainder dan tie-break ID item.
- `HppCoverageCalculator`: kelengkapan HPP terhadap penjualan bersih eligible.
- `ProductProfitabilityCalculator` dan `ProductProfitabilityInsightsCalculator`: agregasi/peringkat dan insight produk yang tidak menyatakan laba definitif ketika HPP tidak lengkap.
- `BuildComparableProfitPeriods` dan `ProfitGrowthComparisonCalculator`: perbandingan periode setara dengan semantik kalender yang dipakai bersama.

Definisi yang harus dipertahankan:
- Omzet Sales Growth = subtotal transaksi − diskon, sebelum pajak dan sebelum retur.
- Penjualan bersih Profit Intelligence = omzet transaksi − pembalikan penjualan retur yang tanggal pencatatannya masuk periode.
- HPP = total snapshot biaya historis baris transaksi; angka HPP per unit yang dibulatkan hanya untuk tampilan.
- Laba kotor definitif = penjualan bersih − HPP bersih, hanya ketika semua HPP yang diperlukan diketahui.
- Estimasi laba operasional = laba kotor definitif − biaya operasional yang dicatat dan belum di-void − nilai kerugian persediaan terukur dari penyesuaian `LOSS`. Hasil final hanya tersedia ketika HPP/retur dan nilai seluruh kerugian persediaan pada periode lengkap; hasil ini tetap estimasi manajemen, bukan laba bersih/statutori atau perhitungan pajak.

HPP disimpan pada saat checkout di dalam transaksi Room yang sama dengan update stok, header transaksi, dan item struk. Snapshot `lineCostRupiah` adalah nilai total eksak dalam Rupiah dan `costingUnitBasisSnapshot` menyatakan basis unit produk. POS saat ini hanya memakai kuantitas stok utuh (`Long`); fractional unit dan konversi antar-satuan belum tersedia. HPP `null` berarti tidak diketahui; HPP `0L` berarti nilai nol yang diketahui. Perubahan HPP saat ini hanya mengubah valuasi stok tersisa dan tidak menulis ulang transaksi lama. Transaksi lama tanpa snapshot tetap tidak diketahui.

Retur mengurangi penjualan pada periode saat retur dicatat, tidak memindahkan tanggal penjualan asal. Pembalikan HPP hanya dilakukan ketika barang direstock. Pembelian stok dan landed cost menambah nilai persediaan sehingga tidak dibukukan lagi sebagai biaya operasional; biaya operasional menggunakan kategori tervalidasi dan soft void dengan audit timestamp.

**Kerugian persediaan di Profit Intelligence:** sumbernya adalah ledger `inventory_adjustments` dengan `adjustmentType = 'LOSS'`, dibatasi berdasarkan `createdAtEpochMillis` dan interval `[startInclusive, endExclusive)`. Nilai `financialLossRupiah` non-null dijumlahkan sebagai nominal diketahui; nilai `0L` adalah nol yang diketahui, sedangkan `null` tetap tidak diketahui dan kuantitasnya dilaporkan terpisah. Nilai HPP atau `inventoryValueChangeRupiah` tidak boleh dipakai untuk menebak nilai finansial LOSS. Kerugian tetap terpisah dari kategori CRUD biaya operasional.

Kelengkapan HPP dan kerugian persediaan merupakan dua dimensi independen: laba kotor dapat tetap definitif ketika HPP lengkap meskipun LOSS belum lengkap, tetapi estimasi laba operasional final membutuhkan keduanya lengkap. Pada `NO_SALES`, status tanpa penjualan dan margin null dipertahankan; bila ada biaya/kerugian terukur, estimasi operasional mengikuti basis Finance/P&L `0 − biaya operasional − kerugian persediaan`. Nilai LOSS yang belum diketahui menahan hasil final tanpa menghapus subtotal yang diketahui.

Room saat ini berada pada schema version **8** dengan migrasi berurutan 1→2→3→4→5→6→7→8. Migrasi 3→4 mencatat opening stock positif untuk produk lama; migrasi 7→8 menambahkan checkpoint `STOCK_BASELINE` untuk saldo positif yang belum mempunyai opening record serta field carrying-value sebelum/sesudah. Penghapusan produk ditolak selama stok atau nilai persediaan masih tersisa. Payload backup JSON saat ini schema version **10** dan restore menerima format historis v2–v10, termasuk refund key v9 dan rekonsiliasi QRIS mulai v8. Ekspor baru dienkripsi sebagai `.btpbackup`; file JSON legacy tetap dapat dipulihkan tanpa enkripsi. Versi backup dan Room merupakan dua nomor terpisah.

Validasi sumber menunjukkan implementasi masih lokal/offline: merged Android manifest tidak meminta `android.permission.INTERNET`; dependency yang terdaftar untuk aplikasi adalah AndroidX/Compose/Room/DataStore/Coroutines/CameraX/ZXing, JUnit, dan AndroidX Test. Tidak ada backend, analytics, telemetry, atau remote ML untuk Profit Intelligence.
