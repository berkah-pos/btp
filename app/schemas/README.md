# Room schemas

Room schema JSON hasil ekspor KSP disimpan per versi database. Jangan menghapus schema versi lama karena file tersebut dipakai oleh pengujian migrasi.

## Current schemas

- Version 1: `id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase/1.json`.
  Schema v1 asli hasil KSP dikomit melalui commit [`be1797a`](https://github.com/berkah-pos/btp/commit/be1797ad5ff9eab6bca125d4fdb784589edb6647).
- Version 2: `id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase/2.json`.
- Version 3: `id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase/3.json`.
- Version 4: `id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase/4.json`.

Room database saat ini versi **4**. Schema v4 berisi saldo nilai persediaan, snapshot HPP dan alokasi diskon/pajak per item, ledger pembelian, biaya operasional, penyesuaian persediaan, serta retur penjualan. File schema v4 harus dihasilkan KSP dari source yang sama pada build/CI dan disimpan sebagai artefak versi; jangan membuat identity hash schema secara manual.

## Migration 1 → 2

Migrasi mempertahankan data transaksi dan menambahkan hanya kolom yang belum ada. Ini menangani schema v1 asli serta dua bentuk database v1 historis yang mengalami perubahan tabel tanpa kenaikan nomor versi:

- `transaction_items.productId` beserta index-nya.
- Lima kolom snapshot struk nullable pada `sales_transactions`.

Instrumentation test ada pada `app/src/androidTest/java/id/berkahtigaputeri/basicpos/data/local/BerkahPosDatabaseMigrationTest.kt` dan mencakup kedua bentuk database tersebut.

## Migration 2 → 3

Migrasi menambahkan barcode nullable pada produk dan unique index, tanpa mengubah baris produk lama.

## Migration 3 → 4

Migrasi mempertahankan semua produk, transaksi, dan item transaksi; menambahkan nilai persediaan serta snapshot HPP/diskon/pajak nullable; kemudian membuat tabel ledger pembelian, item pembelian, biaya operasional, penyesuaian persediaan, header retur, dan item retur. Stok lama tidak dinilai menggunakan harga jual; modal dan HPP historis tetap `null` sampai nilai modal yang benar ditetapkan.

Instrumentation menguji rantai v1 → v2 → v3 → v4 serta fixture database v3 yang benar-benar dibuka melalui `MIGRATION_3_4`.

## Verification status

- POS and Room Instrumentation Tests [run #75](https://github.com/berkah-pos/btp/actions/runs/46083906878) completed **success** on the API 36 GitHub-hosted emulator.
- JUnit XML confirms **5 tests, 0 failures, 0 errors, 0 skipped**; instrumentation exit code 0.
- `migratesOriginalKspVersionOneAndPreservesSalesAndReceiptItems` passed.
- `migratesHistoricalVersionOneWithProductIdAndReceiptSnapshotsAlreadyPresent` passed.
- `checkoutAggregatesDuplicateLinesAndKeepsHistoricalReceiptSnapshot` passed: duplicate lines became one receipt line, stock and totals were correct, and the old store identity remained on the receipt after profile update.
- `failedStockUpdateRollsBackEarlierDecrementsAndDoesNotCreateReceipt` passed: the second conditional update was forced to affect zero rows; the first stock decrement rolled back and no transaction was created.
- `concurrentCheckoutsCannotSellTheLastUnitTwice` passed: two concurrent requests for the final unit produced one receipt, one rejection, zero stock, and exactly one transaction.
- [JUnit report and emulator artifacts](https://github.com/berkah-pos/btp/actions/runs/46083906878/artifacts/15238442704).
- Migration tests retain both historical v1 layouts and now add a v3→v4 fixture.
- Additional repository finance tests cover purchase, exact HPP, partial return/restock, operating expenses, and legacy unknown-cost behavior.
- CI for this PR must be used as the release gate; historical run numbers above are baseline evidence only.

Jangan membuat ulang atau mengubah schema v1 secara manual. Gunakan fixture KSP asli yang sudah dikomit.

