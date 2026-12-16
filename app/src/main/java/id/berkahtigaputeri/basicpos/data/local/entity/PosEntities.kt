package id.berkahtigaputeri.basicpos.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "store_profile")
data class StoreProfileEntity(
    @PrimaryKey val id: Int = 1,
    val storeName: String,
    val ownerName: String? = null,
    val address: String? = null,
    val phoneNumber: String? = null,
    val receiptFooter: String? = null,
    val updatedAtEpochMillis: Long
)

@Entity(tableName = "categories", indices = [Index(value = ["name"], unique = true)])
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAtEpochMillis: Long
)

@Entity(
    tableName = "products",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["categoryId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["categoryId"]),
        Index(value = ["sku"], unique = true),
        Index(value = ["barcode"], unique = true)
    ]
)
data class ProductEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val sku: String? = null,
    val barcode: String? = null,
    val priceRupiah: Long,
    val stockQuantity: Long,
    val categoryId: Long? = null,
    val updatedAtEpochMillis: Long,
    /** Exact carrying value of current inventory; null means legacy stock is not yet valued. */
    val inventoryValueRupiah: Long? = null
)

@Entity(
    tableName = "sales_transactions",
    indices = [
        Index(value = ["transactionNumber"], unique = true),
        Index(value = ["createdAtEpochMillis"])
    ]
)
data class SalesTransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val transactionNumber: String,
    val createdAtEpochMillis: Long,
    val subtotalRupiah: Long,
    val discountRupiah: Long,
    val taxRupiah: Long,
    val totalRupiah: Long,
    val paidRupiah: Long,
    val changeRupiah: Long,
    val storeNameSnapshot: String? = null,
    val storeOwnerSnapshot: String? = null,
    val storeAddressSnapshot: String? = null,
    val storePhoneSnapshot: String? = null,
    val receiptFooterSnapshot: String? = null,
    @ColumnInfo(defaultValue = "'CASH'") val paymentMethod: String = "CASH",
    val paymentReference: String? = null,
    val paymentConfirmedAtEpochMillis: Long? = null,
    @ColumnInfo(defaultValue = "'PAID'") val paymentStatus: String = "PAID"
)

@Entity(
    tableName = "transaction_items",
    foreignKeys = [
        ForeignKey(
            entity = SalesTransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["transactionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["transactionId"]), Index(value = ["productId"])]
)
data class TransactionItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val transactionId: Long,
    /** Non-FK reference preserves historical receipt lines after product deletion. */
    val productId: Long? = null,
    val productNameSnapshot: String,
    val skuSnapshot: String? = null,
    val unitPriceRupiah: Long,
    val quantity: Long,
    val lineTotalRupiah: Long,
    /** Exact total cost released from inventory; null denotes unknown legacy stock cost. */
    val lineCostRupiah: Long? = null,
    /** Rounded informational unit cost only; never used as the accounting HPP basis. */
    val unitCostRupiah: Long? = null,
    val lineDiscountRupiah: Long? = null,
    val lineTaxRupiah: Long? = null,
    /** Explicit stock-unit costing basis captured with the immutable historical line HPP. */
    val costingUnitBasisSnapshot: String? = null
)

@Entity(
    tableName = "inventory_purchases",
    indices = [
        Index(value = ["purchaseNumber"], unique = true),
        Index(value = ["purchasedAtEpochMillis"])
    ]
)
data class InventoryPurchaseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val purchaseNumber: String,
    val supplierName: String? = null,
    val purchasedAtEpochMillis: Long,
    val subtotalRupiah: Long,
    val additionalCostRupiah: Long,
    val totalCostRupiah: Long,
    val note: String? = null
)

@Entity(
    tableName = "inventory_purchase_items",
    foreignKeys = [
        ForeignKey(
            entity = InventoryPurchaseEntity::class,
            parentColumns = ["id"],
            childColumns = ["purchaseId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["purchaseId"]), Index(value = ["productId"])]
)
data class InventoryPurchaseItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val purchaseId: Long,
    val productId: Long?,
    val productNameSnapshot: String,
    val skuSnapshot: String? = null,
    val quantity: Long,
    val unitPurchaseCostRupiah: Long,
    val lineSubtotalRupiah: Long,
    val allocatedAdditionalCostRupiah: Long,
    val inventoryValueAfterRupiah: Long
)

@Entity(
    tableName = "operating_expenses",
    indices = [Index(value = ["incurredAtEpochMillis"]), Index(value = ["category"])]
)
data class OperatingExpenseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val category: String,
    val description: String?,
    val amountRupiah: Long,
    val incurredAtEpochMillis: Long,
    val isVoided: Boolean = false,
    /** Null on pre-v6 records because their actual audit timestamps are unknown. */
    val createdAtEpochMillis: Long? = null,
    val updatedAtEpochMillis: Long? = null
)

@Entity(
    tableName = "inventory_adjustments",
    indices = [Index(value = ["createdAtEpochMillis"]), Index(value = ["productId"])]
)
data class InventoryAdjustmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val productId: Long?,
    val productNameSnapshot: String,
    /** OPENING, STOCK_BASELINE, COST_BASELINE, COST_REVALUATION or LOSS. */
    val adjustmentType: String,
    val quantity: Long,
    val inventoryValueChangeRupiah: Long?,
    val financialLossRupiah: Long?,
    val note: String?,
    val createdAtEpochMillis: Long,
    /** Previous total carrying value; NULL when it was not known or not applicable. */
    val previousInventoryValueRupiah: Long? = null,
    /** Next total carrying value; NULL when the valuation was explicitly cleared or unknown. */
    val nextInventoryValueRupiah: Long? = null
)

@Entity(
    tableName = "sales_returns",
    foreignKeys = [
        ForeignKey(
            entity = SalesTransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sourceTransactionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["returnNumber"], unique = true),
        Index(value = ["sourceTransactionId"]),
        Index(value = ["createdAtEpochMillis"])
    ]
)
data class SalesReturnEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val returnNumber: String,
    val sourceTransactionId: Long,
    val createdAtEpochMillis: Long,
    val salesReversalRupiah: Long,
    val taxReversalRupiah: Long,
    /**
     * Tender-neutral calculated sales/tax reversal. The legacy SQLite column name is retained
     * for installed-database compatibility; it never represents payout tender or completion.
     */
    @ColumnInfo(name = "refundCashRupiah") val refundAmountRupiah: Long,
    val costReversalRupiah: Long,
    val note: String? = null
)

@Entity(
    tableName = "sales_return_items",
    foreignKeys = [
        ForeignKey(
            entity = SalesReturnEntity::class,
            parentColumns = ["id"],
            childColumns = ["returnId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = TransactionItemEntity::class,
            parentColumns = ["id"],
            childColumns = ["sourceTransactionItemId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["returnId"]), Index(value = ["sourceTransactionItemId"])]
)
data class SalesReturnItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val returnId: Long,
    val sourceTransactionItemId: Long,
    val productId: Long?,
    val productNameSnapshot: String,
    val quantity: Long,
    val salesReversalRupiah: Long,
    val taxReversalRupiah: Long,
    val lineCostReversalRupiah: Long?,
    val restocked: Boolean
)
