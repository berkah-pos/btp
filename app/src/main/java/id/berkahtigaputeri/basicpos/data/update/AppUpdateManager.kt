package id.berkahtigaputeri.basicpos.data.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import id.berkahtigaputeri.basicpos.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import javax.net.ssl.HttpsURLConnection

data class VersionManifest(
    val versionCode: Long,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val releaseNotes: String
)

sealed class UpdateCheckResult {
    data class Available(val manifest: VersionManifest) : UpdateCheckResult()
    data object UpToDate : UpdateCheckResult()
    data class Unavailable(val message: String) : UpdateCheckResult()
    data object UnsupportedBuild : UpdateCheckResult()
}

sealed class UpdateDownloadResult {
    data class Ready(val file: File) : UpdateDownloadResult()
    data class Failed(val message: String) : UpdateDownloadResult()
}

enum class InstallerLaunchResult {
    LAUNCHED,
    UNKNOWN_SOURCES_PERMISSION_REQUIRED
}

object VersionManifestValidator {
    private val expectedKeys = setOf(
        "versionCode",
        "versionName",
        "apkUrl",
        "sha256",
        "releaseNotes"
    )

    fun validate(fields: Map<String, Any?>): VersionManifest {
        require(fields.keys == expectedKeys) {
            "Manifest harus berisi tepat lima field versi yang ditentukan."
        }
        val rawVersionCode = fields["versionCode"]
        require(rawVersionCode is Byte || rawVersionCode is Short ||
            rawVersionCode is Int || rawVersionCode is Long
        ) { "versionCode harus berupa integer tanpa pecahan." }
        val versionCode = rawVersionCode.toLong()
        require(versionCode in 1L..2_100_000_000L) {
            "versionCode harus berupa integer positif dalam batas Android."
        }

        val versionName = fields["versionName"] as? String
            ?: throw IllegalArgumentException("versionName tidak valid.")
        require(versionName.isNotBlank() && versionName.length <= 80) {
            "versionName kosong atau terlalu panjang."
        }
        require(!versionName.contains("qa", ignoreCase = true) &&
            !versionName.contains("debug", ignoreCase = true)
        ) { "Manifest tidak boleh menunjuk build QA atau DEBUG." }

        val apkUrl = fields["apkUrl"] as? String
            ?: throw IllegalArgumentException("apkUrl tidak valid.")
        require(isApprovedHttpsUrl(apkUrl)) {
            "APK harus berasal dari host HTTPS BERKAH POS yang disetujui."
        }

        val sha256 = fields["sha256"] as? String
            ?: throw IllegalArgumentException("sha256 tidak valid.")
        require(sha256.matches(Regex("[0-9a-f]{64}"))) {
            "SHA-256 harus berupa 64 karakter hexadecimal lowercase."
        }

        val releaseNotes = fields["releaseNotes"] as? String
            ?: throw IllegalArgumentException("releaseNotes tidak valid.")
        require(releaseNotes.length <= 5_000) { "releaseNotes terlalu panjang." }

        return VersionManifest(versionCode, versionName, apkUrl, sha256, releaseNotes)
    }

    fun parseJson(content: String): VersionManifest {
        val json = JSONObject(content)
        val keys = json.keys().asSequence().toSet()
        require(keys == expectedKeys) {
            "Manifest harus berisi tepat lima field versi yang ditentukan."
        }
        val rawVersionCode = json.get("versionCode")
        require(rawVersionCode is Number) { "versionCode harus berupa angka." }
        return validate(
            mapOf(
                "versionCode" to rawVersionCode,
                "versionName" to json.opt("versionName"),
                "apkUrl" to json.opt("apkUrl"),
                "sha256" to json.opt("sha256"),
                "releaseNotes" to json.opt("releaseNotes")
            )
        )
    }

    fun areManifestResponsesByteIdentical(
        versionJson: ByteArray,
        apiVersionJson: ByteArray
    ): Boolean = versionJson.contentEquals(apiVersionJson)

    fun parseMatchingManifests(versionJson: ByteArray, apiVersionJson: ByteArray): VersionManifest {
        require(areManifestResponsesByteIdentical(versionJson, apiVersionJson)) {
            "/version.json dan /api/version tidak mengembalikan manifest byte-identik."
        }
        val text = versionJson.toString(Charsets.UTF_8)
        return parseJson(text)
    }

    fun shouldOfferUpdate(installedVersionCode: Long, manifest: VersionManifest): Boolean =
        manifest.versionCode > installedVersionCode

    fun isApprovedHttpsUrl(value: String): Boolean = try {
        val uri = URI(value)
        uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals(APPROVED_DOWNLOAD_HOST, ignoreCase = true) &&
            (uri.port == -1 || uri.port == 443) &&
            uri.userInfo == null &&
            uri.fragment == null &&
            !uri.path.isNullOrBlank()
    } catch (_: Exception) {
        false
    }

