package id.berkahtigaputeri.basicpos.domain.multiterminal

enum class DeviceTrustFreshness {
    FRESH,
    UNKNOWN,
    MISSING,
    STALE,
    EXPIRED,
    NOT_YET_VALID,
    CLOCK_RESET
}

data class DeviceTrustEntry(
    val deviceId: String,
    val installationId: String,
    val status: String,
    val role: String,
    val authorityEpoch: Long,
    val keyFingerprint: String,
    val credentialSerial: String?,
    val credentialVersion: Long
)

data class DeviceRevocationStatement(
    val issuer: String,
    val audience: String,
    val statementId: String,
    val merchantId: String,
    val storeId: String,
    val deviceId: String,
    val installationId: String,
    val credentialSerial: String,
    val deviceKeyFingerprint: String,
    val status: String,
    val reasonCode: String,
    val revocationVersion: Long,
    val authorityEpoch: Long,
    val credentialAuthorityEpoch: Long,
    val issuedAtEpochSeconds: Long,
    val effectiveAtEpochSeconds: Long,
    val issuerKeyId: String
)

data class DeviceTrustSnapshot(
    val issuer: String,
    val audience: String,
    val snapshotId: String,
    val merchantId: String,
    val storeId: String,
    val requesterDeviceId: String,
    val requesterInstallationId: String,
    val challengeId: String,
    val challengeNonceSha256: String,
    val authorityDeviceId: String?,
    val authorityEpoch: Long,
    val trustVersion: Long,
    val issuedAtEpochSeconds: Long,
    val notBeforeEpochSeconds: Long,
    val expiresAtEpochSeconds: Long,
    val entries: List<DeviceTrustEntry>,
    val revocationVersion: Long = trustVersion,
    val revocationStatements: List<DeviceRevocationStatement> = emptyList()
)

data class DeviceTrustReceipt(
    val snapshot: DeviceTrustSnapshot,
    val receivedElapsedRealtimeMillis: Long,
    val relayedByDeviceId: String? = null
)

data class DeviceCredentialClaims(
    val issuer: String,
    val audience: String,
    val deviceId: String,
    val serial: String,
    val merchantId: String,
    val storeId: String,
    val installationId: String,
    val role: String,
    val capabilities: Set<String>,
    val authorityEpoch: Long,
    val keyFingerprint: String,
    val credentialVersion: Long,
    val issuedAtEpochSeconds: Long,
    val notBeforeEpochSeconds: Long,
    val expiresAtEpochSeconds: Long
)

enum class DeviceTrustDecision {
    ALLOW,
    CREDENTIAL_MISSING,
    TRUST_SNAPSHOT_MISSING,
    TRUST_SNAPSHOT_STALE,
    TRUST_SNAPSHOT_EXPIRED,
    TRUST_SNAPSHOT_NOT_YET_VALID,
    DEVICE_REVOKED,
    DEVICE_SUSPENDED,
    DEVICE_NOT_APPROVED,
    WRONG_MERCHANT,
    WRONG_STORE,
    WRONG_INSTALLATION,
    WRONG_ROLE,
    WRONG_KEY,
    WRONG_AUTHORITY_EPOCH,
    CREDENTIAL_ROTATED,
    CREDENTIAL_EXPIRED,
    CAPABILITY_DENIED,
    INVALID_TRUST_STATE
}

/**
 * Offline authorization rules for same-store commands.
 *
 * The signed trust snapshot's issuer time is anchored to Android elapsedRealtime at receipt.
 * Wall-clock time is intentionally not consulted: users and network time updates can move it
 * backwards or forwards. A reboot resets elapsedRealtime and therefore forces a fresh online
 * snapshot before any high-risk command is accepted.
 */
