# Pembayaran QRIS Statis dan Rekonsiliasi Offline — BERKAH POS

## Ruang lingkup

**Source baseline diperiksa pada 16 Desember 2026:** Android `main` commit `638ab9b9ef777fe69d12e18b110fd5c5c7ecf3f6`, tree `11a86a471a7517ed78011198e38a19667420e322`. Kode pada PR yang belum merged tidak menjadi bagian dari baseline ini.

BERKAH POS Android menggunakan QRIS MPM Statis milik merchant. Aplikasi menyimpan dan menampilkan gambar QRIS resmi secara lokal. Aplikasi tidak menggunakan API bank/PJP, backend pembayaran, kredensial merchant, callback, atau gateway untuk memverifikasi pembayaran.

QRIS Statis memiliki dua jalur pencatatan di Kasir:

- **Konfirmasi sekarang** — kasir telah melihat dana masuk pada kanal resmi merchant dan mencatat penjualan sebagai `PAID`.
- **Simpan menunggu verifikasi** — penjualan dan pengurangan stok disimpan sebagai `PENDING_VERIFICATION`; status ini bukan bukti bahwa pembayaran telah diterima.

**Ketersediaan rekonsiliasi di antarmuka:** buka **Riwayat transaksi → Rekonsiliasi QRIS**. Layar menyediakan pencatatan statement manual dengan attestasi kasir, pemilihan entri dan kandidat, validasi, konfirmasi eksplisit, serta riwayat rekonsiliasi. File laporan tidak diimpor; kasir memasukkan data transaksi secara manual setelah memeriksa statement asli. Tidak ada verifikasi otomatis melalui API bank; hanya konfirmasi rekonsiliasi yang disimpan secara atomik pada database lokal dapat mengubah transaksi pending menjadi `PAID`.

## Konfigurasi merchant

1. Buka **Pengaturan → Pembayaran QRIS Statis**.
2. Isi nama merchant persis sesuai data pendaftaran pada penyedia QRIS.
3. Unggah gambar QRIS MPM Statis resmi yang digunakan usaha (PNG, JPEG, atau WebP; maksimum 8 MB).
4. Periksa QR yang ditampilkan dan cocokkan nama merchant serta rekening penerima melalui kanal resmi penyedia QRIS.
5. Aktifkan QRIS hanya setelah pemeriksaan tersebut selesai.

Gambar disalin ke direktori privat aplikasi. URI sumber tidak disimpan. Berkas QRIS tidak disertakan dalam backup POS; setelah pindah perangkat atau instalasi baru, merchant harus mengunggah ulang QR resmi. Mode demonstrasi menggunakan preferensi dan database terpisah dan tidak dapat mengatur QR merchant nyata.

## Alur pembayaran di Kasir

### Konfirmasi sekarang

1. Kasir memilih **QRIS Statis** pada halaman Kasir.
2. BERKAH POS menampilkan QR merchant dan total transaksi yang harus dibayar.
3. Pelanggan memindai QR dan membayar nominal persis sebesar total tagihan.
4. Kasir memeriksa dana masuk pada aplikasi atau kanal resmi merchant melalui penyedia QRIS. Screenshot pelanggan bukan bukti penerimaan dana.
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

Bagian ini menjelaskan aturan domain, repository, dan alur yang dapat dijalankan dari layar **Riwayat transaksi → Rekonsiliasi QRIS**.

### Entri statement manual

Lapisan repository mendukung pencatatan statement manual dengan batch bertipe `MANUAL`. Data yang diperlukan meliputi provider, referensi transaksi, nominal positif, mata uang IDR, tanggal/waktu transaksi, status sukses dan tidak reversal. RRN, MID, dan informasi merchant dapat disimpan bila tersedia.

Pencatatan manual mensyaratkan attestasi kasir bahwa informasi tersebut telah diperiksa terhadap statement provider yang sebenarnya. Entri manual bukan verifikasi melalui API bank dan tidak dengan sendirinya mengubah penjualan POS menjadi `PAID`. Setiap catatan harus mewakili satu transaksi individual; total settlement, payout, atau ringkasan tidak dapat menggantikan bukti transaksi individual.

### Pemilihan kandidat dan konfirmasi

Rekonsiliasi hanya berlaku untuk penjualan `QRIS_STATIC` berstatus `PENDING_VERIFICATION`. Penjualan CASH dan penjualan yang sudah `PAID` tidak dapat direkonsiliasi ulang.

Aturan validasi final mensyaratkan semua hal berikut:

