# Checkpoint 04 — Android signed release dan version gate

**Tanggal:** 23 Desember 2026  
**Repository:** `berkah-pos/btp`  
**Current Android main HEAD:** `43c5abea5070e21ffeaed8cf79a75490d08ff0da`  
**Android CI #1177 source SHA:** `490e017b91de4236fe3ea8466a1f60a98e8b8b56`  
**Hasil:** RELEASE GATE SOURCE-VERIFIED; LIVE VERSION/OWNER SIGNING GATES UNVERIFIED/BLOCKED

## 1. Implementasi yang sudah ada — tidak dibangun ulang

Dokumen release gate dan source workflow sudah memuat:
- Manual-only approval dengan full 40-character approved commit SHA.
- Package ID `id.co.berkahtigaputeri.btp` dan owner Play Console confirmation.
- Isolated `android-release` Environment dengan owner-held signing keystore/password/certificate fingerprint.
- Preflight kedua Worker version endpoints sebelum konfigurasi keystore dan signing.
- Exact-byte response comparison, body SHA-256, Content-Type, Cache-Control, X-Content-Type-Options dan Referrer-Policy comparison.
- Bundletool validation, AAB signer verification, certificate fingerprint parity, 16 KB page alignment/native ELF checks, universal APK zipalign/apksigner, non-debuggable check, package/version identity, and final SHA256SUMS.

Tidak ada replacement atau pelemahan pada gate release yang ada.

## 2. Snapshot source vs CI

| Item | Verified fact |
|---|---|
| Android current `main` HEAD | `43c5abea5070e21ffeaed8cf79a75490d08ff0da`, documentation-only PR #160 |
| Android CI #1177 | [Run 51191293419](https://github.com/berkah-pos/btp/actions/runs/51191293419), SUCCESS pada source SHA `490e017b91de4236fe3ea8466a1f60a98e8b8b56` |
| Unit/lint/release-bundle checks | SUCCESS |
| Strict dependency verification | SUCCESS |
| Signed release AAB job | SKIPPED karena event push; tidak menghasilkan signed release evidence |
| Cloudflare Workers Build PR #106 | SUCCESS, Build ID `b892367b-a42f-46ae-9cca-369755ee7cb2`, Version ID `b984c9e4-d88b-4938-b981-bbf061b885b3` |
| Active Worker promotion / source mapping | UNVERIFIED; build metadata alone is not evidence of active version or active traffic |

## 3. Version endpoint status

The Android release document records a historical observation on 23 December 2026 that both Production endpoints returned HTTP 503:
- `https://berkahtigaputeri.co.id/api/version`
- `https://berkahtigaputeri.co.id/version.json`

No fresh live GET result was available to this checkpoint. Therefore current status is **UNVERIFIED**. This report does not claim the endpoints still return 503, nor that they have recovered.

Before any release dispatch, the owner must perform a new read-only GET for both endpoints and retain:
- timestamp, HTTP status and raw response bytes;
- SHA-256 of each response body;
- Content-Type, Cache-Control, X-Content-Type-Options and Referrer-Policy;
- exact byte/body/header parity, HTTP 200, and a valid five-field manifest.

Worker Build SUCCESS and Pages deployment SUCCESS do not replace the endpoint check.

## 4. Owner gates — unchanged

- Verify Play Console package ID and listing status.
- Verify protected `android-release` Environment, reviewer protection, signing certificate fingerprint and custody of the private signing material.
- Approve exact main full SHA and next unused Production versionCode.
- Verify both live version endpoints and parity.
- Dispatch manual signing only after all gates pass.
- Review signed AAB/APK metadata, signature, checksum and physical installation evidence before any separate Play Store upload or rollout decision.

No keystore/private signing key or secret was read, generated, replaced or printed. No workflow dispatch, signed build, APK upload, Play Store publication, Worker variable mutation or deployment was performed.

**Decision: Android signed Production release remains BLOCKED.**