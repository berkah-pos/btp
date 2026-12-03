# Standar Permanen Instalasi, Update, Signing, dan Preservasi Data APK QA

Status: **standar repository BERKAH POS**. Dokumen ini adalah sumber rujukan kanonis untuk setiap build QA Preview Android. Perubahan terhadap package ID, signing identity, versioning, atau cara instalasi harus melalui review perubahan standar ini.

## 1. Tujuan dan ruang lingkup

Standar ini memastikan APK QA BERKAH POS dapat diinstal berdampingan dengan aplikasi produksi dan diperbarui berulang kali tanpa menghapus data milik instalasi QA sebelumnya.

Standar ini hanya berlaku untuk **QA Preview APK**. APK QA bukan binary produksi, bukan AAB Google Play, dan tidak boleh ditandatangani menggunakan production upload key.

## 2. Identitas aplikasi yang wajib dipertahankan

| Varian | Application ID | Fungsi |
|---|---|---|
| Production | **id.co.berkahtigaputeri.btp** | Aplikasi usaha yang digunakan pengguna |
| Debug lokal | **id.co.berkahtigaputeri.btp.debug** | Build debug lokal |
| QA Preview | **id.co.berkahtigaputeri.btp.qa.preview** | Instalasi QA berdampingan dan dapat diperbarui |

QA Preview wajib memakai application ID persis **id.co.berkahtigaputeri.btp.qa.preview**. Jangan mengganti suffix menjadi **.qa**, **.debug**, atau ID produksi. Package ID yang berbeda memiliki sandbox, Room database, DataStore, serta berkas privat masing-masing.

Instalasi pertama QA Preview membuat database QA baru. Data transaksi produksi **tidak disalin, dibuka, dimigrasikan, atau diubah** oleh aplikasi QA.

## 3. Signing identity permanen

Build QA yang didistribusikan wajib memakai satu JKS khusus QA dari GitHub Actions Environment **android-qa**. Keystore debug milik runner tidak boleh digunakan untuk artifact distribusi karena identitas signing debug dapat berbeda antar-runner.

GitHub Environment **android-qa** wajib memiliki Secrets berikut:

- **ANDROID_QA_KEYSTORE_BASE64**
- **ANDROID_QA_STORE_PASSWORD**
- **ANDROID_QA_KEY_ALIAS**
- **ANDROID_QA_KEY_PASSWORD**

Environment Variable wajib:

- **ANDROID_QA_CERT_SHA256**

Fingerprint sertifikat yang telah diverifikasi pada QA Preview Run #6 adalah:

**2f96530e84c559d14d20fe5ab2ba24a64bc7735d82fda3247da4383bad2d3664**

Fingerprint tersebut adalah identitas publik sertifikat, bukan password atau isi keystore. Build harus gagal jika signing tidak lengkap atau fingerprint hasil APK tidak sama dengan variable yang dipatok. Jangan pernah melakukan fallback diam-diam ke debug signer pada build distribusi.

**Aturan permanen:**
- Jangan membuat ulang, mengganti, atau merotasi QA JKS setelah APK pertama terpasang pada perangkat penguji.
- Simpan cadangan JKS dan password di penyimpanan privat yang aman.
- Jangan commit JKS, Base64 keystore, alias/password, atau secret apa pun ke repository.
- Bila rotasi benar-benar diperlukan, perlakukan sebagai perubahan identitas instalasi yang membutuhkan rencana migrasi dan persetujuan eksplisit; jangan mengubahnya diam-diam.

## 4. Sumber build dan alur GitHub Actions

Workflow QA mandiri adalah **.github/workflows/qa-apk.yml**. Workflow ini terpisah dari Android CI utama. Input QA tidak boleh dikembalikan ke workflow Android CI utama karena signing QA harus tetap terisolasi.

