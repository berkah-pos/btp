package id.berkahtigaputeri.basicpos.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import id.berkahtigaputeri.basicpos.data.local.dao.PosDao
import id.berkahtigaputeri.basicpos.data.local.dao.DeviceCommandDao
import id.berkahtigaputeri.basicpos.data.local.dao.InventoryLedgerDao
import id.berkahtigaputeri.basicpos.data.local.dao.InventoryEventOutboxDao
import id.berkahtigaputeri.basicpos.data.local.dao.InventoryAuthoritySyncDao
import id.berkahtigaputeri.basicpos.data.local.dao.StockReservationDao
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
import id.berkahtigaputeri.basicpos.data.local.entity.DeviceTrustSnapshotEntity
import id.berkahtigaputeri.basicpos.data.local.entity.DeviceCommandSequenceEntity
import id.berkahtigaputeri.basicpos.data.local.entity.DeviceCommandInboxEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryLedgerEventEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryEventOutboxEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryAuthoritySequenceEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryAuthorityEventEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryReplicaSyncStateEntity
import id.berkahtigaputeri.basicpos.data.local.entity.StockReservationEntity
import id.berkahtigaputeri.basicpos.data.local.entity.StockReservationItemEntity
import id.berkahtigaputeri.basicpos.data.local.entity.StockReservationCommandEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryReplicaStockProjectionEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryCatalogChangeRequestEntity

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
        DeviceTrustSnapshotEntity::class,
        DeviceCommandSequenceEntity::class,
        DeviceCommandInboxEntity::class,
        InventoryLedgerEventEntity::class,
        InventoryEventOutboxEntity::class,
        InventoryAuthoritySequenceEntity::class,
        InventoryAuthorityEventEntity::class,
        InventoryReplicaSyncStateEntity::class,
        StockReservationEntity::class,
        StockReservationItemEntity::class,
        StockReservationCommandEntity::class,
        InventoryReplicaStockProjectionEntity::class,
        InventoryCatalogChangeRequestEntity::class,
    ],
    version = 13,
    exportSchema = true
)
abstract class BerkahPosDatabase : RoomDatabase() {
    abstract fun posDao(): PosDao
    abstract fun deviceCommandDao(): DeviceCommandDao
    abstract fun inventoryLedgerDao(): InventoryLedgerDao
    abstract fun inventoryEventOutboxDao(): InventoryEventOutboxDao
    abstract fun inventoryAuthoritySyncDao(): InventoryAuthoritySyncDao
    abstract fun stockReservationDao(): StockReservationDao

