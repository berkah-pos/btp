# Google Play release checklist

Status: pre-release checklist remains **BLOCKED pending owner/release verification**. Android `main` snapshot reviewed on 16 December 2026: commit `638ab9b9ef777fe69d12e18b110fd5c5c7ecf3f6` (tree `11a86a471a7517ed78011198e38a19667420e322`). Android CI #1101 completed successfully on that exact commit/tree. This does not verify Play Console declarations, an uploaded/signed AAB, or submission. Submission account type and organization eligibility still require owner verification.

## Historical Android CI evidence — Run #870 (prior source tree)

- [Android CI #870](https://github.com/berkah-pos/btp/actions/runs/48735024073): **success**. The unit tests/lint/debug-build job passed, strict quality gates against the reviewed dependency hashes passed, and merged release manifest plus runtime dependency inventory were captured.
- Debug APK built and uploaded. APK 16 KB alignment and packaged native ELF checks completed successfully.
- Unsigned release AAB candidate built and validated using Bundletool. `PAGE_ALIGNMENT_16K` was present and the packaged native ELF 16 KB audit passed.
- Candidate AAB SHA-256: `ef8783448a8290ec255ebc4701d74bd54cfa13e800f4acf36e998b7962895916`. AAB upload and signed-release job were skipped on the pull-request event; this is **not** a signed or Play-ready release.
- [Debug APK, JUnit/lint reports, Room schemas, and release audit](https://github.com/berkah-pos/btp/actions/runs/48735024073/artifacts/16496661405).
- [Play Store listing assets](https://github.com/berkah-pos/btp/actions/runs/48735024073/artifacts/16496681349).

## Historical POS and Room instrumentation — Run #687 (prior source tree)

- [POS and Room Instrumentation #687](https://github.com/berkah-pos/btp/actions/runs/48735024192): **success** on the API 36 GitHub-hosted emulator. The POS checkout / Room migration instrumentation job passed.
- [Authentic emulator screenshots](https://github.com/berkah-pos/btp/actions/runs/48735024192/artifacts/16496787834).
- [Room migration report](https://github.com/berkah-pos/btp/actions/runs/48735024192/artifacts/16496722977).

## Current source evidence — Android CI #1101

- [Android CI #1101](https://github.com/berkah-pos/btp/actions/runs/49700398424) completed successfully on commit `638ab9b9ef777fe69d12e18b110fd5c5c7ecf3f6` and tree `11a86a471a7517ed78011198e38a19667420e322`.
- The POS/Room workflow is pull-request/manual; no Room instrumentation run was associated with this main push. Run #687 remains historical evidence for a previous tree and is not current-source acceptance evidence.


## Dependency verification review

- gradle/verification-metadata.xml berada dalam version control dan memuat verify-metadata=true serta verify-signatures=false. Checksum pinning bukan autentikasi tanda tangan publisher.
- Android CI #870 berhasil menjalankan quality gates terhadap dependency hashes yang ditinjau.
- Job terpisah Clean strict dependency verification dilewati pada event pull request. Job tersebut belum dapat ditandai lulus.


## Identitas dan kompatibilitas
- [ ] Konfirmasi applicationId candidate `id.co.berkahtigaputeri.btp` dan periksa keunikan di Play Console.
- [x] Tipe akun untuk submission: **Organization** (dikonfirmasi pemilik proyek; verifikasi account profile tetap harus diselesaikan di Play Console).
- [x] Syarat closed testing khusus akun Personal baru (12 tester/14 hari): **NOT APPLICABLE** untuk submission melalui akun Organization ini. Persyaratan resmi 12/14 hari dibatasi pada akun Personal yang dibuat setelah 13 November 2023. Lihat [persyaratan testing resmi Google Play](https://support.google.com/googleplay/android-developer/answer/14151465).
- [x] `targetSdk=36`; memenuhi minimum API 36 yang berlaku pada tanggal pemeriksaan.
- [x] Merged release manifest: `minSdk=24`, `targetSdk=36`; compile SDK 37.1 pada konfigurasi build.
- [ ] Jalankan POS/Room instrumentation pada API 36 cloud emulator pada PR yang memuat perubahan terakhir; Run #687 adalah hasil historis dan tidak membuktikan branch saat ini.
- [x] Capture 11 screenshot aktual dari aplikasi yang berjalan pada API 36 emulator, viewport 1080×1920, melalui Android UI screenshot capture API dan isolated Room instrumentation database: [PR #10](https://github.com/berkah-pos/btp/pull/10), [workflow run #167](https://github.com/berkah-pos/btp/actions/runs/46369799198), artifact `berkah-pos-phone-screenshots-167` (11 PNG, 1,263,042 bytes; tersedia sampai 28 Februari 2027).
- [ ] Review dan kurasi maksimal 8 screenshot untuk listing phone Google Play; set 11 screenshot lengkap tetap menjadi bukti internal/marketing. Jangan menganggap seluruh 11 harus diunggah ke satu device listing.
- [ ] Unduh dan arsipkan artifact screenshot di penyimpanan release internal sebelum masa retensi GitHub Actions berakhir; cek ulang dimensi, framing, teks, dan tidak ada data personal sebelum upload Play Console.

## Organization developer account verification
Google Play's current organization onboarding requires the organization identity in the linked Google payments profile, including a **D-U-N-S number**, legal organization name, and address. Keep the legal name and address in the Google payments profile consistent with the Dun & Bradstreet profile. Google may also require:
- [ ] D-U-N-S number for BERKAH TIGA PUTERI's legal organization (government-organization exception does not apply unless the account is a qualifying government entity).
- [ ] Official legal organization document (for example, business registration/incorporation evidence accepted for the registered country).
- [ ] Government-issued identity document for a person authorized to represent the organization.
- [x] Official organization business phone configured on the public website: `+6288298980621`; Play Console OTP verification remains pending.
- [x] Official organization website configured: `https://berkahtigaputeri.co.id/`; live deployment/ownership verification remains pending.
- [x] Public support/developer email configured in website and Android source: admin@berkahtigaputeri.co.id. Verify mailbox delivery, monitoring, and required OTP in Play Console.
- [x] Public developer/support phone configured in website and Android source: `+6288298980621`; verify required OTP in Play Console.
- [ ] Confirm the name of the authorized organization contact person for Google account management.
- [x] Internal account phone number was confirmed by the owner as correct and OTP-capable; the phone is intentionally excluded from this public repository. Actual OTP entry/acceptance in Play Console remains pending.
- [ ] Google payments profile linked and verified; organization legal name/address match the D-U-N-S profile.
- [ ] Review and OTP-verify public developer-profile details (official email and phone).

Google states that D-U-N-S registration is free and can take up to 30 days. Start this identity work early. Read [required organization account information](https://support.google.com/googleplay/android-developer/answer/13628312) and [organization identity verification](https://support.google.com/android-developer-console/answer/16641416).

## Keamanan dan privasi
- [x] Inspeksi merged release manifest pada Run #870: source tidak meminta INTERNET; CAMERA dipakai untuk pemindaian barcode offline, dan app-defined signature permission digunakan untuk dynamic receivers.
- [x] Inspeksi `releaseRuntimeClasspath`: tidak teridentifikasi SDK ads, analytics, Firebase, crash-reporting, atau HTTP client.
- [x] Automatic Android backup dinonaktifkan dan aturan backup/extraction mengecualikan data aplikasi.
- [x] Prepare Privacy Policy Bahasa Indonesia with owner identity and official contact: https://berkahtigaputeri.co.id/kebijakan-privasi/.
- [ ] Deploy the website and verify that the Privacy Policy URL is publicly accessible over HTTPS without login.
- [ ] Confirm the legal registered organization name and address against registration and D-U-N-S records; do not substitute a store's address.
- [x] Configure privacy/support email `admin@berkahtigaputeri.co.id` and public phone `+6288298980621`; verify delivery, monitoring, and OTP as applicable.
- [ ] Isi Data Safety sesuai perilaku aktual, termasuk ekspor JSON dan pembagian struk yang dimulai pengguna.
- [ ] Isi deklarasi Ads setelah pemeriksaan final atas in-app promotion dan binary.
- [ ] Verifikasi perilaku backup/restore dan transfer file pada perangkat/API yang didukung.

## Build dan signing
- [x] Jalankan quality job Android CI pada Run #870; unit-test/lint/debug-build job selesai sukses.
- [x] Lint/debug quality job selesai sukses pada Run #870.
- [x] Bangun debug APK pada GitHub-hosted runner; artifact diunggah pada Run #870.
- [x] Capture merged release manifest dan release runtime dependency inventory pada Run #870.
- [x] Review dependency verification metadata yang telah dikomit; quality gates terhadap hash yang ditinjau lulus pada Run #870.
- [ ] Jalankan clean strict dependency verification secara terpisah; job tersebut dilewati pada Run #870 karena event pull request.
- [x] Verify debug APK 16 KB ZIP alignment dan native ELF 16 KB audit pada Run #870.
- [x] Build and validate an unsigned release AAB candidate; Bundletool `PAGE_ALIGNMENT_16K` and native ELF 16 KB audit passed on Run #870. The upload step was skipped and this is not a signed release.
- [ ] Verify the signed release AAB reports `PAGE_ALIGNMENT_16K` and passes the native ELF audit when an authorized release build is eventually run.
- [ ] Bangun release AAB dengan upload key yang disimpan hanya di GitHub Environment Secrets.
- [x] Validasi unsigned AAB candidate dengan Bundletool pada Run #870.
- [ ] Validasi ulang signed release AAB dengan Bundletool setelah owner-authorized signing workflow dijalankan.
- [ ] Verifikasi signature dan upload certificate fingerprint.
- [ ] Hasilkan SHA256SUMS dan metadata versi untuk release AAB.
- [ ] Unduh dan uji artefak release yang dibuat oleh workflow.

## Store listing dan review
- [x] Draft nama, short description, full description, dan release notes tersedia di `docs/STORE_LISTING.md`.
- [x] Source app icon dan feature graphic tersedia; CI berhasil merender keduanya.
- [ ] Siapkan screenshot aktual dari aplikasi.
- [x] Configure public email, phone, and official website in website and Android source; live deployment and OTP/inbox verification remain pending.
- [ ] OTP-verify the configured organization and public developer phone number `+6288298980621` in the required Play Console fields.
- [ ] Lengkapi target audience, content rating, Ads, Data Safety, dan App access di Play Console.
- [ ] Jelaskan bahwa reviewer tidak memerlukan akun dan fungsi POS inti berjalan offline.
- [ ] Kirim ke Internal Testing untuk QA (rekomendasi kualitas, bukan persyaratan closed testing personal 12/14 hari).
- [ ] Periksa Pre-launch Report dan uji startup/alur utama pada perangkat.
- [ ] Selesaikan semua blocker sebelum mengajukan production.

## Blocker yang sudah diketahui
- Application ID masih kandidat dan belum dikonfirmasi/terdaftar di Play Console.
- D-U-N-S number, linked/verified Google payments profile, official registration documents, authorized representative ID, and legal organization address have not yet been confirmed. The official business phone is configured on the website; Console verification remains pending.
- Public developer phone is configured as `+6288298980621`, but OTP verification is pending. Internal account phone capability has been confirmed by the owner; actual OTP entry in Play Console remains pending. Authorized organization contact person's name has not yet been supplied.
- The owner must verify that admin@berkahtigaputeri.co.id is active, monitored, and available for Google's OTP confirmation.
- Identitas legal terdaftar dan alamat organisasi masih harus dicocokkan dengan dokumen legal serta profil D-U-N-S.
- Source Privacy Policy telah disiapkan; ketersediaan HTTPS publik menunggu deployment website dan verifikasi langsung.
- Upload key dan empat GitHub Environment secrets belum tersedia.
- POS/Room instrumentation Run #687 **PASS** pada snapshot historis sebelumnya. Perlu hasil baru untuk PR yang mengubah Room/repository/UI atau test storage.
- Dependency quality gates pada Run #870 adalah bukti historis. Status clean strict dependency verification untuk release snapshot yang akan dikirim tetap harus diperiksa pada workflow rilis yang sesuai.
- Signed release AAB, signature verification, upload-certificate fingerprint, dan signed-release SHA-256 belum tersedia. Kandidat unsigned Run #870 bukan release artifact dan tidak diunggah.
- Belum ada bukti startup/device/UI test, Internal Testing, atau Pre-launch Report. Unit test JVM dan build CI tidak menggantikan pemeriksaan tersebut.
- Data Safety, Ads, target audience, content rating, dan reviewer access declaration belum diselesaikan di Play Console.
