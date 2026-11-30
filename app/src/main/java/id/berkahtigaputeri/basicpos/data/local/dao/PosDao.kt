package id.berkahtigaputeri.basicpos.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.Transaction
import id.berkahtigaputeri.basicpos.data.local.entity.CategoryEntity
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import id.berkahtigaputeri.basicpos.data.local.entity.SalesTransactionEntity
import id.berkahtigaputeri.basicpos.data.local.entity.StoreProfileEntity
import id.berkahtigaputeri.basicpos.data.local.entity.TransactionItemEntity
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

/** Current products with matched item sales inside a bounded transaction-time window. */
data class ProductSalesVelocityProjection(
    val productId: Long,
    val productName: String,
    val sku: String?,
    val currentStockQuantity: Long,
    val unitsSold: Long,
    val distinctSalesDates: Long
)

@Dao
interface PosDao {
    @Query("SELECT COUNT(*) FROM products")
    fun observeProductCount(): Flow<Long>

    @Query("SELECT COUNT(*) FROM products")
    suspend fun getProductCountOnce(): Long

    @Insert
    suspend fun insertSampleProducts(rows: List<ProductEntity>)

    @Query("SELECT COUNT(*) FROM sales_transactions")
    fun observeTransactionCount(): Flow<Long>

    @Query("SELECT MIN(createdAtEpochMillis) FROM sales_transactions")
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

    @Query("SELECT * FROM products WHERE sku = :sku LIMIT 1")
    suspend fun getProductBySku(sku: String): ProductEntity?

    /**
     * Room @Upsert uses SQLite's REPLACE behavior for conflicting unique indexes.
     * Check secondary identifiers inside the same write transaction so a duplicate barcode/SKU
     * cannot silently replace an unrelated product row.
     */
    @Transaction
    suspend fun upsertProductWithUniqueIdentifiers(product: ProductEntity) {
        val duplicateSku = product.sku?.let { getProductBySku(it) }
        require(duplicateSku == null || duplicateSku.id == product.id) {
            "SKU sudah digunakan oleh produk lain."
        }

        val duplicateBarcode = product.barcode?.let { getProductByBarcode(it) }
        require(duplicateBarcode == null || duplicateBarcode.id == product.id) {
            "Barcode sudah digunakan oleh produk lain."
        }

        upsertProduct(product)
    }

    @Delete
    suspend fun deleteProduct(product: ProductEntity)

    @Query("SELECT * FROM sales_transactions ORDER BY createdAtEpochMillis DESC LIMIT :limit")
    fun observeRecentTransactions(limit: Int): Flow<List<SalesTransactionEntity>>

    @Query("""SELECT * FROM sales_transactions
        WHERE :query = '' OR transactionNumber LIKE '%' || :query || '%' COLLATE NOCASE
        ORDER BY createdAtEpochMillis DESC""")
    fun observeTransactions(query: String): Flow<List<SalesTransactionEntity>>

    @Query("SELECT * FROM sales_transactions WHERE id = :transactionId LIMIT 1")
    suspend fun getTransactionById(transactionId: Long): SalesTransactionEntity?

    @Query("SELECT COALESCE(SUM(totalRupiah), 0) FROM sales_transactions WHERE createdAtEpochMillis >= :startInclusive AND createdAtEpochMillis < :endExclusive")
    fun observeSalesBetween(startInclusive: Long, endExclusive: Long): Flow<Long>

    @Query("SELECT COUNT(*) FROM sales_transactions WHERE createdAtEpochMillis >= :startInclusive AND createdAtEpochMillis < :endExclusive")
    fun observeTransactionCountBetween(startInclusive: Long, endExclusive: Long): Flow<Long>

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
}
