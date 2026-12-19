package id.berkahtigaputeri.basicpos.data.licensing

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseClockState
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseClockStatus
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseUtcDate
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

interface LicenseClockStore {
    suspend fun checkAndAdvance(todayUtc: String): LicenseClockState

    suspend fun checkLocal(todayUtc: String? = null): LicenseClockState =
        checkAndAdvance(todayUtc ?: LicenseUtcDate.todayUtc(System.currentTimeMillis()))

    suspend fun synchronizeOnline(serverTimeUtc: String): LicenseClockState = checkLocal()

    /** Owner-only reset; LicenseManager calls this only after a successful one-time Worker redeem. */
    suspend fun acceptOwnerRecovery(serverTimeUtc: String): LicenseClockState = synchronizeOnline(serverTimeUtc)

    suspend fun latchTampered(message: String): LicenseClockState =
        LicenseClockState(
            LicenseClockStatus.CLOCK_TAMPERED,
            message = message,
            clockWriteReady = false,
            clockTamperedLatched = true
        )
}

interface LicenseClockRuntime {
    fun wallClockMillis(): Long
    fun elapsedRealtimeMillis(): Long
    fun bootCount(): Int?
}

private class AndroidLicenseClockRuntime(
    private val context: Context?
) : LicenseClockRuntime {
    override fun wallClockMillis(): Long = System.currentTimeMillis()
    override fun elapsedRealtimeMillis(): Long = SystemClock.elapsedRealtime()
    override fun bootCount(): Int? = try {
        context?.let {
            Settings.Global.getInt(it.contentResolver, Settings.Global.BOOT_COUNT)
        }?.takeIf { it >= 0 }
    } catch (_: Exception) {
        null
    }
}