    companion object {
        /**
         * Triggers are not represented in Room's entity schema, so they must be installed
         * for both fresh databases and databases opened after migration.
         */
        val INVENTORY_LEDGER_IMMUTABILITY_CALLBACK = object : RoomDatabase.Callback() {
            override fun onCreate(database: SupportSQLiteDatabase) {
                database.installInventoryLedgerImmutabilityTriggers()
            }

            override fun onOpen(database: SupportSQLiteDatabase) {
                database.installInventoryLedgerImmutabilityTriggers()
            }
        }

        private fun SupportSQLiteDatabase.installInventoryLedgerImmutabilityTriggers() {
            execSQL("""
                CREATE TRIGGER IF NOT EXISTS inventory_ledger_events_validate_insert
                BEFORE INSERT ON inventory_ledger_events
                WHEN NEW.movementType NOT IN (
                    'SALE', 'PURCHASE_RECEIPT', 'MANUAL_ADJUSTMENT', 'LOSS',
                    'RETURN_RESTOCK', 'OPENING_BALANCE', 'OWNER_CORRECTION', 'PRODUCT_TOMBSTONE'
                )
                OR (NEW.quantityDelta = 0 AND NEW.movementType NOT IN ('OPENING_BALANCE', 'PRODUCT_TOMBSTONE'))
                OR NEW.resultingStockQuantity < 0
                BEGIN
                    SELECT RAISE(ABORT, 'INVALID_INVENTORY_LEDGER_EVENT');
                END
            """.trimIndent())
            execSQL("""
                CREATE TRIGGER IF NOT EXISTS inventory_ledger_events_immutable_update
                BEFORE UPDATE ON inventory_ledger_events
                BEGIN
                    SELECT RAISE(ABORT, 'INVENTORY_LEDGER_EVENTS_ARE_IMMUTABLE');
                END
            """.trimIndent())
            execSQL("""
                CREATE TRIGGER IF NOT EXISTS inventory_ledger_events_immutable_delete
                BEFORE DELETE ON inventory_ledger_events
                BEGIN
                    SELECT RAISE(ABORT, 'INVENTORY_LEDGER_EVENTS_ARE_IMMUTABLE');
                END
            """.trimIndent())
            execSQL("""
                CREATE TRIGGER IF NOT EXISTS inventory_authority_events_immutable_update
                BEFORE UPDATE ON inventory_authority_events
                BEGIN
                    SELECT RAISE(ABORT, 'INVENTORY_AUTHORITY_EVENTS_ARE_IMMUTABLE');
                END
            """.trimIndent())
            execSQL("""
                CREATE TRIGGER IF NOT EXISTS inventory_authority_events_immutable_delete
                BEFORE DELETE ON inventory_authority_events
                BEGIN
                    SELECT RAISE(ABORT, 'INVENTORY_AUTHORITY_EVENTS_ARE_IMMUTABLE');
                END
            """.trimIndent())
        }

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
         * Adds durable local revocation snapshot and replay/idempotency inbox state.
         * No POS table, product, sale, receipt, HPP or backup row is modified.
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS device_trust_snapshots (
                        merchantId TEXT NOT NULL,
                        storeId TEXT NOT NULL,
                        snapshotId TEXT NOT NULL,
                        signedJws TEXT NOT NULL,
                        trustVersion INTEGER NOT NULL,
                        authorityEpoch INTEGER NOT NULL,
                        issuedAtEpochSeconds INTEGER NOT NULL,
                        notBeforeEpochSeconds INTEGER NOT NULL,
                        expiresAtEpochSeconds INTEGER NOT NULL,
                        receivedElapsedRealtimeMillis INTEGER NOT NULL,
                        relaySenderDeviceId TEXT,
                        PRIMARY KEY(merchantId, storeId)
                    )
                """.trimIndent())
                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS device_command_sequences (
                        merchantId TEXT NOT NULL,
                        storeId TEXT NOT NULL,
                        localDeviceId TEXT NOT NULL,
                        peerDeviceId TEXT NOT NULL,
                        authorityEpoch INTEGER NOT NULL,
                        lastSequence INTEGER NOT NULL,
                        updatedAtEpochMillis INTEGER NOT NULL,
                        PRIMARY KEY(merchantId, storeId, localDeviceId, peerDeviceId, authorityEpoch)
                    )
                """.trimIndent())
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_device_command_sequences_merchantId_storeId_peerDeviceId " +
                        "ON device_command_sequences(merchantId, storeId, peerDeviceId)"
                )
                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS device_command_inbox (
                        messageId TEXT NOT NULL PRIMARY KEY,
                        merchantId TEXT NOT NULL,
                        storeId TEXT NOT NULL,
                        senderDeviceId TEXT NOT NULL,
                        senderInstallationId TEXT NOT NULL,
                        senderKeyFingerprint TEXT NOT NULL,
                        senderCredentialSerial TEXT NOT NULL,
                        recipientDeviceId TEXT NOT NULL,
                        authorityEpoch INTEGER NOT NULL,
                        sequenceNumber INTEGER NOT NULL,
                        nonce TEXT NOT NULL,
                        idempotencyKey TEXT NOT NULL,
                        requestSha256 TEXT NOT NULL,
                        messageType TEXT NOT NULL,
                        resultCode TEXT NOT NULL,
                        resultPayload TEXT NOT NULL,
                        receivedAtEpochMillis INTEGER NOT NULL,
                        expiresAtEpochSeconds INTEGER NOT NULL
                    )
                """.trimIndent())
                database.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_device_command_inbox_merchantId_storeId_senderDeviceId_recipientDeviceId_authorityEpoch_sequenceNumber " +
                        "ON device_command_inbox(merchantId, storeId, senderDeviceId, recipientDeviceId, authorityEpoch, sequenceNumber)"
                )
                database.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_device_command_inbox_merchantId_storeId_senderDeviceId_idempotencyKey " +
                        "ON device_command_inbox(merchantId, storeId, senderDeviceId, idempotencyKey)"
                )
                database.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_device_command_inbox_merchantId_storeId_senderDeviceId_nonce " +
                        "ON device_command_inbox(merchantId, storeId, senderDeviceId, nonce)"
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_device_command_inbox_expiresAtEpochSeconds " +
                        "ON device_command_inbox(expiresAtEpochSeconds)"
                )
            }
        }

        /**
         * Adds stable product/category synchronization identities and the append-only
         * local inventory movement ledger. Existing stock is not backfilled as fictitious
         * historical movements; enrollment must establish an explicit opening snapshot.
         */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.ensureColumn("products", "syncId", "TEXT NOT NULL DEFAULT ''")
                database.execSQL(
                    "UPDATE products SET syncId = lower(hex(randomblob(16))) WHERE syncId IS NULL OR syncId = ''"
                )
                database.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_products_syncId ON products(syncId)"
                )

                database.ensureColumn("categories", "syncId", "TEXT NOT NULL DEFAULT ''")
                database.execSQL(
                    "UPDATE categories SET syncId = lower(hex(randomblob(16))) WHERE syncId IS NULL OR syncId = ''"
                )
                database.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_categories_syncId ON categories(syncId)"
                )

                database.execSQL("""
                    CREATE TABLE inventory_ledger_events (
                        eventId TEXT NOT NULL PRIMARY KEY,
                        merchantId TEXT,
                        storeId TEXT,
                        productSyncId TEXT NOT NULL,
                        productNameSnapshot TEXT NOT NULL,
                        skuSnapshot TEXT,
                        movementType TEXT NOT NULL,
                        quantityDelta INTEGER NOT NULL,
                        resultingStockQuantity INTEGER NOT NULL,
                        originatingDeviceId TEXT,
                        authorityDeviceId TEXT,
                        authorityEpoch INTEGER,
                        authoritySequence INTEGER,
                        idempotencyKey TEXT NOT NULL,
                        occurredAtEpochMillis INTEGER NOT NULL,
                        recordedAtEpochMillis INTEGER NOT NULL,
                        CHECK (quantityDelta != 0 OR movementType = 'OPENING_BALANCE'),
                        CHECK (resultingStockQuantity >= 0)
                    )
                """.trimIndent())
                database.execSQL(
                    "CREATE INDEX index_inventory_ledger_events_productSyncId_recordedAtEpochMillis " +
                        "ON inventory_ledger_events(productSyncId, recordedAtEpochMillis)"
                )
                database.execSQL(
                    "CREATE UNIQUE INDEX index_inventory_ledger_events_idempotencyKey " +
                        "ON inventory_ledger_events(idempotencyKey)"
                )
                database.execSQL(
                    "CREATE UNIQUE INDEX index_inventory_ledger_events_merchantId_storeId_authorityDeviceId_authorityEpoch_authoritySequence " +
                        "ON inventory_ledger_events(merchantId, storeId, authorityDeviceId, authorityEpoch, authoritySequence)"
                )
                database.installInventoryLedgerImmutabilityTriggers()
            }
        }

        /** Adds a bounded, durable per-recipient outbox and preserves the original inbox request. */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.ensureColumn("device_command_inbox", "requestPayload", "TEXT NOT NULL DEFAULT ''")
                database.execSQL("""
                    CREATE TABLE inventory_event_outbox (
                        outboxId TEXT NOT NULL PRIMARY KEY,
                        eventId TEXT NOT NULL,
                        merchantId TEXT NOT NULL,
                        storeId TEXT NOT NULL,
                        senderDeviceId TEXT NOT NULL,
                        senderInstallationId TEXT NOT NULL,
                        senderKeyFingerprint TEXT NOT NULL,
                        senderCredentialSerial TEXT NOT NULL,
                        recipientDeviceId TEXT NOT NULL,
                        authorityEpoch INTEGER NOT NULL,
                        idempotencyKey TEXT NOT NULL,
                        messageId TEXT NOT NULL,
                        sequenceNumber INTEGER NOT NULL,
                        nonce TEXT NOT NULL,
                        expiresAtEpochSeconds INTEGER NOT NULL,
                        payloadVersion INTEGER NOT NULL,
                        payloadJson TEXT NOT NULL,
                        state TEXT NOT NULL,
                        attemptCount INTEGER NOT NULL,
                        nextAttemptAtEpochMillis INTEGER NOT NULL,
                        lastAttemptAtEpochMillis INTEGER,
                        leaseExpiresAtEpochMillis INTEGER,
                        acknowledgedAtEpochMillis INTEGER,
                        resultCode TEXT,
                        resultPayload TEXT,
                        lastFailureCode TEXT,
                        createdAtEpochMillis INTEGER NOT NULL
                    )
                """.trimIndent())
                database.execSQL("CREATE UNIQUE INDEX index_inventory_event_outbox_eventId_recipientDeviceId ON inventory_event_outbox(eventId, recipientDeviceId)")
                database.execSQL("CREATE INDEX index_inventory_event_outbox_state_nextAttemptAtEpochMillis_leaseExpiresAtEpochMillis ON inventory_event_outbox(state, nextAttemptAtEpochMillis, leaseExpiresAtEpochMillis)")
                database.execSQL("CREATE INDEX index_inventory_event_outbox_merchantId_storeId_recipientDeviceId_authorityEpoch ON inventory_event_outbox(merchantId, storeId, recipientDeviceId, authorityEpoch)")
            }
        }


        /** Prompt 18: persist authority sequence checkpoints, immutable ledger outcomes and replica cursors. */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.ensureColumn("inventory_ledger_events", "requestSha256", "TEXT NOT NULL DEFAULT ''")
                database.ensureColumn("inventory_ledger_events", "resultCode", "TEXT NOT NULL DEFAULT 'LEGACY_EVENT_COMMITTED'")
                database.ensureColumn("inventory_ledger_events", "resultPayload", "TEXT NOT NULL DEFAULT ''")

                database.query("""
                    SELECT merchantId, storeId, authorityEpoch
                    FROM inventory_ledger_events
                    WHERE merchantId IS NOT NULL AND storeId IS NOT NULL
                      AND authorityDeviceId IS NOT NULL AND authorityEpoch IS NOT NULL
                      AND authoritySequence IS NOT NULL
                    GROUP BY merchantId, storeId, authorityEpoch
                    HAVING COUNT(DISTINCT authorityDeviceId) > 1
                    LIMIT 1
                """.trimIndent()).use { cursor ->
                    check(!cursor.moveToFirst()) {
                        "CONFLICTING_AUTHORITY_IDENTITIES_WITHIN_EPOCH"
                    }
                }
                database.execSQL("""
                    CREATE UNIQUE INDEX IF NOT EXISTS index_inventory_ledger_events_merchantId_storeId_authorityEpoch_authoritySequence
                    ON inventory_ledger_events(merchantId, storeId, authorityEpoch, authoritySequence)
                """.trimIndent())
                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS inventory_authority_sequences (
                        merchantId TEXT NOT NULL, storeId TEXT NOT NULL, authorityEpoch INTEGER NOT NULL,
                        authorityDeviceId TEXT NOT NULL, lastSequence INTEGER NOT NULL, updatedAtEpochMillis INTEGER NOT NULL,
                        PRIMARY KEY(merchantId, storeId, authorityEpoch)
                    )
                """.trimIndent())
                database.execSQL("""
                    INSERT OR IGNORE INTO inventory_authority_sequences(
                        merchantId, storeId, authorityEpoch, authorityDeviceId, lastSequence, updatedAtEpochMillis
                    )
                    SELECT merchantId, storeId, authorityEpoch, MAX(authorityDeviceId),
                           MAX(authoritySequence), MAX(recordedAtEpochMillis)
                    FROM inventory_ledger_events
                    WHERE merchantId IS NOT NULL AND storeId IS NOT NULL
                      AND authorityDeviceId IS NOT NULL AND authorityEpoch IS NOT NULL
                      AND authoritySequence IS NOT NULL
                    GROUP BY merchantId, storeId, authorityEpoch
                """.trimIndent())

                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS inventory_authority_events (
                        eventId TEXT NOT NULL PRIMARY KEY, merchantId TEXT NOT NULL, storeId TEXT NOT NULL,
                        productSyncId TEXT NOT NULL, productNameSnapshot TEXT NOT NULL, skuSnapshot TEXT,
                        movementType TEXT NOT NULL, quantityDelta INTEGER NOT NULL, resultingStockQuantity INTEGER NOT NULL,
                        originatingDeviceId TEXT NOT NULL, authorityDeviceId TEXT NOT NULL, authorityEpoch INTEGER NOT NULL,
                        authoritySequence INTEGER NOT NULL, idempotencyKey TEXT NOT NULL, occurredAtEpochMillis INTEGER NOT NULL,
                        recordedAtEpochMillis INTEGER NOT NULL, requestSha256 TEXT NOT NULL, resultCode TEXT NOT NULL,
                        resultPayload TEXT NOT NULL,
                        CHECK (quantityDelta != 0 OR movementType = 'OPENING_BALANCE'),
                        CHECK (resultingStockQuantity >= 0)
                    )
                """.trimIndent())
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_inventory_authority_events_merchantId_storeId_authorityEpoch_authoritySequence ON inventory_authority_events(merchantId, storeId, authorityEpoch, authoritySequence)")
                database.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_inventory_authority_events_merchantId_storeId_originatingDeviceId_idempotencyKey ON inventory_authority_events(merchantId, storeId, originatingDeviceId, idempotencyKey)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_inventory_authority_events_productSyncId_authorityEpoch_authoritySequence ON inventory_authority_events(productSyncId, authorityEpoch, authoritySequence)")

                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS inventory_replica_sync_states (
                        merchantId TEXT NOT NULL, storeId TEXT NOT NULL, authorityDeviceId TEXT NOT NULL,
                        authorityEpoch INTEGER NOT NULL, lastAppliedAuthoritySequence INTEGER NOT NULL,
                        lastSnapshotSha256 TEXT NOT NULL, updatedAtEpochMillis INTEGER NOT NULL,
                        PRIMARY KEY(merchantId, storeId, authorityDeviceId, authorityEpoch)
                    )
                """.trimIndent())
                database.ensureColumn(
                    "inventory_replica_sync_states",
                    "lastSnapshotPayload",
                    "TEXT NOT NULL DEFAULT ''"
                )


            }
        }

        /** Prompt 19: durable authority reservations and replica-side saga completion queue. */
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("""
                    CREATE TABLE stock_reservations (
                        reservationId TEXT NOT NULL PRIMARY KEY,
                        merchantId TEXT NOT NULL,
                        storeId TEXT NOT NULL,
                        authorityDeviceId TEXT NOT NULL,
                        authorityEpoch INTEGER NOT NULL,
                        senderDeviceId TEXT NOT NULL,
                        senderInstallationId TEXT NOT NULL,
                        idempotencyKey TEXT NOT NULL,
                        cartFingerprint TEXT NOT NULL,
                        reservationToken TEXT NOT NULL,
                        reservationTokenSha256 TEXT NOT NULL,
                        state TEXT NOT NULL,
                        expiresAtEpochSeconds INTEGER NOT NULL,
                        createdAtEpochMillis INTEGER NOT NULL,
                        updatedAtEpochMillis INTEGER NOT NULL
                    )
                """.trimIndent())
                database.execSQL(
                    "CREATE UNIQUE INDEX index_stock_reservations_merchantId_storeId_senderDeviceId_idempotencyKey " +
                        "ON stock_reservations(merchantId, storeId, senderDeviceId, idempotencyKey)"
                )
                database.execSQL(
                    "CREATE INDEX index_stock_reservations_merchantId_storeId_authorityEpoch_state_expiresAtEpochSeconds " +
                        "ON stock_reservations(merchantId, storeId, authorityEpoch, state, expiresAtEpochSeconds)"
                )
                database.execSQL("""
                    CREATE TABLE stock_reservation_items (
                        reservationId TEXT NOT NULL,
                        productSyncId TEXT NOT NULL,
                        quantity INTEGER NOT NULL,
                        PRIMARY KEY(reservationId, productSyncId),
                        FOREIGN KEY(reservationId) REFERENCES stock_reservations(reservationId)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                """.trimIndent())
                database.execSQL(
                    "CREATE INDEX index_stock_reservation_items_reservationId " +
                        "ON stock_reservation_items(reservationId)"
                )
                database.execSQL(
                    "CREATE INDEX index_stock_reservation_items_productSyncId_reservationId " +
                        "ON stock_reservation_items(productSyncId, reservationId)"
                )
                database.execSQL("""
                    CREATE TABLE stock_reservation_commands (
                        reservationId TEXT NOT NULL PRIMARY KEY,
                        merchantId TEXT NOT NULL,
                        storeId TEXT NOT NULL,
                        authorityDeviceId TEXT NOT NULL,
                        authorityEpoch INTEGER NOT NULL,
                        senderDeviceId TEXT NOT NULL,
                        senderInstallationId TEXT NOT NULL,
                        cartFingerprint TEXT NOT NULL,
                        reservationToken TEXT NOT NULL,
                        expiresAtEpochSeconds INTEGER NOT NULL,
                        state TEXT NOT NULL,
                        attemptCount INTEGER NOT NULL,
                        nextAttemptAtEpochMillis INTEGER NOT NULL,
                        lastFailureCode TEXT,
                        createdAtEpochMillis INTEGER NOT NULL
                    )
                """.trimIndent())
                database.execSQL(
                    "CREATE INDEX index_stock_reservation_commands_state_nextAttemptAtEpochMillis " +
                        "ON stock_reservation_commands(state, nextAttemptAtEpochMillis)"
                )
                database.execSQL(
                    "CREATE INDEX index_stock_reservation_commands_merchantId_storeId_authorityDeviceId_authorityEpoch " +
                        "ON stock_reservation_commands(merchantId, storeId, authorityDeviceId, authorityEpoch)"
                )
            }
        }

        /** Prompt 20: replica-local authority stock projection, isolated from local product rows. */
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Existing installations already have this trigger; replace its allow-list
                // deliberately so PRODUCT_TOMBSTONE is accepted without weakening other checks.
                database.execSQL("DROP TRIGGER IF EXISTS inventory_ledger_events_validate_insert")
                database.execSQL("""
                    CREATE TRIGGER inventory_ledger_events_validate_insert
                    BEFORE INSERT ON inventory_ledger_events
                    WHEN NEW.movementType NOT IN (
                        'SALE', 'PURCHASE_RECEIPT', 'MANUAL_ADJUSTMENT', 'LOSS',
                        'RETURN_RESTOCK', 'OPENING_BALANCE', 'OWNER_CORRECTION', 'PRODUCT_TOMBSTONE'
                    )
                    OR (NEW.quantityDelta = 0 AND NEW.movementType NOT IN ('OPENING_BALANCE', 'PRODUCT_TOMBSTONE'))
                    OR NEW.resultingStockQuantity < 0
                    BEGIN
                        SELECT RAISE(ABORT, 'INVALID_INVENTORY_LEDGER_EVENT');
                    END
                """.trimIndent())
                database.execSQL("""
                    CREATE TABLE inventory_replica_stock_projections (
                        merchantId TEXT NOT NULL,
                        storeId TEXT NOT NULL,
                        authorityDeviceId TEXT NOT NULL,
                        authorityEpoch INTEGER NOT NULL,
                        productSyncId TEXT NOT NULL,
                        productNameSnapshot TEXT NOT NULL,
                        skuSnapshot TEXT,
                        barcodeSnapshot TEXT,
                        stockQuantity INTEGER NOT NULL,
                        isTombstoned INTEGER NOT NULL,
                        lastAuthoritySequence INTEGER NOT NULL,
                        authorityRecordedAtEpochMillis INTEGER NOT NULL,
                        appliedAtEpochMillis INTEGER NOT NULL,
                        PRIMARY KEY(merchantId, storeId, authorityDeviceId, authorityEpoch, productSyncId)
                    )
                """.trimIndent())
                database.execSQL(
                    "CREATE INDEX index_inventory_replica_stock_projections_productSyncId " +
                        "ON inventory_replica_stock_projections(productSyncId)"
                )
                database.execSQL(
                    "CREATE INDEX index_inventory_replica_stock_projections_merchantId_storeId_authorityDeviceId_authorityEpoch_lastAuthoritySequence " +
                        "ON inventory_replica_stock_projections(merchantId, storeId, authorityDeviceId, authorityEpoch, lastAuthoritySequence)"
                )
            }
        }

        /** Prompt 20: durable, authority-reviewed product catalog change requests. */
        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("""
                    CREATE TABLE inventory_catalog_change_requests (
                        requestId TEXT NOT NULL PRIMARY KEY,
                        merchantId TEXT NOT NULL,
                        storeId TEXT NOT NULL,
                        authorityDeviceId TEXT NOT NULL,
                        authorityEpoch INTEGER NOT NULL,
                        requestingDeviceId TEXT NOT NULL,
                        requestingInstallationId TEXT NOT NULL,
                        productSyncId TEXT NOT NULL,
                        operation TEXT NOT NULL,
                        productName TEXT NOT NULL,
                        sku TEXT,
                        barcode TEXT,
                        idempotencyKey TEXT NOT NULL,
                        requestSha256 TEXT NOT NULL,
                        state TEXT NOT NULL,
                        lastFailureCode TEXT,
                        createdAtEpochMillis INTEGER NOT NULL,
                        reviewedAtEpochMillis INTEGER
                    )
                """.trimIndent())
                database.execSQL(
                    "CREATE UNIQUE INDEX index_inventory_catalog_change_requests_merchantId_storeId_requestingDeviceId_idempotencyKey " +
                        "ON inventory_catalog_change_requests(merchantId, storeId, requestingDeviceId, idempotencyKey)"
                )
                database.execSQL(
                    "CREATE INDEX index_inventory_catalog_change_requests_merchantId_storeId_authorityDeviceId_authorityEpoch_state_createdAtEpochMillis " +
                        "ON inventory_catalog_change_requests(merchantId, storeId, authorityDeviceId, authorityEpoch, state, createdAtEpochMillis)"
                )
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