object DeviceTrustPolicy {
    const val MAX_SNAPSHOT_AGE_MILLIS = 5 * 60 * 1000L
    const val MAX_SNAPSHOT_LIFETIME_SECONDS = 5 * 60L
    const val MAX_RELAY_ANCHOR_AGE_MILLIS = 24 * 60 * 60 * 1000L
    const val MAX_CREDENTIAL_LIFETIME_SECONDS = 7 * 24 * 60 * 60L
    const val EXPECTED_ISSUER = "https://berkahtigaputeri.co.id"
    const val CREDENTIAL_AUDIENCE = "berkah-pos-device-peer"
    const val SNAPSHOT_AUDIENCE = "berkah-pos-trust-snapshot"
    const val REVOCATION_AUDIENCE = "berkah-pos-revocation-statement"

    fun validateOnlineSnapshot(
        snapshot: DeviceTrustSnapshot,
        expectedMerchantId: String,
        expectedStoreId: String,
        expectedDeviceId: String,
        expectedInstallationId: String,
        expectedChallengeId: String,
        expectedNonceSha256: String,
        challengeIssuedAtEpochMillis: Long
    ): Boolean {
        val serverSeconds = challengeIssuedAtEpochMillis / 1000
        if (snapshot.issuer != EXPECTED_ISSUER ||
            snapshot.audience != SNAPSHOT_AUDIENCE ||
            snapshot.merchantId != expectedMerchantId ||
            snapshot.storeId != expectedStoreId ||
            snapshot.requesterDeviceId != expectedDeviceId ||
            snapshot.requesterInstallationId != expectedInstallationId ||
            snapshot.challengeId != expectedChallengeId ||
            snapshot.challengeNonceSha256 != expectedNonceSha256 ||
            snapshot.issuedAtEpochSeconds !in (serverSeconds - 120)..(serverSeconds + 120) ||
            snapshot.notBeforeEpochSeconds !in (snapshot.issuedAtEpochSeconds - 30)..(serverSeconds + 120) ||
            snapshot.expiresAtEpochSeconds <= serverSeconds ||
            snapshot.expiresAtEpochSeconds <= snapshot.issuedAtEpochSeconds ||
            snapshot.expiresAtEpochSeconds - snapshot.issuedAtEpochSeconds > MAX_SNAPSHOT_LIFETIME_SECONDS ||
            snapshot.trustVersion < 0 || snapshot.authorityEpoch < 0 ||
            snapshot.revocationVersion != snapshot.trustVersion ||
            snapshot.entries.size > 128 ||
            snapshot.revocationStatements.size > 128
        ) return false

        if (snapshot.entries.map { it.deviceId }.toSet().size != snapshot.entries.size) return false
        if (snapshot.entries.any {
                it.deviceId.isBlank() || it.installationId.isBlank() ||
                    it.keyFingerprint.isBlank() || it.authorityEpoch < 0 ||
                    it.credentialVersion < 0 ||
                    it.status !in setOf("APPROVED", "SUSPENDED", "REVOKED") ||
                    it.role !in setOf("INVENTORY_AUTHORITY", "POS_REPLICA")
            }) return false

        val activeAuthorities = snapshot.entries.filter {
            it.status == "APPROVED" && it.role == "INVENTORY_AUTHORITY"
        }
        val inactiveEntries = snapshot.entries.filter { it.status == "SUSPENDED" || it.status == "REVOKED" }
        val statementIds = snapshot.revocationStatements.map { it.statementId }
        val statementDevices = snapshot.revocationStatements.map { it.deviceId }
        val revocationsValid = statementIds.toSet().size == statementIds.size &&
            statementDevices.toSet().size == statementDevices.size &&
            inactiveEntries.size == snapshot.revocationStatements.size &&
            snapshot.revocationStatements.all { statement ->
                val entry = inactiveEntries.singleOrNull {
                    it.deviceId == statement.deviceId &&
                        it.installationId == statement.installationId &&
                        it.credentialSerial == statement.credentialSerial &&
                        it.keyFingerprint == statement.deviceKeyFingerprint &&
                        statement.credentialAuthorityEpoch <= it.authorityEpoch &&
                        it.status == statement.status
                }
                statement.issuer == EXPECTED_ISSUER &&
                    statement.audience == REVOCATION_AUDIENCE &&
                    statement.statementId.isNotBlank() &&
                    statement.merchantId == snapshot.merchantId &&
                    statement.storeId == snapshot.storeId &&
                    statement.status in setOf("SUSPENDED", "REVOKED") &&
                    statement.reasonCode == (
                        if (statement.status == "REVOKED") {
                            "OWNER_REVOKED_TERMINAL"
                        } else {
                            "OWNER_SUSPENDED_TERMINAL"
                        }
                    ) &&
                    statement.revocationVersion in 1L..snapshot.revocationVersion &&
                    statement.authorityEpoch == snapshot.authorityEpoch &&
                    statement.credentialAuthorityEpoch in 0L..statement.authorityEpoch &&
                    statement.issuedAtEpochSeconds == snapshot.issuedAtEpochSeconds &&
                    statement.effectiveAtEpochSeconds <= statement.issuedAtEpochSeconds &&
                    statement.issuerKeyId.isNotBlank() &&
                    entry != null
            }
        val authorityValid = if (snapshot.authorityDeviceId == null) {
            activeAuthorities.isEmpty()
        } else {
            activeAuthorities.size == 1 &&
                activeAuthorities.single().deviceId == snapshot.authorityDeviceId &&
                activeAuthorities.single().authorityEpoch == snapshot.authorityEpoch
        }
        return authorityValid && revocationsValid
    }

