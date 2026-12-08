package id.berkahtigaputeri.basicpos.data.local

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryCatalogChangeRequestEntity
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import id.berkahtigaputeri.basicpos.data.multiterminal.CatalogChangeReviewDecision
import id.berkahtigaputeri.basicpos.data.multiterminal.ProductCatalogChangeRepository
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryLedgerEventEntity
import id.berkahtigaputeri.basicpos.data.multiterminal.LocalTransportIdentity
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustEntry
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustPolicy
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ProductCatalogChangeRepositoryTest {
    @Test
    fun authorityRejectsDuplicateBarcodeWithoutMutatingCanonicalProduct() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(
            context,
            BerkahPosDatabase::class.java
        ).addCallback(BerkahPosDatabase.INVENTORY_LEDGER_IMMUTABILITY_CALLBACK).build()
        try {
            val identity = authorityIdentity()
            val dao = database.inventoryAuthoritySyncDao()
            val posDao = database.posDao()
            val existingId = posDao.insertProductAndGetId(
                ProductEntity(
                    name = "Kopi",
                    sku = "KOPI-01",
                    barcode = "0123456789012",
                    priceRupiah = 15_000L,
                    stockQuantity = 5L,
                    updatedAtEpochMillis = 1_000L,
                    inventoryValueRupiah = 5_000L,
                    syncId = "authority-product-001"
                )
            )
            val request = pendingRequest(
                operation = ProductCatalogChangeRepository.OP_CREATE,
                productSyncId = "replica-product-002",
                productName = "Teh",
                sku = "TEH-02",
                barcode = "0123456789012"
            )
            dao.insertCatalogChangeRequest(request)

            val decision = ProductCatalogChangeRepository(database).approve(identity, request.requestId)

            assertEquals(CatalogChangeReviewDecision.BARCODE_CONFLICT, decision)
            val storedRequest = dao.getCatalogChangeRequest(request.requestId)
            assertEquals(ProductCatalogChangeRepository.STATE_CONFLICT, storedRequest?.state)
            assertEquals("BARCODE_CONFLICT", storedRequest?.lastFailureCode)
            assertEquals(1L, posDao.getProductCountOnce())
            assertEquals("Kopi", posDao.getProductById(existingId)?.name)
            assertNull(posDao.getProductBySyncId("replica-product-002"))
            assertTrue(database.inventoryLedgerDao().allEvents().isEmpty())
        } finally {
            database.close()
        }
    }

    @Test
    fun approvedCatalogUpdatePreservesAuthorityStockPriceAndHppAndPublishesCatchUpEvent() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(
            context,
            BerkahPosDatabase::class.java
        ).addCallback(BerkahPosDatabase.INVENTORY_LEDGER_IMMUTABILITY_CALLBACK).build()
        try {
            val identity = authorityIdentity()
            val posDao = database.posDao()
            val syncDao = database.inventoryAuthoritySyncDao()
            posDao.insertProductAndGetId(
                ProductEntity(
                    name = "Kopi Lama",
                    sku = "KOPI-OLD",
                    barcode = "0123456789012",
                    priceRupiah = 17_000L,
                    stockQuantity = 7L,
                    updatedAtEpochMillis = 1_000L,
                    inventoryValueRupiah = 9_100L,
                    syncId = "authority-product-003"
                )
            )
            val request = pendingRequest(
                operation = ProductCatalogChangeRepository.OP_UPDATE,
                productSyncId = "authority-product-003",
                productName = "Kopi Baru",
                sku = "KOPI-NEW",
                barcode = "0123456789013"
            )
            syncDao.insertCatalogChangeRequest(request)

            val decision = ProductCatalogChangeRepository(database).approve(identity, request.requestId)

            assertEquals(CatalogChangeReviewDecision.APPROVED, decision)
            val updated = posDao.getProductBySyncId("authority-product-003")!!
            assertEquals("Kopi Baru", updated.name)
            assertEquals("KOPI-NEW", updated.sku)
            assertEquals("0123456789013", updated.barcode)
            assertEquals(17_000L, updated.priceRupiah)
            assertEquals(7L, updated.stockQuantity)
            assertEquals(9_100L, updated.inventoryValueRupiah)
            val event = database.inventoryLedgerDao().allEvents().single()
            assertEquals("OPENING_BALANCE", event.movementType)
            assertEquals(0L, event.quantityDelta)
            assertEquals(7L, event.resultingStockQuantity)
            assertEquals(1L, event.authoritySequence)
        } finally {
            database.close()
        }
    }

    @Test
    fun approvedCatalogDeleteWritesZeroDeltaTombstoneWithLastStockBeforeRemoval() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(
            context,
            BerkahPosDatabase::class.java
        ).addCallback(BerkahPosDatabase.INVENTORY_LEDGER_IMMUTABILITY_CALLBACK).build()
        try {
            val identity = authorityIdentity()
            val posDao = database.posDao()
            val syncDao = database.inventoryAuthoritySyncDao()
            posDao.insertProductAndGetId(
                ProductEntity(
                    name = "Roti",
                    sku = "ROTI-01",
                    priceRupiah = 12_000L,
                    stockQuantity = 7L,
                    updatedAtEpochMillis = 1_000L,
                    inventoryValueRupiah = 4_900L,
                    syncId = "authority-product-004"
                )
            )
            val request = pendingRequest(
                operation = ProductCatalogChangeRepository.OP_DELETE,
                productSyncId = "authority-product-004",
                productName = "Roti",
                sku = "ROTI-01",
                barcode = null
            )
            syncDao.insertCatalogChangeRequest(request)

            val decision = ProductCatalogChangeRepository(database).approve(identity, request.requestId)

            assertEquals(CatalogChangeReviewDecision.APPROVED, decision)
            assertNull(posDao.getProductBySyncId("authority-product-004"))
            val event = database.inventoryLedgerDao().allEvents().single()
            assertEquals("PRODUCT_TOMBSTONE", event.movementType)
            assertEquals(0L, event.quantityDelta)
            assertEquals(7L, event.resultingStockQuantity)
            assertEquals(1L, event.authoritySequence)
            assertEquals(ProductCatalogChangeRepository.STATE_APPROVED,
                syncDao.getCatalogChangeRequest(request.requestId)?.state)
        } finally {
            database.close()
        }
    }

    private fun pendingRequest(
        operation: String,
        productSyncId: String,
        productName: String,
        sku: String?,
        barcode: String?
    ) = InventoryCatalogChangeRequestEntity(
        requestId = UUID.randomUUID().toString(),
        merchantId = MERCHANT_ID,
        storeId = STORE_ID,
        authorityDeviceId = AUTHORITY_DEVICE_ID,
        authorityEpoch = AUTHORITY_EPOCH,
        requestingDeviceId = "replica-device-id",
        requestingInstallationId = "replica-installation-id",
        productSyncId = productSyncId,
        operation = operation,
        productName = productName,
        sku = sku,
        barcode = barcode,
        idempotencyKey = "catalog-change:${UUID.randomUUID()}",
        requestSha256 = "a".repeat(64),
        state = ProductCatalogChangeRepository.STATE_PENDING,
        lastFailureCode = null,
        createdAtEpochMillis = 2_000L,
        reviewedAtEpochMillis = null
    )

    private fun authorityIdentity(): LocalTransportIdentity {
        val entry = DeviceTrustEntry(
            deviceId = AUTHORITY_DEVICE_ID,
            installationId = "authority-installation-id",
            status = "APPROVED",
            role = "INVENTORY_AUTHORITY",
            authorityEpoch = AUTHORITY_EPOCH,
            keyFingerprint = "authority-key-fingerprint",
            credentialSerial = "authority-credential-serial",
            credentialVersion = 1L
        )
        val snapshot = DeviceTrustSnapshot(
            issuer = DeviceTrustPolicy.EXPECTED_ISSUER,
            audience = DeviceTrustPolicy.SNAPSHOT_AUDIENCE,
            snapshotId = "authority-snapshot-001",
            merchantId = MERCHANT_ID,
            storeId = STORE_ID,
            requesterDeviceId = AUTHORITY_DEVICE_ID,
            requesterInstallationId = "authority-installation-id",
            challengeId = "authority-challenge-001",
            challengeNonceSha256 = "b".repeat(64),
            authorityDeviceId = AUTHORITY_DEVICE_ID,
            authorityEpoch = AUTHORITY_EPOCH,
            trustVersion = 1L,
            issuedAtEpochSeconds = 1_000L,
            notBeforeEpochSeconds = 1_000L,
            expiresAtEpochSeconds = 2_000L,
            entries = listOf(entry)
        )
        return LocalTransportIdentity(
            deviceId = AUTHORITY_DEVICE_ID,
            installationId = "authority-installation-id",
            merchantId = MERCHANT_ID,
            storeId = STORE_ID,
            role = "INVENTORY_AUTHORITY",
            keyAlias = "authority-test-key",
            publicKeySpkiBase64Url = "AQ",
            keyFingerprintSha256Hex = "authority-key-fingerprint",
            trustSnapshotJws = "test-only",
            trustSnapshot = snapshot,
            receivedElapsedRealtimeMillis = 1L,
            canRelayTrustSnapshots = true,
            canSubmitStockCommands = true
        )
    }

    private companion object {
        const val MERCHANT_ID = "catalog-test-merchant"
        const val STORE_ID = "catalog-test-store"
        const val AUTHORITY_DEVICE_ID = "catalog-authority-device"
        const val AUTHORITY_EPOCH = 4L
    }
}