    const val APPROVED_DOWNLOAD_HOST = "berkahtigaputeri.co.id"
}

class AndroidAppUpdateManager(
    context: Context,
    private val buildType: String = BuildConfig.BUILD_TYPE
) {
    private val appContext = context.applicationContext

    suspend fun checkForUpdate(): UpdateCheckResult = withContext(Dispatchers.IO) {
        if (!isProductionBuild()) return@withContext UpdateCheckResult.UnsupportedBuild
        try {
            val versionJson = fetchManifestBytes(VERSION_MANIFEST_URL)
            val apiVersionJson = fetchManifestBytes(API_VERSION_URL)
            val manifest = VersionManifestValidator.parseMatchingManifests(
                versionJson,
                apiVersionJson
            )
            val installedVersionCode = installedVersionCode()
            if (VersionManifestValidator.shouldOfferUpdate(installedVersionCode, manifest)) {
                UpdateCheckResult.Available(manifest)
            } else {
                UpdateCheckResult.UpToDate
            }
        } catch (error: Exception) {
            UpdateCheckResult.Unavailable(
                error.message?.take(240) ?: "Pemeriksaan pembaruan gagal."
            )
        }
    }

    suspend fun downloadAndVerify(manifest: VersionManifest): UpdateDownloadResult =
        withContext(Dispatchers.IO) {
            if (!isProductionBuild()) {
                return@withContext UpdateDownloadResult.Failed(
                    "Pembaruan hanya tersedia untuk Production Signed APK."
                )
            }
            if (!VersionManifestValidator.isApprovedHttpsUrl(manifest.apkUrl)) {
                return@withContext UpdateDownloadResult.Failed("URL APK tidak diizinkan.")
            }
            val directory = File(appContext.filesDir, UPDATE_DIRECTORY)
            if (!directory.exists() && !directory.mkdirs()) {
                return@withContext UpdateDownloadResult.Failed(
                    "Folder pembaruan internal tidak dapat dibuat."
                )
            }
            val outputFile = File(directory, "berkah-pos-update-${manifest.versionCode}.apk")
            val temporaryFile = File(directory, "berkah-pos-update-${manifest.versionCode}.apk.download")
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(manifest.apkUrl).openConnection() as HttpsURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                }
                val responseCode = connection.responseCode
                if (responseCode !in 200..299) {
                    return@withContext UpdateDownloadResult.Failed(
                        if (responseCode in 300..399) {
                            "Server mengarahkan unduhan APK ke host lain. Redirect dihentikan."
                        } else {
                            "Unduhan APK gagal (HTTP $responseCode)."
                        }
                    )
                }
                val declaredLength = connection.contentLengthLong
                if (declaredLength > MAX_APK_BYTES) {
                    return@withContext UpdateDownloadResult.Failed("Ukuran APK melebihi batas 150 MiB.")
                }
                val availableBytes = StatFs(directory.absolutePath).availableBytes
                if (declaredLength > 0L && availableBytes < declaredLength) {
                    return@withContext UpdateDownloadResult.Failed(
                        "Ruang penyimpanan perangkat tidak mencukupi untuk APK."
                    )
                }

                require(VersionManifestValidator.shouldOfferUpdate(installedVersionCode(), manifest)) {
                    "versionCode manifest bukan pembaruan yang lebih baru dari aplikasi terpasang."
                }
                val result = UpdateIntegrity.copyAndHashSafely(
                    connection.inputStream,
                    temporaryFile,
                    MAX_APK_BYTES
                )
                require(result.bytesWritten > 0L) { "File APK kosong." }
                require(declaredLength < 0L || result.bytesWritten == declaredLength) {
                    "Ukuran APK yang diunduh tidak sesuai dengan Content-Length."
                }
                require(result.sha256 == manifest.sha256) {
                    "Checksum APK tidak cocok dengan manifest."
                }
                verifyDownloadedPackage(temporaryFile, manifest)
                require(UpdateIntegrity.promoteVerifiedDownload(temporaryFile, outputFile)) {
                    "File APK terverifikasi tidak dapat dipromosikan; file pembaruan sebelumnya tetap dipertahankan."
                }
                UpdateDownloadResult.Ready(outputFile)
            } catch (error: Exception) {
                // Only the unpromoted partial file is disposable. Never delete the
                // previous verified destination from generic failure cleanup.
                temporaryFile.delete()
                UpdateDownloadResult.Failed(
                    error.message?.take(240) ?: "Unduhan APK tidak dapat diverifikasi."
                )
            } finally {
                connection?.disconnect()
            }
        }

    fun installDownloadedUpdate(file: File): InstallerLaunchResult {
        require(isProductionBuild()) {
            "Instalasi pembaruan hanya tersedia pada Production Signed APK."
        }
        val expectedDirectory = File(appContext.filesDir, UPDATE_DIRECTORY).canonicalFile
        require(
            file.isFile &&
                file.canonicalFile.parentFile == expectedDirectory &&
                file.name.matches(Regex("berkah-pos-update-[1-9][0-9]{0,9}\\.apk"))
        ) {
            "File pembaruan tidak berada di folder internal aplikasi atau bukan APK final yang dikenal."
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !appContext.packageManager.canRequestPackageInstalls()
        ) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${appContext.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(settingsIntent)
            return InstallerLaunchResult.UNKNOWN_SOURCES_PERMISSION_REQUIRED
        }

        val contentUri = FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            file
        )
        val installIntent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            setDataAndType(contentUri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(Intent.EXTRA_RETURN_RESULT, true)
        }
        appContext.startActivity(installIntent)
        return InstallerLaunchResult.LAUNCHED
    }

    private fun isProductionBuild(): Boolean =
        buildType == "release" && appContext.packageName == EXPECTED_APPLICATION_ID

    private fun verifyDownloadedPackage(file: File, manifest: VersionManifest) {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        val archive = appContext.packageManager.getPackageArchiveInfo(file.absolutePath, flags)
            ?: throw IllegalArgumentException("File yang diunduh bukan APK Android yang valid.")
        require(archive.packageName == EXPECTED_APPLICATION_ID) {
            "Application ID APK tidak cocok dengan BERKAH POS Production."
        }
        require(PackageInfoCompat.getLongVersionCode(archive) == manifest.versionCode) {
            "versionCode APK tidak cocok dengan manifest."
        }
        require(archive.versionName == manifest.versionName) {
            "versionName APK tidak cocok dengan manifest."
        }
        require(!archive.versionName.orEmpty().contains("qa", ignoreCase = true) &&
            !archive.versionName.orEmpty().contains("debug", ignoreCase = true)
        ) { "APK QA atau DEBUG tidak dapat dipasang sebagai pembaruan produksi." }
        require((archive.applicationInfo?.flags ?: 0) and
            android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0
        ) { "APK DEBUG tidak dapat dipasang sebagai pembaruan produksi." }

        val installedInfo = appContext.packageManager.getPackageInfo(appContext.packageName, flags)
        val installedSigners = signerCertificates(installedInfo)
            .map { UpdateIntegrity.sha256(it.toByteArray()) }
            .toSet()
        val downloadedSigners = signerCertificates(archive)
            .map { UpdateIntegrity.sha256(it.toByteArray()) }
            .toSet()
        require(installedSigners.isNotEmpty() && installedSigners == downloadedSigners) {
            "Sertifikat penandatangan APK berbeda dari aplikasi Production yang terpasang."
        }
    }

    private fun signerCertificates(info: PackageInfo): Array<Signature> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners ?: emptyArray()
        } else {
            @Suppress("DEPRECATION")
            info.signatures ?: emptyArray()
        }

    private fun installedVersionCode(): Long {
        val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
        return PackageInfoCompat.getLongVersionCode(info)
    }

    private fun fetchManifestBytes(manifestUrl: String): ByteArray {
        val uri = URI(manifestUrl)
        require(uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals(VersionManifestValidator.APPROVED_DOWNLOAD_HOST, ignoreCase = true) &&
            (uri.port == -1 || uri.port == 443) && uri.userInfo == null &&
            uri.path in setOf("/version.json", "/api/version")
        ) { "URL manifest tidak diizinkan." }

        var connection: HttpsURLConnection? = null
        try {
            connection = (URL(manifestUrl).openConnection() as HttpsURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
                instanceFollowRedirects = false
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
            }
            val code = connection.responseCode
            require(code in 200..299) {
                if (code in 300..399) {
                    "Manifest mengarahkan ke alamat lain (HTTP $code). Redirect tidak diikuti."
                } else {
                    "Manifest tidak tersedia pada $manifestUrl (HTTP $code)."
                }
            }
            return readBoundedManifestBytes(connection.inputStream)
        } finally {
            connection?.disconnect()
        }
    }

    private fun readBoundedManifestBytes(input: java.io.InputStream): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(2048)
        var total = 0
        input.use { source ->
            while (true) {
                val count = source.read(buffer)
                if (count < 0) break
                total += count
                require(total <= MAX_MANIFEST_CHARS) { "Manifest pembaruan terlalu besar." }
                output.write(buffer, 0, count)
            }
        }
        return output.toByteArray()
    }

    companion object {
        const val EXPECTED_APPLICATION_ID = "id.co.berkahtigaputeri.btp"
        const val VERSION_MANIFEST_URL = "https://berkahtigaputeri.co.id/version.json"
        const val API_VERSION_URL = "https://berkahtigaputeri.co.id/api/version"
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        const val UPDATE_DIRECTORY = "updates"
        const val MAX_APK_BYTES = 150L * 1024L * 1024L
        private const val MAX_MANIFEST_CHARS = 16 * 1024
    }
}