    fun applyOnlineSnapshot(
        current: DeviceTrustReceipt?,
        incoming: DeviceTrustSnapshot,
        receivedElapsedRealtimeMillis: Long
    ): DeviceTrustReceipt? {
        if (receivedElapsedRealtimeMillis < 0) return null
        if (current != null) {
            if (current.snapshot.merchantId != incoming.merchantId ||
                current.snapshot.storeId != incoming.storeId ||
                incoming.trustVersion < current.snapshot.trustVersion ||
                incoming.revocationVersion < current.snapshot.revocationVersion ||
                incoming.authorityEpoch < current.snapshot.authorityEpoch ||
                (incoming.snapshotId != current.snapshot.snapshotId &&
                    incoming.issuedAtEpochSeconds < current.snapshot.issuedAtEpochSeconds)
            ) return null
        }
        return DeviceTrustReceipt(incoming, receivedElapsedRealtimeMillis)
    }

    /**
     * DNS-SD only provides a locator. This policy authenticates the relay against a previously
     * issuer-signed roster and the live certificate fingerprint established by the TLS layer.
     *
     * A currently trusted Authority may renew an unchanged trust version with a new issuer JTI.
     * During Owner-authorized handover, either the previously trusted Authority may relay the
     * signed epoch transition, or the pre-approved successor may relay it after its new epoch
     * is explicitly present in the incoming issuer-signed snapshot.
     */
    fun acceptRelayedSnapshot(
        current: DeviceTrustReceipt?,
        incoming: DeviceTrustSnapshot,
        senderDeviceId: String,
        senderInstallationId: String,
        senderKeyFingerprint: String,
        nowElapsedRealtimeMillis: Long
    ): DeviceTrustReceipt? {
        if (current == null || senderDeviceId.isBlank() ||
            senderInstallationId.isBlank() || senderKeyFingerprint.isBlank()
        ) return null
        if (nowElapsedRealtimeMillis < current.receivedElapsedRealtimeMillis) return null
        val elapsedSinceSync = nowElapsedRealtimeMillis - current.receivedElapsedRealtimeMillis
        if (elapsedSinceSync > MAX_RELAY_ANCHOR_AGE_MILLIS) return null

        val prior = current.snapshot
        if (incoming.issuer != EXPECTED_ISSUER ||
            incoming.audience != SNAPSHOT_AUDIENCE ||
            incoming.merchantId != prior.merchantId ||
            incoming.storeId != prior.storeId ||
            incoming.snapshotId.isBlank() ||
            incoming.trustVersion < prior.trustVersion ||
            incoming.revocationVersion < prior.revocationVersion ||
            incoming.authorityEpoch < prior.authorityEpoch
        ) return null

        val trustedServerNow = prior.issuedAtEpochSeconds + elapsedSinceSync / 1000
        val exactSnapshotReplay =
            incoming.snapshotId == prior.snapshotId &&
                incoming.issuedAtEpochSeconds == prior.issuedAtEpochSeconds &&
                incoming.trustVersion == prior.trustVersion &&
                incoming.revocationVersion == prior.revocationVersion &&
                incoming.authorityEpoch == prior.authorityEpoch
        if ((!exactSnapshotReplay && incoming.issuedAtEpochSeconds < prior.issuedAtEpochSeconds) ||
            incoming.issuedAtEpochSeconds > trustedServerNow + 60 ||
            incoming.notBeforeEpochSeconds > trustedServerNow + 60 ||
            incoming.expiresAtEpochSeconds <= trustedServerNow ||
            incoming.expiresAtEpochSeconds <= incoming.issuedAtEpochSeconds ||
            incoming.expiresAtEpochSeconds - incoming.issuedAtEpochSeconds > MAX_SNAPSHOT_LIFETIME_SECONDS ||
            incoming.entries.size > 128 ||
            incoming.entries.map { it.deviceId }.toSet().size != incoming.entries.size
        ) return null

        val priorSender = prior.entries.singleOrNull {
            it.deviceId == senderDeviceId &&
                it.installationId == senderInstallationId &&
                it.keyFingerprint == senderKeyFingerprint
        } ?: return null
        if (priorSender.status != "APPROVED") return null

        val senderWasAuthority =
            prior.authorityDeviceId == senderDeviceId &&
                priorSender.role == "INVENTORY_AUTHORITY" &&
                priorSender.authorityEpoch == prior.authorityEpoch

        val incomingAuthority = incoming.entries.singleOrNull {
            it.status == "APPROVED" &&
                it.role == "INVENTORY_AUTHORITY" &&
                it.deviceId == incoming.authorityDeviceId
        }
        if (incoming.authorityDeviceId == null) {
            if (incomingAuthority != null) return null
        } else if (incomingAuthority == null ||
            incomingAuthority.authorityEpoch != incoming.authorityEpoch
        ) {
            return null
        }

        val senderIsApprovedSuccessor =
            priorSender.role == "POS_REPLICA" &&
                incoming.authorityEpoch > prior.authorityEpoch &&
                incoming.authorityDeviceId == senderDeviceId &&
                incoming.requesterDeviceId == senderDeviceId &&
                incoming.requesterInstallationId == senderInstallationId &&
                incoming.entries.any {
                    it.deviceId == senderDeviceId &&
                        it.installationId == senderInstallationId &&
                        it.keyFingerprint == senderKeyFingerprint &&
                        it.status == "APPROVED" &&
                        it.role == "INVENTORY_AUTHORITY" &&
                        it.authorityEpoch == incoming.authorityEpoch
                }

        val priorAuthorityRelayingOwnerHandover =
            senderWasAuthority &&
                incoming.authorityEpoch > prior.authorityEpoch &&
                incoming.requesterDeviceId == senderDeviceId &&
                incoming.requesterInstallationId == senderInstallationId

        val sameAuthorityRenewal =
            senderWasAuthority &&
                incoming.authorityEpoch == prior.authorityEpoch &&
                incoming.authorityDeviceId == prior.authorityDeviceId &&
                incoming.trustVersion >= prior.trustVersion

        if (!sameAuthorityRenewal && !senderIsApprovedSuccessor &&
            !priorAuthorityRelayingOwnerHandover
        ) return null

        return DeviceTrustReceipt(incoming, nowElapsedRealtimeMillis, senderDeviceId)
    }

