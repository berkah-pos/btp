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

Workflow QA mandiri adalah **.github/workflows/qa-apk.yml**. Workflow ini terpisah dari Android CI utama. QA signing tetap terisolasi dari production signing.

Workflow QA:
1. Dijalankan melalui **workflow_dispatch** atau push marker ke branch **qa-build** pada file **.github/qa-build-trigger.txt**.
2. Checkout source aplikasi dari branch **main** secara eksplisit.
3. Memeriksa dependency verification baseline.
4. Membuka signing JKS dari Environment **android-qa**.
5. Membangun dua APK bertanda tangan sama: version code sebelumnya (**GITHUB_RUN_NUMBER - 1**) untuk simulasi instalasi awal, dan version code sekarang (**GITHUB_RUN_NUMBER**) sebagai APK yang akan dibagikan.
6. Memverifikasi package ID, version code, debuggable state, 16 KB alignment, dan fingerprint sertifikat untuk kedua APK.
7. Memastikan system image Android 10 memiliki file `devices.xml` yang valid. Jika image resmi tidak menyertakannya, workflow membuat manifest kosong yang valid dengan namespace Android SDK devices/7 sebelum memanggil `avdmanager`; ini mencegah kegagalan pembacaan profil perangkat pada command-line tools runner.
8. Membuat AVD `pixel_2`, mengambil lokasi aktualnya dari output `avdmanager list avd`, lalu memvalidasi `config.ini` pada lokasi tersebut. Workflow tidak mengasumsikan AVD selalu berada di `$HOME/.android/avd`, karena Android command-line tools dapat memakai direktori konfigurasi XDG seperti `$HOME/.config/.android/avd`.
9. Menjalankan uji instalasi pada Android 10/API 29 emulator: clean install versi sebelumnya, membuka aplikasi, menulis marker di private app storage, memasang APK versi baru dengan **adb install -r**, memastikan version code naik, memastikan marker tetap ada, lalu membuka aplikasi yang sudah diperbarui.
10. Mengunggah APK hanya setelah seluruh validasi dan uji instalasi/update berhasil.

Kontrak build:
~~~bash
PREVIOUS_VERSION_CODE=$((GITHUB_RUN_NUMBER - 1))

gradle --no-daemon --dependency-verification=strict \
  -PbtpRequirePersistentQaSigning=true \
  -PbtpVersionCode="$PREVIOUS_VERSION_CODE" \
  assembleQa --console=plain

gradle --no-daemon --dependency-verification=strict \
  -PbtpRequirePersistentQaSigning=true \
  -PbtpVersionCode="$GITHUB_RUN_NUMBER" \
  assembleQa --console=plain
~~~

Version code QA menggunakan nomor run GitHub Actions yang meningkat. APK yang dibagikan wajib mempunyai version code sama dengan nomor run dan lebih tinggi daripada APK pembanding. Jangan memakai version code lama, menurunkannya, atau mengubahnya secara manual. Source commit yang digunakan wajib dicatat dalam BUILD-METADATA.txt.

## 5. Kriteria validasi wajib sebelum artifact dibagikan

Workflow hanya boleh mengunggah APK setelah semua pemeriksaan berikut sukses:

- APK pembanding dan APK yang akan dibagikan tersedia dan tidak kosong.
- Package ID kedua APK persis **id.co.berkahtigaputeri.btp.qa.preview**.
- Kedua APK berstatus debuggable karena ini adalah build QA, bukan build produksi.
- Version code APK pembanding sama dengan **GITHUB_RUN_NUMBER - 1**; version code APK yang dibagikan sama dengan **GITHUB_RUN_NUMBER** dan lebih tinggi.
- Kedua APK lolos **zipalign -c -P 16 -v 4**.
- Kedua APK lolos pemeriksaan **apksigner verify**.
- SHA-256 certificate fingerprint kedua APK sama persis dengan **ANDROID_QA_CERT_SHA256**.
- System image Android 10 memiliki device manifest XML yang lolos parsing dan `avdmanager` dapat membuat AVD `pixel_2` dengan image Android 10/API 29 yang benar.
- Workflow mengambil lokasi AVD aktual dari `avdmanager list avd` dan memvalidasi `config.ini` tanpa mengasumsikan satu direktori home tertentu.
- Uji emulator Android 10/API 29 berhasil melakukan clean install APK pembanding.
- Aplikasi berhasil dibuka dan prosesnya tetap hidup setelah peluncuran awal.
- Update ke APK baru berhasil tanpa uninstall dan tanpa clear data.
- Marker di private app storage tetap ada setelah update; ini memverifikasi sandbox aplikasi dipertahankan oleh mekanisme update.
- Aplikasi hasil update berhasil dibuka dan tidak menghasilkan **AndroidRuntime FATAL EXCEPTION** selama smoke test.
- SHA-256 APK yang dibagikan dibuat dan diverifikasi kembali sebelum upload.
- BUILD-METADATA.txt, SHA256SUMS, INSTALL-GUIDE.txt, dan INSTALL-TEST-RESULT.txt tersedia.

Artifact standar bernama **berkah-pos-qa-<run-number>**, retensi **7 hari**, dan berisi:

- **BERKAH-POS-QA.apk**
- **BUILD-METADATA.txt**
- **SHA256SUMS**
- **INSTALL-GUIDE.txt**
- **INSTALL-TEST-RESULT.txt**

