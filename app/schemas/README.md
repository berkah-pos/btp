# Room schemas

Room schema JSON hasil ekspor KSP disimpan per versi database. Jangan menghapus schema versi lama karena file tersebut dipakai oleh pengujian migrasi. Jangan membuat identity hash JSON secara manual.

## Runtime schema status

- Version 1: `id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase/1.json` — original KSP schema, retained for historical migration tests.
- Version 2: `id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase/2.json`.
- Version 3: `id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase/3.json`.
- Version 4: `id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase/4.json`.
- Version 5: `id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase/5.json` — authentic KSP export from the exact `main` baseline commit `398d800f8b862a82b086ba935f22179a17977019`. Identity hash: `8588b238c67cbf373da89df6ebf5721d`.
- Version 6: `id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase/6.json` — authentic KSP export from Phase 5 Android CI. Identity hash: `02f68a4418fcb2277ea0db9800353d04`.
- Version 7: `id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase/7.json` — authentic KSP export from the Phase 08 LAN/replay PR Android CI artifact. This file is committed only after artifact provenance, SHA-256, Room version, entity inventory and replay unique-index contracts are verified.

The previously missing v5 export has now been restored without hand-authoring an identity hash. Both v5 and v6 schemas were extracted from provenance-checked CI artifacts, verified against SHA-256 and Room contracts, and committed to the Phase 5 branch.

Room runtime is now version **7**. Migration 5→6 adds nullable `transaction_items.costingUnitBasisSnapshot`, makes operating-expense description nullable, and adds nullable creation/update audit timestamps. Existing expense rows retain their IDs, category, description, amount, expense date and void state; their new audit timestamps remain NULL because historical creation/update times were never stored. Known legacy category labels are normalized to the stable storage keys; unknown category strings remain untouched.

## Migration 1 → 2

Migrasi mempertahankan data transaksi dan menambahkan hanya kolom yang belum ada. Ini menangani schema v1 asli serta dua bentuk database v1 historis yang mengalami perubahan tabel tanpa kenaikan nomor versi:

- `transaction_items.productId` beserta index-nya.
- Lima kolom snapshot struk nullable pada `sales_transactions`.

Instrumentation test ada pada `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/local/BerkahPosDatabaseMigrationTest.kt` dan mencakup kedua bentuk database tersebut.

## Migration 2 → 3

Migrasi menambahkan barcode nullable pada produk dan unique index, tanpa mengubah baris produk lama.

## Migration 3 → 4

Migrasi mempertahankan semua produk, transaksi, dan item transaksi; menambahkan nilai persediaan serta snapshot HPP/diskon/pajak nullable; kemudian membuat tabel ledger pembelian, item pembelian, biaya operasional, penyesuaian persediaan, header retur, dan item retur. Stok lama tidak dinilai menggunakan harga jual; modal dan HPP historis tetap NULL sampai nilai modal yang benar ditetapkan.

## Migration 4 → 5

Migration ini adalah baseline historis pada main yang menambahkan metadata pembayaran QRIS statis pada header transaksi. Transaksi historis tetap menggunakan metode CASH dan tidak memperoleh referensi/konfirmasi QRIS rekaan.

## Migration 5 → 6

- Menambahkan `costingUnitBasisSnapshot` nullable pada `transaction_items`.
- Merebuild tabel `operating_expenses` agar `description` nullable serta menambah `createdAtEpochMillis` dan `updatedAtEpochMillis` nullable.
- Mempertahankan seluruh nilai dan primary key expense lama. Timestamp audit lama tetap NULL.
- Mengonversi label lama untuk tujuh kategori yang dikenal ke key stabil: `SEWA`, `LISTRIK_AIR`, `GAJI`, `TRANSPORTASI`, `PEMASARAN`, `PEMELIHARAAN`, `LAINNYA`. Kategori lain tidak diubah.
- Menambah unit basis hanya pada checkout baru saat exact `lineCostRupiah` diketahui; baris historis dan HPP tidak diketahui tetap NULL.

## Migration 6 → 7

- Adds the issuer-signed same-store trust snapshot table.
- Adds durable per-peer/per-authority-epoch sequence cursors.
- Adds command inbox receipts with sender credential-serial binding and unique message ID, sequence, nonce and idempotency indexes.
- Does not modify or rebuild existing POS, sale, inventory, HPP, expense, payment or receipt tables.
- Inbox idempotency/result receipts are retained for 90 days; sequence cursors remain durable per authority epoch.

## Migration verification

Instrumentation tests exercise:
- Original v1 and historical intermediate-v1 database layouts through current Room v6.
- A v3 SQLite fixture through migrations 3→4→5→6, preserving legacy null HPP and unit-basis values.
- An exact v5 layout reconstructed from a Room-generated v6 database, opened through migration 5→6. This verifies retention of inventory carrying value, exact historical line HPP, expense category/description/amount/date/void state and NULL legacy audit times.

The original `main` baseline did not include a standalone v5 KSP JSON export. Phase 5 restored that authentic export from the exact pinned `main` source commit; the v5 and v6 KSP JSON files are now checked in on the Phase 5 branch. The migration test does not fabricate a Room identity hash. Post-commit Android CI and Room instrumentation remain the acceptance gate.

## Previous baseline evidence

The historical [POS and Room Instrumentation run #75](https://github.com/berkah-pos/btp/actions/runs/46083906878) passed the then-current v1→v4 baseline. It is not evidence for the new 5→6 migration. The branch's own Phase 2 CI run is the acceptance gate for these changes.