    /**
     * Used only to authenticate an already enrolled peer's TLS certificate for trust-refresh
     * traffic. This 24-hour anchor does not authorize stock commands; those still require the
     * separate five-minute fresh snapshot in authorizeHighRiskCommand().
     */
    fun isTrustedTransportPeer(
        receipt: DeviceTrustReceipt?,
        peerDeviceId: String,
        peerInstallationId: String,
        peerFingerprint: String,
        nowElapsedRealtimeMillis: Long
    ): Boolean {
        if (receipt == null || nowElapsedRealtimeMillis < receipt.receivedElapsedRealtimeMillis) return false
        if (nowElapsedRealtimeMillis - receipt.receivedElapsedRealtimeMillis > MAX_RELAY_ANCHOR_AGE_MILLIS) {
            return false
        }
        val peer = receipt.snapshot.entries.singleOrNull {
            it.deviceId == peerDeviceId &&
                it.installationId == peerInstallationId &&
                it.keyFingerprint == peerFingerprint
        } ?: return false
        // This pin is used only by the TLS trust-refresh endpoint. A revoked or
        // suspended terminal may still hold its pre-handover epoch because the issuer
        // advances approved rows on authority reassignment, not revoked rows. Retain the
        // same-store installation/key pin so the terminal can receive its status update.
        // An APPROVED peer must match the current epoch. High-risk command authorization
        // separately requires APPROVED status and the exact current authority epoch.
        return when (peer.status) {
            "APPROVED" -> peer.authorityEpoch == receipt.snapshot.authorityEpoch
            "SUSPENDED", "REVOKED" -> true
            else -> false
        }
    }

