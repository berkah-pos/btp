package id.berkahtigaputeri.basicpos.data.local

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryEventOutboxEntity
import id.berkahtigaputeri.basicpos.data.local.entity.InventoryLedgerEventEntity
import id.berkahtigaputeri.basicpos.data.multiterminal.InventoryOutboxRepository
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InventoryOutboxRepositoryTest {
    @Test
    fun movementAndOutboxCommitTogetherAndRetryStateSurvivesDatabaseReopen() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = databaseName()
        try {
            var database = openDatabase(context, name)
            val ledger = movement("event-00000001")
            database.withTransaction {
                database.inventoryLedgerDao().append(ledger)
                database.inventoryEventOutboxDao().enqueue(outbox(ledger.eventId, 1L))
            }
            assertEquals(1L, database.inventoryLedgerDao().allEvents().size.toLong())
            assertEquals(1L, database.inventoryEventOutboxDao().totalCount())
            database.close()

            database = openDatabase(context, name)
            try {
                val repository = InventoryOutboxRepository(database)
                assertEquals(1L, repository.pendingCount())
                val first = repository.claimDueBatch(nowEpochMillis = 10_000L).single()
                assertEquals(1, first.attemptCount)
                assertEquals(InventoryEventOutboxEntity.STATE_IN_FLIGHT, first.state)

                assertTrue(repository.scheduleRetry(first, 10_000L, "LAN_TIMEOUT"))
                assertTrue(repository.claimDueBatch(14_999L).isEmpty())
                val retry = repository.claimDueBatch(15_000L).single()
                assertEquals(2, retry.attemptCount)
                assertTrue(
                    repository.acknowledge(
                        retry,
                        15_001L,
                        "INVENTORY_EVENT_STORED",
                        ledger.eventId
                    )
                )
                assertEquals(0L, repository.pendingCount())
                assertEquals(1L, repository.totalCount())
            } finally {
                database.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun expiredLeaseIsReclaimedAfterProcessRestartAndLaterSequenceCannotOvertake() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = databaseName()
        try {
            var database = openDatabase(context, name)
            database.inventoryEventOutboxDao().enqueue(outbox("event-00000001", 1L))
            database.inventoryEventOutboxDao().enqueue(outbox("event-00000002", 2L))
            val repository = InventoryOutboxRepository(database)
            val first = repository.claimDueBatch(20_000L).single()
            assertEquals(1L, first.sequenceNumber)
            database.close() // Simulate process death while a delivery lease is held.

            database = openDatabase(context, name)
            try {
                val afterRestart = InventoryOutboxRepository(database)
                assertTrue(afterRestart.claimDueBatch(49_999L).isEmpty())
                val reclaimed = afterRestart.claimDueBatch(50_000L).single()
                assertEquals(first.outboxId, reclaimed.outboxId)
                assertEquals(2, reclaimed.attemptCount)
                assertTrue(
                    afterRestart.acknowledge(
                        reclaimed, 50_001L, "INVENTORY_EVENT_STORED", reclaimed.eventId
                    )
                )
                val second = afterRestart.claimDueBatch(50_002L).single()
                assertEquals(2L, second.sequenceNumber)
            } finally {
                database.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun rollbackRemovesLedgerEventAndOutboxRowTogether() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = databaseName()
        val database = openDatabase(context, name)
        try {
            try {
                database.withTransaction {
                    val event = movement("event-rollback-0001")
                    database.inventoryLedgerDao().append(event)
                    database.inventoryEventOutboxDao().enqueue(outbox(event.eventId, 1L))
                    error("force the enclosing stock transaction to roll back")
                }
            } catch (_: IllegalStateException) {
                // Expected transaction rollback.
            }
            assertTrue(database.inventoryLedgerDao().allEvents().isEmpty())
            assertEquals(0L, database.inventoryEventOutboxDao().totalCount())
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun retryBackoffIsExponentialAndHasAFifteenMinuteCeiling() {
        assertEquals(5_000L, InventoryOutboxRepository.backoffMillis(1))
        assertEquals(10_000L, InventoryOutboxRepository.backoffMillis(2))
        assertEquals(20_000L, InventoryOutboxRepository.backoffMillis(3))
        assertEquals(InventoryEventOutboxEntity.MAX_BACKOFF_MILLIS, InventoryOutboxRepository.backoffMillis(20))
        assertEquals(InventoryEventOutboxEntity.MAX_BACKOFF_MILLIS, InventoryOutboxRepository.backoffMillis(Int.MAX_VALUE))
    }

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
                BerkahPosDatabase.MIGRATION_9_10
            )
            .build()

    private fun movement(eventId: String) = InventoryLedgerEventEntity(
        eventId = eventId,
        merchantId = "merchant-0001",
        storeId = "store-000001",
        productSyncId = "product-sync-000001",
        productNameSnapshot = "Kopi",
        skuSnapshot = "KOPI-01",
        movementType = "SALE",
        quantityDelta = -1L,
        resultingStockQuantity = 4L,
        originatingDeviceId = "replica-00000001",
        authorityDeviceId = "authority-00001",
        authorityEpoch = 7L,
        authoritySequence = null,
        idempotencyKey = "inventory-event:$eventId",
        occurredAtEpochMillis = 900L,
        recordedAtEpochMillis = 1_000L
    )

    private fun outbox(eventId: String, sequence: Long) = InventoryEventOutboxEntity(
        outboxId = "outbox-$eventId",
        eventId = eventId,
        merchantId = "merchant-0001",
        storeId = "store-000001",
        senderDeviceId = "replica-00000001",
        senderInstallationId = "replica-install-001",
        senderKeyFingerprint = "a".repeat(64),
        senderCredentialSerial = "replica-serial-000000000001",
        recipientDeviceId = "authority-00001",
        authorityEpoch = 7L,
        idempotencyKey = "inventory-event:$eventId",
        messageId = UUID.randomUUID().toString(),
        sequenceNumber = sequence,
        nonce = UUID.randomUUID().toString().replace("-", ""),
        expiresAtEpochSeconds = 1_800_000_120L,
        payloadVersion = 1,
        payloadJson = """{"eventId":"$eventId","productSyncId":"product-sync-000001","movementType":"SALE","quantityDelta":-1,"occurredAtEpochMillis":900}""",
        state = InventoryEventOutboxEntity.STATE_PENDING,
        attemptCount = 0,
        nextAttemptAtEpochMillis = 1_000L,
        lastAttemptAtEpochMillis = null,
        leaseExpiresAtEpochMillis = null,
        acknowledgedAtEpochMillis = null,
        resultCode = null,
        resultPayload = null,
        lastFailureCode = null,
        createdAtEpochMillis = 1_000L
    )

    private fun databaseName() = "ocde-outbox-${UUID.randomUUID()}.db"
}
