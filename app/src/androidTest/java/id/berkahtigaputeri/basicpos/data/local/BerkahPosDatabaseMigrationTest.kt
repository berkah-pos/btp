package id.berkahtigaputeri.basicpos.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesTransactionEntity
import id.berkahtigaputeri.basicpos.data.local.entity.TransactionItemEntity
import id.berkahtigaputeri.basicpos.data.local.entity.OperatingExpenseEntity
import id.berkahtigaputeri.basicpos.data.multiterminal.InventoryAuthoritySyncRepository
import id.berkahtigaputeri.basicpos.data.multiterminal.AuthorityAppendDecision
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryLedgerEventEntity
import kotlinx.coroutines.runBlocking
import androidx.room.Room
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the real Room migration against SQLite databases with the historical v1 layouts.
 *
 * These tests deliberately create the old schema with SQL instead of MigrationTestHelper.
 * Room 2.8.x's schema-bundle deserializer can hit a Kotlin Serialization binary-linkage
 * AbstractMethodError in the instrumentation runtime before the migration is invoked.
 * Opening the fixture through Room still executes MIGRATION_1_2 and Room's own v2 schema
 * validation, without requiring schema-bundle JSON deserialization.
 */
@RunWith(AndroidJUnit4::class)
class BerkahPosDatabaseMigrationTest {

    @Test
    fun migratesOriginalKspVersionOneAndPreservesSalesAndReceiptItems() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = ORIGINAL_V1_DATABASE
        createLegacyDatabase(context, databaseName)

