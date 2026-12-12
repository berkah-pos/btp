package id.berkahtigaputeri.basicpos.data.preferences

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import id.berkahtigaputeri.basicpos.domain.model.StaticQrisConfiguration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class UserPreferencesRepository(
    context: Context,
    dataStoreName: String = DEFAULT_DATASTORE_NAME
) {
    private val appContext = context.applicationContext
    private val settingsDataStore: DataStore<Preferences> =
        PreferenceDataStoreFactory.create(
            produceFile = { appContext.preferencesDataStoreFile(dataStoreName) }
        )

    private val lowStockThresholdKey = longPreferencesKey("low_stock_threshold")
    private val staticQrisEnabledKey = booleanPreferencesKey("static_qris_enabled")
    private val staticQrisMerchantNameKey = stringPreferencesKey("static_qris_merchant_name")
    private val staticQrisMerchantIdKey = stringPreferencesKey("static_qris_merchant_id")
    private val staticQrisImageFileNameKey = stringPreferencesKey("static_qris_image_file_name")

    val lowStockThreshold: Flow<Long> = settingsDataStore.data.map { preferences ->
        preferences[lowStockThresholdKey] ?: DEFAULT_LOW_STOCK_THRESHOLD
    }

    /**
     * QRIS static configuration is local to this runtime's preference store.
     * The merchant image is copied into app-private storage; no external URI grant,
     * internet connection, payment API, or merchant credential is retained.
     */
    val staticQrisConfiguration: Flow<StaticQrisConfiguration> =
        settingsDataStore.data.map { preferences ->
            val fileName = preferences[staticQrisImageFileNameKey]
            val imageFile = fileName?.let { File(staticQrisDirectory, it) }
            StaticQrisConfiguration(
                enabled = preferences[staticQrisEnabledKey] ?: false,
                merchantName = preferences[staticQrisMerchantNameKey].orEmpty(),
                qrImagePath = imageFile?.takeIf { it.isFile }?.absolutePath,
                merchantId = preferences[staticQrisMerchantIdKey]
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
            )
        }

    suspend fun setLowStockThreshold(value: Long) {
        require(value in MIN_LOW_STOCK_THRESHOLD..MAX_LOW_STOCK_THRESHOLD) {
            "Ambang stok harus berada di antara $MIN_LOW_STOCK_THRESHOLD dan $MAX_LOW_STOCK_THRESHOLD."
        }
        settingsDataStore.edit { preferences ->
            preferences[lowStockThresholdKey] = value
        }
    }

    suspend fun saveStaticQris(
        merchantName: String,
        sourceUri: Uri,
        merchantId: String? = null
    ) {
        val normalizedName = merchantName.trim()
        val normalizedMerchantId = normalizeMerchantId(merchantId)
        require(normalizedName.isNotEmpty()) { "Nama merchant QRIS wajib diisi." }
        require(normalizedName.length <= MAX_MERCHANT_NAME_LENGTH) {
            "Nama merchant QRIS maksimal $MAX_MERCHANT_NAME_LENGTH karakter."
        }

        val previousFileName = settingsDataStore.data.first()[staticQrisImageFileNameKey]
        val importedFileName = importStaticQrImage(sourceUri)
        try {
            settingsDataStore.edit { preferences ->
                // A newly uploaded image is kept disabled until the merchant checks the
                // displayed QR and verifies that the registered merchant identity matches.
                preferences[staticQrisEnabledKey] = false
                preferences[staticQrisMerchantNameKey] = normalizedName
                if (normalizedMerchantId == null) {
                    preferences.remove(staticQrisMerchantIdKey)
                } else {
                    preferences[staticQrisMerchantIdKey] = normalizedMerchantId
                }
                preferences[staticQrisImageFileNameKey] = importedFileName
            }
        } catch (error: Exception) {
            File(staticQrisDirectory, importedFileName).delete()
            throw error
        }
        previousFileName
            ?.takeIf { it != importedFileName }
            ?.let { File(staticQrisDirectory, it).delete() }
    }

    suspend fun setStaticQrisEnabled(enabled: Boolean) {
        if (enabled) {
            val current = staticQrisConfiguration.first()
            require(current.isConfigured) {
                "Unggah QRIS Statis resmi yang digunakan usaha ini dan isi nama merchant sebelum mengaktifkannya."
            }
        }
        settingsDataStore.edit { preferences ->
            preferences[staticQrisEnabledKey] = enabled
        }
    }

    suspend fun removeStaticQris() {
        val previousFileName = settingsDataStore.data.first()[staticQrisImageFileNameKey]
        settingsDataStore.edit { preferences ->
            preferences[staticQrisEnabledKey] = false
            preferences.remove(staticQrisMerchantNameKey)
            preferences.remove(staticQrisMerchantIdKey)
            preferences.remove(staticQrisImageFileNameKey)
        }
        previousFileName?.let { File(staticQrisDirectory, it).delete() }
    }

    private fun normalizeMerchantId(merchantId: String?): String? {
        val normalized = merchantId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        require(normalized.length <= MAX_MERCHANT_ID_LENGTH) {
            "ID merchant QRIS maksimal $MAX_MERCHANT_ID_LENGTH karakter."
        }
        require(normalized.none { Character.isISOControl(it) }) {
            "ID merchant QRIS tidak boleh berisi karakter kontrol."
        }
        return normalized
    }

    private suspend fun importStaticQrImage(sourceUri: Uri): String =
        withContext(Dispatchers.IO) {
            val resolver = appContext.contentResolver
            val extension = when (resolver.getType(sourceUri)?.lowercase()) {
                "image/png" -> "png"
                "image/jpeg", "image/jpg" -> "jpg"
                "image/webp" -> "webp"
                else -> throw IllegalArgumentException(
                    "Format gambar QRIS harus PNG, JPEG, atau WebP."
                )
            }
            if (!staticQrisDirectory.exists()) {
                check(staticQrisDirectory.mkdirs()) { "Folder QRIS lokal tidak dapat dibuat." }
            }

            val fileName = "qris-${UUID.randomUUID()}.$extension"
            val target = File(staticQrisDirectory, fileName)
            val temporary = File(staticQrisDirectory, ".$fileName.tmp")
            try {
                val input = resolver.openInputStream(sourceUri)
                    ?: throw IllegalArgumentException("File QRIS tidak dapat dibaca.")
                input.use { source ->
                    FileOutputStream(temporary).use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var totalBytes = 0L
                        while (true) {
                            val count = source.read(buffer)
                            if (count < 0) break
                            totalBytes += count
                            require(totalBytes <= MAX_QRIS_IMAGE_BYTES) {
                                "Ukuran gambar QRIS maksimal 8 MB."
                            }
                            output.write(buffer, 0, count)
                        }
                        output.fd.sync()
                    }
                }

                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(temporary.absolutePath, bounds)
                require(
                    bounds.outWidth in MIN_QRIS_IMAGE_DIMENSION..MAX_QRIS_IMAGE_DIMENSION &&
                        bounds.outHeight in MIN_QRIS_IMAGE_DIMENSION..MAX_QRIS_IMAGE_DIMENSION
                ) {
                    "Gambar QRIS tidak valid atau dimensinya di luar batas yang didukung."
                }
                check(temporary.renameTo(target)) {
                    "Gambar QRIS tidak dapat disimpan ke penyimpanan lokal."
                }
                fileName
            } catch (error: Exception) {
                temporary.delete()
                target.delete()
                throw error
            }
        }

    private val staticQrisDirectory: File
        get() = File(appContext.filesDir, "qris-static")

    companion object {
        const val DEFAULT_DATASTORE_NAME = "berkah_pos_settings"
        const val DEFAULT_LOW_STOCK_THRESHOLD = 5L
        const val MIN_LOW_STOCK_THRESHOLD = 0L
        const val MAX_LOW_STOCK_THRESHOLD = 1_000_000L
        const val MAX_MERCHANT_NAME_LENGTH = 100
        const val MAX_MERCHANT_ID_LENGTH = 64
        const val MAX_QRIS_IMAGE_BYTES = 8L * 1024L * 1024L
        const val MIN_QRIS_IMAGE_DIMENSION = 96
        const val MAX_QRIS_IMAGE_DIMENSION = 4096
    }
}
