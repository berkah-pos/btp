# Proses release dan distribusi langsung BERKAH POS

## Keputusan distribusi owner

BERKAH POS tidak akan dipublikasikan melalui Google Play. Kanal komersial yang dipilih adalah promosi, komunikasi, dan koordinasi penjualan melalui kanal social-commerce online yang disetujui perusahaan di Indonesia. Aplikasi pelanggan dikirim sebagai **Production Signed APK** melalui lokasi unduhan HTTPS yang dikendalikan perusahaan.

Media sosial adalah jalur promosi/kontak, bukan sumber binary kanonis. APK resmi, release notes, checksum SHA-256, identitas package/signing, dan petunjuk update harus mengacu pada satu URL HTTPS perusahaan yang dikonfirmasi owner. Dokumen ini tidak menyatakan bahwa URL hosting APK atau file APK Production sudah tersedia.

Google Play listing, Play Console, Play Billing, store assets, dan AAB submission bukan bagian dari rencana atau acceptance gate. Android Developer Verification adalah persoalan kebijakan terpisah; ikuti kajian Prompt 11 dan serahkan keputusan identitas/legal kepada perwakilan perusahaan yang berwenang. Jangan membuat akun, melakukan pembayaran/pendaftaran, mengirim identitas, atau mencoba melewati kontrol verifikasi sebagai bagian dari engineering task.

## Artefak dan identitas aplikasi

- Artefak pelanggan: **signed APK**. AAB hanya artefak internal workflow bila dibutuhkan untuk membuat dan memeriksa APK universal.
- Application ID permanen yang dipilih: id.co.berkahtigaputeri.btp.
- Kotlin namespace: id.berkahtigaputeri.basicpos.
- Pertahankan package ID dan company-controlled signing certificate yang sama untuk setiap update. Android harus mengenali APK baru sebagai update yang kompatibel terhadap instalasi yang sama.
- Production APK wajib non-debuggable, signature-valid, certificate-continuity-valid, serta lolos alignment 16 KB yang telah ada dalam workflow.
- QA Preview memakai package ID dan signing certificate yang sama dengan Production. QA bukan aplikasi terpisah; instalasi QA mengganti/memperbarui instalasi dan data lokal yang sama. Gunakan perangkat khusus dengan data sintetis saja.

## Internal versionCode ledger — sumber tunggal

Satu-satunya sumber versionCode untuk Production dan QA adalah release/version-ledger.properties, divalidasi oleh scripts/verify-release-version-ledger.py.

Ledger menyimpan identitas aplikasi/distribusi, riwayat APK terakhir (versionCode/versionName, source SHA, APK SHA-256, signer certificate SHA-256, tanggal distribusi, dan URL HTTPS), serta next_approved_version_code dan referensi persetujuan. Kode berikutnya harus tepat sama dengan last_distributed_version_code + 1; kode tidak boleh ditebak, dilewati, dipakai ulang, atau diturunkan dari CI run number.

Saat dokumen ini ditambahkan:
- distribution_history_confirmed=false.
- Tidak ada riwayat distribusi direct APK yang disahkan di file sumber ini.
- next_approved_version_code sengaja kosong.
- CI-only ci_validation_version_code=1 hanya untuk unsigned validation build; nilai ini bukan Production/QA version dan tidak boleh didistribusikan.

Karena riwayat belum dikonfirmasi, validator akan menolak mode Production dan QA. Sebelum release pertama, owner harus menetapkan melalui perubahan ledger yang direview apakah benar tidak ada direct APK yang pernah didistribusikan dan memberikan referensi konfirmasi. Pada distribusi pertama, kode berikutnya adalah 1 hanya setelah konfirmasi tersebut ditulis dan disetujui. Jika sudah ada distribusi sebelumnya, ledger harus mencatat seluruh data identitas artefak terakhir yang diperlukan dan kode berikutnya harus satu angka lebih tinggi.

QA update workflow membuat baseline dan candidate dengan kode berurutan (N-1 dan N) untuk menguji in-place update. Karena itu QA workflow memerlukan sebuah baseline distribusi sebelumnya; ia tidak dapat membuktikan upgrade sebelum distribusi pertama.

## CI, quality validation, dan runner

- CI memakai standard GitHub-hosted ubuntu-24.04, JDK 17, Gradle 9.7.0, serta dependency verification metadata yang committed.
- Unit tests, lint, kompilasi Android test, Room schema/migration test, dan strict dependency verification tetap gate terpisah sesuai workflow yang ada.
- Unsigned AAB CI candidate menggunakan hanya ci_validation_version_code dari internal ledger dengan btpCiValidationOnly=true. Mode ini menolak signing material dan tidak mengizinkan APK Production/QA.
- GITHUB_RUN_NUMBER tetap boleh menjadi ID artifact/workflow; tidak boleh menjadi versionCode.
- Job signing hanya melalui workflow_dispatch pada main, source SHA 40 karakter yang disetujui, code yang disahkan ledger, dan approval GitHub Environment android-release.
- Signing secrets tetap hanya pada environment yang dilindungi. Jangan membaca, menampilkan, membuat ulang, mengganti, atau memindahkan keystore/key/password/fingerprint.

