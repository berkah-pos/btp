# Kebijakan Privasi BERKAH POS

**Versi:** 1.3  
**Terakhir diperbarui:** 1 Desember 2026  
**Pemilik dan pengelola:** Berkah Tiga Puteri  
**Email dukungan dan privasi:** admin@berkahtigaputeri.co.id  
**Telepon resmi:** +6288298980621  
**Website:** https://berkahtigaputeri.co.id/  
**URL kebijakan publik:** https://berkahtigaputeri.co.id/kebijakan-privasi/

## 1. Pengelola dan cakupan

Website dan aplikasi Android BERKAH POS dikelola oleh Berkah Tiga Puteri sebagai pemilik dan pengelola produk. Kebijakan ini berlaku untuk website informasi Berkah Tiga Puteri dan versi Android BERKAH POS dengan application ID `id.co.berkahtigaputeri.btp`.

Kebijakan ini menjelaskan versi aplikasi POS lokal yang tersedia saat ini. Fitur online atau SaaS yang kelak memproses data di server memerlukan penjelasan dan pembaruan kebijakan sebelum diaktifkan bagi pengguna.

## 2. Informasi pada website

Website menyediakan halaman informasi organisasi, produk, dukungan, kontak, dan dokumen kebijakan. Versi website saat ini tidak menyediakan pendaftaran akun, formulir pengiriman data, atau pembayaran online. Ketika pengunjung memilih tautan email, aplikasi email pada perangkat pengunjung akan dibuka; isi pesan hanya dikirim setelah pengunjung memutuskan untuk mengirimkannya.

Penyedia hosting dapat memproses informasi teknis yang diperlukan untuk mengirimkan halaman dan menjaga keamanan layanan, seperti alamat IP, waktu permintaan, halaman yang diminta, serta informasi browser atau perangkat. Pemrosesan teknis tersebut tunduk pada ketentuan penyedia hosting dan pengaturan layanan yang digunakan.

## 3. Data yang disimpan dan diproses oleh aplikasi Android

Data POS disimpan secara lokal pada perangkat menggunakan database SQLite/Room. Preferensi tertentu disimpan melalui Preferences DataStore. Kategori data yang dapat dimasukkan atau dihasilkan dari aktivitas pengguna meliputi:

- **Profil usaha:** nama toko, nama pemilik, alamat dan nomor telepon toko, catatan bawah struk, serta snapshot identitas toko yang melekat pada transaksi historis.
- **Katalog dan persediaan:** nama dan kategori produk, SKU, barcode, harga jual, jumlah stok, serta nilai persediaan atau informasi biaya untuk pencatatan harga pokok penjualan (HPP).
- **Penjualan dan pembayaran:** nomor dan waktu transaksi, subtotal, diskon, pajak, total, jumlah pembayaran, kembalian, serta snapshot nama produk/SKU, harga satuan, kuantitas, nilai item, diskon, pajak, dan biaya item saat transaksi.
- **Pembelian persediaan:** nomor dan tanggal pembelian, nama pemasok bila diisi, catatan, snapshot produk/SKU, kuantitas, harga beli satuan, subtotal, biaya tambahan yang dialokasikan, serta nilai persediaan setelah pembelian.
- **Biaya dan penyesuaian stok:** kategori, deskripsi, nominal dan tanggal biaya operasional; jenis penyesuaian, produk, kuantitas, perubahan nilai persediaan atau kerugian, catatan, dan waktu pencatatan.
- **Retur penjualan:** nomor dan tanggal retur, transaksi asal, item dan kuantitas yang diretur, pembalikan nilai penjualan/pajak/biaya, nominal pengembalian kas yang dicatat, serta status barang dimasukkan kembali ke stok.
- **Preferensi aplikasi:** ambang stok rendah dan pilihan tema terang/gelap.

Pengguna dapat mengaktifkan Mode Demonstrasi. Mode ini menggunakan basis data terpisah dengan katalog dan riwayat transaksi sintetis untuk mencoba alur POS dan Insight Penjualan. Data demonstrasi tidak dicampur dengan basis data usaha utama.

Dashboard dan analisis memproses data produk, transaksi, persediaan, biaya, dan retur yang tersimpan untuk menghitung omzet, pertumbuhan, ringkasan produk, informasi HPP/laba-rugi, dan hasil analitik terkait. Fitur prediktif Level 2 memproses data secara lokal untuk:
- Memperkirakan omzet tujuh hari kalender lokal lengkap berikutnya setelah tersedia riwayat minimal 56 hari lengkap dan berurutan.
- Menghitung unit penjualan yang tercatat selama 28 hari kalender lengkap dan estimasi cakupan stok bersyarat bagi produk aktif yang memenuhi syarat bukti penjualan.
- Menandai kandidat pencilan statistik untuk omzet dan jumlah transaksi harian berdasarkan baseline historis hari yang sama dalam minggu.

Hasil analisis merupakan perhitungan bantu di perangkat berdasarkan data yang dimasukkan pengguna, bukan data baru yang dikumpulkan dari sumber eksternal. Hasil tersebut bukan jaminan hasil usaha atau pengganti pemeriksaan catatan sumber.