        val room = openMigratedDatabase(context, databaseName)
        try {
            val migrated = room.openHelper.writableDatabase

            assertEquals(13, migrated.version)
            assertTrue("Room v7 must create the durable trust snapshot table.", tableExists(migrated, "device_trust_snapshots"))
            assertTrue("Room v7 must create the durable command sequence table.", tableExists(migrated, "device_command_sequences"))
            assertTrue("Room v7 must create the durable command inbox table.", tableExists(migrated, "device_command_inbox"))
            assertTrue("Room v8 must create the immutable stock ledger.", tableExists(migrated, "inventory_ledger_events"))
            assertTrue("Room v9 must create the durable inventory outbox.", tableExists(migrated, "inventory_event_outbox"))
            assertTrue("Room v10 must create the authority sequence checkpoint.", tableExists(migrated, "inventory_authority_sequences"))
            assertTrue("Room v10 must create the replica canonical-event store.", tableExists(migrated, "inventory_authority_events"))
            assertTrue("Room v10 must create the replica sync cursor.", tableExists(migrated, "inventory_replica_sync_states"))
            assertTrue("Room v11 must create authority stock reservations.", tableExists(migrated, "stock_reservations"))
            assertTrue("Room v11 must create reservation line items.", tableExists(migrated, "stock_reservation_items"))
            assertTrue("Room v11 must create the replica reservation command queue.", tableExists(migrated, "stock_reservation_commands"))
            assertTrue("Room v12 must create replica stock projections.", tableExists(migrated, "inventory_replica_stock_projections"))
            assertTrue(
                "Room v12 projection must retain its authority scope and sequence.",
                setOf("merchantId", "storeId", "authorityDeviceId", "authorityEpoch", "productSyncId", "barcodeSnapshot", "isTombstoned", "lastAuthoritySequence")
                    .all { it in tableColumns(migrated, "inventory_replica_stock_projections") }
            )
            assertTrue(
                "Room v12 projection must index product sync identity.",
                "index_inventory_replica_stock_projections_productSyncId" in
                    indexNames(migrated, "inventory_replica_stock_projections")
            )
            assertTrue(
                "Room v12 projection must index its scoped authority sequence.",
                "index_inventory_replica_stock_projections_merchantId_storeId_authorityDeviceId_authorityEpoch_lastAuthoritySequence" in
                    indexNames(migrated, "inventory_replica_stock_projections")
            )
            assertTrue("Room v13 must create durable catalog change requests.", tableExists(migrated, "inventory_catalog_change_requests"))
            assertTrue(
                "Room v13 catalog requests must retain authority scope and stable product identity.",
                setOf("merchantId", "storeId", "authorityDeviceId", "authorityEpoch", "requestingDeviceId", "requestingInstallationId", "productSyncId", "operation", "requestSha256", "state")
                    .all { it in tableColumns(migrated, "inventory_catalog_change_requests") }
            )
            assertTrue(
                "Room v13 must enforce per-replica catalog request idempotency.",
                "index_inventory_catalog_change_requests_merchantId_storeId_requestingDeviceId_idempotencyKey" in
                    indexNames(migrated, "inventory_catalog_change_requests")
            )
            assertTrue(
                "Room v13 must index pending authority reviews.",
                "index_inventory_catalog_change_requests_merchantId_storeId_authorityDeviceId_authorityEpoch_state_createdAtEpochMillis" in
                    indexNames(migrated, "inventory_catalog_change_requests")
            )
            assertTrue(
                "Room v12 must replace the existing immutable-ledger insert trigger to allow only tombstone zero-delta events.",
                scalarText(
                    migrated,
                    "SELECT sql FROM sqlite_master WHERE type = 'trigger' AND name = 'inventory_ledger_events_validate_insert'"
                ).contains("PRODUCT_TOMBSTONE")
            )
            assertTrue(
                "Room v11 client queue must pin the original sender device and installation.",
                setOf("senderDeviceId", "senderInstallationId").all {
                    it in tableColumns(migrated, "stock_reservation_commands")
                }
            )
            assertTrue(
                "Room v11 must enforce per-sender reservation idempotency.",
                "index_stock_reservations_merchantId_storeId_senderDeviceId_idempotencyKey" in
                    indexNames(migrated, "stock_reservations")
            )
            assertTrue(
                "Room v11 must index reservation expiry for bounded active-reservation queries.",
                "index_stock_reservations_merchantId_storeId_authorityEpoch_state_expiresAtEpochSeconds" in
                    indexNames(migrated, "stock_reservations")
            )
            assertTrue("Room v10 must store an immutable request hash on ledger events.", "requestSha256" in tableColumns(migrated, "inventory_ledger_events"))
            assertTrue("Room v9 must preserve the original inventory request payload in the inbox.", "requestPayload" in tableColumns(migrated, "device_command_inbox"))
            assertTrue(
                "Room v8 must create stable product sync IDs.",
                "syncId" in tableColumns(migrated, "products")
            )
            assertTrue(
                "Room v8 must create stable category sync IDs.",
                "syncId" in tableColumns(migrated, "categories")
            )
            assertTrue(
                "Room v8 must prevent ledger event updates.",
                "inventory_ledger_events_immutable_update" in triggerNames(migrated)
            )
            assertTrue(
                "Room v8 must prevent ledger event deletion.",
                "inventory_ledger_events_immutable_delete" in triggerNames(migrated)
            )
            assertTrue(
                "Existing product receives a non-empty stable sync ID.",
                scalarText(migrated, "SELECT syncId FROM products WHERE id = 20").isNotBlank()
            )
            assertTrue(
                "Existing category receives a non-empty stable sync ID.",
                scalarText(migrated, "SELECT syncId FROM categories WHERE id = 10").isNotBlank()
            )
            assertEquals(
                "Historical stock is not backfilled into fabricated ledger events.",
                0L,
                scalarLong(migrated, "SELECT COUNT(*) FROM inventory_ledger_events")
            )
            assertTrue(
                "Room v7 must enforce unique per-peer sequence numbers.",
                "index_device_command_inbox_merchantId_storeId_senderDeviceId_recipientDeviceId_authorityEpoch_sequenceNumber" in
                    indexNames(migrated, "device_command_inbox")
            )

            val sale = migrated.query(
                "SELECT transactionNumber, totalRupiah, storeNameSnapshot " +
                    "FROM sales_transactions WHERE id = 30"
            )
            sale.use {
                assertTrue(it.moveToFirst())
                assertEquals("BTP-OLD-001", it.getString(0))
                assertEquals(25_000L, it.getLong(1))
                assertTrue(
                    "Original v1 has no store snapshot; migration must preserve that fact.",
                    it.isNull(2)
                )
            }

            val item = migrated.query(
                "SELECT productId, productNameSnapshot, skuSnapshot, quantity, lineTotalRupiah " +
                    "FROM transaction_items WHERE id = 40"
            )
            item.use {
                assertTrue(it.moveToFirst())
                assertTrue("Original v1 transaction items had no productId column.", it.isNull(0))
                assertEquals("Kopi", it.getString(1))
                assertEquals("KOPI-01", it.getString(2))
                assertEquals(2L, it.getLong(3))
                assertEquals(25_000L, it.getLong(4))
            }

            assertEquals(
                setOf(
                    "storeNameSnapshot",
                    "storeOwnerSnapshot",
                    "storeAddressSnapshot",
                    "storePhoneSnapshot",
                    "receiptFooterSnapshot"
                ),
                tableColumns(migrated, "sales_transactions").intersect(
                    setOf(
                        "storeNameSnapshot",
                        "storeOwnerSnapshot",
                        "storeAddressSnapshot",
                        "storePhoneSnapshot",
                        "receiptFooterSnapshot"
                    )
                )
            )
            assertTrue(
                "Migration must add productId to transaction_items.",
                "productId" in tableColumns(migrated, "transaction_items")
            )
            assertTrue(
                "Migration must create the index expected by the v2 Room schema.",
                "index_transaction_items_productId" in indexNames(migrated, "transaction_items")
            )
            assertTrue(
                "Migration 2→3 must add the nullable product barcode column.",
                "barcode" in tableColumns(migrated, "products")
            )
            assertTrue(
                "Migration 2→3 must create a unique barcode index.",
                "index_products_barcode" in indexNames(migrated, "products")
            )
            val barcode = migrated.query("SELECT barcode FROM products WHERE id = 20")
            barcode.use {
                assertTrue(it.moveToFirst())
                assertTrue("Existing products must migrate with a null barcode.", it.isNull(0))
            }

            assertTrue(
                "Migration 3→4 must add an exact inventory carrying-value column.",
                "inventoryValueRupiah" in tableColumns(migrated, "products")
            )
            assertTrue(
                "Legacy inventory value must remain unknown, never inferred from sales price.",
                migrated.query("SELECT inventoryValueRupiah FROM products WHERE id = 20").use {
                    it.moveToFirst() && it.isNull(0)
                }
            )
            assertTrue(
                "Legacy transaction item cost must remain unknown.",
                "lineCostRupiah" in tableColumns(migrated, "transaction_items")
            )
            assertTrue(
                "Migration 5→6 adds the explicit cost-unit basis column.",
                "costingUnitBasisSnapshot" in tableColumns(migrated, "transaction_items")
            )
            assertTrue(
                "Legacy line cost and basis must both remain unknown.",
                migrated.query(
                    "SELECT lineCostRupiah, costingUnitBasisSnapshot FROM transaction_items WHERE id = 40"
                ).use { cursor ->
                    cursor.moveToFirst() && cursor.isNull(0) && cursor.isNull(1)
                }
            )
            assertTrue(
                "Migration 5→6 adds nullable expense audit timestamps.",
                setOf("createdAtEpochMillis", "updatedAtEpochMillis")
                    .all { it in tableColumns(migrated, "operating_expenses") }
            )
            val descriptionIsNullable = migrated.query("PRAGMA table_info(operating_expenses)").use { cursor ->
                var nullable = false
                while (cursor.moveToNext()) {
                    if (cursor.getString(cursor.getColumnIndexOrThrow("name")) == "description") {
                        nullable = cursor.getInt(cursor.getColumnIndexOrThrow("notnull")) == 0
                    }
                }
                nullable
            }
            assertTrue("Expense description must be nullable.", descriptionIsNullable)
            assertTrue(
                "New purchase ledger table must be present after migration.",
                tableExists(migrated, "inventory_purchases")
            )
            assertTrue(
                "New expense ledger table must be present after migration.",
                tableExists(migrated, "operating_expenses")
            )
            assertTrue(
                "New sales return ledger table must be present after migration.",
                tableExists(migrated, "sales_returns")
            )
            assertEquals(0L, scalarLong(migrated, "SELECT COUNT(*) FROM inventory_purchases"))
            assertEquals(0L, scalarLong(migrated, "SELECT COUNT(*) FROM operating_expenses"))
        } finally {
            room.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun migratesHistoricalVersionOneWithProductIdAndReceiptSnapshotsAlreadyPresent() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = INTERMEDIATE_V1_DATABASE
        createLegacyDatabase(
            context = context,
            databaseName = databaseName,
            includeHistoricalProductId = true,
            includeHistoricalReceiptSnapshots = true
        )

        val room = openMigratedDatabase(context, databaseName)
        try {
            val migrated = room.openHelper.writableDatabase

            val sale = migrated.query(
                "SELECT storeNameSnapshot, storeOwnerSnapshot, storeAddressSnapshot, " +
                    "storePhoneSnapshot, receiptFooterSnapshot " +
                    "FROM sales_transactions WHERE id = 30"
            )
            sale.use {
                assertTrue(it.moveToFirst())
                assertEquals("Toko Snapshot Lama", it.getString(0))
                assertEquals("Pemilik Lama", it.getString(1))
                assertEquals("Alamat Lama", it.getString(2))
                assertEquals("081234567890", it.getString(3))
                assertEquals("Terima kasih", it.getString(4))
            }

            val item = migrated.query(
                "SELECT productId, productNameSnapshot, quantity, lineTotalRupiah " +
                    "FROM transaction_items WHERE id = 40"
            )
            item.use {
                assertTrue(it.moveToFirst())
                assertEquals(20L, it.getLong(0))
                assertEquals("Kopi", it.getString(1))
                assertEquals(2L, it.getLong(2))
                assertEquals(25_000L, it.getLong(3))
            }

            assertEquals(1L, scalarLong(migrated, "SELECT COUNT(*) FROM sales_transactions"))
            assertEquals(1L, scalarLong(migrated, "SELECT COUNT(*) FROM transaction_items"))
            assertEquals(
                1L,
                scalarLong(
                    migrated,
                    "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' " +
                        "AND name = 'index_transaction_items_productId'"
                )
            )
        } finally {
            room.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun migratesInstalledVersionSixDatabaseThroughThirteenWithoutChangingPosFinancialRows() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "room-installed-v6-to-v7.db"
        context.deleteDatabase(databaseName)

        // Seed current Room v13 business rows, then reconstruct the installed v6 schema
        // by removing every table/index/column introduced from v7 through v13 and restoring
        // the authentic v6 Room identity hash.
        val seed = Room.databaseBuilder(
            context,
            BerkahPosDatabase::class.java,
            databaseName
        ).allowMainThreadQueries().build()

        val productId: Long
        val saleId: Long
        try {
            val dao = seed.posDao()
            productId = dao.insertProductAndGetId(
                ProductEntity(
                    name = "Produk v6 terpasang",
                    sku = "V6-001",
                    priceRupiah = 12_500L,
                    stockQuantity = 9L,
                    updatedAtEpochMillis = 1_700_000_000_000L,
                    inventoryValueRupiah = 54_000L
                )
            )
            saleId = dao.insertTransaction(
                SalesTransactionEntity(
                    transactionNumber = "BTP-V6-TO-V7-0001",
                    createdAtEpochMillis = 1_700_000_100_000L,
                    subtotalRupiah = 25_000L,
                    discountRupiah = 2_500L,
                    taxRupiah = 0L,
                    totalRupiah = 22_500L,
                    paidRupiah = 25_000L,
                    changeRupiah = 2_500L,
                    paymentMethod = "CASH"
                )
            )
            dao.insertTransactionItems(
                listOf(
                    TransactionItemEntity(
                        transactionId = saleId,
                        productId = productId,
                        productNameSnapshot = "Produk v6 terpasang",
                        unitPriceRupiah = 12_500L,
                        quantity = 2L,
                        lineTotalRupiah = 25_000L,
                        lineCostRupiah = 9_000L,
                        unitCostRupiah = 4_500L,
                        costingUnitBasisSnapshot = "UNIT"
                    )
                )
            )
            dao.insertOperatingExpense(
                OperatingExpenseEntity(
                    category = "Listrik & Air",
                    description = "Pengeluaran versi enam",
                    amountRupiah = 3_500L,
                    incurredAtEpochMillis = 1_700_000_200_000L,
                    isVoided = false,
                    createdAtEpochMillis = 1_700_000_210_000L,
                    updatedAtEpochMillis = 1_700_000_210_000L
                )
            )
        } finally {
            seed.close()
        }

        val installedV6 = SQLiteDatabase.openDatabase(
            context.getDatabasePath(databaseName).absolutePath,
            null,
            SQLiteDatabase.OPEN_READWRITE
        )
        try {
            installedV6.beginTransaction()
            try {
                removeVersionSevenThroughThirteenSchemaAdditions(installedV6)
                installedV6.execSQL(
                    "UPDATE room_master_table SET identity_hash = '02f68a4418fcb2277ea0db9800353d04' WHERE id = 42"
                )
                installedV6.version = 6
                installedV6.setTransactionSuccessful()
            } finally {
                installedV6.endTransaction()
            }
        } finally {
            installedV6.close()
        }

        val migratedRoom = Room.databaseBuilder(
            context,
            BerkahPosDatabase::class.java,
            databaseName
        )
            .addMigrations(
                BerkahPosDatabase.MIGRATION_6_7,
                BerkahPosDatabase.MIGRATION_7_8,
                BerkahPosDatabase.MIGRATION_8_9,
                BerkahPosDatabase.MIGRATION_9_10,
                BerkahPosDatabase.MIGRATION_10_11,
                BerkahPosDatabase.MIGRATION_11_12,
                BerkahPosDatabase.MIGRATION_12_13,
            )
            .allowMainThreadQueries()
            .build()
        try {
            val migrated = migratedRoom.openHelper.writableDatabase
            assertEquals("Installed Room v6 must migrate through v13 without data loss.", 13, migrated.version)
            assertEquals(1L, scalarLong(
                migrated,
                "SELECT COUNT(*) FROM products WHERE id = $productId AND sku = 'V6-001'"
            ))
            assertEquals(54_000L, scalarLong(
                migrated,
                "SELECT inventoryValueRupiah FROM products WHERE id = $productId"
            ))
            assertEquals(1L, scalarLong(
                migrated,
                "SELECT COUNT(*) FROM sales_transactions WHERE id = $saleId " +
                    "AND transactionNumber = 'BTP-V6-TO-V7-0001' AND totalRupiah = 22500"
            ))
            assertEquals(1L, scalarLong(
                migrated,
                "SELECT COUNT(*) FROM transaction_items WHERE transactionId = $saleId " +
                    "AND productId = $productId AND lineCostRupiah = 9000"
            ))
            assertEquals(1L, scalarLong(
                migrated,
                "SELECT COUNT(*) FROM operating_expenses " +
                    "WHERE description = 'Pengeluaran versi enam' AND amountRupiah = 3500"
            ))
            assertTrue(tableExists(migrated, "device_trust_snapshots"))
            assertTrue(tableExists(migrated, "device_command_sequences"))
            assertTrue(tableExists(migrated, "device_command_inbox"))
            assertTrue(tableExists(migrated, "inventory_ledger_events"))
            assertTrue(
                "Replay receipts must preserve the sender credential serial alongside the device key fingerprint.",
                "senderCredentialSerial" in tableColumns(migrated, "device_command_inbox")
            )
            assertEquals(0L, scalarLong(migrated, "SELECT COUNT(*) FROM device_trust_snapshots"))
            assertEquals(0L, scalarLong(migrated, "SELECT COUNT(*) FROM device_command_sequences"))
            assertEquals(0L, scalarLong(migrated, "SELECT COUNT(*) FROM device_command_inbox"))
            assertEquals(
                "Existing Room v6 stock remains without invented historical movement events.",
                0L,
                scalarLong(migrated, "SELECT COUNT(*) FROM inventory_ledger_events")
            )

            val inboxIndexes = indexNames(migrated, "device_command_inbox")
            assertTrue(
                "The migration must create a unique sender/recipient/epoch/sequence index.",
                "index_device_command_inbox_merchantId_storeId_senderDeviceId_recipientDeviceId_authorityEpoch_sequenceNumber" in inboxIndexes
            )
            assertTrue(
                "The migration must create a unique sender/idempotency index.",
                "index_device_command_inbox_merchantId_storeId_senderDeviceId_idempotencyKey" in inboxIndexes
            )
            assertTrue(
                "The migration must create a unique sender/nonce index.",
                "index_device_command_inbox_merchantId_storeId_senderDeviceId_nonce" in inboxIndexes
            )
            assertTrue(
                "The durable peer sequence cursor lookup index must exist.",
                "index_device_command_sequences_merchantId_storeId_peerDeviceId" in
                    indexNames(migrated, "device_command_sequences")
            )
            assertTrue(
                "Inbox retention must use the trusted server expiry index rather than the local audit clock.",
                "index_device_command_inbox_expiresAtEpochSeconds" in indexNames(migrated, "device_command_inbox")
            )
        } finally {
            migratedRoom.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun migrationTenBackfillsExistingAuthorityHighWaterWithoutUpdatingImmutableLedger() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "room-v9-authority-sequence-backfill.db"
        val room = Room.databaseBuilder(context, BerkahPosDatabase::class.java, databaseName)
            .addCallback(BerkahPosDatabase.INVENTORY_LEDGER_IMMUTABILITY_CALLBACK)
            .addMigrations(
                BerkahPosDatabase.MIGRATION_1_2,
                BerkahPosDatabase.MIGRATION_2_3,
                BerkahPosDatabase.MIGRATION_3_4,
                BerkahPosDatabase.MIGRATION_4_5,
                BerkahPosDatabase.MIGRATION_5_6,
                BerkahPosDatabase.MIGRATION_6_7,
                BerkahPosDatabase.MIGRATION_7_8,
                BerkahPosDatabase.MIGRATION_8_9,
                BerkahPosDatabase.MIGRATION_9_10
            )
            .allowMainThreadQueries()
            .build()
        try {
            val supportDb = room.openHelper.writableDatabase
            val row = InventoryLedgerEventEntity(
                eventId = "event-migration-backfill-001",
                merchantId = "merchant-0001",
                storeId = "store-000001",
                productSyncId = "product-sync-000001",
                productNameSnapshot = "Kopi",
                skuSnapshot = "KOPI-01",
                movementType = "MANUAL_ADJUSTMENT",
                quantityDelta = -1L,
                resultingStockQuantity = 4L,
                originatingDeviceId = "authority-00001",
                authorityDeviceId = "authority-00001",
                authorityEpoch = 7L,
                authoritySequence = 12L,
                idempotencyKey = "inventory-event:migration-backfill-001",
                occurredAtEpochMillis = 900L,
                recordedAtEpochMillis = 1_000L
            )
            supportDb.execSQL(
                """INSERT INTO inventory_ledger_events(
                    eventId, merchantId, storeId, productSyncId, productNameSnapshot, skuSnapshot,
                    movementType, quantityDelta, resultingStockQuantity, originatingDeviceId,
                    authorityDeviceId, authorityEpoch, authoritySequence, idempotencyKey,
                    occurredAtEpochMillis, recordedAtEpochMillis, requestSha256, resultCode, resultPayload
                ) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, '', 'LEGACY_EVENT_COMMITTED', '')""",
                arrayOf<Any?>(
                    row.eventId, row.merchantId, row.storeId, row.productSyncId, row.productNameSnapshot,
                    row.skuSnapshot, row.movementType, row.quantityDelta, row.resultingStockQuantity,
                    row.originatingDeviceId, row.authorityDeviceId, row.authorityEpoch,
                    row.authoritySequence, row.idempotencyKey, row.occurredAtEpochMillis, row.recordedAtEpochMillis
                )
            )
            val immutableTriggerCountBefore = scalarLong(
                supportDb,
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name = 'inventory_ledger_events_immutable_update'"
            )
            assertEquals(1L, immutableTriggerCountBefore)

            // Execute the actual Room migration's idempotent checkpoint backfill while
            // the immutable-update trigger remains installed. The migration must not rewrite
            // this existing historical ledger row.
            BerkahPosDatabase.MIGRATION_9_10.migrate(supportDb)
            assertEquals(
                12L,
                scalarLong(
                    supportDb,
                    "SELECT lastSequence FROM inventory_authority_sequences WHERE merchantId = 'merchant-0001' AND storeId = 'store-000001' AND authorityDeviceId = 'authority-00001' AND authorityEpoch = 7"
                )
            )
            assertEquals(
                1L,
                scalarLong(
                    supportDb,
                    "SELECT COUNT(*) FROM inventory_ledger_events WHERE eventId = 'event-migration-backfill-001' AND authoritySequence = 12"
                )
            )

            val duplicate = runBlocking {
                val repository = InventoryAuthoritySyncRepository(room)
                room.withTransaction {
                    repository.appendAuthorityEventWithinTransaction(row.copy(authoritySequence = null))
                }
            }
            assertEquals(AuthorityAppendDecision.DUPLICATE, duplicate.decision)
            assertEquals(12L, duplicate.event.authoritySequence!!)
        } finally {
            room.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun migratesRealVersionThreeDatabaseThroughThirteenAndPreservesExistingSales() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "room-real-v3-to-v6.db"
        createLegacyDatabase(
            context = context,
            databaseName = databaseName,
            includeHistoricalProductId = true,
            includeHistoricalReceiptSnapshots = true
        )

        // Bring the authentic historical v1 fixture to the exact v3 layout, then stamp the
        // exported v3 Room identity hash. The current Room v13 database must execute 3→13.
        val versionThree = context.openOrCreateDatabase(databaseName, Context.MODE_PRIVATE, null)
        try {
            versionThree.execSQL("ALTER TABLE products ADD COLUMN barcode TEXT")
            versionThree.execSQL("CREATE UNIQUE INDEX index_products_barcode ON products(barcode)")
            versionThree.execSQL(
                "UPDATE room_master_table SET identity_hash = '2134176e6ea200ef62f0cbb3fb37f022' WHERE id = 42"
            )
            versionThree.version = 3
        } finally {
            versionThree.close()
        }

        val room = Room.databaseBuilder(context, BerkahPosDatabase::class.java, databaseName)
            .addMigrations(
                BerkahPosDatabase.MIGRATION_3_4,
                BerkahPosDatabase.MIGRATION_4_5,
                BerkahPosDatabase.MIGRATION_5_6,
                BerkahPosDatabase.MIGRATION_6_7,
                BerkahPosDatabase.MIGRATION_7_8,
                BerkahPosDatabase.MIGRATION_8_9,
                BerkahPosDatabase.MIGRATION_9_10,
                BerkahPosDatabase.MIGRATION_10_11,
                BerkahPosDatabase.MIGRATION_11_12,
                BerkahPosDatabase.MIGRATION_12_13,
            )
            .allowMainThreadQueries()
            .build()
        try {
            val migrated = room.openHelper.writableDatabase
            assertEquals(13, migrated.version)
            assertEquals(1L, scalarLong(migrated, "SELECT COUNT(*) FROM sales_transactions"))
            assertEquals(1L, scalarLong(migrated, "SELECT COUNT(*) FROM transaction_items"))
            assertEquals(25_000L, scalarLong(
                migrated,
                "SELECT lineTotalRupiah FROM transaction_items WHERE id = 40"
            ))
            assertTrue(
                "Legacy stock value must remain unknown after v3→v6.",
                migrated.query("SELECT inventoryValueRupiah FROM products WHERE id = 20").use {
                    it.moveToFirst() && it.isNull(0)
                }
            )
            assertTrue(
                "Legacy HPP and its unit basis must remain unknown after migration.",
                migrated.query(
                    "SELECT lineCostRupiah, costingUnitBasisSnapshot FROM transaction_items WHERE id = 40"
                ).use { cursor ->
                    cursor.moveToFirst() && cursor.isNull(0) && cursor.isNull(1)
                }
            )
            assertEquals(
                "CASH",
                migrated.query("SELECT paymentMethod FROM sales_transactions WHERE id = 30").use {
                    assertTrue(it.moveToFirst())
                    it.getString(0)
                }
            )
            assertTrue(
                "Historical transactions must not acquire a payment reference.",
                migrated.query("SELECT paymentReference FROM sales_transactions WHERE id = 30").use {
                    it.moveToFirst() && it.isNull(0)
                }
            )
            assertTrue(
                "Historical transactions must not acquire a QRIS confirmation timestamp.",
                migrated.query("SELECT paymentConfirmedAtEpochMillis FROM sales_transactions WHERE id = 30").use {
                    it.moveToFirst() && it.isNull(0)
                }
            )
            assertTrue(tableExists(migrated, "inventory_purchases"))
            assertTrue(tableExists(migrated, "inventory_purchase_items"))
            assertTrue(tableExists(migrated, "operating_expenses"))
            assertTrue(tableExists(migrated, "inventory_adjustments"))
            assertTrue(tableExists(migrated, "sales_returns"))
            assertTrue(tableExists(migrated, "sales_return_items"))
            assertEquals(1L, scalarLong(
                migrated,
                "SELECT COUNT(*) FROM sqlite_master WHERE type='index' " +
                    "AND name='index_sales_return_items_sourceTransactionItemId'"
            ))
        } finally {
            room.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun migratesRealV5ShapeAndPreservesFinancialRowsWithoutInventingLegacyAuditDates() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "room-v5-profit-migration.db"
        context.deleteDatabase(databaseName)

        val seed = Room.databaseBuilder(context, BerkahPosDatabase::class.java, databaseName)
            .allowMainThreadQueries()
            .build()
        val saleId: Long
        val productId: Long
        try {
            val dao = seed.posDao()
            productId = dao.insertProductAndGetId(
                ProductEntity(
                    name = "Produk V5",
                    sku = "V5-001",
                    priceRupiah = 1_000L,
                    stockQuantity = 4L,
                    updatedAtEpochMillis = 100L,
                    inventoryValueRupiah = 4_000L
                )
            )
            saleId = dao.insertTransaction(
                SalesTransactionEntity(
                    transactionNumber = "BTP-V5-0001",
                    createdAtEpochMillis = 200L,
                    subtotalRupiah = 1_000L,
                    discountRupiah = 0L,
                    taxRupiah = 0L,
                    totalRupiah = 1_000L,
                    paidRupiah = 1_000L,
                    changeRupiah = 0L
                )
            )
            dao.insertTransactionItems(
                listOf(
                    TransactionItemEntity(
                        transactionId = saleId,
                        productId = productId,
                        productNameSnapshot = "Produk V5",
                        unitPriceRupiah = 500L,
                        quantity = 2L,
                        lineTotalRupiah = 1_000L,
                        lineCostRupiah = 600L,
                        unitCostRupiah = 300L
                    )
                )
            )
            dao.insertOperatingExpense(
                OperatingExpenseEntity(
                    category = "Listrik & Air",
                    description = "Tagihan utilitas lama",
                    amountRupiah = 700L,
                    incurredAtEpochMillis = 300L,
                    isVoided = false,
                    createdAtEpochMillis = 250L,
                    updatedAtEpochMillis = 250L
                )
            )
        } finally {
            seed.close()
        }

        // Reconstruct the exact v5 shape from the Room-generated v13 seed: remove the
        // v6 additions first, then the schema objects introduced from v7 through v13.
        val legacy = SQLiteDatabase.openDatabase(
            context.getDatabasePath(databaseName).absolutePath,
            null,
            SQLiteDatabase.OPEN_READWRITE
        )
        try {
            legacy.beginTransaction()
            try {
                legacy.execSQL("ALTER TABLE transaction_items DROP COLUMN costingUnitBasisSnapshot")
                legacy.execSQL("""
                    CREATE TABLE operating_expenses_v5 (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        category TEXT NOT NULL,
                        description TEXT NOT NULL,
                        amountRupiah INTEGER NOT NULL,
                        incurredAtEpochMillis INTEGER NOT NULL,
                        isVoided INTEGER NOT NULL
                    )
                """.trimIndent())
                legacy.execSQL("""
                    INSERT INTO operating_expenses_v5 (
                        id, category, description, amountRupiah, incurredAtEpochMillis, isVoided
                    )
                    SELECT id, category, description, amountRupiah, incurredAtEpochMillis, isVoided
                    FROM operating_expenses
                """.trimIndent())
                legacy.execSQL("DROP TABLE operating_expenses")
                legacy.execSQL("ALTER TABLE operating_expenses_v5 RENAME TO operating_expenses")
                legacy.execSQL(
                    "CREATE INDEX index_operating_expenses_incurredAtEpochMillis " +
                        "ON operating_expenses(incurredAtEpochMillis)"
                )
                legacy.execSQL(
                    "CREATE INDEX index_operating_expenses_category ON operating_expenses(category)"
                )
                removeVersionSevenThroughThirteenSchemaAdditions(legacy)
                legacy.execSQL("DROP TABLE room_master_table")
                legacy.version = 5
                legacy.setTransactionSuccessful()
            } finally {
                legacy.endTransaction()
            }
        } finally {
            legacy.close()
        }

        val migratedRoom = Room.databaseBuilder(context, BerkahPosDatabase::class.java, databaseName)
            .addMigrations(
                BerkahPosDatabase.MIGRATION_5_6,
                BerkahPosDatabase.MIGRATION_6_7,
                BerkahPosDatabase.MIGRATION_7_8,
                BerkahPosDatabase.MIGRATION_8_9,
                BerkahPosDatabase.MIGRATION_9_10,
                BerkahPosDatabase.MIGRATION_10_11,
                BerkahPosDatabase.MIGRATION_11_12,
                BerkahPosDatabase.MIGRATION_12_13,
            )
            .allowMainThreadQueries()
            .build()
        try {
            val migrated = migratedRoom.openHelper.writableDatabase
            assertEquals(13, migrated.version)
            val dao = migratedRoom.posDao()
            val retainedProduct = dao.getProductById(productId)
            assertEquals(4_000L, retainedProduct?.inventoryValueRupiah)

            val retainedLine = dao.getTransactionItems(saleId).single()
            assertEquals(600L, retainedLine.lineCostRupiah)
            assertEquals(null, retainedLine.costingUnitBasisSnapshot)

            val retainedExpense = dao.getAllOperatingExpensesForBackup().single()
            assertEquals("LISTRIK_AIR", retainedExpense.category)
            assertEquals("Tagihan utilitas lama", retainedExpense.description)
            assertEquals(700L, retainedExpense.amountRupiah)
            assertEquals(300L, retainedExpense.incurredAtEpochMillis)
            assertEquals(null, retainedExpense.createdAtEpochMillis)
            assertEquals(null, retainedExpense.updatedAtEpochMillis)
        } finally {
            migratedRoom.close()
            context.deleteDatabase(databaseName)
        }
    }

    /**
     * Removes Room v7-v13 objects from a current v13 seed when reconstructing a v5/v6 fixture.
     * Version-specific v6 columns stay intact; the v5 fixture removes its v6 columns separately.
     */
    private fun removeVersionSevenThroughThirteenSchemaAdditions(database: SQLiteDatabase) {
        listOf(
            "inventory_catalog_change_requests",
            "inventory_replica_stock_projections",
            "stock_reservation_commands",
            "stock_reservation_items",
            "stock_reservations",
            "inventory_replica_sync_states",
            "inventory_authority_events",
            "inventory_authority_sequences",
            "inventory_event_outbox",
            "inventory_ledger_events",
            "device_command_inbox",
            "device_command_sequences",
            "device_trust_snapshots",
        ).forEach { table ->
            database.execSQL("DROP TABLE IF EXISTS `$table`")
        }
        database.execSQL("DROP INDEX IF EXISTS index_products_syncId")
        database.execSQL("DROP INDEX IF EXISTS index_categories_syncId")
        database.execSQL("ALTER TABLE products DROP COLUMN syncId")
        database.execSQL("ALTER TABLE categories DROP COLUMN syncId")
    }

    private fun openMigratedDatabase(context: Context, databaseName: String): BerkahPosDatabase =
        Room.databaseBuilder(context, BerkahPosDatabase::class.java, databaseName)
            .addMigrations(
                BerkahPosDatabase.MIGRATION_1_2,
                BerkahPosDatabase.MIGRATION_2_3,
                BerkahPosDatabase.MIGRATION_3_4,
                BerkahPosDatabase.MIGRATION_4_5,
                BerkahPosDatabase.MIGRATION_5_6,
                BerkahPosDatabase.MIGRATION_6_7,
                BerkahPosDatabase.MIGRATION_7_8,
                BerkahPosDatabase.MIGRATION_8_9,
                BerkahPosDatabase.MIGRATION_9_10,
                BerkahPosDatabase.MIGRATION_10_11,
                BerkahPosDatabase.MIGRATION_11_12,
                BerkahPosDatabase.MIGRATION_12_13,
            )
            .allowMainThreadQueries()
            .build()

    /**
     * Creates the original v1 KSP schema from app/schemas/.../1.json, then optionally applies
     * the two unversioned historical ALTER TABLE changes found in repository history.
     */
    private fun createLegacyDatabase(
        context: Context,
        databaseName: String,
        includeHistoricalProductId: Boolean = false,
        includeHistoricalReceiptSnapshots: Boolean = false
    ) {
        context.deleteDatabase(databaseName)
        val database = context.openOrCreateDatabase(databaseName, Context.MODE_PRIVATE, null)
        try {
            database.execSQL("PRAGMA foreign_keys = ON")

            database.execSQL(
                "CREATE TABLE store_profile (" +
                    "id INTEGER NOT NULL, storeName TEXT NOT NULL, ownerName TEXT, " +
                    "address TEXT, phoneNumber TEXT, receiptFooter TEXT, " +
                    "updatedAtEpochMillis INTEGER NOT NULL, PRIMARY KEY(id))"
            )
            database.execSQL(
                "CREATE TABLE categories (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, " +
                    "createdAtEpochMillis INTEGER NOT NULL)"
            )
            database.execSQL(
                "CREATE UNIQUE INDEX index_categories_name ON categories(name)"
            )
            database.execSQL(
                "CREATE TABLE products (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, " +
                    "sku TEXT, priceRupiah INTEGER NOT NULL, stockQuantity INTEGER NOT NULL, " +
                    "categoryId INTEGER, updatedAtEpochMillis INTEGER NOT NULL, " +
                    "FOREIGN KEY(categoryId) REFERENCES categories(id) " +
                    "ON UPDATE NO ACTION ON DELETE SET NULL)"
            )
            database.execSQL("CREATE INDEX index_products_categoryId ON products(categoryId)")
            database.execSQL("CREATE UNIQUE INDEX index_products_sku ON products(sku)")
            database.execSQL(
                "CREATE TABLE sales_transactions (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "transactionNumber TEXT NOT NULL, createdAtEpochMillis INTEGER NOT NULL, " +
                    "subtotalRupiah INTEGER NOT NULL, discountRupiah INTEGER NOT NULL, " +
                    "taxRupiah INTEGER NOT NULL, totalRupiah INTEGER NOT NULL, " +
                    "paidRupiah INTEGER NOT NULL, changeRupiah INTEGER NOT NULL)"
            )
            database.execSQL(
                "CREATE UNIQUE INDEX index_sales_transactions_transactionNumber " +
                    "ON sales_transactions(transactionNumber)"
            )
            database.execSQL(
                "CREATE INDEX index_sales_transactions_createdAtEpochMillis " +
                    "ON sales_transactions(createdAtEpochMillis)"
            )
            database.execSQL(
                "CREATE TABLE transaction_items (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, transactionId INTEGER NOT NULL, " +
                    "productNameSnapshot TEXT NOT NULL, skuSnapshot TEXT, " +
                    "unitPriceRupiah INTEGER NOT NULL, quantity INTEGER NOT NULL, " +
                    "lineTotalRupiah INTEGER NOT NULL, " +
                    "FOREIGN KEY(transactionId) REFERENCES sales_transactions(id) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE)"
            )
            database.execSQL(
                "CREATE INDEX index_transaction_items_transactionId " +
                    "ON transaction_items(transactionId)"
            )

            database.execSQL(
                "CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)"
            )
            database.execSQL(
                "INSERT OR REPLACE INTO room_master_table (id, identity_hash) " +
                    "VALUES(42, 'c8e40701ea050d4313b70f425aa63fc9')"
            )

            insertLegacyBusinessData(database)

            if (includeHistoricalProductId) {
                // Historical commit 387603c added productId and its index without a version bump.
                database.execSQL("ALTER TABLE transaction_items ADD COLUMN productId INTEGER")
                database.execSQL(
                    "CREATE INDEX index_transaction_items_productId " +
                        "ON transaction_items(productId)"
                )
                database.execSQL(
                    "UPDATE transaction_items SET productId = 20 WHERE id = 40"
                )
            }

            if (includeHistoricalReceiptSnapshots) {
                // Historical commit 67f46d3 added these nullable columns, also at version 1.
                database.execSQL(
                    "ALTER TABLE sales_transactions ADD COLUMN storeNameSnapshot TEXT"
                )
                database.execSQL(
                    "ALTER TABLE sales_transactions ADD COLUMN storeOwnerSnapshot TEXT"
                )
                database.execSQL(
                    "ALTER TABLE sales_transactions ADD COLUMN storeAddressSnapshot TEXT"
                )
                database.execSQL(
                    "ALTER TABLE sales_transactions ADD COLUMN storePhoneSnapshot TEXT"
                )
                database.execSQL(
                    "ALTER TABLE sales_transactions ADD COLUMN receiptFooterSnapshot TEXT"
                )
                database.execSQL(
                    "UPDATE sales_transactions SET storeNameSnapshot = 'Toko Snapshot Lama', " +
                        "storeOwnerSnapshot = 'Pemilik Lama', storeAddressSnapshot = 'Alamat Lama', " +
                        "storePhoneSnapshot = '081234567890', receiptFooterSnapshot = 'Terima kasih' " +
                        "WHERE id = 30"
                )
            }

            database.version = 1
        } finally {
            database.close()
        }
    }

    private fun insertLegacyBusinessData(database: SQLiteDatabase) {
        database.execSQL(
            "INSERT INTO store_profile " +
                "(id, storeName, updatedAtEpochMillis) VALUES (1, 'Toko Lama', 100)"
        )
        database.execSQL(
            "INSERT INTO categories (id, name, createdAtEpochMillis) " +
                "VALUES (10, 'Minuman', 100)"
        )
        database.execSQL(
            "INSERT INTO products " +
                "(id, name, sku, priceRupiah, stockQuantity, categoryId, updatedAtEpochMillis) " +
                "VALUES (20, 'Kopi', 'KOPI-01', 12500, 8, 10, 100)"
        )
        database.execSQL(
            "INSERT INTO sales_transactions " +
                "(id, transactionNumber, createdAtEpochMillis, subtotalRupiah, discountRupiah, " +
                "taxRupiah, totalRupiah, paidRupiah, changeRupiah) " +
                "VALUES (30, 'BTP-OLD-001', 200, 25000, 0, 0, 25000, 30000, 5000)"
        )
        database.execSQL(
            "INSERT INTO transaction_items " +
                "(id, transactionId, productNameSnapshot, skuSnapshot, unitPriceRupiah, " +
                "quantity, lineTotalRupiah) " +
                "VALUES (40, 30, 'Kopi', 'KOPI-01', 12500, 2, 25000)"
        )
    }

    private fun tableExists(
        database: SupportSQLiteDatabase,
        tableName: String
    ): Boolean = database.query(
        "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = '$tableName'"
    ).use { cursor ->
        cursor.moveToFirst() && cursor.getLong(0) == 1L
    }

    private fun tableColumns(
        database: SupportSQLiteDatabase,
        tableName: String
    ): Set<String> = database.query("PRAGMA table_info(`$tableName`)").use { cursor ->
        buildSet {
            val columnIndex = cursor.getColumnIndexOrThrow("name")
            while (cursor.moveToNext()) add(cursor.getString(columnIndex))
        }
    }

    private fun triggerNames(database: SupportSQLiteDatabase): Set<String> =
        database.query("SELECT name FROM sqlite_master WHERE type = 'trigger'").use { cursor ->
            buildSet {
                while (cursor.moveToNext()) add(cursor.getString(0))
            }
        }

    private fun scalarText(database: SupportSQLiteDatabase, sql: String): String =
        database.query(sql).use { cursor ->
            assertTrue(cursor.moveToFirst())
            cursor.getString(0)
        }

    private fun indexNames(
        database: SupportSQLiteDatabase,
        tableName: String
    ): Set<String> = database.query("PRAGMA index_list(`$tableName`)").use { cursor ->
        buildSet {
            val nameIndex = cursor.getColumnIndexOrThrow("name")
            while (cursor.moveToNext()) add(cursor.getString(nameIndex))
        }
    }

    private fun scalarLong(
        database: SupportSQLiteDatabase,
        sql: String
    ): Long = database.query(sql).use { cursor ->
        assertTrue(cursor.moveToFirst())
        cursor.getLong(0)
    }

    private companion object {
        const val ORIGINAL_V1_DATABASE = "room-original-v1.db"
        const val INTERMEDIATE_V1_DATABASE = "room-intermediate-v1.db"
    }
}
