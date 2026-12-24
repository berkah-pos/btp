# Android Signed Release Readiness dan Version Gate

**STATUS: BLOCKED — status live endpoint Production saat ini UNVERIFIED; HTTP 503 adalah observasi historis 23 Desember 2026, bukan status live yang boleh diasumsikan masih berlaku**

## 1. Status saat ini

- Android current `main` HEAD adalah `43c5abea5070e21ffeaed8cf79a75490d08ff0da` (PR #160, documentation-only).
- Android CI #1177 (run `51191293419`) selesai sukses pada source SHA `490e017b91de4236fe3ea8466a1f60a98e8b8b56`; SHA ini adalah baseline source/CI yang diuji, bukan current repository HEAD.
- Job Unit tests, lint, and release-bundle checks serta Clean strict dependency verification lulus.
- Job Signed release AAB berstatus skipped karena run #1177 dipicu event push, bukan workflow_dispatch. Ini sesuai gate manual; bukan kegagalan signing dan bukan bukti signed release.
- Run #1177 menghasilkan unsigned AAB candidate untuk pemeriksaan CI. Candidate tersebut bukan release artifact, bukan bukti upload certificate, dan bukan dasar distribusi Production.
- Signed release tidak dijalankan dalam pengulangan ini karena signing membutuhkan private key/keystore milik owner, yang menjadi satu-satunya pengecualian. Tidak ada private key, keystore, atau secret dibaca/dibuat/diubah; tidak ada application ID, metadata Worker, atau publikasi Play Store yang diubah.
- Observasi historis pada 23 Desember 2026 mencatat HTTP 503 untuk `GET https://berkahtigaputeri.co.id/api/version` dan `GET https://berkahtigaputeri.co.id/version.json`. Pemeriksaan live baru setelah observasi itu belum menghasilkan bukti yang dapat diverifikasi dalam checkpoint ini; status saat ini adalah UNVERIFIED, bukan diasumsikan masih 503 atau sudah pulih.
- Worker Build check pada Website PR #106 SUCCESS (Build ID `b892367b-a42f-46ae-9cca-369755ee7cb2`, Version ID `b984c9e4-d88b-4938-b981-bbf061b885b3`), tetapi build tersebut tidak membuktikan version aktif, promosi traffic, atau endpoint parity.
- Mode standard `build_release=true` tetap menempatkan preflight live sebelum konfigurasi keystore/signing dan tetap BLOCKED sampai kedua endpoint HTTP 200 serta parity lulus. Workflow kini juga menyediakan `bootstrap_signed_candidate_only=true`, yang melewati **hanya** preflight Worker untuk membuat signed AAB/APK bootstrap; semua source/versionCode, reviewer approval, signing, certificate, Bundletool, alignment, manifest, APK signature, checksum, dan dependency gates tetap wajib. Mode bootstrap tidak memublikasikan APK, mengubah Worker vars, meng-upload Worker version, mengubah traffic, atau mengirim ke Play Console.

CI strict dependency verification pada #1177 lulus. Repository memuat gradle/verification-metadata.xml dengan verify-metadata=true dan verify-signatures=false. Artinya Gradle memverifikasi checksum metadata/dependency yang dipatok; ini bukan autentikasi signature publisher untuk artefak dependency.

## 2. Identitas aplikasi — owner check wajib

Application ID kandidat yang dikunci source/workflow:

id.co.berkahtigaputeri.btp

Sebelum signed release:

- [ ] Owner membuka Google Play Console dan memverifikasi apakah aplikasi yang dimaksud sudah terdaftar/published, serta memastikan package ID persis id.co.berkahtigaputeri.btp.
- [ ] Jika belum pernah dipublikasikan, pastikan ID tersebut tersedia dan memang dipilih untuk aplikasi ini.
- [ ] Jika aplikasi sudah pernah dipublikasikan dengan package ID lain, STOP / BLOCKED. Jangan mengganti applicationId untuk mencoba menyesuaikan; perlu keputusan migrasi identitas dan listing resmi terlebih dahulu.
- [ ] Setelah diverifikasi, set GitHub Repository → Settings → Secrets and variables → Actions → Variables → BTP_APPLICATION_ID ke nilai tepat id.co.berkahtigaputeri.btp.
- [ ] Pastikan environment/repository memiliki izin dan reviewer yang diperlukan sesuai kebijakan organisasi.

Namespace Kotlin internal id.berkahtigaputeri.basicpos terpisah dari applicationId; jangan ubah namespace sebagai jalan pintas untuk package ID Play Console. Setelah first publication, application ID harus diperlakukan permanen.

## 3. GitHub Environment android-release

Owner perlu memeriksa Settings → Environments → android-release:

- [ ] Environment dibuat dan aktif.
- [ ] Deployment branch/tag dibatasi ke main.
- [ ] Required reviewer / manual approval dikonfigurasi sesuai kebijakan owner.
- [ ] Empat secrets berikut sudah disiapkan oleh owner dan tersimpan hanya pada Environment ini:

| GitHub Environment secret | Kegunaan |
|---|---|
| ANDROID_UPLOAD_KEYSTORE_BASE64 | Isi keystore upload milik owner, base64 |
| ANDROID_UPLOAD_STORE_PASSWORD | Password keystore |
| ANDROID_UPLOAD_KEY_ALIAS | Alias key upload |
| ANDROID_UPLOAD_KEY_PASSWORD | Password private key |

- [ ] Environment variable ANDROID_UPLOAD_CERT_SHA256 diisi dengan SHA-256 fingerprint sertifikat upload yang telah diverifikasi owner dan sesuai upload certificate yang tercatat di Play Console.

Jangan mengirim atau menaruh keystore/password/alias di repository, issue, PR, workflow log, chat, artifact publik, atau Actions Variables. Jangan membuat atau mengganti keystore dalam task ini. Source repository tidak dapat membuktikan apakah secrets/environment protection sudah dipasang; owner harus memeriksanya langsung melalui GitHub UI.

## 4. Cara dispatch — hanya setelah owner menyetujui commit tertentu

1. Pastikan commit yang disetujui berada pada main.
2. Salin full 40-character commit SHA dari GitHub dan review diff yang akan dirilis.
3. Buka GitHub Actions → Android CI → Run workflow, pilih branch main.
4. Pilih tepat satu mode:
   - `bootstrap_signed_candidate_only=true` dan `build_release=false` untuk menghasilkan signed candidate AAB/APK tanpa Worker manifest preflight; atau
   - `build_release=true` dan `bootstrap_signed_candidate_only=false` untuk standard signed release yang tetap mewajibkan Worker manifest HTTP 200/parity sebelum signing.
   - Untuk bootstrap, set `acknowledge_public_candidate_artifact=true`. Repository `berkah-pos/btp` bersifat public; GitHub Actions artifact dapat diunduh oleh siapa pun yang memiliki akses baca ke repository. Retensi artifact bootstrap dibatasi satu hari, tetapi selama tersedia artefak tidak bersifat rahasia.
5. Isi `approved_commit_sha` dengan full SHA yang disetujui. Workflow mengharuskan nilai tersebut sama dengan `GITHUB_SHA` pemicu serta HEAD hasil checkout.
6. Periksa riwayat release aplikasi yang sama di Play Console dan tentukan `production_version_code` sebagai integer positif berikutnya yang belum digunakan. Jangan menebak dan jangan memakai nomor workflow/CI run.
7. Dispatch hanya setelah owner memberi persetujuan untuk SHA tersebut dan required reviewer Environment menyetujui akses signing.
8. Jika kedua mode dipilih, signed job gagal pada validasi. Jika kedua mode false, signed job tidak berjalan dan hanya job quality biasa yang berjalan. Bootstrap juga gagal jika acknowledgement akses artifact public tidak diberikan atau input/approval/secret lain tidak lengkap.

Nilai versionName saat ini bersumber dari konfigurasi Android Gradle (0.1.0). Workflow membaca kembali versionCode, versionName, dan applicationId dari manifest AAB yang dibangun; artifact akan ditolak bila package ID atau versionCode tidak cocok dengan input owner.



## 4A. Bootstrap signed candidate only — break the manifest/signing dependency cycle

Use this mode only to create the signed artifact needed to populate the Worker release manifest when current Production `/api/version` and `/version.json` are not yet ready.

GitHub Actions → Android CI → Run workflow (branch `main`):
- `build_release=false`
- `bootstrap_signed_candidate_only=true`
- `approved_commit_sha=<exact full 40-character main SHA>`
- `production_version_code=<next unused positive code checked against Play Console>`

The run still requires successful `quality` and `strict-quality` jobs and the required reviewer approval of Environment `android-release`. It uses the existing owner-controlled signing identity; it does not generate or replace a keystore.

Bootstrap mode skips only the live Worker manifest HTTP 200/body/header preflight. It does not bypass:
- exact main commit pinning and versionCode validation;
- confirmed application ID;
- reviewed Gradle dependency-verification baseline;
- required Environment approval and signing secrets;
- AAB signature and upload-certificate fingerprint;
- Bundletool validation and PAGE_ALIGNMENT_16K;
- native ELF 16 KB checks;
- manifest version/package validation;
- universal APK signing, non-debuggable check, ZIP/native alignment, metadata parity and SHA-256.

The output artifact is named `berkah-pos-bootstrap-signed-candidate-<run-number>` with one-day retention. Its `release-metadata.json` marks `candidateMode=bootstrap_signed_candidate_only`, `workerManifestPreflightPerformed=false`, `candidateArtifactRepositoryVisibility=public`, records the public-artifact acknowledgement, and marks publication/hosting/Worker-change flags as false.

**Artifact access warning:** `berkah-pos/btp` is public. Anyone with repository read access can download the Actions artifact while it exists. One-day retention limits exposure time but does not make it private. Do not include secrets or private customer data in the artifact; download it promptly and move it into owner-controlled restricted storage.

**This is an artifact-generation stage only.** The run does not host or publish the APK, change Worker variables, upload/create a Worker Version, deploy/promote a Worker, alter Production traffic, or upload to Google Play. Download the artifact to owner-controlled restricted release storage and review it. Only after the exact signed APK exists can its APK SHA-256 and canonical hosting URL be finalized.

The existing standard mode `build_release=true` retains the strict live Worker manifest preflight and is not weakened.

## 5. Gate yang dijalankan workflow release

Workflow manual memerlukan kedua job quality dan clean strict dependency verification sukses lebih dahulu. Kedua mode signed release memakai job dan pemeriksaan signing yang sama. Standard mode juga mewajibkan preflight live Worker; bootstrap mode secara eksplisit melewati hanya langkah tersebut untuk memecahkan dependency cycle.

**Source dan package**
- Checkout persis commit yang disetujui; hanya main.
- BTP_APPLICATION_ID harus cocok dengan identitas package yang telah owner konfirmasi.
- Manifest AAB dibandingkan dengan package ID dan versionCode yang disediakan; versionName harus Production dan bukan QA/debug.

**AAB**
- Bundletool 1.18.3 diunduh melalui HTTPS dan SHA-256 tool diverifikasi.
- Bundletool validate harus lulus.
- Bundle config harus mengandung PAGE_ALIGNMENT_16K.
- Native ELF PT_LOAD segments pada library arm64/x86_64 diperiksa dengan skrip 16 KB.
- jarsigner memverifikasi signature AAB.
- SHA-256 sertifikat AAB diperoleh dan harus sama dengan ANDROID_UPLOAD_CERT_SHA256.
- Metadata menyimpan applicationId, versionCode, versionName, AAB SHA-256, fingerprint upload certificate, commit, dan workflow run.

**Universal APK**
- APK diekstrak dari signed AAB dan diperiksa zipalign -P 16.
- Native ELF PT_LOAD 16 KB diperiksa lagi pada APK hasil ekstraksi.
- APK harus non-debuggable.
- apksigner verify harus lulus; certificate SHA-256 APK harus sama dengan sertifikat AAB yang telah diverifikasi.
- APK applicationId, versionCode, dan versionName dibandingkan kembali terhadap manifest AAB.
- SHA-256 AAB dan APK dimasukkan dalam SHA256SUMS final dan diverifikasi ulang.
- Metadata release mencatat hash APK, versi, package ID, fingerprint, signature, dan alignment checks.

Artifact signed release memiliki retensi Actions sesuai workflow. Owner harus segera mengunduhnya ke penyimpanan release internal yang dikendalikan dan menyimpan checksum serta evidence bersama artefak.

## 6. Worker Production version metadata

Worker GET /api/version dan alias GET /version.json menggunakan handler yang sama di source Worker. Handler membangun manifest dari konfigurasi Production Worker berikut:

- PRODUCTION_VERSION_CODE
- PRODUCTION_VERSION_NAME
- PRODUCTION_APK_URL
- PRODUCTION_APK_SHA256
- PRODUCTION_RELEASE_NOTES

Handler Worker mengembalikan JSON dengan Content-Type: application/json; charset=utf-8, Cache-Control: public, max-age=300, X-Content-Type-Options: nosniff, dan Referrer-Policy: no-referrer.

Job release manual kini mempunyai preflight live yang:
- Meminta kedua URL melalui HTTPS dan mewajibkan HTTP 200.
- Menyimpan response body terpisah lalu membandingkan byte demi byte.
- Menghitung dan membandingkan SHA-256 body.
- Membandingkan Content-Type, Cache-Control, X-Content-Type-Options, dan Referrer-Policy.
- Memvalidasi JSON manifest current Production (versionCode/name, APK URL, SHA-256, dan release notes).

**Observasi historis (23 Desember 2026):** kedua endpoint pernah tercatat HTTP 503. Ini bukan status live terkini. Pemeriksaan GET read-only baru dan parity belum terverifikasi pada checkpoint ini; status gate adalah UNVERIFIED/BLOCKED. Jangan menganggap endpoint masih 503 ataupun sudah pulih. Signed release menunggu hasil baru HTTP 200 dan parity lengkap.
Preflight itu menguji metadata yang sedang dilayani Production pada saat dispatch. Ia tidak mengklaim manifest yang ada sudah menunjuk candidate yang baru dibangun. Urutan aman setelah artefak disetujui adalah:

1. Bangun dan verifikasi signed AAB/APK.
2. Review artifact, certificate, SHA-256, package/version, dan hasil uji instalasi.
3. Owner mengunggah APK ke HTTPS host resmi yang disetujui, setelah keputusan distribusi terpisah.
4. Owner mengubah Worker Production vars agar menunjuk versionCode, versionName, URL APK, SHA-256 file APK, dan release notes yang benar.
5. Verifikasi ulang /api/version dan /version.json: body, SHA-256, Content-Type, Cache-Control, serta header keamanan harus sama. Jangan mengarahkan manifest ke file yang belum tersedia atau checksum yang belum dihitung dari file sebenarnya.

Source code atau CI tidak dapat membuktikan bahwa Worker Production vars saat ini telah diperbarui atau bahwa file APK benar-benar tersedia di hosting. Verifikasi itu tetap OWNER-BLOCKED sampai operasi yang sah dilakukan dan hasil live diperiksa.

## 7. Play Store dan batas publikasi

- [ ] Owner memverifikasi package ID dan status akun/listing di Play Console.
- [ ] Owner menyelesaikan identitas organisasi, Data Safety, Ads, target audience, content rating, store listing, dan semua deklarasi yang diwajibkan.
- [ ] Owner memeriksa artifact signed release dan melakukan instal/update smoke test pada perangkat uji yang sesuai.
- [ ] Owner mengunggah AAB secara manual melalui Play Console hanya setelah review dan persetujuan terpisah.
- [ ] Rollout ke internal/closed/production track adalah keputusan owner terpisah.

Workflow GitHub hanya membangun dan mengunggah artifact ke GitHub Actions. Workflow tidak mengunggah AAB ke Play Console, membuat listing, mengubah track, atau memulai rollout.

## 8. Keputusan saat ini

**BLOCKED**

- Current Android main HEAD adalah `43c5abea5070e21ffeaed8cf79a75490d08ff0da`; CI #1177 lulus untuk source SHA `490e017b91de4236fe3ea8466a1f60a98e8b8b56`. Signed release job SKIPPED karena event push; belum ada signed artifact.
- Status package ID di Play Console dan konfigurasi Environment/secret tidak dapat dibuktikan dari repository publik.
- Live alias parity **UNVERIFIED / BLOCKED**: HTTP 503 adalah observasi historis pada 23 Desember 2026; pemeriksaan GET terbaru dan body/header parity belum terbukti. Owner harus melakukan GET read-only baru, mencatat timestamp/status/body SHA-256/required headers dan memastikan kedua endpoint HTTP 200 sebelum signed release.
- Tidak ada owner-approved release SHA atau persetujuan dispatch yang diberikan dalam task ini.
- Signed AAB/APK, signature evidence, APK checksum, dan metadata release baru hanya dapat dihasilkan setelah owner melengkapi prasyarat dan menyetujui dispatch.
- Tidak ada perubahan keystore, secrets, applicationId, Worker Production vars, upload Play Store, atau rollout dilakukan di task ini.
