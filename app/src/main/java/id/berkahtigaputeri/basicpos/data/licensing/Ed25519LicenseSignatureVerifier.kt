package id.berkahtigaputeri.basicpos.data.licensing

import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer

enum class LicenseSignatureStatus {
    VALID,
    INVALID,
    UNKNOWN_KEY_VERSION,
    PUBLIC_KEY_NOT_CONFIGURED,
    UNSUPPORTED_PUBLIC_KEY
}

data class LicenseSignatureResult(
    val status: LicenseSignatureStatus,
    val message: String = "",
    val keyVersion: Int? = null
)

/** Ed25519 verifier with an immutable, versioned public-key ring. */
class Ed25519LicenseSignatureVerifier private constructor(
    private val publicKeysSpkiBase64: Map<Int, String>
) {
    constructor() : this(LicenseKeyConfiguration.PRODUCTION_PUBLIC_KEYS_SPKI_BASE64)
    constructor(publicKeySpkiBase64: String) : this(mapOf(1 to publicKeySpkiBase64))
    constructor(publicKeysSpkiBase64: Map<Int, String>, allowTestKeyRing: Boolean = true) :
        this(publicKeysSpkiBase64.toMap())

    private val spkiPrefix = byteArrayOf(
        0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00
    )

    fun verify(payload: ByteArray, signature: ByteArray): LicenseSignatureResult =
        verify(1, payload, signature)

    fun verify(
        keyVersion: Int,
        payload: ByteArray,
        signature: ByteArray
    ): LicenseSignatureResult {
        val encodedKey = publicKeysSpkiBase64[keyVersion]
            ?: return LicenseSignatureResult(
                LicenseSignatureStatus.UNKNOWN_KEY_VERSION,
                "Versi kunci lisensi v=$keyVersion tidak didukung.",
                keyVersion
            )
        if (encodedKey.isBlank()) {
            return LicenseSignatureResult(
                LicenseSignatureStatus.PUBLIC_KEY_NOT_CONFIGURED,
                "Kunci publik produksi untuk versi v=$keyVersion belum dikonfigurasi.",
                keyVersion
            )
        }
        return try {
            require(signature.size == 64) { "Ukuran tanda tangan Ed25519 tidak valid." }
            val spki = LicenseBase64.decodeStandard(encodedKey)
            require(spki.size == spkiPrefix.size + 32) {
                "Kunci publik harus berupa DER SubjectPublicKeyInfo Ed25519."
            }
            require(spkiPrefix.indices.all { spki[it] == spkiPrefix[it] }) {
                "Algoritma kunci publik bukan Ed25519 atau format SPKI tidak didukung."
            }
            val rawKey = spki.copyOfRange(spkiPrefix.size, spki.size)
            try {
                val signer = Ed25519Signer()
                signer.init(false, Ed25519PublicKeyParameters(rawKey, 0))
                signer.update(payload, 0, payload.size)
                val valid = signer.verifySignature(signature)
                LicenseSignatureResult(
                    if (valid) LicenseSignatureStatus.VALID else LicenseSignatureStatus.INVALID,
                    if (valid) "Tanda tangan Ed25519 v=$keyVersion valid."
                    else "Tanda tangan Ed25519 v=$keyVersion tidak cocok.",
                    keyVersion
                )
            } finally {
                rawKey.fill(0)
                spki.fill(0)
            }
        } catch (error: IllegalArgumentException) {
            LicenseSignatureResult(
                LicenseSignatureStatus.UNSUPPORTED_PUBLIC_KEY,
                error.message ?: "Format kunci publik Ed25519 tidak didukung.",
                keyVersion
            )
        } catch (error: Exception) {
            LicenseSignatureResult(
                LicenseSignatureStatus.INVALID,
                error.message ?: "Verifikasi tanda tangan Ed25519 gagal.",
                keyVersion
            )
        }
    }
}
