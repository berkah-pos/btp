package id.berkahtigaputeri.basicpos.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import id.berkahtigaputeri.basicpos.data.local.dao.PosDao
import id.berkahtigaputeri.basicpos.data.local.entity.CategoryEntity
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesTransactionEntity
import id.berkahtigaputeri.basicpos.data.local.entity.StoreProfileEntity
import id.berkahtigaputeri.basicpos.data.local.entity.TransactionItemEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryPurchaseEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryPurchaseItemEntity
import id.berkahtigaputeri.basicpos.data.local.entity.OperatingExpenseEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryAdjustmentEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesReturnEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesReturnItemEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisStatementBatchEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisStatementEntryEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisReconciliationEntity

@Database(
    entities = [
        StoreProfileEntity::class,
        CategoryEntity::class,
        ProductEntity::class,
        SalesTransactionEntity::class,
        TransactionItemEntity::class,
        InventoryPurchaseEntity::class,
        InventoryPurchaseItemEntity::class,
        OperatingExpenseEntity::class,
        InventoryAdjustmentEntity::class,
        SalesReturnEntity::class,
        SalesReturnItemEntity::class,
        QrisStatementBatchEntity::class,
        QrisStatementEntryEntity::class,
        QrisReconciliationEntity::class
    ],
    version = 8,
    exportSchema = true
)
abstract class BerkahPosDatabase : RoomDatabase() {
    abstract fun posDao(): PosDao

