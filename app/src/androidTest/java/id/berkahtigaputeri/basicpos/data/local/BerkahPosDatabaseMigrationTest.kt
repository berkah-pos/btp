package id.berkahtigaputeri.basicpos.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesTransactionEntity
import id.berkahtigaputeri.basicpos.data.local.entity.TransactionItemEntity
import id.berkahtigaputeri.basicpos.data.local.entity.OperatingExpenseEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisReconciliationEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisStatementBatchEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisStatementEntryEntity
import kotlinx.coroutines.runBlocking
import androidx.room.Room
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
    fun migratesRealVersionThreeDatabaseToSevenAndPreservesExistingSales() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "room-real-v3-to-v6.db"
        createLegacyDatabase(
            context = context,
            databaseName = databaseName,
            includeHistoricalProductId = true,
            includeHistoricalReceiptSnapshots = true
        )

        // Bring the authentic historical v1 fixture to the exact v3 layout, then stamp the
        // exported v3 Room identity hash. Opening the v6 Room database executes 3→4→5→6.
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
                BerkahPosDatabase.MIGRATION_7_8
            )
            .allowMainThreadQueries()
            .build()
        try {
            val migrated = room.openHelper.writableDatabase
            assertEquals(8, migrated.version)
            assertEquals(1L, scalarLong(migrated, "SELECT COUNT(*) FROM sales_transactions"))
            assertEquals(1L, scalarLong(migrated, "SELECT COUNT(*) FROM transaction_items"))
            assertEquals(25_000L, scalarLong(
                migrated,
                "SELECT lineTotalRupiah FROM transaction_items WHERE id = 40"
            ))
            assertTrue(
                "Legacy stock value must remain unknown after v3→v8.",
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
            assertEquals(
                1L,
                scalarLong(
                    migrated,
                    "SELECT COUNT(*) FROM inventory_adjustments " +
                        "WHERE productId = 20 AND adjustmentType = 'OPENING' AND quantity = 8"
                )
            )
            assertTrue(
                "The legacy opening movement must preserve an unknown HPP value.",
                migrated.query(
                    "SELECT previousInventoryValueRupiah, nextInventoryValueRupiah " +
                        "FROM inventory_adjustments WHERE productId = 20 AND adjustmentType = 'OPENING'"
                ).use { cursor ->
                    cursor.moveToFirst() && cursor.getLong(0) == 0L && cursor.isNull(1)
                }
            )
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
    fun migratesVersionSixToSevenPreservingSalesAndEnforcingQrisSchema() {
        runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "room-v6-qris-migration.db"
        context.deleteDatabase(databaseName)

        val seed = Room.databaseBuilder(context, BerkahPosDatabase::class.java, databaseName)
            .allowMainThreadQueries()
            .build()
        val saleId: Long
        try {
            saleId = seed.posDao().insertTransaction(
                SalesTransactionEntity(
                    transactionNumber = "BTP-V6-0001",
                    createdAtEpochMillis = 600L,
                    subtotalRupiah = 15_000L,
                    discountRupiah = 0L,
                    taxRupiah = 0L,
                    totalRupiah = 15_000L,
                    paidRupiah = 15_000L,
                    changeRupiah = 0L
                )
            )
        } finally {
            seed.close()
        }

        // Reconstruct an installed v6 layout: QRIS tables and paymentStatus were not
        // guaranteed in that schema, so migration 6→7 must add them without data loss.
        val legacy = SQLiteDatabase.openDatabase(
            context.getDatabasePath(databaseName).absolutePath,
            null,
            SQLiteDatabase.OPEN_READWRITE
        )
        try {
            legacy.beginTransaction()
            try {
                legacy.execSQL("DROP TABLE qris_reconciliations")
                legacy.execSQL("DROP TABLE qris_statement_entries")
                legacy.execSQL("DROP TABLE qris_statement_batches")
                legacy.execSQL("ALTER TABLE sales_transactions DROP COLUMN paymentStatus")
                legacy.version = 6
                legacy.setTransactionSuccessful()
            } finally {
                legacy.endTransaction()
            }
        } finally {
            legacy.close()
        }

        val migratedRoom = Room.databaseBuilder(context, BerkahPosDatabase::class.java, databaseName)
            .addMigrations(BerkahPosDatabase.MIGRATION_6_7, BerkahPosDatabase.MIGRATION_7_8)
            .allowMainThreadQueries()
            .build()
        try {
            val migrated = migratedRoom.openHelper.writableDatabase
            assertEquals(8, migrated.version)
            assertEquals(
                1L,
                scalarLong(
                    migrated,
                    "SELECT COUNT(*) FROM sales_transactions WHERE id = $saleId"
                )
            )
            migrated.query(
                "SELECT paymentStatus FROM sales_transactions WHERE id = $saleId"
            ).use {
                assertTrue(it.moveToFirst())
                assertEquals("PAID", it.getString(0))
            }

            assertTrue(tableExists(migrated, "qris_statement_batches"))
            assertTrue(tableExists(migrated, "qris_statement_entries"))
            assertTrue(tableExists(migrated, "qris_reconciliations"))
            assertTrue(
                setOf(
                    "index_qris_statement_batches_id_provider",
                    "index_qris_statement_batches_provider_contentHash"
                ).all { it in indexNames(migrated, "qris_statement_batches") }
            )
            assertTrue(
                setOf(
                    "index_qris_statement_entries_batchId_provider",
                    "index_qris_statement_entries_provider_merchantScopeKey_providerTransactionReference",
                    "index_qris_statement_entries_rrn",
                    "index_qris_statement_entries_provider_providerTransactionDateEpochMillis",
                    "index_qris_statement_entries_providerTransactionStatus"
                ).all { it in indexNames(migrated, "qris_statement_entries") }
            )
            assertTrue(
                setOf(
                    "index_qris_reconciliations_posTransactionId",
                    "index_qris_reconciliations_statementEntryId"
                ).all { it in indexNames(migrated, "qris_reconciliations") }
            )

            val dao = migratedRoom.posDao()
            val manualBatchId = dao.insertQrisStatementBatch(
                QrisStatementBatchEntity(
                    provider = "SAMPLE_PROVIDER",
                    sourceType = "MANUAL",
                    importedAtEpochMillis = 700L,
                    totalEntries = 1,
                    validEntries = 1,
                    invalidEntries = 0
                )
            )
            val manualHash = migrated.query(
                "SELECT contentHash FROM qris_statement_batches WHERE id = $manualBatchId"
            )
            manualHash.use {
                assertTrue(it.moveToFirst())
                assertTrue("Manual batches must allow a null file hash.", it.isNull(0))
            }
            dao.insertQrisStatementEntries(
                listOf(
                    QrisStatementEntryEntity(
                        batchId = manualBatchId,
                        provider = "SAMPLE_PROVIDER",
                        providerTransactionReference = "QRIS-MANUAL-REF-1",
                        amountRupiah = 15_000L,
                        currencyCode = "IDR",
                        providerTransactionDateEpochMillis = 650L,
                        providerTransactionStatus = "SUCCESS"
                    )
                )
            )

            val csvHash = "a".repeat(64)
            dao.insertQrisStatementBatch(
                QrisStatementBatchEntity(
                    provider = "SAMPLE_PROVIDER",
                    sourceType = "CSV",
                    fileName = "statement.csv",
                    contentHash = csvHash,
                    importedAtEpochMillis = 800L,
                    totalEntries = 0,
                    validEntries = 0,
                    invalidEntries = 0
                )
            )
            val duplicateProviderHashRejected = runCatching {
                dao.insertQrisStatementBatch(
                    QrisStatementBatchEntity(
                        provider = "SAMPLE_PROVIDER",
                        sourceType = "CSV",
                        fileName = "duplicate.csv",
                        contentHash = csvHash,
                        importedAtEpochMillis = 801L,
                        totalEntries = 0,
                        validEntries = 0,
                        invalidEntries = 0
                    )
                )
            }.isFailure
            assertTrue(
                "Duplicate CSV hash must be rejected within one provider scope.",
                duplicateProviderHashRejected
            )
            dao.insertQrisStatementBatch(
                QrisStatementBatchEntity(
                    provider = "OTHER_PROVIDER",
                    sourceType = "CSV",
                    fileName = "other-provider.csv",
                    contentHash = csvHash,
                    importedAtEpochMillis = 802L,
                    totalEntries = 0,
                    validEntries = 0,
                    invalidEntries = 0
                )
            )
        } finally {
            migratedRoom.close()
            context.deleteDatabase(databaseName)
        }
        }
    }

    @Test
    fun migratesV6HistoricalPaymentsAndVerifiesQrisConstraintsAndForeignKeys() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "room-v6-qris-history-validation.db"
        context.deleteDatabase(databaseName)

        val seed = Room.databaseBuilder(context, BerkahPosDatabase::class.java, databaseName)
            .allowMainThreadQueries()
            .build()
        val cashSaleId: Long
        val qrisSaleId: Long
        try {
            val dao = seed.posDao()
            cashSaleId = dao.insertTransaction(
                SalesTransactionEntity(
                    transactionNumber = "BTP-V6-CASH-0002",
                    createdAtEpochMillis = 1_000L,
                    subtotalRupiah = 15_000L,
                    discountRupiah = 0L,
                    taxRupiah = 0L,
                    totalRupiah = 15_000L,
                    paidRupiah = 15_000L,
                    changeRupiah = 0L,
                    paymentMethod = "CASH"
                )
            )
            qrisSaleId = dao.insertTransaction(
                SalesTransactionEntity(
                    transactionNumber = "BTP-V6-QRIS-0002",
                    createdAtEpochMillis = 1_100L,
                    subtotalRupiah = 25_000L,
                    discountRupiah = 0L,
                    taxRupiah = 0L,
                    totalRupiah = 25_000L,
                    paidRupiah = 25_000L,
                    changeRupiah = 0L,
                    paymentMethod = "QRIS_STATIC",
                    paymentReference = "QRIS-V6-REF-0002",
                    paymentConfirmedAtEpochMillis = 1_150L
                )
            )
        } finally {
            seed.close()
        }

        // Reconstruct the v6 schema while retaining both historical payment rows.
        val legacy = SQLiteDatabase.openDatabase(
            context.getDatabasePath(databaseName).absolutePath,
            null,
            SQLiteDatabase.OPEN_READWRITE
        )
        try {
            legacy.beginTransaction()
            try {
                legacy.execSQL("DROP TABLE qris_reconciliations")
                legacy.execSQL("DROP TABLE qris_statement_entries")
                legacy.execSQL("DROP TABLE qris_statement_batches")
                legacy.execSQL("ALTER TABLE sales_transactions DROP COLUMN paymentStatus")
                legacy.version = 6
                legacy.setTransactionSuccessful()
            } finally {
                legacy.endTransaction()
            }
        } finally {
            legacy.close()
        }

        // Opening Room executes MIGRATION_6_7 and validates the generated KSP v8 schema.
        val migratedRoom = Room.databaseBuilder(
            context,
            BerkahPosDatabase::class.java,
            databaseName
        )
            .addMigrations(BerkahPosDatabase.MIGRATION_6_7, BerkahPosDatabase.MIGRATION_7_8)
            .allowMainThreadQueries()
            .build()
        try {
            val migrated = migratedRoom.openHelper.writableDatabase
            assertEquals(8, migrated.version)
            assertEquals(2L, scalarLong(migrated, "SELECT COUNT(*) FROM sales_transactions"))

            migrated.query(
                "SELECT paymentMethod, paymentReference, paymentConfirmedAtEpochMillis, " +
                    "paymentStatus, totalRupiah, paidRupiah, changeRupiah " +
                    "FROM sales_transactions WHERE id = $cashSaleId"
            ).use {
                assertTrue(it.moveToFirst())
                assertEquals("CASH", it.getString(0))
                assertTrue(it.isNull(1))
                assertTrue(it.isNull(2))
                assertEquals("PAID", it.getString(3))
                assertEquals(15_000L, it.getLong(4))
                assertEquals(15_000L, it.getLong(5))
                assertEquals(0L, it.getLong(6))
            }
            migrated.query(
                "SELECT paymentMethod, paymentReference, paymentConfirmedAtEpochMillis, " +
                    "paymentStatus, totalRupiah, paidRupiah, changeRupiah " +
                    "FROM sales_transactions WHERE id = $qrisSaleId"
            ).use {
                assertTrue(it.moveToFirst())
                assertEquals("QRIS_STATIC", it.getString(0))
                assertEquals("QRIS-V6-REF-0002", it.getString(1))
                assertEquals(1_150L, it.getLong(2))
                assertEquals("PAID", it.getString(3))
                assertEquals(25_000L, it.getLong(4))
                assertEquals(25_000L, it.getLong(5))
                assertEquals(0L, it.getLong(6))
            }

            val paymentStatusDefault = migrated.query(
                "PRAGMA table_info('sales_transactions')"
            ).use { cursor ->
                var defaultValue: String? = null
                while (cursor.moveToNext()) {
                    if (cursor.getString(cursor.getColumnIndexOrThrow("name")) == "paymentStatus") {
                        val defaultIndex = cursor.getColumnIndexOrThrow("dflt_value")
                        defaultValue = if (cursor.isNull(defaultIndex)) {
                            null
                        } else {
                            cursor.getString(defaultIndex)
                        }
                    }
                }
                defaultValue
            }
            assertEquals("'PAID'", paymentStatusDefault)

            assertTrue(tableExists(migrated, "qris_statement_batches"))
            assertTrue(tableExists(migrated, "qris_statement_entries"))
            assertTrue(tableExists(migrated, "qris_reconciliations"))

            assertTrue(
                setOf(
                    "index_qris_statement_batches_id_provider",
                    "index_qris_statement_batches_provider_contentHash",
                    "index_qris_statement_batches_importedAtEpochMillis",
                    "index_qris_statement_batches_provider_importedAtEpochMillis"
                ).all { it in indexNames(migrated, "qris_statement_batches") }
            )
            assertTrue(
                setOf(
                    "index_qris_statement_entries_batchId_provider",
                    "index_qris_statement_entries_provider_merchantScopeKey_providerTransactionReference",
                    "index_qris_statement_entries_rrn",
                    "index_qris_statement_entries_provider_providerTransactionDateEpochMillis",
                    "index_qris_statement_entries_providerTransactionStatus"
                ).all { it in indexNames(migrated, "qris_statement_entries") }
            )
            assertTrue(
                setOf(
                    "index_qris_reconciliations_posTransactionId",
                    "index_qris_reconciliations_statementEntryId",
                    "index_qris_reconciliations_reconciledAtEpochMillis",
                    "index_qris_reconciliations_verificationMethod"
                ).all { it in indexNames(migrated, "qris_reconciliations") }
            )
            assertTrue(
                "Batch hash uniqueness must be present in the migrated schema.",
                "index_qris_statement_batches_provider_contentHash" in
                    uniqueIndexNames(migrated, "qris_statement_batches")
            )
            assertTrue(
                "Provider reference uniqueness must be present in the migrated schema.",
                "index_qris_statement_entries_provider_merchantScopeKey_providerTransactionReference" in
                    uniqueIndexNames(migrated, "qris_statement_entries")
            )
            assertTrue(
                setOf(
                    "index_qris_reconciliations_posTransactionId",
                    "index_qris_reconciliations_statementEntryId"
                ).all { it in uniqueIndexNames(migrated, "qris_reconciliations") }
            )

            val dao = migratedRoom.posDao()
            val pendingSaleId = dao.insertTransaction(
                SalesTransactionEntity(
                    transactionNumber = "BTP-V7-PENDING-0002",
                    createdAtEpochMillis = 1_200L,
                    subtotalRupiah = 18_000L,
                    discountRupiah = 0L,
                    taxRupiah = 0L,
                    totalRupiah = 18_000L,
                    paidRupiah = 0L,
                    changeRupiah = 0L,
                    paymentMethod = "QRIS_STATIC",
                    paymentStatus = "PENDING_VERIFICATION"
                )
            )
            migrated.query(
                "SELECT paymentMethod, paymentStatus, paidRupiah, changeRupiah, " +
                    "paymentConfirmedAtEpochMillis " +
                    "FROM sales_transactions WHERE id = $pendingSaleId"
            ).use {
                assertTrue(it.moveToFirst())
                assertEquals("QRIS_STATIC", it.getString(0))
                assertEquals("PENDING_VERIFICATION", it.getString(1))
                assertEquals(0L, it.getLong(2))
                assertEquals(0L, it.getLong(3))
                assertTrue(it.isNull(4))
            }

            val batchId = dao.insertQrisStatementBatch(
                QrisStatementBatchEntity(
                    provider = "SAMPLE_PROVIDER",
                    sourceType = "MANUAL",
                    importedAtEpochMillis = 1_300L,
                    totalEntries = 2,
                    validEntries = 2,
                    invalidEntries = 0
                )
            )
            migrated.query(
                "SELECT contentHash FROM qris_statement_batches WHERE id = $batchId"
            ).use {
                assertTrue(it.moveToFirst())
                assertTrue("Manual batches must allow a null file hash.", it.isNull(0))
            }

            val orphanBatchRejected = runCatching {
                dao.insertQrisStatementEntries(
                    listOf(
                        QrisStatementEntryEntity(
                            batchId = Long.MAX_VALUE,
                            provider = "SAMPLE_PROVIDER",
                            providerTransactionReference = "QRIS-ORPHAN-REF",
                            amountRupiah = 18_000L,
                            currencyCode = "IDR",
                            providerTransactionDateEpochMillis = 1_310L,
                            providerTransactionStatus = "SUCCESS"
                        )
                    )
                )
            }.isFailure
            assertTrue("Statement entries must reference a valid batch and provider.", orphanBatchRejected)

            val entryIds = dao.insertQrisStatementEntries(
                listOf(
                    QrisStatementEntryEntity(
                        batchId = batchId,
                        provider = "SAMPLE_PROVIDER",
                        providerTransactionReference = "QRIS-V6-ENTRY-1",
                        amountRupiah = 25_000L,
                        currencyCode = "IDR",
                        providerTransactionDateEpochMillis = 1_320L,
                        providerTransactionStatus = "SUCCESS"
                    ),
                    QrisStatementEntryEntity(
                        batchId = batchId,
                        provider = "SAMPLE_PROVIDER",
                        providerTransactionReference = "QRIS-V6-ENTRY-2",
                        amountRupiah = 18_000L,
                        currencyCode = "IDR",
                        providerTransactionDateEpochMillis = 1_330L,
                        providerTransactionStatus = "SUCCESS"
                    )
                )
            )

            val duplicateProviderReferenceRejected = runCatching {
                dao.insertQrisStatementEntries(
                    listOf(
                        QrisStatementEntryEntity(
                            batchId = batchId,
                            provider = "SAMPLE_PROVIDER",
                            providerTransactionReference = "QRIS-V6-ENTRY-1",
                            amountRupiah = 25_000L,
                            currencyCode = "IDR",
                            providerTransactionDateEpochMillis = 1_340L,
                            providerTransactionStatus = "SUCCESS"
                        )
                    )
                )
            }.isFailure
            assertTrue("Provider reference must be unique within provider and merchant scope.", duplicateProviderReferenceRejected)

            dao.insertQrisReconciliationRecordUnchecked(
                QrisReconciliationEntity(
                    posTransactionId = qrisSaleId,
                    statementEntryId = entryIds[0],
                    verificationMethod = "MANUAL_STATEMENT_ENTRY",
                    reconciledAtEpochMillis = 1_400L
                )
            )
            val duplicateSaleRejected = runCatching {
                dao.insertQrisReconciliationRecordUnchecked(
                    QrisReconciliationEntity(
                        posTransactionId = qrisSaleId,
                        statementEntryId = entryIds[1],
                        verificationMethod = "MANUAL_STATEMENT_ENTRY",
                        reconciledAtEpochMillis = 1_410L
                    )
                )
            }.isFailure
            assertTrue("A POS sale must not be reconciled twice.", duplicateSaleRejected)

            val duplicateEntryRejected = runCatching {
                dao.insertQrisReconciliationRecordUnchecked(
                    QrisReconciliationEntity(
                        posTransactionId = pendingSaleId,
                        statementEntryId = entryIds[0],
                        verificationMethod = "MANUAL_STATEMENT_ENTRY",
                        reconciledAtEpochMillis = 1_420L
                    )
                )
            }.isFailure
            assertTrue("A statement entry must not be reconciled twice.", duplicateEntryRejected)

            val orphanSaleRejected = runCatching {
                dao.insertQrisReconciliationRecordUnchecked(
                    QrisReconciliationEntity(
                        posTransactionId = Long.MAX_VALUE,
                        statementEntryId = entryIds[1],
                        verificationMethod = "MANUAL_STATEMENT_ENTRY",
                        reconciledAtEpochMillis = 1_430L
                    )
                )
            }.isFailure
            assertTrue("Reconciliation must reference an existing POS sale.", orphanSaleRejected)

            val orphanEntryRejected = runCatching {
                dao.insertQrisReconciliationRecordUnchecked(
                    QrisReconciliationEntity(
                        posTransactionId = pendingSaleId,
                        statementEntryId = Long.MAX_VALUE,
                        verificationMethod = "MANUAL_STATEMENT_ENTRY",
                        reconciledAtEpochMillis = 1_440L
                    )
                )
            }.isFailure
            assertTrue("Reconciliation must reference an existing statement entry.", orphanEntryRejected)
        } finally {
            migratedRoom.close()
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

        // Reconstruct the exact v5 shape by removing only the two v6 additions from a
        // Room-generated v6 database. This avoids inventing a Room schema JSON or identity hash.
        val legacy = SQLiteDatabase.openDatabase(
            context.getDatabasePath(databaseName).absolutePath,
            null,
            SQLiteDatabase.OPEN_READWRITE
        )
        try {
            legacy.beginTransaction()
            try {
                // Restore the actual pre-QRIS v5 table set from the current v7 seed database.
                legacy.execSQL("DROP TABLE qris_reconciliations")
                legacy.execSQL("DROP TABLE qris_statement_entries")
                legacy.execSQL("DROP TABLE qris_statement_batches")
                legacy.execSQL("ALTER TABLE sales_transactions DROP COLUMN paymentStatus")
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
            .addMigrations(BerkahPosDatabase.MIGRATION_5_6, BerkahPosDatabase.MIGRATION_6_7, BerkahPosDatabase.MIGRATION_7_8)
            .allowMainThreadQueries()
            .build()
        try {
            val migrated = migratedRoom.openHelper.writableDatabase
            assertEquals(8, migrated.version)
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


    @Test
    fun migrationSevenToEightCreatesOneCheckpointForUntrackedPositiveStock() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, BerkahPosDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val sqlite = database.openHelper.writableDatabase
            sqlite.execSQL(
                "INSERT INTO products " +
                    "(id, name, sku, barcode, priceRupiah, stockQuantity, categoryId, updatedAtEpochMillis, inventoryValueRupiah) " +
                    "VALUES (900, 'Produk baseline', 'BASELINE-900', NULL, 1000, 5, NULL, 1, 25000)"
            )

            BerkahPosDatabase.MIGRATION_7_8.migrate(sqlite)
            // A second invocation must not add another checkpoint for the same product.
            BerkahPosDatabase.MIGRATION_7_8.migrate(sqlite)

            assertEquals(
                1L,
                scalarLong(
                    sqlite,
                    "SELECT COUNT(*) FROM inventory_adjustments " +
                        "WHERE productId = 900 AND adjustmentType = 'STOCK_BASELINE'"
                )
            )
            sqlite.query(
                "SELECT quantity, inventoryValueChangeRupiah, previousInventoryValueRupiah, " +
                    "nextInventoryValueRupiah FROM inventory_adjustments " +
                    "WHERE productId = 900 AND adjustmentType = 'STOCK_BASELINE'"
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(5L, cursor.getLong(0))
                assertEquals(25_000L, cursor.getLong(1))
                assertTrue(cursor.isNull(2))
                assertEquals(25_000L, cursor.getLong(3))
            }
            assertEquals(5L, scalarLong(sqlite, "SELECT stockQuantity FROM products WHERE id = 900"))
        } finally {
            database.close()
        }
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
                BerkahPosDatabase.MIGRATION_7_8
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

    private fun indexNames(
        database: SupportSQLiteDatabase,
        tableName: String
    ): Set<String> = database.query("PRAGMA index_list(`$tableName`)").use { cursor ->
        buildSet {
            val nameIndex = cursor.getColumnIndexOrThrow("name")
            while (cursor.moveToNext()) add(cursor.getString(nameIndex))
        }
    }

    private fun uniqueIndexNames(
        database: SupportSQLiteDatabase,
        tableName: String
    ): Set<String> = database.query("PRAGMA index_list($tableName)").use { cursor ->
        buildSet {
            val nameIndex = cursor.getColumnIndexOrThrow("name")
            val uniqueIndex = cursor.getColumnIndexOrThrow("unique")
            while (cursor.moveToNext()) {
                if (cursor.getInt(uniqueIndex) == 1) {
                    add(cursor.getString(nameIndex))
                }
            }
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
