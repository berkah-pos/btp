# BERKAH POS QRIS Integration Service

Backend terpisah untuk menghubungkan BERKAH POS Android dengan BRIAPI QRIS Merchant Presented Mode (MPM) Dynamic.

## Status implementasi

**Bootstrap / sandbox-preparation only — belum siap menerima pembayaran nyata.**

Yang disiapkan:
- Cloudflare Worker sebagai runtime service.
- Cloudflare D1 untuk mapping merchant, terminal, hash token POS, transaksi QRIS, dan audit event.
- Kontrak API Android untuk membuat QR dan membaca status.
- Adapter BRIAPI untuk Get Token, Generate QR, dan Inquiry.
- Autentikasi token POS berbasis SHA-256 hash di D1.
- Idempotency key untuk mencegah retry membuat QR baru untuk transaksi yang sama.
- Validasi nominal IDR sebagai integer rupiah.
- Status PAID hanya setelah Inquiry sukses BRI, nomor referensi, terminal, service code, nominal dan currency cocok.
- Callback selalu fail-closed sampai flow token partner dan signature diverifikasi sesuai kontrak BRI tertulis.
- Unit tests tanpa kredensial bank, dijalankan oleh workflow CI Admission Check.

Belum dilakukan:
- Belum ada BRI credentials, partner ID, channel ID, MID/TID merchant, atau callback credentials.
- Belum ada pemanggilan sandbox atau production BRI.
- Cloudflare D1 `berkah-pos-qris` dan Worker `berkah-pos-qris-integration` sudah dibuat dari dashboard; Worker masih berisi placeholder Hello World sampai workflow staging berhasil dijalankan.
- Migration SQL dan source QRIS belum dipasang pada resource Cloudflare.
- Belum ada perubahan APK Android, permission INTERNET, atau skema Room.
- Belum ada transaksi pembayaran nyata atau sandbox.

## Prinsip arsitektur

1. APK tidak menyimpan BRI client secret atau private key.
2. Setiap merchant memakai MID/TID sendiri sesuai persetujuan dan onboarding BRI.
3. Kredensial POS dibatasi ke satu terminal dan dipetakan ke MID/TID di backend.
4. Dana QRIS tidak melewati rekening atau saldo PT BERKAH TIGA PUTERI; settlement dilakukan BRI sesuai perjanjian merchant.
5. Backend hanya menyimpan data pembayaran minimum. Produk, stok, pembelian, pembukuan, dashboard, dan predictive intelligence tetap lokal di Room.
6. Tidak ada endpoint administrasi publik untuk menambahkan MID/TID. Provisioning dilakukan secara terkendali.
7. Hasil provider yang ambigu tidak dianggap gagal atau lunas otomatis; transaksi tetap PENDING untuk rekonsiliasi.
8. Production tetap disabled sampai BRI menyetujui integrasi dan perusahaan mengaktifkan production secara eksplisit.

## Runtime

- Cloudflare Workers dan Cloudflare D1.
- HTTPS.
- JavaScript ESM tanpa dependency runtime.
- Node.js 22 untuk pemeriksaan sintaks dan unit tests.
- Folder ini terisolasi dari build Gradle/Android.

## API untuk Android

Semua endpoint memakai HTTPS dan JSON.

### GET /health

Health check yang tidak mengungkap nilai secret. BRI_API_CONFIGURED hanya menunjukkan bahwa konfigurasi dasar tersedia, bukan bahwa sandbox BRI telah diuji atau production telah disetujui.

### POST /v1/payments

Headers: Authorization Bearer token terminal; Content-Type application/json; Idempotency-Key unik untuk percobaan pembayaran POS.

Body:

    {
      "saleReference": "POS-SALE-000123",
      "amountIdr": 125000
    }

HTTP 201 berarti QR berhasil dibuat, bukan berarti pembayaran lunas. Status pembayaran tetap PENDING sampai ada konfirmasi dari BRI melalui inquiry yang tervalidasi.

