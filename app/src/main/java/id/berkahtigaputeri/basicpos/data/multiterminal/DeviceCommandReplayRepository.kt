package id.berkahtigaputeri.basicpos.data.multiterminal

import androidx.room.withTransaction
import id.berkahtigaputeri.basicpos.BuildConfig
import id.berkahtigaputeri.basicpos.data.local.BerkahPosDatabase
import id.berkahtigaputeri.basicpos.data.local.dao.DeviceCommandDao
import id.berkahtigaputeri.basicpos.data.local.entity.DeviceCommandInboxEntity
import id.berkahtigaputeri.basicpos.data.local.entity.DeviceCommandSequenceEntity
import id.berkahtigaputeri.basicpos.data.local.entity.DeviceTrustSnapshotEntity
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceCommandReplayEnvelope
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceCommandReplayPolicy
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceCommandReplayState
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceCapability
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceCapabilityPolicy
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustFreshness
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustPolicy
import id.berkahtigaputeri.basicpos.domain.multiterminal.TerminalRole
import id.berkahtigaputeri.basicpos.domain.multiterminal.StockCommandType
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustReceipt
import id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceTrustSnapshot
import java.security.MessageDigest

enum class DurableReplayDecision {
    ACCEPTED,
    DUPLICATE,
    REPLAYED_NONCE,
    REPLAYED_SEQUENCE,
    IDEMPOTENCY_CONFLICT,
    MESSAGE_ID_CONFLICT,
    STALE_TRUST,
    WRONG_SCOPE,
    INVALID_ENVELOPE
}

data class DurableReplayResult(
    val decision: DurableReplayDecision,
    val storedResultCode: String? = null,
    val storedResultPayload: String? = null
)

data class DurableCommandResult(
    val resultCode: String,
    val resultPayload: String
)

data class DurableMessageEnvelope(
    val messageId: String,
    val idempotencyKey: String,
    val requestSha256: String,
    val messageType: String,
    val senderDeviceId: String,
    val senderInstallationId: String,
    val senderKeyFingerprint: String,
    val senderCredentialSerial: String,
    val recipientDeviceId: String,
    val sequenceNumber: Long,
    val nonce: String,
    val expiresAtEpochSeconds: Long
)

/**
 * Room-backed trust/replay state. Callers verify the issuer JWS and live TLS peer identity
 * before invoking relay acceptance. Snapshot, inbox receipt and sequence cursor are committed
 * together before the transport sends its ACK.
 */
