# ARSIP HISTORIS — Google Play Data Safety source review

> **SUPERSEDED untuk keputusan distribusi saat ini (24 Desember 2026).** Dokumen ini dipertahankan sebagai catatan historis untuk snapshot source/manifest 16 Desember 2026 dan asumsi distribusi Google Play pada saat itu. Dokumen ini bukan inventaris permission/data terkini: khususnya, pernyataan historis bahwa manifest tidak mendeklarasikan `INTERNET` tidak berlaku terhadap source sesudahnya. Jangan gunakan langkah Google Play Console, Data Safety, atau Ads pada dokumen ini sebagai tugas release aktif. Distribusi yang dipilih owner adalah Production Signed APK melalui HTTPS perusahaan; Google Play dan Play Console tidak diperlukan.
>
> **Dokumen pengganti untuk tinjauan source terkini:** [Android Data Handling Review — Direct APK](ANDROID_DATA_HANDLING_REVIEW_DIRECT_APK.md). Android Developer Verification tetap terpisah pada Prompt 11. Tidak ada kesimpulan persetujuan kebijakan atau perangkat fisik pada arsip ini.

Status historis pada snapshot ini: **OWNER VERIFICATION REQUIRED**. Repository tidak membuktikan apakah formulir Data Safety pernah disimpan/dikirim pada Google Play Console; status Console bukan syarat distribusi direct APK saat ini.

## Baseline source dan CI

