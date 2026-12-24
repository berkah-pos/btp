# Syarat dan Ketentuan BERKAH POS

**Pengelola:** Berkah Tiga Puteri  
**Versi:** 1.4  
**Tanggal berlaku:** 24 Desember 2026  
**Website resmi:** https://berkahtigaputeri.co.id/

Harap membaca ketentuan ini sebelum menggunakan aplikasi BERKAH POS. Dengan menggunakan aplikasi, Anda menyatakan telah membaca dan memahami ketentuan yang berlaku. Apabila Anda tidak menyetujuinya, hentikan penggunaan aplikasi.

## 1. Pengelola dan ruang lingkup

BERKAH POS dikelola oleh Berkah Tiga Puteri (“Pengelola”). Ketentuan ini berlaku untuk versi Android yang saat ini menyediakan fungsi Point of Sale lokal, termasuk pengelolaan produk dan stok, pencatatan transaksi, pembayaran, struk, dan analisis penjualan pada perangkat.

Fungsi POS harian—produk, stok, penjualan, transaksi, pembayaran, struk, analitik, backup, dan restore—tetap disimpan serta diproses secara lokal di perangkat dan tidak memerlukan akun/login kasir. Aktivasi lisensi merupakan alur terpisah yang memerlukan koneksi internet hanya ketika diminta pengguna.

Produk yang ditawarkan hanya BERKAH POS COMPLETE dengan modul COMPLETE. Harga dan durasi final ditetapkan dari konfigurasi layanan saat pesanan dibuat dan disimpan sebagai snapshot order. Nilai default/fallback yang mungkin ditampilkan ketika konfigurasi tidak dapat dimuat bukan penawaran final; pelanggan harus melihat nilai yang dihitung server pada halaman harga/checkout. Trial gratis berlangsung tujuh hari, satu kali per HWID v2 yang memenuhi syarat, dan hanya diterbitkan server setelah email diverifikasi melalui konfirmasi eksplisit. Aplikasi tidak membuat trial lokal.

Pembelian dan perpanjangan bersifat prabayar serta dimulai oleh pelanggan. Tidak ada debit berulang atau perpanjangan otomatis. Tanggal `exp` adalah hari UTC pertama ketika operasi penulisan dikunci; label pelanggan `Aktif sampai` adalah satu hari UTC sebelumnya. Grace tiga hari hanya untuk informasi penanganan perpanjangan dan tidak mengizinkan operasi kasir/penulisan setelah tanggal `exp`. Tanggal UTC berganti pukul 07:00 WIB.

Aktivasi, pengiriman ulang verifikasi/lisensi, dan pemeriksaan status mengirim email dan hash HWID v2 melalui HTTPS ke layanan lisensi. Pemeriksaan konfigurasi/waktu server, pemulihan waktu satu kali, dan pembaruan Production juga memerlukan internet pada langkah yang dipicu pengguna. Aplikasi tidak mengirim data POS. File lisensi harus diverifikasi lokal sebelum entitlement disimpan. Pembaruan Production memvalidasi manifest, SHA-256, application ID, versi, dan kesinambungan sertifikat sebelum membuka installer Android; pemasangan tetap memerlukan konfirmasi pengguna. QA Preview tidak memakai manifest pembaruan Production.


## Distribusi dan keamanan APK

Aplikasi pelanggan didistribusikan sebagai Production Signed APK melalui website resmi perusahaan pada tautan HTTPS yang tervalidasi. Kanal social-commerce digunakan untuk promosi, komunikasi, dan koordinasi pesanan; bukan sumber file APK kanonis. Google Play, Play Store, Play Billing, dan Google Play Console bukan bagian dari distribusi yang dipilih. Unduh hanya melalui domain resmi berkahtigaputeri.co.id setelah tautan unduhan resmi tersedia. Cocokkan SHA-256 dengan informasi rilis. Jangan memasang APK dari lampiran chat, akun personal, atau domain lain; jangan menonaktifkan Play Protect atau mengabaikan peringatan keamanan Android. Hentikan pemasangan dan hubungi dukungan resmi apabila peringatan tidak dapat dijelaskan. Minimum SDK yang dikonfigurasi adalah Android API 24 (Android 7.0); hal ini bukan jaminan bahwa semua model/perangkat telah diuji.

## Pengembalian dana dan keluhan

Permintaan refund dapat diajukan paling lambat 7 hari sejak pembelian hanya apabila aplikasi tidak dapat berjalan pada perangkat pelanggan. Pelanggan diminta memberikan model perangkat, versi Android, HWID v2, dan bukti foto/video singkat yang relevan melalui kanal dukungan resmi. Pengelola meninjau permintaan dan bukti sebelum memutuskan; refund tidak otomatis disetujui dan bukan pengembalian dana umum karena perubahan pikiran. Kebijakan ini tidak mengurangi hak konsumen yang wajib menurut hukum.

