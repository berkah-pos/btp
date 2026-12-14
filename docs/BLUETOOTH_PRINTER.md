# Printer Thermal Bluetooth

## Cakupan

BERKAH POS menyediakan koneksi printer thermal **Bluetooth Classic SPP** untuk printer yang sudah dipasangkan dengan Android dan mendukung perintah **ESC/POS** dasar.

## Cara menggunakan

1. Pasangkan printer melalui Pengaturan Bluetooth Android terlebih dahulu.
2. Buka **Pengaturan → Cetak Nota → Sambungkan Printer** di BERKAH POS.
3. Berikan izin Bluetooth ketika Android memintanya.
4. Pilih printer dari daftar perangkat yang sudah dipasangkan. Bila Bluetooth belum aktif, pilih **Aktifkan** pada dialog sistem Android.
5. Setelah status menunjukkan printer terhubung, tekan **Tes Cetak → Cetak** untuk mengirim halaman uji.

Jika printer tidak muncul, pastikan printer telah dipasangkan pada Android dan tekan **Periksa Lagi**. Jika koneksi gagal, periksa daya printer, status Bluetooth, jarak perangkat, dan dukungan SPP pada printer.

## Batas kompatibilitas

- Hanya perangkat Bluetooth Classic SPP yang dipasangkan sebelumnya dan menerima ESC/POS dasar yang ditangani pada implementasi awal.
- Printer Bluetooth Low Energy (BLE-only), perangkat dengan UUID/vendor protocol khusus, atau printer yang tidak kompatibel ESC/POS tidak dijamin bekerja.
- Halaman tes menguji pengiriman data ke socket printer. Status sukses tidak dapat memastikan bahwa kertas benar-benar keluar atau bahwa seluruh karakter/format cocok dengan model printer.
- Implementasi ini menambahkan koneksi dan **Tes Cetak**. Otomatis mencetak struk penjualan setelah checkout belum termasuk cakupan.
- Alamat printer tidak disimpan permanen oleh aplikasi atau dikirim ke server. Pairing dan pengelolaan perangkat dilakukan melalui Android.

