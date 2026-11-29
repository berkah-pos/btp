# Prediksi & Pemantauan Penjualan — BERKAH POS

## Status dan batas lingkup

Implementasi Level 2 menggunakan perhitungan statistik deterministik Kotlin di perangkat. Ini bukan model machine learning terlatih dan bukan layanan AI generatif. Ketiga keluaran hanya memakai data yang benar-benar tersimpan dalam Room.

- Prediksi omzet untuk tujuh hari kalender lokal lengkap berikutnya.
- Estimasi laju penjualan tercatat dan cakupan stok bersyarat untuk produk yang masih ada.
- Kandidat pencilan statistik untuk omzet dan jumlah transaksi harian.

KPI dashboard yang sudah ada dan visualisasi Sales Growth Open–Close tidak diubah.

## Sumber data dan definisi omzet

Omzet prediktif harian dihitung dari header transaksi dengan rumus:

**omzet = subtotalRupiah - discountRupiah**

Nilai ini setelah diskon dan sebelum pajak. Pajak, total transaksi, pembayaran, kembalian, serta harga katalog saat ini tidak digunakan sebagai pengganti omzet aktual.

Filter timestamp memakai rentang setengah terbuka [startInclusive, endExclusive). Pengelompokan kalender menggunakan zona waktu lokal perangkat, mengikuti perilaku agregasi lokal yang sudah ada.

Riwayat harian dibatasi sampai 365 hari. Tanggal transaksi paling awal dikeluarkan seluruhnya karena timestamp pertama tidak membuktikan bahwa pencatatan sudah aktif sejak tengah malam tanggal tersebut. Observasi penuh dimulai pada hari lokal berikutnya. Hari tanpa transaksi di antara batas cakupan yang telah dibangun diisi dengan omzet dan hitungan transaksi nol. Hari berjalan tidak pernah menjadi observasi pelatihan atau validasi.

## A. Prediksi omzet tujuh hari

### Syarat kesiapan data

- Minimal 56 hari kalender lokal lengkap, berurutan, dan berakhir pada kemarin.
- Jika jumlah hari kurang, seri terputus, atau horizon tujuh hari tidak sesuai tanggal lokal berikutnya, hasil berstatus INSUFFICIENT_HISTORY dan tidak membuat angka prediksi.
- Jika ada observasi lengkap tetapi tidak ada transaksi maupun omzet tercatat, hasil berstatus NO_RECORDED_SALES.
- Prediksi dimulai dari hari kalender lokal berikutnya dan mencakup tujuh tanggal.

56 hari merupakan ambang operasional rilis ini: 28 hari pertama untuk pelatihan awal diikuti empat jendela validasi mingguan yang masing-masing berisi tujuh hari.

### Kandidat metode

1. **Seasonal-naive:** observasi lengkap terakhir dengan weekday yang sama. Untuk enam hari pertama, ini biasanya observasi pada minggu sebelumnya; jika weekday terakhir bertepatan dengan hari berjalan yang belum lengkap, gunakan observasi lengkap sebelumnya dan jangan memasukkan hari berjalan.
2. **Median weekday terbaru:** median hingga delapan observasi pelatihan terbaru pada weekday lokal yang sama.
3. **Rata-rata bergerak tujuh hari:** rata-rata tujuh observasi kalender lengkap terakhir.

### Evaluasi kronologis

Rolling-origin backtesting dimulai setelah 28 hari pelatihan. Setiap origin memprediksi tujuh hari berikutnya, membandingkannya dengan aktual, lalu maju tujuh hari. Setiap kandidat hanya menerima prefiks data sebelum origin tersebut; observasi validasi tidak masuk ke pelatihan pada origin yang sama.

Seleksi menghitung MAE atas semua hari validasi. Pembanding internal memakai jumlah absolut error presisi penuh (seluruh kandidat menggunakan tanggal validasi yang sama), bukan MAE yang telah dibulatkan untuk tampilan. Kandidat dengan MAE terendah dipilih; jika skor sama, urutan deterministik mempertahankan seasonal-naive sebagai benchmark. Kandidat lain tidak dapat menggantikan seasonal-naive bila MAE-nya lebih buruk.

**MAE = jumlah nilai absolut (aktual - prediksi) / jumlah hari validasi**

MAE ditampilkan sebagai kesalahan historis Rupiah per hari, bukan persentase akurasi. WAPE tidak wajib ditampilkan dan MAPE tidak digunakan sebagai metrik utama. Tidak ada confidence percentage atau interval keyakinan buatan.

Nominal tetap Long; rata-rata menggunakan BigDecimal dan pembulatan HALF_UP. Penjumlahan serta konversi yang overflow gagal secara eksplisit. Prediksi negatif dibatasi menjadi nol.

## B. Kecepatan penjualan produk dan cakupan stok

Jendela memakai 28 hari kalender lokal lengkap yang berakhir pada hari ini secara eksklusif. Penjualan item diagregasi berdasarkan timestamp transaksi terkait, bukan timestamp produk atau harga katalog sekarang.

Query dibatasi terlebih dahulu pada transaksi dalam jendela timestamp 28 hari, mengaitkan item melalui transactionId, mengagregasi per productId, lalu melakukan LEFT JOIN ke tabel products aktif. Urutan ini membatasi pemrosesan item ke transaksi dalam rentang analisis, sementara produk tanpa penjualan tetap dapat ditampilkan. Karena itu:

- ID null tidak diagregasi menjadi produk semu.
- Item historis yang merujuk produk terhapus tidak muncul sebagai produk aktif.
- Nama dan SKU diambil dari produk aktif saat ini; kategori historis tidak disimpulkan. Tabel produk juga tidak menyimpan tanggal pembuatan; karena itu sistem tidak dapat memastikan produk tersebut tersedia sepanjang 28 hari. Untuk produk baru dalam jendela ini, rata-rata kalender tetap memakai pembagi 28 hari dan dapat lebih rendah daripada laju saat produk tersedia; hasil harus dibaca sebagai estimasi konservatif dengan keterbatasan tersebut.
- Kuantitas di luar jendela waktu tidak dihitung.

Cakupan riwayat 28 hari memerlukan timestamp transaksi paling awal yang tersimpan berada pada atau sebelum awal jendela. Ini pemeriksaan konservatif bahwa penyimpanan transaksi memiliki bukti data sebelum jendela, bukan bukti jam operasional atau ketersediaan stok.

Batas bukti operasional: penjualan harus muncul pada sedikitnya tiga tanggal berbeda. Angka ini merupakan ambang implementasi, bukan standar statistik universal.

**Rata-rata unit/hari = unit terjual selama 28 hari / 28**

**Estimasi cakupan hari = stok saat ini × 28 / unit terjual selama 28 hari**

Cakupan dibulatkan satu desimal dan hanya dihitung untuk produk aktif dengan stok positif, riwayat 28 hari memadai, kuantitas valid, penjualan tercatat, dan minimal tiga tanggal penjualan berbeda. Stok nol dilaporkan sebagai nol tanpa menghitung durasi. Tanpa penjualan tercatat tidak berarti permintaan pelanggan nol; cakupan tidak ditampilkan.

Estimasi ini bersyarat dan tidak mengetahui penerimaan stok, stock movement, koreksi manual, perubahan ketersediaan, supplier lead time, pembatalan, retur, atau HPP. Tidak ada prediksi tanggal stockout, rekomendasi kuantitas pembelian, atau reorder date.

## C. Deteksi pola penjualan tidak biasa

Omzet harian dan jumlah transaksi diuji secara independen. Untuk setiap hari kandidat dari 28 hari lengkap terbaru, baseline menggunakan maksimal 120 hari kalender observasi sebelumnya dan hanya observasi dengan weekday lokal yang sama.

Minimal delapan observasi weekday diperlukan sebelum suatu metrik dievaluasi. Median dan median absolute deviation dihitung dari baseline:

**MAD = median(|nilai - median|)**

**M = 0.6745 × (nilai teramati - median) / MAD**

Kandidat ditandai jika abs(M) > 3.5. Batas bersifat strict: nilai tepat 3.5 tidak ditandai. Jika MAD nol, skor tidak dihitung dan tidak ada epsilon atau nilai pengganti yang dibuat.

Kandidat memuat tanggal, metrik, nilai teramati, median historis, modified Z-score, dan jumlah observasi baseline. Ini adalah kandidat pencilan statistik yang perlu diperiksa manusia, bukan bukti fraud, pelanggaran, penyebab, promosi, hari libur, penutupan, atau stockout.

## Integrasi, refresh, dan kompatibilitas

Aliran aplikasi:

DashboardScreen → DashboardViewModel → PosRepository → PosRepositoryImpl → PosDao → Room

Flow Room menginvalidasi hasil ketika transaksi, item transaksi, atau produk aktif berubah. Clock prediktif hanya membangun ulang rentang hari pada batas tengah malam lokal berikutnya; tidak melakukan polling per menit. Kalkulasi diletakkan pada dispatcher latar belakang.

Perubahan menambahkan query dan projection baca. Tidak ada entity baru, schema change, Room migration, perubahan format JSON backup, indeks baru, dependency baru, izin INTERNET, backend, atau data upload. Database tetap version 2.

## Keterbatasan data yang diketahui

Skema POS saat ini tidak menyimpan ledger pergerakan stok, snapshot stok historis, pemasok/lead time, purchase order, status pembatalan/retur, HPP/COGS, kategori historis item, atau alokasi diskon per item. Karena itu analisis ini tidak menghitung laba, margin, sebab perubahan penjualan, permintaan laten, pengadaan, maupun fraud.

## Pengujian yang ditambahkan

- Unit test deterministik domain untuk kesiapan 56 hari, horizon, metode forecast, empat jendela validasi minimum, MAE/seleksi, data negatif dan overflow, kecepatan unit, syarat coverage, serta MAD dan ambang 3.5.
- Room instrumentation untuk omzet pascadiskon sebelum pajak, rentang waktu setengah terbuka, invalidasi Flow setelah transaksi baru, asosiasi produk, ID null, referensi produk terhapus, dan jumlah tanggal penjualan.
- Compose instrumentation untuk loading, error, insufficient history, Rupiah, cakupan produk eligible, dan empty state anomali.
- Tes migrasi Room yang sudah ada tetap digunakan untuk memastikan database version 2 tidak berubah.

Status akhir test harus dilaporkan dari workflow pada commit PR yang sebenarnya; daftar cakupan test tidak dengan sendirinya membuktikan test sudah lulus.
