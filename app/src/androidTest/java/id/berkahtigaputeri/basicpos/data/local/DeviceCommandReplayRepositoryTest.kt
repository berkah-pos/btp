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
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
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
                assertTrue(repository.persistOnlineTrustSnapshot(previous, "prior-jws", 50_000L))
                val result = repository.acceptRelayedTrustSnapshot(
                    snapshot = incoming,
                    signedJws = jws,
                    priorSnapshotId = previous.snapshotId,
                    envelope = envelope,
                    receivedElapsedRealtimeMillis = 60_000L,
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
                    "The exact issuer-signed envelope (including nested revocations) must survive Room reopen.",
                    jws,
                    stored?.signedJws
                )
                assertEquals(incoming.authorityEpoch, stored?.authorityEpoch)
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
            messageType = "COMMIT_STOCK",
            senderDeviceId = replica.deviceId,
            senderInstallationId = replica.installationId,
            senderKeyFingerprint = replica.keyFingerprint,
            senderCredentialSerial = replica.credentialSerial!!,
            recipientDeviceId = authority.deviceId,
            sequenceNumber = 1L,
            nonce = envelope.nonce,
            expiresAtEpochSeconds = envelope.expiresAtEpochSeconds,
            requestPayload = "stock-command-payload"
        )
        val applied = AtomicInteger(0)
        try {
            var database = openDatabase(context, name)
            try {
                var repository = replayRepository(database, "trusted-command-snapshot" to trust)
                assertTrue(repository.persistOnlineTrustSnapshot(trust, "trusted-command-snapshot", 100_000L))
                val first = repository.acceptIncomingCommand(
                    envelope = envelope,
                    metadata = metadata,
                    snapshot = trust,
                    nowElapsedRealtimeMillis = 101_000L,
                    nowEpochMillis = 1_800_000_001_000L
                ) {
                    applied.incrementAndGet()
                    DurableCommandResult("COMMITTED", "{\"canonicalSequence\":1}")
                }
                assertEquals(DurableReplayDecision.ACCEPTED, first.decision)
                assertEquals(1, applied.get())

                // Simulate process/database teardown between the first commit and a transport retry.
                database.close()
                database = openDatabase(context, name)
                repository = replayRepository(database, "trusted-command-snapshot" to trust)

                assertEquals("The receiver must persist the original bounded request before ACK.", "stock-command-payload", database.deviceCommandDao().findByMessageId(metadata.messageId)?.requestPayload)

                val duplicate = repository.acceptIncomingCommand(
                    envelope = envelope,
                    metadata = metadata,
                    snapshot = trust,
                    nowElapsedRealtimeMillis = 102_000L,
                    nowEpochMillis = 1_800_000_002_000L
                ) {
                    applied.incrementAndGet()
                    DurableCommandResult("SHOULD_NOT_RUN", "{}")
                }
                assertEquals(DurableReplayDecision.DUPLICATE, duplicate.decision)
                assertEquals("COMMITTED", duplicate.storedResultCode)
                assertEquals("{\"canonicalSequence\":1}", duplicate.storedResultPayload)
                assertEquals(1, applied.get())

                val renewedEnvelope = envelope.copy(expiresAtEpochSeconds = now + 200)
                val renewedMetadata = metadata.copy(expiresAtEpochSeconds = now + 200)
                val lateRetry = repository.acceptIncomingCommand(
                    envelope = renewedEnvelope,
                    metadata = renewedMetadata,
                    snapshot = trust,
                    nowElapsedRealtimeMillis = 191_000L,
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
            messageType = "APPLY_STOCK_MOVEMENT",
            senderDeviceId = replica.deviceId,
            senderInstallationId = replica.installationId,
            senderKeyFingerprint = replica.keyFingerprint,
            senderCredentialSerial = replica.credentialSerial!!,
            recipientDeviceId = authority.deviceId,
            sequenceNumber = 1L,
            nonce = initial.nonce,
            expiresAtEpochSeconds = initial.expiresAtEpochSeconds
        )
        try {
            val database = openDatabase(context, name)
            try {
                val repository = replayRepository(database, "trusted-command-snapshot" to trust)
                assertTrue(repository.persistOnlineTrustSnapshot(trust, "trusted-command-snapshot", 200_000L))
                assertEquals(
                    DurableReplayDecision.ACCEPTED,
                    repository.acceptIncomingCommand(
                        initial, metadata, trust, 201_000L, 1_800_000_001_000L
                    ) { DurableCommandResult("RECORDED", "result-one") }.decision
                )
                val changedPayload = metadata.copy(
                    messageId = "command-message-000005",
                    requestSha256 = sha256("payload-two")
                )
                assertEquals(
                    DurableReplayDecision.IDEMPOTENCY_CONFLICT,
                    repository.acceptIncomingCommand(
                        initial, changedPayload, trust, 202_000L, 1_800_000_002_000L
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
                        203_000L,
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
                        204_000L,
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
    fun reusedIdempotencyKeyWithChangedEnvelopeAndSamePayloadIsConflict() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = testDatabaseName()
        val trust = snapshot("snapshot-idempotency-envelope-0001", requester = authority)
        val firstEnvelope = DeviceCommandReplayEnvelope(
            merchantId = trust.merchantId,
            storeId = trust.storeId,
            senderDeviceId = replica.deviceId,
            senderInstallationId = replica.installationId,
            authorityEpoch = trust.authorityEpoch,
            sequenceNumber = 1L,
            nonce = "abcdefghijklmnopqrstuv",
            expiresAtEpochSeconds = now + 90L
        )
        val firstMetadata = DurableMessageEnvelope(
            messageId = "idempotency-envelope-message-0001",
            idempotencyKey = "idempotency-envelope-key-0001",
            requestSha256 = sha256("same-typed-command-payload"),
            messageType = "COMMIT_STOCK",
            senderDeviceId = replica.deviceId,
            senderInstallationId = replica.installationId,
            senderKeyFingerprint = replica.keyFingerprint,
            senderCredentialSerial = replica.credentialSerial!!,
            recipientDeviceId = authority.deviceId,
            sequenceNumber = 1L,
            nonce = firstEnvelope.nonce,
            expiresAtEpochSeconds = firstEnvelope.expiresAtEpochSeconds
        )
        val applied = AtomicInteger(0)
        try {
            val database = openDatabase(context, name)
            try {
                val repository = replayRepository(database, "idempotency-envelope-trust-jws" to trust)
                assertTrue(repository.persistOnlineTrustSnapshot(
                    trust, "idempotency-envelope-trust-jws", 900_000L
                ))
                val first = repository.acceptIncomingCommand(
                    firstEnvelope, firstMetadata, trust, 901_000L, 1L
                ) {
                    applied.incrementAndGet()
                    DurableCommandResult("COMMITTED", "original")
                }
                assertEquals(DurableReplayDecision.ACCEPTED, first.decision)

                val changedEnvelope = firstEnvelope.copy(
                    sequenceNumber = 2L,
                    nonce = "bcdefghijklmnopqrstuvw"
                )
                val changedMetadata = firstMetadata.copy(
                    messageId = "idempotency-envelope-message-0002",
                    sequenceNumber = 2L,
                    nonce = changedEnvelope.nonce
                )
                val replay = repository.acceptIncomingCommand(
                    changedEnvelope, changedMetadata, trust, 902_000L, 2L
                ) {
                    applied.incrementAndGet()
                    DurableCommandResult("MUST_NOT_RUN", "rebound envelope")
                }
                assertEquals(DurableReplayDecision.IDEMPOTENCY_CONFLICT, replay.decision)
                assertEquals(1, applied.get())
                assertEquals(1L, database.deviceCommandDao().countInboxRows())
            } finally {
                database.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun reusedMessageIdWithAlteredPayloadIsRejectedBeforeApplying() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = testDatabaseName()
        val trust = snapshot("snapshot-message-id-0001", requester = authority)
        val firstEnvelope = DeviceCommandReplayEnvelope(
            merchantId = trust.merchantId,
            storeId = trust.storeId,
            senderDeviceId = replica.deviceId,
            senderInstallationId = replica.installationId,
            authorityEpoch = trust.authorityEpoch,
            sequenceNumber = 1L,
            nonce = "abcdefghijklmnopqrstuv",
            expiresAtEpochSeconds = now + 90L
        )
        val firstMetadata = DurableMessageEnvelope(
            messageId = "shared-command-message-0001",
            idempotencyKey = "shared-command-idem-0001",
            requestSha256 = sha256("original-stock-command"),
            messageType = "APPLY_STOCK_MOVEMENT",
            senderDeviceId = replica.deviceId,
            senderInstallationId = replica.installationId,
            senderKeyFingerprint = replica.keyFingerprint,
            senderCredentialSerial = replica.credentialSerial!!,
            recipientDeviceId = authority.deviceId,
            sequenceNumber = 1L,
            nonce = firstEnvelope.nonce,
            expiresAtEpochSeconds = firstEnvelope.expiresAtEpochSeconds
        )
        val applied = AtomicInteger(0)
        try {
            val database = openDatabase(context, name)
            try {
                val repository = replayRepository(database, "message-id-trust-jws" to trust)
                assertTrue(repository.persistOnlineTrustSnapshot(trust, "message-id-trust-jws", 500_000L))
                val first = repository.acceptIncomingCommand(
                    firstEnvelope, firstMetadata, trust, 501_000L, 1L
                ) {
                    applied.incrementAndGet()
                    DurableCommandResult("COMMITTED", "original")
                }
                assertEquals(DurableReplayDecision.ACCEPTED, first.decision)

                val alteredEnvelope = firstEnvelope.copy(
                    sequenceNumber = 2L,
                    nonce = "bcdefghijklmnopqrstuvw"
                )
                val alteredMetadata = firstMetadata.copy(
                    requestSha256 = sha256("altered-stock-command"),
                    idempotencyKey = "shared-command-idem-0002",
                    sequenceNumber = 2L,
                    nonce = alteredEnvelope.nonce
                )
                val replay = repository.acceptIncomingCommand(
                    alteredEnvelope, alteredMetadata, trust, 502_000L, 2L
                ) {
                    applied.incrementAndGet()
                    DurableCommandResult("MUST_NOT_COMMIT", "altered")
                }
                assertEquals(DurableReplayDecision.MESSAGE_ID_CONFLICT, replay.decision)
                assertEquals("Reused message IDs with changed payloads must never run the handler.", 1, applied.get())
                assertEquals(1L, database.deviceCommandDao().countInboxRows())
                assertEquals(
                    1L,
                    database.deviceCommandDao().getSequence(
                        trust.merchantId, trust.storeId, authority.deviceId,
                        replica.deviceId, trust.authorityEpoch
                    )?.lastSequence
                )
            } finally {
                database.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun concurrentDuplicateArrivalsApplyAtMostOnce() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = testDatabaseName()
        val trust = snapshot("snapshot-concurrent-0001", requester = authority)
        val envelope = DeviceCommandReplayEnvelope(
            merchantId = trust.merchantId,
            storeId = trust.storeId,
            senderDeviceId = replica.deviceId,
            senderInstallationId = replica.installationId,
            authorityEpoch = trust.authorityEpoch,
            sequenceNumber = 1L,
            nonce = "abcdefghijklmnopqrstuv",
            expiresAtEpochSeconds = now + 90L
        )
        val metadata = DurableMessageEnvelope(
            messageId = "concurrent-command-message-0001",
            idempotencyKey = "concurrent-command-idem-0001",
            requestSha256 = sha256("same-stock-command"),
            messageType = "COMMIT_STOCK",
            senderDeviceId = replica.deviceId,
            senderInstallationId = replica.installationId,
            senderKeyFingerprint = replica.keyFingerprint,
            senderCredentialSerial = replica.credentialSerial!!,
            recipientDeviceId = authority.deviceId,
            sequenceNumber = 1L,
            nonce = envelope.nonce,
            expiresAtEpochSeconds = envelope.expiresAtEpochSeconds
        )
        val applied = AtomicInteger(0)
        try {
            val database = openDatabase(context, name)
            try {
                val repository = replayRepository(database, "concurrent-trust-jws" to trust)
                assertTrue(repository.persistOnlineTrustSnapshot(trust, "concurrent-trust-jws", 600_000L))
                val outcomes = coroutineScope {
                    listOf(
                        async(Dispatchers.IO) {
                            repository.acceptIncomingCommand(
                                envelope, metadata, trust, 601_000L, 1L
                            ) {
                                applied.incrementAndGet()
                                DurableCommandResult("COMMITTED", "result")
                            }
                        },
                        async(Dispatchers.IO) {
                            repository.acceptIncomingCommand(
                                envelope, metadata, trust, 601_000L, 2L
                            ) {
                                applied.incrementAndGet()
                                DurableCommandResult("MUST_NOT_RUN", "duplicate")
                            }
                        }
                    ).map { it.await() }
                }
                assertEquals(1, outcomes.count { it.decision == DurableReplayDecision.ACCEPTED })
                assertEquals(1, outcomes.count { it.decision == DurableReplayDecision.DUPLICATE })
                assertEquals(1, applied.get())
                assertEquals(1L, database.deviceCommandDao().countInboxRows())
            } finally {
                database.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun elapsedRealtimeRollbackAndAuthorityEpochReplacementFailClosed() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = testDatabaseName()
        val trust = snapshot("snapshot-epoch-0001", requester = authority)
        val envelope = DeviceCommandReplayEnvelope(
            merchantId = trust.merchantId,
            storeId = trust.storeId,
            senderDeviceId = replica.deviceId,
            senderInstallationId = replica.installationId,
            authorityEpoch = trust.authorityEpoch,
            sequenceNumber = 1L,
            nonce = "abcdefghijklmnopqrstuv",
            expiresAtEpochSeconds = now + 90L
        )
        val metadata = DurableMessageEnvelope(
            messageId = "epoch-command-message-0001",
            idempotencyKey = "epoch-command-idem-0001",
            requestSha256 = sha256("epoch-bound-command"),
            messageType = "APPLY_STOCK_MOVEMENT",
            senderDeviceId = replica.deviceId,
            senderInstallationId = replica.installationId,
            senderKeyFingerprint = replica.keyFingerprint,
            senderCredentialSerial = replica.credentialSerial!!,
            recipientDeviceId = authority.deviceId,
            sequenceNumber = 1L,
            nonce = envelope.nonce,
            expiresAtEpochSeconds = envelope.expiresAtEpochSeconds
        )
        val applied = AtomicInteger(0)
        try {
            val database = openDatabase(context, name)
            try {
                val replacement = trust.copy(
                    snapshotId = "snapshot-epoch-0002",
                    authorityEpoch = 8L,
                    trustVersion = 2L,
                    revocationVersion = 2L,
                    issuedAtEpochSeconds = now + 1L,
                    notBeforeEpochSeconds = now + 1L,
                    expiresAtEpochSeconds = now + 301L,
                    entries = listOf(
                        authority.copy(authorityEpoch = 8L),
                        replica.copy(authorityEpoch = 8L)
                    )
                )
                val repository = replayRepository(
                    database,
                    "epoch-trust-jws" to trust,
                    "replacement-trust-jws" to replacement
                )
                assertTrue(repository.persistOnlineTrustSnapshot(trust, "epoch-trust-jws", 700_000L))
                val afterClockRollback = repository.acceptIncomingCommand(
                    envelope, metadata, trust, 699_999L, 1L
                ) {
                    applied.incrementAndGet()
                    DurableCommandResult("MUST_NOT_RUN", "clock rollback")
                }
                assertEquals(DurableReplayDecision.STALE_TRUST, afterClockRollback.decision)

                assertTrue(repository.persistOnlineTrustSnapshot(replacement, "replacement-trust-jws", 701_000L))
                val oldEpoch = repository.acceptIncomingCommand(
                    envelope, metadata, replacement, 702_000L, 2L
                ) {
                    applied.incrementAndGet()
                    DurableCommandResult("MUST_NOT_RUN", "old authority epoch")
                }
                assertEquals(DurableReplayDecision.INVALID_ENVELOPE, oldEpoch.decision)
                assertEquals(0, applied.get())
            } finally {
                database.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun alteredRosterCannotBorrowAnIssuerSignedSnapshotHighWatermark() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = testDatabaseName()
        val trust = snapshot("snapshot-roster-binding-0001", requester = authority)
        val envelope = DeviceCommandReplayEnvelope(
            merchantId = trust.merchantId,
            storeId = trust.storeId,
            senderDeviceId = replica.deviceId,
            senderInstallationId = replica.installationId,
            authorityEpoch = trust.authorityEpoch,
            sequenceNumber = 1L,
            nonce = "abcdefghijklmnopqrstuv",
            expiresAtEpochSeconds = now + 90L
        )
        val metadata = DurableMessageEnvelope(
            messageId = "roster-binding-message-0001",
            idempotencyKey = "roster-binding-idem-0001",
            requestSha256 = sha256("roster-binding-payload"),
            messageType = "COMMIT_STOCK",
            senderDeviceId = replica.deviceId,
            senderInstallationId = replica.installationId,
            senderKeyFingerprint = replica.keyFingerprint,
            senderCredentialSerial = replica.credentialSerial!!,
            recipientDeviceId = authority.deviceId,
            sequenceNumber = 1L,
            nonce = envelope.nonce,
            expiresAtEpochSeconds = envelope.expiresAtEpochSeconds
        )
        val applied = AtomicInteger(0)
        try {
            val database = openDatabase(context, name)
            try {
                val repository = replayRepository(database, "roster-binding-signed-jws" to trust)
                assertTrue(repository.persistOnlineTrustSnapshot(
                    trust, "roster-binding-signed-jws", 800_000L
                ))
                val alteredRoster = trust.copy(
                    entries = listOf(
                        authority,
                        replica.copy(
                            role = "INVENTORY_AUTHORITY",
                            credentialSerial = "other-credential-serial-0001"
                        )
                    )
                )
                val rejected = repository.acceptIncomingCommand(
                    envelope, metadata, alteredRoster, 801_000L, 1L
                ) {
                    applied.incrementAndGet()
                    DurableCommandResult("MUST_NOT_RUN", "altered roster")
                }
                assertEquals(DurableReplayDecision.STALE_TRUST, rejected.decision)
                assertEquals(0, applied.get())
                assertEquals(0L, database.deviceCommandDao().countInboxRows())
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
                val repository = replayRepository(database, "initial-retention-snapshot" to initialTrust, "later-retention-snapshot" to laterTrust)
                assertTrue(repository.persistOnlineTrustSnapshot(initialTrust, "initial-retention-snapshot", 300_000L))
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
                    messageType = "APPLY_STOCK_MOVEMENT",
                    senderDeviceId = replica.deviceId,
                    senderInstallationId = replica.installationId,
                    senderKeyFingerprint = replica.keyFingerprint,
                    senderCredentialSerial = replica.credentialSerial!!,
                    recipientDeviceId = authority.deviceId,
                    sequenceNumber = 1L,
                    nonce = firstEnvelope.nonce,
                    expiresAtEpochSeconds = firstEnvelope.expiresAtEpochSeconds
                )
                assertEquals(
                    DurableReplayDecision.ACCEPTED,
                    repository.acceptIncomingCommand(
                        firstEnvelope, firstMetadata, initialTrust, 301_000L, farFutureWallMillis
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
                val secondTrustReceivedElapsed = 300_000L + (retentionSeconds - 100L) * 1000L
                assertTrue(repository.persistOnlineTrustSnapshot(
                    laterTrust, "later-retention-snapshot", secondTrustReceivedElapsed
                ))
                assertEquals(
                    DurableReplayDecision.ACCEPTED,
                    repository.acceptIncomingCommand(
                        secondEnvelope,
                        secondMetadata,
                        laterTrust,
                        secondTrustReceivedElapsed + 1_000L,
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
        senderCredentialSerial = sender.credentialSerial!!,
        recipientDeviceId = recipient,
        sequenceNumber = sequence,
        nonce = nonce,
        expiresAtEpochSeconds = expiresAt
    )

    private fun replayRepository(
        database: BerkahPosDatabase,
        vararg verifiedSnapshots: Pair<String, DeviceTrustSnapshot>
    ) = DeviceCommandReplayRepository(
        database = database,
        trustSnapshotVerifier = { signedJws ->
            verifiedSnapshots.singleOrNull { it.first == signedJws }?.second
        }
    )

    private fun openDatabase(context: Context, name: String): BerkahPosDatabase =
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
            )
            .allowMainThreadQueries()
            .build()

    private fun testDatabaseName() = "ocde-replay-" + UUID.randomUUID().toString() + ".db"

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
