package id.berkahtigaputeri.basicpos.data.local

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryLedgerEventEntity
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import id.berkahtigaputeri.basicpos.data.multiterminal.AuthorityAppendDecision
import id.berkahtigaputeri.basicpos.data.multiterminal.InventoryAuthoritySyncRepository
import id.berkahtigaputeri.basicpos.data.multiterminal.InventoryCatchUpDecision
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class InventoryAuthoritySyncRepositoryTest {
    private val merchantId = "merchant-0001"
    private val storeId = "store-000001"
    private val authorityId = "authority-00001"
    private val authorityEpoch = 7L

    @Test
    fun concurrentWritersAllocateContiguousSequenceAndIdempotencyIsPayloadBound() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = databaseName()
        val database = openDatabase(context, name)
        try {
            val repository = InventoryAuthoritySyncRepository(database)
            val requests = (1..20).map { index -> movement("event-${index.toString().padStart(8, '0')}") }
            val results = coroutineScope {
                requests.map { request ->
                    async(Dispatchers.IO) {
                        database.withTransaction {
                            repository.appendAuthorityEventWithinTransaction(request)
                        }
                    }
                }.awaitAll()
            }
            assertTrue(results.all { it.decision == AuthorityAppendDecision.APPENDED })
            assertEquals((1L..20L).toList(), results.map { it.event.authoritySequence!! }.sorted())
            assertEquals(
                20L,
                database.inventoryAuthoritySyncDao().getAuthoritySequence(
                    merchantId, storeId, authorityId, authorityEpoch
                )
            )

            val original = requests.first()
            val duplicate = database.withTransaction {
                repository.appendAuthorityEventWithinTransaction(original)
            }
            assertEquals(AuthorityAppendDecision.DUPLICATE, duplicate.decision)
            assertEquals(results.first().event.resultPayload, duplicate.event.resultPayload)
            assertEquals(20L, database.inventoryLedgerDao().allEvents().size.toLong())

            val changedPayload = original.copy(
                productNameSnapshot = "Produk berbeda",
                quantityDelta = -2L,
                resultingStockQuantity = 3L
            )
            val conflict = database.withTransaction {
                repository.appendAuthorityEventWithinTransaction(changedPayload)
            }
            assertEquals(AuthorityAppendDecision.IDEMPOTENCY_CONFLICT, conflict.decision)
            assertEquals(20L, database.inventoryAuthoritySyncDao().getAuthoritySequence(
                merchantId, storeId, authorityId, authorityEpoch
            )!!)
            val next = database.withTransaction {
                repository.appendAuthorityEventWithinTransaction(movement("event-00000021"))
            }
            assertEquals(21L, next.event.authoritySequence!!)

            val competingAuthority = movement("event-other-authority").copy(
                originatingDeviceId = "authority-00002",
                authorityDeviceId = "authority-00002",
                idempotencyKey = "inventory-event:other-authority"
            )
            val competingAuthorityFailure = runCatching {
                database.withTransaction {
                    repository.appendAuthorityEventWithinTransaction(competingAuthority)
                }
            }.exceptionOrNull()
            assertTrue(
                "A second device cannot allocate a separate sequence stream in the same store epoch.",
                competingAuthorityFailure is IllegalStateException
            )
            assertEquals(
                21L,
                database.inventoryAuthoritySyncDao().getAuthoritySequence(
                    merchantId, storeId, authorityId, authorityEpoch
                )!!
            )
            assertEquals(21L, database.inventoryLedgerDao().allEvents().size.toLong())
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun failedStockTransactionRollsBackLedgerReceiptAndAuthoritySequenceTogether() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = databaseName()
        val database = openDatabase(context, name)
        try {
            val repository = InventoryAuthoritySyncRepository(database)
            try {
                database.withTransaction {
                    repository.appendAuthorityEventWithinTransaction(movement("event-rollback-0001"))
                    error("force the caller's stock transaction to roll back")
                }
            } catch (_: IllegalStateException) {
                // Expected rollback.
            }
            assertTrue(database.inventoryLedgerDao().allEvents().isEmpty())
            assertTrue(database.inventoryAuthoritySyncDao().getAuthoritySequence(
                merchantId, storeId, authorityId, authorityEpoch
            ) == null)
            val next = database.withTransaction {
                repository.appendAuthorityEventWithinTransaction(movement("event-after-rollback"))
            }
            assertEquals(1L, next.event.authoritySequence)
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun signedCatchUpPagesPersistProjectionDeltasAndRejectUnknownProductWithoutCursorAdvance() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val authorityName = databaseName()
        val replicaName = databaseName()
        val authorityDb = openDatabase(context, authorityName)
        val replicaDb = openDatabase(context, replicaName)
        try {
            val authorityRepo = InventoryAuthoritySyncRepository(authorityDb)
            authorityDb.posDao().insertProductAndGetId(
                ProductEntity(
                    name = "Kopi",
                    sku = "KOPI-01",
                    priceRupiah = 15_000L,
                    stockQuantity = 5L,
                    updatedAtEpochMillis = 900L,
                    syncId = "product-sync-000001"
                )
            )
            val replicaRepo = InventoryAuthoritySyncRepository(replicaDb)
            val initialSnapshot = authorityRepo.createSignedStockSnapshot(
                merchantId, storeId, authorityId, authorityEpoch
            )
            val initialCutover = replicaRepo.applySignedStockSnapshot(
                initialSnapshot.payloadJson, initialSnapshot.payloadSha256,
                merchantId, storeId, authorityId, authorityEpoch, nowEpochMillis = 9_000L
            )
            assertEquals(InventoryCatchUpDecision.APPLIED, initialCutover.decision)
            assertEquals(0L, initialCutover.lastAppliedSequence)
            assertEquals(5L, replicaDb.inventoryAuthoritySyncDao().allReplicaStockProjections(
                merchantId, storeId, authorityId, authorityEpoch
            ).single().stockQuantity)
            (1..5).forEach { index ->
                authorityDb.withTransaction {
                    authorityRepo.appendAuthorityEventWithinTransaction(
                        movement("event-${index.toString().padStart(8, '0')}")
                    )
                }
            }

            val firstPage = authorityRepo.createSignedPage(
                merchantId, storeId, authorityId, authorityEpoch, afterSequence = 0L, requestedPageSize = 2
            )
            val first = replicaRepo.applySignedPage(
                firstPage.payloadJson, firstPage.payloadSha256,
                merchantId, storeId, authorityId, authorityEpoch, nowEpochMillis = 10_000L
            )
            assertEquals(InventoryCatchUpDecision.APPLIED, first.decision)
            assertEquals(2L, first.lastAppliedSequence)
            assertEquals(5L, first.highWaterSequence)
            assertTrue(first.hasMore)

            val secondPage = authorityRepo.createSignedPage(
                merchantId, storeId, authorityId, authorityEpoch,
                afterSequence = first.lastAppliedSequence, requestedPageSize = 2
            )
            val second = replicaRepo.applySignedPage(
                secondPage.payloadJson, secondPage.payloadSha256,
                merchantId, storeId, authorityId, authorityEpoch, nowEpochMillis = 11_000L
            )
            assertEquals(InventoryCatchUpDecision.APPLIED, second.decision)
            assertEquals(4L, second.lastAppliedSequence)
            assertTrue(second.hasMore)

            val thirdPage = authorityRepo.createSignedPage(
                merchantId, storeId, authorityId, authorityEpoch,
                afterSequence = second.lastAppliedSequence, requestedPageSize = 2
            )
            val third = replicaRepo.applySignedPage(
                thirdPage.payloadJson, thirdPage.payloadSha256,
                merchantId, storeId, authorityId, authorityEpoch, nowEpochMillis = 12_000L
            )
            assertEquals(InventoryCatchUpDecision.APPLIED, third.decision)
            assertEquals(5L, third.lastAppliedSequence)
            assertFalse(third.hasMore)

            assertEquals(5L, replicaDb.inventoryAuthoritySyncDao().countReplicaEvents())
            assertEquals(
                5L,
                replicaRepo.currentReplicaSequence(merchantId, storeId, authorityId, authorityEpoch)
            )
            val convergedProjection = replicaDb.inventoryAuthoritySyncDao().allReplicaStockProjections(
                merchantId, storeId, authorityId, authorityEpoch
            ).single()
            assertEquals(4L, convergedProjection.stockQuantity)
            assertEquals(5L, convergedProjection.lastAuthoritySequence)
            assertEquals(12_000L, convergedProjection.appliedAtEpochMillis)
            val replayed = replicaRepo.applySignedPage(
                firstPage.payloadJson, firstPage.payloadSha256,
                merchantId, storeId, authorityId, authorityEpoch, nowEpochMillis = 12_500L
            )
            assertEquals(InventoryCatchUpDecision.GAP, replayed.decision)
            assertEquals(4L, replicaDb.inventoryAuthoritySyncDao().allReplicaStockProjections(
                merchantId, storeId, authorityId, authorityEpoch
            ).single().stockQuantity)
            authorityDb.withTransaction {
                authorityRepo.appendAuthorityEventWithinTransaction(
                    movement("unknown-product-event", productSyncId = "unknown-product-sync")
                )
            }
            val unknownProductPage = authorityRepo.createSignedPage(
                merchantId, storeId, authorityId, authorityEpoch,
                afterSequence = 5L, requestedPageSize = 2
            )
            val unknownProduct = replicaRepo.applySignedPage(
                unknownProductPage.payloadJson, unknownProductPage.payloadSha256,
                merchantId, storeId, authorityId, authorityEpoch, nowEpochMillis = 12_750L
            )
            assertEquals(InventoryCatchUpDecision.UNKNOWN_PRODUCT, unknownProduct.decision)
            assertEquals(5L, replicaRepo.currentReplicaSequence(merchantId, storeId, authorityId, authorityEpoch))
            assertEquals(5L, replicaDb.inventoryAuthoritySyncDao().countReplicaEvents())
            assertTrue(replicaRepo.replicaStockProjections(
                merchantId, storeId, "authority-from-tenant-y", authorityEpoch, listOf("product-sync-000001")
            ).isEmpty())
            assertTrue(replicaRepo.replicaStockProjections(
                "merchant-tenant-y", "store-tenant-y", authorityId, authorityEpoch, listOf("product-sync-000001")
            ).isEmpty())
            val badDigest = replicaRepo.applySignedPage(
                thirdPage.payloadJson, "0".repeat(64),
                merchantId, storeId, authorityId, authorityEpoch, nowEpochMillis = 13_000L
            )
            assertEquals(InventoryCatchUpDecision.INVALID, badDigest.decision)
            assertEquals(5L, replicaRepo.currentReplicaSequence(merchantId, storeId, authorityId, authorityEpoch))
        } finally {
            authorityDb.close()
            replicaDb.close()
            context.deleteDatabase(authorityName)
            context.deleteDatabase(replicaName)
        }
    }

    @Test
    fun signedStockSnapshotAndDeltasConvergeWithoutMutatingReplicaProductRows() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val authorityName = databaseName()
        val replicaName = databaseName()
        val authorityDb = openDatabase(context, authorityName)
        val replicaDb = openDatabase(context, replicaName)
        try {
            val authorityRepo = InventoryAuthoritySyncRepository(authorityDb)
            (1..5).forEach { index ->
                authorityDb.withTransaction {
                    authorityRepo.appendAuthorityEventWithinTransaction(
                        movement("snapshot-event-${index.toString().padStart(8, '0')}")
                    )
                }
            }
            val syncId = "product-sync-000001"
            authorityDb.posDao().insertProductAndGetId(
                ProductEntity(
                    name = "Kopi",
                    sku = "KOPI-01",
                    priceRupiah = 15_000L,
                    stockQuantity = 7L,
                    barcode = "0123456789012",
                    updatedAtEpochMillis = 1_000L,
                    syncId = syncId
                )
            )

            val snapshot = authorityRepo.createSignedStockSnapshot(
                merchantId, storeId, authorityId, authorityEpoch
            )
            assertTrue(snapshot.payloadSha256.matches(Regex("[a-f0-9]{64}")))
            assertTrue(snapshot.payloadJson.contains(syncId))
            assertTrue(snapshot.payloadJson.contains("\"stockQuantity\":7"))

            replicaDb.posDao().insertProductAndGetId(
                ProductEntity(
                    name = "Replica local name",
                    sku = "LOCAL-SKU",
                    barcode = "LOCAL-BARCODE",
                    priceRupiah = 29_000L,
                    stockQuantity = 3L,
                    updatedAtEpochMillis = 2_000L,
                    inventoryValueRupiah = 9_000L,
                    syncId = syncId
                )
            )
            val replicaRepo = InventoryAuthoritySyncRepository(replicaDb)
            val applied = replicaRepo.applySignedStockSnapshot(
                snapshot.payloadJson,
                snapshot.payloadSha256,
                merchantId,
                storeId,
                authorityId,
                authorityEpoch,
                nowEpochMillis = 20_000L
            )
            assertEquals(InventoryCatchUpDecision.APPLIED, applied.decision)
            assertEquals(5L, applied.lastAppliedSequence)
            assertEquals(
                5L,
                replicaRepo.currentReplicaSequence(merchantId, storeId, authorityId, authorityEpoch)
            )
            assertEquals(1L, replicaDb.posDao().getProductCountOnce())
            val replicaLocalProduct = replicaDb.posDao().getProductBySyncId(syncId)!!
            assertEquals("Kopi", replicaLocalProduct.name)
            assertEquals("KOPI-01", replicaLocalProduct.sku)
            assertEquals("0123456789012", replicaLocalProduct.barcode)
            assertEquals(29_000L, replicaLocalProduct.priceRupiah)
            assertEquals(3L, replicaLocalProduct.stockQuantity)
            assertEquals(9_000L, replicaLocalProduct.inventoryValueRupiah)
            val storedSnapshot = replicaDb.inventoryAuthoritySyncDao().getReplicaSyncState(
                merchantId, storeId, authorityId, authorityEpoch
            )
            assertEquals(snapshot.payloadJson, storedSnapshot?.lastSnapshotPayload)
            val snapshotProjection = replicaDb.inventoryAuthoritySyncDao().allReplicaStockProjections(
                merchantId, storeId, authorityId, authorityEpoch
            ).single()
            assertEquals(syncId, snapshotProjection.productSyncId)
            assertEquals(7L, snapshotProjection.stockQuantity)
            assertEquals("0123456789012", snapshotProjection.barcodeSnapshot)
            assertFalse(snapshotProjection.isTombstoned)
            assertEquals(5L, snapshotProjection.lastAuthoritySequence)
            assertEquals(
                JSONObject(snapshot.payloadJson).getLong("snapshotCreatedAtEpochMillis"),
                snapshotProjection.authorityRecordedAtEpochMillis
            )

            authorityDb.withTransaction {
                authorityRepo.appendAuthorityEventWithinTransaction(movement("snapshot-event-00000006"))
            }
            val page = authorityRepo.createSignedPage(
                merchantId, storeId, authorityId, authorityEpoch,
                afterSequence = applied.lastAppliedSequence, requestedPageSize = 2
            )
            val caughtUp = replicaRepo.applySignedPage(
                page.payloadJson, page.payloadSha256,
                merchantId, storeId, authorityId, authorityEpoch, nowEpochMillis = 21_000L
            )
            assertEquals(InventoryCatchUpDecision.APPLIED, caughtUp.decision)
            assertEquals(6L, caughtUp.lastAppliedSequence)
            assertFalse(caughtUp.hasMore)
            val deltaProjection = replicaDb.inventoryAuthoritySyncDao().allReplicaStockProjections(
                merchantId, storeId, authorityId, authorityEpoch
            ).single()
            assertEquals(4L, deltaProjection.stockQuantity)
            assertEquals(6L, deltaProjection.lastAuthoritySequence)
            assertEquals(1_000L, deltaProjection.authorityRecordedAtEpochMillis)
            assertEquals(snapshot.payloadJson, replicaDb.inventoryAuthoritySyncDao().getReplicaSyncState(
                merchantId, storeId, authorityId, authorityEpoch
            )?.lastSnapshotPayload)

            val badEpoch = replicaRepo.applySignedStockSnapshot(
                snapshot.payloadJson,
                snapshot.payloadSha256,
                merchantId,
                storeId,
                authorityId,
                authorityEpoch + 1L,
                nowEpochMillis = 22_000L
            )
            assertEquals(InventoryCatchUpDecision.WRONG_EPOCH, badEpoch.decision)
        } finally {
            authorityDb.close()
            replicaDb.close()
            context.deleteDatabase(authorityName)
            context.deleteDatabase(replicaName)
        }
    }

    @Test
    fun signedProductTombstoneRetainsLastStockAndIsScopedToAuthorityEpoch() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val authorityName = databaseName()
        val replicaName = databaseName()
        val authorityDb = openDatabase(context, authorityName)
        val replicaDb = openDatabase(context, replicaName)
        try {
            val authorityRepo = InventoryAuthoritySyncRepository(authorityDb)
            val productId = authorityDb.posDao().insertProductAndGetId(
                ProductEntity(
                    name = "Kopi",
                    sku = "KOPI-01",
                    barcode = "0123456789012",
                    priceRupiah = 15_000L,
                    stockQuantity = 7L,
                    updatedAtEpochMillis = 1_000L,
                    syncId = "product-sync-000001"
                )
            )
            val replicaRepo = InventoryAuthoritySyncRepository(replicaDb)
            val snapshot = authorityRepo.createSignedStockSnapshot(
                merchantId, storeId, authorityId, authorityEpoch
            )
            assertEquals(
                InventoryCatchUpDecision.APPLIED,
                replicaRepo.applySignedStockSnapshot(
                    snapshot.payloadJson, snapshot.payloadSha256,
                    merchantId, storeId, authorityId, authorityEpoch, nowEpochMillis = 10_000L
                ).decision
            )
            authorityDb.withTransaction {
                authorityRepo.appendAuthorityEventWithinTransaction(
                    movement("product-tombstone-event").copy(
                        movementType = "PRODUCT_TOMBSTONE",
                        quantityDelta = 0L,
                        resultingStockQuantity = 7L
                    )
                )
                authorityDb.posDao().getProductById(productId)?.let {
                    authorityDb.posDao().deleteProduct(it)
                }
            }
            val page = authorityRepo.createSignedPage(
                merchantId, storeId, authorityId, authorityEpoch, afterSequence = 0L, requestedPageSize = 2
            )
            val applied = replicaRepo.applySignedPage(
                page.payloadJson, page.payloadSha256,
                merchantId, storeId, authorityId, authorityEpoch, nowEpochMillis = 11_000L
            )
            assertEquals(InventoryCatchUpDecision.APPLIED, applied.decision)
            val projection = replicaDb.inventoryAuthoritySyncDao().allReplicaStockProjections(
                merchantId, storeId, authorityId, authorityEpoch
            ).single()
            assertTrue(projection.isTombstoned)
            assertEquals(7L, projection.stockQuantity)
            assertEquals(1L, projection.lastAuthoritySequence)
            assertEquals("0123456789012", projection.barcodeSnapshot)
            assertEquals("Kopi", replicaDb.posDao().getProductBySyncId("product-sync-000001")?.name)
            assertEquals(1L, replicaDb.posDao().getProductCountOnce())

            // A replica joining after deletion must receive the tombstone in its first snapshot.
            val lateReplicaName = databaseName()
            val lateReplicaDb = openDatabase(context, lateReplicaName)
            try {
                val lateReplicaRepo = InventoryAuthoritySyncRepository(lateReplicaDb)
                val tombstoneSnapshot = authorityRepo.createSignedStockSnapshot(
                    merchantId, storeId, authorityId, authorityEpoch
                )
                val lateResult = lateReplicaRepo.applySignedStockSnapshot(
                    tombstoneSnapshot.payloadJson,
                    tombstoneSnapshot.payloadSha256,
                    merchantId,
                    storeId,
                    authorityId,
                    authorityEpoch,
                    nowEpochMillis = 12_000L
                )
                assertEquals(InventoryCatchUpDecision.APPLIED, lateResult.decision)
                val lateProjection = lateReplicaDb.inventoryAuthoritySyncDao().allReplicaStockProjections(
                    merchantId, storeId, authorityId, authorityEpoch
                ).single()
                assertTrue(lateProjection.isTombstoned)
                assertEquals(7L, lateProjection.stockQuantity)
                assertEquals(1L, lateProjection.lastAuthoritySequence)
                assertEquals(0L, lateReplicaDb.posDao().getProductCountOnce())
            } finally {
                lateReplicaDb.close()
                context.deleteDatabase(lateReplicaName)
            }
        } finally {
            authorityDb.close()
            replicaDb.close()
            context.deleteDatabase(authorityName)
            context.deleteDatabase(replicaName)
        }
    }

    @Test
    fun signedSnapshotRejectsReplicaLocalBarcodeConflictWithoutAdvancingCursor() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val authorityName = databaseName()
        val replicaName = databaseName()
        val authorityDb = openDatabase(context, authorityName)
        val replicaDb = openDatabase(context, replicaName)
        try {
            authorityDb.posDao().insertProductAndGetId(
                ProductEntity(
                    name = "Authority Kopi",
                    sku = "AUTH-KOPI",
                    barcode = "0123456789012",
                    priceRupiah = 15_000L,
                    stockQuantity = 5L,
                    updatedAtEpochMillis = 1_000L,
                    syncId = "authority-product-sync"
                )
            )
            replicaDb.posDao().insertProductAndGetId(
                ProductEntity(
                    name = "Replica Teh",
                    sku = "LOCAL-TEH",
                    barcode = "0123456789012",
                    priceRupiah = 8_000L,
                    stockQuantity = 2L,
                    updatedAtEpochMillis = 2_000L,
                    inventoryValueRupiah = 4_000L,
                    syncId = "replica-local-product"
                )
            )
            val authorityRepo = InventoryAuthoritySyncRepository(authorityDb)
            val replicaRepo = InventoryAuthoritySyncRepository(replicaDb)
            val snapshot = authorityRepo.createSignedStockSnapshot(
                merchantId, storeId, authorityId, authorityEpoch
            )
            val result = replicaRepo.applySignedStockSnapshot(
                snapshot.payloadJson, snapshot.payloadSha256,
                merchantId, storeId, authorityId, authorityEpoch, nowEpochMillis = 3_000L
            )
            assertEquals(InventoryCatchUpDecision.CONFLICT, result.decision)
            assertEquals(0L, replicaRepo.currentReplicaSequence(merchantId, storeId, authorityId, authorityEpoch))
            assertTrue(replicaDb.inventoryAuthoritySyncDao().allReplicaStockProjections(
                merchantId, storeId, authorityId, authorityEpoch
            ).isEmpty())
            assertEquals("Replica Teh", replicaDb.posDao().getProductBySyncId("replica-local-product")?.name)
        } finally {
            authorityDb.close()
            replicaDb.close()
            context.deleteDatabase(authorityName)
            context.deleteDatabase(replicaName)
        }
    }

    @Test
    fun authorityRejectsReplicaCatalogBarcodeConflictWithoutReplacingExistingProduct() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = databaseName()
        val database = openDatabase(context, name)
        try {
            val dao = database.posDao()
            val existingId = dao.insertProductAndGetId(
                ProductEntity(
                    name = "Kopi",
                    sku = "KOPI-01",
                    barcode = "0123456789012",
                    priceRupiah = 15_000L,
                    stockQuantity = 0L,
                    updatedAtEpochMillis = 1_000L,
                    syncId = "product-sync-000001"
                )
            )
            val conflict = runCatching {
                dao.upsertProductWithUniqueIdentifiers(
                    ProductEntity(
                        name = "Teh",
                        sku = "TEH-01",
                        barcode = "0123456789012",
                        priceRupiah = 10_000L,
                        stockQuantity = 0L,
                        updatedAtEpochMillis = 2_000L,
                        syncId = "product-sync-000002"
                    )
                )
            }.exceptionOrNull()
            assertEquals("Barcode sudah digunakan oleh produk lain.", conflict?.message)
            assertEquals(1L, dao.getProductCountOnce())
            assertEquals("Kopi", dao.getProductById(existingId)?.name)
            assertEquals("product-sync-000001", dao.getProductByBarcode("0123456789012")?.syncId)
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    private fun movement(
        eventId: String,
        productSyncId: String = "product-sync-000001"
    ) = InventoryLedgerEventEntity(
        eventId = eventId,
        merchantId = merchantId,
        storeId = storeId,
        productSyncId = productSyncId,
        productNameSnapshot = "Kopi",
        skuSnapshot = "KOPI-01",
        movementType = "MANUAL_ADJUSTMENT",
        quantityDelta = -1L,
        resultingStockQuantity = 4L,
        originatingDeviceId = authorityId,
        authorityDeviceId = authorityId,
        authorityEpoch = authorityEpoch,
        authoritySequence = null,
        idempotencyKey = "inventory-event:$eventId",
        occurredAtEpochMillis = 900L,
        recordedAtEpochMillis = 1_000L
    )

    private fun openDatabase(context: Context, name: String) =
        Room.databaseBuilder(context, BerkahPosDatabase::class.java, name)
            .addCallback(BerkahPosDatabase.INVENTORY_LEDGER_IMMUTABILITY_CALLBACK)
            .addMigrations(
                BerkahPosDatabase.MIGRATION_1_2,
                BerkahPosDatabase.MIGRATION_2_3,
                BerkahPosDatabase.MIGRATION_3_4,
                BerkahPosDatabase.MIGRATION_4_5,
                BerkahPosDatabase.MIGRATION_5_6,
                BerkahPosDatabase.MIGRATION_6_7,
                BerkahPosDatabase.MIGRATION_7_8,
                BerkahPosDatabase.MIGRATION_8_9,
                BerkahPosDatabase.MIGRATION_9_10,
                BerkahPosDatabase.MIGRATION_10_11,
                BerkahPosDatabase.MIGRATION_11_12,
                BerkahPosDatabase.MIGRATION_12_13
            )
            .build()

    private fun databaseName() = "ocde-authority-sync-${UUID.randomUUID()}.db"
}
