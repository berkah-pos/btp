package id.berkahtigaputeri.basicpos.data.licensing

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

sealed class LicenseFileReadResult {
    data class Content(val text: String) : LicenseFileReadResult()
    data class Invalid(val message: String) : LicenseFileReadResult()
}

fun interface LicenseContentReader {
    suspend fun read(uri: Uri): LicenseFileReadResult
}

class AndroidLicenseContentReader(
    context: Context,
    private val maximumBytes: Int = LicenseFileParser.MAX_FILE_LENGTH
) : LicenseContentReader {
    private val resolver: ContentResolver = context.applicationContext.contentResolver

    override suspend fun read(uri: Uri): LicenseFileReadResult = withContext(Dispatchers.IO) {
        try {
            val displayName = resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use(::readDisplayName)
            if (!LicenseFileNamePolicy.accepts(displayName)) {
                return@withContext LicenseFileReadResult.Invalid(
                    "Pilih file dengan ekstensi .btplic. Jenis MIME penyedia file tidak digunakan sebagai bukti."
                )
            }

            val stream = resolver.openInputStream(uri)
                ?: return@withContext LicenseFileReadResult.Invalid("File lisensi tidak dapat dibuka.")
            val bytes = stream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > maximumBytes) {
                        return@withContext LicenseFileReadResult.Invalid(
                            "File lisensi melebihi batas 64 KiB."
                        )
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            try {
                val decoder = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                LicenseFileReadResult.Content(
                    decoder.decode(ByteBuffer.wrap(bytes)).toString()
                )
            } finally {
                bytes.fill(0)
            }
        } catch (error: Exception) {
            LicenseFileReadResult.Invalid(
                error.message?.take(240) ?: "File lisensi tidak dapat dibaca."
            )
        }
    }

    private fun readDisplayName(cursor: Cursor): String? =
        if (cursor.moveToFirst()) {
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0) cursor.getString(index) else null
        } else {
            null
        }
}

object LicenseFileNamePolicy {
    fun accepts(displayName: String?): Boolean =
        !displayName.isNullOrBlank() &&
            displayName.trim().endsWith(".btplic", ignoreCase = true) &&
            displayName.none { it == '/' || it == '\\' || Character.isISOControl(it) }
}
