package id.berkahtigaputeri.basicpos.data.backup

import android.content.ContentResolver
import android.net.Uri
import androidx.room.withTransaction
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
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
import id.berkahtigaputeri.basicpos.data.preferences.UserPreferencesRepository
import id.berkahtigaputeri.basicpos.domain.profit.calculator.OperatingExpenseValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

internal const val POS_BACKUP_MAX_BYTES = 25 * 1024 * 1024

/**
 * Enforces the same 25 MiB limit for both export payloads and streamed restore input.
 */
internal fun validatePosBackupPayloadSize(sizeInBytes: Long) {
    require(sizeInBytes in 0L..POS_BACKUP_MAX_BYTES.toLong()) {
        "Ukuran backup melebihi batas 25 MiB."
    }
}

/** Counts the UTF-8 bytes without allocating the encoded byte array. */
internal fun utf8ByteLength(value: String): Long {
    var byteCount = 0L
    var index = 0
    while (index < value.length) {
        val character = value[index]
        val encodedBytes = when {
            character <= '\u007F' -> 1L
            character <= '\u07FF' -> 2L
            Character.isHighSurrogate(character) &&
                index + 1 < value.length && Character.isLowSurrogate(value[index + 1]) -> {
                index += 1
                4L
            }
            Character.isSurrogate(character) -> 1L // UTF-8 encoder replacement for an unpaired surrogate.
            else -> 3L
        }
        byteCount = Math.addExact(byteCount, encodedBytes)
        index += 1
    }
    return byteCount
}