    fun freshness(
        receipt: DeviceTrustReceipt?,
        nowElapsedRealtimeMillis: Long
    ): DeviceTrustFreshness {
        if (receipt == null) return DeviceTrustFreshness.UNKNOWN
        if (nowElapsedRealtimeMillis < receipt.receivedElapsedRealtimeMillis) {
            return DeviceTrustFreshness.CLOCK_RESET
        }
        val age = nowElapsedRealtimeMillis - receipt.receivedElapsedRealtimeMillis
        if (age > MAX_SNAPSHOT_AGE_MILLIS) return DeviceTrustFreshness.STALE
        val effectiveServerNow = receipt.snapshot.issuedAtEpochSeconds + age / 1000
        if (effectiveServerNow < receipt.snapshot.notBeforeEpochSeconds) {
            return DeviceTrustFreshness.NOT_YET_VALID
        }
        if (effectiveServerNow >= receipt.snapshot.expiresAtEpochSeconds) {
            return DeviceTrustFreshness.EXPIRED
        }
        return DeviceTrustFreshness.FRESH
    }

    fun authorizeHighRiskCommand(
        credential: DeviceCredentialClaims?,
        receipt: DeviceTrustReceipt?,
        expectedMerchantId: String,
        expectedStoreId: String,
        expectedDeviceId: String,
        expectedInstallationId: String,
        expectedRole: String,
        expectedKeyFingerprint: String,
        requiredCapability: String,
        nowElapsedRealtimeMillis: Long
    ): DeviceTrustDecision {
        if (credential == null) return DeviceTrustDecision.CREDENTIAL_MISSING
        if (receipt == null) return DeviceTrustDecision.TRUST_SNAPSHOT_MISSING
        when (freshness(receipt, nowElapsedRealtimeMillis)) {
            DeviceTrustFreshness.UNKNOWN,
            DeviceTrustFreshness.MISSING -> return DeviceTrustDecision.TRUST_SNAPSHOT_MISSING
            DeviceTrustFreshness.STALE, DeviceTrustFreshness.CLOCK_RESET ->
                return DeviceTrustDecision.TRUST_SNAPSHOT_STALE
            DeviceTrustFreshness.EXPIRED -> return DeviceTrustDecision.TRUST_SNAPSHOT_EXPIRED
            DeviceTrustFreshness.NOT_YET_VALID ->
                return DeviceTrustDecision.TRUST_SNAPSHOT_NOT_YET_VALID
            DeviceTrustFreshness.FRESH -> Unit
        }
        val snapshot = receipt.snapshot
        if (snapshot.merchantId != expectedMerchantId || credential.merchantId != expectedMerchantId) {
            return DeviceTrustDecision.WRONG_MERCHANT
        }
        if (snapshot.storeId != expectedStoreId || credential.storeId != expectedStoreId) {
            return DeviceTrustDecision.WRONG_STORE
        }
        if (credential.issuer != EXPECTED_ISSUER || credential.audience != CREDENTIAL_AUDIENCE ||
            credential.deviceId != expectedDeviceId || snapshot.requesterDeviceId.isBlank()) {
            return DeviceTrustDecision.INVALID_TRUST_STATE
        }
        if (credential.installationId != expectedInstallationId) {
            return DeviceTrustDecision.WRONG_INSTALLATION
        }
        if (credential.role != expectedRole) return DeviceTrustDecision.WRONG_ROLE
        if (credential.keyFingerprint != expectedKeyFingerprint) return DeviceTrustDecision.WRONG_KEY
        if (credential.capabilities.isEmpty() || requiredCapability !in credential.capabilities) {
            return DeviceTrustDecision.CAPABILITY_DENIED
        }
        val ageSeconds = (nowElapsedRealtimeMillis - receipt.receivedElapsedRealtimeMillis) / 1000
        val trustedServerNow = snapshot.issuedAtEpochSeconds + ageSeconds
        if (credential.expiresAtEpochSeconds <= trustedServerNow ||
            credential.notBeforeEpochSeconds > trustedServerNow ||
            credential.expiresAtEpochSeconds <= credential.issuedAtEpochSeconds ||
            credential.expiresAtEpochSeconds - credential.issuedAtEpochSeconds > MAX_CREDENTIAL_LIFETIME_SECONDS
        ) return DeviceTrustDecision.CREDENTIAL_EXPIRED
        val entry = snapshot.entries.singleOrNull {
            it.deviceId == expectedDeviceId && it.installationId == expectedInstallationId
        } ?: return DeviceTrustDecision.DEVICE_NOT_APPROVED
        when (entry.status) {
            "REVOKED" -> return DeviceTrustDecision.DEVICE_REVOKED
            "SUSPENDED" -> return DeviceTrustDecision.DEVICE_SUSPENDED
            "APPROVED" -> Unit
            else -> return DeviceTrustDecision.DEVICE_NOT_APPROVED
        }
        if (entry.role != credential.role) return DeviceTrustDecision.WRONG_ROLE
        if (entry.keyFingerprint != credential.keyFingerprint) return DeviceTrustDecision.WRONG_KEY
        if (entry.authorityEpoch != credential.authorityEpoch ||
            snapshot.authorityEpoch != credential.authorityEpoch
        ) return DeviceTrustDecision.WRONG_AUTHORITY_EPOCH
        if (entry.credentialSerial != credential.serial ||
            entry.credentialVersion != credential.credentialVersion
        ) return DeviceTrustDecision.CREDENTIAL_ROTATED
        return DeviceTrustDecision.ALLOW
    }

