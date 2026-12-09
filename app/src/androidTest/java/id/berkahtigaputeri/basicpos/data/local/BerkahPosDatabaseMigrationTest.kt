package id.berkahtigaputeri.basicpos.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisStatementBatchEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisStatementEntryEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesTransactionEntity
import id.berkahtigaputeri.basicpos.data.local.entity.TransactionItemEntity
import id.berkahtigaputeri.basicpos.data.local.entity.OperatingExpenseEntity
import kotlinx.coroutines.runBlocking
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
    fun migratesVersionSevenQrisRecordsAndBackfillsNewAuditFields() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "room-v7-qris-to-v8.db"
        context.deleteDatabase(databaseName)

        val originalRoom = Room.databaseBuilder(
            context,
            BerkahPosDatabase::class.java,
            databaseName
        ).allowMainThreadQueries().build()
        val batchId: Long
        val statementEntryId: Long
        try {
            val dao = originalRoom.posDao()
            batchId = dao.insertQrisStatementBatch(
                QrisStatementBatchEntity(
                    provider = "BRI",
                    sourceType = "CSV",
                    fileName = "riwayat-bri-v7.csv",
                    contentHash = "v7-audit-content-hash",
                    importedAtEpochMillis = 500L,
                    totalEntries = 2,
                    validEntries = 1,
                    invalidEntries = 1
                )
            )
            statementEntryId = dao.insertQrisStatementEntries(
                listOf(
                    QrisStatementEntryEntity(
                        batchId = batchId,
                        provider = "BRI",
                        providerTransactionReference = "BRI-V7-REF-01",
                        rrn = "BRI-V7-RRN-01",
                        merchantId = "MID-V7",
                        merchantScopeKey = "MID-V7",
                        amountRupiah = 12_000L,
                        providerTransactionDateEpochMillis = 1_700L,
                        providerTransactionStatus = "SUCCESS"
                    )
                )
            ).single()
        } finally {
            originalRoom.close()
        }

        val legacy = SQLiteDatabase.openDatabase(
            context.getDatabasePath(databaseName).absolutePath,
            null,
            SQLiteDatabase.OPEN_READWRITE
        )
        try {
            legacy.beginTransaction()
            try {
                legacy.execSQL(
                    "ALTER TABLE qris_statement_batches DROP COLUMN statementStartAtEpochMillis"
                )
                legacy.execSQL(
                    "ALTER TABLE qris_statement_batches DROP COLUMN statementEndAtEpochMillis"
                )
                legacy.execSQL(
                    "ALTER TABLE qris_statement_batches DROP COLUMN validationStatus"
                )
                legacy.execSQL(
                    "ALTER TABLE qris_statement_batches DROP COLUMN importStatus"
                )
                legacy.execSQL(
                    "ALTER TABLE qris_statement_entries DROP COLUMN currencyCode"
                )
                legacy.execSQL(
                    "ALTER TABLE qris_statement_entries DROP COLUMN validationStatus"
                )
                legacy.execSQL(
                    "ALTER TABLE qris_statement_entries DROP COLUMN validationMessage"
                )
                legacy.execSQL("DROP TABLE room_master_table")
                legacy.version = 7
                legacy.setTransactionSuccessful()
            } finally {
                legacy.endTransaction()
            }
        } finally {
            legacy.close()
        }

        val migratedRoom = Room.databaseBuilder(
            context,
            BerkahPosDatabase::class.java,
            databaseName
        )
            .addMigrations(BerkahPosDatabase.MIGRATION_7_8)
            .allowMainThreadQueries()
            .build()
        try {
            val migratedDatabase = migratedRoom.openHelper.writableDatabase
            assertEquals(8, migratedDatabase.version)

            val batch = migratedRoom.posDao().getQrisStatementBatchById(batchId)
            assertNotNull(batch)
            assertEquals("riwayat-bri-v7.csv", batch?.fileName)
            assertEquals(2, batch?.totalEntries)
            assertEquals(1, batch?.validEntries)
            assertEquals(1, batch?.invalidEntries)
            assertEquals(1_700L, batch?.statementStartAtEpochMillis)
            assertEquals(1_700L, batch?.statementEndAtEpochMillis)
            assertEquals("PARTIALLY_VALID", batch?.validationStatus)
            assertEquals("IMPORTED", batch?.importStatus)

            val entry = migratedRoom.posDao().getQrisStatementEntryById(statementEntryId)
            assertNotNull(entry)
            assertEquals("BRI-V7-REF-01", entry?.providerTransactionReference)
            assertEquals("IDR", entry?.currencyCode)
            assertEquals("VALID", entry?.validationStatus)
            assertEquals(null, entry?.validationMessage)
        } finally {
            migratedRoom.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun migratesOriginalKspVersionOneAndPreservesSalesAndReceiptItems() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = ORIGINAL_V1_DATABASE
        createLegacyDatabase(context, databaseName)

        val room = openMigratedDatabase(context, databaseName)
        try {
            val migrated = room.openHelper.writableDatabase
            assertEquals(8, migrated.version)
            assertEquals(
                "PAID",
                migrated.query("SELECT paymentStatus FROM sales_transactions WHERE id = 30").use {
                    assertTrue(it.moveToFirst())
                    it.getString(0)
                }
            )
            assertTrue(tableExists(migrated, "qris_statement_batches"))
            assertTrue(tableExists(migrated, "qris_statement_entries"))
            assertTrue(tableExists(migrated, "qris_reconciliations"))
            assertTrue(
                "Migration 7→8 must add statement batch audit metadata.",
                setOf(
                    "statementStartAtEpochMillis",
                    "statementEndAtEpochMillis",
                    "validationStatus",
                    "importStatus"
                ).all { it in tableColumns(migrated, "qris_statement_batches") }
            )
            assertTrue(
                "Migration 7→8 must add statement currency and validation metadata.",
                setOf("currencyCode", "validationStatus", "validationMessage")
                    .all { it in tableColumns(migrated, "qris_statement_entries") }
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
    fun migratesRealVersionThreeDatabaseToEightAndPreservesExistingSales() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "room-real-v3-to-v7.db"
        createLegacyDatabase(
            context = context,
            databaseName = databaseName,
            includeHistoricalProductId = true,
            includeHistoricalReceiptSnapshots = true
        )

        // Bring the authentic historical v1 fixture to the exact v3 layout, then stamp the
        // exported v3 Room identity hash. Opening the v8 Room database executes 3→4→5→6→7→8.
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
                "Legacy stock value must remain unknown after v3→v7.",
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
                "PAID",
                migrated.query("SELECT paymentStatus FROM sales_transactions WHERE id = 30").use {
                    assertTrue(it.moveToFirst())
                    it.getString(0)
                }
            )
            val paymentStatusColumn = migrated.query("PRAGMA table_info(sales_transactions)").use { cursor ->
                var columnNotNull = false
                var defaultValue: String? = null
                while (cursor.moveToNext()) {
                    if (cursor.getString(cursor.getColumnIndexOrThrow("name")) == "paymentStatus") {
                        columnNotNull = cursor.getInt(cursor.getColumnIndexOrThrow("notnull")) == 1
                        defaultValue = cursor.getString(cursor.getColumnIndexOrThrow("dflt_value"))
                    }
                }
                columnNotNull to defaultValue
            }
            assertTrue("paymentStatus must be NOT NULL.", paymentStatusColumn.first)
            assertEquals("'PAID'", paymentStatusColumn.second)
            assertTrue(
                setOf(
                    "index_sales_transactions_transactionNumber",
                    "index_sales_transactions_createdAtEpochMillis"
                ).all { it in indexNames(migrated, "sales_transactions") }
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
            assertTrue(tableExists(migrated, "qris_statement_batches"))
            assertTrue(tableExists(migrated, "qris_statement_entries"))
            assertTrue(tableExists(migrated, "qris_reconciliations"))
            assertEquals(
                setOf(
                    "index_qris_statement_batches_id_provider",
                    "index_qris_statement_batches_contentHash",
                    "index_qris_statement_batches_importedAtEpochMillis",
                    "index_qris_statement_batches_provider_importedAtEpochMillis"
                ),
                indexNames(migrated, "qris_statement_batches")
            )
            assertEquals(
                setOf(
                    "index_qris_statement_entries_batchId_provider",
                    "index_qris_statement_entries_provider_merchantScopeKey_providerTransactionReference",
                    "index_qris_statement_entries_rrn",
                    "index_qris_statement_entries_provider_providerTransactionDateEpochMillis",
                    "index_qris_statement_entries_providerTransactionStatus"
                ),
                indexNames(migrated, "qris_statement_entries")
            )
            assertEquals(1, foreignKeyCount(migrated, "qris_statement_entries"))
            assertEquals(2, foreignKeyCount(migrated, "qris_reconciliations"))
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

        // Reconstruct the exact v5 shape by removing the v6 and v7 additions from a
        // Room-generated database. This avoids inventing a Room schema JSON or identity hash.
        val legacy = SQLiteDatabase.openDatabase(
            context.getDatabasePath(databaseName).absolutePath,
            null,
            SQLiteDatabase.OPEN_READWRITE
        )
        try {
            legacy.beginTransaction()
            try {
                legacy.execSQL("ALTER TABLE transaction_items DROP COLUMN costingUnitBasisSnapshot")
                legacy.execSQL("ALTER TABLE sales_transactions DROP COLUMN paymentStatus")
                legacy.execSQL("DROP TABLE qris_reconciliations")
                legacy.execSQL("DROP TABLE qris_statement_entries")
                legacy.execSQL("DROP TABLE qris_statement_batches")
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
            .addMigrations(
                BerkahPosDatabase.MIGRATION_5_6,
                BerkahPosDatabase.MIGRATION_6_7,
                BerkahPosDatabase.MIGRATION_7_8
            )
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

    private fun foreignKeyCount(
        database: SupportSQLiteDatabase,
        tableName: String
    ): Int = database.query("PRAGMA foreign_key_list(`$tableName`)").use { cursor ->
        buildSet {
            val idIndex = cursor.getColumnIndexOrThrow("id")
            while (cursor.moveToNext()) add(cursor.getInt(idIndex))
        }.size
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