class PosBackupService(
    private val database: BerkahPosDatabase,
    private val contentResolver: ContentResolver,
    private val preferencesRepository: UserPreferencesRepository
) {
    // One application-scoped service serializes backup/restore with SettingsScreen mutations.
    private val operationGate = PosBackupOperationGate()

    suspend fun <T> runExclusiveSettingsOperation(block: suspend () -> T): T =
        operationGate.withExclusiveOperation(block)

    suspend fun setLowStockThreshold(value: Long) {
        operationGate.withExclusiveOperation {
            preferencesRepository.setLowStockThreshold(value)
        }
    }

    suspend fun exportTo(uri: Uri, password: CharArray) = try {
        operationGate.withExclusiveOperation {
            withContext(Dispatchers.IO) {
        val lowStockThreshold = preferencesRepository.lowStockThreshold.first()
        val json = database.withTransaction {
            val dao = database.posDao()
            JSONObject()
                .put("format", FORMAT_NAME)
                .put("schemaVersion", SCHEMA_VERSION)
                .put("exportedAtEpochMillis", System.currentTimeMillis())
                .put("settings", JSONObject().put("lowStockThreshold", lowStockThreshold))
                .put("storeProfile", dao.getStoreProfileForBackup()?.toJson() ?: JSONObject.NULL)
                .put("categories", JSONArray().apply {
                    dao.getAllCategoriesForBackup().forEach { put(it.toJson()) }
                })
                .put("products", JSONArray().apply {
                    dao.getAllProductsForBackup().forEach { put(it.toJson()) }
                })
                .put("transactions", JSONArray().apply {
                    dao.getAllTransactionsForBackup().forEach { put(it.toJson()) }
                })
                .put("transactionItems", JSONArray().apply {
                    dao.getAllTransactionItemsForBackup().forEach { put(it.toJson()) }
                })
                .put("purchases", JSONArray().apply {
                    dao.getAllPurchasesForBackup().forEach { put(it.toJson()) }
                })
                .put("purchaseItems", JSONArray().apply {
                    dao.getAllPurchaseItemsForBackup().forEach { put(it.toJson()) }
                })
                .put("operatingExpenses", JSONArray().apply {
                    dao.getAllOperatingExpensesForBackup().forEach { put(it.toJson()) }
                })
                .put("inventoryAdjustments", JSONArray().apply {
                    dao.getAllInventoryAdjustmentsForBackup().forEach { put(it.toJson()) }
                })
                .put("salesReturns", JSONArray().apply {
                    dao.getAllSalesReturnsForBackup().forEach { put(it.toJson()) }
                })
                .put("salesReturnItems", JSONArray().apply {
                    dao.getAllSalesReturnItemsForBackup().forEach { put(it.toJson()) }
                })
                .put("qrisStatementBatches", JSONArray().apply {
                    dao.getAllQrisStatementBatchesForBackup().forEach { put(it.toJson()) }
                })
                .put("qrisStatementEntries", JSONArray().apply {
                    dao.getAllQrisStatementEntriesForBackup().forEach { put(it.toJson()) }
                })
                .put("qrisReconciliations", JSONArray().apply {
                    dao.getAllQrisReconciliationsForBackup().forEach { put(it.toJson()) }
                })
                .toString(2)
        }
                val payloadSizeInBytes = utf8ByteLength(json)
                validatePosBackupPayloadSize(payloadSizeInBytes)
                val payload = json.toByteArray(Charsets.UTF_8)
                check(payload.size.toLong() == payloadSizeInBytes) {
                    "Ukuran hasil encoding backup tidak sesuai dengan estimasi UTF-8."
                }
                var encryptedPayload: ByteArray? = null
                try {
                    val encrypted = PosBackupEncryption.encrypt(payload, password)
                    encryptedPayload = encrypted
                    val output = contentResolver.openOutputStream(uri, "wt")
                        ?: throw IllegalStateException("File tujuan tidak dapat dibuka.")
                    output.use { it.write(encrypted) }
                } finally {
                    payload.fill(0)
                    encryptedPayload?.fill(0)
                }
            }
        }
    } finally {
        password.fill('\u0000')
    }

    suspend fun restoreFrom(uri: Uri, password: CharArray? = null): RestoreSummary = try {
        operationGate.withExclusiveOperation {
        withContext(Dispatchers.IO) {
        val input = contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("File cadangan tidak dapat dibuka.")
        val bytes = input.use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                require(total.toLong() <= MAX_ENCRYPTED_BACKUP_BYTES) {
                    "Ukuran file cadangan melebihi batas 25 MiB."
                }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }

        val payload = try {
            PosBackupPayloadReader.unwrap(bytes, password)
        } catch (error: Exception) {
            bytes.fill(0)
            throw error
        }
        val root = try {
            validatePosBackupPayloadSize(payload.size.toLong())
            JSONObject(PosBackupPayloadDecoder.decodeUtf8(payload))
        } catch (error: Exception) {
            throw IllegalArgumentException("File bukan JSON backup BERKAH POS yang valid.", error)
        } finally {
            payload.fill(0)
            if (payload !== bytes) bytes.fill(0)
        }
        require(root.getString("format") == FORMAT_NAME) {
            "Format file bukan cadangan BERKAH POS."
        }
        val schemaVersionValue = root.get("schemaVersion")
        val backupSchemaVersion = (schemaVersionValue as? Number)
            ?.toString()
            ?.toLongOrNull()
        require(backupSchemaVersion != null && backupSchemaVersion in SUPPORTED_SCHEMA_VERSIONS) {
            "Versi cadangan tidak didukung aplikasi ini."
        }

        require(root.has("storeProfile")) { "Bagian profil toko tidak ditemukan di cadangan." }
        val rawProfile = root.get("storeProfile")
        val profile = when {
            rawProfile === JSONObject.NULL -> null
            rawProfile is JSONObject -> rawProfile.toProfile()
            else -> throw IllegalArgumentException("Profil toko pada cadangan harus berupa objek atau null.")
        }
        require(root.has("settings") && root.get("settings") is JSONObject) {
            "Bagian pengaturan tidak ditemukan atau tidak valid."
        }
        val settings = root.getJSONObject("settings")
        val thresholdValue = settings.get("lowStockThreshold")
        require(thresholdValue is Number) {
            "Ambang stok pada backup harus berupa angka."
        }
        val restoredLowStockThreshold = thresholdValue.toString().toLongOrNull()
            ?: throw IllegalArgumentException("Ambang stok pada backup harus berupa bilangan bulat.")
        require(
            restoredLowStockThreshold in
                UserPreferencesRepository.MIN_LOW_STOCK_THRESHOLD..UserPreferencesRepository.MAX_LOW_STOCK_THRESHOLD
        ) {
            "Ambang stok pada backup berada di luar rentang yang didukung."
        }

        val categories = root.getJSONArray("categories").decode(MAX_CATEGORIES) { it.toCategory() }
        val products = root.getJSONArray("products").decode(MAX_PRODUCTS) { it.toProduct() }
        val transactions = root.getJSONArray("transactions").decode(MAX_TRANSACTIONS) {
            it.toTransaction(backupSchemaVersion)
        }
        val items = root.getJSONArray("transactionItems").decode(MAX_ITEMS) { it.toTransactionItem() }
        // Finance ledgers were introduced in schema v5; only v2-v4 may omit them.
        val purchases = root.backupArray("purchases", backupSchemaVersion, FIRST_FINANCE_LEDGER_SCHEMA_VERSION)
            .decode(MAX_TRANSACTIONS) { it.toPurchase() }
        val purchaseItems = root.backupArray("purchaseItems", backupSchemaVersion, FIRST_FINANCE_LEDGER_SCHEMA_VERSION)
            .decode(MAX_ITEMS) { it.toPurchaseItem() }
        val expenses = root.backupArray("operatingExpenses", backupSchemaVersion, FIRST_FINANCE_LEDGER_SCHEMA_VERSION)
            .decode(MAX_TRANSACTIONS) { it.toOperatingExpense(backupSchemaVersion) }
        val adjustments = root.backupArray("inventoryAdjustments", backupSchemaVersion, FIRST_FINANCE_LEDGER_SCHEMA_VERSION)
            .decode(MAX_ITEMS) { it.toInventoryAdjustment() }
        val returns = root.backupArray("salesReturns", backupSchemaVersion, FIRST_FINANCE_LEDGER_SCHEMA_VERSION)
            .decode(MAX_TRANSACTIONS) { it.toSalesReturn() }
        val returnItems = root.backupArray("salesReturnItems", backupSchemaVersion, FIRST_FINANCE_LEDGER_SCHEMA_VERSION)
            .decode(MAX_ITEMS) { it.toSalesReturnItem() }
        val qrisStatementBatches = root.backupArray(
            "qrisStatementBatches", backupSchemaVersion, FIRST_QRIS_RECONCILIATION_SCHEMA_VERSION
        )
            .decode(MAX_TRANSACTIONS) { it.toQrisStatementBatch() }
        val qrisStatementEntries = root.backupArray(
            "qrisStatementEntries", backupSchemaVersion, FIRST_QRIS_RECONCILIATION_SCHEMA_VERSION
        )
            .decode(MAX_ITEMS) { it.toQrisStatementEntry() }
        val qrisReconciliations = root.backupArray(
            "qrisReconciliations", backupSchemaVersion, FIRST_QRIS_RECONCILIATION_SCHEMA_VERSION
        )
            .decode(MAX_TRANSACTIONS) { it.toQrisReconciliation() }

        PosBackupValidator.validate(
            profile = profile,
            categories = categories,
            products = products,
            transactions = transactions,
            items = items,
            purchases = purchases,
            purchaseItems = purchaseItems,
            expenses = expenses,
            adjustments = adjustments,
            returns = returns,
            returnItems = returnItems,
            qrisStatementBatches = qrisStatementBatches,
            qrisStatementEntries = qrisStatementEntries,
            qrisReconciliations = qrisReconciliations
        )

        // Room and DataStore cannot share one ACID transaction. Keep the preference update
        // inside the compensation boundary so a failed/cancelled DataStore write is also handled.
        val previousLowStockThreshold = preferencesRepository.lowStockThreshold.first()
        restoreWithLowStockPreferenceCompensation(
            previousLowStockThreshold = previousLowStockThreshold,
            restoredLowStockThreshold = restoredLowStockThreshold,
            updateLowStockThreshold = preferencesRepository::setLowStockThreshold
        ) {
            database.withTransaction {
                val dao = database.posDao()
                // Remove QRIS children before their referenced statement/sale rows.
                dao.deleteAllQrisReconciliationsForRestore()
                dao.deleteAllQrisStatementEntriesForRestore()
                dao.deleteAllQrisStatementBatchesForRestore()
                dao.deleteAllSalesReturnItems()
                dao.deleteAllSalesReturns()
                dao.deleteAllPurchaseItems()
                dao.deleteAllPurchases()
                dao.deleteAllOperatingExpenses()
                dao.deleteAllInventoryAdjustments()
                dao.deleteAllTransactionItems()
                dao.deleteAllTransactions()
                dao.deleteAllProducts()
                dao.deleteAllCategories()
                dao.deleteAllStoreProfiles()

                profile?.let { dao.upsertStoreProfile(it) }
                if (categories.isNotEmpty()) dao.insertCategoriesForBackup(categories)
                if (products.isNotEmpty()) dao.insertProductsForBackup(products)
                if (qrisStatementBatches.isNotEmpty()) {
                    dao.insertQrisStatementBatchesForRestore(qrisStatementBatches)
                }
                if (qrisStatementEntries.isNotEmpty()) {
                    dao.insertQrisStatementEntriesForRestore(qrisStatementEntries)
                }
                if (transactions.isNotEmpty()) dao.insertTransactionsForBackup(transactions)
                if (items.isNotEmpty()) dao.insertTransactionItemsForBackup(items)
                if (purchases.isNotEmpty()) dao.insertPurchasesForBackup(purchases)
                if (purchaseItems.isNotEmpty()) dao.insertPurchaseItemsForBackup(purchaseItems)
                if (expenses.isNotEmpty()) dao.insertOperatingExpensesForBackup(expenses)
                if (adjustments.isNotEmpty()) dao.insertInventoryAdjustmentsForBackup(adjustments)
                if (returns.isNotEmpty()) dao.insertSalesReturnsForBackup(returns)
                if (returnItems.isNotEmpty()) dao.insertSalesReturnItemsForBackup(returnItems)
                // Reconciliation rows depend on both restored POS sales and statement entries.
                if (qrisReconciliations.isNotEmpty()) {
                    dao.insertQrisReconciliationsForRestore(qrisReconciliations)
                }
            }
        }

        RestoreSummary(
            categories.size,
            products.size,
            transactions.size,
            items.size,
            restoredLowStockThreshold
        )
        }
    }
} finally {
        password?.fill('\u0000')
    }

    private inline fun <T> JSONArray?.decode(limit: Int, convert: (JSONObject) -> T): List<T> {
        val array = this ?: JSONArray()
        require(array.length() <= limit) { "Jumlah data cadangan melebihi batas." }
        return List(array.length()) { array.getJSONObject(it).let(convert) }
    }

    private fun JSONObject.backupArray(
        key: String,
        schemaVersion: Long,
        introducedInSchemaVersion: Long = SCHEMA_VERSION.toLong()
    ): JSONArray? {
        if (!has(key)) {
            require(schemaVersion < introducedInSchemaVersion) {
                "Bagian $key tidak ditemukan pada backup versi $schemaVersion."
            }
            return null
        }
        return opt(key) as? JSONArray
            ?: throw IllegalArgumentException("Bagian $key pada file cadangan harus berupa array.")
    }

    private fun StoreProfileEntity.toJson() = JSONObject()
        .put("id", id)
        .put("storeName", storeName)
        .put("ownerName", ownerName ?: JSONObject.NULL)
        .put("address", address ?: JSONObject.NULL)
        .put("phoneNumber", phoneNumber ?: JSONObject.NULL)
        .put("receiptFooter", receiptFooter ?: JSONObject.NULL)
        .put("updatedAtEpochMillis", updatedAtEpochMillis)

    private fun CategoryEntity.toJson() = JSONObject()
        .put("id", id).put("name", name).put("createdAtEpochMillis", createdAtEpochMillis)

    private fun ProductEntity.toJson() = JSONObject()
        .put("id", id).put("name", name).put("sku", sku ?: JSONObject.NULL)
        .put("barcode", barcode ?: JSONObject.NULL)
        .put("priceRupiah", priceRupiah).put("stockQuantity", stockQuantity)
        .put("categoryId", categoryId ?: JSONObject.NULL)
        .put("inventoryValueRupiah", inventoryValueRupiah ?: JSONObject.NULL)
        .put("updatedAtEpochMillis", updatedAtEpochMillis)

    private fun SalesTransactionEntity.toJson() = JSONObject()
        .put("id", id).put("transactionNumber", transactionNumber)
        .put("createdAtEpochMillis", createdAtEpochMillis)
        .put("subtotalRupiah", subtotalRupiah).put("discountRupiah", discountRupiah)
        .put("taxRupiah", taxRupiah).put("totalRupiah", totalRupiah)
        .put("paidRupiah", paidRupiah).put("changeRupiah", changeRupiah)
        .put("storeNameSnapshot", storeNameSnapshot ?: JSONObject.NULL)
        .put("storeOwnerSnapshot", storeOwnerSnapshot ?: JSONObject.NULL)
        .put("storeAddressSnapshot", storeAddressSnapshot ?: JSONObject.NULL)
        .put("storePhoneSnapshot", storePhoneSnapshot ?: JSONObject.NULL)
        .put("receiptFooterSnapshot", receiptFooterSnapshot ?: JSONObject.NULL)
        .put("paymentMethod", paymentMethod)
        .put("paymentReference", paymentReference ?: JSONObject.NULL)
        .put("paymentConfirmedAtEpochMillis", paymentConfirmedAtEpochMillis ?: JSONObject.NULL)
        .put("paymentStatus", paymentStatus)

    private fun QrisStatementBatchEntity.toJson() = JSONObject()
        .put("id", id)
        .put("provider", provider)
        .put("sourceType", sourceType)
        .put("fileName", fileName ?: JSONObject.NULL)
        .put("contentHash", contentHash ?: JSONObject.NULL)
        .put("importedAtEpochMillis", importedAtEpochMillis)
        .put("importedByLabel", importedByLabel ?: JSONObject.NULL)
        .put("totalEntries", totalEntries)
        .put("validEntries", validEntries)
        .put("invalidEntries", invalidEntries)

    private fun QrisStatementEntryEntity.toJson() = JSONObject()
        .put("id", id)
        .put("batchId", batchId)
        .put("provider", provider)
        .put("providerTransactionReference", providerTransactionReference)
        .put("rrn", rrn ?: JSONObject.NULL)
        .put("merchantId", merchantId ?: JSONObject.NULL)
        .put("merchantScopeKey", merchantScopeKey)
        .put("amountRupiah", amountRupiah)
        .put("currencyCode", currencyCode ?: JSONObject.NULL)
        .put("providerTransactionDateEpochMillis", providerTransactionDateEpochMillis)
        .put("providerTransactionStatus", providerTransactionStatus)
        .put("originalProviderStatusText", originalProviderStatusText ?: JSONObject.NULL)

    private fun QrisReconciliationEntity.toJson() = JSONObject()
        .put("id", id)
        .put("posTransactionId", posTransactionId)
        .put("statementEntryId", statementEntryId)
        .put("verificationMethod", verificationMethod)
        .put("reconciledAtEpochMillis", reconciledAtEpochMillis)
        .put("reconciledByLabel", reconciledByLabel ?: JSONObject.NULL)

    private fun TransactionItemEntity.toJson() = JSONObject()
        .put("id", id).put("transactionId", transactionId)
        .put("productId", productId ?: JSONObject.NULL)
        .put("productNameSnapshot", productNameSnapshot)
        .put("skuSnapshot", skuSnapshot ?: JSONObject.NULL)
        .put("unitPriceRupiah", unitPriceRupiah).put("quantity", quantity)
        .put("lineTotalRupiah", lineTotalRupiah)
        .put("lineCostRupiah", lineCostRupiah ?: JSONObject.NULL)
        .put("unitCostRupiah", unitCostRupiah ?: JSONObject.NULL)
        .put("lineDiscountRupiah", lineDiscountRupiah ?: JSONObject.NULL)
        .put("lineTaxRupiah", lineTaxRupiah ?: JSONObject.NULL)
        .put("costingUnitBasisSnapshot", costingUnitBasisSnapshot ?: JSONObject.NULL)

    private fun JSONObject.toProfile() = StoreProfileEntity(
        id = long("id").also { require(it == 1L) }.toInt(),
        storeName = getString("storeName"),
        ownerName = optionalString("ownerName"),
        address = optionalString("address"),
        phoneNumber = optionalString("phoneNumber"),
        receiptFooter = optionalString("receiptFooter"),
        updatedAtEpochMillis = long("updatedAtEpochMillis")
    )

    private fun JSONObject.toCategory() = CategoryEntity(
        id = long("id"), name = getString("name"), createdAtEpochMillis = long("createdAtEpochMillis")
    )

    private fun JSONObject.toProduct() = ProductEntity(
        id = long("id"), name = getString("name"), sku = optionalString("sku"),
        barcode = optionalString("barcode"),
        priceRupiah = long("priceRupiah"), stockQuantity = long("stockQuantity"),
        categoryId = optionalLong("categoryId"),
        updatedAtEpochMillis = long("updatedAtEpochMillis"),
        inventoryValueRupiah = optionalLong("inventoryValueRupiah")
    )

    private fun JSONObject.toTransaction(backupSchemaVersion: Long): SalesTransactionEntity {
        val paymentStatus = if (has("paymentStatus")) {
            get("paymentStatus") as? String
                ?: throw IllegalArgumentException("Kolom paymentStatus harus berupa teks.")
        } else {
            require(backupSchemaVersion < FIRST_QRIS_RECONCILIATION_SCHEMA_VERSION) {
                "Kolom paymentStatus wajib ada pada backup versi 8 atau lebih baru."
            }
            "PAID"
        }
        return SalesTransactionEntity(
            id = long("id"), transactionNumber = getString("transactionNumber"),
            createdAtEpochMillis = long("createdAtEpochMillis"),
            subtotalRupiah = long("subtotalRupiah"), discountRupiah = long("discountRupiah"),
            taxRupiah = long("taxRupiah"), totalRupiah = long("totalRupiah"),
            paidRupiah = long("paidRupiah"), changeRupiah = long("changeRupiah"),
            storeNameSnapshot = optionalString("storeNameSnapshot"),
            storeOwnerSnapshot = optionalString("storeOwnerSnapshot"),
            storeAddressSnapshot = optionalString("storeAddressSnapshot"),
            storePhoneSnapshot = optionalString("storePhoneSnapshot"),
            receiptFooterSnapshot = optionalString("receiptFooterSnapshot"),
            paymentMethod = optionalString("paymentMethod") ?: "CASH",
            paymentReference = optionalString("paymentReference"),
            paymentConfirmedAtEpochMillis = optionalLong("paymentConfirmedAtEpochMillis"),
            paymentStatus = paymentStatus
        )
    }

    private fun JSONObject.toTransactionItem() = TransactionItemEntity(
        id = long("id"), transactionId = long("transactionId"),
        productId = optionalLong("productId"), productNameSnapshot = getString("productNameSnapshot"),
        skuSnapshot = optionalString("skuSnapshot"), unitPriceRupiah = long("unitPriceRupiah"),
        quantity = long("quantity"), lineTotalRupiah = long("lineTotalRupiah"),
        lineCostRupiah = optionalLong("lineCostRupiah"),
        unitCostRupiah = optionalLong("unitCostRupiah"),
        lineDiscountRupiah = optionalLong("lineDiscountRupiah"),
        lineTaxRupiah = optionalLong("lineTaxRupiah"),
        costingUnitBasisSnapshot = optionalString("costingUnitBasisSnapshot")
    )

    private fun JSONObject.toQrisStatementBatch() = QrisStatementBatchEntity(
        id = long("id"),
        provider = getString("provider"),
        sourceType = getString("sourceType"),
        fileName = optionalString("fileName"),
        contentHash = optionalString("contentHash"),
        importedAtEpochMillis = long("importedAtEpochMillis"),
        importedByLabel = optionalString("importedByLabel"),
        totalEntries = int("totalEntries"),
        validEntries = int("validEntries"),
        invalidEntries = int("invalidEntries")
    )

    private fun JSONObject.toQrisStatementEntry() = QrisStatementEntryEntity(
        id = long("id"),
        batchId = long("batchId"),
        provider = getString("provider"),
        providerTransactionReference = getString("providerTransactionReference"),
        rrn = optionalString("rrn"),
        merchantId = optionalString("merchantId"),
        merchantScopeKey = getString("merchantScopeKey"),
        amountRupiah = long("amountRupiah"),
        currencyCode = optionalString("currencyCode"),
        providerTransactionDateEpochMillis = long("providerTransactionDateEpochMillis"),
        providerTransactionStatus = getString("providerTransactionStatus"),
        originalProviderStatusText = optionalString("originalProviderStatusText")
    )

    private fun JSONObject.toQrisReconciliation() = QrisReconciliationEntity(
        id = long("id"),
        posTransactionId = long("posTransactionId"),
        statementEntryId = long("statementEntryId"),
        verificationMethod = getString("verificationMethod"),
        reconciledAtEpochMillis = long("reconciledAtEpochMillis"),
        reconciledByLabel = optionalString("reconciledByLabel")
    )

    private fun InventoryPurchaseEntity.toJson() = JSONObject()
        .put("id", id).put("purchaseNumber", purchaseNumber)
        .put("supplierName", supplierName ?: JSONObject.NULL)
        .put("purchasedAtEpochMillis", purchasedAtEpochMillis)
        .put("subtotalRupiah", subtotalRupiah)
        .put("additionalCostRupiah", additionalCostRupiah)
        .put("totalCostRupiah", totalCostRupiah)
        .put("note", note ?: JSONObject.NULL)

    private fun InventoryPurchaseItemEntity.toJson() = JSONObject()
        .put("id", id).put("purchaseId", purchaseId)
        .put("productId", productId ?: JSONObject.NULL)
        .put("productNameSnapshot", productNameSnapshot)
        .put("skuSnapshot", skuSnapshot ?: JSONObject.NULL)
        .put("quantity", quantity)
        .put("unitPurchaseCostRupiah", unitPurchaseCostRupiah)
        .put("lineSubtotalRupiah", lineSubtotalRupiah)
        .put("allocatedAdditionalCostRupiah", allocatedAdditionalCostRupiah)
        .put("inventoryValueAfterRupiah", inventoryValueAfterRupiah)

    private fun OperatingExpenseEntity.toJson() = JSONObject()
        .put("id", id).put("category", category)
        .put("description", description ?: JSONObject.NULL)
        .put("amountRupiah", amountRupiah).put("incurredAtEpochMillis", incurredAtEpochMillis)
        .put("isVoided", isVoided)
        .put("createdAtEpochMillis", createdAtEpochMillis ?: JSONObject.NULL)
        .put("updatedAtEpochMillis", updatedAtEpochMillis ?: JSONObject.NULL)

    private fun InventoryAdjustmentEntity.toJson() = JSONObject()
        .put("id", id).put("productId", productId ?: JSONObject.NULL)
        .put("productNameSnapshot", productNameSnapshot).put("adjustmentType", adjustmentType)
        .put("quantity", quantity)
        .put("inventoryValueChangeRupiah", inventoryValueChangeRupiah ?: JSONObject.NULL)
        .put("financialLossRupiah", financialLossRupiah ?: JSONObject.NULL)
        .put("note", note ?: JSONObject.NULL).put("createdAtEpochMillis", createdAtEpochMillis)
        .put("previousInventoryValueRupiah", previousInventoryValueRupiah ?: JSONObject.NULL)
        .put("nextInventoryValueRupiah", nextInventoryValueRupiah ?: JSONObject.NULL)

    private fun SalesReturnEntity.toJson() = JSONObject()
        .put("id", id).put("returnNumber", returnNumber)
        .put("sourceTransactionId", sourceTransactionId).put("createdAtEpochMillis", createdAtEpochMillis)
        .put("salesReversalRupiah", salesReversalRupiah).put("taxReversalRupiah", taxReversalRupiah)
        .put("refundAmountRupiah", refundAmountRupiah).put("costReversalRupiah", costReversalRupiah)
        .put("note", note ?: JSONObject.NULL)

    private fun SalesReturnItemEntity.toJson() = JSONObject()
        .put("id", id).put("returnId", returnId)
        .put("sourceTransactionItemId", sourceTransactionItemId)
        .put("productId", productId ?: JSONObject.NULL)
        .put("productNameSnapshot", productNameSnapshot).put("quantity", quantity)
        .put("salesReversalRupiah", salesReversalRupiah).put("taxReversalRupiah", taxReversalRupiah)
        .put("lineCostReversalRupiah", lineCostReversalRupiah ?: JSONObject.NULL)
        .put("restocked", restocked)

    private fun JSONObject.toPurchase() = InventoryPurchaseEntity(
        id = long("id"), purchaseNumber = getString("purchaseNumber"),
        supplierName = optionalString("supplierName"),
        purchasedAtEpochMillis = long("purchasedAtEpochMillis"),
        subtotalRupiah = long("subtotalRupiah"),
        additionalCostRupiah = long("additionalCostRupiah"),
        totalCostRupiah = long("totalCostRupiah"),
        note = optionalString("note")
    )

    private fun JSONObject.toPurchaseItem() = InventoryPurchaseItemEntity(
        id = long("id"), purchaseId = long("purchaseId"), productId = optionalLong("productId"),
        productNameSnapshot = getString("productNameSnapshot"),
        skuSnapshot = optionalString("skuSnapshot"),
        quantity = long("quantity"), unitPurchaseCostRupiah = long("unitPurchaseCostRupiah"),
        lineSubtotalRupiah = long("lineSubtotalRupiah"),
        allocatedAdditionalCostRupiah = long("allocatedAdditionalCostRupiah"),
        inventoryValueAfterRupiah = long("inventoryValueAfterRupiah")
    )

    private fun JSONObject.toOperatingExpense(schemaVersion: Long) = OperatingExpenseEntity(
        id = long("id"),
        category = OperatingExpenseValidator.normalizeCategory(getString("category")),
        description = optionalString("description"),
        amountRupiah = long("amountRupiah"), incurredAtEpochMillis = long("incurredAtEpochMillis"),
        isVoided = if (schemaVersion >= FIRST_FINANCE_LEDGER_SCHEMA_VERSION) {
            boolean("isVoided")
        } else {
            optBoolean("isVoided", false)
        },
        createdAtEpochMillis = optionalLong("createdAtEpochMillis"),
        updatedAtEpochMillis = optionalLong("updatedAtEpochMillis")
    )

    private fun JSONObject.toInventoryAdjustment() = InventoryAdjustmentEntity(
        id = long("id"), productId = optionalLong("productId"),
        productNameSnapshot = getString("productNameSnapshot"),
        adjustmentType = getString("adjustmentType"), quantity = long("quantity"),
        inventoryValueChangeRupiah = optionalLong("inventoryValueChangeRupiah"),
        financialLossRupiah = optionalLong("financialLossRupiah"),
        note = optionalString("note"), createdAtEpochMillis = long("createdAtEpochMillis"),
        previousInventoryValueRupiah = optionalLong("previousInventoryValueRupiah"),
        nextInventoryValueRupiah = optionalLong("nextInventoryValueRupiah")
    )

    private fun JSONObject.toSalesReturn(): SalesReturnEntity {
        // Schema v8 called this value "refundCashRupiah". It was always a calculated
        // reversal amount, not evidence of a cash payout. Keep accepting that legacy key.
        val refundAmountRupiah = when {
            has("refundAmountRupiah") -> long("refundAmountRupiah")
            has("refundCashRupiah") -> long("refundCashRupiah")
            else -> throw IllegalArgumentException("Kolom nilai pengembalian tidak ditemukan.")
        }
        return SalesReturnEntity(
            id = long("id"), returnNumber = getString("returnNumber"),
            sourceTransactionId = long("sourceTransactionId"),
            createdAtEpochMillis = long("createdAtEpochMillis"),
            salesReversalRupiah = long("salesReversalRupiah"),
            taxReversalRupiah = long("taxReversalRupiah"),
            refundAmountRupiah = refundAmountRupiah,
            costReversalRupiah = long("costReversalRupiah"),
            note = optionalString("note")
        )
    }

    private fun JSONObject.toSalesReturnItem() = SalesReturnItemEntity(
        id = long("id"), returnId = long("returnId"),
        sourceTransactionItemId = long("sourceTransactionItemId"),
        productId = optionalLong("productId"),
        productNameSnapshot = getString("productNameSnapshot"),
        quantity = long("quantity"),
        salesReversalRupiah = long("salesReversalRupiah"),
        taxReversalRupiah = long("taxReversalRupiah"),
        lineCostReversalRupiah = optionalLong("lineCostReversalRupiah"),
        restocked = getBoolean("restocked")
    )

    private fun JSONObject.int(key: String): Int {
        val value = long(key)
        require(value in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) {
            "Kolom $key berada di luar rentang bilangan bulat."
        }
        return value.toInt()
    }

    private fun JSONObject.boolean(key: String): Boolean {
        val value = opt(key)
        require(value is Boolean) { "Kolom $key harus berupa Boolean." }
        return value as Boolean
    }

    private fun JSONObject.long(key: String): Long {
        val value = get(key)
        require(value is Number) { "Kolom $key harus berupa angka." }
        return value.toString().toLongOrNull()
            ?: throw IllegalArgumentException("Kolom $key harus berupa bilangan bulat.")
    }

    private fun JSONObject.optionalLong(key: String): Long? {
        val value = opt(key)
        if (value == null || value === JSONObject.NULL) return null
        require(value is Number) { "Kolom $key harus berupa angka atau null." }
        return value.toString().toLongOrNull()
            ?: throw IllegalArgumentException("Kolom $key harus berupa bilangan bulat.")
    }

    private fun JSONObject.optionalString(key: String): String? {
        val value = opt(key)
        if (value == null || value === JSONObject.NULL) return null
        return value as? String
            ?: throw IllegalArgumentException("Kolom $key harus berupa teks atau null.")
    }

    data class RestoreSummary(
        val categoryCount: Int,
        val productCount: Int,
        val transactionCount: Int,
        val transactionItemCount: Int,
        val lowStockThreshold: Long
    )

    companion object {
        private const val FORMAT_NAME = "BERKAH_POS_BACKUP"
        private const val SCHEMA_VERSION = 10
        private const val FIRST_FINANCE_LEDGER_SCHEMA_VERSION = 5L
        private const val FIRST_QRIS_RECONCILIATION_SCHEMA_VERSION = 8L
        // Versions 2-4 predate finance ledgers; v5 predates payment metadata, v6 predates
        // v8 adds payment status and QRIS history, v9 clarifies return amounts, and v10 adds structured inventory valuation transitions.
        private val SUPPORTED_SCHEMA_VERSIONS = (2L..SCHEMA_VERSION.toLong()).toSet()

        private const val MAX_ENCRYPTED_BACKUP_BYTES =
            POS_BACKUP_MAX_BYTES + PosBackupEncryption.ENVELOPE_OVERHEAD_BYTES
        private const val MAX_CATEGORIES = 5_000
        private const val MAX_PRODUCTS = 50_000
        private const val MAX_TRANSACTIONS = 100_000
        private const val MAX_ITEMS = 250_000
    }
}
