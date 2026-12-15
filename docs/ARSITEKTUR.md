# Arsitektur BERKAH POS

## Versi toolchain yang dipatok

- Android Gradle Plugin: 9.3.1
- Gradle: 9.7.0
- JDK: 17
- Built-in Kotlin / Compose Compiler plugin: 2.4.21
- Kotlin Symbol Processing: 2.3.14
- Compose BOM: 2026.11.01
- Kotlin Coroutines: 1.11.0
- AndroidX Activity Compose: 1.13.0
- Navigation Compose: 2.10.2
- Lifecycle: 2.11.1
- Room: 2.8.5
- Preferences DataStore: 1.3.0
- Android `minSdk=24`, `compileSdk=37.1` (API 37 minor level 1), `targetSdk=36`

Versi disimpan di `gradle/libs.versions.toml`. Compile SDK API 37.1 dipakai karena Compose UI 1.13.0 dalam Compose BOM 2026.11.01 mensyaratkannya. AGP 9.3.1 adalah versi minimum yang tercantum untuk API 37.1 pada matriks kompatibilitas Android Studio. Runner memasang paket stabil `platforms;android-37.1` dari channel 0. `targetSdk=36` tetap terpisah dari compile SDK dan memenuhi minimum Google Play yang berlaku untuk aplikasi baru pada 31 Agustus 2026. Build Tools 36.0.0 dipatok terpisah. Periksa kembali ketentuan Play sebelum setiap rilis.

## Kompatibilitas toolchain yang diverifikasi

Kotlin 2.4.20–2.4.21 fully supports Gradle 7.6.3–9.7.0 dan AGP 8.5.2–9.3.1. Proyek memakai batas atas kedua rentang tersebut: Gradle 9.7.0 dan AGP 9.3.1. AGP 9.3 mensyaratkan minimal Gradle 9.5.0; Android Studio compatibility table menetapkan AGP 9.3.1 sebagai minimum untuk compile API 37.1.

Android CI #125 pada commit `1eda036` berhasil menjalankan Compose plugin resolution, 35 JVM tests, `compileDebugAndroidTestKotlin`, `lintDebug`, `assembleDebug`, dan pemeriksaan 16 KiB pada JDK 17. POS/Room instrumentation #75 menjalankan lima test pada emulator API 36. Android CI #125 independently regenerated the Run #110 dependency candidate byte-for-byte: 578 components / 960 artifact hashes, metadata SHA-256 `6d0c1f37295c615c9621fda3b6ea3a32ab0da463c117766ba6b6fe06795a08f3`. The same run built an unsigned release AAB candidate; Bundletool validation, `PAGE_ALIGNMENT_16K`, and four 64-bit native ELF checks passed. The candidate is not signed.

Lint tetap memiliki tiga warning dan nol error: targetSdk 36 (`OldTargetApi`), rekomendasi Gradle 9.9.3, dan rekomendasi AGP 9.5.3/9.3.3. Upgrade tidak dilakukan karena akan keluar dari matriks fully-supported Kotlin 2.4.21; evaluasi ulang perlu mencakup seluruh build, migration test, dependency baseline, dan audit release.

