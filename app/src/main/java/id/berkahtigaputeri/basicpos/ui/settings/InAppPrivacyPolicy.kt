package id.berkahtigaputeri.basicpos.ui.settings

/**
 * Source-backed summary of the Android app's current local data handling.
 *
 * Keep backup claims aligned with PosBackupService, UserPreferencesRepository,
 * and the Room entities. This disclosure describes the existing plaintext JSON
 * backup; it does not imply encryption or a backup-password feature.
 */
internal fun inAppPrivacyPolicyParagraphs(supportPhone: String): List<String> = listOf(
    "Kebijakan Privasi BERKAH POS",
    "Versi 1.6 — terakhir diperbarui 11 Desember 2026.",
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
    "Pengiriman dan pembagian data",
    "Aplikasi tidak mengunggah data POS lokal atau backup ke server Berkah Tiga Puteri. Ekspor dan pemulihan backup dilakukan melalui pemilih dokumen Android; pengguna menentukan lokasi file. Bila pengguna membagikan struk atau PDF, konten diteruskan ke aplikasi penerima yang dipilih pengguna dan tunduk pada kebijakan penyedia aplikasi tersebut.",
    "Backup dan pemulihan",
    "Backup manual menggunakan file JSON format BERKAH_POS_BACKUP, schema versi 8, dengan batas ukuran maksimum 25 MiB. BERKAH POS tidak mengenkripsi file JSON tersebut dan tidak meminta kata sandi backup. Aplikasi tidak menyediakan pemulihan kata sandi.",
    "File backup JSON tidak memiliki perlindungan enkripsi dari aplikasi. Siapa pun yang memperoleh file mungkin dapat membaca atau mengubah isinya. Simpan dan bagikan file secara hati-hati, hanya melalui lokasi atau layanan penyimpanan yang dipercaya.",
    "Backup mencakup profil toko, kategori, produk, stok/nilai persediaan, transaksi beserta rincian item dan status pembayaran, pembelian beserta item, beban operasional, penyesuaian persediaan, retur beserta item, batch statement QRIS, entri statement QRIS yang dinormalisasi, catatan rekonsiliasi, dan ambang stok rendah.",
    "Byte file CSV asli tidak dimasukkan ke backup. Konfigurasi QRIS merchant—nama, MID, status aktif, dan gambar QR—serta pilihan tema terang/gelap tidak termasuk file JSON. Konfigurasi QRIS perlu diatur kembali pada perangkat tujuan.",
    "Aplikasi mengekspor schema backup versi 8 dan mendukung pemulihan versi 2 sampai 8. Transaksi legacy yang tidak memiliki paymentStatus dipulihkan sebagai PAID. Restore memvalidasi format, ukuran, struktur, nominal, ID, dan hubungan antarcatatan sebelum mengganti data lokal.",
    "Pemulihan mengganti seluruh data POS lokal pada database runtime yang dipilih. Pengguna harus memastikan file berasal dari sumber yang dipercaya dan membuat cadangan terbaru sebelum melakukan pemulihan.",
    "Retensi dan penghapusan",
    "Data POS tetap berada pada perangkat sampai diubah/dihapus, data aplikasi dihapus melalui pengaturan Android, atau aplikasi dihapus. File backup di lokasi pilihan pengguna tidak otomatis dihapus bersama aplikasi; pengguna harus menghapusnya secara terpisah bila tidak lagi diperlukan.",
    "Hak dan kontak",
    "Untuk pertanyaan privasi atau permintaan terkait informasi yang secara sukarela dikirimkan kepada pengelola, hubungi admin@berkahtigaputeri.co.id. Pengelola tidak dapat melihat, mengubah, atau menghapus data POS lokal dari jarak jauh.",
    "Jangan mengirim file backup atau data pelanggan melalui email kecuali benar-benar diperlukan dan Anda memahami isi file tersebut."
)
