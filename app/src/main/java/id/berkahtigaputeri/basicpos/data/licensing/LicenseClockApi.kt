package id.berkahtigaputeri.basicpos.data.licensing

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import javax.net.ssl.HttpsURLConnection

data class LicensePublicConfig(
    val serverTimeUtc: String,
    val graceDays: Int
)

data class LicenseClockApiResult(
    val config: LicensePublicConfig? = null,
    val serverTimeUtc: String? = null,
    val errorCode: String? = null,
    val message: String = ""
)

interface LicenseClockApi {
    suspend fun fetchConfig(): LicenseClockApiResult
    suspend fun redeemClockRecovery(token: String, email: String, hwid: String): LicenseClockApiResult
}

/** HTTPS-only client for trusted time and one-time owner recovery. No POS data is sent. */
class HttpLicenseClockApi(
    private val baseUrl: String = BASE_URL
) : LicenseClockApi {
    override suspend fun fetchConfig(): LicenseClockApiResult = withContext(Dispatchers.IO) {
        request("GET", "/api/config", null) { data ->
            val serverTime = data.optString("server_time_utc", "")
            val grace = data.optInt("grace_days", DEFAULT_GRACE_DAYS)
            require(serverTime.isNotBlank()) { "data.server_time_utc tidak tersedia." }
            require(grace >= 0) { "grace_days tidak valid." }
            LicenseClockApiResult(
                config = LicensePublicConfig(serverTime, grace),
                serverTimeUtc = serverTime
            )
        }
    }

    override suspend fun redeemClockRecovery(
        token: String,
        email: String,
        hwid: String
    ): LicenseClockApiResult = withContext(Dispatchers.IO) {
        require(token.isNotBlank() && email.isNotBlank() && hwid.matches(Regex("[0-9a-f]{64}"))) {
            "Token pemulihan, email, atau HWID tidak valid."
        }
        val body = JSONObject()
            .put("token", token)
            .put("email", email)
            .put("hwid", hwid)
        request("POST", "/api/license/clock-recovery/redeem", body.toString()) { data ->
            val serverTime = data.optString("server_time_utc", "")
            require(serverTime.isNotBlank()) { "server_time_utc tidak tersedia dari redeem." }
            LicenseClockApiResult(serverTimeUtc = serverTime)
        }
    }

    private suspend fun request(
        method: String,
        path: String,
        body: String?,
        parseData: (JSONObject) -> LicenseClockApiResult
    ): LicenseClockApiResult = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val url = URL(baseUrl.trimEnd('/') + path)
            require(url.protocol.equals("https", ignoreCase = true)) {
                "Layanan lisensi hanya boleh diakses melalui HTTPS."
            }
            require(url.host.equals(APPROVED_HOST, ignoreCase = true) &&
                (url.port == -1 || url.port == 443) &&
                url.userInfo == null && url.ref == null
            ) { "Host layanan lisensi tidak diizinkan." }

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
            val code = connection.responseCode
            if (code in 300..399) {
                return@withContext LicenseClockApiResult(
                    errorCode = "INVALID_CONFIG",
                    message = "Redirect layanan waktu dihentikan demi keamanan."
                )
            }
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(2048)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_RESPONSE_BYTES) { "Respons layanan waktu terlalu besar." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: byteArrayOf()
            val json = JSONObject(String(bytes, StandardCharsets.UTF_8))
            if (code !in 200..299 || !json.optBoolean("ok", false)) {
                val error = json.optJSONObject("error")
                return@withContext LicenseClockApiResult(
                    errorCode = error?.optString("code")?.takeIf(String::isNotBlank)
                        ?: "INVALID_CONFIG",
                    message = error?.optString("message")?.takeIf(String::isNotBlank)
                        ?: "Layanan waktu tidak tersedia (HTTP $code)."
                )
            }
            val data = json.optJSONObject("data")
                ?: throw IllegalArgumentException("Envelope API tidak memuat data.")
            parseData(data)
        } catch (error: Exception) {
            LicenseClockApiResult(
                errorCode = "INVALID_CONFIG",
                message = error.message?.take(240) ?: "Layanan waktu tidak dapat dihubungi."
            )
        } finally {
            connection?.disconnect()
        }
    }

    companion object {
        const val BASE_URL = "https://berkahtigaputeri.co.id"
        const val APPROVED_HOST = "berkahtigaputeri.co.id"
        const val DEFAULT_GRACE_DAYS = 3
        private const val CONNECT_TIMEOUT_MS = 8_000
        private const val READ_TIMEOUT_MS = 8_000
        private const val MAX_RESPONSE_BYTES = 16 * 1024
    }
}
