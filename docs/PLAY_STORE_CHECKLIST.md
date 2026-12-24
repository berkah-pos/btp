> **ARSIP / SUPERSEDED — 24 Desember 2026**
>
> Dokumen ini dipertahankan hanya sebagai catatan historis. Owner telah memilih distribusi BERKAH POS melalui kanal online social-commerce yang disetujui di Indonesia dan pengiriman **Production Signed APK** dari hosting HTTPS perusahaan. Tidak ada publikasi Google Play, Google Play Console account/payment, Play Billing, store listing, OTP onboarding, atau AAB submission dalam jalur release yang disetujui.
>
> **Jangan jalankan checklist, instruksi akun, OTP, screenshot/listing, atau upload di bawah ini.** Sumber proses aktif adalah [Direct APK Release Process](RELEASE_PROCESS.md), [Android Signed Release Readiness](ANDROID_SIGNED_RELEASE_READINESS.md), [Internal version ledger](../release/version-ledger.properties), dan [Agent Prompt Releases v1.1.0](AGENT_PROMPT_RELEASES.md). Android Developer Verification tetap merupakan kajian kebijakan terpisah pada Prompt 11; banner ini tidak memberikan izin registrasi, pembayaran, pengiriman identitas, atau bypass verifikasi.
>
> Isi historis di bawah dipertahankan tanpa perubahan untuk audit trail; seluruh status Play Store di dalamnya tidak berlaku sebagai gate proyek saat ini.

---

# Google Play release checklist

Status: pre-release checklist remains **BLOCKED pending owner/release verification**. Latest Android `main` checkpoint reviewed on 21 December 2026: commit `1d003cc7d7cb46b70f765e6419469702f0fe738f` (tree `405fea62a6c2edc89516edefa70fc2e44a85bb67`). Android CI #1173 completed successfully on that exact commit/tree. Its quality and clean strict dependency verification jobs passed; the manual Signed release AAB job was skipped because the run was a push event. This does not verify Play Console declarations, a signed AAB/APK, or submission. Older CI #1101, #870, and #687 references below are historical evidence only.

## Current source and release evidence — Android CI #1173

