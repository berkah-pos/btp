package id.berkahtigaputeri.basicpos.licensing

import id.berkahtigaputeri.basicpos.data.licensing.Ed25519LicenseSignatureVerifier
import id.berkahtigaputeri.basicpos.data.licensing.HwidProvider
import id.berkahtigaputeri.basicpos.data.licensing.HwidSource
import id.berkahtigaputeri.basicpos.data.licensing.LicenseBase64
import id.berkahtigaputeri.basicpos.data.licensing.LicenseClockStore
import id.berkahtigaputeri.basicpos.data.licensing.LicenseManager
import id.berkahtigaputeri.basicpos.data.licensing.LicensePersistence
import id.berkahtigaputeri.basicpos.domain.licensing.CanonicalLicensePayload
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseActivationOutcome
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseClockState
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseClockStatus
import id.berkahtigaputeri.basicpos.domain.licensing.LicensePayload
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseStatus
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseUtcDate
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class LicenseManagerTest {
    private lateinit var keyPair: KeyPair
    private lateinit var persistence: MemoryPersistence
    private lateinit var clock: MemoryClock
    private var today = "2026-12-17"
    private val deviceHwid = "8fa8081c0fd44e2cba88f1addae147a1f0498f814193cf9d64842dbf8dd1dece"

    @Before
    fun setUp() {
        keyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        persistence = MemoryPersistence()
        clock = MemoryClock()
    }

    @Test
    fun activatesSevenDayServerIssuedTrialAndAppliesExclusiveExpiryGraceAndLock() = runBlocking {
        val manager = manager()
        val trial = signedLicense(payload(exp = "2026-12-24", issued = "2026-12-17"))
        val activated = manager.activate(trial)
        assertEquals(LicenseActivationOutcome.ACTIVATED, activated.outcome)
        assertEquals(LicenseStatus.TRIAL_ACTIVE, activated.entitlement.status)
        assertEquals("2026-12-23", activated.entitlement.activeUntilUtc)
        assertEquals("2026-12-24", activated.entitlement.firstLockedDateUtc)

        today = "2026-12-24"
        assertEquals(LicenseStatus.EXPIRED_GRACE, manager.refresh().status)
        today = "2026-12-26"
        assertEquals(LicenseStatus.EXPIRED_GRACE, manager.refresh().status)
        today = "2026-12-27"
        assertEquals(LicenseStatus.EXPIRED, manager.refresh().status)
    }

    @Test
    fun detectsClockRollbackAndFailsClosed() = runBlocking {
        persistence.license = signedLicense(payload(exp = "2027-01-16", issued = "2026-12-17"))
        clock.storedDate = "2026-12-20"
        today = "2026-12-19"
        assertEquals(LicenseStatus.CLOCK_ROLLBACK, manager().refresh().status)
    }

    @Test
    fun preservesExistingLongerValidEntitlementWhenShorterLicenceIsImported() = runBlocking {
        val manager = manager()
        val longer = signedLicense(payload(exp = "2027-01-16", issued = "2026-12-17"))
        val shorter = signedLicense(payload(exp = "2026-12-24", issued = "2026-12-17"))
        manager.activate(longer)
        val result = manager.activate(shorter)
        assertEquals(LicenseActivationOutcome.EXISTING_ENTITLEMENT_PRESERVED, result.outcome)
        assertEquals("2027-01-16", result.entitlement.firstLockedDateUtc)
        assertEquals(longer, persistence.license)
    }

    @Test
    fun acceptsLaterValidRenewalAndPreservesExistingDataOnBadSignature() = runBlocking {
        val manager = manager()
        val initial = signedLicense(payload(exp = "2026-12-24", issued = "2026-12-17"))
        val renewal = signedLicense(payload(exp = "2027-01-16", issued = "2026-12-17"))
        manager.activate(initial)
        assertEquals(LicenseActivationOutcome.ACTIVATED, manager.activate(renewal).outcome)
        assertEquals(renewal, persistence.license)

        val beforeInvalidImport = persistence.license
        val corrupted = renewal.dropLast(1) + if (renewal.last() == 'A') "B" else "A"
        assertEquals(LicenseActivationOutcome.REJECTED, manager.activate(corrupted).outcome)
        assertEquals(beforeInvalidImport, persistence.license)
    }

    @Test
    fun rejectsWrongHwidWithoutReplacingSavedLicence() = runBlocking {
        val manager = manager()
        val initial = signedLicense(payload(exp = "2027-01-16", issued = "2026-12-17"))
        manager.activate(initial)
        val wrongDevice = payload(
            exp = "2027-02-15",
            issued = "2027-01-16",
            hwid = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        )
        val result = manager.activate(signedLicense(wrongDevice))
        assertEquals(LicenseActivationOutcome.REJECTED, result.outcome)
        assertEquals(initial, persistence.license)
        assertEquals(LicenseStatus.ACTIVE, result.entitlement.status)
    }

    @Test
    fun reloadReverifiesPersistedLicenceAgainstCurrentHwidAndDate() = runBlocking {
        persistence.license = signedLicense(payload(exp = "2027-01-16", issued = "2026-12-17"))
        assertEquals(LicenseStatus.ACTIVE, manager().refresh().status)
        assertEquals(LicenseStatus.ACTIVE, manager().refresh().status)
    }

    @Test
    fun treatsUnavailableClockStateAsLocked() = runBlocking {
        persistence.license = signedLicense(payload(exp = "2027-01-16", issued = "2026-12-17"))
        clock.unavailable = true
        assertEquals(LicenseStatus.CLOCK_STATE_UNAVAILABLE, manager().refresh().status)
    }

    private fun manager(): LicenseManager = LicenseManager(
        hwidProvider = HwidProvider(object : HwidSource {
            override fun androidId() = "1A2B"
            override fun model() = "  Pixel   8 "
            override fun manufacturer() = "Google"
        }),
        signatureVerifier = Ed25519LicenseSignatureVerifier(
            LicenseBase64.encodeStandard(keyPair.public.encoded)
        ),
        persistence = persistence,
        clockStore = clock,
        nowProvider = { LicenseUtcDate.parse(today)!!.time }
    )

    private fun payload(
        exp: String,
        issued: String,
        hwid: String = deviceHwid
    ) = LicensePayload(
        version = 1,
        email = "Buyer+Store@example.com",
        hwid = hwid,
        plan = "COMPLETE",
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
        return LicenseBase64.encodeStandard(bytes) + "." +
            LicenseBase64.encodeUrlNoPadding(signature)
    }

    private class MemoryPersistence : LicensePersistence {
        var license: String? = null
        var encryptedClock: String? = null
        override suspend fun readLicenseContent() = license
        override suspend fun writeLicenseContent(content: String) { license = content }
        override suspend fun readEncryptedClockState() = encryptedClock
        override suspend fun writeEncryptedClockState(ciphertext: String) { encryptedClock = ciphertext }
    }

    private class MemoryClock : LicenseClockStore {
        var storedDate: String? = null
        var unavailable = false

        override suspend fun checkAndAdvance(todayUtc: String): LicenseClockState {
            if (unavailable) {
                return LicenseClockState(LicenseClockStatus.UNAVAILABLE, message = "Keystore unavailable")
            }
            val previous = storedDate
            if (previous == null) {
                storedDate = todayUtc
                return LicenseClockState(LicenseClockStatus.INITIALIZED, storedDateUtc = todayUtc)
            }
            if (todayUtc < previous) {
                return LicenseClockState(
                    LicenseClockStatus.CLOCK_ROLLBACK,
                    storedDateUtc = previous,
                    message = "Clock moved backwards."
                )
            }
            if (todayUtc > previous) {
                storedDate = todayUtc
                return LicenseClockState(LicenseClockStatus.ADVANCED, storedDateUtc = todayUtc)
            }
            return LicenseClockState(LicenseClockStatus.UNCHANGED, storedDateUtc = previous)
        }
    }
}
