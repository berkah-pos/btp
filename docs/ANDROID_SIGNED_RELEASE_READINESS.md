# Kesiapan Signed Direct APK dan Internal Version Gate

**Status: BLOCKED — owner confirms no prior Production/direct APK distribution; first-release history is recorded, but the first Production versionCode has not yet been separately approved. No signed APK Production is evidenced by source/CI.**

## 1. Keputusan distribusi

- Tidak ada publikasi Google Play, Google Play Console, Play Billing, atau store listing.
- Jalur dipilih: promosi/koordinasi penjualan lewat kanal online social-commerce Indonesia yang disetujui perusahaan; artefak pelanggan adalah Production Signed APK pada canonical HTTPS hosting perusahaan.
- Social-commerce bukan binary hosting kanonis. Jangan mengirim file yang diteruskan lewat chat sebagai sumber update tepercaya.
- Android Developer Verification adalah kebijakan terpisah yang ditangani lewat Prompt 11 dan perwakilan perusahaan berwenang. Tidak ada registrasi akun, pembayaran, pengiriman identitas, atau bypass dalam workflow release.
- Ini bukan bukti bahwa APK atau URL hosting sudah tersedia.

## 2. Identitas aplikasi dan update compatibility

- Application ID: id.co.berkahtigaputeri.btp.
- Kotlin namespace: id.berkahtigaputeri.basicpos.
- Kedua identitas harus tetap sama untuk update.
- Production dan QA Preview memakai Application ID permanen yang sama, tetapi signing certificate terpisah. QA memakai Environment android-qa dan hanya clean-install ketika package Production tidak terpasang. Keduanya tidak dapat di-update satu sama lain; untuk kembali ke Production, uninstall QA dahulu sehingga data QA terhapus. Gunakan perangkat uji dan data sintetis.

## 3. Internal version ledger

Sumber tunggal versionCode **Production** adalah release/version-ledger.properties dan scripts/verify-release-version-ledger.py. QA Preview clean-install memakai konfigurasi independen release/qa-preview.properties yang divalidasi oleh scripts/verify-qa-preview-config.py; QA tidak membaca atau mengubah Production ledger.

Saat checkpoint ini:
- ci_validation_version_code=1 hanya untuk unsigned quality candidate.
- distribution_history_confirmed=true; first_release_confirmed=true.
- first_release_confirmation_reference points to Issue #134 comment #8090507235.
- All last_distributed_* fields remain empty because the owner confirmed there was no previous direct distribution.
- next_approved_version_code and next_version_approval_reference remain blank pending separate reviewed owner approval of the first Production versionCode.
- The Production release validator continues to reject a release request until that exact version approval is recorded. QA clean-install uses its separate QA-only versionCode and is not a customer release or update/data-preservation baseline.

**Tidak boleh** menggunakan CI run number, nomor build, nomor AAB historis yang bukan distribution record, atau data Play Console sebagai sumber versionCode. Jangan mengisi atau menebak next code.

Untuk first release, owner harus menandai riwayat tidak memiliki distribusi sebelumnya beserta referensi konfirmasi dan persetujuan versionCode pertama. Jika pernah ada direct distribution, catat release terakhir secara lengkap (code/name, source SHA, APK hash, signer certificate fingerprint, tanggal, dan HTTPS download URL) lalu tetapkan next code tepat last + 1 melalui PR review. QA clean-install tidak memakai baseline distribusi Production dan tidak mengubah ledger.

## 4. Signing environment

Workflow Production manual memakai GitHub Environment android-release. QA clean-install manual memakai GitHub Environment android-qa dengan ANDROID_QA_* terpisah dari ANDROID_UPLOAD_*. Signing secrets dan fingerprint hanya dibaca oleh job yang memerlukan signing. Source repository tidak membuktikan apakah secrets, certificate fingerprint, deployment branch restrictions, atau required reviewer sudah dikonfigurasi; status settings tersebut tidak boleh diasumsikan.

Jangan:
- membuka/menyalin/mencetak signing secrets atau keystore;
- menghasilkan, merotasi, atau mengganti key;
- mengubah environment/reviewer/secret;
- menjalankan workflow signing tanpa persetujuan owner terhadap source SHA dan versionCode;
- mengunggah artifact candidate sebagai binary distribusi pelanggan.

