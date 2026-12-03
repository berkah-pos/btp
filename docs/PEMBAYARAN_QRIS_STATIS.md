# Pembayaran QRIS Statis — BERKAH POS

## Ruang lingkup

BERKAH POS Android menggunakan QRIS MPM Statis milik merchant. Aplikasi menyimpan dan menampilkan gambar QRIS resmi secara lokal. Implementasi ini tidak menggunakan BRIAPI, backend, kredensial merchant, koneksi internet, atau verifikasi pembayaran otomatis.

## Konfigurasi merchant

1. Buka **Pengaturan → Pembayaran QRIS Statis**.
2. Isi nama merchant persis sesuai identitas yang terdaftar di BRI.
3. Unggah gambar QRIS MPM Statis resmi dari BRI (PNG, JPEG, atau WebP; maksimum 8 MB).
4. Periksa QR yang ditampilkan dan cocokkan nama merchant serta rekening penerima melalui kanal resmi BRI.
5. Aktifkan QRIS hanya setelah pemeriksaan tersebut selesai.

Gambar disalin ke direktori privat aplikasi. URI sumber tidak disimpan. Berkas QRIS tidak disertakan dalam backup POS; setelah pindah perangkat atau instalasi baru, merchant harus mengunggah ulang QR resmi. Mode demonstrasi menggunakan preferensi dan database terpisah dan tidak dapat mengatur QR merchant nyata.

## Alur pembayaran

1. Kasir memilih **QRIS Statis** pada halaman Kasir.
2. BERKAH POS menampilkan QR merchant dan total transaksi yang harus dibayar.
3. Pelanggan memindai QR dan memasukkan nominal persis sebesar total tagihan.
4. Kasir memeriksa dana masuk pada aplikasi atau kanal merchant BRI yang resmi. Screenshot pelanggan bukan bukti penerimaan dana.
5. Kasir mencentang konfirmasi setelah dana benar-benar terlihat. Untuk QRIS, nominal yang dibayar harus sama persis dengan total tagihan; pembayaran lebih/kurang tidak diterima sebagai transaksi QRIS.
6. Checkout menyimpan penjualan, metode pembayaran, referensi opsional, dan waktu konfirmasi kasir dalam satu transaksi Room yang sama dengan pengurangan stok.

Tidak ada transaksi QRIS atau pengurangan stok yang disimpan jika konfirmasi kasir tidak diberikan. Repository juga memvalidasi konfirmasi dan jumlah pembayaran sehingga aturan tidak hanya bergantung pada UI.

## Batasan dan tanggung jawab

- BERKAH POS tidak membaca payload QR untuk memverifikasi keaslian, tidak menghubungi BRI, dan tidak menerima callback pembayaran.
- QR yang diunggah wajib berasal dari kanal resmi BRI untuk merchant yang benar. Nama yang diketik pengguna bukan verifikasi identitas QR.
- Pembayaran pelanggan tetap memerlukan koneksi dan akun pembayaran yang dapat menggunakan QRIS.
- Saat perangkat POS offline, QR lokal tetap dapat ditampilkan. Namun kasir hanya boleh menyelesaikan transaksi setelah dapat memeriksa penerimaan dana pada kanal resmi merchant.
- Status konfirmasi dicatat sebagai konfirmasi manual kasir, bukan bukti settlement yang diverifikasi oleh sistem.

## Data dan migrasi

- Room schema dinaikkan dari versi 4 ke 5.
- Transaksi historis dimigrasikan sebagai `CASH`; tidak ada transaksi lama yang diubah menjadi QRIS.
- Metadata transaksi baru: `paymentMethod`, `paymentReference`, dan `paymentConfirmedAtEpochMillis`.
- Format backup dinaikkan ke versi 6. Backup lama tetap didukung; konfigurasi gambar QR merchant tetap device-local dan harus diunggah ulang pada perangkat tujuan.
- Manifest Android tidak menambahkan permission `INTERNET`.

## Validasi simulasi UI QRIS

POS/Room instrumentation test pada API 36 menjalankan dua test repository QRIS: checkout ditolak tanpa konfirmasi kasir dan checkout diterima hanya dengan nominal persis serta konfirmasi manual. Test UI tambahan menggunakan gambar visual dummy non-scannable yang dibuat saat test, konfigurasi DataStore lokal, nominal tagihan, status tombol sebelum/sesudah konfirmasi, dan metadata struk.

Gambar fixture tersebut **bukan QRIS payload, bukan QR merchant BRI, dan tidak dapat menerima pembayaran**. Test ini hanya mensimulasikan integrasi layar dan penyimpanan lokal. Uji merchant nyata tetap harus menggunakan QRIS MPM Statis resmi yang diterbitkan BRI untuk merchant BERKAH TIGA PUTERI, lalu memeriksa transaksi masuk pada kanal merchant BRI resmi sebelum kasir mengonfirmasi transaksi. Tidak ada test atau screenshot aplikasi yang dapat menggantikan konfirmasi settlement tersebut.