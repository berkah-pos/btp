package id.berkahtigaputeri.basicpos.data.licensing

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import javax.net.ssl.HttpsURLConnection

enum class LicenseServiceStatus {
    PENDING_VERIFICATION,
    VERIFIED,
    TRIAL_ALREADY_USED,
    TRIAL_DISABLED,
    EMAIL_NOT_VERIFIED,
    RATE_LIMITED,
    ACTIVE,
    TRIAL_ACTIVE,
    EXPIRED,
    NOT_FOUND,
    UNKNOWN_ERROR
}

data class LicenseServiceResponse(
    val status: LicenseServiceStatus,
    val message: String,
    val retryAfterSeconds: Long? = null,
    val errorCode: String? = null
)

interface LicenseActivationApi {
    suspend fun requestTrial(email: String, hwid: String): LicenseServiceResponse
    suspend fun resendVerification(email: String, hwid: String): LicenseServiceResponse
    suspend fun resendLicense(email: String, hwid: String): LicenseServiceResponse
    suspend fun checkStatus(email: String, hwid: String): LicenseServiceResponse
}

/**
 * HTTPS-only licensing activation client. Trial activation remains pending until the user
 * confirms the one-time link on the website. This client never treats a GET as activation.
 */
class HttpLicenseActivationApi(
    private val baseUrl: String = BASE_URL
) : LicenseActivationApi {
    override suspend fun requestTrial(email: String, hwid: String): LicenseServiceResponse =
        post(
            TRIAL_REQUEST_PATH,
            JSONObject().put("email", email).put("hwid", hwid)
        )

    override suspend fun resendVerification(email: String, hwid: String): LicenseServiceResponse =
        post(
            VERIFICATION_RESEND_PATH,
            JSONObject().put("email", email).put("hwid", hwid)
        )

    override suspend fun resendLicense(email: String, hwid: String): LicenseServiceResponse =
        post(
            LICENSE_RESEND_PATH,
            JSONObject().put("email", email).put("hwid", hwid)
        )

    override suspend fun checkStatus(email: String, hwid: String): LicenseServiceResponse =
        post(
            LICENSE_CHECK_PATH,
            JSONObject().put("email", email).put("hwid", hwid)
        )

    private suspend fun post(path: String, body: JSONObject): LicenseServiceResponse =
        execute(path, body.toString())

    private suspend fun execute(path: String, body: String): LicenseServiceResponse =
        withContext(Dispatchers.IO) {
            var connection: HttpURLConnection? = null
            try {
                val base = URL(baseUrl)
                require(base.protocol.equals("https", ignoreCase = true) &&
                    base.host.equals(APPROVED_HOST, ignoreCase = true) &&
                    (base.port == -1 || base.port == 443) &&
                    base.userInfo == null && base.ref == null &&
                    (base.path.isNullOrBlank() || base.path == "/")
                ) {
                    "URL dasar layanan lisensi mengandung komponen yang tidak diizinkan."
                }
                val url = URL(baseUrl.trimEnd('/') + path)
                connection = (url.openConnection() as HttpsURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    instanceFollowRedirects = false
                    doOutput = true
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                connection.outputStream.use { output ->
                    output.write(body.toByteArray(StandardCharsets.UTF_8))
                    output.flush()
                }

                val responseCode = connection.responseCode
                val retryAfter = connection.getHeaderField("Retry-After")?.toLongOrNull()
                    ?.coerceAtLeast(0L)
                if (responseCode in 300..399) {
                    return@withContext LicenseServiceResponse(
                        LicenseServiceStatus.UNKNOWN_ERROR,
                        "Layanan lisensi mengarahkan permintaan ke alamat lain. Permintaan dihentikan demi keamanan."
                    )
                }
                val stream = if (responseCode in 200..299) connection.inputStream else connection.errorStream
                val responseBody = stream?.use(::readBoundedText).orEmpty()
                parseEnvelope(responseBody, responseCode, retryAfter)
            } catch (error: Exception) {
                LicenseServiceResponse(
                    LicenseServiceStatus.UNKNOWN_ERROR,
                    when (error) {
                        is java.net.UnknownHostException ->
                            "Server lisensi tidak dapat ditemukan. Periksa koneksi internet."
                        is java.net.SocketTimeoutException ->
                            "Layanan lisensi tidak merespons tepat waktu. Coba lagi."
                        else -> error.message?.take(240) ?: "Layanan lisensi tidak dapat dihubungi."
                    }
                )
            } finally {
                connection?.disconnect()
            }
        }

    private fun readBoundedText(input: InputStream): String {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(2048)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= MAX_RESPONSE_BYTES) { "Respons layanan lisensi terlalu besar." }
            output.write(buffer, 0, count)
        }
        return output.toString("UTF-8")
    }

    companion object {
        const val BASE_URL = "https://berkahtigaputeri.co.id"
        const val APPROVED_HOST = "berkahtigaputeri.co.id"
        const val TRIAL_REQUEST_PATH = "/api/license/trial-request"
        const val VERIFICATION_RESEND_PATH = "/api/license/verification/resend"
        const val LICENSE_RESEND_PATH = "/api/license/resend"
        const val LICENSE_CHECK_PATH = "/api/license/check"
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 10_000
        private const val MAX_RESPONSE_BYTES = 16 * 1024

        fun parseEnvelope(
            responseBody: String,
            httpCode: Int,
            retryAfterSeconds: Long? = null
        ): LicenseServiceResponse {
            if (httpCode == 429) {
                return LicenseServiceResponse(
                    LicenseServiceStatus.RATE_LIMITED,
                    "Batas permintaan tercapai. Coba lagi nanti.",
                    retryAfterSeconds,
                    "RATE_LIMITED"
                )
            }
            val envelope = try {
                JSONObject(responseBody)
            } catch (_: Exception) {
                return LicenseServiceResponse(
                    LicenseServiceStatus.UNKNOWN_ERROR,
                    if (httpCode in 200..299) "Respons layanan lisensi tidak valid."
                    else "Layanan lisensi tidak tersedia (HTTP $httpCode)."
                )
            }
            return if (httpCode in 200..299 && envelope.optBoolean("ok", false)) {
                val data = envelope.optJSONObject("data")
                val rawStatus = data?.optString("status")
                    ?.takeIf { it.isNotBlank() }
                    ?: return LicenseServiceResponse(
                        LicenseServiceStatus.UNKNOWN_ERROR,
                        "Respons layanan lisensi tidak memuat status yang valid."
                    )
                val status = parseLicenseServiceStatus(rawStatus, httpCode)
                val message = data?.optString("message", "")
                    ?.takeIf(String::isNotBlank)
                    ?.take(240) ?: defaultMessage(status, httpCode)
                LicenseServiceResponse(status, message, retryAfterSeconds)
            } else {
                val error = envelope.optJSONObject("error")
                val code = error?.optString("code")?.takeIf(String::isNotBlank)
                val message = error?.optString("message")?.takeIf(String::isNotBlank)
                    ?.take(240) ?: "Layanan lisensi tidak tersedia (HTTP $httpCode)."
                LicenseServiceResponse(
                    status = parseLicenseServiceStatus(code.orEmpty(), httpCode),
                    message = message,
                    retryAfterSeconds = retryAfterSeconds,
                    errorCode = code
                )
            }
        }

        fun parseLicenseServiceStatus(raw: String, httpCode: Int): LicenseServiceStatus {
            if (httpCode == 429) return LicenseServiceStatus.RATE_LIMITED
            return when (raw.trim().uppercase(java.util.Locale.ROOT)) {
                "PENDING_VERIFICATION" -> LicenseServiceStatus.PENDING_VERIFICATION
                "VERIFIED", "EMAIL_VERIFIED", "TRIAL_ISSUED" -> LicenseServiceStatus.VERIFIED
                "TRIAL_ALREADY_USED" -> LicenseServiceStatus.TRIAL_ALREADY_USED
                "TRIAL_DISABLED" -> LicenseServiceStatus.TRIAL_DISABLED
                "EMAIL_NOT_VERIFIED" -> LicenseServiceStatus.EMAIL_NOT_VERIFIED
                "RATE_LIMITED" -> LicenseServiceStatus.RATE_LIMITED
                "ACTIVE" -> LicenseServiceStatus.ACTIVE
                "TRIAL_ACTIVE" -> LicenseServiceStatus.TRIAL_ACTIVE
                "EXPIRED" -> LicenseServiceStatus.EXPIRED
                "NOT_FOUND" -> LicenseServiceStatus.NOT_FOUND
                else -> LicenseServiceStatus.UNKNOWN_ERROR
            }
        }

        private fun defaultMessage(status: LicenseServiceStatus, httpCode: Int): String = when (status) {
            LicenseServiceStatus.PENDING_VERIFICATION ->
                "Cek email untuk konfirmasi. Trial mulai dihitung setelah verifikasi berhasil."
            LicenseServiceStatus.VERIFIED ->
                "Email berhasil diverifikasi. Lisensi tersedia untuk diimpor."
            LicenseServiceStatus.TRIAL_ALREADY_USED ->
                "Trial untuk perangkat ini sudah pernah digunakan. Silakan perpanjang lisensi."
            LicenseServiceStatus.TRIAL_DISABLED ->
                "Permintaan trial baru sedang tidak tersedia."
            LicenseServiceStatus.EMAIL_NOT_VERIFIED ->
                "Email belum diverifikasi melalui halaman konfirmasi."
            LicenseServiceStatus.RATE_LIMITED ->
                "Batas permintaan tercapai. Coba lagi nanti."
            LicenseServiceStatus.ACTIVE ->
                "Status server: lisensi aktif. Impor file .btplic terbaru untuk memperbarui aplikasi."
            LicenseServiceStatus.TRIAL_ACTIVE ->
                "Status server: trial aktif. Impor file .btplic yang dikirim ke email."
            LicenseServiceStatus.EXPIRED ->
                "Lisensi telah kedaluwarsa. Perpanjang melalui website."
            LicenseServiceStatus.NOT_FOUND ->
                "Status lisensi belum tersedia."
            LicenseServiceStatus.UNKNOWN_ERROR ->
                "Layanan lisensi mengembalikan respons yang tidak dikenal (HTTP $httpCode)."
        }
    }
}
