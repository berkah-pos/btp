package id.berkahtigaputeri.basicpos.ui.settings

/**
 * Concise in-app privacy disclosure. The categories below are limited to fields and
 * storage paths present in the current Android Room, Preferences DataStore, backup,
 * QRIS, barcode and report implementations.
 *
 * Separate paragraphs keep the long disclosure readable and independently scrollable
 * in the Settings privacy dialog.
 */
internal fun inAppPrivacyPolicyParagraphs(supportPhone: String): List<String> = listOf(
    "Kebijakan Privasi BERKAH POS",
    "Versi 1.6 — terakhir diperbarui 11 Desember 2026.",
    "Pengelola aplikasi",
    "BERKAH POS dikelola oleh Berkah Tiga Puteri.",
    "Email dukungan dan privasi: admin@berkahtigaputeri.co.id.",
    "Telepon resmi: $supportPhone.",
    "Website: https://berkahtigaputeri.co.id/.",
    "Kebijakan lengkap di website: https://berkahtigaputeri.co.id/kebijakan-privasi/.",
    "Ruang lingkup",
    "Kebijakan ini menjelaskan data yang diproses oleh aplikasi Android BERKAH POS saat ini. Fungsi POS disimpan dan dijalankan di perangkat; aplikasi tidak menyediakan akun atau login POS.",
    "Data yang disimpan dan diproses",
    "Profil usaha: nama toko, nama pemilik, alamat, nomor telepon, catatan bawah struk, dan snapshot informasi toko pada transaksi.",
    "Katalog dan persediaan: kategori, nama produk, SKU, barcode, harga jual, jumlah stok, nilai persediaan, serta informasi biaya/HPP yang dicatat.",
    "Penjualan dan pembayaran: nomor dan waktu transaksi, subtotal, diskon, pajak, total, jumlah dibayar, kembalian, metode dan status pembayaran, referensi serta waktu konfirmasi bila dicatat, rincian item, kuantitas, harga, diskon/pajak item, biaya item, dan snapshot nama produk/SKU.",
    "Pembelian persediaan: nomor dan tanggal pembelian, nama pemasok dan catatan bila diisi, rincian produk, SKU snapshot, kuantitas, harga beli, subtotal, biaya tambahan yang dialokasikan, dan nilai persediaan setelah pembelian.",
    "Beban operasional: kategori, uraian, nominal, tanggal, status pembatalan, serta waktu pembuatan/perubahan catatan bila tersedia.",
    "Penyesuaian persediaan dan kehilangan: jenis penyesuaian, produk, kuantitas, perubahan nilai persediaan, nilai kerugian finansial, catatan, dan waktu pencatatan.",
    "Retur penjualan: nomor/tanggal retur, transaksi asal, item dan kuantitas yang diretur, pembalikan nilai penjualan/pajak/biaya, nominal pengembalian kas yang dicatat, catatan, dan status barang dikembalikan ke stok.",
    "QRIS Statis: nama merchant, MID bila diisi, status aktif/nonaktif, dan gambar QR merchant. Gambar disalin ke penyimpanan privat aplikasi.",
    "Statement dan rekonsiliasi QRIS: bila pengguna memilih impor CSV atau memasukkan catatan manual, aplikasi dapat menyimpan provider, sumber CSV/manual, nama file CSV, hash SHA-256, waktu dan label impor bila diisi, serta jumlah baris total/valid/tidak valid.",
    "Entri transaksi statement yang dinormalisasi dapat menyimpan referensi provider, RRN/MID bila tersedia, nominal, mata uang, waktu transaksi, status provider yang dinormalisasi, dan teks status asli. Catatan rekonsiliasi menyimpan hubungan transaksi POS dengan entri statement, metode dan waktu rekonsiliasi, serta label kasir bila diisi.",
    "Preferensi: ambang stok rendah dan pilihan tema terang/gelap yang disimpan pada perangkat.",
    "Penyimpanan lokal dan pemrosesan",
    "Data POS disimpan dalam database lokal Room/SQLite dan Preferences DataStore. Mode demonstrasi menggunakan data dan penyimpanan terpisah dari data usaha utama. Tidak ada akun POS atau database POS di server Berkah Tiga Puteri pada implementasi Android yang diperiksa.",
    "File CSV asli dibaca dan diparse di memori saat pengguna memilihnya melalui pemilih dokumen Android. Aplikasi tidak menyimpan byte atau salinan isi CSV asli. Setelah batch impor disimpan, aplikasi menyimpan metadata batch, hash file, jumlah baris, dan entri transaksi valid yang telah dinormalisasi.",
    "Alur QRIS V1 tetap provider-neutral dan manual-first: kasir memeriksa penerimaan melalui kanal merchant dan mengonfirmasi secara eksplisit. Source juga masih memuat jalur impor statement dan rekonsiliasi opsional (CSV dengan adapter BRI serta entri manual); jalur ini bukan persyaratan checkout QRIS V1. Jika digunakan, data statement yang tersimpan tetap berada di database lokal sampai data aplikasi dihapus atau dipulihkan dari backup lain; aplikasi tidak menjanjikan penghapusan otomatis per batch. Nama merchant yang mungkin terbaca dari kolom CSV tidak disimpan sebagai field nama merchant pada entri statement saat ini.",
    "Gambar QR merchant disalin ke direktori privat aplikasi. URI dokumen sumber tidak dipertahankan. Saat gambar diganti atau QRIS dihapus, file gambar sebelumnya dihapus oleh aplikasi. Gambar QRIS dan konfigurasi merchant tidak termasuk backup JSON sehingga perlu diatur kembali pada perangkat baru.",
    "Pemindaian barcode bersifat pilihan pengguna dan memerlukan izin kamera saat pemindai dibuka. Frame kamera diproses di perangkat oleh CameraX dan ZXing untuk membaca barcode; jalur ini tidak menyimpan foto/video hasil pemindaian.",
    "PDF Ringkasan dibuat di direktori cache/reports, bukan sebagai catatan Room dan bukan bagian dari backup JSON. Ketika pengguna memilih Bagikan Ringkasan, PDF dibagikan ke aplikasi penerima pilihan melalui Android Sharesheet sebagai content URI FileProvider dengan izin baca sementara. File cache dapat dibersihkan Android; aplikasi tidak menjanjikan masa simpan tertentu atau penghapusan segera setelah dibagikan.",
    "Struk transaksi dapat dibagikan sebagai teks melalui Android Sharesheet setelah pengguna memilih aplikasi penerima. Teks struk memuat rincian transaksi yang ditampilkan di struk, termasuk status pembayaran; penerima dipilih dan dikendalikan oleh pengguna.",
    "Pengiriman dan layanan eksternal",
    "Pada build release yang diperiksa, manifest gabungan tidak mendeklarasikan izin Android INTERNET; manifest memuat CAMERA dan ACCESS_NETWORK_STATE. Inventaris dependensi runtime release yang ditinjau tidak menunjukkan klien HTTP umum atau SDK iklan, analitik, Firebase, maupun pelaporan crash pihak ketiga. Aplikasi tidak mengunggah data POS atau hasil analisis lokal ke server Berkah Tiga Puteri secara otomatis.",
    "Tautan website, email, dan telepon hanya membuka aplikasi eksternal setelah dipilih pengguna. Ekspor backup memakai pemilih dokumen Android; lokasi tujuan ditentukan pengguna dan dapat dikelola oleh penyedia dokumen yang dipilih. Berbagi PDF/struk juga memindahkan file ke aplikasi penerima yang dipilih. Aplikasi atau penyedia eksternal tersebut dapat memproses data sesuai kebijakan mereka sendiri.",
    "Pembayaran QRIS dan verifikasi",
    "BERKAH POS tidak menghubungi API bank/penyedia pembayaran dan tidak menerima callback pembayaran otomatis. Kasir harus memeriksa penerimaan dana melalui kanal resmi merchant sebelum mengonfirmasi pembayaran. Menampilkan QR, pernyataan pelanggan, screenshot pelanggan, atau saran kandidat berdasarkan referensi/nominal/waktu bukan konfirmasi pembayaran.",
    "Backup dan pemulihan",
    "Backup manual adalah file JSON format BERKAH_POS_BACKUP schema versi 8, dibatasi maksimum 25 MB, dan tidak dienkripsi atau diberi kata sandi oleh aplikasi.",
    "File backup dapat memuat profil toko, kategori, produk, stok/nilai persediaan, transaksi dan rincian item, pembelian, beban, penyesuaian, retur, pengaturan ambang stok rendah, batch/entri statement QRIS yang dinormalisasi, dan catatan rekonsiliasi. Byte atau salinan isi CSV asli tidak dimasukkan ke backup.",
    "Konfigurasi QRIS merchant/gambar QR dan pilihan tema tidak termasuk file JSON. Aplikasi mendukung pemulihan backup versi 2 sampai 8; backup versi lama yang didukung juga tidak dienkripsi oleh aplikasi.",
    "Android Auto Backup dan transfer perangkat otomatis dinonaktifkan pada konfigurasi aplikasi yang diperiksa. Backup POS hanya dibuat ketika pengguna memilih ekspor melalui pemilih dokumen Android. Pengguna bertanggung jawab memilih lokasi aman, membatasi akses, dan menghapus file backup yang tidak lagi diperlukan. File yang diekspor berada di lokasi pilihan pengguna dan tidak otomatis dihapus saat aplikasi dihapus.",
    "Retensi dan penghapusan",
    "Data Room dan Preferences DataStore tetap tersimpan di perangkat sampai diubah/dihapus, data aplikasi dihapus melalui pengaturan Android, atau aplikasi dihapus. Pengelola tidak dapat melihat, mengubah, atau menghapus data POS lokal dari jarak jauh. File CSV asli tidak disimpan oleh aplikasi; metadata dan entri statement yang tersimpan tetap ada bersama data lokal. File backup di luar aplikasi harus dikelola dan dihapus sendiri oleh pengguna.",
    "Hak dan kontak",
    "Untuk pertanyaan privasi atau permintaan terkait informasi yang secara sukarela dikirimkan kepada pengelola, hubungi admin@berkahtigaputeri.co.id. Jangan mengirim file backup atau data pelanggan melalui email kecuali benar-benar diperlukan dan Anda memahami isi file tersebut."
)
