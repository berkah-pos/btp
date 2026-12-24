# Draft Google Play Store listing — BERKAH POS

> **ARCHIVED / SUPERSEDED — INTERNAL HISTORICAL DRAFT ONLY**
>
> BERKAH POS has selected direct Production Signed APK distribution through company-controlled HTTPS, promoted via owner-approved Indonesian social-commerce channels. There is no Google Play publication, Play Console account, Play Billing or Play listing requirement. Do not publish or use this draft for release acceptance. The Application ID below is the selected internal Android package identity, not a Play Store reservation. Use [docs/RELEASE_PROCESS.md](RELEASE_PROCESS.md) for the current release process.

Status: DRAFT. Use only after the release build has passed functional testing and every claim below has been checked against the final binary.

## App identity
- App name: **BERKAH POS**
- Selected internal Application ID: `id.co.berkahtigaputeri.btp` (internal package identity only; not a Play Store reservation).
- Category proposal: Business
- Developer/brand: BERKAH TIGA PUTERI
- Short description (under 80 characters): `Kelola produk, stok, penjualan, dan transaksi usaha dalam satu aplikasi.`

## Official developer contact
- Owner/publisher: **Berkah Tiga Puteri**
- Support/developer email: **admin@berkahtigaputeri.co.id**
- Public developer/support phone: **+6288298980621**
- Official website: **https://berkahtigaputeri.co.id/**
- Privacy Policy URL: **https://berkahtigaputeri.co.id/kebijakan-privasi/**
- Public developer/support phone and official organization phone: configured as **+6288298980621**; OTP verification in Play Console is still pending.

## Full description draft

**Kelola Lebih Cerdas. Berkembang Lebih Luas.**

**BERKAH POS**

Kelola pencatatan penjualan dan informasi operasional usaha melalui BERKAH POS. Pada versi Android saat ini, data POS disimpan secara lokal di perangkat dan fitur yang tersedia berfokus pada pengelolaan produk, stok, transaksi, pembayaran, dan struk.

**Fitur utama**
- **Kasir dan pembayaran:** pilih produk, atur jumlah, hitung subtotal, diskon, pajak, pembayaran, dan kembalian.
- **Manajemen produk:** simpan nama, SKU, harga, stok, dan kategori.
- **Ringkasan usaha:** pantau penjualan hari ini, jumlah transaksi, jumlah produk, dan stok rendah.
- **Riwayat dan struk:** lihat rincian transaksi dan bagikan struk melalui aplikasi yang Anda pilih.
- **Profil toko:** atur nama toko, pemilik, alamat, nomor telepon, dan catatan struk.
- **Backup dan pemulihan:** ekspor backup POS terenkripsi `.btpbackup` dengan kata sandi pilihan Anda dan pulihkan backup schema v2–v10; file JSON plaintext legacy tetap didukung.

**Privasi dan penggunaan**
- Tidak memerlukan akun.
- Fungsi POS inti dirancang berjalan tanpa koneksi internet.
- Data usaha disimpan di perangkat menggunakan SQLite.
- Tidak menggunakan Firebase, analytics, crash reporting, atau SDK iklan pihak ketiga pada rancangan aplikasi ini.
- Backup baru dienkripsi AES-256-GCM. Kata sandi backup tidak disimpan dan tidak dapat dipulihkan; simpan file dan kata sandi secara terpisah. JSON plaintext dari versi lama tetap tidak terenkripsi.

Pada versi Android saat ini, BERKAH POS merupakan aplikasi POS lokal yang tidak memerlukan akun. Pemilik dan pengelola aplikasi adalah Berkah Tiga Puteri. Website resmi: https://berkahtigaputeri.co.id/ Email dukungan: admin@berkahtigaputeri.co.id. Telepon dukungan: +6288298980621. Kebijakan Privasi: https://berkahtigaputeri.co.id/kebijakan-privasi/.

## App access instructions for reviewers
No login, no registration, and no account credentials are required. Open the app and use its local features. Internet access is not required for POS workflows. To explore the cashier flow, add a product manually or use the clearly labelled optional sample products in the Products screen. Sample data adds products only; it does not create sample transactions or sales.

## Declarations — draft, not submitted
- Ads: do not select a final answer until the release binary, dependency graph, and in-app SaaS promotion have been reviewed. The source contains no third-party ad SDK, banner, or interstitial, but it includes an informational page for the developer's own SaaS service.
- Data Safety: see `DATA_SAFETY_REVIEW.md`. Complete the Play Console form only after the release merged manifest and all transitive SDKs have been inspected.
- Target audience: choose in Play Console based on the actual intended users and applicable age requirements; not yet confirmed.
- Content rating: complete the IARC questionnaire in Play Console; not yet submitted.
- App access: no login or restricted app sections.
- Privacy Policy URL: configured in source as https://berkahtigaputeri.co.id/kebijakan-privasi/; keep the Console field pending until the page is publicly accessible over HTTPS after website deployment.
- Support email/website: configured in website and app source; verify the mailbox works and keep it monitored.
- Public developer and official organization phone: configured as +6288298980621; verify each required Console field by OTP.

## Required graphics
- App icon: source at `docs/store-assets/app-icon.svg`; render as a 512x512 32-bit PNG with alpha for Play Console.
- Feature graphic: source at `docs/store-assets/feature-graphic.svg`; render as a 1024x500 24-bit PNG/JPEG without alpha.
- Phone screenshots: **CAPTURED — 11 authentic PNGs** from the running Android UI on API 36 emulator at 1080×1920. Evidence: [PR #10](https://github.com/berkah-pos/btp/pull/10), [workflow run #167](https://github.com/berkah-pos/btp/actions/runs/46369799198), artifact `berkah-pos-phone-screenshots-167`. The isolated instrumentation database uses synthetic demo history; these are not customer transactions.
- Play Store upload status: **NOT YET CURATED / NOT UPLOADED**. Review and select up to 8 strongest phone screenshots for the listing; keep the complete 11-screen set for internal evidence and campaign use.
- Campaign/demo material: prepared separately from the captured screens; all sample values and charts must retain the synthetic-data disclosure.
- Preview video: optional and not prepared.

## Release notes draft — initial release
Rilis BERKAH POS dengan kasir offline, katalog produk, pencatatan stok, riwayat transaksi, struk, profil toko, dan backup POS terenkripsi. Finalize this text after the tested release binary is available.
