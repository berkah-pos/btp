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
- Version 8: Room v8 source schema for the Prompt 16 inventory ledger. Authentic KSP export remains pending; do not hand-author an identity hash or schema JSON.
- Version 9: authentic KSP export for the Prompt 17 transactional outbox/inbox schema is **pending**. The Prompt 17 CI schema job did not validate its artifact as Room v9; do not hand-author schema JSON or an identity hash.
- Version 10: authentic KSP export for Prompt 18 authority sequence/idempotency state is pending the Prompt 18 Android CI artifact. Do not hand-author schema JSON or identity hashes.
- Version 11: `id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase/11.json` — authentic KSP export from the Prompt 19 reservation CI artifact; verified by artifact provenance, SHA-256, Room version, entity inventory, reservation fields and indexes.
- Version 12: authentic intermediate KSP export for Prompt 20 replica stock projections is not yet materialized; do not hand-author schema JSON or identity hashes.
- Version 13: `id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase/13.json` — authentic KSP export from the Prompt 20 replica projection CI artifact; verified by artifact provenance, SHA-256, Room version, entity inventory, projection fields and indexes.

The previously missing v5 export has now been restored without hand-authoring an identity hash. Both v5 and v6 schemas were extracted from provenance-checked CI artifacts, verified against SHA-256 and Room contracts, and committed to the Phase 5 branch.

Room runtime is now version **13**. Migration 10→11 adds authority-local reservation headers/items and the replica's durable COMMIT/CANCEL queue. Migration 11→12 adds an authority-scoped, epoch-scoped replica stock projection with SKU/barcode snapshots, explicit tombstones, last-applied sequence and authority timestamp; signed snapshots update only shared product identity while preserving replica-local price, stock and carrying value. Migration 12→13 adds durable replica-originated product catalog approval requests with authority/store/epoch/device scope, request hash, review state and unique idempotency index. The 90-second bearer token is kept only in each app's private Room database for saga retries; no reservation, token, or operational stock data is sent to the website or cloud. Migration 8→9 adds a durable per-recipient inventory-event outbox, persisted retry/lease/ACK state, and a bounded original request payload on the durable inbox. Replica movements are appended to the outbox in the same Room transaction as the stock and immutable ledger write. Delivery is foreground-only over the existing same-Wi-Fi mutually authenticated TLS transport; no operational event is sent to the website or cloud. Migration 5→6 adds nullable `transaction_items.costingUnitBasisSnapshot`, makes operating-expense description nullable, and adds nullable creation/update audit timestamps. Existing expense rows retain their IDs, category, description, amount, expense date and void state; their new audit timestamps remain NULL because historical creation/update times were never stored. Known legacy category labels are normalized to the stable storage keys; unknown category strings remain untouched.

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

## Migration 7 → 8

- Adds stable cross-terminal sync IDs to products and categories. Local Room row IDs are never used as cross-device identities.
- Adds the append-only inventory ledger table with immutable update/delete triggers, event/idempotency uniqueness, and product history indexes.
- Existing stock is not backfilled into fabricated historical movements; device enrollment establishes an explicit opening snapshot.
- Existing POS, transactions, receipt snapshots, HPP, finance records and device trust/replay data remain intact.

## Migration 8 → 9

- Adds a per-recipient inventory event outbox with persistent attempt count, delivery lease, retry time, acknowledgement result and bounded inventory-only payload.
- Adds the original bounded request payload to the durable inbox so authority-side event receipts survive process restart.
- Keeps message ID, sequence, nonce, idempotency key and payload stable across retries; only the short-lived envelope expiry is refreshed after a prolonged outage.
- Does not upload operational inventory events to the website or cloud.

## Migration 9 → 10

- Adds one durable per-merchant/store/authority-epoch sequence checkpoint, with the designated authority device pinned to that row. Existing non-null ledger sequences seed the checkpoint with their maximum value; sequences are never reconstructed from timestamps.
- Adds immutable request SHA-256 and stored outcome fields to the ledger. Existing immutable rows retain their original contents; legacy fingerprints are derived in memory when needed and are never backfilled through an UPDATE.
- Adds an append-only replica-side authority-event store and an epoch-scoped catch-up cursor.
- Adds bounded same-Wi-Fi catch-up pages containing authority epoch, after-sequence, high-water sequence, immutable event hashes and a SHA-256 checksum.
- Adds a scoped replica-local stock projection. Signed snapshots establish its baseline; contiguous authority ledger pages update quantity and last-applied sequence in the same Room transaction as the catch-up cursor. Local product stock, price and carrying value remain unchanged. The authority signs the canonical page bytes with its enrolled Android Keystore key; the replica verifies the signature/checksum and commits the page plus cursor atomically.
- Adds a signed stock-only snapshot cutover with authority epoch, sequence high-water mark and checksum. The replica stores the snapshot as a staging anchor without mutating its product table; Prompt 20 consumes it when applying the read-only stock projection.
- A sequence gap, epoch mismatch, checksum/signature failure or conflicting duplicate is rejected without advancing the cursor. Catch-up is bounded to 50 events per page and five pages per foreground session.
- Does not mutate replica product stock, implement reservation/commit, or send operational data to the website/cloud; those remain later OCDE stages.

## Migration verification

Instrumentation tests exercise:
- Original v1 and historical intermediate-v1 database layouts through current Room v10.
- A v3 SQLite fixture through migrations 3→4→5→6→7→8→9→10, preserving legacy null HPP and unit-basis values.
- An exact v5 layout reconstructed from a Room-generated v6 database, opened through migration 5→6. This verifies retention of inventory carrying value, exact historical line HPP, expense category/description/amount/date/void state and NULL legacy audit times.

The original `main` baseline did not include a standalone v5 KSP JSON export. Phase 5 restored that authentic export from the exact pinned `main` source commit; the v5 and v6 KSP JSON files are now checked in on the Phase 5 branch. The migration test does not fabricate a Room identity hash. Post-commit Android CI and Room instrumentation remain the acceptance gate.

## Previous baseline evidence

The historical [POS and Room Instrumentation run #75](https://github.com/berkah-pos/btp/actions/runs/46083906878) passed the then-current v1→v4 baseline. It is not evidence for the new 5→6 migration. The branch's own Phase 2 CI run is the acceptance gate for these changes.
