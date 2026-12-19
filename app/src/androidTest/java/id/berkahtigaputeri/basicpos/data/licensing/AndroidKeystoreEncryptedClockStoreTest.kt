package id.berkahtigaputeri.basicpos.data.licensing

import androidx.test.ext.junit.runners.AndroidJUnit4
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseClockStatus
import java.security.KeyStore
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidKeystoreEncryptedClockStoreTest {
    @Test
    fun freshInstallRequiresOnlineTimeAndSameBootRollbackLatchesPersistently() = runBlocking {
        val alias = uniqueAlias()
        val persistence = MemoryPersistence()
        val server = "2026-12-20T12:00:00Z"
        val serverMillis = Instant.parse(server).toEpochMilli()
        val runtime = MutableRuntime(serverMillis, 5_000L, 1)
        try {
            val first = store(persistence, alias, runtime)
            assertEquals(LicenseClockStatus.NEEDS_ONLINE_CHECK, first.checkLocal().status)
            assertEquals(LicenseClockStatus.SYNCHRONIZED, first.synchronizeOnline(server).status)
            assertNotNull(persistence.clockCiphertext)
            assertFalse(checkNotNull(persistence.clockCiphertext).contains("2026-12-20"))

            runtime.wall += 1_000L
            runtime.elapsed += 1_000L
            assertEquals(LicenseClockStatus.UNCHANGED, first.checkLocal().status)

            runtime.wall -= 25L * HOUR_MILLIS
            runtime.elapsed += 1_000L
            assertEquals(LicenseClockStatus.CLOCK_TAMPERED, first.checkLocal().status)

            val reopened = store(persistence, alias, runtime)
            assertEquals(LicenseClockStatus.CLOCK_TAMPERED, reopened.checkLocal().status)
        } finally {
            deleteKey(alias)
        }
    }

    @Test
    fun rebootRollbackOfTwoHoursPreservesWallClockFloorAndHighWater() = runBlocking {
        val alias = uniqueAlias()
        val persistence = MemoryPersistence()
        val server = "2026-12-20T12:00:00Z"
        val serverMillis = Instant.parse(server).toEpochMilli()
        val runtime = MutableRuntime(serverMillis, 10_000L, 100)
        try {
            val clock = store(persistence, alias, runtime)
            assertEquals(LicenseClockStatus.SYNCHRONIZED, clock.synchronizeOnline(server).status)
            runtime.boot = 101
            runtime.elapsed = 100L
            runtime.wall = serverMillis - 2L * HOUR_MILLIS
            val afterReboot = clock.checkLocal()
            assertEquals(LicenseClockStatus.UNCHANGED, afterReboot.status)
            assertEquals("2026-12-20", afterReboot.storedDateUtc)
        } finally {
            deleteKey(alias)
        }
    }

    @Test
    fun repeatedSmallRollbackAcrossBootsAccumulatesAndEventuallyLatches() = runBlocking {
        val alias = uniqueAlias()
        val persistence = MemoryPersistence()
        val server = "2026-12-20T12:00:00Z"
        val serverMillis = Instant.parse(server).toEpochMilli()
        val runtime = MutableRuntime(serverMillis, 10_000L, 100)
        try {
            val clock = store(persistence, alias, runtime)
            assertEquals(LicenseClockStatus.SYNCHRONIZED, clock.synchronizeOnline(server).status)

            runtime.boot = 101
            runtime.elapsed = 100L
            runtime.wall = serverMillis - 2L * HOUR_MILLIS
            assertEquals(LicenseClockStatus.UNCHANGED, clock.checkLocal().status)

            runtime.boot = 102
            runtime.elapsed = 50L
            runtime.wall = serverMillis - 23L * HOUR_MILLIS
            assertEquals(LicenseClockStatus.CLOCK_TAMPERED, clock.checkLocal().status)
        } finally {
            deleteKey(alias)
        }
    }

    @Test
    fun onlineSyncUsesUtcCalendarDateAndAllowsAdjacentDayBoundary() = runBlocking {
        val alias = uniqueAlias()
        val persistence = MemoryPersistence()
        val runtime = MutableRuntime(
            Instant.parse("2026-12-21T00:10:00Z").toEpochMilli(),
            3_000L,
            5
        )
        try {
            val clock = store(persistence, alias, runtime)
            val result = clock.synchronizeOnline("2026-12-20T23:50:00Z")
            assertEquals(LicenseClockStatus.SYNCHRONIZED, result.status)
            assertEquals("2026-12-21", result.effectiveTodayUtc)
        } finally {
            deleteKey(alias)
        }
    }

    @Test
    fun onlineSyncRequiresOwnerRecoveryWhenHighWaterIsExactlyOneDayAheadOfServer() = runBlocking {
        val alias = uniqueAlias()
        val persistence = MemoryPersistence()
        val runtime = MutableRuntime(
            Instant.parse("2026-12-21T00:10:00Z").toEpochMilli(),
            3_000L,
            5
        )
        try {
            val clock = store(persistence, alias, runtime)
            val firstSync = clock.synchronizeOnline("2026-12-20T23:50:00Z")
            assertEquals(LicenseClockStatus.SYNCHRONIZED, firstSync.status)
            assertEquals("2026-12-21", firstSync.storedDateUtc)

            val normalSync = clock.synchronizeOnline("2026-12-20T23:55:00Z")
            assertEquals(LicenseClockStatus.HIGH_WATER_CONFLICT, normalSync.status)
            assertEquals("2026-12-21", normalSync.storedDateUtc)
            assertFalse(normalSync.clockWriteReady)
            assertEquals(true, normalSync.clockTamperedLatched)

            val recovered = clock.acceptOwnerRecovery("2026-12-20T23:55:00Z")
            assertEquals(LicenseClockStatus.SYNCHRONIZED, recovered.status)
            assertEquals("2026-12-20", recovered.storedDateUtc)
            assertFalse(recovered.clockTamperedLatched)
        } finally {
            deleteKey(alias)
        }
    }

    @Test
    fun onlineSyncLatchesWhenDeviceUtcDateDiffersByMoreThanOneDay() = runBlocking {
        val alias = uniqueAlias()
        val persistence = MemoryPersistence()
        val runtime = MutableRuntime(
            Instant.parse("2026-12-22T11:59:00Z").toEpochMilli(),
            3_000L,
            5
        )
        try {
            val clock = store(persistence, alias, runtime)
            assertEquals(
                LicenseClockStatus.CLOCK_TAMPERED,
                clock.synchronizeOnline("2026-12-20T12:00:00Z").status
            )
        } finally {
            deleteKey(alias)
        }
    }

    @Test
    fun normalSyncCannotLowerHighWaterButOwnerRecoveryCanAfterOneTimeAuthorization() = runBlocking {
        val alias = uniqueAlias()
        val persistence = MemoryPersistence()
        val server = "2026-12-20T12:00:00Z"
        val serverMillis = Instant.parse(server).toEpochMilli()
        val runtime = MutableRuntime(serverMillis, 10_000L, 1)
        try {
            val clock = store(persistence, alias, runtime)
            assertEquals(LicenseClockStatus.SYNCHRONIZED, clock.synchronizeOnline(server).status)

            runtime.wall = Instant.parse("2026-12-23T12:00:00Z").toEpochMilli()
            runtime.elapsed += 3L * 24L * HOUR_MILLIS
            assertEquals(LicenseClockStatus.ADVANCED, clock.checkLocal().status)

            runtime.wall = serverMillis
            runtime.elapsed += 1_000L
            assertEquals(
                LicenseClockStatus.HIGH_WATER_CONFLICT,
                clock.synchronizeOnline(server).status
            )

            // Production invokes this only after Worker has consumed the one-time owner token.
            val recovered = clock.acceptOwnerRecovery(server)
            assertEquals(LicenseClockStatus.SYNCHRONIZED, recovered.status)
            assertEquals("2026-12-20", recovered.storedDateUtc)
            assertFalse(recovered.clockTamperedLatched)
        } finally {
            deleteKey(alias)
        }
    }

    @Test
    fun routineOfflineChecksThrottleDiskWritesToFifteenMinutes() = runBlocking {
        val alias = uniqueAlias()
        val persistence = MemoryPersistence()
        val server = "2026-12-20T12:00:00Z"
        val serverMillis = Instant.parse(server).toEpochMilli()
        val runtime = MutableRuntime(serverMillis, 10_000L, 1)
        try {
            val clock = store(persistence, alias, runtime)
            clock.synchronizeOnline(server)
            assertEquals(1, persistence.clockWrites)

            runtime.wall += 60_000L
            runtime.elapsed += 60_000L
            clock.checkLocal()
            assertEquals(1, persistence.clockWrites)

            runtime.wall += 16L * 60L * 1000L
            runtime.elapsed += 16L * 60L * 1000L
            clock.checkLocal()
            assertEquals(2, persistence.clockWrites)
        } finally {
            deleteKey(alias)
        }
    }

    private fun uniqueAlias() = "berkah_pos_license_clock_test_" + UUID.randomUUID()

    private fun deleteKey(alias: String) {
        KeyStore.getInstance("AndroidKeyStore").apply {
            load(null)
            deleteEntry(alias)
        }
    }

    private fun store(
        persistence: MemoryPersistence,
        alias: String,
        runtime: MutableRuntime
    ) = AndroidKeystoreEncryptedClockStore(persistence, alias, runtime = runtime)

    private class MutableRuntime(
        var wall: Long,
        var elapsed: Long,
        var boot: Int
    ) : LicenseClockRuntime {
        override fun wallClockMillis() = wall
        override fun elapsedRealtimeMillis() = elapsed
        override fun bootCount() = boot
    }

    private class MemoryPersistence : LicensePersistence {
        var license: String? = null
        var clockCiphertext: String? = null
        var clockWrites = 0

        override suspend fun readLicenseContent() = license
        override suspend fun writeLicenseContent(content: String) { license = content }
        override suspend fun readEncryptedClockState() = clockCiphertext
        override suspend fun writeEncryptedClockState(ciphertext: String) {
            clockCiphertext = ciphertext
            clockWrites += 1
        }
    }

    private companion object {
        const val HOUR_MILLIS = 60L * 60L * 1000L
    }
}