- [Android CI #1173](https://github.com/berkah-pos/btp/actions/runs/50811387951) completed successfully on 21 December 2026 at commit `1d003cc7d7cb46b70f765e6419469702f0fe738f` and tree `405fea62a6c2edc89516edefa70fc2e44a85bb67`.
- `Unit tests, lint, and release-bundle checks`: **success**.
- `Clean strict dependency verification`: **success**.
- `Signed release AAB`: **skipped by design** because the event was `push`; the release job requires a manual `workflow_dispatch` on `main`, `build_release=true`, an exact approved commit SHA, versionCode, and approval of Environment `android-release`.
- The CI run produced an unsigned AAB candidate with SHA-256 `d3c18fef5755d6dd818466f87694cc56b61749b30ed7ea319d8e0e12ea15f08a` (artifact `berkah-pos-aab-candidate-1173`, ID `17442434475`). This is a CI candidate only. It is **not signed**, is not an upload-key proof, and must never be treated as a Production release.
- The checked-in Gradle dependency metadata is present. Its current settings are `verify-metadata=true` and `verify-signatures=false`; clean strict verification passed, but publisher-signature verification is not enabled.
- New release gates add live Worker version-alias parity, universal APK signer comparison, APK manifest version/package validation, APK native-library 16 KB checks, and consolidated AAB/APK SHA-256 evidence. These gates have not yet been exercised by an owner-approved signed release.
- **Live Production version preflight — 23 December 2026:** `GET https://berkahtigaputeri.co.id/api/version` and `GET https://berkahtigaputeri.co.id/version.json` both returned HTTP 503. No successful JSON body was available, so byte parity, SHA-256, Content-Type, Cache-Control, and security-header parity are not verified. The signed-release workflow checks this before keystore configuration/signing and will fail closed. Worker source returns 503 when its Production version metadata fails validation; the exact invalid/missing variable is not identified by this status check.

## Bootstrap signed candidate — current workflow path

The Android CI workflow now has a separate manual input `bootstrap_signed_candidate_only` to create a signed candidate when the current Worker version manifest is not ready.

This is a **signed artifact-only** path. It bypasses only the live Worker manifest HTTP 200/parity check; it does not bypass the owner-approved commit/versionCode, quality and strict dependency jobs, required `android-release` Environment reviewer, signing secrets, certificate fingerprint, AAB/APK signature, Bundletool, 16 KB, package/version, non-debuggable or SHA-256 checks.

Before dispatch:
- [ ] Confirm the exact source SHA is on Android `main` and review the complete diff.
- [ ] Obtain the next unused `versionCode` from Google Play Console history; do not guess or use a CI run number.
- [ ] Confirm `BTP_APPLICATION_ID=id.co.berkahtigaputeri.btp` after checking the package identity in Play Console.
- [ ] Verify the `android-release` Environment is restricted to `main`, required reviewer approval is active, four signing secrets are configured, and `ANDROID_UPLOAD_CERT_SHA256` is the established upload certificate.
- [ ] Dispatch with `build_release=false`, `bootstrap_signed_candidate_only=true`, `acknowledge_public_candidate_artifact=true`, exact `approved_commit_sha`, and owner-verified `production_version_code`.
- [ ] Complete reviewer approval and wait for successful signed build/validation.

After the run:
- [ ] Remember that `berkah-pos/btp` is public: anyone with repository read access can download the Actions artifact while it exists. Bootstrap artifact retention is one day; it is not confidential storage.
- [ ] Download `berkah-pos-bootstrap-signed-candidate-<run-number>` promptly and verify `SHA256SUMS`, `release-metadata.json`, AAB/APK signatures, certificate fingerprint, manifest metadata, Bundletool and 16 KB evidence.
- [ ] Move the artifact to owner-controlled restricted release storage and run the authorized install/update smoke test.
- [ ] Keep the bootstrap artifact unpublished/unhosted until a separate owner decision.
- [ ] Only after the exact APK is approved and hosted, derive the five Worker metadata values and proceed with a new undeployed Worker Version. This bootstrap workflow does not change Worker settings, upload a Worker version, deploy, change traffic, or publish to Play Console.

The standard signed release mode `build_release=true` continues to require the live Worker endpoints to return HTTP 200 with body/header parity before signing. The two modes are mutually exclusive.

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

**Historical evidence only — Run #870:** unsigned AAB, debug APK, and 16 KB checks reported below apply to an earlier source tree. They must not be used as proof of the current signed release.

- [x] Historical Run #870: debug APK and unsigned AAB candidate passed the checks recorded in its run evidence.
- [x] Current Run #1173: quality job and clean strict dependency verification passed on the latest main commit.
- [ ] Owner confirms the permanent package ID in Play Console and sets repository variable `BTP_APPLICATION_ID` to `id.co.berkahtigaputeri.btp`.
- [ ] Owner configures Environment `android-release`, restricts it to `main`, and provisions the four signing secrets plus `ANDROID_UPLOAD_CERT_SHA256` after independently verifying the established upload identity.
- [ ] Owner approves an exact 40-character main commit SHA, sets `build_release=true`, and supplies the next unused versionCode from Play Console history.
- [ ] Run the manual signed release workflow and confirm AAB signature, upload certificate fingerprint, Bundletool validation, `PAGE_ALIGNMENT_16K`, and 16 KB native ELF checks.
- [ ] Confirm universal APK signature matches the AAB upload certificate; verify ZIP/native 16 KB alignment, non-debuggable state, applicationId, versionCode, versionName, APK SHA-256, and final SHA256SUMS.
- [ ] Archive the signed artifact and install/update test evidence in owner-controlled release storage.
- [ ] Host the approved APK, update Worker Production version vars to the exact file/hash, and verify that `/api/version` and `/version.json` are byte-identical with matching SHA-256, Content-Type, Cache-Control, and security headers.
- [ ] Upload AAB to Play Console only after separate owner review. GitHub Actions does not publish to Play Store.

See [Android Signed Release Readiness](ANDROID_SIGNED_RELEASE_READINESS.md) for the owner setup checklist, exact inputs, and the sequence for updating Worker version metadata.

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
- Application ID `id.co.berkahtigaputeri.btp` masih menunggu konfirmasi owner di Play Console. Jangan mengubah applicationId; bila aplikasi telah published dengan package lain, hentikan release dan review identitas terlebih dahulu.
- D-U-N-S number, linked/verified Google payments profile, official registration documents, authorized representative ID, and legal organization address have not yet been confirmed. The official business phone is configured on the website; Console verification remains pending.
- Public developer phone is configured as `+6288298980621`, but OTP verification is pending. Internal account phone capability has been confirmed by the owner; actual OTP entry in Play Console remains pending. Authorized organization contact person's name has not yet been supplied.
- The owner must verify that admin@berkahtigaputeri.co.id is active, monitored, and available for Google's OTP confirmation.
- Identitas legal terdaftar dan alamat organisasi masih harus dicocokkan dengan dokumen legal serta profil D-U-N-S.
- Source Privacy Policy telah disiapkan; ketersediaan HTTPS publik menunggu deployment website dan verifikasi langsung.
- Keberadaan upload keystore, empat GitHub Environment secrets, fingerprint variable, deployment-branch restriction, dan required reviewer pada Environment `android-release` belum dapat diverifikasi dari source repository. Owner wajib memeriksa dan mengonfigurasinya di GitHub UI; jangan memasukkan secret ke repository.
- POS/Room instrumentation Run #687 **PASS** pada snapshot historis sebelumnya. Perlu hasil baru untuk PR yang mengubah Room/repository/UI atau test storage.
- Clean strict dependency verification pada Android CI #1173 **PASS** untuk commit main terbaru. Ini memverifikasi dependency metadata/checksum; Gradle configuration masih menggunakan `verify-signatures=false`, sehingga bukan bukti publisher-signature authentication.
- Signed release AAB/APK, signature verification, upload-certificate fingerprint, dan checksum artefak signed **belum tersedia**. Run #1173 signed release job di-skip sesuai gate manual; unsigned AAB candidate #1173 bukan release artifact.
- Live Worker Production version endpoints currently return HTTP 503 (checked 23 December 2026). This is an active release blocker until the owner validates the Worker metadata and both aliases return matching HTTP 200 responses.
- Belum ada bukti smoke test instal/update dari signed artifact terbaru, Internal Testing, atau Pre-launch Report. Unit test JVM dan build CI tidak menggantikan pemeriksaan tersebut.
- Data Safety, Ads, target audience, content rating, dan reviewer access declaration belum diselesaikan di Play Console.