Jika hasil request ke BRI ambigu karena timeout atau respons tidak dikenal, service mengembalikan HTTP 202 dengan reconciliationRequired=true dan tidak otomatis mengirim ulang Generate QR. Ini mencegah QR ganda.

### GET /v1/payments/{paymentId}

Headers: Authorization Bearer token terminal.

Untuk transaksi pending, backend melakukan Inquiry dengan jeda minimal lima detik dan lock compare-and-set untuk membatasi inquiry konkuren. Status PAID hanya dipasang jika responseCode, reference number, service code, terminal, amount dan currency cocok dengan transaksi.

### POST /webhooks/bri/qris-mpm

Callback sengaja belum diaktifkan. Dokumentasi BRI memisahkan flow notifikasi dari API merchant untuk membuat QR dan melakukan inquiry. Dokumen notification mencantumkan path callback BRI ke partner /v1.0/qr-dynamic/qr-mpm-notify, endpoint token partner /v1.0/qr-dynamic/token, header Authorization Bearer dan X-SIGNATURE dengan RSA-SHA256 dari BRI, serta referensi transaksi callback yang menyebut originalReferenceNo dan originalPartnerReferenceNo. Keterangan panjang originalPartnerReferenceNo enam digit tidak konsisten dengan contoh payload. Detail arah pemanggilan token, expiry, public key BRI, format timestamp, field reference ID, dan response callback wajib dikonfirmasi dalam onboarding. Route saat ini selalu mengembalikan 503 dan tidak mengubah status transaksi.

## Struktur D1

Migration terdapat di migrations/0001_initial.sql: merchants, merchant_terminals, pos_api_credentials, qris_payments, qris_payment_events.

Token Android disimpan sebagai SHA-256 hash. Token asli hanya diberikan satu kali saat provisioning; jangan menyimpan token mentah di D1.

Provisioning setelah BRI menerbitkan MID/TID dilakukan melalui proses internal: buat merchant, daftarkan terminal, buat token acak dengan entropy kuat, simpan hanya SHA-256 hash token, lalu aktifkan setelah verifikasi. Tidak ada data contoh atau MID/TID fiktif di migration.

## Konfigurasi

Salin wrangler.toml.example menjadi wrangler.toml setelah D1 dibuat, lalu isi database_id dengan UUID aktual. File wrangler.toml dan .dev.vars lokal sengaja diabaikan Git.

Vars yang wajib dikonfirmasi:
- BRI_ENVIRONMENT: sandbox atau production.
- BRI_HMAC_SIGNATURE_ENCODING: hex atau base64; dokumentasi publik menyatakan HMAC_SHA512 dan string-to-sign, tetapi tidak menyebut encoding hasil signature.
- BRI_EXTERNAL_ID_HEADER_NAME: dokumentasi Generate QR/Inquiry menulis X-EXTRENAL-ID, sedangkan dokumentasi notification menulis X-EXTERNAL-ID. Minta BRI mengonfirmasi header untuk setiap API.
- BRI_QRIS_SERVICE_CODE: dokumentasi memberi contoh 17; pastikan kode aktual dari BRI.
- BRI_PRODUCTION_ENABLED: tetap false selama fase sandbox; true hanya setelah persetujuan produksi BRI dan keputusan go-live perusahaan.

Panjang field yang divalidasi oleh adapter berdasarkan dokumentasi publik: X-PARTNER-ID 36 karakter, CHANNEL-ID 5 karakter, serviceCode 2 digit. X-EXTRENAL-ID disebut 36 digit.

Secrets yang disediakan lewat Cloudflare secret store: BRI_CLIENT_KEY, BRI_CLIENT_SECRET, BRI_PRIVATE_KEY_PEM.

Endpoint sandbox/production dipilih oleh adapter dari enum environment; hostname bukan input bebas dari user sehingga tidak membuka jalur SSRF.

BRI_ENVIRONMENT default disabled. Tidak ada kredensial atau aktivasi production dalam repository.

## Pemeriksaan lokal

Dari folder services/qris-integration-service jalankan:

    npm run check
    npm test

Unit tests tidak menghubungi BRI dan tidak memakai data transaksi nyata.

## Cloudflare staging deployment

