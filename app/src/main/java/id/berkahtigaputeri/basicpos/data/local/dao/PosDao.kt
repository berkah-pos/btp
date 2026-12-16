package id.berkahtigaputeri.basicpos.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.Transaction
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
import id.berkahtigaputeri.basicpos.data.local.entity.QrisReconciliationEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisStatementBatchEntity
import id.berkahtigaputeri.basicpos.data.local.entity.QrisStatementEntryEntity
import kotlinx.coroutines.flow.Flow

/** One row per local calendar day and side of the active comparison cutoff. */
data class DailySalesGrowthProjection(
    val localDate: String,
    val cutoffSegment: Int,
    val salesAmountRupiah: Long,
    val transactionCount: Long
)

/** One row per local completed calendar day for predictive analysis. */
data class DailyPredictiveSalesProjection(
    val localDate: String,
    val turnoverRupiah: Long,
    val transactionCount: Long
)

/** Transaction-history totals for a search query, independent of the currently loaded page. */
data class TransactionHistoryCountsProjection(
    val totalCount: Long,
    val paidCount: Long,
    val pendingCount: Long
)

/** Count and bill total for all QRIS payments still awaiting verification, across dates. */
data class PendingQrisSummaryProjection(
    val transactionCount: Long,
    val totalRupiah: Long
)

/** Exact accounting aggregates for one bounded local-calendar period. */
data class ProfitLossProjection(
    val grossSalesRupiah: Long,
    val discountRupiah: Long,
    val salesReturnRupiah: Long,
    val grossHppRupiah: Long,
    val returnCostRupiah: Long,
    val operatingExpenseRupiah: Long,
    val inventoryLossRupiah: Long,
    /** Number of LOSS records with a non-NULL financial amount; explicit zero counts as known. */
    val knownInventoryLossRecordCount: Long,
    val transactionCount: Long,
    val unknownCostQuantity: Long,
    val unknownInventoryLossQuantity: Long
)

/** Current products with matched item sales inside a bounded transaction-time window. */
data class ProductSalesVelocityProjection(
    val productId: Long,
    val productName: String,
    val sku: String?,
    val currentStockQuantity: Long,
    val unitsSold: Long,
    val distinctSalesDates: Long
)

/** Joined sale-header and immutable line facts, bounded by the sale's local epoch range. */
data class ProfitSaleLineProjection(
    val transactionId: Long,
    val transactionCreatedAtEpochMillis: Long,
    val transactionSubtotalRupiah: Long,
    val transactionDiscountRupiah: Long,
    val transactionItemId: Long,
    val productId: Long?,
    val productNameSnapshot: String,
    val quantity: Long,
    val lineTotalRupiah: Long,
    val lineDiscountRupiah: Long?,
    val lineCostRupiah: Long?,
    val unitCostRupiah: Long?,
    val costingUnitBasisSnapshot: String?
)

/** Return adjustments are attributed to the date the merchant recorded the return. */
data class ProfitReturnProjection(
    val returnItemId: Long,
    val returnId: Long,
    val returnCreatedAtEpochMillis: Long,
    val sourceTransactionId: Long,
    val sourceTransactionItemId: Long,
    val productId: Long?,
    val productNameSnapshot: String,
    val quantity: Long,
    val salesReversalRupiah: Long,
    val costReversalRupiah: Long?,
    val restocked: Boolean,
    val sourceHppKnown: Boolean
)

/** Only non-voided expenses are eligible for Profit Intelligence. */
data class ProfitExpenseProjection(
    val id: Long,
    val category: String,
    val amountRupiah: Long,
    val incurredAtEpochMillis: Long
)

/** Persisted LOSS event facts inside one selected Profit Intelligence period. */
data class ProfitInventoryLossEventProjection(
    val id: Long,
    val createdAtEpochMillis: Long,
    val quantity: Long,
    val financialLossRupiah: Long?
)


/** Reconciliation history joined to its POS sale, statement entry, and source batch. */
data class QrisReconciliationHistoryProjection(
    val reconciliationId: Long,
    val posTransactionId: Long,
    val transactionNumber: String,
    val transactionCreatedAtEpochMillis: Long,
    val totalRupiah: Long,
    val paymentStatus: String,
    val paymentReference: String?,
    val statementEntryId: Long,
    val provider: String,
    val providerTransactionReference: String,
    val rrn: String?,
    val merchantId: String?,
    val amountRupiah: Long,
    val currencyCode: String?,
    val providerTransactionDateEpochMillis: Long,
    val providerTransactionStatus: String,
    val originalProviderStatusText: String?,
    val verificationMethod: String,
    val reconciledAtEpochMillis: Long,
    val reconciledByLabel: String?,
    val batchId: Long,
    val sourceType: String,
    val fileName: String?,
    val importedAtEpochMillis: Long
)

@Dao
interface PosDao {
    @Query("SELECT COUNT(*) FROM products")
    fun observeProductCount(): Flow<Long>

    @Query("SELECT COUNT(*) FROM products")
    suspend fun getProductCountOnce(): Long

    @Insert
    suspend fun insertSampleProducts(rows: List<ProductEntity>)

    @Query("SELECT COUNT(*) FROM sales_transactions WHERE paymentStatus = 'PAID'")
    fun observeTransactionCount(): Flow<Long>

    @Query("SELECT MIN(createdAtEpochMillis) FROM sales_transactions WHERE paymentStatus = 'PAID'")
    fun observeEarliestTransactionTimestamp(): Flow<Long?>

    @Query(
        """
        SELECT
            COALESCE(strftime('%Y-%m-%d', createdAtEpochMillis / 1000, 'unixepoch', 'localtime'), '') AS localDate,
            COALESCE(SUM(subtotalRupiah - discountRupiah), 0) AS turnoverRupiah,
            COUNT(*) AS transactionCount
        FROM sales_transactions
        WHERE createdAtEpochMillis >= :startInclusive
          AND createdAtEpochMillis < :endExclusive
          AND paymentStatus = 'PAID'
        GROUP BY COALESCE(strftime('%Y-%m-%d', createdAtEpochMillis / 1000, 'unixepoch', 'localtime'), '')
        ORDER BY localDate ASC
        """
    )
    fun observeDailyPredictiveSalesBetween(
        startInclusive: Long,
        endExclusive: Long
    ): Flow<List<DailyPredictiveSalesProjection>>

