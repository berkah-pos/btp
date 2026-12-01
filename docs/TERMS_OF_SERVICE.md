# Syarat dan Ketentuan BERKAH POS

**Pengelola:** Berkah Tiga Puteri  
**Versi:** 1.3  
**Tanggal berlaku:** 1 Desember 2026  
**Website resmi:** https://berkahtigaputeri.co.id/

Harap membaca ketentuan ini sebelum menggunakan aplikasi BERKAH POS. Dengan menggunakan aplikasi, Anda menyatakan telah membaca dan memahami ketentuan yang berlaku. Apabila Anda tidak menyetujuinya, hentikan penggunaan aplikasi.

## 1. Pengelola dan ruang lingkup

BERKAH POS dikelola oleh Berkah Tiga Puteri (“Pengelola”). Ketentuan ini berlaku untuk versi Android yang saat ini menyediakan fungsi Point of Sale lokal, termasuk pengelolaan produk dan stok, pencatatan transaksi, pembayaran, struk, dan analisis penjualan pada perangkat.

Versi aplikasi saat ini dapat digunakan tanpa akun dan tanpa layanan backend. Ketentuan ini tidak membentuk perjanjian langganan atau pembelian layanan. Informasi mengenai layanan SaaS atau layanan online di masa mendatang bersifat informatif dan tidak mengaktifkan langganan, pembayaran, sinkronisasi, atau pemrosesan data pada server. Ketentuan khusus akan disediakan sebelum layanan tersebut digunakan.

## 2. Tanggung jawab pengguna

Pengguna bertanggung jawab memastikan kebenaran dan kelengkapan data yang dimasukkan, termasuk nama produk, SKU, harga, stok, pajak, diskon, jumlah barang, nominal pembayaran, profil toko, dan rincian transaksi. Periksa kembali transaksi sebelum menyelesaikan pembayaran.

Pengguna tetap bertanggung jawab atas pembukuan, pencatatan pajak, kewajiban kepada konsumen, ketentuan usaha, serta kepatuhan terhadap peraturan yang berlaku. BERKAH POS merupakan alat bantu pencatatan operasional dan bukan pengganti penasihat hukum, konsultan pajak, akuntan, atau sistem pembukuan yang diwajibkan bagi kegiatan usaha tertentu.

Pengguna hanya boleh memasukkan atau memproses data pribadi apabila memiliki dasar dan kewenangan yang diperlukan. Pengguna bertanggung jawab memberikan pemberitahuan serta memperoleh persetujuan atau dasar pemrosesan lain yang diwajibkan hukum bagi data pelanggan, pegawai, atau pihak lain yang dimasukkan ke aplikasi.

## 3. Penyimpanan data dan backup

Pada versi aplikasi saat ini, data POS disimpan secara lokal pada perangkat menggunakan penyimpanan aplikasi. Pengelola tidak menerima atau menyimpan salinan data POS tersebut pada server Pengelola dan tidak dapat melihat, mengubah, atau memulihkannya dari jarak jauh.

Pengguna dapat mengekspor atau memulihkan backup melalui pemilih file Android. Backup memuat profil toko, kategori, produk, stok dan nilai persediaan, transaksi dan rincian item, pembelian, beban operasional, penyesuaian persediaan, retur, serta preferensi. Ekspor baru menghasilkan file `.btpbackup` dengan payload JSON yang dienkripsi menggunakan **AES-256-GCM**; kunci diturunkan dari kata sandi pengguna melalui **PBKDF2-HMAC-SHA256 dengan 600.000 iterasi**, salt acak, dan IV acak. Kata sandi harus 12–128 karakter dan tidak disimpan atau dapat dipulihkan oleh aplikasi. File JSON dari versi lama tetap dapat dipulihkan, tetapi tidak dienkripsi. Pengguna bertanggung jawab menyimpan file dan kata sandi secara terpisah, membatasi akses, serta menghapus salinan yang tidak lagi diperlukan. Kehilangan kata sandi file terenkripsi atau akses ke perangkat/file backup dapat menyebabkan data tidak dapat dipulihkan.

Pengelola tidak menjamin pemulihan data yang hilang akibat kerusakan perangkat, penghapusan aplikasi, reset perangkat, atau kegagalan media penyimpanan. Lakukan backup berkala dan periksa apakah file cadangan dapat dipulihkan.

## 4. Analisis dan informasi penjualan

Dashboard, Insight Penjualan, Sales Growth Candle, prediksi omzet, sales velocity, estimasi cakupan stok, dan kandidat anomali pada versi saat ini dihitung secara deterministik di perangkat dari data yang tersedia. Analisis tersebut bukan model machine learning terlatih atau layanan AI generatif eksternal.

Hasil analisis merupakan informasi bantu dan estimasi berdasarkan catatan yang tersedia, bukan jaminan hasil usaha, saran pembelian, penetapan tanggal pasti kehabisan stok, atau kesimpulan bahwa telah terjadi kecurangan. Kandidat anomali harus diperiksa pengguna dan bukan bukti pelanggaran atau penyebab perubahan. Pengguna perlu menilai hasil bersama kondisi usaha sebenarnya.

