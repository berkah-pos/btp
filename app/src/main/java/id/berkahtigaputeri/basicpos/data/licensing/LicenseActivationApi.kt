package id.berkahtigaputeri.basicpos.data.licensing

import id.berkahtigaputeri.basicpos.domain.licensing.LicensePublicConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import javax.net.ssl.HttpsURLConnection

enum class LicenseServiceStatus {
    PENDING_VERIFICATION,
    VERIFIED,
    TRIAL_ALREADY_USED,
    EMAIL_NOT_VERIFIED,
    RATE_LIMITED,
    ACTIVE,
    TRIAL_ACTIVE,
    EXPIRED,
    NOT_FOUND,
    INVALID_SIGNATURE,
    HWID_MISMATCH,
    INVALID_FORMAT,
    UNKNOWN_ERROR
}

data class LicenseServiceResponse(
    val status: LicenseServiceStatus,
    val message: String,
    val retryAfterSeconds: Long? = null,
    val licenseContent: String? = null
)

interface LicenseActivationApi {
    suspend fun requestTrial(email: String, hwid: String): LicenseServiceResponse
    suspend fun verifyCode(email: String, hwid: String, code: String): LicenseServiceResponse
    suspend fun checkStatus(email: String, hwid: String): LicenseServiceResponse
    suspend fun fetchPublicConfig(): LicensePublicConfig = LicensePublicConfig.FALLBACK
    suspend fun verifyToken(token: String): LicenseServiceResponse =
        verifyCode("", "", token)
}

/**
 * The only Android network client for licensing activation.
 * It sends email and the opaque HWID hash only; no POS or device-component data is accepted.
 */
