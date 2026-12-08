package id.berkahtigaputeri.basicpos.data.multiterminal

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.entity.ProductEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class StockReservationRepositoryTest {

    @Test
    fun activeReservationsPreventOversubscriptionAndCancelReleasesCapacity() = runBlocking {
        withDatabase { database, repository ->
            insertProduct(database, "product-a", stock = 5)
            val first = prepare(database, repository, sender = "replica-a", key = "reserve-first", lines = listOf(line("product-a", 4)))
            assertEquals(StockReservationRepository.RESULT_GRANTED, first.resultCode)

            val second = prepare(database, repository, sender = "replica-b", key = "reserve-second", lines = listOf(line("product-a", 2)))
            assertEquals("STOCK_RESERVATION_INSUFFICIENT_STOCK", second.resultCode)

            val grant = first.grant()
            val cancelled = database.withTransaction {
                repository.cancelWithinTransaction(
                    merchantId = MERCHANT,
                    storeId = STORE,
                    authorityDeviceId = AUTHORITY,
                    authorityEpoch = EPOCH,
                    senderDeviceId = "replica-a",
                    senderInstallationId = "install-replica-a",
                    reservationId = grant.reservationId,
                    reservationToken = grant.reservationToken,
                    cartFingerprint = grant.cartFingerprint,
                    trustedNowEpochSeconds = NOW,
                    nowEpochMillis = NOW_MILLIS
                )
            }
            assertEquals("STOCK_RESERVATION_CANCELLED", cancelled.resultCode)

            val afterCancel = prepare(database, repository, sender = "replica-b", key = "reserve-after-cancel", lines = listOf(line("product-a", 5)))
            assertEquals(StockReservationRepository.RESULT_GRANTED, afterCancel.resultCode)
            assertEquals(5L, database.posDao().getProductBySyncId("product-a")!!.stockQuantity)
        }
    }

    @Test
    fun commitDecrementsStockAndAppendsOneImmutableAuthorityEventOnlyOnce() = runBlocking {
        withDatabase { database, repository ->
            insertProduct(database, "product-a", stock = 5)
            val prepared = prepare(database, repository, lines = listOf(line("product-a", 3)))
            val grant = prepared.grant()

            val first = database.withTransaction {
                repository.commitWithinTransaction(
                    merchantId = MERCHANT,
                    storeId = STORE,
                    authorityDeviceId = AUTHORITY,
                    authorityEpoch = EPOCH,
                    senderDeviceId = REPLICA,
                    senderInstallationId = "install-$REPLICA",
                    reservationId = grant.reservationId,
                    reservationToken = grant.reservationToken,
                    cartFingerprint = grant.cartFingerprint,
                    trustedNowEpochSeconds = NOW,
                    nowEpochMillis = NOW_MILLIS + 1
                )
            }
            assertEquals("STOCK_RESERVATION_COMMITTED", first.resultCode)
            assertEquals(2L, database.posDao().getProductBySyncId("product-a")!!.stockQuantity)

            val duplicate = database.withTransaction {
                repository.commitWithinTransaction(
                    merchantId = MERCHANT,
                    storeId = STORE,
                    authorityDeviceId = AUTHORITY,
                    authorityEpoch = EPOCH,
                    senderDeviceId = REPLICA,
                    senderInstallationId = "install-$REPLICA",
                    reservationId = grant.reservationId,
                    reservationToken = grant.reservationToken,
                    cartFingerprint = grant.cartFingerprint,
                    trustedNowEpochSeconds = NOW,
                    nowEpochMillis = NOW_MILLIS + 2
                )
            }
            assertEquals("STOCK_RESERVATION_ALREADY_COMMITTED", duplicate.resultCode)
            assertEquals(2L, database.posDao().getProductBySyncId("product-a")!!.stockQuantity)
            assertEquals(1L, scalarLong(database, "SELECT COUNT(*) FROM inventory_ledger_events"))
            assertEquals(1L, scalarLong(database, "SELECT lastSequence FROM inventory_authority_sequences"))
        }
    }

    @Test
    fun idempotencyRejectsChangedCartAndCommitRejectsWrongToken() = runBlocking {
        withDatabase { database, repository ->
            insertProduct(database, "product-a", stock = 5)
            val prepared = prepare(database, repository, key = "same-reservation-key", lines = listOf(line("product-a", 2)))
            assertEquals(StockReservationRepository.RESULT_GRANTED, prepared.resultCode)

            val changed = prepare(
                database,
                repository,
                sender = REPLICA,
                key = "same-reservation-key",
                lines = listOf(line("product-a", 3))
            )
            assertEquals("STOCK_RESERVATION_IDEMPOTENCY_CONFLICT", changed.resultCode)

            val grant = prepared.grant()
            val replacedInstallation = database.withTransaction {
                repository.commitWithinTransaction(
                    merchantId = MERCHANT,
                    storeId = STORE,
                    authorityDeviceId = AUTHORITY,
                    authorityEpoch = EPOCH,
                    senderDeviceId = REPLICA,
                    senderInstallationId = "replacement-installation",
                    reservationId = grant.reservationId,
                    reservationToken = grant.reservationToken,
                    cartFingerprint = grant.cartFingerprint,
                    trustedNowEpochSeconds = NOW,
                    nowEpochMillis = NOW_MILLIS
                )
            }
            assertEquals("STOCK_RESERVATION_INVALID_TOKEN_OR_SCOPE", replacedInstallation.resultCode)

            val rejected = database.withTransaction {
                repository.commitWithinTransaction(
                    merchantId = MERCHANT,
                    storeId = STORE,
                    authorityDeviceId = AUTHORITY,
                    authorityEpoch = EPOCH,
                    senderDeviceId = REPLICA,
                    senderInstallationId = "install-$REPLICA",
                    reservationId = grant.reservationId,
                    reservationToken = "not-the-issued-token",
                    cartFingerprint = grant.cartFingerprint,
                    trustedNowEpochSeconds = NOW,
                    nowEpochMillis = NOW_MILLIS
                )
            }
            assertEquals("STOCK_RESERVATION_INVALID_TOKEN_OR_SCOPE", rejected.resultCode)
            assertEquals(5L, database.posDao().getProductBySyncId("product-a")!!.stockQuantity)
        }
    }

    @Test
    fun expiredReservationStopsCountingAndCannotCommit() = runBlocking {
        withDatabase { database, repository ->
            insertProduct(database, "product-a", stock = 5)
            val prepared = prepare(database, repository, lines = listOf(line("product-a", 5)))
            val grant = prepared.grant()
            val afterExpiry = grant.expiresAtEpochSeconds + 1

            val expiredCommit = database.withTransaction {
                repository.commitWithinTransaction(
                    merchantId = MERCHANT,
                    storeId = STORE,
                    authorityDeviceId = AUTHORITY,
                    authorityEpoch = EPOCH,
                    senderDeviceId = REPLICA,
                    senderInstallationId = "install-$REPLICA",
                    reservationId = grant.reservationId,
                    reservationToken = grant.reservationToken,
                    cartFingerprint = grant.cartFingerprint,
                    trustedNowEpochSeconds = afterExpiry,
                    nowEpochMillis = NOW_MILLIS + 100_000
                )
            }
            assertEquals("STOCK_RESERVATION_EXPIRED", expiredCommit.resultCode)

            val replacement = prepare(
                database,
                repository,
                sender = "replica-b",
                key = "reserve-after-expiry",
                lines = listOf(line("product-a", 5)),
                now = afterExpiry,
                nowMillis = NOW_MILLIS + 100_000
            )
            assertEquals(StockReservationRepository.RESULT_GRANTED, replacement.resultCode)
            assertEquals(5L, database.posDao().getProductBySyncId("product-a")!!.stockQuantity)
        }
    }

    @Test
    fun authorityCheckoutCannotConsumeReservedQuantity() = runBlocking {
        withDatabase { database, repository ->
            insertProduct(database, "product-a", stock = 5)
            val prepared = prepare(database, repository, lines = listOf(line("product-a", 4)))
            assertEquals(StockReservationRepository.RESULT_GRANTED, prepared.resultCode)

            var blocked = false
            try {
                database.withTransaction {
                    repository.requireAvailableForAuthoritySale(
                        merchantId = MERCHANT,
                        storeId = STORE,
                        authorityEpoch = EPOCH,
                        productSyncId = "product-a",
                        currentStockQuantity = 5,
                        requestedQuantity = 2,
                        trustedNowEpochSeconds = NOW,
                        nowEpochMillis = NOW_MILLIS
                    )
                }
            } catch (_: IllegalStateException) {
                blocked = true
            }
            assertTrue(blocked)

            database.withTransaction {
                repository.requireAvailableForAuthoritySale(
                    merchantId = MERCHANT,
                    storeId = STORE,
                    authorityEpoch = EPOCH,
                    productSyncId = "product-a",
                    currentStockQuantity = 5,
                    requestedQuantity = 1,
                    trustedNowEpochSeconds = NOW,
                    nowEpochMillis = NOW_MILLIS
                )
            }
        }
    }

    @Test
    fun concurrentPrepareRequestsCannotReserveMoreThanOnHandStock() = runBlocking {
        withDatabase { database, repository ->
            insertProduct(database, "product-a", stock = 5)
            val attempts = listOf("replica-a", "replica-b").mapIndexed { index, sender ->
                async(Dispatchers.IO) {
                    prepare(
                        database,
                        repository,
                        sender = sender,
                        key = "concurrent-reserve-$index",
                        lines = listOf(line("product-a", 3))
                    ).resultCode
                }
            }.map { it.await() }
            assertEquals(1, attempts.count { it == StockReservationRepository.RESULT_GRANTED })
            assertEquals(1, attempts.count { it == "STOCK_RESERVATION_INSUFFICIENT_STOCK" })
            assertEquals(5L, database.posDao().getProductBySyncId("product-a")!!.stockQuantity)
        }
    }

    @Test
    fun commitPrevalidatesEveryLineBeforeChangingAnyStock() = runBlocking {
        withDatabase { database, repository ->
            insertProduct(database, "product-a", stock = 5)
            insertProduct(database, "product-b", stock = 5)
            val prepared = prepare(
                database,
                repository,
                lines = listOf(line("product-a", 2), line("product-b", 2))
            )
            val grant = prepared.grant()
            database.withTransaction {
                val productB = database.posDao().getProductBySyncId("product-b")!!
                database.posDao().updateProductInventory(productB.id, 1, null)
            }

            val result = database.withTransaction {
                repository.commitWithinTransaction(
                    merchantId = MERCHANT,
                    storeId = STORE,
                    authorityDeviceId = AUTHORITY,
                    authorityEpoch = EPOCH,
                    senderDeviceId = REPLICA,
                    senderInstallationId = "install-$REPLICA",
                    reservationId = grant.reservationId,
                    reservationToken = grant.reservationToken,
                    cartFingerprint = grant.cartFingerprint,
                    trustedNowEpochSeconds = NOW,
                    nowEpochMillis = NOW_MILLIS + 1
                )
            }
            assertEquals("STOCK_RESERVATION_INVALIDATED", result.resultCode)
            assertEquals(5L, database.posDao().getProductBySyncId("product-a")!!.stockQuantity)
            assertEquals(1L, database.posDao().getProductBySyncId("product-b")!!.stockQuantity)
            assertEquals(0L, scalarLong(database, "SELECT COUNT(*) FROM inventory_ledger_events"))
        }
    }

    @Test
    fun preparedReservationSurvivesAuthorityDatabaseRestartAndCanCommit() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "stock-reservation-restart-${UUID.randomUUID()}.db"
        var database = Room.databaseBuilder(context, BerkahPosDatabase::class.java, databaseName)
            .addCallback(BerkahPosDatabase.INVENTORY_LEDGER_IMMUTABILITY_CALLBACK)
            .allowMainThreadQueries()
            .build()
        try {
            insertProduct(database, "product-a", stock = 5)
            var repository = StockReservationRepository(database)
            val prepared = prepare(
                database,
                repository,
                sender = REPLICA,
                key = "reservation-survives-restart",
                lines = listOf(line("product-a", 2))
            )
            val grant = prepared.grant()
            database.close()

            database = Room.databaseBuilder(context, BerkahPosDatabase::class.java, databaseName)
                .addCallback(BerkahPosDatabase.INVENTORY_LEDGER_IMMUTABILITY_CALLBACK)
                .allowMainThreadQueries()
                .build()
            repository = StockReservationRepository(database)
            val committed = database.withTransaction {
                repository.commitWithinTransaction(
                    merchantId = MERCHANT,
                    storeId = STORE,
                    authorityDeviceId = AUTHORITY,
                    authorityEpoch = EPOCH,
                    senderDeviceId = REPLICA,
                    senderInstallationId = "install-$REPLICA",
                    reservationId = grant.reservationId,
                    reservationToken = grant.reservationToken,
                    cartFingerprint = grant.cartFingerprint,
                    trustedNowEpochSeconds = NOW,
                    nowEpochMillis = NOW_MILLIS + 1
                )
            }
            assertEquals("STOCK_RESERVATION_COMMITTED", committed.resultCode)
            assertEquals(3L, database.posDao().getProductBySyncId("product-a")!!.stockQuantity)
        } finally {
            database.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun clientCommitQueueIsDurableAndAbandonedPrepareBecomesCancelPending() = runBlocking {
        withDatabase { database, repository ->
            val fingerprint = StockReservationRepository.fingerprint(listOf(line("product-a", 1)))
            val grant = StockReservationGrant(
                reservationId = "reservation-client-queue",
                reservationToken = "opaque-reservation-token",
                cartFingerprint = fingerprint,
                expiresAtEpochSeconds = NOW + StockReservationRepository.RESERVATION_TTL_SECONDS
            )
            repository.persistClientGrant(
                merchantId = MERCHANT,
                storeId = STORE,
                authorityDeviceId = AUTHORITY,
                authorityEpoch = EPOCH,
                senderDeviceId = REPLICA,
                senderInstallationId = "install-$REPLICA",
                grant = grant,
                nowEpochMillis = NOW_MILLIS
            )
            assertTrue(repository.markClientCommitPending(grant.reservationId, NOW_MILLIS + 1))
            var queued = repository.getClientCommand(grant.reservationId)!!
            assertEquals(StockReservationRepository.CLIENT_COMMIT_PENDING, queued.state)
            assertTrue(repository.scheduleClientRetry(queued, NOW_MILLIS + 2, "NO_AUTHORITY"))
            queued = repository.getClientCommand(grant.reservationId)!!
            assertEquals(1, queued.attemptCount)
            assertTrue(queued.nextAttemptAtEpochMillis > NOW_MILLIS + 2)
            assertEquals(
                0,
                repository.cancelAbandonedClientGrants(NOW_MILLIS + 3)
            )
            assertEquals(StockReservationRepository.CLIENT_COMMIT_PENDING, repository.getClientCommand(grant.reservationId)!!.state)

            val abandonedGrant = grant.copy(reservationId = "reservation-abandoned-prepare")
            repository.persistClientGrant(
                merchantId = MERCHANT,
                storeId = STORE,
                authorityDeviceId = AUTHORITY,
                authorityEpoch = EPOCH,
                senderDeviceId = REPLICA,
                senderInstallationId = "install-$REPLICA",
                grant = abandonedGrant,
                nowEpochMillis = NOW_MILLIS + 4
            )
            assertEquals(1, repository.cancelAbandonedClientGrants(NOW_MILLIS + 5))
            val cancel = repository.getClientCommand(abandonedGrant.reservationId)!!
            assertEquals(StockReservationRepository.CLIENT_CANCEL_PENDING, cancel.state)
        }
    }

    private suspend fun withDatabase(
        block: suspend (BerkahPosDatabase, StockReservationRepository) -> Unit
    ) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, BerkahPosDatabase::class.java)
            .addCallback(BerkahPosDatabase.INVENTORY_LEDGER_IMMUTABILITY_CALLBACK)
            .allowMainThreadQueries()
            .build()
        try {
            val repository = StockReservationRepository(database)
            block(database, repository)
        } finally {
            database.close()
        }
    }

    private suspend fun insertProduct(
        database: BerkahPosDatabase,
        syncId: String,
        stock: Long
    ) {
        database.posDao().insertProductAndGetId(
            ProductEntity(
                name = syncId,
                priceRupiah = 1_000,
                stockQuantity = stock,
                updatedAtEpochMillis = NOW_MILLIS,
                inventoryValueRupiah = null,
                syncId = syncId
            )
        )
    }

    private suspend fun prepare(
        database: BerkahPosDatabase,
        repository: StockReservationRepository,
        sender: String = REPLICA,
        key: String = "reservation-key-$sender",
        lines: List<StockReservationLine>,
        now: Long = NOW,
        nowMillis: Long = NOW_MILLIS
    ): DurableCommandResult {
        val fingerprint = StockReservationRepository.fingerprint(lines)
        return database.withTransaction {
            repository.prepareWithinTransaction(
                merchantId = MERCHANT,
                storeId = STORE,
                authorityDeviceId = AUTHORITY,
                authorityEpoch = EPOCH,
                senderDeviceId = sender,
                senderInstallationId = "install-$sender",
                idempotencyKey = key,
                cartFingerprint = fingerprint,
                requestedLines = lines,
                trustedNowEpochSeconds = now,
                nowEpochMillis = nowMillis
            )
        }
    }

    private fun DurableCommandResult.grant(): StockReservationGrant {
        assertEquals(StockReservationRepository.RESULT_GRANTED, resultCode)
        val payload = JSONObject(resultPayload)
        return StockReservationGrant(
            reservationId = payload.getString("reservationId"),
            reservationToken = payload.getString("reservationToken"),
            cartFingerprint = payload.getString("cartFingerprint"),
            expiresAtEpochSeconds = payload.getLong("expiresAtEpochSeconds")
        )
    }

    private fun line(productSyncId: String, quantity: Long) =
        StockReservationLine(productSyncId, quantity)

    private fun scalarLong(database: BerkahPosDatabase, sql: String): Long =
        database.openHelper.readableDatabase.query(sql).use { cursor ->
            check(cursor.moveToFirst())
            cursor.getLong(0)
        }

    private companion object {
        const val MERCHANT = "merchant-test"
        const val STORE = "store-test"
        const val AUTHORITY = "authority-test"
        const val REPLICA = "replica-test"
        const val EPOCH = 7L
        const val NOW = 1_000L
        const val NOW_MILLIS = 1_000_000L
    }
}
