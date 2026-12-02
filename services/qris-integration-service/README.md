# BERKAH POS QRIS Integration Service

Backend terpisah untuk menghubungkan BERKAH POS Android dengan BRIAPI QRIS Merchant Presented Mode (MPM) Dynamic.

## Status implementasi

**Bootstrap / sandbox-preparation only — belum siap menerima pembayaran nyata.**

Yang disiapkan:
- Cloudflare Worker sebagai runtime service.
- Cloudflare D1 untuk mapping merchant, terminal, hash token POS, transaksi QRIS, dan audit event.
- Kontrak API untuk aplikasi Android.
- Adapter BRIAPI untuk Get Token, Generate QR, dan Inquiry.
- Autentikasi token POS berbasis SHA-256 hash di D1.
- Idempotency key untuk mencegah retry membuat QR baru untuk transaksi yang sama.
- Validasi nominal IDR sebagai integer rupiah.
- Status PAID hanya setelah kode sukses BRI terverifikasi dan nominal/currency cocok.
- Callback BRI fail-closed sampai autentikasi callback dikonfirmasi BRI.
- CI dan unit tests tanpa kredensial bank.

Belum dilakukan:
- Belum ada BRI credentials, partner ID, channel ID, MID/TID merchant, atau callback key.
- Belum ada pemanggilan sandbox atau production BRI.
- Belum ada D1 database, Worker, domain route, atau deployment Cloudflare.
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

## Runtime

- Cloudflare Workers dan Cloudflare D1.
- HTTPS.
- JavaScript ESM tanpa dependency runtime untuk footprint kecil dan audit mudah.
- Node.js 22 untuk pemeriksaan sintaks dan unit tests.
- Folder ini terisolasi dari build Gradle/Android.

## API untuk Android

Semua endpoint memakai HTTPS dan JSON.

### GET /health

Health check yang tidak mengungkap nilai secret atau detail kredensial.

### POST /v1/payments

Headers:
- Authorization: Bearer token terminal
- Content-Type: application/json
- Idempotency-Key: nilai unik untuk percobaan pembayaran POS

Body:

    {
      "saleReference": "POS-SALE-000123",
      "amountIdr": 125000
    }

HTTP 201 berarti QR berhasil dibuat, bukan berarti pembayaran lunas. Status pembayaran tetap PENDING sampai ada konfirmasi dari BRI.

Jika hasil request ke BRI ambigu karena timeout atau respons tidak dikenal, service mengembalikan HTTP 202 dengan reconciliationRequired=true dan tidak otomatis mengirim ulang Generate QR. Ini mencegah QR ganda.

### GET /v1/payments/{paymentId}

Headers: Authorization: Bearer token terminal.

Untuk transaksi pending, backend melakukan Inquiry dengan jeda minimal lima detik. Status PAID hanya dipasang jika BRI mengembalikan status 00 dan nilai/currency cocok dengan transaksi.

### POST /webhooks/bri/qris-mpm

Endpoint callback fail-closed sampai BRI mengonfirmasi secara tertulis public key callback, signing identifier, format signature/timestamp, mekanisme Bearer token, serta field referensi transaksi yang konsisten.

Jangan mengaktifkan callback dengan menebak header atau format signature.

## Struktur D1

Migration terdapat di migrations/0001_initial.sql:
- merchants
- merchant_terminals
- pos_api_credentials
- qris_payments
- qris_payment_events

Token Android disimpan sebagai SHA-256 hash. Token asli hanya diberikan satu kali saat provisioning; jangan menyimpan token mentah di D1.

Provisioning setelah BRI menerbitkan MID/TID dilakukan melalui proses internal: buat merchant, daftarkan terminal, buat token acak dengan entropy kuat, simpan hanya SHA-256 hash token, lalu aktifkan setelah verifikasi. Tidak ada data contoh atau MID/TID fiktif di migration.

## Konfigurasi

