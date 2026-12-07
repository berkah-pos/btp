package id.berkahtigaputeri.basicpos.data.multiterminal

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.InvalidKeyException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.UnrecoverableKeyException
import java.security.spec.ECGenParameterSpec

enum class DeviceKeyFailureReason {
    KEY_MISSING,
    KEY_INVALIDATED,
    KEY_MISMATCH,
    KEY_UNSUPPORTED,
    METADATA_CORRUPTED,
    KEYSTORE_UNAVAILABLE,
    KEY_ALIAS_CONFLICT
}

class DeviceKeyException(
    val reason: DeviceKeyFailureReason,
    override val message: String,
    cause: Throwable? = null
) : IllegalStateException(message, cause)

data class DevicePublicKey(
    val keyAlias: String,
    val publicKeySpkiBase64Url: String,
    val fingerprintSha256Hex: String,
    val securityLevel: String,
    val hardwareBacked: Boolean,
    val strongBoxBacked: Boolean
)

/**
 * Per-installation EC P-256 signing identity backed by Android Keystore.
 *
 * Creation and lookup are intentionally separate. A missing alias is a recovery condition;
 * it must never silently become a new key under an already-enrolled installation identity.
 */
class AndroidKeystoreDeviceKeyStore {
    fun create(keyAlias: String): DevicePublicKey {
        validateAlias(keyAlias)
        if (loadKeyStore().containsAlias(keyAlias)) {
            throw DeviceKeyException(
                DeviceKeyFailureReason.KEY_ALIAS_CONFLICT,
                "Alias kunci terminal sudah digunakan."
            )
        }

        val strongBoxRequestedAndCreated = generateKeyPair(keyAlias)
        return readExisting(keyAlias, strongBoxRequestedAndCreated)
    }

    fun getExisting(keyAlias: String): DevicePublicKey {
        validateAlias(keyAlias)
        return readExisting(keyAlias, strongBoxHint = false)
    }

    fun sign(keyAlias: String, payload: ByteArray): ByteArray {
        validateAlias(keyAlias)
        require(payload.isNotEmpty()) { "Payload tanda tangan tidak boleh kosong." }

        try {
            val privateKey = loadKeyStore().getKey(keyAlias, null) as? PrivateKey
                ?: throw DeviceKeyException(
                    DeviceKeyFailureReason.KEY_MISSING,
                    "Kunci privat terminal tidak ditemukan di Android Keystore."
                )
            return Signature.getInstance(SIGNATURE_ALGORITHM).run {
                initSign(privateKey)
                update(payload)
                sign()
            }
        } catch (error: DeviceKeyException) {
            throw error
        } catch (error: KeyPermanentlyInvalidatedException) {
            throw DeviceKeyException(
                DeviceKeyFailureReason.KEY_INVALIDATED,
                "Kunci keamanan terminal sudah tidak berlaku.",
                error
            )
        } catch (error: UnrecoverableKeyException) {
            throw DeviceKeyException(
                DeviceKeyFailureReason.KEY_INVALIDATED,
                "Kunci keamanan terminal tidak dapat dipulihkan.",
                error
            )
        } catch (error: InvalidKeyException) {
            throw DeviceKeyException(
                DeviceKeyFailureReason.KEY_INVALIDATED,
                "Kunci keamanan terminal tidak dapat digunakan.",
                error
            )
        } catch (error: Exception) {
            throw DeviceKeyException(
                DeviceKeyFailureReason.KEYSTORE_UNAVAILABLE,
                "Android Keystore tidak dapat menandatangani permintaan terminal.",
                error
            )
        }
    }

    fun verify(
        publicKey: java.security.PublicKey,
        payload: ByteArray,
        signature: ByteArray
    ): Boolean {
        if (payload.isEmpty() || signature.isEmpty()) return false
        return runCatching {
            Signature.getInstance(SIGNATURE_ALGORITHM).run {
                initVerify(publicKey)
                update(payload)
                verify(signature)
            }
        }.getOrDefault(false)
    }

    fun delete(keyAlias: String) {
        validateAlias(keyAlias)
        try {
            val keyStore = loadKeyStore()
            if (keyStore.containsAlias(keyAlias)) keyStore.deleteEntry(keyAlias)
        } catch (error: Exception) {
            throw DeviceKeyException(
                DeviceKeyFailureReason.KEYSTORE_UNAVAILABLE,
                "Identitas kunci terminal tidak dapat dihapus dari Android Keystore.",
                error
            )
        }
    }

