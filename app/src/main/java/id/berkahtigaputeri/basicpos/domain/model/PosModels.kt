package id.berkahtigaputeri.basicpos.domain.model

data class Product(
    val id: Long = 0,
    val name: String,
    val sku: String? = null,
    val barcode: String? = null,
    val priceRupiah: Long,
    val stockQuantity: Long,
    val categoryId: Long? = null,
    val inventoryValueRupiah: Long? = null,
    /** Write-only per-unit input; persisted inventory value remains the sole costing source. */
    val inputAverageCostRupiah: Long? = null,
    /** True only when the editor explicitly changed or cleared the current HPP field. */
    val currentUnitCostInputChanged: Boolean = false
) {
    /** Nullable current unit HPP derived from exact carrying value; null remains unknown. */
    val currentUnitCostRupiah: Long?
        get() = inventoryValueRupiah?.let {
            InventoryCostingCalculator.averageCost(it, stockQuantity)
        }

    /** Backward-compatible alias used by the existing product form. */
    val averageCostRupiah: Long?
        get() = currentUnitCostRupiah
}

data class Category(val id: Long = 0, val name: String)

data class StoreProfile(
    val storeName: String,
    val ownerName: String? = null,
    val address: String? = null,
    val phoneNumber: String? = null,
    val receiptFooter: String? = null
)

enum class PaymentMethod(val storageValue: String, val label: String) {
    CASH("CASH", "Tunai"),
    QRIS_STATIC("QRIS_STATIC", "QRIS Statis"),
    PERSONAL_QRIS_TRANSFER(
        "PERSONAL_QRIS_TRANSFER",
        "QRIS Transfer Pribadi (Eksperimental)"
    );

    companion object {
        fun fromStorage(value: String): PaymentMethod =
            entries.firstOrNull { it.storageValue == value } ?: CASH
    }
}

enum class PaymentStatus {
    PAID,
    PENDING_VERIFICATION
}

data class StaticQrisConfiguration(
    val enabled: Boolean = false,
    val merchantName: String = "",
    val qrImagePath: String? = null,
    val merchantId: String? = null
) {
    val isConfigured: Boolean
        get() = merchantName.isNotBlank() && !qrImagePath.isNullOrBlank()
}

data class SaleSummary(
    val id: Long,
    val transactionNumber: String,
    val createdAtEpochMillis: Long,
    val subtotalRupiah: Long,
    val discountRupiah: Long,
    val taxRupiah: Long,
    val totalRupiah: Long,
    val paidRupiah: Long,
    val changeRupiah: Long,
    val paymentMethod: PaymentMethod = PaymentMethod.CASH,
    val paymentReference: String? = null,
    val paymentConfirmedAtEpochMillis: Long? = null,
    val paymentStatus: PaymentStatus = PaymentStatus.PAID
) {
    init {
        require(
            paymentStatus != PaymentStatus.PENDING_VERIFICATION ||
                (
                    (paymentMethod == PaymentMethod.QRIS_STATIC ||
                        paymentMethod == PaymentMethod.PERSONAL_QRIS_TRANSFER) &&
                        paidRupiah == 0L &&
                        changeRupiah == 0L &&
                        paymentConfirmedAtEpochMillis == null
                    )
        ) {
            "QRIS pending harus tanpa pembayaran tercatat atau konfirmasi kasir."
        }
        require(
            paymentMethod != PaymentMethod.PERSONAL_QRIS_TRANSFER ||
                paymentStatus != PaymentStatus.PAID ||
                paymentConfirmedAtEpochMillis != null
        ) {
            "QRIS Transfer Pribadi hanya dapat berstatus lunas setelah konfirmasi kasir tercatat."
        }
    }
}

data class SaleItem(
    val productId: Long?,
    val productName: String,
    val sku: String?,
    val unitPriceRupiah: Long,
    val quantity: Long,
    val lineTotalRupiah: Long,
    val id: Long = 0,
    val lineCostRupiah: Long? = null,
    val unitCostRupiah: Long? = null,
    val lineDiscountRupiah: Long = 0,
    val lineTaxRupiah: Long = 0,
    val returnedQuantity: Long = 0,
    val costingUnitBasisSnapshot: String? = null
)

data class CheckoutLine(val productId: Long, val quantity: Long)

data class CheckoutRequest(
    val lines: List<CheckoutLine>,
    val discountRupiah: Long = 0,
    val taxRupiah: Long = 0,
    val paidRupiah: Long,
    val paymentMethod: PaymentMethod = PaymentMethod.CASH,
    val paymentReference: String? = null,
    /** True only after the cashier manually verifies funds in the official merchant channel. */
    val paymentConfirmedByCashier: Boolean = false,
    /** Pending verification is opt-in; ordinary checkout requests remain PAID by default. */
    val paymentStatus: PaymentStatus = PaymentStatus.PAID,
    /** Exact total validated by the in-memory personal-transfer QR before checkout. */
    val expectedTotalRupiah: Long? = null
) {
    init {
        require(expectedTotalRupiah == null || expectedTotalRupiah > 0L) {
            "Total QR yang divalidasi harus lebih dari nol."
        }
        require(
            paymentMethod == PaymentMethod.PERSONAL_QRIS_TRANSFER ||
                expectedTotalRupiah == null
        ) {
            "Total QR tervalidasi hanya berlaku untuk QRIS Transfer Pribadi."
        }
        require(
            paymentMethod != PaymentMethod.PERSONAL_QRIS_TRANSFER ||
                (paymentStatus == PaymentStatus.PENDING_VERIFICATION &&
                    expectedTotalRupiah != null)
        ) {
            "QRIS Transfer Pribadi harus disimpan sebagai pending dengan total QR tervalidasi."
        }
        require(
            paymentStatus != PaymentStatus.PENDING_VERIFICATION ||
                (
                    (paymentMethod == PaymentMethod.QRIS_STATIC ||
                        paymentMethod == PaymentMethod.PERSONAL_QRIS_TRANSFER) &&
                        !paymentConfirmedByCashier &&
                        paidRupiah == 0L
                    )
        ) {
            "QRIS pending harus memiliki pembayaran nol dan belum dikonfirmasi kasir."
        }
        require(
            paymentStatus != PaymentStatus.PAID ||
                (paymentMethod != PaymentMethod.QRIS_STATIC &&
                    paymentMethod != PaymentMethod.PERSONAL_QRIS_TRANSFER) ||
                paymentConfirmedByCashier
        ) {
            "QRIS lunas harus dikonfirmasi oleh kasir."
        }
    }
}

data class SaleReceipt(
    val sale: SaleSummary,
    val subtotalRupiah: Long,
    val discountRupiah: Long,
    val taxRupiah: Long,
    val items: List<SaleItem>,
    val storeProfileSnapshot: StoreProfile? = null
)

data class DashboardSummary(
    val totalSalesTodayRupiah: Long,
    val transactionCountToday: Long,
    val productCount: Long,
    val lowStockThreshold: Long,
    val lowStockCount: Long,
    val lowStockProducts: List<Product>,
    val recentTransactions: List<SaleSummary>,
    val pendingQrisTransactionCount: Long = 0L,
    val pendingQrisTotalRupiah: Long = 0L
)
