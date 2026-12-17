package id.berkahtigaputeri.basicpos.data.licensing

import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer

enum class LicenseSignatureStatus {
    VALID,
    INVALID,
    PUBLIC_KEY_NOT_CONFIGURED,
    UNSUPPORTED_PUBLIC_KEY
}

data class LicenseSignatureResult(
    val status: LicenseSignatureStatus,
    val message: String = ""
)

class Ed25519LicenseSignatureVerifier(
    private val publicKeySpkiBase64: String = LicenseKeyConfiguration.PRODUCTION_PUBLIC_KEY_SPKI_BASE64
) {
    private val spkiPrefix = byteArrayOf(
        0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00
    )

    fun verify(payload: ByteArray, signature: ByteArray): LicenseSignatureResult {
        if (publicKeySpkiBase64.isBlank()) {
            return LicenseSignatureResult(
                LicenseSignatureStatus.PUBLIC_KEY_NOT_CONFIGURED,
                "Kunci publik produksi Ed25519 belum dikonfigurasi."
            )
        }
        return try {
            require(signature.size == 64) { "Ukuran tanda tangan Ed25519 tidak valid." }
            val spki = LicenseBase64.decodeStandard(publicKeySpkiBase64)
            require(spki.size == spkiPrefix.size + 32) {
                "Kunci publik harus berupa DER SubjectPublicKeyInfo Ed25519."
            }
            require(spkiPrefix.indices.all { spki[it] == spkiPrefix[it] }) {
                "Algoritma kunci publik bukan Ed25519 atau format SPKI tidak didukung."
            }
            val rawKey = spki.copyOfRange(spkiPrefix.size, spki.size)
            val signer = Ed25519Signer()
            signer.init(false, Ed25519PublicKeyParameters(rawKey, 0))
            signer.update(payload, 0, payload.size)
            val valid = signer.verifySignature(signature)
            rawKey.fill(0)
            LicenseSignatureResult(
                if (valid) LicenseSignatureStatus.VALID else LicenseSignatureStatus.INVALID,
                if (valid) "Tanda tangan Ed25519 valid." else "Tanda tangan Ed25519 tidak cocok."
            )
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
}