class DeviceCommandReplayRepository(
    private val database: BerkahPosDatabase,
    private val dao: DeviceCommandDao = database.deviceCommandDao(),
    private val trustSnapshotVerifier: (String) -> DeviceTrustSnapshot? = { signedJws ->
        val pinnedJwk = BuildConfig.OCDE_ISSUER_PUBLIC_JWK
        if (pinnedJwk.isBlank() || BuildConfig.OCDE_ISSUER_KEY_ID.isBlank()) {
            null
        } else {
            DeviceSignedTokenVerifier.verifyCachedTrustSnapshot(
                jws = signedJws,
                issuerPublicJwk = pinnedJwk,
                expectedKeyId = BuildConfig.OCDE_ISSUER_KEY_ID
            )
        }
    }
) {
    suspend fun loadTrustSnapshot(
        merchantId: String,
        storeId: String
    ): DeviceTrustSnapshotEntity? = dao.getTrustSnapshot(merchantId, storeId)

    suspend fun persistOnlineTrustSnapshot(
        snapshot: DeviceTrustSnapshot,
        signedJws: String,
        receivedElapsedRealtimeMillis: Long
    ): Boolean = database.withTransaction {
        if (receivedElapsedRealtimeMillis < 0L || !validSnapshotProfile(snapshot)) return@withTransaction false
        val previous = dao.getTrustSnapshot(snapshot.merchantId, snapshot.storeId)
        if (previous != null) {
            if (snapshot.authorityEpoch < previous.authorityEpoch ||
                snapshot.revocationVersion < previous.trustVersion ||
                snapshot.trustVersion < previous.trustVersion ||
                snapshot.issuedAtEpochSeconds < previous.issuedAtEpochSeconds
            ) return@withTransaction false
            if (snapshot.snapshotId == previous.snapshotId) {
                return@withTransaction previous.signedJws == signedJws
            }
        }
        dao.putTrustSnapshot(snapshot.toEntity(signedJws, receivedElapsedRealtimeMillis, null))
        true
    }

    suspend fun acceptRelayedTrustSnapshot(
        snapshot: DeviceTrustSnapshot,
        signedJws: String,
        priorSnapshotId: String,
        envelope: DurableMessageEnvelope,
        receivedElapsedRealtimeMillis: Long,
        nowEpochSeconds: Long,
        nowEpochMillis: Long
    ): DurableReplayResult = database.withTransaction {
        if (!validSnapshotProfile(snapshot) ||
            envelope.messageType != "TRUST_SNAPSHOT" ||
            envelope.senderDeviceId != snapshot.requesterDeviceId ||
            envelope.senderInstallationId != snapshot.requesterInstallationId ||
            envelope.idempotencyKey != snapshot.snapshotId ||
            !envelope.requestSha256.equals(sha256Hex(signedJws), ignoreCase = true) ||
            envelope.sequenceNumber <= 0L ||
            !envelope.nonce.matches(Regex("[A-Za-z0-9_-]{22,64}")) ||
            receivedElapsedRealtimeMillis < 0L ||
            envelope.expiresAtEpochSeconds <= nowEpochSeconds ||
            envelope.expiresAtEpochSeconds - nowEpochSeconds > DeviceCommandReplayPolicy.MAX_COMMAND_VALIDITY_SECONDS
        ) return@withTransaction DurableReplayResult(DurableReplayDecision.INVALID_ENVELOPE)

        // Check the immutable idempotency receipt before comparing the current snapshot ID.
        // This makes an ACK-loss retransmission return its original result after the first
        // delivery has already advanced the stored snapshot.
        val existingIdempotency = dao.findByIdempotencyKey(
            merchantId = snapshot.merchantId,
            storeId = snapshot.storeId,
            senderDeviceId = envelope.senderDeviceId,
            idempotencyKey = envelope.idempotencyKey
        )
        if (existingIdempotency != null) {
            return@withTransaction if (existingIdempotency.requestSha256 == envelope.requestSha256) {
                DurableReplayResult(
                    DurableReplayDecision.DUPLICATE,
                    existingIdempotency.resultCode,
                    existingIdempotency.resultPayload
                )
            } else {
                DurableReplayResult(DurableReplayDecision.IDEMPOTENCY_CONFLICT)
            }
        }

        val previous = dao.getTrustSnapshot(snapshot.merchantId, snapshot.storeId)
            ?: return@withTransaction DurableReplayResult(DurableReplayDecision.STALE_TRUST)
        if (previous.snapshotId != priorSnapshotId) {
            return@withTransaction DurableReplayResult(DurableReplayDecision.STALE_TRUST)
        }
        if (snapshot.authorityEpoch < previous.authorityEpoch ||
            snapshot.revocationVersion < previous.trustVersion ||
            snapshot.trustVersion < previous.trustVersion ||
            snapshot.issuedAtEpochSeconds < previous.issuedAtEpochSeconds ||
            snapshot.expiresAtEpochSeconds <= nowEpochSeconds
        ) return@withTransaction DurableReplayResult(DurableReplayDecision.STALE_TRUST)

        if (dao.findByNonce(snapshot.merchantId, snapshot.storeId, envelope.senderDeviceId, envelope.nonce) != null) {
            return@withTransaction DurableReplayResult(DurableReplayDecision.REPLAYED_NONCE)
        }

        val cursor = dao.getSequence(
            snapshot.merchantId,
            snapshot.storeId,
            envelope.recipientDeviceId,
            envelope.senderDeviceId,
            snapshot.authorityEpoch
        )
        if (envelope.sequenceNumber <= (cursor?.lastSequence ?: 0L)) {
            return@withTransaction DurableReplayResult(DurableReplayDecision.REPLAYED_SEQUENCE)
        }

        val row = envelope.toInboxEntity(
            merchantId = snapshot.merchantId,
            storeId = snapshot.storeId,
            authorityEpoch = snapshot.authorityEpoch,
            receivedAtEpochMillis = nowEpochMillis,
            resultCode = "TRUST_SNAPSHOT_APPLIED",
            resultPayload = snapshot.snapshotId
        )
        if (dao.insertInbox(row) == -1L) {
            return@withTransaction DurableReplayResult(DurableReplayDecision.REPLAYED_SEQUENCE)
        }

        dao.putSequence(
            DeviceCommandSequenceEntity(
                merchantId = snapshot.merchantId,
                storeId = snapshot.storeId,
                localDeviceId = envelope.recipientDeviceId,
                peerDeviceId = envelope.senderDeviceId,
                authorityEpoch = snapshot.authorityEpoch,
                lastSequence = envelope.sequenceNumber,
                updatedAtEpochMillis = nowEpochMillis
            )
        )
        dao.putTrustSnapshot(
            snapshot.toEntity(signedJws, receivedElapsedRealtimeMillis, envelope.senderDeviceId)
        )
        DurableReplayResult(
            DurableReplayDecision.ACCEPTED,
            "TRUST_SNAPSHOT_APPLIED",
            snapshot.snapshotId
        )
    }

    /**
     * Generic durable command inbox API for future typed stock handlers. The business operation
     * runs inside the same Room transaction as sequence, nonce, idempotency and outcome writes.
     * Do not ACK before this method returns ACCEPTED or DUPLICATE.
     */
    /**
     * Accept one typed stock command under the durable, Room-backed trust snapshot.
     *
     * `nowElapsedRealtimeMillis` must come from Android SystemClock.elapsedRealtime().
     * The trusted server time is derived from the persisted issuer issue-time anchor;
     * wall-clock values are deliberately not accepted as an authorization input.
     *
     * `applyCommand` may perform only Room writes on this same database transaction.
     * Network, filesystem, preferences or other external side effects cannot be rolled back.
     */
    suspend fun acceptIncomingCommand(
        envelope: DeviceCommandReplayEnvelope,
        metadata: DurableMessageEnvelope,
        snapshot: DeviceTrustSnapshot,
        nowElapsedRealtimeMillis: Long,
        nowEpochMillis: Long,
        expectedSenderRole: TerminalRole = TerminalRole.POS_REPLICA,
        expectedRecipientRole: TerminalRole = TerminalRole.INVENTORY_AUTHORITY,
        applyCommand: suspend () -> DurableCommandResult
    ): DurableReplayResult {
        return try {
            database.withTransaction {
        if (!validSnapshotProfile(snapshot) ||
            envelope.merchantId != snapshot.merchantId ||
            envelope.storeId != snapshot.storeId ||
            envelope.sequenceNumber != metadata.sequenceNumber ||
            envelope.nonce != metadata.nonce ||
            envelope.senderDeviceId != metadata.senderDeviceId ||
            envelope.senderInstallationId != metadata.senderInstallationId ||
            envelope.expiresAtEpochSeconds != metadata.expiresAtEpochSeconds ||
            envelope.authorityEpoch != snapshot.authorityEpoch ||
            metadata.recipientDeviceId != snapshot.requesterDeviceId ||
            metadata.senderDeviceId.isBlank() ||
            metadata.nonce.length !in 22..64 ||
            !metadata.nonce.matches(Regex("[A-Za-z0-9_-]+")) ||
            !metadata.requestSha256.matches(Regex("[A-Fa-f0-9]{64}")) ||
            metadata.messageId.length !in 8..128 ||
            !metadata.messageId.matches(Regex("[A-Za-z0-9._:-]+")) ||
            metadata.idempotencyKey.length !in 8..128 ||
            !metadata.idempotencyKey.matches(Regex("[A-Za-z0-9._:-]+")) ||
            metadata.senderCredentialSerial.isBlank() ||
            nowElapsedRealtimeMillis < 0L
        ) return@withTransaction DurableReplayResult(DurableReplayDecision.INVALID_ENVELOPE)

        val storedTrust = dao.getTrustSnapshot(envelope.merchantId, envelope.storeId)
            ?: return@withTransaction DurableReplayResult(DurableReplayDecision.STALE_TRUST)
        if (storedTrust.snapshotId != snapshot.snapshotId ||
            storedTrust.trustVersion != snapshot.trustVersion ||
            storedTrust.authorityEpoch != snapshot.authorityEpoch ||
            storedTrust.issuedAtEpochSeconds != snapshot.issuedAtEpochSeconds ||
            storedTrust.expiresAtEpochSeconds != snapshot.expiresAtEpochSeconds ||
            storedTrust.signedJws.isBlank()
        ) return@withTransaction DurableReplayResult(DurableReplayDecision.STALE_TRUST)

        // Re-parse the exact durable JWS with the app-pinned issuer public key. Comparing the
        // entire data object prevents a caller from pairing a valid trust version with altered
        // roster entries, capabilities, serials or nested revocation statements.
        val verifiedSnapshot = trustSnapshotVerifier(storedTrust.signedJws)
            ?: return@withTransaction DurableReplayResult(DurableReplayDecision.STALE_TRUST)
        if (verifiedSnapshot != snapshot) {
            return@withTransaction DurableReplayResult(DurableReplayDecision.STALE_TRUST)
        }
        val trustReceipt = DeviceTrustReceipt(verifiedSnapshot, storedTrust.receivedElapsedRealtimeMillis)
        if (DeviceTrustPolicy.freshness(trustReceipt, nowElapsedRealtimeMillis) != DeviceTrustFreshness.FRESH) {
            return@withTransaction DurableReplayResult(DurableReplayDecision.STALE_TRUST)
        }
        val trustedNowEpochSeconds = snapshot.issuedAtEpochSeconds +
            ((nowElapsedRealtimeMillis - storedTrust.receivedElapsedRealtimeMillis) / 1000L)

        val commandType = runCatching { StockCommandType.valueOf(metadata.messageType) }.getOrNull()
            ?: return@withTransaction DurableReplayResult(DurableReplayDecision.INVALID_ENVELOPE)
        val requiredCapability = when (expectedSenderRole) {
            TerminalRole.POS_REPLICA -> DeviceCapability.SUBMIT_STOCK_COMMAND
            TerminalRole.INVENTORY_AUTHORITY -> DeviceCapability.WRITE_CANONICAL_STOCK
        }
        if (!DeviceCapabilityPolicy.isAllowed(expectedSenderRole, requiredCapability)) {
            return@withTransaction DurableReplayResult(DurableReplayDecision.WRONG_SCOPE)
        }
        val allowedDirection = when (expectedSenderRole) {
            TerminalRole.POS_REPLICA -> commandType != StockCommandType.CANONICAL_STOCK_EVENT
            TerminalRole.INVENTORY_AUTHORITY -> commandType == StockCommandType.CANONICAL_STOCK_EVENT
        }
        if (!allowedDirection) {
            return@withTransaction DurableReplayResult(DurableReplayDecision.WRONG_SCOPE)
        }

        val sender = snapshot.entries.singleOrNull {
            it.deviceId == envelope.senderDeviceId &&
                it.installationId == envelope.senderInstallationId
        }
        val recipient = snapshot.entries.singleOrNull {
            it.deviceId == metadata.recipientDeviceId
        }
        if (sender == null || recipient == null ||
            sender.status != "APPROVED" ||
            sender.role != expectedSenderRole.name ||
            (expectedSenderRole == TerminalRole.INVENTORY_AUTHORITY &&
                snapshot.authorityDeviceId != sender.deviceId) ||
            sender.keyFingerprint != metadata.senderKeyFingerprint ||
            sender.credentialSerial.isNullOrBlank() ||
            sender.credentialSerial != metadata.senderCredentialSerial ||
            sender.authorityEpoch != snapshot.authorityEpoch ||
            recipient.status != "APPROVED" ||
            recipient.role != expectedRecipientRole.name ||
            (expectedRecipientRole == TerminalRole.INVENTORY_AUTHORITY &&
                snapshot.authorityDeviceId != metadata.recipientDeviceId) ||
            (expectedRecipientRole == TerminalRole.POS_REPLICA &&
                (snapshot.authorityDeviceId == metadata.recipientDeviceId ||
                    recipient.authorityEpoch != snapshot.authorityEpoch))
        ) return@withTransaction DurableReplayResult(DurableReplayDecision.WRONG_SCOPE)

        // Message ID is an independent replay key. Check it before invoking the business
        // callback; a primary-key conflict discovered only at INSERT time is too late.
        val existingMessageId = dao.findByMessageId(metadata.messageId)
        if (existingMessageId != null) {
            val exactRetry =
                existingMessageId.merchantId == envelope.merchantId &&
                    existingMessageId.storeId == envelope.storeId &&
                    existingMessageId.requestSha256.equals(metadata.requestSha256, ignoreCase = true) &&
                    existingMessageId.idempotencyKey == metadata.idempotencyKey &&
                    existingMessageId.senderDeviceId == metadata.senderDeviceId &&
                    existingMessageId.senderInstallationId == metadata.senderInstallationId &&
                    existingMessageId.senderKeyFingerprint == metadata.senderKeyFingerprint &&
                    existingMessageId.senderCredentialSerial == metadata.senderCredentialSerial &&
                    existingMessageId.recipientDeviceId == metadata.recipientDeviceId &&
                    existingMessageId.authorityEpoch == envelope.authorityEpoch &&
                    existingMessageId.sequenceNumber == envelope.sequenceNumber &&
                    existingMessageId.nonce == metadata.nonce &&
                    existingMessageId.messageType == metadata.messageType &&
                    existingMessageId.expiresAtEpochSeconds == metadata.expiresAtEpochSeconds
            return@withTransaction if (exactRetry) {
                DurableReplayResult(
                    DurableReplayDecision.DUPLICATE,
                    existingMessageId.resultCode,
                    existingMessageId.resultPayload
                )
            } else {
                DurableReplayResult(DurableReplayDecision.MESSAGE_ID_CONFLICT)
            }
        }

        val existing = dao.findByIdempotencyKey(
            envelope.merchantId, envelope.storeId, envelope.senderDeviceId, metadata.idempotencyKey
        )
        if (existing != null) {
            val exactIdempotentRetry =
                existing.merchantId == envelope.merchantId &&
                    existing.storeId == envelope.storeId &&
                    existing.messageId == metadata.messageId &&
                    existing.senderDeviceId == metadata.senderDeviceId &&
                    existing.senderInstallationId == metadata.senderInstallationId &&
                    existing.senderKeyFingerprint == metadata.senderKeyFingerprint &&
                    existing.senderCredentialSerial == metadata.senderCredentialSerial &&
                    existing.recipientDeviceId == metadata.recipientDeviceId &&
                    existing.authorityEpoch == envelope.authorityEpoch &&
                    existing.sequenceNumber == envelope.sequenceNumber &&
                    existing.nonce == metadata.nonce &&
                    existing.messageType == metadata.messageType &&
                    existing.expiresAtEpochSeconds == metadata.expiresAtEpochSeconds &&
                    existing.requestSha256.equals(metadata.requestSha256, ignoreCase = true)
            return@withTransaction if (exactIdempotentRetry) {
                DurableReplayResult(
                    DurableReplayDecision.DUPLICATE,
                    existing.resultCode,
                    existing.resultPayload
                )
            } else {
                DurableReplayResult(DurableReplayDecision.IDEMPOTENCY_CONFLICT)
            }
        }
        // A previously committed idempotency key returns its stored outcome even after
        // the request's first-delivery expiry. No business callback is executed on this path.
        if (metadata.expiresAtEpochSeconds <= trustedNowEpochSeconds ||
            metadata.expiresAtEpochSeconds - trustedNowEpochSeconds > DeviceCommandReplayPolicy.MAX_COMMAND_VALIDITY_SECONDS
        ) return@withTransaction DurableReplayResult(DurableReplayDecision.INVALID_ENVELOPE)

        if (dao.findByNonce(envelope.merchantId, envelope.storeId, envelope.senderDeviceId, envelope.nonce) != null) {
            return@withTransaction DurableReplayResult(DurableReplayDecision.REPLAYED_NONCE)
        }

        val cursor = dao.getSequence(
            envelope.merchantId, envelope.storeId,
            metadata.recipientDeviceId, metadata.senderDeviceId, envelope.authorityEpoch
        )
        val state = DeviceCommandReplayState(
            lastSequenceByDevice = mapOf(envelope.senderDeviceId to (cursor?.lastSequence ?: 0L))
        )
        val policy = DeviceCommandReplayPolicy.evaluate(
            state = state,
            envelope = envelope,
            snapshot = snapshot,
            trustedNowEpochSeconds = trustedNowEpochSeconds,
            expectedSenderRole = expectedSenderRole
        )
        if (policy.decision != id.berkahtigaputeri.basicpos.domain.multiterminal.DeviceCommandReplayDecision.ACCEPT) {
            return@withTransaction DurableReplayResult(DurableReplayDecision.REPLAYED_SEQUENCE)
        }

        val outcome = applyCommand()
        require(outcome.resultCode.length in 1..64)
        require(outcome.resultPayload.length <= MAX_RESULT_PAYLOAD_CHARS)
        val inserted = dao.insertInbox(
            metadata.toInboxEntity(
                merchantId = envelope.merchantId,
                storeId = envelope.storeId,
                authorityEpoch = envelope.authorityEpoch,
                receivedAtEpochMillis = nowEpochMillis,
                resultCode = outcome.resultCode,
                resultPayload = outcome.resultPayload
            )
        )
        if (inserted == -1L) throw InboxInsertConflictException()

        dao.putSequence(
            DeviceCommandSequenceEntity(
                merchantId = envelope.merchantId,
                storeId = envelope.storeId,
                localDeviceId = metadata.recipientDeviceId,
                peerDeviceId = envelope.senderDeviceId,
                authorityEpoch = envelope.authorityEpoch,
                lastSequence = envelope.sequenceNumber,
                updatedAtEpochMillis = nowEpochMillis
            )
        )
        DurableReplayResult(
            DurableReplayDecision.ACCEPTED,
            outcome.resultCode,
            outcome.resultPayload
        )
            }
        } catch (_: InboxInsertConflictException) {
            // Throwing out of withTransaction rolls back any Room writes made by the callback.
            // Resolve the conflict only after rollback, using the durable row that won the race.
            val existing = dao.findByMessageId(metadata.messageId)
            if (existing != null &&
                existing.merchantId == envelope.merchantId &&
                existing.storeId == envelope.storeId &&
                existing.requestSha256.equals(metadata.requestSha256, ignoreCase = true) &&
                existing.idempotencyKey == metadata.idempotencyKey &&
                existing.senderDeviceId == metadata.senderDeviceId &&
                existing.senderInstallationId == metadata.senderInstallationId &&
                existing.senderKeyFingerprint == metadata.senderKeyFingerprint &&
                existing.senderCredentialSerial == metadata.senderCredentialSerial &&
                existing.recipientDeviceId == metadata.recipientDeviceId &&
                existing.authorityEpoch == envelope.authorityEpoch &&
                existing.sequenceNumber == metadata.sequenceNumber &&
                existing.nonce == metadata.nonce &&
                existing.messageType == metadata.messageType &&
                existing.expiresAtEpochSeconds == metadata.expiresAtEpochSeconds
            ) {
                DurableReplayResult(
                    DurableReplayDecision.DUPLICATE,
                    existing.resultCode,
                    existing.resultPayload
                )
            } else if (existing != null) {
                DurableReplayResult(DurableReplayDecision.MESSAGE_ID_CONFLICT)
            } else {
                DurableReplayResult(DurableReplayDecision.REPLAYED_SEQUENCE)
            }
        }
    }


    /** Allocate a durable outbound sequence before constructing a signed LAN envelope. */
    suspend fun allocateOutboundSequence(
        merchantId: String,
        storeId: String,
        localDeviceId: String,
        peerDeviceId: String,
        authorityEpoch: Long,
        nowEpochMillis: Long
    ): Long = database.withTransaction {
        require(merchantId.isNotBlank() && storeId.isNotBlank())
        require(localDeviceId.isNotBlank() && peerDeviceId.isNotBlank())
        require(localDeviceId != peerDeviceId && authorityEpoch >= 0L)
        val current = dao.getSequence(
            merchantId, storeId, localDeviceId, peerDeviceId, authorityEpoch
        )?.lastSequence ?: 0L
        val next = Math.addExact(current, 1L)
        dao.putSequence(
            DeviceCommandSequenceEntity(
                merchantId = merchantId,
                storeId = storeId,
                localDeviceId = localDeviceId,
                peerDeviceId = peerDeviceId,
                authorityEpoch = authorityEpoch,
                lastSequence = next,
                updatedAtEpochMillis = nowEpochMillis
            )
        )
        next
    }

    /**
     * Message expiry blocks first-time acceptance; it does not erase a previously committed
     * outcome. Keep idempotency/nonce receipts for 90 days after the server-anchored envelope
     * expiry. Wall-clock audit timestamps are deliberately not used for security retention.
     * Per-peer sequence cursors remain permanent for the authority epoch.
     */
    suspend fun pruneExpiredInbox(nowEpochSeconds: Long): Int {
        val retentionSeconds = 90L * 24L * 60L * 60L
        val cutoffEpochSeconds = (nowEpochSeconds - retentionSeconds).coerceAtLeast(0L)
        return dao.deleteRetainedInboxBefore(cutoffEpochSeconds)
    }

    private fun sha256Hex(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun validSnapshotProfile(snapshot: DeviceTrustSnapshot): Boolean =
        snapshot.merchantId.isNotBlank() &&
            snapshot.storeId.isNotBlank() &&
            snapshot.snapshotId.isNotBlank() &&
            snapshot.trustVersion >= 0 &&
            snapshot.revocationVersion == snapshot.trustVersion &&
            snapshot.authorityEpoch >= 0 &&
            snapshot.entries.size <= 128 &&
            snapshot.revocationStatements.size <= 128

    private fun DeviceTrustSnapshot.toEntity(
        jws: String,
        receivedElapsed: Long,
        relaySender: String?
    ) = DeviceTrustSnapshotEntity(
        merchantId = merchantId,
        storeId = storeId,
        snapshotId = snapshotId,
        signedJws = jws,
        trustVersion = trustVersion,
        authorityEpoch = authorityEpoch,
        issuedAtEpochSeconds = issuedAtEpochSeconds,
        notBeforeEpochSeconds = notBeforeEpochSeconds,
        expiresAtEpochSeconds = expiresAtEpochSeconds,
        receivedElapsedRealtimeMillis = receivedElapsed,
        relaySenderDeviceId = relaySender
    )

    private fun DurableMessageEnvelope.toInboxEntity(
        merchantId: String,
        storeId: String,
        authorityEpoch: Long,
        receivedAtEpochMillis: Long,
        resultCode: String,
        resultPayload: String
    ) = DeviceCommandInboxEntity(
        messageId = messageId,
        merchantId = merchantId,
        storeId = storeId,
        senderDeviceId = senderDeviceId,
        senderInstallationId = senderInstallationId,
        senderKeyFingerprint = senderKeyFingerprint,
        senderCredentialSerial = senderCredentialSerial,
        recipientDeviceId = recipientDeviceId,
        authorityEpoch = authorityEpoch,
        sequenceNumber = sequenceNumber,
        nonce = nonce,
        idempotencyKey = idempotencyKey,
        requestSha256 = requestSha256.lowercase(),
        messageType = messageType,
        resultCode = resultCode,
        resultPayload = resultPayload,
        receivedAtEpochMillis = receivedAtEpochMillis,
        expiresAtEpochSeconds = expiresAtEpochSeconds
    )


    private class InboxInsertConflictException : RuntimeException()

    private companion object {
        const val MAX_RESULT_PAYLOAD_CHARS = 8 * 1024
    }
}