Salin wrangler.toml.example menjadi wrangler.toml setelah D1 dibuat, lalu isi database_id dengan UUID aktual. Jangan commit file wrangler.toml yang berisi detail internal atau rahasia.

Vars yang wajib dikonfirmasi:
- BRI_ENVIRONMENT: sandbox atau production.
- BRI_HMAC_SIGNATURE_ENCODING: hex atau base64. Dokumentasi QRIS menjelaskan algoritma dan string-to-sign, tetapi tidak menyatakan encoding hasil signature.
- BRI_EXTERNAL_ID_HEADER_NAME: X-EXTERNAL-ID atau ejaan X-EXTRENAL-ID yang tertulis pada dokumentasi Generate QR. Minta BRI mengonfirmasi ejaan yang diterima.
- BRI_PRODUCTION_ENABLED: harus tetap false selama fase sandbox; true hanya setelah persetujuan produksi BRI dan keputusan go-live perusahaan.

Secrets yang disediakan lewat Cloudflare secret store:
- BRI_CLIENT_KEY
- BRI_CLIENT_SECRET
- BRI_PRIVATE_KEY_PEM
- BRI_PARTNER_ID
- BRI_CHANNEL_ID
- BRI_QRIS_SERVICE_CODE
- BRI_CALLBACK_SIGNING_ID
- BRI_CALLBACK_PUBLIC_KEY_PEM
- BRI_CALLBACK_BEARER_TOKEN

Endpoint sandbox/production dipilih oleh adapter dari enum environment. Hostname tidak dapat dikirim oleh user, sehingga bukan input bebas yang dapat membuka jalur SSRF.

BRI_ENVIRONMENT default disabled. Tidak ada kredensial atau aktivasi production di repository.

## Pemeriksaan lokal

Dari folder services/qris-integration-service jalankan:

    npm run check
    npm test

Unit tests tidak menghubungi BRI dan tidak memakai data transaksi nyata.

## Deployment belum dilakukan

Deployment membutuhkan akses akun Cloudflare perusahaan, pembuatan D1, Worker, secret store, DNS/route HTTPS, dan validasi callback BRI. Perubahan repository ini tidak membuat resource Cloudflare.

Urutan setelah kontrak BRI diterima: buat D1 dan jalankan migration; deploy Worker pada hostname API; set vars/secrets; uji sandbox untuk token, generate QR, inquiry, callback, duplicate notification, timeout, dan amount mismatch; lakukan audit keamanan/rekonsiliasi; dapatkan approval production BRI; baru hubungkan APK Android.

## Referensi BRI

- QRIS MPM Dynamic: https://developers.bri.co.id/id/docs/qris-merchant-presented-mode-mpm-dinamis
- QRIS MPM Dynamic Notification: https://developers.bri.co.id/id/docs/qris-merchant-presented-mode-mpm-dinamis-notification
- Partnership: partnership.briapi@brilian.bri.co.id

Dokumentasi publik menyatakan access token memakai SHA256withRSA atas string client_ID|X-TIMESTAMP; Generate QR memakai HMAC_SHA512 atas method, path, token, hash body, dan timestamp; Generate QR meminta partnerReferenceNo, amount, merchantId, terminalId dan mengembalikan qrContent serta referenceNo; Inquiry memakai originalReferenceNo, serviceCode, dan terminalId. Dokumentasi menyebut respons error di luar tabel status dianggap pending dan perlu pengecekan.

Dua ketidakkonsistenan dokumentasi perlu konfirmasi tertulis: ejaan header External ID muncul sebagai X-EXTRENAL-ID di halaman Generate QR sedangkan X-EXTERNAL-ID di halaman notifikasi; spesifikasi originalPartnerReferenceNo juga menyebut panjang 6 tetapi contoh payload lebih panjang. Jangan mengubah format referensi atau header sebelum BRI mengonfirmasi kontrak untuk integrator.

Detail callback dan header yang tidak tegas di dokumentasi publik sengaja diperlakukan sebagai blocker onboarding.
