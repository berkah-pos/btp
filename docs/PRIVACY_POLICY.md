# Kebijakan Privasi BERKAH POS

**Versi:** 1.8  
**Terakhir diperbarui:** 16 Desember 2026  
**Pemilik dan pengelola:** Berkah Tiga Puteri  
**Email dukungan dan privasi:** admin@berkahtigaputeri.co.id  
**Telepon resmi:** +6288298980621  
**Website:** https://berkahtigaputeri.co.id/  
**URL kebijakan publik:** https://berkahtigaputeri.co.id/kebijakan-privasi/

**Baseline source Android yang ditinjau:** `main` pada 16 Desember 2026, commit `638ab9b9ef777fe69d12e18b110fd5c5c7ecf3f6`, tree `11a86a471a7517ed78011198e38a19667420e322`. Referensi ini adalah snapshot historis saat review dimulai; perubahan pada branch remediasi harus lulus CI sebelum diperlakukan sebagai baseline rilis.

## 1. Pengelola dan cakupan

Website dan aplikasi Android BERKAH POS dikelola oleh Berkah Tiga Puteri. Kebijakan ini mencakup website informasi Berkah Tiga Puteri dan aplikasi Android BERKAH POS dengan application ID `id.co.berkahtigaputeri.btp`.

Kebijakan Android ini menjelaskan implementasi POS lokal yang tersedia pada source aplikasi saat ini. Pengaktifan fitur online atau SaaS yang memproses data pada server memerlukan penilaian dan pembaruan kebijakan sebelum digunakan.

## 2. Informasi pada website

Website menyediakan informasi organisasi, produk, panduan, dukungan, kontak, dan dokumen kebijakan. Website tidak menyediakan pendaftaran akun POS, formulir pengiriman data usaha, atau pembayaran online. Ketika pengunjung memilih tautan email atau WhatsApp, aplikasi terkait pada perangkat pengunjung dibuka; isi pesan hanya dikirim setelah pengunjung memutuskan untuk mengirimkannya.

Penyedia hosting dapat memproses informasi teknis yang diperlukan untuk mengirimkan halaman dan menjaga keamanan layanan, misalnya alamat IP, waktu permintaan, halaman yang diminta, dan informasi browser atau perangkat. Pemrosesan tersebut tunduk pada ketentuan penyedia hosting serta konfigurasi layanan yang digunakan.

## 3. Data yang disimpan dan diproses aplikasi Android

Data POS disimpan pada perangkat menggunakan Room/SQLite dan Preferences DataStore. Mode demonstrasi memakai database dan preferensi terpisah dari data usaha utama. Kategori data yang dapat dimasukkan dan diproses meliputi:

- **Profil toko:** nama toko, nama pemilik, alamat, nomor telepon, catatan bawah struk, dan snapshot identitas toko pada transaksi.
- **Katalog dan persediaan:** kategori, nama produk, SKU, barcode, harga jual, jumlah stok, nilai persediaan, informasi biaya/HPP yang dicatat, dan perubahan stok.
- **Penjualan dan pembayaran:** nomor serta waktu transaksi, subtotal, diskon, pajak, total, jumlah dibayar, kembalian, metode/status pembayaran, referensi dan waktu konfirmasi bila dicatat, rincian item, kuantitas, harga, biaya item bila diketahui, dan snapshot nama produk/SKU.
- **Pembelian persediaan:** nomor/tanggal pembelian, pemasok dan catatan bila diisi, produk dan snapshot produk, kuantitas, harga beli, biaya tambahan yang dialokasikan, serta nilai persediaan.
- **Beban operasional:** kategori, uraian, nominal, tanggal, status void, dan metadata audit yang tersedia.
- **Penyesuaian dan kehilangan persediaan:** produk, jenis penyesuaian, kuantitas, perubahan nilai persediaan, kerugian finansial bila diketahui, catatan, dan waktu pencatatan.
- **Retur penjualan:** nomor/tanggal retur, transaksi dan item asal, kuantitas, pembalikan penjualan/pajak/biaya yang dicatat, nilai pengembalian kas yang dicatat, dan status restock.
- **QRIS Statis:** nama merchant, MID bila diisi, status aktif/nonaktif, gambar QR merchant, serta metode, status, referensi, dan waktu konfirmasi pembayaran yang dicatat.
- **Statement dan rekonsiliasi QRIS:** batch statement, provider, sumber pencatatan manual, referensi transaksi provider, RRN/MID bila tersedia, nominal, mata uang, waktu transaksi, status provider ternormalisasi, dan catatan audit rekonsiliasi. Metadata batch lama dapat mempertahankan penanda sumber atau hash historis; hal tersebut bukan bukti adanya fitur impor file aktif.
- **Preferensi aplikasi:** ambang stok rendah dan pilihan tema terang/gelap.