- Status transaksi provider adalah `SUCCESS`, bukan `FAILED`, `REVERSED`, atau `UNKNOWN`.
- Mata uang adalah IDR.
- Referensi provider tidak kosong dan belum digunakan dalam cakupan provider/merchant.
- Nominal provider positif dan sama persis dengan total POS.
- Entri statement belum pernah direkonsiliasi.
- Penjualan POS masih pending, dengan nilai dibayar nol, kembalian nol, dan tanpa waktu konfirmasi.
- MID dibandingkan bila tersedia pada statement yang tersimpan dan konfigurasi POS. Informasi merchant yang tidak tersedia pada catatan manual tidak boleh dianggap cocok; bila MID tidak tersedia atau informasi merchant tidak dapat dibandingkan, aplikasi menampilkan peringatan dan kasir wajib memeriksa nama merchant/MID pada statement asli sebelum konfirmasi. Aplikasi tidak boleh mengklaim bahwa identitas merchant telah cocok bila tidak ada data pembanding.

Pencarian kandidat tidak sama dengan konfirmasi pembayaran:

- Referensi yang sama dapat mengidentifikasi kandidat, tetapi kasir tetap harus memilih penjualan POS yang tepat dan melakukan konfirmasi akhir.
- Kecocokan nominal dan waktu hanyalah saran untuk membantu peninjauan. Toleransi waktu diberikan secara eksplisit oleh pemanggil; saran ini selalu memerlukan pemilihan manual.
- Nominal saja, tanpa referensi yang cocok atau waktu transaksi untuk perbandingan, tidak menghasilkan kandidat yang dapat diterima otomatis.

Pencatatan manual, penyimpanan batch, dan saran kandidat tidak pernah menandai penjualan sebagai dibayar. Hanya operasi konfirmasi repository yang melakukan validasi ulang dan menyimpan catatan rekonsiliasi bersama perubahan status penjualan secara atomik. Jika berhasil, penjualan berubah menjadi `PAID`, nilai dibayar menjadi total transaksi, kembalian tetap nol, referensi provider disimpan, dan waktu rekonsiliasi dicatat sebagai waktu konfirmasi. Jika salah satu perubahan gagal, transaksi database harus dibatalkan seluruhnya.

## Riwayat dan backup

Setelah rekonsiliasi berhasil, aplikasi menyimpan catatan audit yang menghubungkan penjualan POS dengan entri statement, metode verifikasi, waktu rekonsiliasi, dan label kasir bila tersedia. Data batch, entri statement, dan catatan rekonsiliasi menggunakan tabel Room lokal; riwayat tidak boleh dianggap sebagai bukti bahwa penyedia melakukan verifikasi melalui API.

Versi Room saat ini adalah **8**, termasuk tabel lokal untuk batch statement, entri statement, dan riwayat rekonsiliasi. Payload backup JSON saat ini adalah **schema versi 10**. Backup mencakup status pembayaran penjualan, batch statement, entri statement yang dinormalisasi, catatan rekonsiliasi, dan perubahan nilai persediaan yang dicatat. Pemulihan schema backup versi 2–10 didukung sesuai aturan kompatibilitas backup aplikasi.

Payload JSON dibatasi maksimum 25 MiB dan ekspor baru disimpan sebagai `.btpbackup` terenkripsi AES-256-GCM, dengan kunci PBKDF2-HMAC-SHA256 600.000 iterasi. Kata sandi 12–128 karakter tidak disimpan dan tidak dapat dipulihkan. File JSON plaintext legacy tetap dapat dipulihkan tetapi tidak dienkripsi secara retroaktif. Gambar/konfigurasi QRIS merchant tetap device-local dan tidak disertakan dalam backup, sehingga harus diatur ulang pada perangkat baru.

## Status kompatibilitas ekspor BRI

BERKAH POS V1 pada Android `main` saat ini tidak menyediakan alur impor laporan CSV BRImerchant, Transaction Report, atau Settlement Report. Rekonsiliasi QRIS V1 menggunakan pencatatan statement manual yang dilakukan kasir setelah memeriksa statement transaksi individual melalui kanal resmi merchant.

**Kompatibilitas format ekspor CSV BRI belum diverifikasi.** Belum ada file ekspor transaksi atau settlement BRImerchant asli yang telah diperiksa sebagai fixture terverifikasi. Contoh CSV sintetis atau header buatan pengujian tidak membuktikan bahwa parser cocok dengan ekspor merchant sebenarnya. Karena itu, dokumentasi dan aplikasi tidak boleh mengklaim bahwa BERKAH POS membaca atau mendukung format BRImerchant tertentu.