Referensi: [Kotlin Gradle compatibility](https://kotlinlang.org/docs/gradle-configure-project.html), [AGP 9.3 compatibility](https://developer.android.com/build/releases/agp-9-3-0-release-notes), dan [minimum AGP per Android API level](https://developer.android.com/studio/releases).

## Prinsip
- Local-first / offline-first: SQLite melalui Room menjadi sumber data utama.
- Tidak ada akun pengguna, backend, Firebase, analytics, iklan pihak ketiga, atau SDK jaringan pada fondasi aplikasi.
- UI menggunakan Jetpack Compose + Material 3.
- Pola MVVM: UI mengamati state dari ViewModel menggunakan Flow.
- Repository Pattern memisahkan UI/domain dari DAO sehingga adapter remote Laravel dapat ditambahkan kelak tanpa mengganti kontrak domain.
- Nilai Rupiah disimpan sebagai integer `Long`; floating-point tidak digunakan untuk uang.

## Lapisan
1. `ui`: screen dan ViewModel.
2. `domain`: model ringkasan dan kontrak repository.
3. `data/local`: Room database, entity, dan DAO.
4. `data/repository`: implementasi repository berbasis Room.
5. `data/preferences`: preferensi ringan melalui DataStore.

## Data lokal
Room database versi 8 menyimpan profil toko, kategori, produk, penjualan, snapshot identitas toko per transaksi, snapshot item, nilai persediaan, HPP item, pembelian, biaya operasional, penyesuaian stok (termasuk nilai persediaan sebelum/sesudah), retur, serta tiga tabel rekonsiliasi QRIS (`qris_statement_batches`, `qris_statement_entries`, dan `qris_reconciliations`). Snapshot identitas toko mempertahankan nama/alamat/kontak/footer pada saat checkout; snapshot item mempertahankan nama/SKU/harga/HPP/alokasi diskon dan pajak. Perubahan profil atau master produk tidak mengubah struk historis.

Migrasi 1 → 2 mempertahankan bentuk historis yang memiliki perubahan tabel tanpa kenaikan versi; migrasi 2 → 3 menambahkan barcode; migrasi 3 → 4 menambahkan kolom costing nullable dan ledger finansial sekaligus mencatat opening stock positif produk lama; migrasi 4 → 5 menambahkan metadata metode pembayaran; migrasi 5 → 6 menambahkan basis unit snapshot HPP dan audit timestamp biaya; migrasi 6 → 7 menambahkan `paymentStatus` dengan default `PAID` bila belum ada serta membuat tabel dan indeks rekonsiliasi QRIS; migrasi 7 → 8 menambahkan nilai carrying sebelum/sesudah dan checkpoint `STOCK_BASELINE` bagi produk yang belum memiliki opening row. Migrasi tidak menghapus tabel bisnis atau mengubah status historis menjadi pending. Stok lama yang belum memiliki nilai modal dan item transaksi lama yang tidak memiliki snapshot HPP tetap `null`; aplikasi tidak mengestimasi modal historis dari harga jual.

DAO menyediakan pencarian produk/nomor transaksi, ringkasan agregat penjualan harian, hitungan stok rendah, serta transaksi atomik untuk stok dan checkout. Penjualan harian menggunakan rentang kalender lokal dan dihitung ulang pada pergantian tengah malam.

Preferences DataStore menyimpan ambang stok rendah pengguna (0–1.000.000 unit, default 5). Dashboard mengamati DataStore dan menjalankan query Room dengan ambang tersebut.

## Rekonsiliasi QRIS offline

### Status pembayaran dan checkout

Domain menggunakan `PaymentStatus.PAID` dan `PaymentStatus.PENDING_VERIFICATION`. `CheckoutRequest.paymentStatus` tetap default ke `PAID`; pending tidak disimpulkan dari tidak adanya konfirmasi, tetapi harus dipilih secara eksplisit oleh pemanggil. Pembayaran CASH tetap menggunakan status `PAID`. QRIS yang langsung dikonfirmasi tetap memerlukan konfirmasi kasir dan nominal tepat sebesar tagihan. Mode pending hanya berlaku untuk `QRIS_STATIC`, menyimpan `paidRupiah = 0`, `changeRupiah = 0`, dan tanpa timestamp konfirmasi. Pengurangan stok, header transaksi, dan snapshot item checkout disimpan bersama dalam satu transaksi Room.

### Skema Room dan relasi

Room schema versi 8 menggunakan rantai migrasi `1→2→3→4→5→6→7→8`, termasuk `MIGRATION_7_8`. Migrasi 3→4 mencatat kuantitas stok positif produk lama sebagai `OPENING` ketika inventory history pertama kali diperkenalkan. Untuk database versi 4–7 yang sudah terpasang dan masih memiliki produk positif tanpa `OPENING`, migrasi 7→8 membuat satu `STOCK_BASELINE` pada saldo saat upgrade; catatan tersebut adalah checkpoint migrasi, bukan rekonstruksi transaksi lama. `inventory_adjustments` kini menyimpan `previousInventoryValueRupiah` dan `nextInventoryValueRupiah`. Rekaman HPP baru membedakan nilai sebelum/sesudah termasuk baseline, kenaikan, penurunan, dan pengosongan; riwayat lama tetap NULL untuk dua field ini karena nilainya tidak dapat direkonstruksi secara aman. Penghapusan produk ditolak bila stok positif atau carrying value nonzero. Migrasi 6→7 tetap menambahkan `paymentStatus` dengan default `PAID` hanya jika kolom belum ada, lalu membuat tabel rekonsiliasi QRIS.

Tabel QRIS `qris_statement_batches` menyimpan asal pencatatan dan metadata batch. Pembuatan batch aktif dilakukan melalui pencatatan manual. Nilai sumber `CSV` dan metadata hash tetap dipertahankan hanya agar database dan backup lama yang pernah memiliki batch impor tetap dapat dibaca; tidak ada alur impor file aktif. Tabel `qris_statement_entries` menyimpan referensi provider, RRN/MID opsional, merchant scope deterministik, nominal `Long`, mata uang, waktu transaksi, serta status provider ternormalisasi. Relasi `(batchId, provider)` mengacu ke batch. Tabel `qris_reconciliations` menghubungkan satu transaksi POS dengan satu statement entry serta menyimpan metode, waktu, dan atribusi kasir opsional. Foreign key mempertahankan riwayat dengan perilaku RESTRICT; indeks unik mencegah satu transaksi POS atau satu statement entry direkonsiliasi lebih dari sekali, dan referensi provider unik dalam scope provider/merchant.

### Aturan domain, repository, dan transaksi

`QrisReconciliationRules` berisi aturan Kotlin murni tanpa API Android, Room, Compose, atau jaringan. Hanya status provider `SUCCESS`, mata uang `IDR`, referensi nonblank yang belum digunakan, nominal positif dengan kesamaan tepat terhadap total POS, serta penjualan `QRIS_STATIC` berstatus `PENDING_VERIFICATION` yang memenuhi syarat. MID dibandingkan bila tersedia pada kedua sisi. Informasi merchant yang tidak tersedia pada catatan manual tidak boleh dianggap cocok; domain menghasilkan peringatan dan UI meminta kasir memeriksa identitas pada statement asli secara manual. Referensi tepat dan saran jumlah/waktu hanya mengidentifikasi kandidat; kandidat tidak mengonfirmasi pembayaran dan tetap memerlukan pilihan serta konfirmasi kasir. Jumlah saja tidak cukup untuk mencocokkan transaksi.

`PosRepositoryImpl` mengorkestrasi pencatatan statement manual, pemetaan entity/domain, pencarian kandidat, validasi, dan hasil rekonsiliasi melalui kontrak `PosRepository`. `PosDao` bertanggung jawab atas pembacaan/persistensi Room. Metode DAO `@Transaction` membaca ulang penjualan dan statement entry di dalam transaksi, mengulang pemeriksaan status/nominal/referensi/merchant dan keunikan, menyisipkan baris audit, lalu mengubah penjualan dari `PENDING_VERIFICATION` menjadi `PAID`. Perubahan pembayaran mengisi `paidRupiah = totalRupiah`, `changeRupiah = 0`, timestamp konfirmasi, dan `paymentReference` dari referensi provider. Pembaruan wajib memengaruhi tepat satu baris; kegagalan atau konflik membatalkan penyisipan audit dan perubahan pembayaran bersama-sama.

### Agregasi finansial dan backup

Query pendapatan/laba serta jumlah transaksi yang menjadi denominator finansial hanya memasukkan baris dengan `paymentStatus = 'PAID'`. Hitungan operasional yang memang perlu menampilkan penjualan pending tetap merupakan data terpisah dan tidak dipakai sebagai denominator pendapatan/laba terbayar.

Payload backup JSON schema v10 mengekspor status pembayaran setiap transaksi, batch statement, statement entry, catatan rekonsiliasi, serta nilai persediaan sebelum/sesudah; ID dan relasi dipertahankan. Payload diekspor dalam envelope `.btpbackup` dengan AES-256-GCM; kunci diturunkan melalui PBKDF2-HMAC-SHA256 600.000 iterasi. Kata sandi 12–128 karakter hanya digunakan saat proses ekspor/pemulihan, tidak disimpan, dan tidak dapat dipulihkan. Restore mendukung schema v2–v10 serta JSON plaintext legacy; file legacy tidak memperoleh enkripsi secara retroaktif. Transaksi legacy tanpa `paymentStatus` dipulihkan sebagai `PAID`, sedangkan status valid yang memang terdapat pada file lama dipertahankan. Backup versi 8–9 memerlukan status pembayaran dan array QRIS; field nilai persediaan sebelum/sesudah bersifat opsional pada backup sebelum v10. Validasi relasi dilakukan sebelum mutasi database; restore menghapus tabel QRIS dalam urutan anak-ke-induk dan memasukkan ulang batch, entry, transaksi, lalu rekonsiliasi sesuai foreign key. Byte CSV asli, kredensial bank, password, dan foto pernyataan tidak dimasukkan ke payload.

### Isolasi runtime dan batas UI

Production dan demo memakai file Room, instance database, repository, preferensi DataStore, dan backup service yang terpisah melalui `AppContainer` manual. Kedua builder mendaftarkan migrasi sampai `MIGRATION_7_8`; data demo tetap terisolasi dari runtime database produksi.

Layar Compose `QrisReconciliationScreen` tersedia melalui **Riwayat transaksi → Rekonsiliasi QRIS**. `TransactionsViewModel` mengirim event navigasi satu kali dan `PosNavigation` membuka destination rekonsiliasi. Layar menyediakan pencatatan statement manual dengan attestasi kasir, saran kandidat, validasi, konfirmasi eksplisit, serta riwayat. Identitas merchant yang tersimpan pada preferensi QRIS lokal diteruskan ke validasi rekonsiliasi. Data transaksi dan audit tetap berada pada Room database runtime terkait; mode demo tetap terisolasi dari production. Tidak ada backend, akun pengguna, Firebase, analytics, remote AI, API jaringan, permission Internet, atau sinkronisasi cloud untuk fitur ini.

Automatic Android backup dinonaktifkan melalui `android:allowBackup=false`. Untuk menghindari ambiguitas dan perilaku berbeda pada Android 12+, manifest juga menunjuk `@xml/backup_rules` (legacy Auto Backup) serta `@xml/data_extraction_rules` (Android 12+). Kedua file mengecualikan domain `root`, `file`, `database`, `sharedpref`, `external`, dan domain `device_*` yang didukung; aturan Android 12+ diterapkan terpisah untuk cloud backup, device-to-device transfer, dan cross-platform transfer iOS. Hal ini penting karena `allowBackup=false` sendiri tidak selalu mematikan device-to-device transfer pada perangkat tertentu. Lihat [Android Auto Backup documentation](https://developer.android.com/identity/data/autobackup). Ekspor/restore POS tetap dilakukan manual melalui Storage Access Framework. Payload JSON backup versi 10 mencakup ambang stok rendah dari DataStore, snapshot identitas toko/item, nilai persediaan, pembelian, biaya, penyesuaian, retur, status pembayaran, batch/entri statement QRIS, dan catatan rekonsiliasi. Payload baru disimpan dalam envelope `.btpbackup` terenkripsi; file JSON plaintext legacy v2–v10 tetap dapat dipulihkan tanpa enkripsi. Restore memvalidasi format, jumlah data, ID/referensi, SKU/barcode, nominal transaksi, subtotal/alokasi item, pembelian, biaya, penyesuaian, retur, dan rentang preferensi sebelum mengganti database dalam satu transaksi Room. Setelah memeriksa bahwa pemanggil belum dibatalkan, update DataStore dan transaksi Room dijalankan dalam satu bagian kritis NonCancellable agar pembatalan coroutine tidak memotong urutan lintas-store setelah mutasi dimulai. Jika salah satu operasi melempar error (termasuk CancellationException eksplisit), nilai preferensi sebelumnya dipulihkan; kegagalan kompensasi ditambahkan sebagai suppressed exception. Ini mencegah cancellation race, tetapi tetap best-effort terhadap process death atau power loss karena Room dan DataStore tidak berbagi satu transaksi ACID. Batas payload JSON adalah 25 MiB; envelope terenkripsi menambahkan header dan tag autentikasi. Decoder UTF-8 strict menolak payload malformed/truncated alih-alih menerima karakter pengganti.

## Dependency injection
Fondasi menggunakan `AppContainer` manual. Tidak ada Hilt/Dagger untuk menghindari dependency dan plugin tambahan yang belum diperlukan.

## Identitas aplikasi
Application ID yang ditetapkan pemilik untuk build berikutnya dari domain `berkahtigaputeri.co.id`: `id.co.berkahtigaputeri.btp`. Pastikan package tersedia di Play Console sebelum publikasi pertama. Namespace Kotlin internal tetap `id.berkahtigaputeri.basicpos`; Android Gradle Plugin mendukung pemisahan `namespace` dari `applicationId`. Periksa ketersediaan package dan pastikan belum ada publikasi pertama dengan ID lama di Play Console sebelum signed release. Set repository Actions Variable `BTP_APPLICATION_ID` persis ke application ID ini. Jangan mengubah applicationId setelah publikasi pertama.


## Analisis pertumbuhan penjualan lokal

Fitur **Analisis Pertumbuhan Penjualan** membaca header transaksi Room yang tersimpan di perangkat. Nilai omzet analitik dihitung sebagai `subtotalRupiah - discountRupiah` (setelah diskon, sebelum pajak). Nilai `totalRupiah` dan query dashboard yang sudah ada tidak diubah; keduanya tetap merepresentasikan total transaksi termasuk pajak. `paidRupiah`, `changeRupiah`, pajak, stok, serta item katalog contoh bukan sumber omzet analitik.

Setiap candle membandingkan dua rentang setengah-terbuka `[startInclusive, endExclusive)`: **Open** adalah omzet periode pembanding tepat sebelumnya dan **Close** omzet periode terpilih. Selisih adalah `Close - Open`; persentase dihitung dengan `BigDecimal`, pembulatan satu angka desimal `HALF_UP`. Semua nilai Rupiah dan penjumlahan disimpan/dihitung sebagai `Long`; operasi integer yang berisiko overflow menggunakan pemeriksaan overflow. Tidak ada nilai High/Low atau wick buatan.

- Harian menggunakan hari kalender lokal dan membandingkan tanggal sebelumnya pada jam lokal yang setara.
- Mingguan dimulai hari Senin dan berakhir sebelum Senin berikutnya; periode berjalan dibandingkan dengan bagian minggu sebelumnya sampai hari/jam yang sama.
- Bulanan mengikuti batas kalender; periode berjalan dibandingkan dengan waktu kalender yang setara. Jika bulan pembanding lebih pendek daripada hari berjalan, kedua rentang dibatasi pada jumlah hari penuh yang sama.
- Batas waktu dihitung menggunakan zona waktu perangkat. Perhitungan kalender menerima sumber waktu dan zona waktu sebagai dependency agar dapat diuji secara deterministik. Query agregasi memakai indeks `createdAtEpochMillis`, satu query rentang untuk seluruh riwayat yang ditampilkan, dan membagi hari cutoff menjadi segmen sebelum/sesudah cutoff. Jumlah transaksi dan jumlah omzet dihasilkan oleh query dan rentang yang sama.

Jika Open dan Close sama-sama nol, persentase tidak berlaku dan UI menyatakan tidak ada penjualan pada kedua periode. Jika Open nol dan Close positif, persentase juga tidak berlaku; UI tidak mengarang pertumbuhan 100%. Jika Open positif dan Close nol, pertumbuhan -100%. Rata-rata omzet per transaksi hanya dihitung ketika jumlah transaksi lebih dari nol.

**Insight Penjualan** adalah mesin aturan deterministik yang berjalan sepenuhnya di perangkat berdasarkan omzet, jumlah transaksi, rata-rata omzet per transaksi, dan perbandingan historis yang memiliki bukti transaksi/omzet. Rekomendasi tidak mengklaim sebab-akibat atau variabel eksternal. Fitur ini bukan integrasi LLM/AI generatif dan tidak mengirim transaksi ke server.

Analisis Pertumbuhan Penjualan tetap melaporkan omzet setelah diskon dan sebelum pajak; metrik tersebut tidak disebut laba. Pelaporan Laba-Rugi adalah modul terpisah yang menghitung penjualan bersih setelah retur, HPP dari snapshot nilai persediaan per item, biaya operasional, dan kerugian persediaan. Laporan menandai periode belum lengkap ketika HPP atau nilai kehilangan stok tidak diketahui. Kategori historis produk belum disnapshot pada item transaksi; karena itu laporan ini belum mengatribusikan laba historis ke kategori yang dapat berubah. Sumber analisis penjualan tetap ditampilkan sebagai **“Berdasarkan transaksi yang tersimpan di perangkat.”**

Perubahan costing awal memperbarui entity, migrasi Room 3→4, DAO/repository, dan backup JSON. Evolusi berikutnya menambahkan migrasi 4→5 untuk metadata pembayaran, 5→6 untuk basis snapshot HPP/audit biaya, 6→7 untuk status pembayaran QRIS serta tabel statement/rekonsiliasi, dan 7→8 untuk nilai carrying persediaan. Payload backup saat ini schema versi 10 dengan kompatibilitas restore versi 2–10; ekspor baru dibungkus envelope `.btpbackup` terenkripsi AES-256-GCM. Tidak ada permission jaringan, SDK jaringan baru, server, atau sinkronisasi cloud.

## Prediksi & Pemantauan Penjualan (Level 2)

Level 2 menambah PredictiveIntelligenceEngine sebagai domain murni yang menerima proyeksi agregat Room. PosRepositoryImpl menggabungkan Flow agregat dengan jam batas hari lokal; transaksi baru menginvalidasi query Room dan pergantian tengah malam memulai seri hari lengkap baru. Perhitungan dijalankan pada dispatcher latar belakang. Tidak ada polling per menit untuk Level 2, dependency baru, model unduhan, akses jaringan, atau perubahan Room schema.

Aliran data: DashboardScreen → DashboardViewModel → PosRepository.observePredictiveIntelligence() → PosRepositoryImpl → PosDao → Room. Komponen prediktif terpisah dari SalesGrowthCalculator dan SalesInsightEngine; candle Open–Close Level 1 serta KPI dashboard tidak diubah. Query omzet memanfaatkan indeks timestamp yang telah tersedia dan mendefinisikan omzet sebagai subtotalRupiah - discountRupiah (sebelum pajak). Query produk mengawali relasi dari tabel products aktif, mengaitkan item dengan transaksi melalui timestamp, dan tidak menghasilkan produk untuk productId null atau ID produk historis yang telah dihapus.

Riwayat omzet dibatasi hingga 365 hari. Tanggal transaksi paling awal tidak dipakai sebagai observasi penuh karena jam mulai pencatatan pada tanggal tersebut tidak diketahui; seri lengkap dimulai pada tengah malam lokal hari berikutnya, hingga tengah malam hari ini secara eksklusif. Hari tanpa transaksi pada seri yang sudah memiliki cakupan dicatat sebagai nol, bukan dihilangkan. Prediksi membutuhkan 56 hari lengkap berurutan. Jam refresh Level 2 hanya menjadwalkan ulang pada tengah malam lokal berikutnya; Flow DAO memicu pembaruan setelah transaksi tersimpan.

Pemantauan produk memakai 28 hari kalender lengkap yang berakhir pada hari ini secara eksklusif. Cakupan data dianggap memadai hanya jika timestamp transaksi paling awal berada pada atau sebelum awal jendela 28 hari; ini adalah pemeriksaan cakupan data transaksi, bukan bukti jam operasional toko. Produk perlu memiliki penjualan pada sedikitnya tiga tanggal berbeda. Cakupan hari dihitung sebagai stok saat ini × 28 / unit terjual, dibulatkan satu desimal; nilai hanya ditampilkan jika stok positif dan seluruh syarat bukti terpenuhi. Tidak ada klaim tanggal kehabisan stok atau saran pembelian.

Deteksi pola tidak biasa mengevaluasi omzet dan jumlah transaksi secara terpisah, membandingkan setiap kandidat dari 28 hari lengkap terbaru dengan maksimal 120 hari observasi sebelumnya pada weekday lokal yang sama. Dibutuhkan minimal delapan observasi weekday; MAD nol tidak menghasilkan skor. Label adalah kandidat pencilan statistik, bukan bukti sebab, kecurangan, atau pelanggaran. Rincian rumus, status data, serta batasan terdapat pada dokumen prediksi dan pemantauan penjualan (PREDIKSI_PEMANTAUAN_PENJUALAN.md).


## Profit Intelligence — arsitektur terintegrasi (Room v8)

Profit Intelligence adalah subsistem manajemen usaha lokal yang menggunakan data nyata Room. Arsitektur produksi dan demo didaftarkan melalui `AppContainer` manual; tidak ada backend, akun, model jarak jauh, atau dependency DI baru.

### Jalur tanggung jawab

- `ProfitIntelligenceRepositoryImpl` mengambil proyeksi penjualan, retur, biaya non-void, dan agregat kerugian persediaan dari `PosDao` menggunakan rentang waktu terbatas `[startInclusive, endExclusive)`. Penjualan memakai timestamp checkout, retur memakai timestamp retur, biaya memakai `incurredAtEpochMillis`, sedangkan LOSS memakai timestamp peristiwa `inventory_adjustments.createdAtEpochMillis`. Query agregat Finance yang ada dipakai ulang; proyeksi event LOSS berbatasan periode terpisah dipakai untuk atribusi tren harian berdasarkan zona waktu merchant. Invalidation Room juga mengamati `inventory_adjustments`.
- `ProfitCalculator` menjadi sumber perhitungan ringkasan; `DiscountAllocationPolicy` menyelesaikan alokasi diskon baris secara deterministik; `HppCoverageCalculator` mengukur cakupan HPP; `ProductProfitabilityCalculator` menghitung profitabilitas produk dari fakta baris yang sama.
- `BuildComparableProfitPeriods` menggunakan kembali kalender periode bisnis; `ProfitGrowthComparisonCalculator` membandingkan omzet, laba kotor, dan estimasi laba operasional secara terpisah. Omzet Sales Growth tidak disamakan dengan penjualan bersih Profit Intelligence setelah retur.
- `ProfitIntelligenceUseCases` menyediakan kontrak use case; `ProfitIntelligenceViewModel` mengatur periode, Room invalidation, pergantian tengah malam lokal, dan state UI. `ProfitIntelligenceScreen` menampilkan state yang dihitung domain, bukan menghitung keuangan di Composable.
- Integrasi UI: Dashboard → tombol `Buka Profit Intelligence` → route `profit-intelligence` di `PosNavigation` → ViewModel/use case dari runtime aktif. Jalur tersebut sama-sama tersedia pada runtime toko dan demo yang databasenya terpisah.

### Definisi finansial

- Omzet kanonis Sales Growth: `subtotalRupiah - discountRupiah`, setelah diskon dan sebelum pajak, tanpa dikurangi retur.
- Penjualan bersih Profit Intelligence: omzet penjualan pada periode dikurangi pembalikan penjualan dari retur yang tercatat pada periode tersebut.
- HPP menggunakan `lineCostRupiah` historis pada item transaksi. `unitCostRupiah` hanya angka informasional yang dibulatkan dan tidak dikalikan kembali untuk menghitung HPP.
- Laba kotor definitif hanya bergantung pada kelengkapan HPP historis dan biaya pembalikan retur yang diperlukan. Estimasi laba operasional = laba kotor definitif − biaya operasional eligible yang belum di-void − nilai `financialLossRupiah` yang diketahui dari penyesuaian `LOSS`. Estimasi final hanya tersedia ketika HPP/biaya retur dan seluruh nilai kerugian persediaan pada periode sama-sama lengkap; ketidaklengkapan LOSS tidak mengubah kelengkapan HPP atau laba kotor.
- Persentase menggunakan `BigDecimal` dengan `HALF_UP`; nominal Rupiah menggunakan `Long` dan checked arithmetic. Baseline nol tidak menghasilkan persentase pertumbuhan rekaan.

### HPP, retur, dan biaya

- Stok memakai unit produk utuh (`Long`) dan basis snapshot `PRODUCT_STOCK_UNIT`; konversi/fractional stock unit belum didukung model POS saat ini.
- Checkout membungkus pembaruan stok, header transaksi, dan item struk di satu transaksi Room. Snapshot `lineCostRupiah` dan `costingUnitBasisSnapshot` dibuat saat checkout.
- HPP tidak diketahui tetap `null`, sedangkan HPP nol yang benar-benar diketahui adalah `0L`. Perubahan HPP master hanya menilai ulang stok tersisa; snapshot transaksi lama tidak berubah. Data historis tanpa snapshot tidak di-backfill.
- Retur diatribusikan pada tanggal retur dicatat. HPP hanya dibalik saat item direstock; retur tanpa restock tidak membalik biaya barang.
- Biaya operasional menggunakan kategori yang divalidasi dan catatan yang di-void secara audit, bukan dihapus secara fisik. Pembelian persediaan dan landed cost menambah nilai persediaan; pembayaran pembelian tidak dimasukkan lagi sebagai biaya operasional. Kehilangan stok berada pada ledger penyesuaian tersendiri dan bukan salah satu kategori biaya operasional.
- Sumber kerugian persediaan Profit Intelligence adalah `inventory_adjustments` dengan `adjustmentType = 'LOSS'` saja. `financialLossRupiah != null` adalah nominal terukur (termasuk `0L` sebagai nol yang diketahui); `null` berarti tidak diketahui dan kuantitas baris tersebut dijumlahkan terpisah sebagai kuantitas yang belum dinilai. `inventoryValueChangeRupiah` atau HPP produk tidak pernah dipakai sebagai pengganti nilai kerugian.
- Kerugian diatribusikan menurut waktu peristiwa `createdAtEpochMillis` dengan interval `[startInclusive, endExclusive)`. Tidak adanya baris LOSS pada proyeksi periode menghasilkan fakta nol yang lengkap; `InventoryLossFacts == null` berarti data tidak diberikan dan tetap dianggap belum diketahui.
- Pada periode `NO_SALES`, gross profit/margin tetap tidak ditampilkan sebagai metrik penjualan. Bila HPP tidak berlaku dan fakta LOSS lengkap, estimasi operasional memakai basis Finance/P&L: `0 − biaya operasional − kerugian persediaan`. Bila ada nilai LOSS yang belum diketahui, estimasi operasional dan marginnya ditahan; biaya serta subtotal kerugian yang diketahui tetap ditampilkan.

### Skema dan batasan

Room saat ini versi 8. Migrasi berurutan 1→2 (kompatibilitas bentuk v1 historis), 2→3 (barcode), 3→4 (costing, ledger, dan opening stock historis), 4→5 (metadata pembayaran), 5→6 (basis HPP historis serta audit timestamp biaya), 6→7 (payment status dan tabel rekonsiliasi QRIS), dan 7→8 (nilai carrying sebelum/sesudah serta stock baseline). Migrasi menjaga nilai historis yang tidak diketahui tetap `null` dan mempertahankan penjualan lama sebagai `PAID`. Backup JSON saat ini versi 10 dan menerima versi 2–10; ini berbeda dari versi skema Room.

Laporan adalah estimasi manajemen berbasis pencatatan lokal, bukan laporan akuntansi/statutori atau perhitungan pajak. Schema transaksi tidak memiliki status draft/void/cancel; checkout hanya menulis header dan item sebagai satu transaksi Room, dan proyeksi Profit Intelligence mengabaikan header yang tidak memiliki item. Data yang tidak dicatat pemilik tetap berada di luar hasil.


## Printer thermal Bluetooth

Printer thermal dikelola sebagai integrasi lokal Android, terpisah dari repository POS dan database Room.

- `BluetoothPrinterManager` memakai Android Bluetooth Classic RFCOMM Serial Port Profile (SPP) untuk perangkat yang sudah dipasangkan melalui Pengaturan Bluetooth Android. Aplikasi tidak melakukan discovery/pairing dan tidak memerlukan `BLUETOOTH_SCAN`.
- Android 12+ meminta permission runtime `BLUETOOTH_CONNECT`; pada Android 11 dan sebelumnya digunakan permission Bluetooth legacy dengan batas SDK manifest.
- Pemilihan printer membuka koneksi RFCOMM dan memperbarui status pada Settings. Tombol **Tes Cetak** hanya aktif setelah koneksi berhasil.
- Halaman uji mengirim perintah ESC/POS dasar (initialize, alignment, bold, teks ASCII, dan paper feed). Ini menguji jalur data; keberhasilan pengiriman tidak membuktikan bahwa setiap model printer mendukung seluruh command, ukuran kertas, atau code page.
- Fitur awal menargetkan printer Bluetooth Classic SPP yang kompatibel ESC/POS. Printer BLE-only, printer dengan UUID/vendor protocol khusus, dan pencetakan struk transaksi belum termasuk cakupan implementasi ini.
- Tidak ada SDK printer eksternal, API jaringan, internet permission, backend, tabel Room, maupun penyimpanan permanen alamat perangkat. Pairing dilakukan oleh Android; pilihan koneksi berada dalam state aplikasi selama ViewModel terkait aktif.