Workflow QA:
1. Dijalankan melalui **workflow_dispatch** atau push marker ke branch **qa-build** pada file **.github/qa-build-trigger.txt**.
2. Checkout source aplikasi dari branch **main** secara eksplisit.
3. Memeriksa dependency verification baseline.
4. Membuka signing JKS dari Environment **android-qa**.
5. Menjalankan Gradle dengan strict dependency verification dan task **assembleQa**.
6. Memverifikasi application ID, version code, debuggable state, 16 KB alignment, dan certificate fingerprint.
7. Mengunggah artifact hanya setelah seluruh validasi berhasil.

Perintah build yang menjadi kontrak workflow:

~~~bash
gradle --no-daemon --dependency-verification=strict \
  -PbtpRequirePersistentQaSigning=true \
  -PbtpVersionCode="$GITHUB_RUN_NUMBER" \
  assembleQa --console=plain
~~~

Version code QA menggunakan nomor run GitHub Actions yang meningkat. Jangan memakai version code lama, menurunkannya, atau mengubahnya secara manual. Source commit yang digunakan wajib dicatat dalam BUILD-METADATA.txt.

## 5. Kriteria validasi wajib sebelum artifact dibagikan

Workflow hanya boleh mengunggah APK setelah semua pemeriksaan berikut sukses:

- Berkas APK tersedia dan tidak kosong.
- Package ID persis **id.co.berkahtigaputeri.btp.qa.preview**.
- APK berstatus debuggable karena ini adalah build QA, bukan build produksi.
- Version code sama dengan nomor run GitHub Actions.
- ZIP alignment lolos **zipalign -c -P 16 -v 4**.
- APK signature lolos pemeriksaan **apksigner verify**.
- SHA-256 certificate fingerprint sama persis dengan **ANDROID_QA_CERT_SHA256**.
- SHA-256 APK dibuat dan diverifikasi kembali dari direktori artifact sebelum upload.
- BUILD-METADATA.txt dan INSTALL-GUIDE.txt tersedia.

Artifact standar bernama **berkah-pos-qa-<run-number>**, retensi 30 hari, dan berisi:

- **BERKAH-POS-QA.apk**
- **BUILD-METADATA.txt**
- **SHA256SUMS**
- **INSTALL-GUIDE.txt**

