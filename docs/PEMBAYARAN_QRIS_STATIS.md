# Pembayaran QRIS Statis dan Rekonsiliasi Offline — BERKAH POS

## Ruang lingkup

BERKAH POS Android menggunakan QRIS MPM Statis milik merchant. Aplikasi menyimpan dan menampilkan gambar QRIS resmi secara lokal. Aplikasi tidak menggunakan BRIAPI, backend pembayaran, kredensial merchant, callback bank, atau gateway untuk memverifikasi pembayaran.

QRIS Statis memiliki dua jalur pencatatan di Kasir:

- **Konfirmasi sekarang** — kasir telah melihat dana masuk pada kanal resmi merchant dan mencatat penjualan sebagai `PAID`.
- **Simpan menunggu verifikasi** — penjualan dan pengurangan stok disimpan sebagai `PENDING_VERIFICATION`; status ini bukan bukti bahwa pembayaran telah diterima.

**Ketersediaan rekonsiliasi di antarmuka:** buka **Riwayat transaksi → Rekonsiliasi QRIS**. Layar menyediakan impor dan peninjauan CSV BRI, pencatatan statement manual dengan attestasi kasir, pemilihan entri dan kandidat, validasi, konfirmasi eksplisit, serta riwayat rekonsiliasi. CSV dibaca secara lokal dan dibatasi maksimum 10 MB. Tidak ada verifikasi otomatis melalui API bank; hanya konfirmasi rekonsiliasi yang disimpan secara atomik pada database lokal dapat mengubah transaksi pending menjadi `PAID`.

## Konfigurasi merchant

1. Buka **Pengaturan → Pembayaran QRIS Statis**.
2. Isi nama merchant persis sesuai identitas yang terdaftar di BRI.
3. Unggah gambar QRIS MPM Statis resmi dari BRI (PNG, JPEG, atau WebP; maksimum 8 MB).
4. Periksa QR yang ditampilkan dan cocokkan nama merchant serta rekening penerima melalui kanal resmi BRI.
5. Aktifkan QRIS hanya setelah pemeriksaan tersebut selesai.

Gambar disalin ke direktori privat aplikasi. URI sumber tidak disimpan. Berkas QRIS tidak disertakan dalam backup POS; setelah pindah perangkat atau instalasi baru, merchant harus mengunggah ulang QR resmi. Mode demonstrasi menggunakan preferensi dan database terpisah dan tidak dapat mengatur QR merchant nyata.

## Alur pembayaran di Kasir

### Konfirmasi sekarang

1. Kasir memilih **QRIS Statis** pada halaman Kasir.
2. BERKAH POS menampilkan QR merchant dan total transaksi yang harus dibayar.
3. Pelanggan memindai QR dan membayar nominal persis sebesar total tagihan.
4. Kasir memeriksa dana masuk pada aplikasi atau kanal merchant BRI yang resmi. Screenshot pelanggan bukan bukti penerimaan dana.
5. Setelah dana benar-benar terlihat, kasir mencentang konfirmasi pembayaran dan memilih **Konfirmasi sekarang**.
6. Checkout menyimpan penjualan sebagai `PAID`, metode `QRIS_STATIC`, nominal dibayar sama dengan total tagihan, kembalian nol, dan waktu konfirmasi kasir. Penjualan dan pengurangan stok dilakukan dalam transaksi Room yang sama.

Konfirmasi manual hanya boleh dilakukan setelah kasir memeriksa transaksi masuk melalui kanal resmi merchant. Nominal QRIS harus sama persis dengan total tagihan; nominal lebih atau kurang tidak diterima sebagai pembayaran QRIS yang telah dikonfirmasi.

### Simpan menunggu verifikasi

1. Kasir memilih **QRIS Statis** dan menampilkan QR merchant seperti biasa.
2. Kasir memilih **Simpan menunggu verifikasi**. Checkbox konfirmasi langsung tidak diperlukan.
3. Jika penyimpanan lokal berhasil, penjualan tersimpan sebagai `QRIS_STATIC` dengan status `PENDING_VERIFICATION`.
4. Struk menyatakan **Menunggu verifikasi** dan menampilkan dibayar Rp0 serta kembalian Rp0.

Data pembayaran pada jalur pending memiliki arti berikut:

| Field | Nilai saat checkout pending | Arti |
|---|---|---|
| `paymentMethod` | `QRIS_STATIC` | Metode yang dipilih kasir. |
| `paymentStatus` | `PENDING_VERIFICATION` | Belum dikonfirmasi sebagai pembayaran diterima. |
| `paidRupiah` | `0` | Belum ada nilai pembayaran yang dicatat sebagai diterima. |
| `changeRupiah` | `0` | Tidak ada kembalian yang dihitung. |
| `paymentReference` | `null` | Tidak ada referensi provider yang dicatat pada checkout pending ini. |
| `paymentConfirmedAtEpochMillis` | `null` | Belum ada waktu konfirmasi pembayaran. |

Saat checkout pending berhasil, penjualan, rincian item, dan pengurangan stok disimpan secara atomik. Jadi stok **tetap berkurang ketika penjualan pending berhasil disimpan**; status pending tidak berarti transaksi atau pengurangan stok ditunda. Jika penyimpanan gagal, checkout tidak boleh mengosongkan keranjang atau mengurangi stok.

Menampilkan atau memindai QRIS tidak mengubah status pembayaran. Pelanggan tetap memerlukan koneksi dan aplikasi pembayaran yang dapat menggunakan QRIS. Perangkat POS dapat menyimpan penjualan pending saat offline, tetapi penyimpanan tersebut tidak memeriksa apakah pelanggan benar-benar membayar.

## Aturan statement dan rekonsiliasi QRIS

Bagian ini menjelaskan aturan parser, domain, repository, dan alur yang dapat dijalankan dari layar **Riwayat transaksi → Rekonsiliasi QRIS**.

### Status kompatibilitas ekspor CSV BRI

**Belum diverifikasi terhadap file ekspor merchant BRI yang sebenarnya.** Implementasi saat ini memiliki `BriQrisStatementAdapter` dengan daftar alias header yang dikonfigurasi di source. Daftar tersebut adalah kontrak parser sementara, bukan spesifikasi resmi BRI dan belum membuktikan bahwa nama kolom pada ekspor BRImerchant cocok.

Bukti yang tersedia saat ini hanya membuktikan perilaku parser terhadap fixture sintetis:
- `QrisStatementCsvParserTest` membuat string CSV langsung di dalam test Kotlin, termasuk contoh header `Reference, RRN, Merchant ID, Merchant Name, Amount, Currency, Transaction Date Time, Status, Transaction Type`.
- Test lain membangun kombinasi header dari alias yang sudah didefinisikan oleh adapter itu sendiri. Test tersebut membuktikan alias yang dikonfigurasi dapat diproses parser; bukan bukti bahwa BRImerchant benar-benar menghasilkan header tersebut.
- Repository Android dan file yang tersedia untuk peninjauan ini tidak memuat ekspor CSV BRImerchant asli untuk dijadikan fixture.

Materi publik BRI yang ditemukan menjelaskan bahwa merchant dapat mengunduh laporan transaksi dan settlement; salah satu RIPLAY umum menyebut format CSV atau PDF dan merangkum data seperti waktu, metode pembayaran, nominal, dan status. Materi tersebut tidak menyediakan contoh file CSV atau spesifikasi header lengkap yang dapat digunakan untuk memvalidasi alias parser. Panduan BRI juga membedakan alur laporan Transaksi dan Settlement. Karena itu, nama kolom pada contoh settlement/EDC atau nama laporan tidak boleh dipakai untuk menebak skema CSV transaksi QRIS.