### Pemindaian barcode dan kamera

Jika pengguna memilih pemindai barcode dan memberikan izin kamera, aplikasi mengakses kamera untuk membaca barcode produk. Frame kamera diproses langsung di perangkat oleh CameraX/ZXing. Aplikasi tidak menyimpan foto atau video hasil pemindaian dan tidak mengirim frame kamera ke server. Input barcode manual tetap tersedia tanpa izin kamera.

## 4. Pengiriman dan pembagian data

Fungsi POS inti dan analisis lokal pada implementasi Android saat ini tidak memerlukan akun, sinkronisasi, server aplikasi, atau koneksi ke model AI eksternal. Pada source dan konfigurasi build yang diperiksa, aplikasi tidak mendeklarasikan izin Android `INTERNET` dan tidak menyertakan layanan LLM/AI cloud, SDK iklan, analitik, Firebase, atau pelaporan crash pihak ketiga.

Aplikasi tidak mengirim data POS lokal maupun hasil analisisnya ke server Berkah Tiga Puteri. Jika pengguna memilih fitur berbagi struk, konten struk diteruskan ke aplikasi penerima yang dipilih pengguna. Aplikasi penerima dan penyedia layanannya memiliki kebijakan privasi sendiri. Pengelola hanya menerima informasi yang secara sukarela dikirimkan pengguna melalui email atau kanal komunikasi lain.

Tautan website, email, atau telepon yang dipilih pengguna dapat membuka aplikasi browser, email, atau telepon di luar BERKAH POS. Pemrosesan setelah pengguna berpindah ke aplikasi lain mengikuti ketentuan penyedia aplikasi atau layanan tersebut.

## 5. Backup dan pemulihan

Pengguna dapat mengekspor dan memulihkan backup JSON melalui pemilih file Android. File backup dapat memuat profil toko, kategori, produk dan barcode, nilai persediaan, transaksi dan rincian item, pembelian dan rincian pembelian, nama pemasok yang diisi, biaya operasional, penyesuaian stok/kerugian, retur dan rincian retur, serta preferensi ambang stok rendah.

**File backup JSON tidak dienkripsi oleh aplikasi.** File dapat berisi data usaha dan informasi finansial yang sensitif. Pengguna bertanggung jawab memilih lokasi penyimpanan yang aman, membatasi akses file, dan menghapus file cadangan ketika tidak lagi diperlukan. Pengguna juga perlu memahami isi file sebelum membagikannya kepada pihak lain.

## 6. Retensi dan penghapusan

Data POS tetap berada di perangkat sampai diubah atau dihapus oleh pengguna, data aplikasi dihapus melalui pengaturan Android, atau aplikasi dihapus dari perangkat. File backup yang diekspor tetap berada di lokasi yang dipilih pengguna dan harus dihapus secara terpisah oleh pengguna. Pengelola tidak dapat melihat, mengubah, atau menghapus data lokal dari jarak jauh karena data tersebut tidak dikirimkan ke server pengelola.

## 7. Keamanan

Pengelola membatasi pemrosesan data aplikasi pada penyimpanan lokal sebagaimana dijelaskan di atas. Pengguna tetap perlu mengamankan perangkat, mengunci akses perangkat, dan melindungi file backup karena backup JSON tidak dienkripsi oleh aplikasi. Tidak ada metode penyimpanan atau transmisi yang dapat dijanjikan bebas dari seluruh risiko.

## 8. Privasi anak

BERKAH POS merupakan alat pencatatan usaha yang ditujukan kepada pengelola usaha, bukan aplikasi yang dirancang atau dipasarkan untuk anak-anak.

## 9. Hak dan permintaan privasi

Untuk pertanyaan tentang kebijakan ini atau permintaan terkait informasi yang secara sukarela Anda kirimkan kepada pengelola, hubungi **admin@berkahtigaputeri.co.id**. Karena data POS disimpan lokal pada perangkat, pengelola tidak dapat melihat, mengubah, atau menghapus data tersebut dari jarak jauh.

Jangan mengirimkan file backup atau informasi pelanggan melalui email kecuali benar-benar diperlukan dan Anda telah memahami isi file tersebut.

## 10. Perubahan kebijakan

Kebijakan ini dapat diperbarui apabila fitur aplikasi, website, atau proses pemrosesan informasi berubah. Versi dan tanggal pembaruan terbaru akan dicantumkan pada halaman kebijakan publik. Perubahan arsitektur seperti akun, sinkronisasi, backend, atau layanan AI eksternal memerlukan penjelasan privasi yang sesuai sebelum fitur tersebut diaktifkan.

## 11. Hubungi kami

**Berkah Tiga Puteri**  
Email: [admin@berkahtigaputeri.co.id](mailto:admin@berkahtigaputeri.co.id)  
Telepon: [+6288298980621](tel:+6288298980621)  
Website: [berkahtigaputeri.co.id](https://berkahtigaputeri.co.id/)