Diagnostik emulator, AVD manager, system image, dan logcat diunggah ketika uji gagal dan memiliki retensi **1 hari**. File diagnostik lingkungan dibuat meskipun emulator belum berhasil dibuat, sehingga kegagalan sebelum boot tetap menyisakan bukti. Artifact gagal tidak boleh diperlakukan sebagai APK yang lolos instalasi.

## 6. Prosedur instalasi pertama pada perangkat Android

Lakukan prosedur ini pada file hasil artifact dari workflow QA yang berstatus **success**.

1. Unduh artifact **berkah-pos-qa-<run-number>** dalam format ZIP dari GitHub Actions.
2. Ekstrak ZIP **satu kali** menggunakan File Manager Android. Jangan membuka atau memasang APK langsung dari dalam ZIP.
3. Pastikan file berikut berada dalam folder hasil ekstraksi: BERKAH-POS-QA.apk, BUILD-METADATA.txt, SHA256SUMS, INSTALL-GUIDE.txt, dan INSTALL-TEST-RESULT.txt.
4. Baca BUILD-METADATA.txt. Pastikan application ID persis **id.co.berkahtigaputeri.btp.qa.preview** dan version code sesuai nomor build yang diunduh.
5. Verifikasi checksum sebelum instalasi. Pada Termux/Linux/macOS jalankan:
~~~bash
sha256sum -c SHA256SUMS
~~~
   Pada Windows PowerShell:
~~~powershell
$expected = (Get-Content .\SHA256SUMS).Split(' ', [System.StringSplitOptions]::RemoveEmptyEntries)[0]
$actual = (Get-FileHash .\BERKAH-POS-QA.apk -Algorithm SHA256).Hash.ToLowerInvariant()
if ($actual -ne $expected) { throw "APK checksum mismatch" }
"APK checksum verified"
~~~
6. Salin BERKAH-POS-QA.apk ke folder Downloads perangkat jika file berada di lokasi lain.
7. Buka BERKAH-POS-QA.apk dari File Manager dan tekan **Install**.
8. Jika Android meminta izin **Install unknown apps**, izinkan hanya File Manager yang sedang digunakan. Kembali ke installer dan selesaikan pemasangan. Setelah selesai, izin tersebut dapat dimatikan kembali.
9. Buka **BERKAH POS QA Preview** dari app drawer. Instalasi pertama memiliki database QA sendiri yang kosong; data produksi tidak disalin.

QA Preview adalah aplikasi terpisah dari production. Jangan memilih aplikasi production sebagai target penggantian dan jangan uninstall production.

## 7. Prosedur update QA berikutnya — preservasi data

Untuk memperbarui QA Preview yang sudah terpasang:

1. Unduh artifact QA terbaru yang workflow-nya berstatus **success**.
2. Ekstrak ZIP satu kali dan pastikan checksum cocok.
3. Pastikan metadata menunjukkan package ID **id.co.berkahtigaputeri.btp.qa.preview**, fingerprint QA yang sama, dan version code lebih tinggi daripada aplikasi yang sedang terpasang.
4. Buka BERKAH-POS-QA.apk yang baru dan tekan **Update/Install** pada package QA Preview yang sudah ada.
5. Tunggu hingga Android menyatakan instalasi berhasil. Jangan uninstall QA Preview terlebih dahulu.
6. Buka aplikasi hasil update dan periksa data QA yang sebelumnya dibuat.

Workflow otomatis menguji jalur update ini di emulator Android 10/API 29: memasang versi pembanding, membuat marker di private app storage, melakukan in-place update ke version code baru, lalu memastikan marker tetap ada dan aplikasi dapat dibuka kembali. Hasilnya dicatat di INSTALL-TEST-RESULT.txt.

Android mempertahankan sandbox aplikasi ketika update mempunyai package ID dan signing certificate yang sama serta version code yang valid. Pengujian marker membuktikan preservasi direktori private aplikasi pada uji update, sedangkan kompatibilitas database Room tetap diverifikasi oleh migration tests terpisah.

**Dilarang sebagai langkah update rutin:**
- Uninstall QA Preview sebelum memasang versi berikutnya.
- Menekan Clear storage/Clear data.
- Menghapus berkas database atau DataStore secara manual.
- Mengubah package ID atau mengganti QA keystore.
- Menggunakan version code yang lebih rendah atau sama.

Jika Android menampilkan **App not installed**, batalkan dan jangan menghapus aplikasi/data. Catat pesan persisnya. Penyebab yang harus diperiksa meliputi:
- **Signature mismatch**: APK baru ditandatangani dengan sertifikat berbeda dari aplikasi terpasang.
- **Version downgrade**: version code APK baru tidak lebih tinggi dari yang terpasang.
- **Package conflict**: APK berasal dari varian atau application ID berbeda.
- **Checksum mismatch/unduhan tidak lengkap**: file berubah atau tidak utuh.
- **Storage tidak cukup**: ruang kosong perangkat tidak memadai.

Jangan menebak penyebab dari pesan umum Android. Bila masih gagal, kirim screenshot pesan lengkap beserta merek/model perangkat, versi Android, dan apakah ini instalasi pertama atau update.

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