Sebelum dukungan impor file dipertimbangkan, header, format nominal, waktu, status, referensi transaksi, dan identitas merchant harus diverifikasi terhadap salinan ekspor asli yang telah disamarkan. Transaction Report dan Settlement Report harus dinilai terpisah; total settlement/payout tidak dapat menggantikan bukti transaksi QRIS individual. Jangan menambahkan alias header atau aturan parsing berdasarkan tebakan.

## Status kompatibilitas ekspor BRI

BERKAH POS V1 pada Android `main` saat ini tidak menyediakan alur impor laporan CSV BRImerchant, Transaction Report, atau Settlement Report. Rekonsiliasi QRIS V1 menggunakan pencatatan statement manual yang dilakukan kasir setelah memeriksa statement transaksi individual melalui kanal resmi merchant.

**Kompatibilitas format ekspor CSV BRI belum diverifikasi.** Belum ada file ekspor transaksi atau settlement BRImerchant asli yang telah diperiksa sebagai fixture terverifikasi. Contoh CSV sintetis atau header buatan pengujian tidak membuktikan bahwa parser cocok dengan ekspor merchant sebenarnya. Karena itu, dokumentasi dan aplikasi tidak boleh mengklaim bahwa BERKAH POS membaca atau mendukung format BRImerchant tertentu.

Sebelum dukungan impor file dipertimbangkan, header, format nominal, waktu, status, referensi transaksi, dan identitas merchant harus diverifikasi terhadap salinan ekspor asli yang telah disamarkan. Transaction Report dan Settlement Report harus dinilai terpisah; total settlement/payout tidak dapat menggantikan bukti transaksi QRIS individual. Jangan menambahkan alias header atau aturan parsing berdasarkan tebakan.

## Data lokal dan privasi

- Aplikasi tidak menyediakan impor file CSV; data statement dimasukkan secara manual oleh kasir setelah pemeriksaan pada sumber resmi.
- Aplikasi menyimpan data transaksi statement yang dimasukkan secara manual dan diperlukan untuk rekonsiliasi, seperti provider, referensi transaksi, RRN, MID bila tersedia, nominal, mata uang, waktu transaksi, status, serta metadata batch dan audit. Metadata CSV lama tetap dibaca untuk kompatibilitas data/backup sebelumnya.
- Data rekonsiliasi disimpan pada database lokal perangkat. Fitur ini tidak mengunggah statement ke server BERKAH POS dan tidak memanggil API penyedia, callback, atau gateway pembayaran.
- Aplikasi tidak meminta atau menyimpan kredensial bank maupun kata sandi rekening.
- Pengguna tetap bertanggung jawab atas file statement sumber, keamanan perangkat, dan keamanan file backup JSON.
- OCR tidak termasuk dalam fitur yang didokumentasikan ini.

## Batasan dan tanggung jawab

- BERKAH POS tidak membaca payload QR untuk memverifikasi keaslian QR atau status pembayaran.
- Screenshot pelanggan bukan bukti penerimaan dana.
- Pembayaran pelanggan tetap diproses melalui aplikasi pembayaran dan kanal merchant yang sesuai; BERKAH POS tidak menjadi gateway pembayaran.
- Saat perangkat POS offline, gambar QRIS lokal tetap dapat ditampilkan dan transaksi dapat disimpan sebagai pending. Status pending tetap belum terverifikasi.
- Settlement/payout totals tidak dapat menggantikan bukti transaksi individual.
- Jangan menyatakan bahwa pencatatan manual, pencocokan nominal/waktu, atau pemilihan kandidat telah mengonfirmasi pembayaran.
- Layar rekonsiliasi memerlukan tindakan kasir dan bukti pada statement transaksi individual; aplikasi tidak memverifikasi pembayaran secara otomatis melalui bank.

## Validasi simulasi UI QRIS

POS/Room instrumentation test pada API 36 mencakup checkout CASH, konfirmasi QRIS langsung, penyimpanan QRIS pending tanpa checkbox konfirmasi langsung, status struk pending dengan pembayaran/kembalian nol, dan kegagalan penyimpanan pending yang harus mempertahankan keranjang serta stok.

Test UI menggunakan gambar visual dummy non-scannable yang dibuat saat test dan konfigurasi lokal. Gambar fixture tersebut **bukan QRIS payload merchant sebenarnya dan tidak dapat menerima pembayaran**. Test hanya memvalidasi perilaku UI dan penyimpanan lokal; test atau screenshot aplikasi tidak dapat menggantikan pemeriksaan dana masuk pada kanal resmi merchant.
