package id.berkahtigaputeri.basicpos.data.licensing

import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseClockState
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseClockStatus
import id.berkahtigaputeri.basicpos.domain.licensing.LicenseUtcDate
import java.nio.charset.StandardCharsets
import java.security.KeyStore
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
import org.json.JSONObject

interface LicenseClockStore {
    suspend fun checkAndAdvance(
        todayUtc: String,
        serverTimeUtc: String? = null,
        elapsedRealtimeMillis: Long = 0L
    ): LicenseClockState
}

/**
 * Encrypts one monotonic clock record with a non-exportable Android Keystore AES-256-GCM key.
 * The encrypted record contains max_date_ever_seen, last_server_time_utc and
 * last_check_elapsed_realtime. Older encrypted date-only records are migrated on read.
 */
class AndroidKeystoreEncryptedClockStore(
    private val persistence: LicensePersistence,
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : LicenseClockStore {
    private val mutex = Mutex()

    override suspend fun checkAndAdvance(
        todayUtc: String,
        serverTimeUtc: String?,
        elapsedRealtimeMillis: Long
    ): LicenseClockState = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (!LicenseUtcDate.isValid(todayUtc)) {
                return@withContext unavailable("Tanggal UTC perangkat tidak valid.")
            }
            try {
                val storedCiphertext = persistence.readEncryptedClockState()
                val key = getOrCreateKey(createIfMissing = storedCiphertext == null)
                    ?: return@withContext unavailable(
                        "Kunci Android Keystore tidak tersedia untuk status waktu tersimpan."
                    )
                val previous = storedCiphertext?.let { decodeClockState(decrypt(it, key)) }
                val previousMax = previous?.maxDateEverSeenUtc
                val serverDate = serverTimeUtc?.let(::serverDateFromIso)

                if (serverTimeUtc != null && serverDate == null) {
                    return@withContext unavailable("server_time_utc dari konfigurasi tidak valid.")
                }

                val deviceServerDifference = if (serverDate != null) {
                    abs(LicenseUtcDate.daysBetween(
                        minOf(todayUtc, serverDate),
                        maxOf(todayUtc, serverDate)
                    ) ?: Long.MAX_VALUE)
                } else {
                    0L
                }
                val serverMismatch = serverDate != null && deviceServerDifference > CLOCK_TOLERANCE_DAYS

                // When online clock comparison identifies a device-time discrepancy, trust the
                // server date for the new maximum. Otherwise preserve the device-date maximum.
                val candidateDate = if (serverMismatch) requireNotNull(serverDate) else todayUtc
                val maxDateEverSeen = maxOf(previousMax ?: candidateDate, candidateDate)
                val rollback = previousMax != null &&
                    todayUtc < (LicenseUtcDate.minusDays(previousMax, CLOCK_TOLERANCE_DAYS.toInt()) ?: previousMax)

                // Effective time never decreases below the last trusted date. An online
                // server correction is used, but still cannot shorten an already trusted max.
                val effectiveDate = maxOf(
                    previousMax ?: candidateDate,
                    if (serverMismatch) requireNotNull(serverDate) else todayUtc
                )

                val elapsed = if (elapsedRealtimeMillis > 0L) {
                    elapsedRealtimeMillis
                } else {
                    SystemClock.elapsedRealtime()
                }
                val nextState = StoredClockState(
                    maxDateEverSeenUtc = maxDateEverSeen,
                    lastServerTimeUtc = serverTimeUtc ?: previous?.lastServerTimeUtc,
                    lastCheckElapsedRealtime = elapsed
                )
                persistence.writeEncryptedClockState(encrypt(encodeClockState(nextState), key))

                val status = when {
                    rollback -> LicenseClockStatus.CLOCK_TAMPERED
                    previous == null -> LicenseClockStatus.INITIALIZED
                    maxDateEverSeen > (previousMax ?: "") -> LicenseClockStatus.ADVANCED
                    else -> LicenseClockStatus.UNCHANGED
                }
                LicenseClockState(
                    status = status,
                    storedDateUtc = maxDateEverSeen,
                    effectiveDateUtc = effectiveDate,
                    lastServerTimeUtc = nextState.lastServerTimeUtc,
                    lastCheckElapsedRealtime = elapsed,
                    clockWarning = when {
                        rollback -> "Tanggal perangkat lebih mundur dari toleransi 1 hari. Perbaiki jam perangkat dan lakukan pemeriksaan online."
                        serverMismatch -> "Tanggal perangkat berbeda lebih dari 1 hari dari server. Tanggal server digunakan untuk pemeriksaan lisensi."
                        else -> null
                    }
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                unavailable(error.message ?: "Status waktu terenkripsi tidak dapat diverifikasi.")
            }
        }
    }

    private fun serverDateFromIso(value: String): String? {
        val normalized = value.trim()
        if (normalized.length < 10) return null
        val date = normalized.take(10)
        if (!LicenseUtcDate.isValid(date)) return null
        if (normalized.length > 10 &&
            normalized[10] != 'T' && normalized[10] != 't' && normalized[10] != ' '
        ) return null
        return date
    }

    private fun encodeClockState(value: StoredClockState): String = JSONObject()
        .put("max_date_ever_seen", value.maxDateEverSeenUtc)
        .put("last_server_time_utc", value.lastServerTimeUtc ?: JSONObject.NULL)
        .put("last_check_elapsed_realtime", value.lastCheckElapsedRealtime)
        .toString()

    private fun decodeClockState(value: String): StoredClockState {
        // Migrate the previous date-only plaintext payload after decrypting it successfully.
        if (LicenseUtcDate.isValid(value)) {
            return StoredClockState(value, null, 0L)
        }
        val json = JSONObject(value)
        val maxDate = json.optString("max_date_ever_seen")
        require(LicenseUtcDate.isValid(maxDate)) { "max_date_ever_seen tidak valid." }
        val serverTime = json.optString("last_server_time_utc")
            .takeIf { it.isNotBlank() && it != "null" }
        val elapsed = json.optLong("last_check_elapsed_realtime", 0L)
        require(elapsed >= 0L) { "last_check_elapsed_realtime tidak valid." }
        return StoredClockState(maxDate, serverTime, elapsed)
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

    private fun encrypt(value: String, key: SecretKey): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(AAD)
        val encrypted = cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8))
        return Base64.encodeToString(ivAndCiphertext(cipher.iv, encrypted), Base64.NO_WRAP)
    }

    private fun ivAndCiphertext(iv: ByteArray, ciphertext: ByteArray): ByteArray =
        ByteArray(iv.size + ciphertext.size).also {
            System.arraycopy(iv, 0, it, 0, iv.size)
            System.arraycopy(ciphertext, 0, it, iv.size, ciphertext.size)
        }

    private fun decrypt(encoded: String, key: SecretKey): String {
        val envelope = Base64.decode(encoded, Base64.NO_WRAP)
        require(envelope.size >= IV_BYTES + TAG_BYTES) { "Data waktu terenkripsi terpotong." }
        val iv = envelope.copyOfRange(0, IV_BYTES)
        val ciphertext = envelope.copyOfRange(IV_BYTES, envelope.size)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(AAD)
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

    private fun unavailable(message: String) =
        LicenseClockState(LicenseClockStatus.UNAVAILABLE, message = message)

    private data class StoredClockState(
        val maxDateEverSeenUtc: String,
        val lastServerTimeUtc: String?,
        val lastCheckElapsedRealtime: Long
    )

    private companion object {
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val DEFAULT_KEY_ALIAS = "berkah_pos_license_clock_v2"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val TAG_BYTES = TAG_BITS / 8
        const val CLOCK_TOLERANCE_DAYS = 1L
        val AAD = "BERKAH-POS-LICENSE-CLOCK-V2".toByteArray(StandardCharsets.UTF_8)
    }
}