## 4. Penyimpanan lokal dan pemrosesan

Aplikasi tidak menyediakan akun atau login POS. Data usaha POS, analitik, dan rekonsiliasi yang dijelaskan di atas diproses secara lokal. Mode demo terisolasi dari data usaha utama.

Pemindaian barcode/QR menggunakan izin kamera saat pengguna membuka pemindai. Frame kamera diproses di perangkat untuk membaca kode; alur pemindaian tidak menyimpan foto/video hasil pemindaian. Akses Bluetooth digunakan untuk membaca daftar printer yang telah dipasangkan pengguna dan membuat koneksi Bluetooth Classic RFCOMM/SPP ke printer lokal. Implementasi saat ini hanya mengirim halaman tes ESC/POS; pencetakan struk penjualan otomatis belum tersedia dan tidak ada model printer yang dinyatakan tersertifikasi. Koneksi dan hasil cetak tetap memerlukan pengujian pada perangkat fisik dan printer yang digunakan.

Data Room/SQLite, Preferences DataStore, serta gambar QR merchant di penyimpanan privat tidak memiliki implementasi enkripsi app-layer BERKAH POS yang teridentifikasi pada source yang diperiksa. Enkripsi file backup baru tidak boleh ditafsirkan sebagai enkripsi database aktif atau seluruh data lokal.

Source manifest Android yang ditinjau tidak mendeklarasikan izin Android `INTERNET`, dan source yang diperiksa tidak menunjukkan alur otomatis untuk mengunggah data POS, analitik, atau backup ke backend BERKAH POS. Pernyataan ini terbatas pada source yang ditinjau dan tidak meniadakan pemindahan data yang secara sengaja dimulai pengguna melalui Sharesheet, aplikasi penerima, atau lokasi dokumen yang dipilih. Analitik POS dihitung secara deterministik di perangkat; fitur tersebut bukan model machine learning terlatih, bukan LLM, dan bukan layanan AI cloud.

## 5. QRIS Statis dan rekonsiliasi

Aplikasi menyimpan serta menampilkan gambar QRIS Statis merchant yang dipilih pengguna. Gambar dan konfigurasi merchant disimpan di preferensi/penyimpanan privat aplikasi dan tidak disertakan dalam backup JSON.

QRIS V1 menggunakan konfirmasi manual dan pencatatan statement manual. Kasir harus memeriksa penerimaan dana pada kanal resmi merchant sebelum mencatat pembayaran sebagai lunas atau memasukkan statement manual dengan attestasi bahwa data telah diperiksa terhadap statement asli. Aplikasi tidak memanggil API bank/PJP, tidak menerima callback pembayaran otomatis, dan tidak mengimpor file CSV/XLS/XLSX pada alur V1. Referensi, nominal, dan waktu hanya membantu pencocokan; konfirmasi akhir memerlukan tindakan eksplisit kasir. Screenshot pelanggan atau tampilan QR bukan bukti penerimaan dana.

Byte atau salinan isi file CSV asli tidak disimpan oleh aplikasi. Batch dan entri statement yang dinormalisasi serta catatan rekonsiliasi yang disimpan tetap berada dalam database lokal.

## 6. PDF, struk, dan pembagian data

PDF Ringkasan dibuat di direktori cache privat `cache/reports`, bukan sebagai catatan Room dan bukan bagian backup. Saat pengguna memilih Bagikan Ringkasan atau Bagikan struk, konten diteruskan melalui Android Sharesheet; PDF menggunakan URI FileProvider non-exported dengan izin baca sementara. Pengguna memilih aplikasi penerima dan menentukan apakah akan melanjutkan pengiriman di aplikasi tersebut. Aplikasi penerima/penyedia layanannya tunduk pada kebijakan masing-masing. Pada startup aplikasi, cleanup lokal hanya memeriksa PDF yang cocok dengan nama file laporan yang dibuat aplikasi dan telah berumur sedikitnya 30 hari. Cleanup tidak dijalankan sebagai pekerjaan background atau saat handoff Sharesheet berlangsung, dan tidak menyasar backup yang dipilih pengguna atau gambar QRIS.