    companion object {
        /**
         * Room version 1 was changed without a version bump twice in the original Git history:
         * transaction_items.productId was added first, then five receipt snapshot columns.
         * Some installed version-1 databases therefore already contain either or both changes.
         *
         * Inspect the actual SQLite schema and add only missing nullable columns so both the
         * original KSP v1 schema and the historical intermediate v1 shapes migrate safely.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.ensureColumn("transaction_items", "productId", "INTEGER")
                database.ensureColumn("sales_transactions", "storeNameSnapshot", "TEXT")
                database.ensureColumn("sales_transactions", "storeOwnerSnapshot", "TEXT")
                database.ensureColumn("sales_transactions", "storeAddressSnapshot", "TEXT")
                database.ensureColumn("sales_transactions", "storePhoneSnapshot", "TEXT")
                database.ensureColumn("sales_transactions", "receiptFooterSnapshot", "TEXT")

                if ("index_transaction_items_productId" !in database.indexNames("transaction_items")) {
                    database.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_transaction_items_productId` " +
                            "ON `transaction_items` (`productId`)"
                    )
                }
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.ensureColumn("products", "barcode", "TEXT")
                if ("index_products_barcode" !in database.indexNames("products")) {
                    database.execSQL(
                        "CREATE UNIQUE INDEX IF NOT EXISTS `index_products_barcode` " +
                            "ON `products` (`barcode`)"
                    )
                }
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.ensureColumn("products", "inventoryValueRupiah", "INTEGER")
                database.ensureColumn("transaction_items", "lineCostRupiah", "INTEGER")
                database.ensureColumn("transaction_items", "unitCostRupiah", "INTEGER")
                database.ensureColumn("transaction_items", "lineDiscountRupiah", "INTEGER")
                database.ensureColumn("transaction_items", "lineTaxRupiah", "INTEGER")

                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS inventory_purchases (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        purchaseNumber TEXT NOT NULL,
                        supplierName TEXT,
                        purchasedAtEpochMillis INTEGER NOT NULL,
                        subtotalRupiah INTEGER NOT NULL,
                        additionalCostRupiah INTEGER NOT NULL,
                        totalCostRupiah INTEGER NOT NULL,
                        note TEXT
                    )
                """.trimIndent())
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_inventory_purchases_purchaseNumber ON inventory_purchases(purchaseNumber)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_inventory_purchases_purchasedAtEpochMillis ON inventory_purchases(purchasedAtEpochMillis)")

                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS inventory_purchase_items (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        purchaseId INTEGER NOT NULL,
                        productId INTEGER,
                        productNameSnapshot TEXT NOT NULL,
                        skuSnapshot TEXT,
                        quantity INTEGER NOT NULL,
                        unitPurchaseCostRupiah INTEGER NOT NULL,
                        lineSubtotalRupiah INTEGER NOT NULL,
                        allocatedAdditionalCostRupiah INTEGER NOT NULL,
                        inventoryValueAfterRupiah INTEGER NOT NULL,
                        FOREIGN KEY(purchaseId) REFERENCES inventory_purchases(id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                """.trimIndent())
                database.execSQL("CREATE INDEX IF NOT EXISTS index_inventory_purchase_items_purchaseId ON inventory_purchase_items(purchaseId)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_inventory_purchase_items_productId ON inventory_purchase_items(productId)")

                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS operating_expenses (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        category TEXT NOT NULL,
                        description TEXT NOT NULL,
                        amountRupiah INTEGER NOT NULL,
                        incurredAtEpochMillis INTEGER NOT NULL,
                        isVoided INTEGER NOT NULL
                    )
                """.trimIndent())
                database.execSQL("CREATE INDEX IF NOT EXISTS index_operating_expenses_incurredAtEpochMillis ON operating_expenses(incurredAtEpochMillis)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_operating_expenses_category ON operating_expenses(category)")

                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS inventory_adjustments (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        productId INTEGER,
                        productNameSnapshot TEXT NOT NULL,
                        adjustmentType TEXT NOT NULL,
                        quantity INTEGER NOT NULL,
                        inventoryValueChangeRupiah INTEGER,
                        financialLossRupiah INTEGER,
                        note TEXT,
                        createdAtEpochMillis INTEGER NOT NULL
                    )
                """.trimIndent())
                database.execSQL("CREATE INDEX IF NOT EXISTS index_inventory_adjustments_createdAtEpochMillis ON inventory_adjustments(createdAtEpochMillis)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_inventory_adjustments_productId ON inventory_adjustments(productId)")

                // Snapshot legacy on-hand stock at the point inventory movement tracking begins.
                // A legacy unknown carrying value remains NULL; it is never inferred from selling price.
                database.execSQL("""
                    INSERT INTO inventory_adjustments (
                        productId, productNameSnapshot, adjustmentType, quantity,
                        inventoryValueChangeRupiah, financialLossRupiah, note, createdAtEpochMillis
                    )
                    SELECT
                        id, name, 'OPENING', stockQuantity, inventoryValueRupiah, NULL,
                        'Saldo awal sebelum pencatatan mutasi persediaan',
                        CAST((julianday('now') - 2440587.5) * 86400000 AS INTEGER)
                    FROM products
                    WHERE stockQuantity > 0
                """.trimIndent())

                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS sales_returns (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        returnNumber TEXT NOT NULL,
                        sourceTransactionId INTEGER NOT NULL,
                        createdAtEpochMillis INTEGER NOT NULL,
                        salesReversalRupiah INTEGER NOT NULL,
                        taxReversalRupiah INTEGER NOT NULL,
                        refundCashRupiah INTEGER NOT NULL,
                        costReversalRupiah INTEGER NOT NULL,
                        note TEXT,
                        FOREIGN KEY(sourceTransactionId) REFERENCES sales_transactions(id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                """.trimIndent())
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_sales_returns_returnNumber ON sales_returns(returnNumber)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_sales_returns_sourceTransactionId ON sales_returns(sourceTransactionId)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_sales_returns_createdAtEpochMillis ON sales_returns(createdAtEpochMillis)")

                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS sales_return_items (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        returnId INTEGER NOT NULL,
                        sourceTransactionItemId INTEGER NOT NULL,
                        productId INTEGER,
                        productNameSnapshot TEXT NOT NULL,
                        quantity INTEGER NOT NULL,
                        salesReversalRupiah INTEGER NOT NULL,
                        taxReversalRupiah INTEGER NOT NULL,
                        lineCostReversalRupiah INTEGER,
                        restocked INTEGER NOT NULL,
                        FOREIGN KEY(returnId) REFERENCES sales_returns(id) ON UPDATE NO ACTION ON DELETE CASCADE,
                        FOREIGN KEY(sourceTransactionItemId) REFERENCES transaction_items(id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                """.trimIndent())
                database.execSQL("CREATE INDEX IF NOT EXISTS index_sales_return_items_returnId ON sales_return_items(returnId)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_sales_return_items_sourceTransactionItemId ON sales_return_items(sourceTransactionItemId)")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Existing transactions remain historical cash sales. New QRIS records carry
                // an explicit method, optional bank reference, and manual merchant-confirmation time.
                database.ensureColumn(
                    "sales_transactions",
                    "paymentMethod",
                    "TEXT NOT NULL DEFAULT 'CASH'"
                )
                database.ensureColumn("sales_transactions", "paymentReference", "TEXT")
                database.ensureColumn(
                    "sales_transactions",
                    "paymentConfirmedAtEpochMillis",
                    "INTEGER"
                )
            }
        }

        /**
         * Adds explicit historical HPP unit-basis metadata and extends expense audit fields.
         * Legacy audit timestamps remain NULL because their real values cannot be reconstructed.
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.ensureColumn("transaction_items", "costingUnitBasisSnapshot", "TEXT")

                database.execSQL("""
                    CREATE TABLE operating_expenses_new (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        category TEXT NOT NULL,
                        description TEXT,
                        amountRupiah INTEGER NOT NULL,
                        incurredAtEpochMillis INTEGER NOT NULL,
                        isVoided INTEGER NOT NULL,
                        createdAtEpochMillis INTEGER,
                        updatedAtEpochMillis INTEGER
                    )
                """.trimIndent())
                database.execSQL("""
                    INSERT INTO operating_expenses_new (
                        id, category, description, amountRupiah,
                        incurredAtEpochMillis, isVoided,
                        createdAtEpochMillis, updatedAtEpochMillis
                    )
                    SELECT id, category, description, amountRupiah,
                        incurredAtEpochMillis, isVoided, NULL, NULL
                    FROM operating_expenses
                """.trimIndent())
                database.execSQL("DROP TABLE operating_expenses")
                database.execSQL("ALTER TABLE operating_expenses_new RENAME TO operating_expenses")
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_operating_expenses_incurredAtEpochMillis " +
                        "ON operating_expenses(incurredAtEpochMillis)"
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_operating_expenses_category " +
                        "ON operating_expenses(category)"
                )
                database.execSQL(
                    "UPDATE operating_expenses SET category = 'SEWA' " +
                        "WHERE LOWER(TRIM(category)) = 'sewa'"
                )
                database.execSQL(
                    "UPDATE operating_expenses SET category = 'LISTRIK_AIR' " +
                        "WHERE LOWER(TRIM(category)) IN ('listrik', 'listrik & air')"
                )
                database.execSQL(
                    "UPDATE operating_expenses SET category = 'GAJI' " +
                        "WHERE LOWER(TRIM(category)) = 'gaji'"
                )
                database.execSQL(
                    "UPDATE operating_expenses SET category = 'TRANSPORTASI' " +
                        "WHERE LOWER(TRIM(category)) = 'transportasi'"
                )
                database.execSQL(
                    "UPDATE operating_expenses SET category = 'PEMASARAN' " +
                        "WHERE LOWER(TRIM(category)) = 'pemasaran'"
                )
                database.execSQL(
                    "UPDATE operating_expenses SET category = 'PEMELIHARAAN' " +
                        "WHERE LOWER(TRIM(category)) = 'pemeliharaan'"
                )
                database.execSQL(
                    "UPDATE operating_expenses SET category = 'LAINNYA' " +
                        "WHERE LOWER(TRIM(category)) = 'lainnya'"
                )
            }
        }

        /**
         * Registers local QRIS statement and reconciliation history without altering existing
         * sales, receipt, inventory, or financial rows. Historical sales remain PAID.
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Some historical v6 installations predate paymentStatus even though the
                // current entity already declares it. Never infer pending status for old sales.
                database.ensureColumn(
                    "sales_transactions",
                    "paymentStatus",
                    "TEXT NOT NULL DEFAULT 'PAID'"
                )

                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS qris_statement_batches (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        provider TEXT NOT NULL,
                        sourceType TEXT NOT NULL,
                        fileName TEXT,
                        contentHash TEXT,
                        importedAtEpochMillis INTEGER NOT NULL,
                        importedByLabel TEXT,
                        totalEntries INTEGER NOT NULL,
                        validEntries INTEGER NOT NULL,
                        invalidEntries INTEGER NOT NULL
                    )
                """.trimIndent())
                database.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_qris_statement_batches_id_provider " +
                        "ON qris_statement_batches(id, provider)"
                )
                database.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_qris_statement_batches_provider_contentHash " +
                        "ON qris_statement_batches(provider, contentHash)"
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_qris_statement_batches_importedAtEpochMillis " +
                        "ON qris_statement_batches(importedAtEpochMillis)"
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_qris_statement_batches_provider_importedAtEpochMillis " +
                        "ON qris_statement_batches(provider, importedAtEpochMillis)"
                )

                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS qris_statement_entries (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        batchId INTEGER NOT NULL,
                        provider TEXT NOT NULL,
                        providerTransactionReference TEXT NOT NULL,
                        rrn TEXT,
                        merchantId TEXT,
                        merchantScopeKey TEXT NOT NULL,
                        amountRupiah INTEGER NOT NULL,
                        currencyCode TEXT,
                        providerTransactionDateEpochMillis INTEGER NOT NULL,
                        providerTransactionStatus TEXT NOT NULL,
                        originalProviderStatusText TEXT,
                        FOREIGN KEY(batchId, provider)
                            REFERENCES qris_statement_batches(id, provider)
                            ON UPDATE NO ACTION ON DELETE RESTRICT
                    )
                """.trimIndent())
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_qris_statement_entries_batchId_provider " +
                        "ON qris_statement_entries(batchId, provider)"
                )
                database.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS " +
                        "index_qris_statement_entries_provider_merchantScopeKey_providerTransactionReference " +
                        "ON qris_statement_entries(provider, merchantScopeKey, providerTransactionReference)"
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_qris_statement_entries_rrn " +
                        "ON qris_statement_entries(rrn)"
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS " +
                        "index_qris_statement_entries_provider_providerTransactionDateEpochMillis " +
                        "ON qris_statement_entries(provider, providerTransactionDateEpochMillis)"
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_qris_statement_entries_providerTransactionStatus " +
                        "ON qris_statement_entries(providerTransactionStatus)"
                )

                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS qris_reconciliations (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        posTransactionId INTEGER NOT NULL,
                        statementEntryId INTEGER NOT NULL,
                        verificationMethod TEXT NOT NULL,
                        reconciledAtEpochMillis INTEGER NOT NULL,
                        reconciledByLabel TEXT,
                        FOREIGN KEY(posTransactionId)
                            REFERENCES sales_transactions(id)
                            ON UPDATE NO ACTION ON DELETE RESTRICT,
                        FOREIGN KEY(statementEntryId)
                            REFERENCES qris_statement_entries(id)
                            ON UPDATE NO ACTION ON DELETE RESTRICT
                    )
                """.trimIndent())
                database.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_qris_reconciliations_posTransactionId " +
                        "ON qris_reconciliations(posTransactionId)"
                )
                database.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_qris_reconciliations_statementEntryId " +
                        "ON qris_reconciliations(statementEntryId)"
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_qris_reconciliations_reconciledAtEpochMillis " +
                        "ON qris_reconciliations(reconciledAtEpochMillis)"
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_qris_reconciliations_verificationMethod " +
                        "ON qris_reconciliations(verificationMethod)"
                )
            }
        }

        /**
         * Adds replayable carrying-value transition fields and establishes a one-time stock
         * checkpoint for products whose earlier opening movement was never recorded.
         */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.ensureColumn(
                    "inventory_adjustments",
                    "previousInventoryValueRupiah",
                    "INTEGER"
                )
                database.ensureColumn(
                    "inventory_adjustments",
                    "nextInventoryValueRupiah",
                    "INTEGER"
                )

                // Existing OPENING rows predate structured values; their old value is the
                // known opening carrying amount, while unknown HPP remains NULL.
                database.execSQL("""
                    UPDATE inventory_adjustments
                    SET previousInventoryValueRupiah = 0,
                        nextInventoryValueRupiah = inventoryValueChangeRupiah
                    WHERE adjustmentType = 'OPENING'
                      AND previousInventoryValueRupiah IS NULL
                      AND nextInventoryValueRupiah IS NULL
                """.trimIndent())

                // Products already on schema 4-7 may have stock but no opening event. Use the
                // current balance as a migration checkpoint, not a fabricated historical opening.
                database.execSQL("""
                    INSERT INTO inventory_adjustments (
                        productId, productNameSnapshot, adjustmentType, quantity,
                        inventoryValueChangeRupiah, financialLossRupiah, note, createdAtEpochMillis,
                        previousInventoryValueRupiah, nextInventoryValueRupiah
                    )
                    SELECT
                        p.id, p.name, 'STOCK_BASELINE', p.stockQuantity,
                        p.inventoryValueRupiah, NULL,
                        'Saldo stok dan nilai saat migrasi; mutasi sebelum titik ini tidak direplay',
                        CAST((julianday('now') - 2440587.5) * 86400000 AS INTEGER),
                        NULL, p.inventoryValueRupiah
                    FROM products AS p
                    WHERE p.stockQuantity > 0
                      AND NOT EXISTS (
                          SELECT 1
                          FROM inventory_adjustments AS a
                          WHERE a.productId = p.id
                            AND a.adjustmentType IN ('OPENING', 'STOCK_BASELINE')
                      )
                """.trimIndent())
            }
        }

        private fun SupportSQLiteDatabase.ensureColumn(
            tableName: String,
            columnName: String,
            columnType: String
        ) {
            if (columnName !in columnNames(tableName)) {
                execSQL(
                    "ALTER TABLE `$tableName` ADD COLUMN `$columnName` $columnType"
                )
            }
        }

        private fun SupportSQLiteDatabase.columnNames(tableName: String): Set<String> =
            query("PRAGMA table_info(`$tableName`)").use { cursor ->
                buildSet {
                    val nameIndex = cursor.getColumnIndexOrThrow("name")
                    while (cursor.moveToNext()) {
                        add(cursor.getString(nameIndex))
                    }
                }
            }

        private fun SupportSQLiteDatabase.indexNames(tableName: String): Set<String> =
            query("PRAGMA index_list(`$tableName`)").use { cursor ->
                buildSet {
                    val nameIndex = cursor.getColumnIndexOrThrow("name")
                    while (cursor.moveToNext()) {
                        add(cursor.getString(nameIndex))
                    }
                }
            }
    }
}