class AndroidKeystoreEncryptedClockStore(
    private val persistence: LicensePersistence,
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
    context: Context? = null,
    private val runtime: LicenseClockRuntime = AndroidLicenseClockRuntime(context)
) : LicenseClockStore {
    private val mutex = Mutex()
    private var cachedSnapshot: ClockSnapshot? = null
    private var dirty = false

    override suspend fun checkAndAdvance(todayUtc: String): LicenseClockState = checkLocal(todayUtc)

    override suspend fun checkLocal(todayUtc: String?): LicenseClockState = mutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                val snapshot = loadSnapshot()
                    ?: return@withContext needsOnline(null, "Pemeriksaan waktu server pertama diperlukan.")
                if (snapshot.clockTamperedLatched) {
                    return@withContext tampered(snapshot, "CLOCK_TAMPERED tersimpan dan menunggu pemeriksaan online.")
                }
                if (snapshot.lastServerTimeUtc.isNullOrBlank() ||
                    snapshot.lastWallClockMillis == null ||
                    snapshot.lastCheckElapsedRealtime == null
                ) {
                    return@withContext needsOnline(snapshot.maxDateEverSeen, "Belum ada anchor waktu server yang tervalidasi.")
                }

                val nowWall = runtime.wallClockMillis()
                val nowElapsed = runtime.elapsedRealtimeMillis()
                val boot = runtime.bootCount()
                val today = LicenseUtcDate.todayUtc(nowWall)
                val priorElapsed = snapshot.lastCheckElapsedRealtime
                val priorWall = snapshot.lastWallClockMillis
                val sameBoot = nowElapsed >= priorElapsed &&
                    (boot == null || snapshot.lastBootCount == null || boot == snapshot.lastBootCount)

                val next: ClockSnapshot
                val rebooted: Boolean
                if (sameBoot) {
                    val expectedWall = priorWall + (nowElapsed - priorElapsed)
                    if (absDifference(nowWall, expectedWall) > MAX_CLOCK_SKEW_MILLIS) {
                        val latched = snapshot.copy(clockTamperedLatched = true)
                        persist(latched, nowElapsed, force = true)
                        return@withContext tampered(latched, "Perubahan wall-clock lebih dari 24 jam pada boot yang sama terdeteksi.")
                    }
                    rebooted = false
                    next = snapshot.copy(
                        maxDateEverSeen = maxDate(snapshot.maxDateEverSeen, today),
                        lastCheckElapsedRealtime = nowElapsed,
                        lastWallClockMillis = nowWall,
                        lastBootCount = boot ?: snapshot.lastBootCount
                    )
                } else {
                    val rollbackThisBoot = (priorWall - nowWall).coerceAtLeast(0L)
                    val rollbackDebt = saturatingAdd(snapshot.rollbackDebtMillis, rollbackThisBoot)
                    val rollbackOverDay = rollbackThisBoot > MAX_CLOCK_SKEW_MILLIS
                    val belowHighWater = snapshot.maxDateEverSeen?.let { high ->
                        today < (LicenseUtcDate.minusDays(high, 1) ?: high)
                    } ?: false
                    if (rollbackOverDay || belowHighWater || rollbackDebt > MAX_CLOCK_SKEW_MILLIS) {
                        val latched = snapshot.copy(
                            clockTamperedLatched = true,
                            rollbackDebtMillis = rollbackDebt
                        )
                        persist(latched, nowElapsed, force = true)
                        return@withContext tampered(
                            latched,
                            "Rollback jam setelah reboot melewati toleransi kumulatif atau high-water mark."
                        )
                    }
                    rebooted = true
                    next = snapshot.copy(
                        maxDateEverSeen = maxDate(snapshot.maxDateEverSeen, today),
                        lastCheckElapsedRealtime = nowElapsed,
                        // Keep the trusted wall-clock floor and accumulate rollback across boots.
                        lastWallClockMillis = maxOf(priorWall, nowWall),
                        lastBootCount = boot ?: snapshot.lastBootCount,
                        rollbackDebtMillis = rollbackDebt
                    )
                }

                val advanced = next.maxDateEverSeen != snapshot.maxDateEverSeen
                persist(next, nowElapsed, force = rebooted || advanced)
                LicenseClockState(
                    status = if (advanced) LicenseClockStatus.ADVANCED else LicenseClockStatus.UNCHANGED,
                    storedDateUtc = next.maxDateEverSeen,
                    effectiveTodayUtc = maxDate(next.maxDateEverSeen, today),
                    clockWriteReady = true
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                LicenseClockState(
                    LicenseClockStatus.UNAVAILABLE,
                    message = error.message ?: "Status waktu terenkripsi tidak dapat diverifikasi.",
                    clockWriteReady = false
                )
            }
        }
    }

    override suspend fun synchronizeOnline(serverTimeUtc: String): LicenseClockState = mutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                val serverMillis = parseServerTime(serverTimeUtc)
                    ?: return@withContext LicenseClockState(
                        LicenseClockStatus.UNAVAILABLE,
                        message = "server_time_utc bukan ISO-8601 UTC yang valid.",
                        clockWriteReady = false
                    )
                val serverDate = LicenseUtcDate.todayUtc(serverMillis)
                val nowWall = runtime.wallClockMillis()
                val nowElapsed = runtime.elapsedRealtimeMillis()
                val boot = runtime.bootCount()
                val current = loadSnapshot() ?: ClockSnapshot()
                val todayDevice = LicenseUtcDate.todayUtc(nowWall)
                val priorElapsed = current.lastCheckElapsedRealtime
                val priorWall = current.lastWallClockMillis
                val sameBoot = priorElapsed != null && priorWall != null &&
                    nowElapsed >= priorElapsed &&
                    (boot == null || current.lastBootCount == null || boot == current.lastBootCount)
                val monotonicSkewed = if (sameBoot) {
                    val expectedWall = priorWall!! + (nowElapsed - priorElapsed!!)
                    absDifference(nowWall, expectedWall) > MAX_CLOCK_SKEW_MILLIS
                } else {
                    false
                }
                val calendarDifference = LicenseUtcDate.daysBetween(serverDate, todayDevice)
                val calendarSkewed = calendarDifference == null || abs(calendarDifference) > 1L
                val highWaterConflict = current.maxDateEverSeen?.let { high ->
                    high > (LicenseUtcDate.plusDays(serverDate, 1) ?: serverDate)
                } ?: false
                val suspiciousClock = monotonicSkewed || calendarSkewed || highWaterConflict
                // A suspicious device date must never raise the trusted high-water mark.
                val candidateDate = if (suspiciousClock) serverDate else maxDate(serverDate, todayDevice)
                val serverMax = maxDate(current.maxDateEverSeen, candidateDate)

                if (suspiciousClock) {
                    val latched = current.copy(
                        maxDateEverSeen = serverMax,
                        clockTamperedLatched = true,
                        lastServerTimeUtc = serverTimeUtc
                    )
                    persist(latched, nowElapsed, force = true)
                    return@withContext LicenseClockState(
                        status = if (highWaterConflict) LicenseClockStatus.HIGH_WATER_CONFLICT
                        else LicenseClockStatus.CLOCK_TAMPERED,
                        storedDateUtc = serverMax,
                        effectiveTodayUtc = serverMax,
                        message = when {
                            highWaterConflict ->
                                "High-water mark lebih maju dari waktu server lebih dari satu hari; perlu penanganan owner/support."
                            monotonicSkewed ->
                                "Pemeriksaan monotonik mendeteksi perubahan wall-clock lebih dari 24 jam."
                            else ->
                                "Tanggal kalender UTC perangkat berbeda lebih dari satu hari dari waktu server. Perbaiki jam perangkat."
                        },
                        clockWriteReady = false,
                        clockTamperedLatched = true
                    )
                }

                val synchronized = current.copy(
                    maxDateEverSeen = serverMax,
                    clockTamperedLatched = false,
                    lastServerTimeUtc = serverTimeUtc,
                    lastCheckElapsedRealtime = nowElapsed,
                    lastWallClockMillis = nowWall,
                    lastBootCount = boot,
                    rollbackDebtMillis = 0L
                )
                persist(synchronized, nowElapsed, force = true)
                LicenseClockState(
                    status = LicenseClockStatus.SYNCHRONIZED,
                    storedDateUtc = serverMax,
                    effectiveTodayUtc = serverMax,
                    message = "Waktu server berhasil diverifikasi.",
                    clockWriteReady = true,
                    clockTamperedLatched = false
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                LicenseClockState(
                    LicenseClockStatus.UNAVAILABLE,
                    message = error.message ?: "Sinkronisasi waktu server gagal.",
                    clockWriteReady = false
                )
            }
        }
    }

    /**
     * Owner-authorized recovery. It may lower HWM only after the caller has received
     * a success response for a one-time recovery token already consumed by the Worker.
     */
    override suspend fun acceptOwnerRecovery(serverTimeUtc: String): LicenseClockState = mutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                val serverMillis = parseServerTime(serverTimeUtc)
                    ?: return@withContext LicenseClockState(
                        LicenseClockStatus.UNAVAILABLE,
                        message = "server_time_utc bukan ISO-8601 UTC yang valid.",
                        clockWriteReady = false
                    )
                val serverDate = LicenseUtcDate.todayUtc(serverMillis)
                val nowWall = runtime.wallClockMillis()
                val nowElapsed = runtime.elapsedRealtimeMillis()
                val boot = runtime.bootCount()
                val deviceDate = LicenseUtcDate.todayUtc(nowWall)
                val difference = LicenseUtcDate.daysBetween(serverDate, deviceDate)
                if (difference == null || abs(difference) > 1L) {
                    val current = loadSnapshot() ?: ClockSnapshot()
                    val latched = current.copy(
                        clockTamperedLatched = true,
                        lastServerTimeUtc = serverTimeUtc
                    )
                    persist(latched, nowElapsed, force = true)
                    return@withContext LicenseClockState(
                        status = LicenseClockStatus.CLOCK_TAMPERED,
                        storedDateUtc = current.maxDateEverSeen,
                        effectiveTodayUtc = current.maxDateEverSeen,
                        message = "Perbaiki tanggal perangkat agar selisihnya tidak lebih dari satu hari dari waktu server sebelum menyelesaikan pemulihan owner.",
                        clockWriteReady = false,
                        clockTamperedLatched = true
                    )
                }
                val recovered = ClockSnapshot(
                    maxDateEverSeen = serverDate,
                    clockTamperedLatched = false,
                    lastServerTimeUtc = serverTimeUtc,
                    lastCheckElapsedRealtime = nowElapsed,
                    lastWallClockMillis = nowWall,
                    lastBootCount = boot,
                    rollbackDebtMillis = 0L
                )
                persist(recovered, nowElapsed, force = true)
                LicenseClockState(
                    status = LicenseClockStatus.SYNCHRONIZED,
                    storedDateUtc = serverDate,
                    effectiveTodayUtc = serverDate,
                    message = "Token pemulihan owner terverifikasi; high-water mark diselaraskan ke waktu server.",
                    clockWriteReady = true,
                    clockTamperedLatched = false
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                LicenseClockState(
                    LicenseClockStatus.UNAVAILABLE,
                    message = error.message ?: "Pemulihan jam oleh owner gagal.",
                    clockWriteReady = false
                )
            }
        }
    }

    override suspend fun latchTampered(message: String): LicenseClockState = mutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                val current = loadSnapshot() ?: ClockSnapshot()
                val next = current.copy(clockTamperedLatched = true)
                persist(next, runtime.elapsedRealtimeMillis(), force = true)
                tampered(next, message)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                LicenseClockState(
                    LicenseClockStatus.UNAVAILABLE,
                    message = error.message ?: message,
                    clockWriteReady = false,
                    clockTamperedLatched = true
                )
            }
        }
    }

    private suspend fun loadSnapshot(): ClockSnapshot? {
        cachedSnapshot?.let { return it }
        val currentCiphertext = persistence.readEncryptedClockState()
        if (!currentCiphertext.isNullOrBlank()) {
            val decoded = decrypt(currentCiphertext, getOrCreateKey(createIfMissing = false), AAD_V2)
            val parsed = ClockSnapshot.decode(decoded)
                ?: throw IllegalStateException("State anti-jam tersimpan tidak valid.")
            cachedSnapshot = parsed
            return parsed
        }

        val legacyCiphertext = persistence.readLegacyEncryptedClockState()
        if (legacyCiphertext.isNullOrBlank()) return null
        val legacyDate = decrypt(legacyCiphertext, getOrCreateKey(createIfMissing = false), AAD_V1)
        require(LicenseUtcDate.isValid(legacyDate)) { "High-water mark lama tidak valid." }
        return ClockSnapshot(maxDateEverSeen = legacyDate).also {
            cachedSnapshot = it
            dirty = true
        }
    }

    private suspend fun persist(snapshot: ClockSnapshot, nowElapsed: Long, force: Boolean) {
        val changed = cachedSnapshot != snapshot
        val lastDisk = snapshot.lastDiskWriteElapsedRealtime
        val due = lastDisk == null || nowElapsed < lastDisk ||
            nowElapsed - lastDisk >= DISK_WRITE_INTERVAL_MILLIS
        val mustWrite = force || (changed || dirty) && due
        if (mustWrite) {
            val persisted = snapshot.copy(lastDiskWriteElapsedRealtime = nowElapsed)
            val key = getOrCreateKey(createIfMissing = true)
                ?: throw IllegalStateException("Android Keystore tidak menyediakan kunci enkripsi waktu.")
            persistence.writeEncryptedClockState(encrypt(persisted.encode(), key, AAD_V2))
            persistence.clearLegacyEncryptedClockState()
            cachedSnapshot = persisted
            dirty = false
        } else {
            cachedSnapshot = snapshot
            dirty = dirty || changed
        }
    }

    private fun getOrCreateKey(createIfMissing: Boolean): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing
        if (!createIfMissing) return null
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(value: String, key: SecretKey, aad: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(aad)
        val encrypted = cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String, key: SecretKey?, aad: ByteArray): String {
        require(key != null) { "Kunci Android Keystore tidak tersedia untuk state waktu tersimpan." }
        val envelope = Base64.decode(encoded, Base64.NO_WRAP)
        require(envelope.size >= IV_BYTES + TAG_BYTES) { "Data waktu terenkripsi terpotong." }
        val iv = envelope.copyOfRange(0, IV_BYTES)
        val ciphertext = envelope.copyOfRange(IV_BYTES, envelope.size)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(aad)
            val plaintext = cipher.doFinal(ciphertext)
            return try {
                String(plaintext, StandardCharsets.UTF_8)
            } finally {
                plaintext.fill(0)
            }
        } finally {
            iv.fill(0)
            ciphertext.fill(0)
            envelope.fill(0)
        }
    }

    private fun parseServerTime(value: String): Long? {
        if (!value.matches(Regex("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d{1,9})?Z$"))) return null
        val normalized = value.replace(Regex("\\.(\\d{1,3})\\d*Z$")) { match ->
            "." + match.groupValues[1].padEnd(3, '0') + "Z"
        }.let { if ('.' in it) it else it.replace("Z", ".000Z") }
        val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT).apply {
            isLenient = false
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val position = ParsePosition(0)
        val parsed = parser.parse(normalized, position) ?: return null
        return parsed.time.takeIf { position.index == normalized.length }
    }

    private fun needsOnline(date: String?, message: String) = LicenseClockState(
        status = LicenseClockStatus.NEEDS_ONLINE_CHECK,
        storedDateUtc = date,
        effectiveTodayUtc = date,
        message = message,
        clockWriteReady = false
    )

    private fun tampered(snapshot: ClockSnapshot, message: String) = LicenseClockState(
        status = LicenseClockStatus.CLOCK_TAMPERED,
        storedDateUtc = snapshot.maxDateEverSeen,
        effectiveTodayUtc = snapshot.maxDateEverSeen,
        message = message,
        clockWriteReady = false,
        clockTamperedLatched = true
    )

    private fun maxDate(left: String?, right: String?): String? = when {
        left == null -> right
        right == null -> left
        left >= right -> left
        else -> right
    }

    private fun absDifference(left: Long, right: Long): Long =
        if (left >= right) left - right else right - left

    private fun saturatingAdd(left: Long, right: Long): Long =
        if (Long.MAX_VALUE - left < right) Long.MAX_VALUE else left + right

    private data class ClockSnapshot(
        val maxDateEverSeen: String? = null,
        val clockTamperedLatched: Boolean = false,
        val lastServerTimeUtc: String? = null,
        val lastCheckElapsedRealtime: Long? = null,
        val lastWallClockMillis: Long? = null,
        val lastBootCount: Int? = null,
        val lastDiskWriteElapsedRealtime: Long? = null,
        val rollbackDebtMillis: Long = 0L
    ) {
        fun encode(): String = listOf(
            "clock-v2",
            maxDateEverSeen ?: "-",
            if (clockTamperedLatched) "1" else "0",
            lastServerTimeUtc ?: "-",
            lastCheckElapsedRealtime?.toString() ?: "-",
            lastWallClockMillis?.toString() ?: "-",
            lastBootCount?.toString() ?: "-",
            lastDiskWriteElapsedRealtime?.toString() ?: "-",
            rollbackDebtMillis.toString()
        ).joinToString("|")

        companion object {
            fun decode(value: String): ClockSnapshot? {
                val fields = value.split('|')
                if (fields.size !in 8..9 || fields[0] != "clock-v2") return null
                val max = fields[1].takeIf { it != "-" }
                val latched = when (fields[2]) {
                    "0" -> false
                    "1" -> true
                    else -> return null
                }
                val server = fields[3].takeIf { it != "-" }
                val elapsed = fields[4].takeIf { it != "-" }?.toLongOrNull()
                    ?: if (fields[4] == "-") null else return null
                val wall = fields[5].takeIf { it != "-" }?.toLongOrNull()
                    ?: if (fields[5] == "-") null else return null
                val boot = fields[6].takeIf { it != "-" }?.toIntOrNull()
                    ?: if (fields[6] == "-") null else return null
                val disk = fields[7].takeIf { it != "-" }?.toLongOrNull()
                    ?: if (fields[7] == "-") null else return null
                val rollbackDebt = if (fields.size == 9) fields[8].toLongOrNull() ?: return null else 0L
                if (rollbackDebt < 0L || max != null && !LicenseUtcDate.isValid(max)) return null
                return ClockSnapshot(max, latched, server, elapsed, wall, boot, disk, rollbackDebt)
            }
        }
    }

    private companion object {
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val DEFAULT_KEY_ALIAS = "berkah_pos_license_clock_v1"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val TAG_BYTES = TAG_BITS / 8
        const val MAX_CLOCK_SKEW_MILLIS = 24L * 60L * 60L * 1000L
        const val DISK_WRITE_INTERVAL_MILLIS = 15L * 60L * 1000L
        val AAD_V1 = "BERKAH-POS-LICENSE-CLOCK-V1".toByteArray(StandardCharsets.UTF_8)
        val AAD_V2 = "BERKAH-POS-LICENSE-CLOCK-V2".toByteArray(StandardCharsets.UTF_8)
    }
}