## 7. Backup dan pemulihan

Backup baru diekspor sebagai file `.btpbackup`. Payload JSON BERKAH_POS_BACKUP schema versi 10 dienkripsi dengan AES-256-GCM. Kunci diturunkan menggunakan PBKDF2-HMAC-SHA256 sebanyak 600.000 iterasi. Pengguna menetapkan kata sandi 12–128 karakter; aplikasi tidak menyimpan kata sandi dan tidak dapat memulihkannya. Pengguna harus menyimpan file dan kata sandi secara terpisah.

Batas ukuran payload JSON backup adalah 25 MiB. Pemulihan mendukung schema versi 2–10. File JSON plaintext dari versi lama tetap dapat dipulihkan untuk kompatibilitas, tetapi file tersebut tidak dienkripsi oleh aplikasi dan harus diamankan secara terpisah. Jika file `.btpbackup` rusak atau kata sandi salah, verifikasi autentikasi gagal dan pemulihan ditolak.

Backup mencakup profil toko, kategori, produk/stok/nilai persediaan, transaksi dan item beserta status pembayaran, pembelian dan item, beban operasional, penyesuaian persediaan, retur dan item retur, batch statement QRIS, entri statement QRIS yang dinormalisasi, catatan rekonsiliasi, dan ambang stok rendah. Gambar/konfigurasi QRIS merchant dan pilihan tema terang/gelap tidak termasuk. Byte CSV asli tidak dimasukkan.

Restore memvalidasi struktur, batas ukuran, nominal, ID, serta hubungan antarcatatan sebelum mengganti data POS pada database runtime yang dipilih. Transaksi lama yang tidak memiliki `paymentStatus` dipulihkan sebagai `PAID`.

## 8. Retensi dan penghapusan

Data POS tetap berada pada perangkat sampai diubah/dihapus pengguna, data aplikasi dihapus melalui pengaturan Android, atau aplikasi dihapus. PDF Ringkasan sementara yang dibuat aplikasi hanya dibersihkan pada startup setelah melewati retensi 30 hari dan hanya bila nama file cocok dengan pola laporan yang dibuat aplikasi. File backup di lokasi pilihan pengguna tidak otomatis dihapus bersama aplikasi. Pengguna harus menghapus salinan file backup dan mengamankan atau menghapus kata sandinya secara terpisah.

Pengelola tidak dapat melihat, mengubah, atau menghapus data POS lokal dari jarak jauh karena data POS tidak dikirimkan ke server Pengelola.

## 9. Keamanan dan tanggung jawab pengguna

Enkripsi file backup baru membantu melindungi kerahasiaan dan integritas file saat disimpan atau dipindahkan. Perlindungan tersebut bergantung pada kata sandi yang dibuat pengguna dan tidak mengamankan file JSON lama yang tidak dienkripsi. Amankan perangkat, jangan bagikan kata sandi, dan simpan cadangan pada lokasi tepercaya.

Pengguna tetap bertanggung jawab atas keakuratan data usaha yang dimasukkan, keamanan perangkat, serta keputusan bisnis yang dibuat dari laporan atau estimasi aplikasi.

## 10. Privasi anak

BERKAH POS merupakan alat pencatatan usaha untuk pengelola usaha, bukan aplikasi yang dirancang atau dipasarkan untuk anak-anak.

## 11. Hak dan permintaan privasi

Untuk pertanyaan mengenai kebijakan ini atau permintaan terkait informasi yang secara sukarela dikirimkan kepada Pengelola, hubungi **admin@berkahtigaputeri.co.id**. Pengelola tidak dapat melihat, mengubah, atau menghapus data POS lokal dari jarak jauh.

Jangan mengirim file backup atau data pelanggan melalui email kecuali benar-benar diperlukan dan Anda memahami isi file tersebut.

## 12. Perubahan kebijakan

Kebijakan ini dapat diperbarui apabila fitur aplikasi, website, atau proses pemrosesan informasi berubah. Versi dan tanggal pembaruan terbaru akan dicantumkan pada halaman kebijakan publik.

## 13. Hubungi kami

**Berkah Tiga Puteri**  
Email: [admin@berkahtigaputeri.co.id](mailto:admin@berkahtigaputeri.co.id)  
Telepon: [+6288298980621](tel:+6288298980621)  
Website: [berkahtigaputeri.co.id](https://berkahtigaputeri.co.id/)
