package id.berkahtigaputeri.basicpos.domain.model

data class ProductCatalogChangeRequest(
    val requestId: String,
    val productSyncId: String,
    val operation: String,
    val productName: String,
    val sku: String?,
    val barcode: String?,
    val requestingDeviceId: String,
    val state: String,
    val lastFailureCode: String?,
    val createdAtEpochMillis: Long
)