    /**
     * Products are the left-side source: deleted historical product references and null IDs
     * never become phantom products. The transaction timestamp bounds item attribution.
     */
    @Query(
        """
        SELECT
            p.id AS productId,
            p.name AS productName,
            p.sku AS sku,
            p.stockQuantity AS currentStockQuantity,
            COALESCE(windowSales.unitsSold, 0) AS unitsSold,
            COALESCE(windowSales.distinctSalesDates, 0) AS distinctSalesDates
        FROM products AS p
        LEFT JOIN (
            SELECT
                ti.productId AS productId,
                SUM(ti.quantity) AS unitsSold,
                COUNT(DISTINCT strftime(
                    '%Y-%m-%d',
                    st.createdAtEpochMillis / 1000,
                    'unixepoch',
                    'localtime'
                )) AS distinctSalesDates
            FROM sales_transactions AS st
            INNER JOIN transaction_items AS ti
                ON ti.transactionId = st.id
            WHERE st.createdAtEpochMillis >= :startInclusive
              AND st.createdAtEpochMillis < :endExclusive
              AND st.paymentStatus = 'PAID'
              AND ti.productId IS NOT NULL
            GROUP BY ti.productId
        ) AS windowSales
            ON windowSales.productId = p.id
        ORDER BY p.name COLLATE NOCASE ASC
        """
    )
    fun observeProductSalesVelocityBetween(
        startInclusive: Long,
        endExclusive: Long
    ): Flow<List<ProductSalesVelocityProjection>>

    @Query(
        """SELECT * FROM products
        WHERE :query = ''
           OR name LIKE '%' || :query || '%' COLLATE NOCASE
           OR COALESCE(sku, '') LIKE '%' || :query || '%' COLLATE NOCASE
           OR COALESCE(barcode, '') LIKE '%' || :query || '%' COLLATE NOCASE
        ORDER BY name COLLATE NOCASE ASC"""
    )
    fun observeProducts(query: String): Flow<List<ProductEntity>>

    @Query("SELECT * FROM products WHERE id = :productId LIMIT 1")
    suspend fun getProductById(productId: Long): ProductEntity?

    @Query("SELECT * FROM products WHERE barcode = :barcode LIMIT 1")
    suspend fun getProductByBarcode(barcode: String): ProductEntity?

    @Query("SELECT COUNT(*) FROM products WHERE stockQuantity <= :threshold")
    fun observeLowStockCount(threshold: Long): Flow<Long>

    @Query("SELECT * FROM products WHERE stockQuantity <= :threshold ORDER BY stockQuantity ASC, name ASC LIMIT :limit")
    fun observeLowStockProducts(threshold: Long, limit: Int): Flow<List<ProductEntity>>