Lisensi bertanda tangan yang telah diimpor dan divalidasi secara offline tidak dijanjikan dapat dicabut seketika. Setelah refund disetujui, status komersial diproses pada pemeriksaan layanan dan perpanjangan berikutnya; salinan lisensi offline dapat tetap dapat digunakan sampai masa berlaku bertanda tangan berakhir. Untuk keluhan, dukungan transaksi, atau permintaan refund, hubungi admin@berkahtigaputeri.co.id atau +6288298980621. Jangan mengirim database POS, file backup, kata sandi backup, atau data pelanggan yang tidak diperlukan.

## 2. Tanggung jawab pengguna

Pengguna bertanggung jawab memastikan kebenaran dan kelengkapan data yang dimasukkan, termasuk nama produk, SKU, harga, stok, pajak, diskon, jumlah barang, nominal pembayaran, profil toko, dan rincian transaksi. Periksa kembali transaksi sebelum menyelesaikan pembayaran.

Pengguna tetap bertanggung jawab atas pembukuan, pencatatan pajak, kewajiban kepada konsumen, ketentuan usaha, serta kepatuhan terhadap peraturan yang berlaku. BERKAH POS merupakan alat bantu pencatatan operasional dan bukan pengganti penasihat hukum, konsultan pajak, akuntan, atau sistem pembukuan yang diwajibkan bagi kegiatan usaha tertentu.

Pengguna hanya boleh memasukkan atau memproses data pribadi apabila memiliki dasar dan kewenangan yang diperlukan. Pengguna bertanggung jawab memberikan pemberitahuan serta memperoleh persetujuan atau dasar pemrosesan lain yang diwajibkan hukum bagi data pelanggan, pegawai, atau pihak lain yang dimasukkan ke aplikasi.

## 3. Penyimpanan data dan backup

Pada versi aplikasi saat ini, data POS disimpan secara lokal pada perangkat menggunakan penyimpanan aplikasi. Pengelola tidak menerima atau menyimpan salinan data POS tersebut pada server Pengelola dan tidak dapat melihat, mengubah, atau memulihkannya dari jarak jauh.

Pengguna dapat mengekspor dan memulihkan backup melalui pemilih file Android. Backup baru disimpan sebagai file .btpbackup dengan payload JSON BERKAH_POS_BACKUP schema versi 10 yang dienkripsi AES-256-GCM. Kunci diturunkan dari kata sandi pilihan pengguna melalui PBKDF2-HMAC-SHA256 600.000 iterasi; kata sandi 12–128 karakter tidak disimpan oleh aplikasi dan tidak dapat dipulihkan. File backup dapat mencakup profil toko, katalog/stok/nilai persediaan, transaksi dan item, pembelian, beban, penyesuaian, retur, status pembayaran, batch/entri statement QRIS, catatan rekonsiliasi, serta ambang stok rendah. Konfigurasi/gambar QRIS merchant dan pilihan tema tidak termasuk. Byte CSV asli juga tidak disertakan.

Pemulihan mendukung schema backup versi 2–10. File JSON plaintext dari versi lama tetap dapat dipulihkan, tetapi tidak dienkripsi oleh aplikasi dan perlu diamankan secara terpisah. Pengguna bertanggung jawab menyimpan file backup dan kata sandi secara terpisah, membatasi akses, menguji pemulihan, dan menghapus salinan yang tidak lagi diperlukan. Kehilangan kata sandi backup terenkripsi dapat menyebabkan file tidak dapat dipulihkan.

Pengelola tidak menjamin pemulihan data yang hilang akibat kerusakan perangkat, penghapusan aplikasi, reset perangkat, atau kegagalan media penyimpanan. Lakukan backup berkala dan periksa apakah file cadangan dapat dipulihkan.

## 4. Analisis dan informasi penjualan

Dashboard, Insight Penjualan, Sales Growth Candle, prediksi omzet, sales velocity, estimasi cakupan stok, dan kandidat anomali pada versi saat ini dihitung secara deterministik di perangkat dari data yang tersedia. Analisis tersebut bukan model machine learning terlatih atau layanan AI generatif eksternal.

Hasil analisis merupakan informasi bantu dan estimasi berdasarkan catatan yang tersedia, bukan jaminan hasil usaha, saran pembelian, penetapan tanggal pasti kehabisan stok, atau kesimpulan bahwa telah terjadi kecurangan. Kandidat anomali harus diperiksa pengguna dan bukan bukti pelanggaran atau penyebab perubahan. Pengguna perlu menilai hasil bersama kondisi usaha sebenarnya.

Untuk analitik penjualan, omzet dihitung setelah diskon dan sebelum pajak. Angka omzet tersebut bukan laba atau laba bersih dan belum memperhitungkan retur atau pengembalian dana yang tidak tercatat pada skema aplikasi saat ini.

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
