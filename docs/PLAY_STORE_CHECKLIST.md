# Google Play release checklist

Status: pre-release review remains **BLOCKED**. Latest completed Android quality workflow is [run #125](https://github.com/berkah-pos/btp/actions/runs/46083906927) on source head `1eda0369eedb3d88cff9ba7c3a077cebb24ce8c5`; latest completed POS/Room instrumentation run is [#75](https://github.com/berkah-pos/btp/actions/runs/46083906878). All 35 JVM tests and all five API 36 emulator tests passed. Submission remains planned for a **Google Play Organization developer account**.

## Latest verified Android CI evidence — Run #125

- `testDebugUnitTest`: **35 tests, 0 failures, 0 errors, 0 skipped**, verified from seven uploaded JUnit XML reports.
- `compileDebugAndroidTestKotlin`: successful.
- `lintDebug`: **0 errors, 3 warnings** (`OldTargetApi` at target API 36; `AndroidGradlePluginVersion` recommends Gradle 9.9.3 and AGP 9.5.3/9.3.3).
- `assembleDebug`: successful; debug APK uploaded.
- APK ZIP alignment and all four packaged 64-bit native ELF 16 KiB checks passed.
- Merged release manifest and release runtime dependency inventory captured; no new ads, analytics, Firebase, crash-reporting, or HTTP-client SDK appears in the inspected runtime graph.
- Play Store icon and feature graphic rendered/uploaded.
- Unsigned release AAB candidate built and uploaded; Bundletool 1.18.3 validation passed, `PAGE_ALIGNMENT_16K` was present, and four packaged 64-bit native ELF LOAD segments passed the 16 KiB audit. This is not a signed release.
- Signed release AAB and strict dependency-verification jobs were skipped on the PR event.

Artifacts:
- [Debug APK, JUnit/lint reports, Room schemas, and release audit](https://github.com/berkah-pos/btp/actions/runs/46083906927/artifacts/15238826460).
- [Play Store listing graphics](https://github.com/berkah-pos/btp/actions/runs/46083906927/artifacts/15238596711).
- [Unsigned AAB candidate](https://github.com/berkah-pos/btp/actions/runs/46083906927/artifacts/15238796397), SHA-256 `1d38a5c4814ebb861b0bf0b695726399c26708c14070248947fb40bb8c4ac336`.

## POS and Room instrumentation — Run #75

- `connectedDebugAndroidTest`: **5 tests, 0 failures, 0 errors, 0 skipped**; API 36 emulator.
- Both original KSP v1 and historical intermediate v1 SQLite fixtures migrated through production `MIGRATION_1_2`.
- Three repository-level checkout tests cover duplicate cart-line aggregation, historical snapshots, stock-decrement rollback, and concurrent attempts to sell the final unit.
- [POS/Room instrumentation report](https://github.com/berkah-pos/btp/actions/runs/46083906878/artifacts/15238442704).

## Dependency verification review

- Candidate source: Android CI Run #110, commit `403fcf21a3b57037f6b24319431727ceda98e36a`, quality job successful.
- Source artifact ID `15230362895`, archive SHA-256 `93c62c7389f631186775b8c2fcc9345015cbd066fe1bdc990d3b6632c36238fb`; downloaded archive digest verified.
- Metadata SHA-256 `6d0c1f37295c615c9621fda3b6ea3a32ab0da463c117766ba6b6fe06795a08f3`: **578 components / 960 unique SHA-256 artifact entries**; Runs #111, #112, and #125 resolved the same metadata.
- Structural validation found no duplicate or malformed checksum entries. Run #110's graph differs from Run #106 because AGP 9.3.1 resolves a different build/test tooling graph; release runtime inventory was reviewed separately.
- `verify-metadata=true`, `verify-signatures=false`. The candidate baseline is not committed and clean strict dependency verification has **not passed**.

## Identitas dan kompatibilitas
- [ ] Konfirmasi applicationId candidate `id.co.berkahtigaputeri.btp` dan periksa keunikan di Play Console.
- [x] Tipe akun untuk submission: **Organization** (dikonfirmasi pemilik proyek; verifikasi account profile tetap harus diselesaikan di Play Console).
- [x] Syarat closed testing khusus akun Personal baru (12 tester/14 hari): **NOT APPLICABLE** untuk submission melalui akun Organization ini. Persyaratan resmi 12/14 hari dibatasi pada akun Personal yang dibuat setelah 13 November 2023. Lihat [persyaratan testing resmi Google Play](https://support.google.com/googleplay/android-developer/answer/14151465).
- [x] `targetSdk=36`; memenuhi minimum API 36 yang berlaku pada tanggal pemeriksaan.
- [x] Merged release manifest: `minSdk=24`, `targetSdk=36`; compile SDK 37.1 pada konfigurasi build.
- [x] Jalankan dan periksa dua Room migration instrumentation test dengan `connectedDebugAndroidTest` pada API 36 cloud emulator: Run #75, 2/2 lulus.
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
- [ ] Inspeksi merged release manifest Phase 06: INTERNET hanya untuk HTTPS enrollment/status/credential; pastikan tidak ada endpoint operasional atau cleartext traffic.
- [x] Inspeksi `releaseRuntimeClasspath`: tidak teridentifikasi SDK ads, analytics, Firebase, crash-reporting, atau HTTP client.
- [x] Automatic Android backup dinonaktifkan dan aturan backup/extraction mengecualikan data aplikasi.
- [x] Prepare Privacy Policy Bahasa Indonesia with owner identity and official contact: https://berkahtigaputeri.co.id/kebijakan-privasi/.
- [ ] Deploy the website and verify that the Privacy Policy URL is publicly accessible over HTTPS without login.
- [ ] Confirm the legal registered organization name and address against registration and D-U-N-S records; do not substitute a store's address.
- [x] Configure privacy/support email `admin@berkahtigaputeri.co.id` and public phone `+6288298980621`; verify delivery, monitoring, and OTP as applicable.
- [ ] Isi Data Safety sesuai perilaku aktual, termasuk metadata enrollment yang dikirim melalui HTTPS, ekspor JSON dan pembagian struk yang dimulai pengguna.
- [ ] Isi deklarasi Ads setelah pemeriksaan final atas in-app promotion dan binary.
- [ ] Verifikasi perilaku backup/restore dan transfer file pada perangkat/API yang didukung.

## Build dan signing
- [x] Jalankan unit test debug variant: 35 lulus, 0 gagal pada Run #125.
- [x] Jalankan lint debug (0 error; 3 warnings: OldTargetApi dan dua AndroidGradlePluginVersion) pada Run #125.
- [x] Bangun debug APK pada GitHub-hosted runner; artifact diunggah pada Run #125.
- [x] Capture merged release manifest dan release runtime dependency inventory pada Run #125.
- [x] Review artifact candidate Run #110: 578 komponen / 960 artifact; archive SHA-256 93c62c7389f631186775b8c2fcc9345015cbd066fe1bdc990d3b6632c36238fb; XML SHA-256 6d0c1f37295c615c9621fda3b6ea3a32ab0da463c117766ba6b6fe06795a08f3. Ini baseline kandidat yang dipin dari Run #110 untuk toolchain AGP 9.3.1 / Gradle 9.7.0; belum dikomit dan clean strict verification belum lulus.
- [ ] Commit baseline metadata ke branch feature dan jalankan clean strict dependency verification; workflow guarded manual disiapkan, tetapi belum dijalankan.
- [x] Verify debug APK 16 KB ZIP alignment dan seluruh empat native ELF LOAD alignment pada Run #125.
- [x] Build an unsigned release AAB candidate and validate it with Bundletool; `PAGE_ALIGNMENT_16K` and four 64-bit native ELF checks passed on Run #125. This does not replace signed-release verification.
- [ ] Verify the signed release AAB reports `PAGE_ALIGNMENT_16K` and passes the native ELF audit when an authorized release build is eventually run.
- [ ] Bangun release AAB dengan upload key yang disimpan hanya di GitHub Environment Secrets.
- [x] Validasi unsigned AAB candidate dengan Bundletool 1.18.3 pada Run #125.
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
- Room migration instrumentation test 1 → 2 **PASS** pada Run #75 (5 test total, termasuk 2 migrasi dan 3 checkout, 0 failure/error/skipped) di API 36 emulator. Run #14 sebelumnya gagal di jalur serializer `MigrationTestHelper`; test kini memakai fixture SQLite historis dan Room production migration.
- Dependency baseline guard kini menunjuk artifact Run #110, tetapi baseline belum dikomit dan clean strict gate belum PASS. Metadata Run #98 berasal dari toolchain sebelumnya dan bukan reproduksi baseline kandidat ini.
- Signed release AAB, signature verification, upload-certificate fingerprint, dan signed-release SHA-256 belum tersedia. Unsigned candidate Run #125 bukan release artifact.
- Belum ada bukti startup/device/UI test, Internal Testing, atau Pre-launch Report. Unit test JVM dan build CI tidak menggantikan pemeriksaan tersebut.
- Data Safety, Ads, target audience, content rating, dan reviewer access declaration belum diselesaikan di Play Console.