Untuk analitik penjualan, omzet dihitung dari subtotal transaksi dikurangi diskon dan sebelum pajak. Metrik ini tidak mengurangi pembalikan penjualan dari retur yang tercatat, sehingga omzet analitik tidak sama dengan penjualan bersih pada laporan laba-rugi.

Fitur retur mencatat pembalikan penjualan, pajak, dan HPP terkait secara lokal. Pada laporan laba-rugi, penjualan bersih dihitung dari subtotal penjualan dikurangi diskon dan nilai pembalikan penjualan retur yang tercatat. Pembalikan HPP retur diperhitungkan berdasarkan nilai biaya item yang tersimpan. Pencatatan retur tidak memproses pembayaran atau transfer dana secara otomatis; pengguna tetap bertanggung jawab menyelesaikan pengembalian dana kepada pembeli.

Hasil analitik dan laporan bergantung pada data yang dimasukkan dan dicatat pengguna. Nilai modal atau HPP yang tidak tersedia pada transaksi lama tidak dapat dianggap sebagai nilai yang diketahui.

## 5. Penggunaan yang diperbolehkan

Pengguna wajib memakai aplikasi secara sah, tidak mengganggu keamanan atau integritas aplikasi, tidak mencoba memperoleh akses tanpa kewenangan, tidak menyebarkan kode berbahaya, dan tidak menggunakan aplikasi untuk melanggar hak pihak lain atau peraturan perundang-undangan.

Ketentuan ini tidak membatasi hak pengguna yang tidak dapat dikesampingkan berdasarkan hukum yang berlaku, termasuk hak konsumen yang bersifat wajib.

## 6. Hak kekayaan intelektual

Nama BERKAH POS, nama dan identitas Pengelola, desain, tampilan, teks, materi, dan komponen aplikasi dimiliki oleh Pengelola atau pemegang hak masing-masing. Pengguna memperoleh hak terbatas dan tidak eksklusif untuk menggunakan aplikasi sesuai fungsi yang disediakan. Selain penggunaan yang diizinkan hukum atau disetujui secara tertulis, pengguna tidak boleh menyalin, mengubah, mendistribusikan, menjual kembali, atau mengeksploitasi perangkat lunak maupun materi tersebut.

## 7. Ketersediaan dan layanan pihak ketiga

Pengelola dapat memperbarui, memelihara, mengubah, atau menghentikan fitur aplikasi untuk alasan operasional, keamanan, atau pengembangan. Tidak ada jaminan bahwa aplikasi selalu bebas gangguan pada setiap perangkat dan kondisi.

Jika pengguna memilih fitur berbagi struk, konten diteruskan ke aplikasi penerima yang dipilih pengguna. Aplikasi pihak ketiga dan penyedia layanannya berada di luar kendali Pengelola serta tunduk pada ketentuan dan kebijakan masing-masing.

## 8. Batas tanggung jawab

Sepanjang diperbolehkan oleh hukum, Pengelola tidak bertanggung jawab atas keputusan usaha yang dibuat semata-mata berdasarkan estimasi atau informasi yang belum diverifikasi pengguna, kesalahan data yang dimasukkan pengguna, atau kehilangan file backup yang berada di luar penguasaan Pengelola. Ketentuan ini tidak menghapus atau membatasi tanggung jawab yang menurut hukum tidak boleh dikesampingkan, termasuk hak konsumen atas informasi yang benar dan upaya penyelesaian yang diwajibkan peraturan perundang-undangan.

## 9. Hukum yang berlaku dan penyelesaian perselisihan

Ketentuan ini ditafsirkan berdasarkan hukum Republik Indonesia. Apabila timbul pertanyaan atau perselisihan, pengguna dan Pengelola terlebih dahulu dapat mengupayakan penyelesaian secara musyawarah melalui kanal kontak resmi. Apabila tidak tercapai kesepakatan, penyelesaian dapat ditempuh melalui lembaga atau pengadilan yang berwenang sesuai peraturan perundang-undangan. Ketentuan ini tidak mengurangi hak pengguna untuk mengajukan pengaduan kepada lembaga yang berwenang atau menggunakan upaya hukum yang tersedia.

## 10. Perubahan ketentuan

Pengelola dapat memperbarui ketentuan ini apabila terdapat perubahan aplikasi atau peraturan. Versi dan tanggal berlaku terbaru akan dicantumkan pada dokumentasi resmi. Penggunaan aplikasi setelah perubahan dipublikasikan berarti pengguna melanjutkan penggunaan berdasarkan ketentuan terbaru, dengan tetap memperhatikan hak yang dilindungi hukum.

## 11. Kontak resmi

Untuk pertanyaan mengenai ketentuan ini atau aplikasi BERKAH POS, hubungi:

- **Pengelola:** Berkah Tiga Puteri
- **Email:** admin@berkahtigaputeri.co.id
- **Telepon:** +6288298980621
- **Website:** https://berkahtigaputeri.co.id/

Informasi alamat korespondensi tidak dipublikasikan pada halaman kontak resmi. Gunakan email atau nomor telepon di atas untuk korespondensi.
