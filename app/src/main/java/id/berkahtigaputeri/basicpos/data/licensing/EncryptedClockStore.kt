package id.berkahtigaputeri.basicpos.data.licensing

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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

interface LicenseClockStore {
    suspend fun checkAndAdvance(todayUtc: String): LicenseClockState
}

/**
 * Stores lastRunDate only as AES-GCM ciphertext in the licensing DataStore.
 * The AES key is non-exportable and owned by Android Keystore.
 */
class AndroidKeystoreEncryptedClockStore(
    private val persistence: LicensePersistence,
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : LicenseClockStore {
    private val mutex = Mutex()

    override suspend fun checkAndAdvance(todayUtc: String): LicenseClockState =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                if (!LicenseUtcDate.isValid(todayUtc)) {
                    return@withContext LicenseClockState(
                        LicenseClockStatus.UNAVAILABLE,
                        message = "Tanggal UTC saat ini tidak valid."
                    )
                }
                try {
                    val storedCiphertext = persistence.readEncryptedClockState()
                    if (storedCiphertext == null) {
                        val key = getOrCreateKey(createIfMissing = true)
                            ?: return@withContext unavailable("Android Keystore tidak menyediakan kunci enkripsi.")
                        persistence.writeEncryptedClockState(encrypt(todayUtc, key))
                        return@withContext LicenseClockState(
                            LicenseClockStatus.INITIALIZED,
                            storedDateUtc = todayUtc
                        )
                    }

                    val key = getOrCreateKey(createIfMissing = false)
                        ?: return@withContext unavailable("Kunci Android Keystore tidak tersedia untuk data waktu tersimpan.")
                    val previousDate = decrypt(storedCiphertext, key)
                    if (!LicenseUtcDate.isValid(previousDate)) {
                        return@withContext unavailable("Ciphertext lastRunDate tidak berisi tanggal UTC yang valid.")
                    }
                    if (todayUtc < previousDate) {
                        return@withContext LicenseClockState(
                            LicenseClockStatus.CLOCK_ROLLBACK,
                            storedDateUtc = previousDate,
                            message = "Tanggal perangkat lebih awal daripada tanggal UTC terakhir yang tersimpan."
                        )
                    }
                    if (todayUtc > previousDate) {
                        persistence.writeEncryptedClockState(encrypt(todayUtc, key))
                        LicenseClockState(
                            LicenseClockStatus.ADVANCED,
                            storedDateUtc = todayUtc
                        )
                    } else {
                        LicenseClockState(
                            LicenseClockStatus.UNCHANGED,
                            storedDateUtc = previousDate
                        )
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    unavailable(error.message ?: "Status waktu terenkripsi tidak dapat diverifikasi.")
                }
            }
        }

    private fun getOrCreateKey(createIfMissing: Boolean): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing
        if (!createIfMissing) return null

        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEY_STORE
        )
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
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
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

    private companion object {
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val DEFAULT_KEY_ALIAS = "berkah_pos_license_clock_v1"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val TAG_BYTES = TAG_BITS / 8
        val AAD = "BERKAH-POS-LICENSE-CLOCK-V1".toByteArray(StandardCharsets.UTF_8)
    }
}
