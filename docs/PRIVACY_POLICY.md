# Kebijakan Privasi BERKAH POS

**Versi:** 1.4  
**Terakhir diperbarui:** 1 Desember 2026  
**Pemilik dan pengelola:** Berkah Tiga Puteri  
**Email dukungan dan privasi:** admin@berkahtigaputeri.co.id  
**Telepon resmi:** +6288298980621  
**Website:** https://berkahtigaputeri.co.id/  
**URL kebijakan publik:** https://berkahtigaputeri.co.id/kebijakan-privasi/

## 1. Pengelola dan cakupan

Website dan aplikasi Android BERKAH POS dikelola oleh Berkah Tiga Puteri. Kebijakan ini berlaku untuk website informasi Berkah Tiga Puteri dan aplikasi Android BERKAH POS dengan application ID `id.co.berkahtigaputeri.btp`.

Kebijakan ini menjelaskan pemrosesan pada website informasi dan versi aplikasi POS lokal yang berjalan di perangkat. Fitur online atau SaaS yang kelak memproses data pada server memerlukan penilaian, penjelasan, dan pembaruan kebijakan sebelum diaktifkan bagi pengguna.

## 2. Informasi pada website

Website menyediakan halaman informasi organisasi, produk, dukungan, kontak, dan dokumen kebijakan. Versi website saat ini tidak menyediakan pendaftaran akun, formulir pengiriman data, atau pembayaran online. Ketika pengunjung memilih tautan email, aplikasi email pada perangkat pengunjung akan dibuka; isi pesan hanya dikirim setelah pengunjung memutuskan mengirimkannya.

Penyedia hosting dapat memproses informasi teknis yang diperlukan untuk mengirim halaman dan menjaga keamanan layanan, seperti alamat IP, waktu permintaan, halaman yang diminta, serta informasi browser atau perangkat. Pemrosesan teknis tersebut tunduk pada ketentuan penyedia hosting dan pengaturan layanan yang digunakan.

## 3. Data yang disimpan dan diproses oleh aplikasi Android

Pengguna dapat memasukkan data operasional usaha yang disimpan secara lokal menggunakan SQLite/Room dan Preferences DataStore. Kategori data meliputi:

- **Profil toko:** nama toko, nama pemilik, alamat, nomor telepon, catatan bawah struk, serta snapshot informasi toko pada transaksi.
- **Katalog dan persediaan:** kategori, nama produk, SKU, barcode, harga jual, jumlah stok, nilai persediaan, dan biaya pokok yang tercatat.
- **Penjualan:** nomor dan waktu transaksi, subtotal, diskon, pajak, total, jumlah dibayar, kembalian, rincian produk, kuantitas, harga, serta snapshot nama produk dan SKU.
- **Pembelian persediaan:** nomor dan tanggal pembelian, nama pemasok, catatan, subtotal, biaya tambahan, total biaya perolehan, rincian barang, kuantitas, harga beli, alokasi biaya tambahan, dan nilai persediaan setelah pembelian.
- **Beban operasional:** kategori, uraian, nominal, tanggal pencatatan, dan status pembatalan.
- **Penyesuaian persediaan:** jenis penyesuaian, produk, kuantitas, perubahan nilai persediaan, nilai kerugian finansial, catatan, dan waktu pencatatan.
- **Retur penjualan:** nomor dan tanggal retur, transaksi asal, nilai pembalikan penjualan dan pajak, nilai pengembalian kas, pembalikan biaya pokok, rincian barang yang diretur, kuantitas, dan status barang dikembalikan ke stok.
- **Preferensi aplikasi:** termasuk ambang stok rendah dan pilihan tampilan yang disimpan pada perangkat.

Data yang dimasukkan pengguna dapat memuat informasi pribadi milik pemilik toko, pemasok, pelanggan, atau pihak lain. Pengguna bertanggung jawab memastikan dasar pemrosesan, kewenangan, dan pemberitahuan yang diperlukan sebelum memasukkan data tersebut.

## 4. Analisis di perangkat

Dashboard dan fitur Insight membaca data transaksi, produk, persediaan, pembelian, retur, dan beban yang relevan untuk menghasilkan ringkasan penjualan, pertumbuhan, prediksi omzet, kecepatan penjualan produk, estimasi cakupan stok, dan kandidat anomali. Perhitungan analitik dijalankan di perangkat. Hasilnya merupakan informasi bantu, bukan jaminan atau nasihat profesional.

Metode prediksi dan pemantauan menggunakan perhitungan statistik deterministik lokal; fitur ini bukan layanan AI generatif atau model machine learning terlatih eksternal.