class HttpLicenseActivationApi(
    private val baseUrl: String = BASE_URL
) : LicenseActivationApi {
    override suspend fun requestTrial(
        email: String,
        hwid: String
    ): LicenseServiceResponse = post(
        "/api/license/trial-request",
        JSONObject()
            .put("email", email)
            .put("hwid", hwid)
    )

    override suspend fun verifyCode(
        email: String,
        hwid: String,
        code: String
    ): LicenseServiceResponse = post(
        "/api/license/verify",
        JSONObject()
            .put("email", email)
            .put("hwid", hwid)
            .put("code", code)
    )

    override suspend fun verifyToken(token: String): LicenseServiceResponse {
        require(token.isNotBlank() && token.length <= 512 && token.none { it.isWhitespace() || Character.isISOControl(it) }) {
            "Token verifikasi tidak valid."
        }
        return execute("GET", "/api/license/verify?token=${encodeQuery(token)}", null)
    }

    override suspend fun fetchPublicConfig(): LicensePublicConfig = withContext(Dispatchers.IO) {
        var connection: HttpsURLConnection? = null
        try {
            val url = URL(baseUrl.trimEnd('/') + "/api/config")
            require(url.protocol.equals("https", true) && url.host.equals(APPROVED_HOST, true)) {
                "Host konfigurasi lisensi tidak diizinkan."
            }
            connection = (url.openConnection() as HttpsURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/json")
            }
            val code = connection.responseCode
            require(code !in 300..399) { "Konfigurasi lisensi mengarahkan permintaan ke alamat lain." }
            require(code in 200..299) { "Konfigurasi lisensi tidak tersedia (HTTP $code)." }
            LicensePublicConfig.fromServerJson(connection.inputStream.use(::readBoundedText))
        } finally {
            connection?.disconnect()
        }
    }

    override suspend fun checkStatus(
        email: String,
        hwid: String
    ): LicenseServiceResponse {
        val query = "hwid=${encodeQuery(hwid)}&email=${encodeQuery(email)}"
        return execute("GET", "/api/license/check?$query", null)
    }

    private suspend fun post(path: String, body: JSONObject): LicenseServiceResponse =
        execute("POST", path, body.toString())

    private suspend fun execute(
        method: String,
        path: String,
        body: String?
    ): LicenseServiceResponse = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val url = URL(baseUrl.trimEnd('/') + path)
            require(url.protocol.equals("https", ignoreCase = true)) {
                "Layanan lisensi hanya boleh diakses melalui HTTPS."
            }
            require(url.host.equals(APPROVED_HOST, ignoreCase = true)) {
                "Host layanan lisensi tidak diizinkan."
            }
            require((url.port == -1 || url.port == 443) &&
                url.userInfo == null &&
                url.ref == null &&
                (url.path.isNullOrBlank() || url.path == "/")
            ) {
                "URL dasar layanan lisensi mengandung komponen yang tidak diizinkan."
            }
            connection = (url.openConnection() as HttpsURLConnection).apply {
                requestMethod = method
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/json")
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
            if (body != null) {
                connection.outputStream.use { output ->
                    output.write(body.toByteArray(StandardCharsets.UTF_8))
                    output.flush()
                }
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
            val stream = if (responseCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }
            val responseBody = stream?.use(::readBoundedText).orEmpty()
            if (responseCode == 429) {
                return@withContext LicenseServiceResponse(
                    LicenseServiceStatus.RATE_LIMITED,
                    safeMessage(responseBody, "Batas pengiriman verifikasi tercapai. Coba lagi nanti."),
                    retryAfter
                )
            }
            val json = try {
                JSONObject(responseBody)
            } catch (_: Exception) {
                return@withContext LicenseServiceResponse(
                    LicenseServiceStatus.UNKNOWN_ERROR,
                    if (responseCode in 200..299) {
                        "Respons layanan lisensi tidak valid."
                    } else {
                        "Layanan lisensi tidak tersedia (HTTP $responseCode)."
                    }
                )
            }
            val rawStatus = json.optString(
                "status",
                json.optString("code", json.optString("error", "UNKNOWN_ERROR"))
            )
            val status = parseLicenseServiceStatus(rawStatus, responseCode)
            val message = json.optString("message", "")
                .takeIf { it.isNotBlank() }
                ?.take(240)
                ?: defaultMessage(status, responseCode)
            LicenseServiceResponse(
                status = status,
                message = message,
                retryAfterSeconds = retryAfter,
                licenseContent = json.optString("license", json.optString("licenseContent", ""))
                    .takeIf { it.isNotBlank() && it != "null" }
            )
        } catch (error: Exception) {
            LicenseServiceResponse(
                LicenseServiceStatus.UNKNOWN_ERROR,
                when (error) {
                    is java.net.UnknownHostException ->
                        "Server lisensi tidak dapat ditemukan. Periksa koneksi internet."
                    is java.net.SocketTimeoutException ->
                        "Layanan lisensi tidak merespons tepat waktu. Coba lagi."
                    else -> error.message?.take(240)
                        ?: "Layanan lisensi tidak dapat dihubungi."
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

    private fun safeMessage(body: String, fallback: String): String = try {
        val candidate = JSONObject(body).optString("message", "")
        candidate.takeIf { it.isNotBlank() }?.take(240) ?: fallback
    } catch (_: Exception) {
        fallback
    }

    private fun defaultMessage(status: LicenseServiceStatus, httpCode: Int): String = when (status) {
        LicenseServiceStatus.PENDING_VERIFICATION ->
            "Periksa email Anda. Masa trial tujuh hari belum dimulai."
        LicenseServiceStatus.VERIFIED ->
            "Email berhasil diverifikasi. Periksa email untuk file lisensi."
        LicenseServiceStatus.TRIAL_ALREADY_USED ->
            "Trial untuk perangkat ini sudah pernah diterbitkan."
        LicenseServiceStatus.EMAIL_NOT_VERIFIED ->
            "Email belum diverifikasi. Gunakan tautan atau kode verifikasi terbaru."
        LicenseServiceStatus.RATE_LIMITED ->
            "Terlalu banyak permintaan verifikasi. Coba lagi nanti."
        LicenseServiceStatus.ACTIVE ->
            "Status lisensi aktif."
        LicenseServiceStatus.TRIAL_ACTIVE ->
            "Trial sudah aktif. Impor file lisensi yang dikirim ke email."
        LicenseServiceStatus.EXPIRED ->
            "Lisensi telah kedaluwarsa. Perpanjang melalui website."
        LicenseServiceStatus.NOT_FOUND ->
            "Tidak ditemukan permintaan lisensi untuk email dan perangkat ini."
        LicenseServiceStatus.INVALID_SIGNATURE ->
            "Tanda tangan lisensi tidak valid."
        LicenseServiceStatus.HWID_MISMATCH ->
            "Lisensi diterbitkan untuk perangkat lain."
        LicenseServiceStatus.INVALID_FORMAT ->
            "Format lisensi yang dikirim server tidak valid."
        LicenseServiceStatus.UNKNOWN_ERROR ->
            "Layanan lisensi mengembalikan respons yang tidak dikenal (HTTP $httpCode)."
    }

    companion object {
        const val BASE_URL = "https://berkahtigaputeri.co.id"
        const val APPROVED_HOST = "berkahtigaputeri.co.id"
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 10_000
        private const val MAX_RESPONSE_BYTES = 16 * 1024

        fun parseLicenseServiceStatus(raw: String, httpCode: Int): LicenseServiceStatus {
            if (httpCode == 429) return LicenseServiceStatus.RATE_LIMITED
            return when (raw.trim().uppercase(java.util.Locale.ROOT)) {
                "PENDING_VERIFICATION" -> LicenseServiceStatus.PENDING_VERIFICATION
                "VERIFIED", "EMAIL_VERIFIED", "TRIAL_ISSUED" -> LicenseServiceStatus.VERIFIED
                "TRIAL_ALREADY_USED" -> LicenseServiceStatus.TRIAL_ALREADY_USED
                "EMAIL_NOT_VERIFIED" -> LicenseServiceStatus.EMAIL_NOT_VERIFIED
                "RATE_LIMITED", "TOO_MANY_REQUESTS" -> LicenseServiceStatus.RATE_LIMITED
                "ACTIVE" -> LicenseServiceStatus.ACTIVE
                "TRIAL_ACTIVE" -> LicenseServiceStatus.TRIAL_ACTIVE
                "EXPIRED" -> LicenseServiceStatus.EXPIRED
                "NOT_FOUND" -> LicenseServiceStatus.NOT_FOUND
                "INVALID_SIGNATURE" -> LicenseServiceStatus.INVALID_SIGNATURE
                "HWID_MISMATCH" -> LicenseServiceStatus.HWID_MISMATCH
                "INVALID_FORMAT" -> LicenseServiceStatus.INVALID_FORMAT
                else -> LicenseServiceStatus.UNKNOWN_ERROR
            }
        }

        private fun encodeQuery(value: String): String =
            URLEncoder.encode(value, StandardCharsets.UTF_8.name())
    }
}
