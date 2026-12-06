package id.berkahtigaputeri.basicpos.domain.multiterminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceTrustPolicyTest {
    private val issuedAt = 1_800_000_000L
    private val authority = DeviceTrustEntry(
        deviceId = "authority-00001",
        installationId = "authority-install-01",
        status = "APPROVED",
        role = "INVENTORY_AUTHORITY",
        authorityEpoch = 7,
        keyFingerprint = "b".repeat(64),
        credentialSerial = "a".repeat(32),
        credentialVersion = 1
    )
    private val replica = DeviceTrustEntry(
        deviceId = "replica-00000001",
        installationId = "replica-install-001",
        status = "APPROVED",
        role = "POS_REPLICA",
        authorityEpoch = 7,
        keyFingerprint = "c".repeat(64),
        credentialSerial = "b".repeat(32),
        credentialVersion = 3
    )
    private fun snapshot(
        version: Long = 12,
        entries: List<DeviceTrustEntry> = listOf(authority, replica),
        authorityId: String? = authority.deviceId,
        epoch: Long = 7
    ) = DeviceTrustSnapshot(
        issuer = DeviceTrustPolicy.EXPECTED_ISSUER,
        audience = DeviceTrustPolicy.SNAPSHOT_AUDIENCE,
        merchantId = "merchant-0001",
        storeId = "store-000001",
        requesterDeviceId = replica.deviceId,
        requesterInstallationId = replica.installationId,
        challengeId = "challenge-000001",
        challengeNonceSha256 = "nonce-hash",
        authorityDeviceId = authorityId,
        authorityEpoch = epoch,
        trustVersion = version,
        issuedAtEpochSeconds = issuedAt,
        notBeforeEpochSeconds = issuedAt,
        expiresAtEpochSeconds = issuedAt + 300,
        entries = entries,
        snapshotId = "abcdef12-3456-7890-abcd-ef1234567890"
    )
    private fun credential(
        capabilities: Set<String> = setOf("READ_CATALOG", "READ_STOCK_PROJECTION", "SUBMIT_STOCK_COMMAND"),
        expiresAt: Long = issuedAt + DeviceTrustPolicy.MAX_CREDENTIAL_LIFETIME_SECONDS,
        epoch: Long = 7,
        serial: String = replica.credentialSerial!!
    ) = DeviceCredentialClaims(
        issuer = DeviceTrustPolicy.EXPECTED_ISSUER,
        audience = DeviceTrustPolicy.CREDENTIAL_AUDIENCE,
        deviceId = replica.deviceId,
        serial = serial,
        merchantId = "merchant-0001",
        storeId = "store-000001",
        installationId = replica.installationId,
        role = "POS_REPLICA",
        capabilities = capabilities,
        authorityEpoch = epoch,
        keyFingerprint = replica.keyFingerprint,
        credentialVersion = if (serial == replica.credentialSerial) 3 else 4,
        issuedAtEpochSeconds = issuedAt,
        notBeforeEpochSeconds = issuedAt,
        expiresAtEpochSeconds = expiresAt
    )
    private fun receipt(value: DeviceTrustSnapshot = snapshot(), received: Long = 10_000L) =
        DeviceTrustReceipt(value, received)

    @Test
    fun onlineSnapshotMustMatchHttpsChallengeAndExactMerchantStoreInstallation() {
        val value = snapshot()
        assertTrue(DeviceTrustPolicy.validateOnlineSnapshot(
            snapshot = value,
            expectedMerchantId = "merchant-0001",
            expectedStoreId = "store-000001",
            expectedDeviceId = replica.deviceId,
            expectedInstallationId = replica.installationId,
            expectedChallengeId = "challenge-000001",
            expectedNonceSha256 = "nonce-hash",
            challengeIssuedAtEpochMillis = issuedAt * 1000
        ))
        assertFalse(DeviceTrustPolicy.validateOnlineSnapshot(
            value, "merchant-foreign", value.storeId, replica.deviceId, replica.installationId,
            value.challengeId, value.challengeNonceSha256, issuedAt * 1000
        ))
        assertFalse(DeviceTrustPolicy.validateOnlineSnapshot(
            value, value.merchantId, "store-foreign", replica.deviceId, replica.installationId,
            value.challengeId, value.challengeNonceSha256, issuedAt * 1000
        ))
        assertFalse(DeviceTrustPolicy.validateOnlineSnapshot(
            value, value.merchantId, value.storeId, replica.deviceId, replica.installationId,
            "replayed-challenge", value.challengeNonceSha256, issuedAt * 1000
        ))
        assertFalse(DeviceTrustPolicy.validateOnlineSnapshot(
            value, value.merchantId, value.storeId, replica.deviceId, replica.installationId,
            value.challengeId, "wrong-nonce-hash", issuedAt * 1000
        ))
    }

    @Test
    fun offlineCommandAuthorizationUsesMonotonicReceiptTimeAndDoesNotDependOnWallClock() {
        val result = DeviceTrustPolicy.authorizeHighRiskCommand(
            credential = credential(),
            receipt = receipt(),
            expectedMerchantId = "merchant-0001",
            expectedStoreId = "store-000001",
            expectedDeviceId = replica.deviceId,
            expectedInstallationId = replica.installationId,
            expectedRole = "POS_REPLICA",
            expectedKeyFingerprint = replica.keyFingerprint,
            requiredCapability = "SUBMIT_STOCK_COMMAND",
            nowElapsedRealtimeMillis = 10_100L
        )
        assertEquals(DeviceTrustDecision.ALLOW, result)
        assertEquals(DeviceTrustFreshness.FRESH, DeviceTrustPolicy.freshness(receipt(), 10_100L))
    }

    @Test
    fun staleExpiredOrRebootedCacheFailsClosed() {
        assertEquals(
            DeviceTrustFreshness.STALE,
            DeviceTrustPolicy.freshness(receipt(), 10_000L + DeviceTrustPolicy.MAX_SNAPSHOT_AGE_MILLIS + 1)
        )
        assertEquals(DeviceTrustFreshness.CLOCK_RESET, DeviceTrustPolicy.freshness(receipt(), 1_000L))
        val alreadyExpired = snapshot().copy(expiresAtEpochSeconds = issuedAt + 2)
        assertEquals(
            DeviceTrustFreshness.EXPIRED,
            DeviceTrustPolicy.freshness(receipt(alreadyExpired), 13_000L)
        )
        val notYetValid = snapshot().copy(notBeforeEpochSeconds = issuedAt + 30)
        assertEquals(
            DeviceTrustFreshness.NOT_YET_VALID,
            DeviceTrustPolicy.freshness(receipt(notYetValid), 10_000L)
        )
        assertEquals(
            DeviceTrustDecision.TRUST_SNAPSHOT_STALE,
            DeviceTrustPolicy.authorizeHighRiskCommand(
                credential(), receipt(), "merchant-0001", "store-000001",
                replica.deviceId, replica.installationId, "POS_REPLICA", replica.keyFingerprint,
                "SUBMIT_STOCK_COMMAND", 10_000L + DeviceTrustPolicy.MAX_SNAPSHOT_AGE_MILLIS + 1
            )
        )
    }

    @Test
    fun recoveryOnlyReceiptPreservesTransportButNeverAuthorizesHighRiskCommands() {
        val recovered = receipt(
            snapshot(),
            DeviceTrustPolicy.RECOVERY_ONLY_RECEIPT_ELAPSED_MILLIS
        )
        assertEquals(
            DeviceTrustFreshness.CLOCK_RESET,
            DeviceTrustPolicy.freshness(recovered, 100_000L)
        )
        assertEquals(
            DeviceTrustDecision.TRUST_SNAPSHOT_STALE,
            DeviceTrustPolicy.authorizeHighRiskCommand(
                credential(), recovered, "merchant-0001", "store-000001",
                replica.deviceId, replica.installationId, "POS_REPLICA",
                replica.keyFingerprint, "SUBMIT_STOCK_COMMAND", 100_000L
            )
        )
        assertTrue(
            DeviceTrustPolicy.isTrustedTransportPeer(
                recovered, replica.deviceId, replica.installationId,
                replica.keyFingerprint, 100_000L
            )
        )
        assertFalse(
            DeviceTrustPolicy.isTrustedTransportPeer(
                recovered, replica.deviceId, replica.installationId,
                "d".repeat(64), 100_000L
            )
        )

        val authoritySigned = snapshot(version = 13).copy(
            requesterDeviceId = authority.deviceId,
            requesterInstallationId = authority.installationId,
            snapshotId = "recovery-relay-snapshot-0001",
            issuedAtEpochSeconds = issuedAt + 30L,
            notBeforeEpochSeconds = issuedAt + 30L,
            expiresAtEpochSeconds = issuedAt + 330L
        )
        val relayed = DeviceTrustPolicy.acceptRelayedSnapshot(
            current = recovered,
            incoming = authoritySigned,
            senderDeviceId = authority.deviceId,
            senderInstallationId = authority.installationId,
            senderKeyFingerprint = authority.keyFingerprint,
            nowElapsedRealtimeMillis = 100_100L
        )
        assertNotNull(relayed)
        assertEquals(
            DeviceTrustPolicy.RECOVERY_ONLY_RECEIPT_ELAPSED_MILLIS,
            relayed?.receivedElapsedRealtimeMillis
        )
        assertEquals(
            DeviceTrustFreshness.CLOCK_RESET,
            DeviceTrustPolicy.freshness(relayed, 100_200L)
        )
        assertEquals(
            DeviceTrustDecision.TRUST_SNAPSHOT_STALE,
            DeviceTrustPolicy.authorizeHighRiskCommand(
                credential(), relayed, "merchant-0001", "store-000001",
                replica.deviceId, replica.installationId, "POS_REPLICA",
                replica.keyFingerprint, "SUBMIT_STOCK_COMMAND", 100_200L
            )
        )
        assertNull(
            DeviceTrustPolicy.acceptRelayedSnapshot(
                current = recovered,
                incoming = authoritySigned.copy(trustVersion = 11L),
                senderDeviceId = authority.deviceId,
                senderInstallationId = authority.installationId,
                senderKeyFingerprint = authority.keyFingerprint,
                nowElapsedRealtimeMillis = 100_100L
            )
        )
        assertNull(
            DeviceTrustPolicy.acceptRelayedSnapshot(
                current = recovered,
                incoming = authoritySigned.copy(storeId = "foreign-store"),
                senderDeviceId = authority.deviceId,
                senderInstallationId = authority.installationId,
                senderKeyFingerprint = authority.keyFingerprint,
                nowElapsedRealtimeMillis = 100_100L
            )
        )
    }

    @Test
    fun revokedSuspendedWrongStoreWrongRoleWrongKeyAndRotatedCredentialAreRejected() {
        fun authorize(
            value: DeviceTrustSnapshot = snapshot(),
            token: DeviceCredentialClaims = credential(),
            storeId: String = "store-000001",
            role: String = "POS_REPLICA",
            key: String = replica.keyFingerprint
        ) = DeviceTrustPolicy.authorizeHighRiskCommand(
            token, receipt(value), "merchant-0001", storeId,
            replica.deviceId, replica.installationId, role, key,
            "SUBMIT_STOCK_COMMAND", 10_100L
        )

        assertEquals(
            DeviceTrustDecision.DEVICE_REVOKED,
            authorize(snapshot(entries = listOf(authority, replica.copy(status = "REVOKED"))))
        )
        assertEquals(
            DeviceTrustDecision.DEVICE_SUSPENDED,
            authorize(snapshot(entries = listOf(authority, replica.copy(status = "SUSPENDED"))))
        )
        assertEquals(DeviceTrustDecision.WRONG_STORE, authorize(storeId = "another-store"))
        assertEquals(DeviceTrustDecision.WRONG_ROLE, authorize(role = "INVENTORY_AUTHORITY"))
        assertEquals(DeviceTrustDecision.WRONG_KEY, authorize(key = "other-fingerprint"))
        assertEquals(
            DeviceTrustDecision.CREDENTIAL_ROTATED,
            authorize(
                snapshot(entries = listOf(authority, replica.copy(
                    credentialSerial = "new-serial-00000000000000",
                    credentialVersion = 4
                )))
            )
        )
    }

    @Test
    fun expiredCredentialAndMissingCapabilityAreRejected() {
        val expired = credential(expiresAt = issuedAt + 2)
        assertEquals(
            DeviceTrustDecision.CREDENTIAL_EXPIRED,
            DeviceTrustPolicy.authorizeHighRiskCommand(
                expired, receipt(), "merchant-0001", "store-000001",
                replica.deviceId, replica.installationId, "POS_REPLICA", replica.keyFingerprint,
                "SUBMIT_STOCK_COMMAND", 13_000L
            )
        )
        assertEquals(
            DeviceTrustDecision.CAPABILITY_DENIED,
            DeviceTrustPolicy.authorizeHighRiskCommand(
                credential(capabilities = setOf("READ_CATALOG")), receipt(),
                "merchant-0001", "store-000001", replica.deviceId, replica.installationId,
                "POS_REPLICA", replica.keyFingerprint, "SUBMIT_STOCK_COMMAND", 10_100L
            )
        )
    }

    @Test
    fun authoritySnapshotRelayRequiresActiveIssuerCredentialCapability() {
        val authorityCredential = credential().copy(
            deviceId = authority.deviceId,
            serial = authority.credentialSerial!!,
            installationId = authority.installationId,
            role = authority.role,
            capabilities = setOf(
                "READ_CATALOG",
                "READ_STOCK_PROJECTION",
                "WRITE_CANONICAL_STOCK",
                "ACCEPT_STOCK_COMMANDS"
            ),
            authorityEpoch = authority.authorityEpoch,
            keyFingerprint = authority.keyFingerprint,
            credentialVersion = authority.credentialVersion
        )
        fun authorize(token: DeviceCredentialClaims) =
            DeviceTrustPolicy.authorizeHighRiskCommand(
                credential = token,
                receipt = receipt(),
                expectedMerchantId = "merchant-0001",
                expectedStoreId = "store-000001",
                expectedDeviceId = authority.deviceId,
                expectedInstallationId = authority.installationId,
                expectedRole = "INVENTORY_AUTHORITY",
                expectedKeyFingerprint = authority.keyFingerprint,
                requiredCapability = "ACCEPT_STOCK_COMMANDS",
                nowElapsedRealtimeMillis = 10_100L
            )

        assertEquals(DeviceTrustDecision.ALLOW, authorize(authorityCredential))
        assertEquals(
            DeviceTrustDecision.CAPABILITY_DENIED,
            authorize(authorityCredential.copy(
                capabilities = authorityCredential.capabilities - "ACCEPT_STOCK_COMMANDS"
            ))
        )
        assertEquals(
            DeviceTrustDecision.WRONG_ROLE,
            authorize(authorityCredential.copy(role = "POS_REPLICA"))
        )
    }

    @Test
    fun credentialRenewalOpensOnlyWithinTheFinal24Hours() {
        val expiresAt = issuedAt + DeviceTrustPolicy.MAX_CREDENTIAL_LIFETIME_SECONDS
        val current = credential(expiresAt = expiresAt)
        assertFalse(DeviceTrustPolicy.isCredentialRenewalDue(
            current,
            expiresAt - DeviceTrustPolicy.CREDENTIAL_RENEWAL_WINDOW_SECONDS - 1L
        ))
        assertTrue(DeviceTrustPolicy.isCredentialRenewalDue(
            current,
            expiresAt - DeviceTrustPolicy.CREDENTIAL_RENEWAL_WINDOW_SECONDS
        ))
        assertTrue(DeviceTrustPolicy.isCredentialRenewalDue(current, expiresAt))
        assertTrue(DeviceTrustPolicy.isCredentialRenewalDue(null, issuedAt))
        assertTrue(DeviceTrustPolicy.isCredentialRenewalDue(current, 0L))
    }

    @Test
    fun onlyCurrentInventoryAuthorityCanRelayNewerSameStoreSnapshot() {
        val prior = snapshot()
        val newer = snapshot(version = 13, entries = listOf(authority, replica)).copy(
            requesterDeviceId = authority.deviceId,
            requesterInstallationId = authority.installationId
        )
        val current = receipt(prior, 20_000L)
        assertNotNull(DeviceTrustPolicy.acceptRelayedSnapshot(
            current, newer, authority.deviceId, authority.installationId,
            authority.keyFingerprint, 20_100L
        ))
        assertNull(DeviceTrustPolicy.acceptRelayedSnapshot(
            current, newer, replica.deviceId, replica.installationId,
            replica.keyFingerprint, 20_100L
        ))
        assertNull(DeviceTrustPolicy.acceptRelayedSnapshot(
            current, newer, "unknown-device", "unknown-install", "d".repeat(64), 20_100L
        ))
        assertNull(DeviceTrustPolicy.acceptRelayedSnapshot(
            current, newer.copy(storeId = "foreign-store"), authority.deviceId,
            authority.installationId, authority.keyFingerprint, 20_100L
        ))
        assertNull(DeviceTrustPolicy.acceptRelayedSnapshot(
            current, prior.copy(trustVersion = 11), authority.deviceId,
            authority.installationId, authority.keyFingerprint, 20_100L
        ))
    }

    @Test
    fun onlineSnapshotCannotDowngradeCachedTrustVersionOrAuthorityEpoch() {
        val current = receipt(snapshot(version = 12, epoch = 7))
        assertNull(DeviceTrustPolicy.applyOnlineSnapshot(current, snapshot(version = 11), 20_000L))
        assertNull(DeviceTrustPolicy.applyOnlineSnapshot(current, snapshot(version = 13, epoch = 6), 20_000L))
        assertNull(DeviceTrustPolicy.applyOnlineSnapshot(
            current,
            snapshot(version = 13).copy(issuedAtEpochSeconds = issuedAt - 1),
            20_000L
        ))
        assertNotNull(DeviceTrustPolicy.applyOnlineSnapshot(current, snapshot(version = 13), 20_000L))
    }

    @Test
    fun signedSnapshotsCannotRemoveOrRewriteAcceptedRevocationTombstones() {
        val revokedReplica = replica.copy(
            status = "REVOKED",
            revocationReasonCode = "DEVICE_LOST",
            revocationVersion = 13L,
            revocationEffectiveAtEpochSeconds = issuedAt + 1L
        )
        val prior = snapshot(version = 13, entries = listOf(authority, revokedReplica))
        val current = receipt(prior, 20_000L)
        val nextIssuedAt = issuedAt + 1L
        val newer = snapshot(
            version = 14,
            entries = listOf(authority, revokedReplica)
        ).copy(
            issuedAtEpochSeconds = nextIssuedAt,
            notBeforeEpochSeconds = nextIssuedAt,
            expiresAtEpochSeconds = nextIssuedAt + 300L,
            snapshotId = "fedcba98-7654-3210-fedc-ba9876543210"
        )

        assertNotNull(DeviceTrustPolicy.applyOnlineSnapshot(current, newer, 20_100L))
        assertNull(DeviceTrustPolicy.applyOnlineSnapshot(
            current, newer.copy(entries = listOf(authority)), 20_100L
        ))
        assertNull(DeviceTrustPolicy.applyOnlineSnapshot(
            current,
            newer.copy(entries = listOf(authority, revokedReplica.copy(status = "APPROVED",
                revocationReasonCode = null, revocationVersion = null,
                revocationEffectiveAtEpochSeconds = null))),
            20_100L
        ))
        assertNull(DeviceTrustPolicy.applyOnlineSnapshot(
            current,
            newer.copy(entries = listOf(authority, revokedReplica.copy(
                revocationReasonCode = "OWNER_REVOKED_TERMINAL"
            ))),
            20_100L
        ))
        assertNull(DeviceTrustPolicy.applyOnlineSnapshot(
            current,
            newer.copy(entries = listOf(authority, revokedReplica.copy(
                revocationVersion = 14L
            ))),
            20_100L
        ))
        assertNull(DeviceTrustPolicy.applyOnlineSnapshot(
            current,
            newer.copy(entries = listOf(authority, revokedReplica.copy(
                credentialSerial = "c".repeat(32)
            ))),
            20_100L
        ))
        assertNull(DeviceTrustPolicy.applyOnlineSnapshot(
            current,
            newer.copy(entries = listOf(authority, revokedReplica.copy(
                keyFingerprint = "d".repeat(64)
            ))),
            20_100L
        ))

        val previouslyApproved = receipt(snapshot(version = 12), 30_000L)
        val firstRevocation = replica.copy(
            status = "REVOKED",
            revocationReasonCode = "DEVICE_LOST",
            revocationVersion = 13L,
            revocationEffectiveAtEpochSeconds = nextIssuedAt
        )
        val correctlyVersionedRevocation = snapshot(
            version = 13,
            entries = listOf(authority, firstRevocation)
        ).copy(
            issuedAtEpochSeconds = nextIssuedAt,
            notBeforeEpochSeconds = nextIssuedAt,
            expiresAtEpochSeconds = nextIssuedAt + 300L
        )
        assertNotNull(DeviceTrustPolicy.applyOnlineSnapshot(
            previouslyApproved, correctlyVersionedRevocation, 30_100L
        ))
        assertNull(DeviceTrustPolicy.applyOnlineSnapshot(
            previouslyApproved,
            correctlyVersionedRevocation.copy(
                trustVersion = 12L,
                entries = listOf(authority, firstRevocation.copy(revocationVersion = 12L))
            ),
            30_100L
        ))
        assertNull(DeviceTrustPolicy.applyOnlineSnapshot(
            previouslyApproved,
            correctlyVersionedRevocation.copy(
                entries = listOf(authority, firstRevocation.copy(
                    installationId = "different-installation"
                ))
            ),
            30_100L
        ))

        val authorityRelayed = newer.copy(
            requesterDeviceId = authority.deviceId,
            requesterInstallationId = authority.installationId
        )
        assertNotNull(DeviceTrustPolicy.acceptRelayedSnapshot(
            current, authorityRelayed, authority.deviceId, authority.installationId,
            authority.keyFingerprint, 20_100L
        ))
        assertNull(DeviceTrustPolicy.acceptRelayedSnapshot(
            current, authorityRelayed.copy(entries = listOf(authority)),
            authority.deviceId, authority.installationId, authority.keyFingerprint, 20_100L
        ))
        assertNull(DeviceTrustPolicy.acceptRelayedSnapshot(
            current, newer,
            authority.deviceId, authority.installationId, authority.keyFingerprint, 20_100L
        ))
    }

    @Test
    fun commandReplayGuardRequiresSameStoreEpochMonotonicSequenceAndSingleUseNonce() {
        val trust = snapshot()
        val first = DeviceCommandReplayEnvelope(
            merchantId = "merchant-0001",
            storeId = "store-000001",
            senderDeviceId = replica.deviceId,
            senderInstallationId = replica.installationId,
            authorityEpoch = 7,
            sequenceNumber = 1,
            nonce = "abcdefghijklmnopqrstuv",
            expiresAtEpochSeconds = issuedAt + 60
        )
        val accepted = DeviceCommandReplayPolicy.evaluate(
            DeviceCommandReplayState(), first, trust, issuedAt + 1
        )
        assertEquals(DeviceCommandReplayDecision.ACCEPT, accepted.decision)
        val next = accepted.nextState!!
        assertEquals(
            DeviceCommandReplayDecision.REPLAYED_NONCE,
            DeviceCommandReplayPolicy.evaluate(next, first, trust, issuedAt + 2).decision
        )
        assertEquals(
            DeviceCommandReplayDecision.INVALID_SEQUENCE,
            DeviceCommandReplayPolicy.evaluate(
                next,
                first.copy(sequenceNumber = 1, nonce = "bcdefghijklmnopqrstuvw"),
                trust,
                issuedAt + 2
            ).decision
        )
        assertEquals(
            DeviceCommandReplayDecision.WRONG_AUTHORITY_EPOCH,
            DeviceCommandReplayPolicy.evaluate(
                next,
                first.copy(sequenceNumber = 2, nonce = "cdefghijklmnopqrstuvwx", authorityEpoch = 6),
                trust,
                issuedAt + 2
            ).decision
        )
        assertEquals(
            DeviceCommandReplayDecision.EXPIRED,
            DeviceCommandReplayPolicy.evaluate(
                next,
                first.copy(sequenceNumber = 2, nonce = "cdefghijklmnopqrstuvwx", expiresAtEpochSeconds = issuedAt + 2),
                trust,
                issuedAt + 2
            ).decision
        )
    }

    @Test
    fun commandReplayGuardRejectsUnknownAndNonReplicaSenders() {
        val trust = snapshot()
        val unknown = DeviceCommandReplayEnvelope(
            "merchant-0001", "store-000001", "unknown-device", "unknown-install",
            7, 1, "abcdefghijklmnopqrstuv", issuedAt + 60
        )
        assertEquals(
            DeviceCommandReplayDecision.WRONG_SENDER,
            DeviceCommandReplayPolicy.evaluate(DeviceCommandReplayState(), unknown, trust, issuedAt + 1).decision
        )
        val authoritySnapshot = snapshot(entries = listOf(
            authority,
            replica.copy(role = "INVENTORY_AUTHORITY")
        ))
        val authorityAsCommandSender = unknown.copy(
            senderDeviceId = replica.deviceId,
            senderInstallationId = replica.installationId,
            sequenceNumber = 1,
            nonce = "bcdefghijklmnopqrstuvw"
        )
        assertEquals(
            DeviceCommandReplayDecision.WRONG_SENDER,
            DeviceCommandReplayPolicy.evaluate(
                DeviceCommandReplayState(), authorityAsCommandSender, authoritySnapshot, issuedAt + 1
            ).decision
        )
    }

    @Test
    fun authorityRelayMustCarryANewUnexpiredIssuerSnapshotAndCannotSurviveBootOrLongAnchor() {
        val prior = snapshot(version = 12)
        val current = receipt(prior, 20_000L)
        val elapsed = 20_000L + 6 * 60 * 1000L
        val trustedNow = prior.issuedAtEpochSeconds + 360
        val freshRelay = prior.copy(
            requesterDeviceId = authority.deviceId,
            requesterInstallationId = authority.installationId,
            trustVersion = 13,
            issuedAtEpochSeconds = trustedNow,
            notBeforeEpochSeconds = trustedNow,
            expiresAtEpochSeconds = trustedNow + 300
        )
        assertNotNull(DeviceTrustPolicy.acceptRelayedSnapshot(
            current, freshRelay, authority.deviceId, authority.installationId,
            authority.keyFingerprint, elapsed
        ))
        val expiredRelay = freshRelay.copy(expiresAtEpochSeconds = trustedNow + 1)
        assertNull(DeviceTrustPolicy.acceptRelayedSnapshot(
            current, expiredRelay, authority.deviceId, authority.installationId,
            authority.keyFingerprint, elapsed + 2_000
        ))
        assertNull(DeviceTrustPolicy.acceptRelayedSnapshot(
            current, freshRelay, authority.deviceId, authority.installationId,
            authority.keyFingerprint,
            20_000L + DeviceTrustPolicy.MAX_RELAY_ANCHOR_AGE_MILLIS + 1
        ))
        assertNull(DeviceTrustPolicy.acceptRelayedSnapshot(
            current, freshRelay, authority.deviceId, authority.installationId,
            authority.keyFingerprint, 1_000L
        ))
    }

    @Test
    fun approvedReplicaCanRelayIssuerSignedAuthorityHandoverOnlyWhenExplicitlyPromoted() {
        val prior = snapshot(version = 12, epoch = 7)
        val current = receipt(prior, 30_000L)
        val promotedAuthority = replica.copy(
            role = "INVENTORY_AUTHORITY",
            authorityEpoch = 8,
            credentialSerial = "promoted-authority-serial",
            credentialVersion = 4
        )
        val handedOver = prior.copy(
            snapshotId = "authority-handover-snapshot",
            requesterDeviceId = replica.deviceId,
            requesterInstallationId = replica.installationId,
            authorityDeviceId = replica.deviceId,
            authorityEpoch = 8,
            trustVersion = 13,
            issuedAtEpochSeconds = issuedAt + 1,
            notBeforeEpochSeconds = issuedAt + 1,
            expiresAtEpochSeconds = issuedAt + 301,
            entries = listOf(
                authority.copy(
                    status = "REVOKED",
                    revocationReasonCode = "OWNER_REVOKED_TERMINAL",
                    revocationVersion = 13L,
                    revocationEffectiveAtEpochSeconds = issuedAt + 1L
                ),
                promotedAuthority
            )
        )
        assertNotNull(DeviceTrustPolicy.acceptRelayedSnapshot(
            current,
            handedOver,
            replica.deviceId,
            replica.installationId,
            replica.keyFingerprint,
            30_100L
        ))
        assertNull(DeviceTrustPolicy.acceptRelayedSnapshot(
            current,
            handedOver.copy(authorityDeviceId = authority.deviceId),
            replica.deviceId,
            replica.installationId,
            replica.keyFingerprint,
            30_100L
        ))
        val oldAuthorityRelaysHandover = handedOver.copy(
            requesterDeviceId = authority.deviceId,
            requesterInstallationId = authority.installationId
        )
        assertNotNull(DeviceTrustPolicy.acceptRelayedSnapshot(
            current,
            oldAuthorityRelaysHandover,
            authority.deviceId,
            authority.installationId,
            authority.keyFingerprint,
            30_100L
        ))
    }

    @Test
    fun transportPinMayRefreshStaleTrustButNeverChangesHighRiskFreshness() {
        val current = receipt(snapshot(), 40_000L)
        val staleForCommands = 40_000L + DeviceTrustPolicy.MAX_SNAPSHOT_AGE_MILLIS + 1
        assertTrue(DeviceTrustPolicy.isTrustedTransportPeer(
            current,
            replica.deviceId,
            replica.installationId,
            replica.keyFingerprint,
            staleForCommands
        ))
        assertFalse(DeviceTrustPolicy.isTrustedTransportPeer(
            current,
            replica.deviceId,
            replica.installationId,
            "other-key",
            staleForCommands
        ))
        assertFalse(DeviceTrustPolicy.isTrustedTransportPeer(
            current,
            "unknown-device",
            "unknown-installation",
            "unknown-key",
            staleForCommands
        ))
        assertEquals(DeviceTrustFreshness.STALE, DeviceTrustPolicy.freshness(current, staleForCommands))
        assertFalse(DeviceTrustPolicy.isTrustedTransportPeer(
            current,
            replica.deviceId,
            replica.installationId,
            replica.keyFingerprint,
            40_000L + DeviceTrustPolicy.MAX_RELAY_ANCHOR_AGE_MILLIS + 1
        ))

        val revokedSnapshot = snapshot(
            entries = listOf(authority, replica.copy(status = "REVOKED", authorityEpoch = 6))
        )
        val revokedReceipt = receipt(revokedSnapshot, 50_000L)
        assertTrue(
            "A revoked terminal from the previous authority epoch must remain reachable for trust refresh.",
            DeviceTrustPolicy.isTrustedTransportPeer(
                revokedReceipt, replica.deviceId, replica.installationId,
                replica.keyFingerprint, 50_100L
            )
        )
        val staleApprovedSnapshot = snapshot(
            entries = listOf(authority, replica.copy(authorityEpoch = 6))
        )
        assertFalse(
            "An approved peer from an older authority epoch must not pass the transport pin.",
            DeviceTrustPolicy.isTrustedTransportPeer(
                receipt(staleApprovedSnapshot, 50_000L),
                replica.deviceId, replica.installationId, replica.keyFingerprint, 50_100L
            )
        )
        assertEquals(
            DeviceTrustDecision.DEVICE_REVOKED,
            DeviceTrustPolicy.authorizeHighRiskCommand(
                credential(), revokedReceipt, "merchant-0001", "store-000001",
                replica.deviceId, replica.installationId, "POS_REPLICA",
                replica.keyFingerprint, "SUBMIT_STOCK_COMMAND", 50_100L
            )
        )

        val suspendedSnapshot = snapshot(entries = listOf(authority, replica.copy(status = "SUSPENDED")))
        val suspendedReceipt = receipt(suspendedSnapshot, 60_000L)
        assertTrue(DeviceTrustPolicy.isTrustedTransportPeer(
            suspendedReceipt, replica.deviceId, replica.installationId,
            replica.keyFingerprint, 60_100L
        ))
        assertEquals(
            DeviceTrustDecision.DEVICE_SUSPENDED,
            DeviceTrustPolicy.authorizeHighRiskCommand(
                credential(), suspendedReceipt, "merchant-0001", "store-000001",
                replica.deviceId, replica.installationId, "POS_REPLICA",
                replica.keyFingerprint, "SUBMIT_STOCK_COMMAND", 60_100L
            )
        )
    }

}