## 5. Pengiriman dan pembagian data

Fungsi POS inti dan analisis lokal tidak memerlukan akun, sinkronisasi, server aplikasi, atau koneksi ke model AI eksternal. Pada source dan konfigurasi build yang diperiksa, aplikasi tidak mendeklarasikan izin Android `INTERNET` dan tidak menyertakan SDK iklan, analitik, Firebase, layanan LLM/AI cloud, atau pelaporan crash pihak ketiga.

Aplikasi tidak mengirim data POS lokal maupun hasil analisisnya ke server Berkah Tiga Puteri. Jika pengguna memilih fitur berbagi struk, konten struk diteruskan ke aplikasi penerima yang dipilih pengguna. Aplikasi penerima dan penyedia layanannya memiliki kebijakan privasi sendiri. Pengelola hanya menerima informasi yang secara sukarela dikirimkan pengguna melalui email atau kanal komunikasi lain.

## 6. Backup dan pemulihan

Backup mencakup profil toko, kategori, produk, stok dan nilai persediaan, transaksi dan rincian item, pembelian dan rincian pembelian, beban operasional, penyesuaian persediaan, retur dan rincian retur, serta preferensi ambang stok rendah.

Ekspor baru menghasilkan file `.btpbackup` dengan payload JSON yang dienkripsi menggunakan **AES-256-GCM**. Kunci diturunkan dari kata sandi yang dibuat pengguna melalui **PBKDF2-HMAC-SHA256 dengan 600.000 iterasi**, salt acak, dan IV acak. Kata sandi harus terdiri dari 12–128 karakter. Aplikasi tidak menyimpan atau mengirim kata sandi ke server, dan pengelola tidak dapat memulihkannya jika pengguna lupa.

File JSON dari versi lama tetap dapat dipulihkan untuk kompatibilitas, tetapi file tersebut tidak dienkripsi. Pengguna harus mengamankan file legacy dan file terenkripsi serta menyimpan kata sandi secara terpisah dari file backup. Enkripsi backup tidak mengenkripsi database lokal aplikasi dan tidak melindungi file apabila kata sandi dibagikan atau diketahui pihak lain.

## 7. Retensi dan penghapusan

Data POS lokal tetap berada di perangkat sampai pengguna mengubah atau menghapusnya, menghapus data aplikasi melalui pengaturan Android, atau menghapus aplikasi. File backup yang diekspor tetap berada di lokasi yang dipilih pengguna dan harus dihapus secara terpisah ketika tidak lagi diperlukan. Pengelola tidak dapat menghapus data lokal atau file backup dari jarak jauh.

## 8. Keamanan

Pengguna perlu mengamankan perangkat, membatasi akses ke file backup, dan menjaga kata sandi backup tetap rahasia. Kata sandi yang terlupa tidak dapat dipulihkan; kehilangan kata sandi dapat membuat file `.btpbackup` tidak dapat dibuka. File JSON legacy tidak memiliki enkripsi. Tidak ada metode penyimpanan atau transmisi yang dapat dijanjikan bebas dari seluruh risiko.

## 9. Privasi anak

BERKAH POS merupakan alat pencatatan usaha yang ditujukan kepada pengelola usaha, bukan aplikasi yang dirancang atau dipasarkan untuk anak-anak.

## 10. Hak dan permintaan privasi

Untuk pertanyaan tentang kebijakan ini atau permintaan terkait informasi yang secara sukarela dikirimkan kepada pengelola, hubungi **admin@berkahtigaputeri.co.id**. Karena data POS disimpan lokal pada perangkat, pengelola tidak dapat melihat, mengubah, atau menghapus data tersebut dari jarak jauh.

Jangan mengirim file backup atau informasi pelanggan melalui email kecuali benar-benar diperlukan dan Anda telah memahami isi file tersebut.

## 11. Perubahan kebijakan

Kebijakan ini dapat diperbarui apabila fitur aplikasi, website, atau proses pemrosesan informasi berubah. Versi dan tanggal pembaruan terbaru dicantumkan pada halaman kebijakan publik. Perubahan arsitektur seperti akun, sinkronisasi, backend, atau layanan AI eksternal memerlukan penjelasan privasi yang sesuai sebelum fitur diaktifkan.

## 12. Hubungi kami

**Berkah Tiga Puteri**  
Email: [admin@berkahtigaputeri.co.id](mailto:admin@berkahtigaputeri.co.id)  
Telepon: [+6288298980621](tel:+6288298980621)  
Website: [berkahtigaputeri.co.id](https://berkahtigaputeri.co.id/)
