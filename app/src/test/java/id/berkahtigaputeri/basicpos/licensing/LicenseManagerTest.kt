package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.data.licensing.Ed25519LicenseSignatureVerifier
import id.berkahtigaputeri.basicpos.data.licensing.HwidProvider
import id.berkahtigaputeri.basicpos.data.licensing.HwidSource
import id.berkahtigaputeri.basicpos.data.licensing.LicenseBase64
import id.berkahtigaputeri.basicpos.data.licensing.LicenseClockStore
import id.berkahtigaputeri.basicpos.data.licensing.LicenseClockApi
import id.berkahtigaputeri.basicpos.data.licensing.LicenseClockApiResult
import id.berkahtigaputeri.basicpos.data.licensing.LicensePublicConfig
import id.berkahtigaputeri.basicpos.data.licensing.LicenseManager
import id.berkahtigaputeri.basicpos.data.licensing.LicensePersistence
import id.berkahtigaputeri.basicpos.domain.licensing.CanonicalLicensePayload
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseActivationOutcome
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseClockState
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseClockStatus
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseFeature
import id.berkahtigaputeri.basicpos.domain.licensing.LicensePayload
import id.berkahtigaputeri.basicpos.domain.licensing.LicensePersistenceSnapshot
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseState
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseUtcDate
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LicenseManagerTest {
    private lateinit var keyPair: KeyPair
    private lateinit var persistence: MemoryPersistence
    private lateinit var clock: MemoryClock
    private var today = "2026-12-17"

    private val androidId = "0123456789ABCDEF"
    private val model = " SM-A145F "
    private val manufacturer = "samsung"
    private val deviceHwid =
        "d8b954b894c5e2eae827a953c04f6a0d80b03e8ddc637512a15eb124263ca2c1"

    @Before
    fun setUp() {
        keyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        persistence = MemoryPersistence()
        clock = MemoryClock()
        today = "2026-12-17"
    }

    @Test
    fun activatesSevenDayTrialAndAppliesExclusiveExpiryGraceThenLocksWrites() = runBlocking {
        val manager = manager()
        val trial = signedLicense(payload("TRIAL", "2026-12-24", "2026-12-17"))
        val activated = manager.activate(trial)
        assertEquals(LicenseActivationOutcome.ACTIVATED, activated.outcome)
        assertEquals(LicenseState.TRIAL_ACTIVE, activated.entitlement.status)
        assertEquals("2026-12-23", activated.entitlement.activeUntilUtc)
        assertEquals("2026-12-24", activated.entitlement.firstLockedDateUtc)
        manager.requireAccess(LicenseFeature.CHECKOUT)

        today = "2026-12-24"
        assertEquals(LicenseState.EXPIRED_GRACE, manager.refresh().status)
        assertWriteDenied(manager)
        today = "2026-12-26"
        assertEquals(LicenseState.EXPIRED_GRACE, manager.refresh().status)
        today = "2026-12-27"
        assertEquals(LicenseState.EXPIRED, manager.refresh().status)
    }

    @Test
    fun detectsClockRollbackAndFailsClosed() = runBlocking {
        persistence.snapshot = LicensePersistenceSnapshot(
            currentLicenseContent = signedLicense(payload("MONTHLY", "2027-01-16", "2026-12-17"))
        )
        clock.storedDate = "2026-12-20"
        today = "2026-12-19"
        assertEquals(LicenseState.CLOCK_TAMPERED, manager().refresh().status)
    }

    @Test
    fun preservesLongerCurrentLicenseWhenShorterValidLicenseIsImported() = runBlocking {
        val manager = manager()
        val longer = signedLicense(payload("MONTHLY", "2027-01-16", "2026-12-17"))
        val shorter = signedLicense(payload("TRIAL", "2026-12-24", "2026-12-17"))
        manager.activate(longer)
        val result = manager.activate(shorter)
        assertEquals(LicenseActivationOutcome.EXISTING_ENTITLEMENT_PRESERVED, result.outcome)
        assertEquals("2027-01-16", result.entitlement.firstLockedDateUtc)
        assertEquals(longer, persistence.snapshot.currentLicenseContent)
        assertEquals(shorter, persistence.snapshot.archivedLicenses.single().content)
    }

    @Test
    fun rejectsEqualExpiryDowngradeByArchivingOnlyTheIncomingLicense() = runBlocking {
        val manager = manager()
        val current = signedLicense(payload("MONTHLY", "2027-01-16", "2026-12-17"))
        val equalExpiry = signedLicense(payload("MONTHLY", "2027-01-16", "2026-12-18"))
        manager.activate(current)
        val result = manager.activate(equalExpiry)
        assertEquals(LicenseActivationOutcome.EXISTING_ENTITLEMENT_PRESERVED, result.outcome)
        assertEquals(current, persistence.snapshot.currentLicenseContent)
        assertEquals(equalExpiry, persistence.snapshot.archivedLicenses.single().content)
    }

    @Test
    fun acceptsLaterValidRenewalAndPreservesExistingDataOnBadSignature() = runBlocking {
        val manager = manager()
        val initial = signedLicense(payload("TRIAL", "2026-12-24", "2026-12-17"))
        val renewal = signedLicense(payload("MONTHLY", "2027-01-16", "2026-12-17"))
        manager.activate(initial)
        assertEquals(LicenseActivationOutcome.ACTIVATED, manager.activate(renewal).outcome)
        assertEquals(renewal, persistence.snapshot.currentLicenseContent)
        assertEquals(initial, persistence.snapshot.archivedLicenses.single().content)

        val beforeInvalidImport = persistence.snapshot
        val corrupted = renewal.dropLast(1) + if (renewal.last() == 'A') "B" else "A"
        assertEquals(LicenseActivationOutcome.REJECTED, manager.activate(corrupted).outcome)
        assertEquals(beforeInvalidImport, persistence.snapshot)
    }

    @Test
    fun rejectsWrongHwidWithoutReplacingSavedLicense() = runBlocking {
        val manager = manager()
        val initial = signedLicense(payload("MONTHLY", "2027-01-16", "2026-12-17"))
        manager.activate(initial)
        val wrongDevice = payload(
            "ANNUAL",
            "2027-12-17",
            "2026-12-17",
            hwid = "b".repeat(64)
        )
        val result = manager.activate(signedLicense(wrongDevice))
        assertEquals(LicenseActivationOutcome.REJECTED, result.outcome)
        assertEquals(initial, persistence.snapshot.currentLicenseContent)
        assertEquals(LicenseState.ACTIVE, result.entitlement.status)
    }

    @Test
    fun reloadReverifiesPersistedLicenseAgainstCurrentHwidAndDate() = runBlocking {
        persistence.snapshot = LicensePersistenceSnapshot(
            currentLicenseContent = signedLicense(payload("MONTHLY", "2027-01-16", "2026-12-17"))
        )
        assertEquals(LicenseState.ACTIVE, manager().refresh().status)
        assertEquals(LicenseState.ACTIVE, manager().refresh().status)
    }

    @Test
    fun validExpiredLicenseWithoutCurrentIsArchivedAndNeverBecomesCurrent() = runBlocking {
        today = "2026-12-27"
        val expired = signedLicense(payload("TRIAL", "2026-12-24", "2026-12-17"))
        val result = manager().activate(expired)
        assertEquals(LicenseActivationOutcome.ARCHIVED_EXPIRED, result.outcome)
        assertEquals(null, persistence.snapshot.currentLicenseContent)
        assertEquals(LicenseState.EXPIRED, persistence.snapshot.archivedLicenses.single().status)
        assertEquals(LicenseState.NOT_FOUND, result.entitlement.status)
    }

    @Test
    fun expiredGraceImportDoesNotReplaceActiveCurrentLicense() = runBlocking {
        val manager = manager()
        val current = signedLicense(payload("MONTHLY", "2027-01-16", "2026-12-17"))
        manager.activate(current)
        today = "2026-12-24"
        val graceImport = signedLicense(payload("TRIAL", "2026-12-24", "2026-12-17"))
        val result = manager.activate(graceImport)
        assertEquals(LicenseActivationOutcome.ARCHIVED_EXPIRED, result.outcome)
        assertEquals(current, persistence.snapshot.currentLicenseContent)
        assertEquals(LicenseState.EXPIRED, persistence.snapshot.archivedLicenses.single().status)
    }

    @Test
    fun validExpiredImportDoesNotReplaceCurrentActiveLicense() = runBlocking {
        val manager = manager()
        val current = signedLicense(payload("MONTHLY", "2027-01-16", "2026-12-17"))
        manager.activate(current)
        today = "2026-12-27"
        val expired = signedLicense(payload("TRIAL", "2026-12-24", "2026-12-17"))
        val result = manager.activate(expired)
        assertEquals(LicenseActivationOutcome.ARCHIVED_EXPIRED, result.outcome)
        assertEquals(current, persistence.snapshot.currentLicenseContent)
        assertEquals(LicenseState.EXPIRED, persistence.snapshot.archivedLicenses.single().status)
        assertEquals(LicenseState.ACTIVE, result.entitlement.status)
    }

    @Test
    fun newInstallationRequiresTrustedOnlineTimeBeforeWrites() = runBlocking {
        clock.requireOnline = true
        persistence.snapshot = LicensePersistenceSnapshot(
            currentLicenseContent = signedLicense(payload("MONTHLY", "2027-01-16", "2026-12-17"))
        )
        val entitlement = manager().refresh()
        assertEquals(LicenseState.ACTIVE, entitlement.status)
        assertFalse(entitlement.clockWriteReady)
    }

    @Test
    fun unavailableClockFailsClosed() = runBlocking {
        persistence.snapshot = LicensePersistenceSnapshot(
            currentLicenseContent = signedLicense(payload("MONTHLY", "2027-01-16", "2026-12-17"))
        )
        clock.unavailable = true
        val entitlement = manager().refresh()
        assertEquals(LicenseState.INVALID, entitlement.status)
        assertFalse(entitlement.clockWriteReady)
    }

    @Test
    fun licenseImportedBeforeFirstTrustedSyncMovesToExpiredArchiveAfterOnlineCheck() = runBlocking {
        // The device date is beyond exp, but no trusted clock exists after clear data.
        today = "2026-12-27"
        clock.requireOnline = true
        val expired = signedLicense(payload("TRIAL", "2026-12-24", "2026-12-17"))
        val api = MemoryClockApi(
            available = false,
            serverTimeUtc = "2026-12-27T12:00:00Z"
        )
        val manager = manager(api)

        val imported = manager.activate(expired)
        assertEquals(LicenseActivationOutcome.ACTIVATED, imported.outcome)
        // Without trusted time the device date must not be used to conclude expiry.
        assertEquals(LicenseState.ACTIVE, imported.entitlement.status)
        assertEquals(expired, persistence.snapshot.currentLicenseContent)
        assertTrue(persistence.snapshot.archivedLicenses.isEmpty())
        assertFalse(imported.entitlement.clockWriteReady)
        assertWriteDenied(manager)

        // The first successful server-time check can now prove that the signed licence expired.
        api.available = true
        val refreshed = manager.refresh()

        assertEquals(LicenseState.EXPIRED, refreshed.status)
        assertTrue(refreshed.clockWriteReady)
        assertEquals(expired, persistence.snapshot.currentLicenseContent)
        assertTrue(persistence.snapshot.archivedLicenses.isEmpty())
        // The current entitlement remains inspectable as EXPIRED, but its write gate stays closed.
        assertWriteDenied(manager)
    }

    private suspend fun assertWriteDenied(manager: LicenseManager) {
        var denied = false
        try {
            manager.requireAccess(LicenseFeature.CHECKOUT)
        } catch (_: IllegalStateException) {
            denied = true
        }
        assertTrue("Write gate must deny access", denied)
    }

    private fun manager(clockApi: LicenseClockApi? = null): LicenseManager = LicenseManager(
        hwidProvider = HwidProvider(object : HwidSource {
            override fun androidId() = androidId
            override fun model() = model
            override fun manufacturer() = manufacturer
        }),
        signatureVerifier = Ed25519LicenseSignatureVerifier(
            LicenseBase64.encodeStandard(keyPair.public.encoded)
        ),
        persistence = persistence,
        clockStore = clock,
        nowProvider = { LicenseUtcDate.parse(today)!!.time },
        clockApi = clockApi
    )

    private fun payload(
        plan: String,
        exp: String,
        issued: String,
        hwid: String = deviceHwid
    ) = LicensePayload(
        version = 1,
        email = "buyer+store@example.com",
        hwid = hwid,
        plan = plan,
        modules = listOf("COMPLETE"),
        exp = exp,
        issued = issued
    )

    private fun signedLicense(payload: LicensePayload): String {
        val bytes = CanonicalLicensePayload.serialize(payload)
        val signature = Signature.getInstance("Ed25519").run {
            initSign(keyPair.private)
            update(bytes)
            sign()
        }
        return LicenseBase64.encodeUrlNoPadding(bytes) + "." +
            LicenseBase64.encodeUrlNoPadding(signature)
    }

    private class MemoryPersistence : LicensePersistence {
        var snapshot = LicensePersistenceSnapshot()
        var encryptedClock: String? = null

        override suspend fun readLicenseContent() = snapshot.currentLicenseContent
        override suspend fun writeLicenseContent(content: String) {
            snapshot = snapshot.copy(currentLicenseContent = content.takeIf(String::isNotEmpty))
        }
        override suspend fun readEncryptedClockState() = encryptedClock
        override suspend fun writeEncryptedClockState(ciphertext: String) {
            encryptedClock = ciphertext
        }
        override suspend fun readSnapshot() = snapshot
        override suspend fun writeSnapshot(snapshot: LicensePersistenceSnapshot) {
            this.snapshot = snapshot
        }
    }

    private class MemoryClock : LicenseClockStore {
        var storedDate: String? = null
        var unavailable = false
        var requireOnline = false

        override suspend fun synchronizeOnline(serverTimeUtc: String): LicenseClockState {
            val serverDate = serverTimeUtc.substringBefore('T')
            require(LicenseUtcDate.isValid(serverDate))
            storedDate = serverDate
            requireOnline = false
            return LicenseClockState(
                LicenseClockStatus.SYNCHRONIZED,
                storedDateUtc = serverDate,
                effectiveTodayUtc = serverDate,
                clockWriteReady = true
            )
        }

        override suspend fun checkAndAdvance(todayUtc: String): LicenseClockState {
            if (unavailable) {
                return LicenseClockState(
                    LicenseClockStatus.UNAVAILABLE,
                    message = "Keystore unavailable",
                    clockWriteReady = false
                )
            }
            if (requireOnline) {
                return LicenseClockState(
                    LicenseClockStatus.NEEDS_ONLINE_CHECK,
                    storedDateUtc = storedDate,
                    effectiveTodayUtc = storedDate,
                    message = "First online sync required",
                    clockWriteReady = false
                )
            }
            val previous = storedDate
            if (previous == null) {
                storedDate = todayUtc
                return LicenseClockState(
                    LicenseClockStatus.INITIALIZED,
                    storedDateUtc = todayUtc,
                    effectiveTodayUtc = todayUtc,
                    clockWriteReady = true
                )
            }
            if (todayUtc < previous) {
                return LicenseClockState(
                    LicenseClockStatus.CLOCK_ROLLBACK,
                    storedDateUtc = previous,
                    effectiveTodayUtc = previous,
                    message = "Clock moved backwards.",
                    clockWriteReady = false,
                    clockTamperedLatched = true
                )
            }
            if (todayUtc > previous) storedDate = todayUtc
            return LicenseClockState(
                if (todayUtc > previous) LicenseClockStatus.ADVANCED else LicenseClockStatus.UNCHANGED,
                storedDateUtc = storedDate,
                effectiveTodayUtc = storedDate,
                clockWriteReady = true
            )
        }
    }

    private class MemoryClockApi(
        var available: Boolean,
        private val serverTimeUtc: String
    ) : LicenseClockApi {
        override suspend fun fetchConfig(): LicenseClockApiResult =
            if (available) {
                LicenseClockApiResult(
                    config = LicensePublicConfig(serverTimeUtc, graceDays = 3),
                    serverTimeUtc = serverTimeUtc
                )
            } else {
                LicenseClockApiResult(errorCode = "OFFLINE", message = "Network unavailable")
            }

        override suspend fun redeemClockRecovery(
            token: String,
            email: String,
            hwid: String
        ): LicenseClockApiResult = LicenseClockApiResult(serverTimeUtc = serverTimeUtc)
    }
}