Referensi resmi yang menjelaskan fitur laporan, bukan spesifikasi header CSV:
- [RIPLAY umum BRImerchant](https://bri.co.id/documents/20123/0/RIPLAY%2BUMUM%2BBRIMERCHANT.pdf/76aba846-ef65-639b-72a7-b7c56c43f425?t=1762334949967).
- [RIPLAY BRImerchant dengan langkah unduh laporan transaksi dan settlement](https://bri.co.id/documents/20123/0/RIPLAY_UMUM%2BBRIMERCHANT%2B%281%29.pdf/8048c277-eb20-4056-61d6-536c8c3161fb?t=1773031241905).

**Status klaim saat ini:** belum ada dasar untuk menyatakan parser kompatibel dengan ekspor `BRImerchant Transaction Report`, `BRImerchant Settlement Report`, atau semua variasi CSV BRI. Parser hanya mencocokkan header berdasarkan alias yang ada; header wajib yang tidak dikenali atau ambigu tetap ditolak. Jenis laporan dan format ekspor harus diidentifikasi dari file merchant aktual sebelum dukungan dinyatakan.

Sebelum kompatibilitas diklaim, validasi harus menggunakan salinan yang disamarkan dari ekspor merchant yang benar-benar diunduh untuk setiap jenis laporan yang hendak didukung. Pertahankan nama header, urutan kolom, delimiter, encoding/BOM, quoting, bentuk baris, serta pola tanggal, nominal, dan status; samarkan nilai sensitif secara konsisten. Catat jenis laporan dan pilihan ekspor yang menghasilkan file. Jangan menambahkan alias header baru hanya berdasarkan dugaan atau contoh buatan.

### Perilaku parser yang sudah diuji secara sintetis

Jika header yang dikonfigurasi cocok, parser:
- mencocokkan nama header, bukan posisi kolom;
- menolak header wajib yang tidak dikenal atau ambigu;
- memproses CSV UTF-8, BOM, quoted field, escaped quote, dan record CRLF;
- memvalidasi referensi, nominal Rupiah bulat positif, mata uang IDR, waktu, status, jenis baris, dan reversal;
- memisahkan baris valid, tidak valid, dan duplikat untuk ditinjau;
- menghitung hash SHA-256 tanpa menyimpan byte atau salinan file sumber.

Perilaku tersebut adalah cakupan tes parser sintetis, bukan hasil validasi pada ekspor merchant BRI. Statement tetap harus berisi **baris transaksi individual**. Total settlement, payout, ringkasan, atau baris non-transaksi bukan bukti transaksi QRIS individual dan tidak diterima sebagai entri rekonsiliasi.

### Entri statement manual

Lapisan repository mendukung pencatatan statement manual dengan batch bertipe `MANUAL`. Data yang diperlukan meliputi provider, referensi transaksi, nominal positif, mata uang IDR, tanggal/waktu transaksi, status sukses dan tidak reversal. RRN, MID, dan informasi merchant dapat disimpan bila tersedia.

Pencatatan manual mensyaratkan attestasi kasir bahwa informasi tersebut telah diperiksa terhadap statement provider yang sebenarnya. Entri manual bukan verifikasi melalui API bank dan tidak dengan sendirinya mengubah penjualan POS menjadi `PAID`.

### Pemilihan kandidat dan konfirmasi

Rekonsiliasi hanya berlaku untuk penjualan `QRIS_STATIC` berstatus `PENDING_VERIFICATION`. Penjualan CASH dan penjualan yang sudah `PAID` tidak dapat direkonsiliasi ulang.

Aturan validasi final mensyaratkan semua hal berikut:

- Status transaksi provider adalah `SUCCESS`, bukan `FAILED`, `REVERSED`, atau `UNKNOWN`.
- Mata uang adalah IDR.
- Referensi provider tidak kosong dan belum digunakan dalam cakupan provider/merchant.
- Nominal provider positif dan sama persis dengan total POS.
- Entri statement belum pernah direkonsiliasi.
- Penjualan POS masih pending, dengan nilai dibayar nol, kembalian nol, dan tanpa waktu konfirmasi.
- MID dibandingkan bila tersedia pada statement yang tersimpan dan konfigurasi POS. Nama merchant dari CSV tidak disimpan pada record statement saat ini; bila MID tidak tersedia atau informasi merchant tidak dapat dibandingkan, aplikasi menampilkan peringatan dan kasir wajib memeriksa nama merchant/MID secara manual pada statement asli sebelum konfirmasi. Aplikasi tidak boleh mengklaim bahwa identitas merchant telah cocok bila tidak ada data pembanding.

Pencarian kandidat tidak sama dengan konfirmasi pembayaran:

- Referensi yang sama dapat mengidentifikasi kandidat, tetapi kasir tetap harus memilih penjualan POS yang tepat dan melakukan konfirmasi akhir.
- Kecocokan nominal dan waktu hanyalah saran untuk membantu peninjauan. Toleransi waktu diberikan secara eksplisit oleh pemanggil; saran ini selalu memerlukan pemilihan manual.
- Nominal saja, tanpa referensi yang cocok atau waktu transaksi untuk perbandingan, tidak menghasilkan kandidat yang dapat diterima otomatis.

Impor, penyimpanan batch, dan saran kandidat tidak pernah menandai penjualan sebagai dibayar. Hanya operasi konfirmasi repository yang melakukan validasi ulang dan menyimpan catatan rekonsiliasi bersama perubahan status penjualan secara atomik. Jika berhasil, penjualan berubah menjadi `PAID`, nilai dibayar menjadi total transaksi, kembalian tetap nol, referensi provider disimpan, dan waktu rekonsiliasi dicatat sebagai waktu konfirmasi. Jika salah satu perubahan gagal, transaksi database harus dibatalkan seluruhnya.

## Riwayat dan backup

Setelah rekonsiliasi berhasil, aplikasi menyimpan catatan audit yang menghubungkan penjualan POS dengan entri statement, metode verifikasi, waktu rekonsiliasi, dan label kasir bila tersedia. Data batch, entri statement, dan catatan rekonsiliasi menggunakan tabel Room lokal; riwayat tidak boleh dianggap sebagai bukti bahwa BRI melakukan verifikasi melalui API.

Versi Room saat ini adalah **7**, termasuk tabel lokal untuk batch statement, entri statement, dan riwayat rekonsiliasi. Format backup JSON saat ini adalah **versi 8**. Backup mencakup status pembayaran penjualan, batch statement, entri statement yang dinormalisasi, dan catatan rekonsiliasi. Pemulihan versi backup lama 2–7 tetap didukung sesuai aturan migrasi backup aplikasi.

Backup dibatasi maksimum 25 MB. File backup JSON tidak dienkripsi oleh aplikasi; simpan file pada lokasi yang aman. Gambar QRIS merchant tetap device-local dan tidak disertakan dalam backup, sehingga harus diunggah ulang pada perangkat baru.

## Data lokal dan privasi

- File CSV dibaca dan diparse di memori. Aplikasi tidak menyimpan salinan isi atau file CSV asli.
- Aplikasi menyimpan data transaksi statement yang telah dinormalisasi dan diperlukan untuk rekonsiliasi, seperti provider, referensi transaksi, RRN, MID bila tersedia, nominal, mata uang, waktu transaksi, status, hash file, serta metadata batch dan audit.
- Data rekonsiliasi disimpan pada database lokal perangkat. Fitur ini tidak mengunggah statement ke server BERKAH POS dan tidak memanggil BRI, API bank, callback, atau gateway pembayaran.
- Aplikasi tidak meminta atau menyimpan kredensial bank maupun kata sandi rekening.
- Pengguna tetap bertanggung jawab atas file statement sumber, keamanan perangkat, dan keamanan file backup JSON.
- OCR tidak termasuk dalam fitur yang didokumentasikan ini.

## Batasan dan tanggung jawab

- BERKAH POS tidak membaca payload QR untuk memverifikasi keaslian QR atau status pembayaran.
- Screenshot pelanggan bukan bukti penerimaan dana.
- Pembayaran pelanggan tetap diproses melalui aplikasi pembayaran dan kanal merchant yang sesuai; BERKAH POS tidak menjadi gateway pembayaran.
- Saat perangkat POS offline, gambar QRIS lokal tetap dapat ditampilkan dan transaksi dapat disimpan sebagai pending. Status pending tetap belum terverifikasi.
- Settlement/payout totals tidak dapat menggantikan bukti transaksi individual.
- Jangan menyatakan bahwa impor, pencocokan nominal/waktu, atau pemilihan kandidat telah mengonfirmasi pembayaran.
- Layar rekonsiliasi memerlukan tindakan kasir dan bukti pada statement transaksi individual; aplikasi tidak memverifikasi pembayaran secara otomatis melalui bank.

## Validasi simulasi UI QRIS

POS/Room instrumentation test pada API 36 mencakup checkout CASH, konfirmasi QRIS langsung, penyimpanan QRIS pending tanpa checkbox konfirmasi langsung, status struk pending dengan pembayaran/kembalian nol, dan kegagalan penyimpanan pending yang harus mempertahankan keranjang serta stok.

Test UI menggunakan gambar visual dummy non-scannable yang dibuat saat test dan konfigurasi lokal. Gambar fixture tersebut **bukan QRIS payload, bukan QR merchant BRI, dan tidak dapat menerima pembayaran**. Test hanya memvalidasi perilaku UI dan penyimpanan lokal; test atau screenshot aplikasi tidak dapat menggantikan pemeriksaan dana masuk pada kanal merchant BRI resmi.
