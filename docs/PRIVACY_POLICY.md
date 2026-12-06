# Kebijakan Privasi BERKAH POS

**Versi:** 1.0  
**Terakhir diperbarui:** 29 November 2026  
**Pemilik dan pengelola:** Berkah Tiga Puteri  
**Email dukungan dan privasi:** admin@berkahtigaputeri.co.id  
**Telepon resmi:** +6288298980621  
**Website:** https://berkahtigaputeri.co.id/  
**URL kebijakan publik:** https://berkahtigaputeri.co.id/kebijakan-privasi/

## 1. Pengelola dan cakupan

Website dan aplikasi Android BERKAH POS dikelola oleh Berkah Tiga Puteri sebagai pemilik dan pengelola produk. Kebijakan ini berlaku untuk website informasi Berkah Tiga Puteri dan versi Android BERKAH POS dengan application ID `id.co.berkahtigaputeri.btp`.

Kebijakan ini menjelaskan versi aplikasi POS lokal yang tersedia saat ini. Fitur layanan online atau SaaS yang kelak memproses data di server akan memerlukan penjelasan dan pembaruan kebijakan sebelum diaktifkan bagi pengguna.

## 2. Informasi pada website

Website ini menyediakan halaman informasi organisasi, produk, dukungan, kontak, dan dokumen kebijakan. Versi website saat ini tidak menyediakan pendaftaran akun, formulir pengiriman data, atau pembayaran online. Ketika pengunjung memilih tautan email, aplikasi email pada perangkat pengunjung akan dibuka; isi pesan hanya dikirim setelah pengunjung memutuskan untuk mengirimkannya.

Penyedia hosting dapat memproses informasi teknis yang diperlukan untuk mengirimkan halaman dan menjaga keamanan layanan, seperti alamat IP, waktu permintaan, halaman yang diminta, serta informasi browser atau perangkat. Pemrosesan teknis tersebut tunduk pada ketentuan penyedia hosting dan pengaturan layanan yang digunakan.

## 3. Data yang disimpan oleh aplikasi Android

Pengguna dapat memasukkan data operasional usaha, termasuk nama toko, nama pemilik toko, alamat dan nomor telepon toko, catatan bawah struk, kategori, nama produk, SKU, harga, stok, transaksi penjualan, rincian item transaksi, serta preferensi ambang stok rendah. Data tersebut disimpan secara lokal pada perangkat menggunakan database SQLite/Room dan Preferences DataStore.

## 4. Pengiriman dan pembagian data

Fungsi POS inti dan analisis penjualan tetap offline-first. Izin Android `INTERNET` digunakan khusus untuk HTTPS pendaftaran terminal dan pemeriksaan status/credential melalui control plane OCDE ketika pengguna memindai QR Owner atau meminta pemeriksaan status. Izin ini tidak digunakan untuk mengirim data penjualan, produk, stok, pembelian, pelanggan, struk, QRIS, biaya, laba, atau hasil analitik.

Data enrollment yang dikirim meliputi token undangan acak sekali-pakai yang berlaku 10 menit, device ID, installation ID, label/peran terminal, public key dan fingerprint P-256, challenge/nonce berumur pendek, tanda tangan bukti kepemilikan private key, serta permintaan status dan credential. Private key tidak diekspor dari Android Keystore.

Control plane hanya menyimpan metadata administrasi: akun/sesi admin, merchant/store ID dan label, identitas instalasi/perangkat, public key/fingerprint, status persetujuan/pencabutan, hash invitation dan nonce, credential bertanda tangan, serta audit administratif. Control plane tidak menyimpan data operasional POS. Komunikasi inventori terminal tetap dirancang berlangsung langsung pada Wi-Fi toko, bukan melalui server website.

Jika pengguna memilih fitur berbagi struk, konten struk diteruskan ke aplikasi penerima yang dipilih pengguna. Aplikasi penerima dan penyedia layanannya memiliki kebijakan privasi sendiri.


## 5. Backup dan pemulihan

Pengguna dapat mengekspor dan memulihkan backup JSON melalui pemilih file Android. File backup dapat memuat profil toko, kategori, produk, stok, transaksi, rincian struk, dan preferensi ambang stok rendah. **File backup JSON tidak dienkripsi oleh aplikasi.** Pengguna bertanggung jawab memilih lokasi penyimpanan yang aman, membatasi akses file, dan menghapus file cadangan ketika tidak lagi diperlukan.

## 6. Retensi dan penghapusan

Data POS tetap berada di perangkat sampai diubah atau dihapus oleh pengguna, data aplikasi dihapus melalui pengaturan Android, atau aplikasi dihapus. File backup yang diekspor tetap berada di lokasi yang dipilih pengguna dan harus dihapus terpisah. Metadata enrollment, credential dan audit administratif disimpan selama diperlukan untuk pengelolaan kepercayaan perangkat; Owner dapat mencabut status perangkat. Undangan dan challenge/nonce berumur pendek. Penghapusan data lokal tidak otomatis menghapus catatan administratif enrollment.


## 7. Keamanan

Private key terminal berada di Android Keystore; control plane hanya menerima public key dan bukti tanda tangan. Sesi admin menggunakan cookie aman, token opaque yang disimpan sebagai hash, verifikasi Origin/CSRF, dan pemeriksaan Owner di server. Owner approval diwajibkan sebelum credential aktif diterbitkan. Pengguna tetap perlu mengamankan perangkat dan file backup karena backup JSON tidak dienkripsi oleh aplikasi. Tidak ada metode penyimpanan atau transmisi yang bebas dari seluruh risiko.


## 8. Privasi anak

BERKAH POS merupakan alat pencatatan usaha yang ditujukan kepada pengelola usaha, bukan aplikasi yang dirancang atau dipasarkan untuk anak-anak.

## 9. Hak dan permintaan privasi

Untuk pertanyaan tentang kebijakan ini atau permintaan terkait informasi yang secara sukarela Anda kirimkan kepada pengelola, hubungi **admin@berkahtigaputeri.co.id**. Karena data POS disimpan lokal pada perangkat, pengelola tidak dapat melihat, mengubah, atau menghapus data tersebut dari jarak jauh.

Jangan mengirimkan file backup atau informasi pelanggan melalui email kecuali benar-benar diperlukan dan Anda telah memahami isi file tersebut.

## 10. Perubahan kebijakan

Kebijakan ini dapat diperbarui apabila fitur aplikasi, website, atau proses pemrosesan informasi berubah. Versi dan tanggal pembaruan terbaru akan dicantumkan pada halaman kebijakan publik.

## 11. Hubungi kami

**Berkah Tiga Puteri**  
Email: [admin@berkahtigaputeri.co.id](mailto:admin@berkahtigaputeri.co.id)  
Telepon: [+6288298980621](tel:+6288298980621)  
Website: [berkahtigaputeri.co.id](https://berkahtigaputeri.co.id/)