    fun isTrustedPeer(
        receipt: DeviceTrustReceipt?,
        peerDeviceId: String,
        peerInstallationId: String,
        peerRole: String,
        peerFingerprint: String,
        nowElapsedRealtimeMillis: Long
    ): Boolean {
        if (freshness(receipt, nowElapsedRealtimeMillis) != DeviceTrustFreshness.FRESH) return false
        val peer = receipt!!.snapshot.entries.singleOrNull {
            it.deviceId == peerDeviceId && it.installationId == peerInstallationId
        } ?: return false
        return peer.status == "APPROVED" &&
            peer.role == peerRole &&
            peer.keyFingerprint == peerFingerprint &&
            peer.authorityEpoch == receipt.snapshot.authorityEpoch
    }
}


data class DeviceCommandReplayState(
    val lastSequenceByDevice: Map<String, Long> = emptyMap(),
    val consumedNonces: Set<String> = emptySet()
)

data class DeviceCommandReplayEnvelope(
    val merchantId: String,
    val storeId: String,
    val senderDeviceId: String,
    val senderInstallationId: String,
    val authorityEpoch: Long,
    val sequenceNumber: Long,
    val nonce: String,
    val expiresAtEpochSeconds: Long
)

enum class DeviceCommandReplayDecision {
    ACCEPT,
    WRONG_SCOPE,
    WRONG_SENDER,
    WRONG_AUTHORITY_EPOCH,
    INVALID_SEQUENCE,
    REPLAYED_NONCE,
    INVALID_NONCE,
    EXPIRED,
    EXPIRY_TOO_FAR_AHEAD
}

