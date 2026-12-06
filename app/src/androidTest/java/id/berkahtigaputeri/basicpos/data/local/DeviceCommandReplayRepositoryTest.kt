package id.berkahtigaputeri.basicpos.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.berkahtigaputeri.basicpos.data.local.entity.DeviceCommandInboxEntity
import id.berkahtigaputeri.basicpos.data.multiterminal.DeviceCommandReplayRepository
import id.berkahtigaputeri.basicpos.data.multiterminal.DurableCommandResult
import id.berkahtigaputeri.basicpos.data.multiterminal.DurableMessageEnvelope
import id.berkahtigaputeri.basicpos.data.multiterminal.DurableReplayDecision
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceCommandReplayEnvelope
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustEntry
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustPolicy
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustSnapshot
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceCommandReplayRepositoryTest {
    private val now = 1_800_000_000L
    private val authority = DeviceTrustEntry(
        deviceId = "authority-00001",
        installationId = "authority-install-01",
        status = "APPROVED",
        role = "INVENTORY_AUTHORITY",
        authorityEpoch = 7,
        keyFingerprint = "authority-fingerprint",
        credentialSerial = "authority-serial-000000000001",
        credentialVersion = 1
    )
    private val replica = DeviceTrustEntry(
        deviceId = "replica-00000001",
        installationId = "replica-install-001",
        status = "APPROVED",
        role = "POS_REPLICA",
        authorityEpoch = 7,
        keyFingerprint = "replica-fingerprint",
        credentialSerial = "replica-serial-000000000001",
        credentialVersion = 1
    )

    @Test
    fun relayedTrustSnapshotAndReplayReceiptSurviveDatabaseReopen() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = testDatabaseName()
        val previous = snapshot("snapshot-000001", requester = authority)
        val incoming = snapshot(
            snapshotId = "snapshot-000002",
            requester = authority,
            issuedAt = now + 30,
            trustVersion = 1
        )
        val jws = "opaque signed snapshot fixture"
        val envelope = trustEnvelope(
            sender = authority,
            recipient = replica.deviceId,
            sequence = 1L,
            nonce = "abcdefghijklmnopqrstuv",
            idempotencyKey = incoming.snapshotId,
            signedJws = jws,
            expiresAt = now + 90
        )
        try {
            var database = openDatabase(context, name)
            try {
                val repository = DeviceCommandReplayRepository(database)
                assertTrue(
                    repository.persistOnlineTrustSnapshot(
                        snapshot = previous,
                        signedJws = "prior-jws",
                        receivedElapsedRealtimeMillis = 50_000L,
                        receivedBootCount = 8
                    )
                )
                val result = repository.acceptRelayedTrustSnapshot(
                    snapshot = incoming,
                    signedJws = jws,
                    priorSnapshotId = previous.snapshotId,
                    envelope = envelope,
                    receivedElapsedRealtimeMillis = 60_000L,
                    receivedBootCount = 8,
                    nowEpochSeconds = now + 31,
                    nowEpochMillis = 1_800_000_031_000L
                )
                assertEquals(DurableReplayDecision.ACCEPTED, result.decision)
                assertEquals(
                    DurableReplayDecision.DUPLICATE,
                    repository.acceptRelayedTrustSnapshot(
                        snapshot = incoming,
                        signedJws = jws,
                        priorSnapshotId = previous.snapshotId,
                        envelope = envelope,
                        receivedElapsedRealtimeMillis = 61_000L,
                        receivedBootCount = 8,
                        nowEpochSeconds = now + 32,
                        nowEpochMillis = 1_800_000_032_000L
                    ).decision
                )
            } finally {
                database.close()
            }

            database = openDatabase(context, name)
            try {
                val repository = DeviceCommandReplayRepository(database)
                val stored = repository.loadTrustSnapshot("merchant-0001", "store-000001")
                assertNotNull(stored)
                assertEquals(incoming.snapshotId, stored?.snapshotId)
                assertEquals(incoming.trustVersion, stored?.trustVersion)
                assertEquals(
                    1L,
                    database.deviceCommandDao().getSequence(
                        "merchant-0001",
                        "store-000001",
                        replica.deviceId,
                        authority.deviceId,
                        incoming.authorityEpoch
                    )?.lastSequence
                )
                assertEquals(1L, database.deviceCommandDao().countInboxRows())
                assertEquals(
                    DurableReplayDecision.DUPLICATE,
                    repository.acceptRelayedTrustSnapshot(
                        snapshot = incoming,
                        signedJws = jws,
                        priorSnapshotId = incoming.snapshotId,
                        envelope = envelope,
                        receivedElapsedRealtimeMillis = 62_000L,
                        receivedBootCount = 8,
                        nowEpochSeconds = now + 33,
                        nowEpochMillis = 1_800_000_033_000L
                    ).decision
                )
            } finally {
                database.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun recoveryOnlySnapshotReceiptSurvivesDatabaseReopenWithoutFresheningTheLease() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = testDatabaseName()
        val previous = snapshot("snapshot-before-reboot-0001", requester = authority)
        val recovered = snapshot(
            snapshotId = "snapshot-after-reboot-0002",
            requester = authority,
            issuedAt = now + 30L,
            trustVersion = 2L
        )
        val jws = "opaque issuer-signed recovery snapshot"
        val envelope = trustEnvelope(
            sender = authority,
            recipient = replica.deviceId,
            sequence = 1L,
            nonce = "abcdefghijklmnopqrstuv",
            idempotencyKey = recovered.snapshotId,
            signedJws = jws,
            expiresAt = now + 120L
        )
        try {
            var database = openDatabase(context, name)
            try {
                val repository = DeviceCommandReplayRepository(database)
                assertTrue(
                    repository.persistOnlineTrustSnapshot(
                        snapshot = previous,
                        signedJws = "prior-issuer-signed-snapshot",
                        receivedElapsedRealtimeMillis = 80_000L,
                        receivedBootCount = 8
                    )
                )
                val accepted = repository.acceptRelayedTrustSnapshot(
                    snapshot = recovered,
                    signedJws = jws,
                    priorSnapshotId = previous.snapshotId,
                    envelope = envelope,
                    receivedElapsedRealtimeMillis = Long.MAX_VALUE,
                    receivedBootCount = -1,
                    nowEpochSeconds = now,
                    nowEpochMillis = 1_800_000_000_000L
                )
                assertEquals(DurableReplayDecision.ACCEPTED, accepted.decision)
                assertEquals(
                    DurableReplayDecision.DUPLICATE,
                    repository.acceptRelayedTrustSnapshot(
                        snapshot = recovered,
                        signedJws = jws,
                        priorSnapshotId = previous.snapshotId,
                        envelope = envelope,
                        receivedElapsedRealtimeMillis = Long.MAX_VALUE,
                        receivedBootCount = -1,
                        nowEpochSeconds = now + 1L,
                        nowEpochMillis = 1_800_000_001_000L
                    ).decision
                )
            } finally {
                database.close()
            }

            database = openDatabase(context, name)
            try {
                val stored = DeviceCommandReplayRepository(database)
                    .loadTrustSnapshot("merchant-0001", "store-000001")
                assertNotNull(stored)
                assertEquals(recovered.snapshotId, stored?.snapshotId)
                assertEquals(Long.MAX_VALUE, stored?.receivedElapsedRealtimeMillis)
                assertEquals(-1, stored?.receivedBootCount)
                assertEquals(1L, database.deviceCommandDao().countInboxRows())
            } finally {
                database.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun commandIdempotencyReplaysStoredResultWithoutApplyingAgain() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = testDatabaseName()
        val trust = snapshot("snapshot-command-0001", requester = authority)
        val requestHash = sha256("stock-command-payload")
        val envelope = DeviceCommandReplayEnvelope(
            merchantId = "merchant-0001",
            storeId = "store-000001",
            senderDeviceId = replica.deviceId,
            senderInstallationId = replica.installationId,
            authorityEpoch = 7,
            sequenceNumber = 1L,
            nonce = "abcdefghijklmnopqrstuv",
            expiresAtEpochSeconds = now + 90
        )
        val metadata = DurableMessageEnvelope(
            messageId = "command-message-000001",
            idempotencyKey = "checkout-commit-0000001",
            requestSha256 = requestHash,
            messageType = "STOCK_COMMIT",
            senderDeviceId = replica.deviceId,
            senderInstallationId = replica.installationId,
            senderKeyFingerprint = replica.keyFingerprint,
            recipientDeviceId = authority.deviceId,
            sequenceNumber = 1L,
            nonce = envelope.nonce,
            expiresAtEpochSeconds = envelope.expiresAtEpochSeconds
        )
        val applied = AtomicInteger(0)
        try {
            val database = openDatabase(context, name)
            try {
                val repository = DeviceCommandReplayRepository(database)
                val first = repository.acceptIncomingCommand(
                    envelope = envelope,
                    metadata = metadata,
                    snapshot = trust,
                    nowEpochSeconds = now + 1,
                    nowEpochMillis = 1_800_000_001_000L
                ) {
                    applied.incrementAndGet()
                    DurableCommandResult("COMMITTED", "{\"canonicalSequence\":1}")
                }
                assertEquals(DurableReplayDecision.ACCEPTED, first.decision)
                assertEquals(1, applied.get())

                val duplicate = repository.acceptIncomingCommand(
                    envelope = envelope,
                    metadata = metadata,
                    snapshot = trust,
                    nowEpochSeconds = now + 2,
                    nowEpochMillis = 1_800_000_002_000L
                ) {
                    applied.incrementAndGet()
                    DurableCommandResult("SHOULD_NOT_RUN", "{}")
                }
                assertEquals(DurableReplayDecision.DUPLICATE, duplicate.decision)
                assertEquals("COMMITTED", duplicate.storedResultCode)
                assertEquals("{\"canonicalSequence\":1}", duplicate.storedResultPayload)
                assertEquals(1, applied.get())

                val lateRetry = repository.acceptIncomingCommand(
                    envelope = envelope,
                    metadata = metadata,
                    snapshot = trust,
                    nowEpochSeconds = now + 91,
                    nowEpochMillis = 1_800_000_091_000L
                ) {
                    applied.incrementAndGet()
                    DurableCommandResult("SHOULD_NOT_RUN_AFTER_EXPIRY", "{}")
                }
                assertEquals(DurableReplayDecision.DUPLICATE, lateRetry.decision)
                assertEquals("COMMITTED", lateRetry.storedResultCode)
                assertEquals(1, applied.get())
            } finally {
                database.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun nonceSequenceAndIdempotencyPayloadMismatchAreRejectedDurably() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = testDatabaseName()
        val trust = snapshot("snapshot-command-0002", requester = authority)
        val initial = DeviceCommandReplayEnvelope(
            merchantId = trust.merchantId,
            storeId = trust.storeId,
            senderDeviceId = replica.deviceId,
            senderInstallationId = replica.installationId,
            authorityEpoch = trust.authorityEpoch,
            sequenceNumber = 1L,
            nonce = "abcdefghijklmnopqrstuv",
            expiresAtEpochSeconds = now + 80
        )
        val metadata = DurableMessageEnvelope(
            messageId = "command-message-000002",
            idempotencyKey = "command-idem-0000002",
            requestSha256 = sha256("payload-one"),
            messageType = "STOCK_MOVEMENT_COMMAND",
            senderDeviceId = replica.deviceId,
            senderInstallationId = replica.installationId,
            senderKeyFingerprint = replica.keyFingerprint,
            recipientDeviceId = authority.deviceId,
            sequenceNumber = 1L,
            nonce = initial.nonce,
            expiresAtEpochSeconds = initial.expiresAtEpochSeconds
        )
        try {
            val database = openDatabase(context, name)
            try {
                val repository = DeviceCommandReplayRepository(database)
                assertEquals(
                    DurableReplayDecision.ACCEPTED,
                    repository.acceptIncomingCommand(
                        initial, metadata, trust, now + 1, 1_800_000_001_000L
                    ) { DurableCommandResult("RECORDED", "result-one") }.decision
                )
                val changedPayload = metadata.copy(requestSha256 = sha256("payload-two"))
                assertEquals(
                    DurableReplayDecision.IDEMPOTENCY_CONFLICT,
                    repository.acceptIncomingCommand(
                        initial, changedPayload, trust, now + 2, 1_800_000_002_000L
                    ) { DurableCommandResult("MUST_NOT_RUN", "bad") }.decision
                )
                val reusedNonce = initial.copy(
                    sequenceNumber = 2L,
                    nonce = initial.nonce
                )
                assertEquals(
                    DurableReplayDecision.REPLAYED_NONCE,
                    repository.acceptIncomingCommand(
                        reusedNonce,
                        metadata.copy(
                            messageId = "command-message-000003",
                            idempotencyKey = "command-idem-0000003",
                            requestSha256 = sha256("payload-three"),
                            sequenceNumber = 2L
                        ),
                        trust,
                        now + 3,
                        1_800_000_003_000L
                    ) { DurableCommandResult("MUST_NOT_RUN", "bad") }.decision
                )
                val repeatedSequence = initial.copy(
                    sequenceNumber = 1L,
                    nonce = "bcdefghijklmnopqrstuvw"
                )
                assertEquals(
                    DurableReplayDecision.REPLAYED_SEQUENCE,
                    repository.acceptIncomingCommand(
                        repeatedSequence,
                        metadata.copy(
                            messageId = "command-message-000004",
                            idempotencyKey = "command-idem-0000004",
                            requestSha256 = sha256("payload-four"),
                            sequenceNumber = 1L,
                            nonce = repeatedSequence.nonce
                        ),
                        trust,
                        now + 4,
                        1_800_000_004_000L
                    ) { DurableCommandResult("MUST_NOT_RUN", "bad") }.decision
                )
            } finally {
                database.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun receiptRetentionUsesServerEnvelopeExpiryAndNeverDeletesSequenceCursor() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = testDatabaseName()
        val retentionSeconds = 90L * 24L * 60L * 60L
        val farFutureWallMillis = 9_000_000_000_000L
        val nearEpochWallMillis = 1L
        val initialTrust = snapshot("snapshot-retention-0001", requester = authority)
        val laterTrust = snapshot(
            snapshotId = "snapshot-retention-0002",
            requester = authority,
            issuedAt = now + retentionSeconds - 100L
        )
        try {
            val database = openDatabase(context, name)
            try {
                val repository = DeviceCommandReplayRepository(database)
                val firstEnvelope = DeviceCommandReplayEnvelope(
                    merchantId = initialTrust.merchantId,
                    storeId = initialTrust.storeId,
                    senderDeviceId = replica.deviceId,
                    senderInstallationId = replica.installationId,
                    authorityEpoch = initialTrust.authorityEpoch,
                    sequenceNumber = 1L,
                    nonce = "abcdefghijklmnopqrstuv",
                    expiresAtEpochSeconds = now + 90L
                )
                val firstMetadata = DurableMessageEnvelope(
                    messageId = "retention-message-000001",
                    idempotencyKey = "retention-idem-000001",
                    requestSha256 = sha256("retention-payload-one"),
                    messageType = "STOCK_MOVEMENT_COMMAND",
                    senderDeviceId = replica.deviceId,
                    senderInstallationId = replica.installationId,
                    senderKeyFingerprint = replica.keyFingerprint,
                    recipientDeviceId = authority.deviceId,
                    sequenceNumber = 1L,
                    nonce = firstEnvelope.nonce,
                    expiresAtEpochSeconds = firstEnvelope.expiresAtEpochSeconds
                )
                assertEquals(
                    DurableReplayDecision.ACCEPTED,
                    repository.acceptIncomingCommand(
                        firstEnvelope, firstMetadata, initialTrust, now + 1L, farFutureWallMillis
                    ) { DurableCommandResult("RECORDED", "first") }.decision
                )

                val secondEnvelope = firstEnvelope.copy(
                    sequenceNumber = 2L,
                    nonce = "bcdefghijklmnopqrstuvw",
                    expiresAtEpochSeconds = now + retentionSeconds - 10L
                )
                val secondMetadata = firstMetadata.copy(
                    messageId = "retention-message-000002",
                    idempotencyKey = "retention-idem-000002",
                    requestSha256 = sha256("retention-payload-two"),
                    sequenceNumber = 2L,
                    nonce = secondEnvelope.nonce,
                    expiresAtEpochSeconds = secondEnvelope.expiresAtEpochSeconds
                )
                assertEquals(
                    DurableReplayDecision.ACCEPTED,
                    repository.acceptIncomingCommand(
                        secondEnvelope,
                        secondMetadata,
                        laterTrust,
                        now + retentionSeconds - 101L,
                        nearEpochWallMillis
                    ) { DurableCommandResult("RECORDED", "second") }.decision
                )

                val removed = repository.pruneExpiredInbox(now + retentionSeconds + 200L)
                assertEquals(1, removed)
                assertEquals(
                    "Only the receipt whose server-anchored expiry is older than 90 days may be pruned.",
                    1L,
                    database.deviceCommandDao().countInboxRows()
                )
                val cursor = database.deviceCommandDao().getSequence(
                    merchantId = initialTrust.merchantId,
                    storeId = initialTrust.storeId,
                    localDeviceId = authority.deviceId,
                    peerDeviceId = replica.deviceId,
                    authorityEpoch = initialTrust.authorityEpoch
                )
                assertEquals("Sequence cursor must survive inbox receipt cleanup.", 2L, cursor?.lastSequence)
            } finally {
                database.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    private fun snapshot(
        snapshotId: String,
        requester: DeviceTrustEntry,
        issuedAt: Long = now,
        trustVersion: Long = 1L
    ) = DeviceTrustSnapshot(
        issuer = DeviceTrustPolicy.EXPECTED_ISSUER,
        audience = DeviceTrustPolicy.SNAPSHOT_AUDIENCE,
        snapshotId = snapshotId,
        merchantId = "merchant-0001",
        storeId = "store-000001",
        requesterDeviceId = requester.deviceId,
        requesterInstallationId = requester.installationId,
        challengeId = "challenge-000001",
        challengeNonceSha256 = "nonce-hash",
        authorityDeviceId = authority.deviceId,
        authorityEpoch = 7,
        trustVersion = trustVersion,
        issuedAtEpochSeconds = issuedAt,
        notBeforeEpochSeconds = issuedAt,
        expiresAtEpochSeconds = issuedAt + 300,
        entries = listOf(authority, replica)
    )

    private fun trustEnvelope(
        sender: DeviceTrustEntry,
        recipient: String,
        sequence: Long,
        nonce: String,
        idempotencyKey: String,
        signedJws: String,
        expiresAt: Long
    ) = DurableMessageEnvelope(
        messageId = "trust-message-" + UUID.randomUUID().toString().replace("-", ""),
        idempotencyKey = idempotencyKey,
        requestSha256 = sha256(signedJws),
        messageType = "TRUST_SNAPSHOT",
        senderDeviceId = sender.deviceId,
        senderInstallationId = sender.installationId,
        senderKeyFingerprint = sender.keyFingerprint,
        recipientDeviceId = recipient,
        sequenceNumber = sequence,
        nonce = nonce,
        expiresAtEpochSeconds = expiresAt
    )

    private fun openDatabase(context: Context, name: String): BerkahPosDatabase =
        Room.databaseBuilder(context, BerkahPosDatabase::class.java, name)
            .addMigrations(
                BerkahPosDatabase.MIGRATION_1_2,
                BerkahPosDatabase.MIGRATION_2_3,
                BerkahPosDatabase.MIGRATION_3_4,
                BerkahPosDatabase.MIGRATION_4_5,
                BerkahPosDatabase.MIGRATION_5_6,
                BerkahPosDatabase.MIGRATION_6_7
            )
            .allowMainThreadQueries()
            .build()

    private fun testDatabaseName() = "ocde-replay-" + UUID.randomUUID().toString() + ".db"

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