Resource staging yang dibuat melalui dashboard:
- Worker: `berkah-pos-qris-integration` pada subdomain `workers.dev`.
- D1: `berkah-pos-qris` (region hint Asia Pacific).
- GitHub Environment: `qris-staging`, dibatasi ke branch `deploy/qris-staging`.

Workflow `.github/workflows/qris-staging-deploy.yml`:
1. Memvalidasi konfigurasi secret/variables tanpa mencetak nilainya.
2. Menjalankan `npm run check` dan `npm test`.
3. Membuat `wrangler.toml` sementara di runner dengan Account ID dan D1 ID dari GitHub Environment variables.
4. Menerapkan migration D1 secara remote menggunakan Wrangler.
5. Memperbarui Worker yang sudah ada menggunakan Wrangler.
6. Memverifikasi endpoint `/health`, konektivitas D1, dan keberadaan kelima tabel aplikasi.

Health check mengembalikan HTTP 200 hanya jika D1 dapat diakses dan seluruh tabel aplikasi sudah ada. Health response tidak mengungkap nilai credential.

BRI tetap dinonaktifkan (`BRI_ENVIRONMENT=disabled` dan `BRI_PRODUCTION_ENABLED=false`). Workflow ini tidak menguji pembuatan QR bank, tidak mengirim transaksi ke BRI, dan tidak mengaktifkan transaksi produksi. Status Inquiry BRI `07` (Not found) tetap `PENDING` dan menghasilkan event `INQUIRY_TRANSACTION_NOT_FOUND` untuk rekonsiliasi; status ini tidak langsung dianggap lunas atau gagal.

Callback tetap fail-closed.

GitHub Environment harus berisi:
- Secret: `CLOUDFLARE_API_TOKEN`.
- Variables: `CLOUDFLARE_ACCOUNT_ID` dan `CLOUDFLARE_D1_DATABASE_ID`.

Simulator BRIAPI berada hanya di `test/simulator/`; `npm test` menjalankan dua suite eksplisit (`test/service.test.mjs` dan `test/simulator/worker-integration.test.mjs`), sedangkan `npm run check` memeriksa sintaks source dan seluruh file test/helper. Simulator memverifikasi RSA-SHA256 access-token signing dan HMAC-SHA512 request signing, mengembalikan QR string sintetis yang secara eksplisit bukan QRIS valid, serta menguji status dan kegagalan bank tanpa koneksi jaringan keluar. Simulator menggunakan SQLite in-memory melalui adapter D1 test-only; ia tidak menulis transaksi uji ke Cloudflare D1.

Jalankan deployment hanya dari branch `deploy/qris-staging`. Jangan merge PR bootstrap ke `main` sebagai rilis pembayaran. Pengujian BRI sandbox dan persetujuan onboarding tetap menjadi prasyarat sebelum APK dihubungkan.

## Referensi BRI

- QRIS MPM Dynamic: https://developers.bri.co.id/id/docs/qris-merchant-presented-mode-mpm-dinamis
- QRIS MPM Dynamic Notification: https://developers.bri.co.id/id/docs/qris-merchant-presented-mode-mpm-dinamis-notification
- Partnership: partnership.briapi@brilian.bri.co.id

Dokumentasi publik: token B2B menggunakan SHA256withRSA atas client_ID|X-TIMESTAMP; Generate QR menggunakan responseCode sukses contoh 2004700 dan referenceNo 12 digit; Inquiry menggunakan responseCode sukses contoh 2005100, serviceCode contoh 17, dan respons amount/currency/terminal/status. Callback notification memiliki endpoint token partner terpisah.


**Catatan verifikasi dokumentasi:** contoh SHA-256 di halaman BRI untuk body `{"hello":"world"}` mencantumkan digest `a47a5f14...`, sedangkan SHA-256 standar untuk byte body tersebut adalah `93a23971...`. Implementasi menghitung digest aktual dari body JSON yang diminify. Minta BRI mengonfirmasi contoh string-to-sign/hash ini saat uji sandbox; jangan menyalin digest contoh yang tidak cocok.
