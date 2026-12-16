package id.berkahtigaputeri.basicpos.ui.settings

/**
 * Source-backed summary of the Android app's current local data handling.
 *
 * Keep backup claims aligned with PosBackupService, UserPreferencesRepository,
 * and the Room entities. New exports use the authenticated encrypted .btpbackup
 * envelope; plaintext JSON remains supported only for legacy restore compatibility.
 */
internal fun inAppPrivacyPolicyParagraphs(supportPhone: String): List<String> = listOf(
    "Kebijakan Privasi BERKAH POS",
    "Versi 1.8 — terakhir diperbarui 16 Desember 2026.",
    "Pengelola aplikasi",
    "BERKAH POS dikelola oleh Berkah Tiga Puteri.",
    "Email dukungan dan privasi: admin@berkahtigaputeri.co.id.",
    "Telepon resmi: $supportPhone.",
    "Website: https://berkahtigaputeri.co.id/.",
    "Kebijakan lengkap: https://berkahtigaputeri.co.id/kebijakan-privasi/.",
    "Ruang lingkup dan penyimpanan",
    "Fungsi POS berjalan secara lokal pada perangkat tanpa akun atau login POS. Data usaha disimpan menggunakan database Room/SQLite dan Preferences DataStore. Mode demonstrasi menggunakan penyimpanan terpisah dari data usaha utama.",
    "Data yang disimpan",
    "Profil toko: nama toko, nama pemilik, alamat, nomor telepon, catatan bawah struk, serta snapshot identitas toko pada transaksi.",
    "Katalog dan persediaan: kategori, nama produk, SKU, barcode, harga jual, jumlah stok, nilai persediaan, dan catatan perubahan persediaan.",
    "Penjualan dan pembayaran: nomor/waktu transaksi, subtotal, diskon, pajak, total, jumlah dibayar, kembalian, metode dan status pembayaran, referensi serta waktu konfirmasi bila dicatat, rincian item, kuantitas, harga, biaya item bila diketahui, dan snapshot nama produk/SKU.",
    "Pembelian persediaan: nomor/tanggal pembelian, nama pemasok dan catatan bila diisi, rincian produk, kuantitas, harga beli, biaya tambahan yang dialokasikan, dan nilai persediaan setelah pembelian.",
    "Beban operasional: kategori, uraian, nominal, tanggal beban, status void, dan waktu audit yang tersedia.",
    "Penyesuaian persediaan: jenis penyesuaian, produk, kuantitas, perubahan nilai persediaan, nilai kerugian bila diketahui, catatan, dan waktu pencatatan.",
    "Retur penjualan: nomor/tanggal retur, transaksi dan item asal, kuantitas, pembalikan penjualan/pajak/biaya, nilai pengembalian kas yang dicatat, serta status barang direstock.",
    "QRIS Statis dan rekonsiliasi: status pembayaran QRIS, referensi bila dicatat, metadata batch statement, entri statement yang dinormalisasi, dan catatan rekonsiliasi yang menghubungkan transaksi POS dengan entri statement.",
    "Preferensi aplikasi: ambang stok rendah dan pilihan tema terang/gelap yang disimpan pada perangkat.",
    "QRIS dan layanan eksternal",
    "BERKAH POS menyimpan dan menampilkan gambar QRIS Statis merchant yang dipilih pengguna. Nama merchant, MID bila diisi, status QRIS aktif/nonaktif, dan gambar QR disimpan terpisah dari file backup JSON.",
    "Alur rekonsiliasi QRIS V1 menggunakan pencatatan statement secara manual. Data batch atau entri lama yang sudah tersimpan dapat mempertahankan metadata sumber historis; byte atau salinan isi file CSV asli tidak disimpan. Aplikasi tidak menghubungi API bank/penyedia pembayaran dan tidak menerima callback pembayaran otomatis.",
    "Kasir tetap harus memeriksa penerimaan dana melalui kanal resmi merchant sebelum mengonfirmasi pembayaran. Menampilkan QR, pernyataan pelanggan, screenshot pelanggan, atau saran kandidat berdasarkan nominal/waktu bukan bukti dana diterima.",
    "Kamera dan printer Bluetooth",
    "Izin kamera digunakan saat pengguna membuka pemindai barcode/QR. Frame diproses secara lokal pada perangkat untuk membaca kode; alur pemindaian ini tidak menyimpan foto atau video hasil pemindaian.",
    "Izin Bluetooth digunakan untuk membaca daftar printer yang sudah dipasangkan oleh pengguna dan menyambungkan printer lokal melalui Bluetooth Classic RFCOMM/SPP. Fitur saat ini mengirim halaman tes ESC/POS; pencetakan struk penjualan otomatis belum tersedia dan kompatibilitas setiap model printer belum disertifikasi.",
    "Pengiriman dan pembagian data",
    "Source manifest Android yang diperiksa tidak mendeklarasikan izin INTERNET dan audit source tidak menemukan alur otomatis untuk mengunggah data POS atau menyinkronkannya ke backend BERKAH POS. Pernyataan ini terbatas pada source yang diperiksa dan bukan jaminan mengenai aplikasi lain pada perangkat.",
    "Data Room/SQLite, Preferences DataStore, dan gambar QR merchant pada penyimpanan privat tidak menggunakan implementasi enkripsi app-layer BERKAH POS yang teridentifikasi pada source yang diperiksa. Perlindungan file backup terenkripsi tidak berarti database aktif atau seluruh penyimpanan lokal dienkripsi oleh aplikasi.",
    "Ekspor backup baru dilakukan melalui pemilih dokumen Android dan menggunakan file .btpbackup terenkripsi. JSON plaintext hanya didukung untuk pemulihan backup legacy versi 2–10; file legacy tersebut tidak dienkripsi oleh aplikasi.",
    "Bila pengguna memilih berbagi struk atau PDF, konten diteruskan ke aplikasi penerima yang dipilih pengguna melalui Android Sharesheet dan tunduk pada kebijakan penyedia aplikasi tersebut. Aplikasi tidak memiliki alur otomatis untuk mengirim konten itu ke server BERKAH POS.",
    "Backup dan pemulihan",
    "Backup baru menggunakan file .btpbackup yang mengenkripsi payload JSON BERKAH_POS_BACKUP schema versi 10 (maksimum 25 MiB) dengan AES-256-GCM. Kunci diturunkan dari kata sandi pilihan pengguna melalui PBKDF2-HMAC-SHA256 600.000 iterasi. Kata sandi 12–128 karakter tidak disimpan oleh aplikasi dan tidak dapat dipulihkan.",
    "File .btpbackup baru dienkripsi dan integritasnya diverifikasi saat pemulihan. File JSON plaintext dari versi lama tetap dapat dipulihkan untuk kompatibilitas schema versi 2–10, tetapi tidak dienkripsi oleh aplikasi; siapa pun yang memperoleh file lama mungkin dapat membaca atau mengubah isinya. Simpan file backup dan kata sandi secara terpisah pada lokasi tepercaya.",
    "Backup mencakup profil toko, kategori, produk, stok/nilai persediaan, transaksi beserta rincian item dan status pembayaran, pembelian beserta item, beban operasional, penyesuaian persediaan, retur beserta item, batch statement QRIS, entri statement QRIS yang dinormalisasi, catatan rekonsiliasi, dan ambang stok rendah.",
    "Byte file CSV asli tidak dimasukkan ke backup. Konfigurasi QRIS merchant—nama, MID, status aktif, dan gambar QR—serta pilihan tema terang/gelap tidak termasuk file JSON. Konfigurasi QRIS perlu diatur kembali pada perangkat tujuan.",
    "Aplikasi mengekspor payload JSON schema versi 10 dan mendukung pemulihan versi 2 sampai 10, baik dari envelope .btpbackup terenkripsi maupun file JSON plaintext lama. Transaksi legacy yang tidak memiliki paymentStatus dipulihkan sebagai PAID. Restore memvalidasi format, ukuran, struktur, nominal, ID, dan hubungan antarcatatan sebelum mengganti data lokal.",
    "Pemulihan mengganti seluruh data POS lokal pada database runtime yang dipilih. Pengguna harus memastikan file berasal dari sumber yang dipercaya dan membuat cadangan terbaru sebelum melakukan pemulihan.",
    "Retensi dan penghapusan",
    "Data POS tetap berada pada perangkat sampai diubah/dihapus, data aplikasi dihapus melalui pengaturan Android, atau aplikasi dihapus. PDF Ringkasan sementara di cache/reports hanya dibersihkan saat startup aplikasi setelah berumur sedikitnya 30 hari dan hanya bila nama file cocok dengan pola laporan yang dibuat aplikasi. Cleanup tidak berjalan di background atau saat handoff Sharesheet. File backup di lokasi pilihan pengguna tidak otomatis dihapus bersama aplikasi; pengguna harus menghapusnya secara terpisah bila tidak lagi diperlukan.",
    "Hak dan kontak",
    "Untuk pertanyaan privasi atau permintaan terkait informasi yang secara sukarela dikirimkan kepada pengelola, hubungi admin@berkahtigaputeri.co.id. Pengelola tidak dapat melihat, mengubah, atau menghapus data POS lokal dari jarak jauh.",
    "Jangan mengirim file backup atau data pelanggan melalui email kecuali benar-benar diperlukan dan Anda memahami isi file tersebut."
)