## 5. Mode build

### Unsigned CI validation candidate

CI mengambil nilai dari ci_validation_version_code dan memberi btpCiValidationOnly=true. Gradle menolak jika mode ini memiliki signing material, tugas APK Production/QA, atau versionCode selain nilai CI di ledger. Kode ini bukan release.

### Bootstrap signed candidate only

Mode manual bootstrap_signed_candidate_only=true melewati hanya live Worker manifest HTTP/parity preflight untuk memecahkan dependency cycle. Tetap memerlukan source SHA approved, internal ledger version code, Environment approval, signing secrets milik perusahaan, certificate match, AAB/Universal APK signature, manifest/package/version checks, non-debuggable, Bundletool, 16 KB alignment, dan checksums.

Artifact Actions berada di repository public dan dapat diunduh pembaca repository selama retensi. Retensi satu hari tidak membuat artifact private. Tidak ada hosting/publikasi APK atau Worker mutation oleh mode ini.

### Standard signed release

Mode build_release=true membutuhkan kedua version endpoints saat ini HTTP 200 dan byte/header parity sebelum signing. Worker manifest harus merepresentasikan signed APK yang sama yang akan di-host.

## 6. Direct APK manifest dan update caller

Android app mengambil dua endpoint manifest:
- https://berkahtigaputeri.co.id/version.json
- https://berkahtigaputeri.co.id/api/version

App menuntut byte-identical JSON, tepat lima fields (versionCode, versionName, apkUrl, sha256, releaseNotes), dan URL unduhan HTTPS pada host berkahtigaputeri.co.id. Redirect unduhan ditolak. APK yang diunduh diperiksa size bound, SHA-256, package ID, versionCode/versionName, non-debuggable, dan certificate signer harus cocok dengan aplikasi Production yang sedang terpasang.

Worker source mengeluarkan version manifest menggunakan lima public values PRODUCTION_VERSION_CODE, PRODUCTION_VERSION_NAME, PRODUCTION_APK_URL, PRODUCTION_APK_SHA256, dan PRODUCTION_RELEASE_NOTES. Kedua endpoint berbagi handler. Source/CI tidak membuktikan nilai Production aktif atau file APK tersedia di hosting. Live state sekarang **UNVERIFIED** kecuali ada pengamatan terbaru yang secara eksplisit ditautkan.

## 7. Evidence release yang harus disimpan

Untuk setiap direct APK yang benar-benar didistribusikan, internal ledger harus merekam:
- Application ID, versionCode, versionName;
- full Android source SHA;
- SHA-256 bytes APK final yang signed;
- SHA-256 signer certificate;
- tanggal release;
- canonical HTTPS download URL;
- referensi persetujuan owner.

Tidak ada field boleh direkayasa untuk menutup kekurangan bukti. Jika bukti belum tersedia, gate tetap belum siap; jangan menjalankan signing/publikasi hanya untuk membuat bukti.

## 8. Gate yang masih owner-controlled

- Konfirmasi riwayat distribusi direct APK dan approval versionCode dalam ledger.
- Verifikasi konfigurasi environment/reviewer/signing credential di GitHub oleh owner. Jangan pernah menyalin secret ke Issue/PR/chat.
- Review signed APK, signature, package/version, checksums, dan 16 KB alignment setelah owner mengizinkan workflow.
- Setelah approval terpisah, hosting final APK dan update lima Worker metadata values dari bytes/manifest/URL sebenarnya.
- Read-only parity test kedua endpoint dan exact APK SHA match.
- Android Developer Verification policy review melalui Prompt 11 dengan pihak perusahaan berwenang.
- Physical device acceptance. Matriks D1–D5 tetap **NOT PROVIDED** pada checkpoint ini; jangan infer dari CI/emulator atau dokumentasi.

No signing dispatch, keystore access, APK generation/install/publication/hosting, live endpoint mutation, Worker upload/promotion, Production traffic change, payment/email, D1 operation, staging, backup/restore, or key operation was performed for this documentation/source change.