## Dua mode signed candidate dalam Android CI

Workflow manual memiliki dua mode yang saling eksklusif:

| Mode | Kegunaan | Gate manifest |
|---|---|---|
| bootstrap_signed_candidate_only=true | Membuat signed candidate AAB + universal APK untuk menyiapkan metadata dari binary yang sebenarnya | Melewati hanya live Worker manifest HTTP/parity preflight |
| build_release=true | Standard signed release candidate setelah metadata versi sudah tersedia | Memerlukan dua endpoint Production HTTP 200, response byte-identical dan header parity |

Kedua mode tetap memerlukan owner-approved source SHA, versionCode yang tepat sesuai ledger, Environment approval, signing identity yang telah ada, certificate fingerprint, Bundletool validation, page alignment 16 KB, manifest/package/version checks, APK signature, non-debuggable check, dan SHA-256. Kedua mode tidak mempublikasikan/hosting APK, tidak mengubah Worker vars, tidak mengunggah Worker Version, tidak mempromosikan Worker, dan tidak mengubah traffic. Tidak ada upload ke Google Play.

**Public artifact warning:** repository Android bersifat public. Signed candidate artifact yang diunggah ke GitHub Actions dapat diunduh pembaca repository selama retensi aktif. Bootstrap artifact mempunyai retensi satu hari, tetapi bukan penyimpanan rahasia. Jangan menaruh customer data atau secret di dalam artifact; pindahkan hasil yang disetujui ke penyimpanan release terbatas yang dikendalikan perusahaan.

Mode bootstrap adalah proses pembuatan kandidat, bukan izin distribusi. Pelanggan tidak boleh menerima candidate sebelum APK final disetujui, di-host pada URL kanonis, dan manifest Worker/kanal update menunjuk ke binary yang tepat.

## Urutan acceptance direct APK

1. Review source SHA main dan perubahan release yang akan dibangun.
2. Konfirmasi riwayat distribusi direct APK dan approval versionCode melalui PR internal version ledger. Pastikan next_approved_version_code tepat satu lebih tinggi dari release terakhir atau 1 untuk first release owner-confirmed.
3. Jalankan workflow signing hanya setelah owner mengizinkan source SHA/kode dan environment reviewer menyetujui akses ke signing.
4. Review metadata release: Application ID, versionCode, versionName, source SHA, AAB/APK SHA-256, signer certificate fingerprint, signature status, debuggable=false, 16 KB alignment.
5. Review signed universal APK yang menjadi artefak pelanggan. AAB bukan binary pelanggan.
6. Setelah ada persetujuan terpisah, host APK yang sama persis pada HTTPS perusahaan dan catat URL/checksum/date ke release record.
7. Isi lima public Worker metadata values hanya dari artefak final: PRODUCTION_VERSION_CODE, PRODUCTION_VERSION_NAME, PRODUCTION_APK_URL, PRODUCTION_APK_SHA256, dan PRODUCTION_RELEASE_NOTES. Tidak ada nilai placeholder/tebakan.
8. Uji kandidat version URL tanpa mengubah traffic: GET /api/version dan GET /version.json harus sama body/headers dan merujuk ke APK hosted yang sama dengan SHA-256 tepat.
9. Review kanal pengiriman pelanggan, release notes, checksum/signature guidance, dan dukungan instal/update. Social commerce hanya mengarahkan ke canonical HTTPS binary.
10. Perangkat fisik dan Android Developer Verification tetap gate terpisah. Tidak ada klaim D1–D5 atau policy approval berdasarkan CI build.

## Dampak dan larangan

Pekerjaan dokumen/source/CI tidak memberi izin untuk Production D1 write, secret/key changes, signing dispatch, APK hosting/publication, live payment/email, staging deploy, Worker upload/deployment/promotion, atau traffic changes. Semua tindakan tersebut memerlukan persetujuan owner terpisah dan evidence sendiri.

QA Preview tidak boleh dipasang pada perangkat yang menyimpan data usaha nyata kecuali owner secara eksplisit menyetujui pengujian terhadap data yang sama. Default adalah perangkat QA khusus dan data sintetis; jangan menghapus aplikasi atau membersihkan data untuk mengatasi konflik signature/version.