- Repository: [berkah-pos/btp](https://github.com/berkah-pos/btp), branch `main`.
- Snapshot `main` yang diperiksa pada 16 Desember 2026: commit [`638ab9b9ef777fe69d12e18b110fd5c5c7ecf3f6`](https://github.com/berkah-pos/btp/commit/638ab9b9ef777fe69d12e18b110fd5c5c7ecf3f6), tree `11a86a471a7517ed78011198e38a19667420e322`.
- Android CI [run #1101](https://github.com/berkah-pos/btp/actions/runs/49700398424) selesai **success** pada commit dan tree tersebut. Run ini adalah bukti CI untuk snapshot awal audit, bukan hasil CI untuk perubahan pada branch remediasi ini.
- POS/Room workflow tidak memiliki run yang terkait dengan push main tersebut. Hasil instrumentation lama tidak boleh diperlakukan sebagai bukti untuk branch atau source tree ini; PR remediasi harus menjalankan workflow instrumentation.
- Source review ini tidak menyatakan bahwa AAB rilis bertanda tangan telah dibuat, diunggah, atau diuji pada perangkat fisik. Status rilis dan listing Play Console harus diperiksa terpisah.

## Inventaris teknis yang didukung source

### Data yang disimpan secara lokal

Room/SQLite menyimpan profil toko, kategori, produk, SKU/barcode, harga, stok/nilai persediaan, transaksi dan item snapshot, pembelian dan item pembelian, beban operasional, penyesuaian persediaan, retur dan item retur, batch/entri statement QRIS yang dinormalisasi, serta catatan rekonsiliasi.

Preferences DataStore menyimpan preferensi aplikasi termasuk ambang stok rendah, tema, dan konfigurasi QRIS merchant yang digunakan aplikasi. Gambar QR merchant disalin ke penyimpanan privat aplikasi. Mode demo menggunakan database, preferensi, dan layanan backup terpisah dari runtime produksi.

Data tersebut dapat memuat informasi pribadi yang dimasukkan pengguna, misalnya nama pemilik, alamat, nomor telepon, nama pemasok, atau data pelanggan yang ditulis dalam catatan/transaksi.

### Kamera dan pemindaian

Manifest mendeklarasikan izin `CAMERA`. Kamera digunakan ketika pengguna membuka pemindai barcode/QR. Frame diproses di perangkat untuk membaca kode; alur pemindaian yang diperiksa tidak menyimpan foto/video hasil pemindaian. Izin kamera bukan syarat untuk penggunaan fungsi POS lainnya.

### Bluetooth dan printer

Manifest mendeklarasikan `BLUETOOTH`, `BLUETOOTH_ADMIN` (hingga API 30), dan `BLUETOOTH_CONNECT`. Implementasi membaca daftar perangkat yang sudah dipasangkan oleh pengguna dan membuka koneksi Bluetooth Classic RFCOMM menggunakan UUID Serial Port Profile (SPP). Output saat ini adalah halaman tes ESC/POS. Pencetakan struk penjualan otomatis belum diimplementasikan. Tidak ada model printer yang disertifikasi oleh source audit; koneksi dan hasil cetak memerlukan pengujian perangkat fisik.

### Network dan pemindahan data yang dipicu pengguna

Manifest yang diperiksa tidak mendeklarasikan izin Android `INTERNET`; source audit tidak menemukan alur otomatis untuk mengunggah data POS lokal atau backup ke backend BERKAH POS. Ini adalah batas kesimpulan pada source/manifest yang diperiksa, bukan pernyataan bahwa tidak ada aplikasi eksternal pada perangkat yang menggunakan jaringan.

Berbagi struk/PDF dimulai oleh pengguna melalui Android Sharesheet dan URI FileProvider non-exported dengan izin baca sementara. Konten diserahkan ke aplikasi penerima yang dipilih pengguna; penyedia aplikasi tersebut dapat memproses atau mengirimkan konten sesuai tindakan pengguna dan kebijakannya. PDF sementara berada di `cache/reports`; cleanup pada startup hanya menghapus pola nama PDF laporan yang dibuat aplikasi setelah retensi 30 hari, tidak berjalan di background, dan tidak dipanggil saat handoff Sharesheet. Backup export/restore dimulai pengguna melalui Android Storage Access Framework dan lokasi dokumen yang dipilih pengguna. Tidak ada alur otomatis pada source yang ditinjau untuk mengunggah file backup ke server BERKAH POS.

### QRIS

QRIS V1 menggunakan pencatatan statement manual. Source saat ini tidak menunjukkan impor file CSV/XLS/XLSX aktif, API bank/PJP, callback pembayaran otomatis, atau penyimpanan kredensial bank. Metadata batch/entri historis dapat tetap ada di database; byte atau salinan isi file CSV asli tidak disimpan. Kasir harus memeriksa penerimaan dana melalui kanal resmi merchant sebelum mengonfirmasi pembayaran.

### Backup dan pemulihan

Backup baru diekspor melalui Android Storage Access Framework sebagai file `.btpbackup`. Payload JSON `BERKAH_POS_BACKUP` schema v10 dienkripsi dengan AES-256-GCM; kunci diturunkan dari kata sandi pengguna melalui PBKDF2-HMAC-SHA256 600.000 iterasi. Kata sandi 12–128 karakter tidak disimpan dan tidak dapat dipulihkan. Batas payload JSON adalah 25 MiB.

Restore mendukung schema v2–v10 serta file JSON plaintext legacy. JSON plaintext legacy tidak dienkripsi oleh aplikasi. File backup baru yang terenkripsi tidak berarti database aktif Room/SQLite, Preferences DataStore, atau gambar QR lokal dienkripsi app-layer: source audit tidak mengidentifikasi implementasi enkripsi app-layer BERKAH POS untuk penyimpanan tersebut. Room dan DataStore juga tidak membentuk satu transaksi ACID lintas-store saat restore.

## Pemisahan source facts dan Google Play Console

Informasi di atas menjelaskan apa yang ditemukan pada source. Hal-hal berikut tetap memerlukan verifikasi oleh pemilik di Google Play Console dan/atau pada binary rilis yang sebenarnya:

- Apakah data dikategorikan sebagai collected, shared, atau dikecualikan berdasarkan definisi dan pengecualian Data Safety yang berlaku pada saat pengisian.
- Jawaban final untuk setiap kategori data, tujuan pemrosesan, praktik berbagi, retensi, dan penghapusan.
- Deklarasi Ads, target audience, serta detail SDK yang benar-benar terdapat pada binary rilis.
- Status apakah formulir Data Safety sudah disimpan atau dikirimkan; repository ini tidak membuktikan status Console.

Jangan menyalin kandidat jawaban dari dokumen ini langsung ke Play Console tanpa menilai binary rilis dan panduan Console yang berlaku.

## Verifikasi sebelum rilis

1. Ulangi pemeriksaan manifest, dependency graph, dan SDK pada commit rilis yang tepat.
2. Periksa binary AAB/APK yang benar-benar akan didistribusikan, termasuk deklarasi permission hasil merge manifest.
3. Uji pemindaian kamera, koneksi printer Bluetooth Classic, test print, Sharesheet, FileProvider URI grants, serta backup/restore pada perangkat fisik.
4. Pastikan halaman kebijakan publik dan in-app privacy notice tetap sesuai dengan perilaku binary tersebut.
5. Pemilik melengkapi serta memeriksa Data Safety dan Ads declarations di Play Console; jangan menyatakan telah dikirim tanpa bukti Console.

## Risiko dan batas yang masih terbuka

- Room/SQLite, Preferences DataStore, dan gambar QR lokal tidak memiliki enkripsi app-layer BERKAH POS yang teridentifikasi pada source yang diperiksa. Perlindungan penyimpanan sistem operasi/perangkat tidak dinyatakan sebagai enkripsi aplikasi.
- JSON backup plaintext legacy v2–v10 masih dapat dipulihkan dan tidak dienkripsi; pengguna harus mengamankan file tersebut secara terpisah.
- Berbagi melalui aplikasi penerima menyerahkan konten kepada aplikasi/penyedia eksternal yang dipilih pengguna.
- Kompatibilitas dan keberhasilan output printer bergantung pada perangkat fisik; source hanya membuktikan koneksi SPP dan pengiriman halaman tes ESC/POS, bukan sertifikasi model atau pencetakan struk otomatis.
- Interpretasi Data Safety final, deklarasi Ads, dan status pengiriman Console belum diverifikasi.
- AAB rilis bertanda tangan, sertifikat upload, serta validasi pada perangkat fisik harus dibuktikan dari proses rilis aktual.

