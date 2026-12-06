package id.berkahtigaputeri.basicpos.data.multiterminal

import java.net.URI
import java.net.URLDecoder

/** Strict parser for the Owner-issued one-time enrollment QR. */
object EnrollmentQrPayloadParser {
    private val tokenPattern = Regex("[A-Za-z0-9_-]{43}")

    fun invitationToken(payload: String): String {
        val uri = URI(payload.trim())
        require(uri.scheme.equals("berkahpos", ignoreCase = true)) {
            "QR bukan undangan resmi BERKAH POS."
        }
        require(uri.host.equals("enroll", ignoreCase = true) &&
            uri.rawPath.isNullOrEmpty() && uri.rawFragment == null && uri.rawUserInfo == null
        ) { "Format QR pendaftaran tidak dikenali." }
        val params = LinkedHashMap<String, String>()
        val rawQuery = uri.rawQuery ?: throw IllegalArgumentException("QR tidak memuat token undangan.")
        rawQuery.split("&").forEach { entry ->
            val separator = entry.indexOf('=')
            require(separator > 0) { "Parameter QR tidak valid." }
            val key = URLDecoder.decode(entry.substring(0, separator), Charsets.UTF_8.name())
            val value = URLDecoder.decode(entry.substring(separator + 1), Charsets.UTF_8.name())
            require(params.put(key, value) == null) { "Parameter QR duplikat." }
        }
        require(params.keys == setOf("v", "token") && params["v"] == "1") {
            "Versi QR undangan tidak didukung."
        }
        return params["token"]!!.also {
            require(tokenPattern.matches(it)) { "Token undangan tidak valid." }
        }
    }
}

object EnrollmentProofMessages {
    fun claim(deviceId: String, installationId: String, challengeId: String, nonce: String, tokenHash: String) =
        "BERKAH-POS-OCDE-ENROLLMENT-CLAIM-V1|$deviceId|$installationId|$challengeId|$nonce|$tokenHash"

    fun status(deviceId: String, installationId: String, challengeId: String, nonce: String) =
        "BERKAH-POS-OCDE-ENROLLMENT-STATUS-V1|$deviceId|$installationId|$challengeId|$nonce"

    fun credential(deviceId: String, challengeId: String, nonce: String) =
        "BERKAH-POS-OCDE-CHALLENGE-V1|$deviceId|$challengeId|$nonce"

    fun keyRotationRequest(
        deviceId: String,
        installationId: String,
        rotationId: String,
        oldFingerprint: String,
        newFingerprint: String,
        nonce: String
    ) = "BERKAH-POS-OCDE-KEY-ROTATION-REQUEST-V1|$deviceId|$installationId|$rotationId|$oldFingerprint|$newFingerprint|$nonce"

    fun keyRotationActivation(
        deviceId: String,
        installationId: String,
        rotationId: String,
        newFingerprint: String,
        candidateSerial: String,
        activationNonce: String
    ) = "BERKAH-POS-OCDE-KEY-ROTATION-ACTIVATE-V1|$deviceId|$installationId|$rotationId|$newFingerprint|$candidateSerial|$activationNonce"
}