    private fun readExisting(keyAlias: String, strongBoxHint: Boolean): DevicePublicKey {
        val keyStore = loadKeyStore()
        if (!keyStore.containsAlias(keyAlias)) {
            throw DeviceKeyException(
                DeviceKeyFailureReason.KEY_MISSING,
                "Kunci identitas instalasi tidak ditemukan di Android Keystore."
            )
        }

        val privateKey = try {
            keyStore.getKey(keyAlias, null) as? PrivateKey
        } catch (error: KeyPermanentlyInvalidatedException) {
            throw DeviceKeyException(
                DeviceKeyFailureReason.KEY_INVALIDATED,
                "Kunci keamanan terminal sudah tidak berlaku.",
                error
            )
        } catch (error: UnrecoverableKeyException) {
            throw DeviceKeyException(
                DeviceKeyFailureReason.KEY_INVALIDATED,
                "Kunci keamanan terminal tidak dapat dipulihkan.",
                error
            )
        } ?: throw DeviceKeyException(
            DeviceKeyFailureReason.KEY_MISSING,
            "Kunci privat terminal tidak tersedia."
        )

        val publicKey = keyStore.getCertificate(keyAlias)?.publicKey
            ?: throw DeviceKeyException(
                DeviceKeyFailureReason.KEY_MISSING,
                "Sertifikat public key terminal tidak tersedia."
            )
        if (privateKey.algorithm != KeyProperties.KEY_ALGORITHM_EC ||
            publicKey.algorithm != KeyProperties.KEY_ALGORITHM_EC
        ) {
            throw DeviceKeyException(
                DeviceKeyFailureReason.KEY_MISMATCH,
                "Algoritma kunci terminal tidak sesuai."
            )
        }

        val keyInfo = try {
            KeyFactory.getInstance(privateKey.algorithm, ANDROID_KEYSTORE)
                .getKeySpec(privateKey, KeyInfo::class.java)
        } catch (error: Exception) {
            throw DeviceKeyException(
                DeviceKeyFailureReason.KEY_UNSUPPORTED,
                "Metadata perlindungan kunci terminal tidak dapat dibaca.",
                error
            )
        }

        val hardwareBacked = keyInfo.isInsideSecureHardware
        val securityLevel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            when (keyInfo.securityLevel) {
                KeyProperties.SECURITY_LEVEL_STRONGBOX -> "STRONGBOX"
                KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "TRUSTED_ENVIRONMENT"
                KeyProperties.SECURITY_LEVEL_SOFTWARE -> "SOFTWARE"
                else -> "UNKNOWN"
            }
        } else if (hardwareBacked) {
            "HARDWARE_BACKED"
        } else {
            "SOFTWARE"
        }
        val strongBoxBacked = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            keyInfo.securityLevel == KeyProperties.SECURITY_LEVEL_STRONGBOX
        } else {
            strongBoxHint && hardwareBacked
        }

        val encoded = publicKey.encoded
            ?: throw DeviceKeyException(
                DeviceKeyFailureReason.KEY_MISMATCH,
                "Public key terminal tidak memiliki encoding yang didukung."
            )
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest(encoded)
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
        val base64Url = Base64.encodeToString(
            encoded,
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        return DevicePublicKey(
            keyAlias = keyAlias,
            publicKeySpkiBase64Url = base64Url,
            fingerprintSha256Hex = fingerprint,
            securityLevel = securityLevel,
            hardwareBacked = hardwareBacked,
            strongBoxBacked = strongBoxBacked
        )
    }

    /**
     * StrongBox is preferred on API 28+ and is only a capability signal. If it is absent,
     * an ordinary Android Keystore EC key is generated instead.
     */
    private fun generateKeyPair(keyAlias: String): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                generateKeyPair(keyAlias, strongBox = true)
                return true
            } catch (error: Exception) {
                if (!isStrongBoxUnavailable(error)) {
                    deleteEntryQuietly(keyAlias)
                    throw DeviceKeyException(
                        DeviceKeyFailureReason.KEY_UNSUPPORTED,
                        "Perangkat tidak dapat membuat kunci EC P-256 di Android Keystore.",
                        error
                    )
                }
                deleteEntryQuietly(keyAlias)
            }
        }

        try {
            generateKeyPair(keyAlias, strongBox = false)
        } catch (error: Exception) {
            deleteEntryQuietly(keyAlias)
            throw DeviceKeyException(
                DeviceKeyFailureReason.KEY_UNSUPPORTED,
                "Perangkat tidak mendukung pembuatan kunci EC P-256 yang diperlukan.",
                error
            )
        }
        return false
    }

    /**
     * Application proof signatures use SHA256withECDSA. Android's TLS provider
     * also invokes NONEwithECDSA with the already-computed CertificateVerify
     * digest, so both operations must be authorized by the Keystore key.
     *
     * The P-256 private key remains non-exportable. Existing enrolled aliases
     * are never replaced here; a legacy key without DIGEST_NONE must be
     * upgraded through the normal Owner-approved rotation flow.
     */
    private fun generateKeyPair(keyAlias: String, strongBox: Boolean) {
        val generator = KeyPairGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_EC,
            ANDROID_KEYSTORE
        )
        val builder = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        )
            .setAlgorithmParameterSpec(ECGenParameterSpec(EC_CURVE))
            .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_NONE)
            .setUserAuthenticationRequired(false)

        if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            builder.setIsStrongBoxBacked(true)
        }
        generator.initialize(builder.build())
        generator.generateKeyPair()
    }

    private fun isStrongBoxUnavailable(error: Throwable): Boolean =
        generateSequence(error) { it.cause }.any {
            it.javaClass.name == STRONGBOX_UNAVAILABLE_EXCEPTION
        }

    private fun deleteEntryQuietly(keyAlias: String) {
        runCatching { loadKeyStore().deleteEntry(keyAlias) }
    }

    private fun loadKeyStore(): KeyStore = try {
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    } catch (error: Exception) {
        throw DeviceKeyException(
            DeviceKeyFailureReason.KEYSTORE_UNAVAILABLE,
            "Android Keystore tidak tersedia pada perangkat ini.",
            error
        )
    }

    private fun validateAlias(keyAlias: String) {
        require(keyAlias.matches(Regex("berkahpos-[A-Za-z0-9_-]{8,96}"))) {
            "Alias kunci terminal tidak valid."
        }
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val EC_CURVE = "secp256r1"
        const val SIGNATURE_ALGORITHM = "SHA256withECDSA"
        const val STRONGBOX_UNAVAILABLE_EXCEPTION =
            "android.security.keystore.StrongBoxUnavailableException"
    }
}