    @Query("SELECT * FROM categories ORDER BY name COLLATE NOCASE ASC")
    fun observeCategories(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM store_profile WHERE id = 1 LIMIT 1")
    fun observeStoreProfile(): Flow<StoreProfileEntity?>

    @Query("SELECT * FROM store_profile WHERE id = 1 LIMIT 1")
    suspend fun getStoreProfileForBackup(): StoreProfileEntity?

    @Query("SELECT * FROM categories ORDER BY id ASC")
    suspend fun getAllCategoriesForBackup(): List<CategoryEntity>

    @Query("SELECT * FROM products ORDER BY id ASC")
    suspend fun getAllProductsForBackup(): List<ProductEntity>

    @Query("SELECT * FROM sales_transactions ORDER BY id ASC")
    suspend fun getAllTransactionsForBackup(): List<SalesTransactionEntity>

    @Query("SELECT * FROM transaction_items ORDER BY id ASC")
    suspend fun getAllTransactionItemsForBackup(): List<TransactionItemEntity>

    @Query("DELETE FROM transaction_items")
    suspend fun deleteAllTransactionItems()

    @Query("DELETE FROM sales_transactions")
    suspend fun deleteAllTransactions()

    @Query("DELETE FROM products")
    suspend fun deleteAllProducts()

    @Query("DELETE FROM categories")
    suspend fun deleteAllCategories()

    @Query("DELETE FROM store_profile")
    suspend fun deleteAllStoreProfiles()

    @Insert
    suspend fun insertCategoriesForBackup(rows: List<CategoryEntity>)

    @Insert
    suspend fun insertProductsForBackup(rows: List<ProductEntity>)

    @Insert
    suspend fun insertTransactionsForBackup(rows: List<SalesTransactionEntity>)

    @Insert
    suspend fun insertTransactionItemsForBackup(rows: List<TransactionItemEntity>)

    @Upsert
    suspend fun upsertStoreProfile(profile: StoreProfileEntity)

    @Upsert
    suspend fun upsertCategory(category: CategoryEntity)

    @Upsert
    suspend fun upsertProduct(product: ProductEntity)

    @Insert
    suspend fun insertProductAndGetId(product: ProductEntity): Long

    @Query("SELECT * FROM products WHERE sku = :sku LIMIT 1")
    suspend fun getProductBySku(sku: String): ProductEntity?

    /**
     * Room @Upsert uses SQLite's REPLACE behavior for conflicting unique indexes.
     * Check secondary identifiers inside the same write transaction so a duplicate barcode/SKU
     * cannot silently replace an unrelated product row.
     */
    @Transaction
    suspend fun upsertProductWithUniqueIdentifiers(product: ProductEntity): Long {
        val duplicateSku = product.sku?.let { getProductBySku(it) }
        require(duplicateSku == null || duplicateSku.id == product.id) {
            "SKU sudah digunakan oleh produk lain."
        }

        val duplicateBarcode = product.barcode?.let { getProductByBarcode(it) }
        require(duplicateBarcode == null || duplicateBarcode.id == product.id) {
            "Barcode sudah digunakan oleh produk lain."
        }

        return if (product.id == 0L) {
            insertProductAndGetId(product)
        } else {
            upsertProduct(product)
            product.id
        }
    }

    @Query("""
        DELETE FROM products
        WHERE id = :productId
          AND stockQuantity = 0
          AND (inventoryValueRupiah IS NULL OR inventoryValueRupiah = 0)
    """)
    suspend fun deleteProductIfInventoryEmpty(productId: Long): Int

    @Query("SELECT * FROM sales_transactions ORDER BY createdAtEpochMillis DESC LIMIT :limit")
    fun observeRecentTransactions(limit: Int): Flow<List<SalesTransactionEntity>>

    @Query("""SELECT * FROM sales_transactions
        WHERE :query = '' OR transactionNumber LIKE '%' || :query || '%' COLLATE NOCASE
        ORDER BY createdAtEpochMillis DESC, id DESC
        LIMIT :limit""")
    fun observeTransactions(query: String, limit: Int): Flow<List<SalesTransactionEntity>>

    @Query("""
        SELECT
            COUNT(*) AS totalCount,
            COALESCE(SUM(CASE WHEN paymentStatus = 'PAID' THEN 1 ELSE 0 END), 0) AS paidCount,
            COALESCE(SUM(CASE WHEN paymentStatus = 'PENDING_VERIFICATION' THEN 1 ELSE 0 END), 0) AS pendingCount
        FROM sales_transactions
        WHERE :query = '' OR transactionNumber LIKE '%' || :query || '%' COLLATE NOCASE
        """)
    fun observeTransactionHistoryCounts(query: String): Flow<TransactionHistoryCountsProjection>

    @Query("SELECT * FROM sales_transactions WHERE id = :transactionId LIMIT 1")
    suspend fun getTransactionById(transactionId: Long): SalesTransactionEntity?

    @Query(
        """
        SELECT * FROM sales_transactions
        WHERE id = :transactionId
          AND paymentMethod = 'PERSONAL_QRIS_TRANSFER'
          AND paymentStatus = 'PENDING_VERIFICATION'
          AND paidRupiah = 0
          AND changeRupiah = 0
          AND paymentConfirmedAtEpochMillis IS NULL
        LIMIT 1
        """
    )
    suspend fun getPendingPersonalQrisTransferById(
        transactionId: Long
    ): SalesTransactionEntity?

    /**
     * Atomically confirms a pending personal QRIS transfer only while every expected
     * pending-state field and the selected transaction amount still match.
     * This is a single conditional SQL update; it creates no statement or audit records.
     */
    @Query(
        """
        UPDATE sales_transactions
        SET paymentStatus = 'PAID',
            paidRupiah = totalRupiah,
            changeRupiah = 0,
            paymentConfirmedAtEpochMillis = :paymentConfirmedAtEpochMillis
        WHERE id = :transactionId
          AND paymentMethod = 'PERSONAL_QRIS_TRANSFER'
          AND paymentStatus = 'PENDING_VERIFICATION'
          AND totalRupiah = :expectedTotalRupiah
          AND totalRupiah > 0
          AND paidRupiah = 0
          AND changeRupiah = 0
          AND paymentConfirmedAtEpochMillis IS NULL
          AND paymentReference IS NULL
        """
    )
    suspend fun confirmPendingPersonalQrisTransfer(
        transactionId: Long,
        expectedTotalRupiah: Long,
        paymentConfirmedAtEpochMillis: Long
    ): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertQrisStatementBatch(batch: QrisStatementBatchEntity): Long

    @Query("SELECT * FROM qris_statement_batches ORDER BY importedAtEpochMillis DESC, id DESC")
    fun observeQrisStatementBatches(): Flow<List<QrisStatementBatchEntity>>

    @Query("SELECT * FROM qris_statement_batches WHERE id = :batchId LIMIT 1")
    suspend fun getQrisStatementBatchById(batchId: Long): QrisStatementBatchEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertQrisStatementEntries(entries: List<QrisStatementEntryEntity>): List<Long>

    @Query(
        """
        SELECT * FROM qris_statement_entries
        WHERE batchId = :batchId
        ORDER BY providerTransactionDateEpochMillis ASC, id ASC
        """
    )
    suspend fun getQrisStatementEntriesByBatch(batchId: Long): List<QrisStatementEntryEntity>

    @Query(
        """
        SELECT * FROM qris_statement_entries
        WHERE provider = :provider
          AND merchantScopeKey = :merchantScopeKey
          AND providerTransactionReference = :providerTransactionReference
        LIMIT 1
        """
    )
    suspend fun getQrisStatementEntryByProviderReference(
        provider: String,
        merchantScopeKey: String,
        providerTransactionReference: String
    ): QrisStatementEntryEntity?

    /**
     * A same-reference row is a duplicate when the provider matches and either MID is missing
     * or both MIDs are equal. Different nonblank MIDs remain separate merchant scopes.
     */
    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM qris_statement_entries
            WHERE provider = :provider
              AND providerTransactionReference = :providerTransactionReference
              AND (
                  merchantScopeKey = :merchantScopeKey
                  OR merchantScopeKey = ''
                  OR :merchantScopeKey = ''
              )
        )
        """
    )
    suspend fun hasExistingQrisProviderTransactionReference(
        provider: String,
        merchantScopeKey: String,
        providerTransactionReference: String
    ): Boolean

    @Query(
        """
        SELECT entry.*
        FROM qris_statement_entries AS entry
        LEFT JOIN qris_reconciliations AS reconciliation
            ON reconciliation.statementEntryId = entry.id
        WHERE reconciliation.id IS NULL
        ORDER BY entry.providerTransactionDateEpochMillis DESC, entry.id DESC
        """
    )
    fun observeUnmatchedQrisStatementEntries(): Flow<List<QrisStatementEntryEntity>>

    @Query(
        """
        SELECT * FROM sales_transactions
        WHERE paymentMethod = 'QRIS_STATIC'
          AND paymentStatus = 'PENDING_VERIFICATION'
        ORDER BY createdAtEpochMillis DESC, id DESC
        """
    )
    fun observePendingQrisSales(): Flow<List<SalesTransactionEntity>>

    @Query(
        """
        SELECT * FROM sales_transactions
        WHERE paymentMethod = 'QRIS_STATIC'
          AND paymentStatus = 'PENDING_VERIFICATION'
          AND paymentReference = :providerTransactionReference
        ORDER BY createdAtEpochMillis ASC, id ASC
        """
    )
    suspend fun getPendingQrisTransactionsByPaymentReference(
        providerTransactionReference: String
    ): List<SalesTransactionEntity>

    @Query(
        """
        SELECT * FROM sales_transactions
        WHERE paymentMethod = 'QRIS_STATIC'
          AND paymentStatus = 'PENDING_VERIFICATION'
          AND totalRupiah = :amountRupiah
          AND createdAtEpochMillis >= :startInclusive
          AND createdAtEpochMillis <= :endInclusive
        ORDER BY createdAtEpochMillis ASC, id ASC
        """
    )
    suspend fun getPendingQrisTransactionCandidates(
        amountRupiah: Long,
        startInclusive: Long,
        endInclusive: Long
    ): List<SalesTransactionEntity>

    @Query("SELECT * FROM qris_statement_entries WHERE id = :statementEntryId LIMIT 1")
    suspend fun getQrisStatementEntryById(statementEntryId: Long): QrisStatementEntryEntity?

    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM qris_statement_entries AS otherEntry
            WHERE otherEntry.provider = :provider
              AND otherEntry.providerTransactionReference = :providerTransactionReference
              AND (
                  otherEntry.merchantScopeKey = :merchantScopeKey
                  OR otherEntry.merchantScopeKey = ''
                  OR :merchantScopeKey = ''
              )
              AND otherEntry.id != :statementEntryId
        )
        """
    )
    suspend fun hasOtherQrisProviderTransactionReference(
        provider: String,
        merchantScopeKey: String,
        providerTransactionReference: String,
        statementEntryId: Long
    ): Boolean

    @Query(
        "SELECT EXISTS(SELECT 1 FROM qris_reconciliations WHERE statementEntryId = :statementEntryId)"
    )
    suspend fun isQrisStatementEntryReconciled(statementEntryId: Long): Boolean

    @Query(
        "SELECT EXISTS(SELECT 1 FROM qris_reconciliations WHERE posTransactionId = :transactionId)"
    )
    suspend fun isPosTransactionReconciled(transactionId: Long): Boolean

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertQrisReconciliationRecordUnchecked(
        reconciliation: QrisReconciliationEntity
    ): Long

    @Query(
        """
        UPDATE sales_transactions
        SET paymentStatus = 'PAID',
            paidRupiah = totalRupiah,
            changeRupiah = 0,
            paymentConfirmedAtEpochMillis = :paymentConfirmedAtEpochMillis,
            paymentReference = :paymentReference
        WHERE id = :transactionId
          AND paymentMethod = 'QRIS_STATIC'
          AND paymentStatus = 'PENDING_VERIFICATION'
          AND (paymentReference IS NULL OR TRIM(paymentReference) = '' OR paymentReference = :paymentReference)
        """
    )
    suspend fun updatePosQrisPaymentStatusToPaid(
        transactionId: Long,
        paymentConfirmedAtEpochMillis: Long,
        paymentReference: String
    ): Int

    /**
     * Inserts the audit record and confirms the POS payment as one database transaction.
     * The unique reconciliation indexes reject reuse of either side; the conditional update
     * rejects non-QRIS payments and every transition other than PENDING_VERIFICATION -> PAID.
     */
    /**
     * Re-reads and validates both evidence rows before atomically appending the audit record
     * and transitioning the pending POS sale to PAID. The database unique indexes remain the
     * final concurrency guard for both the sale and statement-entry sides.
     *
     * Merchant compatibility is checked here whenever both the configured MID and statement
     * MID are available. A missing value is not represented as a successful merchant match;
     * the repository/rules layer remains responsible for surfacing that missing evidence.
     */
    @Transaction
    suspend fun insertQrisReconciliationRecord(
        reconciliation: QrisReconciliationEntity,
        expectedMerchantId: String? = null
    ): Long {
        require(reconciliation.posTransactionId > 0L) {
            "POS transaction ID is invalid."
        }
        require(reconciliation.statementEntryId > 0L) {
            "QRIS statement entry ID is invalid."
        }
        require(reconciliation.verificationMethod.isNotBlank()) {
            "QRIS verification method is required."
        }
        require(reconciliation.reconciledAtEpochMillis > 0L) {
            "QRIS reconciliation timestamp is invalid."
        }

        val transaction = getTransactionById(reconciliation.posTransactionId)
            ?: throw IllegalArgumentException("POS transaction does not exist.")
        require(reconciliation.reconciledAtEpochMillis >= transaction.createdAtEpochMillis) {
            "QRIS reconciliation timestamp cannot be earlier than POS transaction time."
        }
        require(transaction.paymentMethod == "QRIS_STATIC") {
            "Only QRIS transactions can be reconciled."
        }
        require(!isPosTransactionReconciled(transaction.id)) {
            "POS transaction has already been reconciled."
        }
        require(transaction.paymentStatus == "PENDING_VERIFICATION") {
            "Only pending QRIS transactions can be reconciled."
        }
        require(
            transaction.paidRupiah == 0L &&
                transaction.changeRupiah == 0L &&
                transaction.paymentConfirmedAtEpochMillis == null
        ) {
            "Pending QRIS transaction contains payment or confirmation data."
        }

        val statementEntry = getQrisStatementEntryById(reconciliation.statementEntryId)
            ?: throw IllegalArgumentException("QRIS statement entry does not exist.")
        require(statementEntry.provider.isNotBlank()) {
            "QRIS statement provider is missing."
        }
        require(statementEntry.providerTransactionReference.isNotBlank()) {
            "Provider transaction reference is required."
        }
        require(statementEntry.providerTransactionReference == statementEntry.providerTransactionReference.trim()) {
            "Provider transaction reference must be normalized."
        }
        require(statementEntry.merchantScopeKey == statementEntry.merchantId?.trim().orEmpty()) {
            "QRIS statement merchant scope is invalid."
        }
        require(statementEntry.providerTransactionStatus == "SUCCESS") {
            "Only successful provider transactions can be reconciled."
        }
        require(statementEntry.currencyCode == "IDR") {
            "Only IDR statement transactions can be reconciled."
        }
        require(statementEntry.amountRupiah > 0L && transaction.totalRupiah > 0L) {
            "QRIS statement and POS amounts must be positive."
        }
        require(transaction.totalRupiah == statementEntry.amountRupiah) {
            "Statement amount does not match the POS transaction."
        }
        require(statementEntry.providerTransactionDateEpochMillis > 0L) {
            "QRIS provider transaction date is invalid."
        }
        require(!isQrisStatementEntryReconciled(statementEntry.id)) {
            "QRIS statement entry has already been reconciled."
        }
        require(
            !hasOtherQrisProviderTransactionReference(
                provider = statementEntry.provider,
                merchantScopeKey = statementEntry.merchantScopeKey,
                providerTransactionReference = statementEntry.providerTransactionReference,
                statementEntryId = statementEntry.id
            )
        ) {
            "Provider transaction reference has already been used by another statement entry."
        }

        val configuredMerchantId = expectedMerchantId
            ?.trim()
            ?.takeIf(String::isNotEmpty)
        val statementMerchantId = statementEntry.merchantId
            ?.trim()
            ?.takeIf(String::isNotEmpty)
        if (configuredMerchantId != null && statementMerchantId != null) {
            require(configuredMerchantId.equals(statementMerchantId, ignoreCase = true)) {
                "Statement merchant ID does not match the configured QRIS merchant ID."
            }
        }

        val reconciliationId = insertQrisReconciliationRecordUnchecked(reconciliation)
        val updatedRows = updatePosQrisPaymentStatusToPaid(
            transactionId = transaction.id,
            paymentConfirmedAtEpochMillis = reconciliation.reconciledAtEpochMillis,
            paymentReference = statementEntry.providerTransactionReference
        )
        check(updatedRows == 1) {
            "QRIS payment could not transition from PENDING_VERIFICATION to PAID."
        }
        return reconciliationId
    }

    @Query(
        """
        SELECT
            reconciliation.id AS reconciliationId,
            sale.id AS posTransactionId,
            sale.transactionNumber AS transactionNumber,
            sale.createdAtEpochMillis AS transactionCreatedAtEpochMillis,
            sale.totalRupiah AS totalRupiah,
            sale.paymentStatus AS paymentStatus,
            sale.paymentReference AS paymentReference,
            entry.id AS statementEntryId,
            entry.provider AS provider,
            entry.providerTransactionReference AS providerTransactionReference,
            entry.rrn AS rrn,
            entry.merchantId AS merchantId,
            entry.amountRupiah AS amountRupiah,
            entry.currencyCode AS currencyCode,
            entry.providerTransactionDateEpochMillis AS providerTransactionDateEpochMillis,
            entry.providerTransactionStatus AS providerTransactionStatus,
            entry.originalProviderStatusText AS originalProviderStatusText,
            reconciliation.verificationMethod AS verificationMethod,
            reconciliation.reconciledAtEpochMillis AS reconciledAtEpochMillis,
            reconciliation.reconciledByLabel AS reconciledByLabel,
            batch.id AS batchId,
            batch.sourceType AS sourceType,
            batch.fileName AS fileName,
            batch.importedAtEpochMillis AS importedAtEpochMillis
        FROM qris_reconciliations AS reconciliation
        INNER JOIN sales_transactions AS sale
            ON sale.id = reconciliation.posTransactionId
        INNER JOIN qris_statement_entries AS entry
            ON entry.id = reconciliation.statementEntryId
        INNER JOIN qris_statement_batches AS batch
            ON batch.id = entry.batchId
           AND batch.provider = entry.provider
        ORDER BY reconciliation.reconciledAtEpochMillis DESC, reconciliation.id DESC
        """
    )
    suspend fun getQrisReconciliationHistoryWithDetails():
        List<QrisReconciliationHistoryProjection>

    @Query(
        """
        SELECT
            reconciliation.id AS reconciliationId,
            sale.id AS posTransactionId,
            sale.transactionNumber AS transactionNumber,
            sale.createdAtEpochMillis AS transactionCreatedAtEpochMillis,
            sale.totalRupiah AS totalRupiah,
            sale.paymentStatus AS paymentStatus,
            sale.paymentReference AS paymentReference,
            entry.id AS statementEntryId,
            entry.provider AS provider,
            entry.providerTransactionReference AS providerTransactionReference,
            entry.rrn AS rrn,
            entry.merchantId AS merchantId,
            entry.amountRupiah AS amountRupiah,
            entry.currencyCode AS currencyCode,
            entry.providerTransactionDateEpochMillis AS providerTransactionDateEpochMillis,
            entry.providerTransactionStatus AS providerTransactionStatus,
            entry.originalProviderStatusText AS originalProviderStatusText,
            reconciliation.verificationMethod AS verificationMethod,
            reconciliation.reconciledAtEpochMillis AS reconciledAtEpochMillis,
            reconciliation.reconciledByLabel AS reconciledByLabel,
            batch.id AS batchId,
            batch.sourceType AS sourceType,
            batch.fileName AS fileName,
            batch.importedAtEpochMillis AS importedAtEpochMillis
        FROM qris_reconciliations AS reconciliation
        INNER JOIN sales_transactions AS sale
            ON sale.id = reconciliation.posTransactionId
        INNER JOIN qris_statement_entries AS entry
            ON entry.id = reconciliation.statementEntryId
        INNER JOIN qris_statement_batches AS batch
            ON batch.id = entry.batchId
           AND batch.provider = entry.provider
        ORDER BY reconciliation.reconciledAtEpochMillis DESC, reconciliation.id DESC
        """
    )
    fun observeQrisReconciliationHistoryWithDetails():
        Flow<List<QrisReconciliationHistoryProjection>>

    @Query(
        """
        SELECT * FROM qris_reconciliations
        ORDER BY reconciledAtEpochMillis DESC, id DESC
        """
    )
    suspend fun getQrisReconciliationHistory(): List<QrisReconciliationEntity>

    /**
     * QRIS backup reads preserve identifiers and audit links. Restore must insert batches,
     * then statement entries, then reconciliation records.
     */
    @Query("SELECT * FROM qris_statement_batches ORDER BY id ASC")
    suspend fun getAllQrisStatementBatchesForBackup(): List<QrisStatementBatchEntity>

    @Query("SELECT * FROM qris_statement_entries ORDER BY id ASC")
    suspend fun getAllQrisStatementEntriesForBackup(): List<QrisStatementEntryEntity>

    @Query("SELECT * FROM qris_reconciliations ORDER BY id ASC")
    suspend fun getAllQrisReconciliationsForBackup(): List<QrisReconciliationEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertQrisStatementBatchesForRestore(rows: List<QrisStatementBatchEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertQrisStatementEntriesForRestore(rows: List<QrisStatementEntryEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertQrisReconciliationsForRestore(rows: List<QrisReconciliationEntity>)

    /**
     * Call these delete operations in child-to-parent order inside one restore transaction:
     * reconciliation records, statement entries, then statement batches.
     */
    @Query("DELETE FROM qris_reconciliations")
    suspend fun deleteAllQrisReconciliationsForRestore()

    @Query("DELETE FROM qris_statement_entries")
    suspend fun deleteAllQrisStatementEntriesForRestore()

    @Query("DELETE FROM qris_statement_batches")
    suspend fun deleteAllQrisStatementBatchesForRestore()

    @Query("SELECT COALESCE(SUM(totalRupiah), 0) FROM sales_transactions WHERE paymentStatus = 'PAID' AND createdAtEpochMillis >= :startInclusive AND createdAtEpochMillis < :endExclusive")
    fun observeSalesBetween(startInclusive: Long, endExclusive: Long): Flow<Long>

    @Query("SELECT COUNT(*) FROM sales_transactions WHERE paymentStatus = 'PAID' AND createdAtEpochMillis >= :startInclusive AND createdAtEpochMillis < :endExclusive")
    fun observeTransactionCountBetween(startInclusive: Long, endExclusive: Long): Flow<Long>

    @Query(
        """
        SELECT
            COUNT(*) AS transactionCount,
            COALESCE(SUM(totalRupiah), 0) AS totalRupiah
        FROM sales_transactions
        WHERE paymentMethod IN ('QRIS_STATIC', 'PERSONAL_QRIS_TRANSFER')
          AND paymentStatus = 'PENDING_VERIFICATION'
        """
    )
    fun observePendingQrisSummary(): Flow<PendingQrisSummaryProjection>

    /**
     * Aggregates sales after discount and before tax. The indexed timestamp predicate stays
     * sargable; localtime is used only for the day grouping. Splitting the cutoff day into two
     * segments permits exact partial-period comparison without a query per displayed candle.
     */
    @Query(
        """
        SELECT
            COALESCE(strftime('%Y-%m-%d', createdAtEpochMillis / 1000, 'unixepoch', 'localtime'), '') AS localDate,
            CASE WHEN createdAtEpochMillis < :comparisonCutoffEpochMillis THEN 0 ELSE 1 END AS cutoffSegment,
            COALESCE(SUM(subtotalRupiah - discountRupiah), 0) AS salesAmountRupiah,
            COUNT(*) AS transactionCount
        FROM sales_transactions
        WHERE createdAtEpochMillis >= :startInclusive
          AND createdAtEpochMillis < :endExclusive
          AND paymentStatus = 'PAID'
        GROUP BY
            COALESCE(strftime('%Y-%m-%d', createdAtEpochMillis / 1000, 'unixepoch', 'localtime'), ''),
            CASE WHEN createdAtEpochMillis < :comparisonCutoffEpochMillis THEN 0 ELSE 1 END
        ORDER BY localDate ASC, cutoffSegment ASC
        """
    )
    fun observeDailySalesGrowthBetween(
        startInclusive: Long,
        endExclusive: Long,
        comparisonCutoffEpochMillis: Long
    ): Flow<List<DailySalesGrowthProjection>>

    @Query("SELECT * FROM transaction_items WHERE transactionId = :transactionId ORDER BY id ASC")
    suspend fun getTransactionItems(transactionId: Long): List<TransactionItemEntity>

    @Insert
    suspend fun insertTransaction(transaction: SalesTransactionEntity): Long

    @Insert
    suspend fun insertTransactionItems(items: List<TransactionItemEntity>)

    @Query("UPDATE products SET stockQuantity = stockQuantity - :quantity WHERE id = :productId AND stockQuantity >= :quantity")
    suspend fun decrementStockIfAvailable(productId: Long, quantity: Long): Int

    // Inventory acquisition and exact carrying value.
    @Query("SELECT * FROM inventory_purchases ORDER BY purchasedAtEpochMillis DESC, id DESC")
    fun observePurchases(): Flow<List<InventoryPurchaseEntity>>

    @Insert
    suspend fun insertPurchase(purchase: InventoryPurchaseEntity): Long

    @Insert
    suspend fun insertPurchaseItems(items: List<InventoryPurchaseItemEntity>)

    @Query("UPDATE products SET stockQuantity = :stockQuantity, inventoryValueRupiah = :inventoryValueRupiah WHERE id = :productId")
    suspend fun updateProductInventory(
        productId: Long,
        stockQuantity: Long,
        inventoryValueRupiah: Long?
    ): Int

    // Expenses are voided, never physically deleted.
    @Query("SELECT * FROM operating_expenses WHERE incurredAtEpochMillis >= :startInclusive AND incurredAtEpochMillis < :endExclusive ORDER BY incurredAtEpochMillis DESC, id DESC")
    fun observeOperatingExpensesBetween(
        startInclusive: Long,
        endExclusive: Long
    ): Flow<List<OperatingExpenseEntity>>

    @Insert
    suspend fun insertOperatingExpense(expense: OperatingExpenseEntity): Long

    @Query("""
        UPDATE operating_expenses
        SET category = :category,
            description = :description,
            amountRupiah = :amountRupiah,
            incurredAtEpochMillis = :incurredAtEpochMillis,
            updatedAtEpochMillis = :updatedAtEpochMillis
        WHERE id = :expenseId AND isVoided = 0
    """)
    suspend fun updateOperatingExpense(
        expenseId: Long,
        category: String,
        description: String?,
        amountRupiah: Long,
        incurredAtEpochMillis: Long,
        updatedAtEpochMillis: Long
    ): Int

    @Query("""
        UPDATE operating_expenses
        SET isVoided = 1, updatedAtEpochMillis = :updatedAtEpochMillis
        WHERE id = :expenseId AND isVoided = 0
    """)
    suspend fun voidOperatingExpense(
        expenseId: Long,
        updatedAtEpochMillis: Long
    ): Int

    // Opening balance, baseline valuation, and inventory shrinkage.
    @Insert
    suspend fun insertInventoryAdjustment(adjustment: InventoryAdjustmentEntity): Long

    @Query("UPDATE products SET stockQuantity = stockQuantity - :quantity, inventoryValueRupiah = :inventoryValueRupiah WHERE id = :productId AND stockQuantity >= :quantity")
    suspend fun reduceInventoryForLoss(
        productId: Long,
        quantity: Long,
        inventoryValueRupiah: Long?
    ): Int

    @Query("SELECT EXISTS(SELECT 1 FROM sales_returns WHERE returnNumber = :returnNumber)")
    suspend fun salesReturnNumberExists(returnNumber: String): Boolean

    // Sales return uses original item snapshots and cumulative partial-return allocation.
    @Query("SELECT COALESCE(SUM(quantity), 0) FROM sales_return_items WHERE sourceTransactionItemId = :itemId")
    suspend fun getReturnedQuantity(itemId: Long): Long

    @Query("SELECT COALESCE(SUM(quantity), 0) FROM sales_return_items WHERE sourceTransactionItemId = :itemId AND restocked = 1")
    suspend fun getRestockedReturnQuantity(itemId: Long): Long

    @Query("SELECT COALESCE(SUM(salesReversalRupiah), 0) FROM sales_return_items WHERE sourceTransactionItemId = :itemId")
    suspend fun getReturnedSalesReversal(itemId: Long): Long

    @Query("SELECT COALESCE(SUM(taxReversalRupiah), 0) FROM sales_return_items WHERE sourceTransactionItemId = :itemId")
    suspend fun getReturnedTaxReversal(itemId: Long): Long

    @Query("SELECT COALESCE(SUM(lineCostReversalRupiah), 0) FROM sales_return_items WHERE sourceTransactionItemId = :itemId")
    suspend fun getReturnedCostReversal(itemId: Long): Long

    @Insert
    suspend fun insertSalesReturn(saleReturn: SalesReturnEntity): Long

    @Insert
    suspend fun insertSalesReturnItems(items: List<SalesReturnItemEntity>)

    /**
     * All rows in sales_transactions are committed checkouts: the schema has no draft/void state.
     * The sale timestamp, rather than any mutable product timestamp, selects period eligibility.
     */
    @Query(
        """
        SELECT
            st.id AS transactionId,
            st.createdAtEpochMillis AS transactionCreatedAtEpochMillis,
            st.subtotalRupiah AS transactionSubtotalRupiah,
            st.discountRupiah AS transactionDiscountRupiah,
            ti.id AS transactionItemId,
            ti.productId AS productId,
            ti.productNameSnapshot AS productNameSnapshot,
            ti.quantity AS quantity,
            ti.lineTotalRupiah AS lineTotalRupiah,
            ti.lineDiscountRupiah AS lineDiscountRupiah,
            ti.lineCostRupiah AS lineCostRupiah,
            ti.unitCostRupiah AS unitCostRupiah,
            ti.costingUnitBasisSnapshot AS costingUnitBasisSnapshot
        FROM sales_transactions AS st
        INNER JOIN transaction_items AS ti ON ti.transactionId = st.id
        WHERE st.createdAtEpochMillis >= :startInclusive
          AND st.createdAtEpochMillis < :endExclusive
          AND st.paymentStatus = 'PAID'
        ORDER BY st.createdAtEpochMillis ASC, st.id ASC, ti.id ASC
        """
    )
    fun observeProfitSaleLinesBetween(
        startInclusive: Long,
        endExclusive: Long
    ): Flow<List<ProfitSaleLineProjection>>

    /**
     * Returns use their own recorded timestamp. Joining only the return rows avoids re-importing
     * the original sale into a period when an older sale is returned today.
     */
    @Query(
        """
        SELECT
            sri.id AS returnItemId,
            sr.id AS returnId,
            sr.createdAtEpochMillis AS returnCreatedAtEpochMillis,
            sr.sourceTransactionId AS sourceTransactionId,
            sri.sourceTransactionItemId AS sourceTransactionItemId,
            sri.productId AS productId,
            sri.productNameSnapshot AS productNameSnapshot,
            sri.quantity AS quantity,
            sri.salesReversalRupiah AS salesReversalRupiah,
            sri.lineCostReversalRupiah AS costReversalRupiah,
            sri.restocked AS restocked,
            CASE WHEN sourceItem.lineCostRupiah IS NULL THEN 0 ELSE 1 END AS sourceHppKnown
        FROM sales_returns AS sr
        INNER JOIN sales_return_items AS sri ON sri.returnId = sr.id
        LEFT JOIN transaction_items AS sourceItem ON sourceItem.id = sri.sourceTransactionItemId
        INNER JOIN sales_transactions AS sourceSale ON sourceSale.id = sr.sourceTransactionId
        WHERE sr.createdAtEpochMillis >= :startInclusive
          AND sr.createdAtEpochMillis < :endExclusive
          AND sourceSale.paymentStatus = 'PAID'
        ORDER BY sr.createdAtEpochMillis ASC, sr.id ASC, sri.id ASC
        """
    )
    fun observeProfitReturnsBetween(
        startInclusive: Long,
        endExclusive: Long
    ): Flow<List<ProfitReturnProjection>>

    @Query(
        """
        SELECT id, category, amountRupiah, incurredAtEpochMillis
        FROM operating_expenses
        WHERE incurredAtEpochMillis >= :startInclusive
          AND incurredAtEpochMillis < :endExclusive
          AND isVoided = 0
        ORDER BY incurredAtEpochMillis ASC, id ASC
        """
    )
    fun observeProfitExpensesBetween(
        startInclusive: Long,
        endExclusive: Long
    ): Flow<List<ProfitExpenseProjection>>

    // P&L is based on exact line-cost snapshots; unit average rounding is never multiplied back.
    @Query(
        """
        SELECT
            COALESCE((SELECT SUM(subtotalRupiah) FROM sales_transactions
                WHERE createdAtEpochMillis >= :startInclusive AND createdAtEpochMillis < :endExclusive
                  AND paymentStatus = 'PAID'), 0) AS grossSalesRupiah,
            COALESCE((SELECT SUM(discountRupiah) FROM sales_transactions
                WHERE createdAtEpochMillis >= :startInclusive AND createdAtEpochMillis < :endExclusive
                  AND paymentStatus = 'PAID'), 0) AS discountRupiah,
            COALESCE((SELECT SUM(sr.salesReversalRupiah) FROM sales_returns sr
                INNER JOIN sales_transactions sourceSale ON sourceSale.id = sr.sourceTransactionId
                WHERE sr.createdAtEpochMillis >= :startInclusive AND sr.createdAtEpochMillis < :endExclusive
                  AND sourceSale.paymentStatus = 'PAID'), 0) AS salesReturnRupiah,
            COALESCE((SELECT SUM(ti.lineCostRupiah) FROM transaction_items ti
                INNER JOIN sales_transactions st ON st.id = ti.transactionId
                WHERE st.createdAtEpochMillis >= :startInclusive AND st.createdAtEpochMillis < :endExclusive
                  AND st.paymentStatus = 'PAID'
                  AND ti.lineCostRupiah IS NOT NULL), 0) AS grossHppRupiah,
            COALESCE((SELECT SUM(sr.costReversalRupiah) FROM sales_returns sr
                INNER JOIN sales_transactions sourceSale ON sourceSale.id = sr.sourceTransactionId
                WHERE sr.createdAtEpochMillis >= :startInclusive AND sr.createdAtEpochMillis < :endExclusive
                  AND sourceSale.paymentStatus = 'PAID'), 0) AS returnCostRupiah,
            COALESCE((SELECT SUM(amountRupiah) FROM operating_expenses
                WHERE incurredAtEpochMillis >= :startInclusive AND incurredAtEpochMillis < :endExclusive
                  AND isVoided = 0), 0) AS operatingExpenseRupiah,
            COALESCE((SELECT SUM(financialLossRupiah) FROM inventory_adjustments
                WHERE createdAtEpochMillis >= :startInclusive AND createdAtEpochMillis < :endExclusive
                  AND adjustmentType = 'LOSS'), 0) AS inventoryLossRupiah,
            (SELECT COUNT(financialLossRupiah) FROM inventory_adjustments
                WHERE createdAtEpochMillis >= :startInclusive AND createdAtEpochMillis < :endExclusive
                  AND adjustmentType = 'LOSS') AS knownInventoryLossRecordCount,
            (SELECT COUNT(*) FROM sales_transactions
                WHERE createdAtEpochMillis >= :startInclusive AND createdAtEpochMillis < :endExclusive
                  AND paymentStatus = 'PAID') AS transactionCount,
            COALESCE((SELECT SUM(ti.quantity) FROM transaction_items ti
                INNER JOIN sales_transactions st ON st.id = ti.transactionId
                WHERE st.createdAtEpochMillis >= :startInclusive AND st.createdAtEpochMillis < :endExclusive
                  AND st.paymentStatus = 'PAID'
                  AND ti.lineCostRupiah IS NULL), 0)
              + COALESCE((SELECT SUM(sri.quantity) FROM sales_return_items sri
                INNER JOIN sales_returns sr ON sr.id = sri.returnId
                INNER JOIN transaction_items sourceItem ON sourceItem.id = sri.sourceTransactionItemId
                INNER JOIN sales_transactions sourceSale ON sourceSale.id = sourceItem.transactionId
                WHERE sr.createdAtEpochMillis >= :startInclusive AND sr.createdAtEpochMillis < :endExclusive
                  AND sourceSale.paymentStatus = 'PAID'
                  AND sourceItem.lineCostRupiah IS NULL
                  AND (sourceSale.createdAtEpochMillis < :startInclusive
                       OR sourceSale.createdAtEpochMillis >= :endExclusive)), 0) AS unknownCostQuantity,
            COALESCE((SELECT SUM(quantity) FROM inventory_adjustments
                WHERE createdAtEpochMillis >= :startInclusive AND createdAtEpochMillis < :endExclusive
                  AND adjustmentType = 'LOSS' AND financialLossRupiah IS NULL), 0) AS unknownInventoryLossQuantity
        """
    )
    fun observeProfitLossBetween(
        startInclusive: Long,
        endExclusive: Long
    ): Flow<ProfitLossProjection>

    /**
     * Timestamp-bearing LOSS facts for local-day trend attribution. The selected period is
     * bounded in SQL; grouping is intentionally left to the repository so it can use the
     * same injected merchant TimeZone as sales, returns, and expenses.
     */
    @Query(
        """
        SELECT id, createdAtEpochMillis, quantity, financialLossRupiah
        FROM inventory_adjustments
        WHERE createdAtEpochMillis >= :startInclusive
          AND createdAtEpochMillis < :endExclusive
          AND adjustmentType = 'LOSS'
        ORDER BY createdAtEpochMillis ASC, id ASC
        """
    )
    fun observeProfitInventoryLossEventsBetween(
        startInclusive: Long,
        endExclusive: Long
    ): Flow<List<ProfitInventoryLossEventProjection>>

    // Backup/restore must preserve the full stock, cost, expense, and return ledger.
    @Query("SELECT * FROM inventory_purchases ORDER BY id ASC")
    suspend fun getAllPurchasesForBackup(): List<InventoryPurchaseEntity>

    @Query("SELECT * FROM inventory_purchase_items ORDER BY id ASC")
    suspend fun getAllPurchaseItemsForBackup(): List<InventoryPurchaseItemEntity>

    @Query("SELECT * FROM operating_expenses ORDER BY id ASC")
    suspend fun getAllOperatingExpensesForBackup(): List<OperatingExpenseEntity>

    @Query("SELECT * FROM inventory_adjustments ORDER BY id ASC")
    suspend fun getAllInventoryAdjustmentsForBackup(): List<InventoryAdjustmentEntity>

    @Query("SELECT * FROM sales_returns ORDER BY id ASC")
    suspend fun getAllSalesReturnsForBackup(): List<SalesReturnEntity>

    @Query("SELECT * FROM sales_return_items ORDER BY id ASC")
    suspend fun getAllSalesReturnItemsForBackup(): List<SalesReturnItemEntity>

    @Query("DELETE FROM sales_return_items")
    suspend fun deleteAllSalesReturnItems()

    @Query("DELETE FROM sales_returns")
    suspend fun deleteAllSalesReturns()

    @Query("DELETE FROM inventory_purchase_items")
    suspend fun deleteAllPurchaseItems()

    @Query("DELETE FROM inventory_purchases")
    suspend fun deleteAllPurchases()

    @Query("DELETE FROM operating_expenses")
    suspend fun deleteAllOperatingExpenses()

    @Query("DELETE FROM inventory_adjustments")
    suspend fun deleteAllInventoryAdjustments()

    @Insert
    suspend fun insertPurchasesForBackup(rows: List<InventoryPurchaseEntity>)

    @Insert
    suspend fun insertPurchaseItemsForBackup(rows: List<InventoryPurchaseItemEntity>)

    @Insert
    suspend fun insertOperatingExpensesForBackup(rows: List<OperatingExpenseEntity>)

    @Insert
    suspend fun insertInventoryAdjustmentsForBackup(rows: List<InventoryAdjustmentEntity>)

    @Insert
    suspend fun insertSalesReturnsForBackup(rows: List<SalesReturnEntity>)

    @Insert
    suspend fun insertSalesReturnItemsForBackup(rows: List<SalesReturnItemEntity>)
}