Contoh hasil validasi pertama:
- Workflow: [BERKAH POS QA APK Run #6](https://github.com/berkah-pos/btp/actions/runs/47068279632)
- Application ID: **id.co.berkahtigaputeri.btp.qa.preview**
- Version code: **6**
- Source commit: **8890caf279587a979ff71d676cfefc0c7803ea4d**
- APK SHA-256: **0882b1123595ae5f42731db08bd4118408863678cd645bebd076694be69f0869**

## 6. Prosedur instalasi pertama pada perangkat Android

1. Buka halaman run GitHub Actions yang berstatus **Success**.
2. Unduh artifact **berkah-pos-qa-<run-number>** dalam format ZIP.
3. Ekstrak ZIP. Pastikan empat berkas artifact standar tersedia.
4. Baca BUILD-METADATA.txt dan pastikan application ID adalah **id.co.berkahtigaputeri.btp.qa.preview**.
5. Verifikasi SHA-256 APK sebelum instalasi. Jangan lanjutkan jika checksum tidak cocok.
6. Pindahkan BERKAH-POS-QA.apk ke perangkat Android atau unduh artifact dari perangkat tersebut.
7. Buka file APK menggunakan file manager Android dan pilih Install.
8. Bila Android meminta izin instalasi dari sumber tersebut, izinkan hanya untuk aplikasi sumber yang sedang digunakan, selesaikan instalasi, lalu nonaktifkan kembali izin tersebut.
9. Buka aplikasi **BERKAH POS QA Preview** dan lakukan pengujian menggunakan data uji/sintetis.

Contoh verifikasi checksum pada Linux/macOS setelah ZIP diekstrak:

~~~bash
sha256sum -c SHA256SUMS
~~~

Contoh verifikasi checksum pada Windows PowerShell:

~~~powershell
$expected = (Get-Content .\SHA256SUMS).Split(' ', [System.StringSplitOptions]::RemoveEmptyEntries)[0]
$actual = (Get-FileHash .\BERKAH-POS-QA.apk -Algorithm SHA256).Hash.ToLowerInvariant()
if ($actual -ne $expected) { throw "APK checksum mismatch" }
"APK checksum verified"
~~~

Jika checksum gagal, artifact tidak lengkap, atau metadata tidak sesuai, **jangan instal APK**. Unduh ulang artifact dari run yang berhasil dan periksa kembali.

## 7. Prosedur update QA berikutnya — preservasi data

Untuk memperbarui QA Preview yang sudah terpasang:

1. Bangun artifact QA baru melalui workflow resmi.
2. Pastikan package ID, certificate fingerprint, serta sumber build sesuai standar.
3. Pastikan version code lebih tinggi daripada APK QA yang sedang terpasang.
4. Verifikasi checksum artifact baru.
5. Buka APK baru dan pilih Update/Install. Jangan uninstall QA Preview lebih dahulu.
6. Setelah update, buka aplikasi dan periksa data QA yang sebelumnya telah dibuat.

Android akan mempertahankan sandbox aplikasi ketika update memenuhi kompatibilitas package ID dan signing certificate. Preservasi data QA bergantung pada penggunaan package ID dan signing identity yang sama serta migrasi Room yang non-destruktif.

**Dilarang sebagai langkah update rutin:**
- Uninstall QA Preview sebelum memasang versi berikutnya.
- Menekan Clear storage/Clear data.
- Menghapus berkas database atau DataStore secara manual.
- Mengubah package ID atau mengganti QA keystore.
- Menggunakan version code yang lebih rendah atau sama.

Jika Android menolak update karena signature mismatch atau version downgrade, hentikan proses. Jangan menghapus aplikasi atau datanya untuk memaksa pemasangan. Periksa package ID, version code, SHA-256 APK, dan fingerprint sertifikat terlebih dahulu.

## 8. Standar database dan data uji

- Database produksi tidak boleh digunakan sebagai fixture QA.
- Jangan menyalin transaksi pelanggan/usaha nyata ke QA.
- Perubahan schema Room wajib memakai migration forward yang eksplisit.
- Migration wajib memiliki instrumentation test yang membuktikan data historis tetap terpelihara.
- Jangan menambahkan destructive migration fallback, auto-clear database, atau startup code yang menghapus data untuk mengatasi kegagalan migration.
- Pengujian QRIS harus menggunakan konfigurasi/QR uji yang disetujui; jangan memasukkan kredensial atau data pembayaran sensitif ke artifact/log.

## 9. Batas antara QA dan production release

QA Preview:
- Package: **id.co.berkahtigaputeri.btp.qa.preview**
- JKS: GitHub Environment **android-qa**
- Artifact: APK debuggable untuk instalasi QA
- Tujuan: validasi fitur dan update berulang

Production:
- Package: **id.co.berkahtigaputeri.btp**
- Signing: production upload key dari Environment **android-release**
- Artifact: signed AAB melalui release workflow di branch **main**
- Tujuan: distribusi melalui Google Play

QA signing key tidak boleh dipakai untuk AAB produksi. APK QA tidak boleh dipublikasikan sebagai release Google Play.

Karena repository BERKAH POS bersifat public, jangan memasukkan data toko, transaksi pelanggan, backup nyata, keystore, password, atau secret ke source, commit, log, maupun artifact.

## 10. Perubahan standar

Setiap perubahan pada application ID, QA keystore/fingerprint, version code policy, workflow trigger, validation gates, artifact structure, atau install/update steps harus:
1. Didokumentasikan pada file ini.
2. Direview melalui pull request.
3. Divalidasi dengan workflow QA.
4. Tidak di-merge bila mengurangi perlindungan data atau memungkinkan QA signing fallback yang tidak terverifikasi.