data class DeviceCommandReplayResult(
    val decision: DeviceCommandReplayDecision,
    val nextState: DeviceCommandReplayState?
)

/**
 * Pure replay guard for the signed command envelope introduced by the LAN command protocol.
 * The caller must persist nextState atomically with command acceptance in Room.
 */
object DeviceCommandReplayPolicy {
    private val noncePattern = Regex("[A-Za-z0-9_-]{22,64}")
    const val MAX_COMMAND_VALIDITY_SECONDS = 120L

    fun evaluate(
        state: DeviceCommandReplayState,
        envelope: DeviceCommandReplayEnvelope,
        snapshot: DeviceTrustSnapshot,
        trustedNowEpochSeconds: Long,
        expectedSenderRole: TerminalRole = TerminalRole.POS_REPLICA
    ): DeviceCommandReplayResult {
        fun reject(reason: DeviceCommandReplayDecision) =
            DeviceCommandReplayResult(reason, null)

        if (envelope.merchantId != snapshot.merchantId || envelope.storeId != snapshot.storeId) {
            return reject(DeviceCommandReplayDecision.WRONG_SCOPE)
        }
        if (envelope.authorityEpoch != snapshot.authorityEpoch) {
            return reject(DeviceCommandReplayDecision.WRONG_AUTHORITY_EPOCH)
        }
        if (envelope.sequenceNumber <= 0) return reject(DeviceCommandReplayDecision.INVALID_SEQUENCE)
        if (!noncePattern.matches(envelope.nonce)) return reject(DeviceCommandReplayDecision.INVALID_NONCE)
        if (envelope.expiresAtEpochSeconds <= trustedNowEpochSeconds) {
            return reject(DeviceCommandReplayDecision.EXPIRED)
        }
        if (envelope.expiresAtEpochSeconds - trustedNowEpochSeconds > MAX_COMMAND_VALIDITY_SECONDS) {
            return reject(DeviceCommandReplayDecision.EXPIRY_TOO_FAR_AHEAD)
        }
        if (envelope.nonce in state.consumedNonces) {
            return reject(DeviceCommandReplayDecision.REPLAYED_NONCE)
        }
        val sender = snapshot.entries.singleOrNull {
            it.deviceId == envelope.senderDeviceId &&
                it.installationId == envelope.senderInstallationId
        } ?: return reject(DeviceCommandReplayDecision.WRONG_SENDER)
        if (sender.status != "APPROVED" || sender.role != expectedSenderRole.name) {
            return reject(DeviceCommandReplayDecision.WRONG_SENDER)
        }
        if (expectedSenderRole == TerminalRole.INVENTORY_AUTHORITY &&
            snapshot.authorityDeviceId != sender.deviceId
        ) return reject(DeviceCommandReplayDecision.WRONG_SENDER)
        if (sender.authorityEpoch != snapshot.authorityEpoch) {
            return reject(DeviceCommandReplayDecision.WRONG_AUTHORITY_EPOCH)
        }
        val previous = state.lastSequenceByDevice[envelope.senderDeviceId] ?: 0L
        if (envelope.sequenceNumber <= previous) {
            return reject(DeviceCommandReplayDecision.INVALID_SEQUENCE)
        }
        val next = DeviceCommandReplayState(
            lastSequenceByDevice = state.lastSequenceByDevice + (envelope.senderDeviceId to envelope.sequenceNumber),
            consumedNonces = (state.consumedNonces.toList().takeLast(1023) + envelope.nonce).toSet()
        )
        return DeviceCommandReplayResult(DeviceCommandReplayDecision.ACCEPT, next)
    }
}
