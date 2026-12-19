package id.berkahtigaputeri.basicpos.data.licensing

import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer

enum class LicenseSignatureStatus {
    VALID,
    INVALID,
    PUBLIC_KEY_NOT_CONFIGURED,
    UNSUPPORTED_PUBLIC_KEY,
    UNSUPPORTED_VERSION
}

data class LicenseSignatureResult(
    val status: LicenseSignatureStatus,
    val message: String = ""
)

/**
 * Verifies exact canonical payload bytes against an embedded key selected by payload version.
 * No public key is fetched from a server. Test builds may inject ephemeral v1/v2 keys.
 */
class Ed25519LicenseSignatureVerifier(
    private val publicKeysSpkiBase64: Map<Int, String> =
        LicenseKeyConfiguration.PUBLIC_KEYS_BY_VERSION
) {
    constructor(publicKeySpkiBase64: String) : this(
        if (publicKeySpkiBase64.isBlank()) {
            emptyMap()
        } else {
            mapOf(1 to publicKeySpkiBase64)
        }
    )

    private val spkiPrefix = byteArrayOf(
        0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00
    )

    fun verify(version: Int, payload: ByteArray, signature: ByteArray): LicenseSignatureResult {
        if (version != 1 && version != 2) {
            return LicenseSignatureResult(
                LicenseSignatureStatus.UNSUPPORTED_VERSION,
                "Versi kunci lisensi v$version tidak didukung."
            )
        }
        val encodedKey = publicKeysSpkiBase64[version]
            ?: return LicenseSignatureResult(
                if (publicKeysSpkiBase64.isEmpty()) {
                    LicenseSignatureStatus.PUBLIC_KEY_NOT_CONFIGURED
                } else {
                    LicenseSignatureStatus.UNSUPPORTED_VERSION
                },
                "Public key Ed25519 untuk versi v$version belum tersedia pada aplikasi."
            )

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
                    if (valid) "Tanda tangan Ed25519 v$version valid."
                    else "Tanda tangan Ed25519 v$version tidak cocok."
                )
            } finally {
                rawKey.fill(0)
            }
        } catch (error: IllegalArgumentException) {
            LicenseSignatureResult(
                LicenseSignatureStatus.UNSUPPORTED_PUBLIC_KEY,
                error.message ?: "Format kunci publik Ed25519 tidak didukung."
            )
        } catch (error: Exception) {
            LicenseSignatureResult(
                LicenseSignatureStatus.INVALID,
                error.message ?: "Verifikasi tanda tangan Ed25519 gagal."
            )
        }
    }

    /** Compatibility helper for existing v1-only callers and tests. */
    fun verify(payload: ByteArray, signature: ByteArray): LicenseSignatureResult =
        verify(1, payload, signature)
}
