package id.berkahtigaputeri.basicpos.data.update

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

data class DownloadDigest(
    val bytesWritten: Long,
    val sha256: String
)

object UpdateIntegrity {
    fun copyAndHash(
        input: InputStream,
        destination: File,
        maximumBytes: Long
    ): DownloadDigest {
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        input.use { source ->
            destination.outputStream().buffered().use { output ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= maximumBytes) { "Ukuran unduhan melebihi batas yang diizinkan." }
                    digest.update(buffer, 0, count)
                    output.write(buffer, 0, count)
                }
                output.flush()
            }
        }
        return DownloadDigest(
            bytesWritten = total,
            sha256 = digest.digest().joinToString("") { "%02x".format(it) }
        )
    }

    /**
     * Promotes a completely downloaded and verified temporary file into its final name.
     *
     * Both files must be in the same directory so the filesystem can perform one rename
     * operation. On Android/Linux this maps to an atomic same-filesystem rename, which
     * replaces an existing destination without first deleting it. If the rename fails,
     * the previous destination and the temporary file are left untouched.
     */
    fun promoteVerifiedDownload(
        temporaryFile: File,
        destinationFile: File,
        moveFile: (File, File) -> Boolean = { source, destination ->
            source.renameTo(destination)
        }
    ): Boolean {
        val temporaryParent = temporaryFile.absoluteFile.parentFile?.canonicalFile
            ?: return false
        val destinationParent = destinationFile.absoluteFile.parentFile?.canonicalFile
            ?: return false
        if (temporaryParent != destinationParent ||
            temporaryFile.canonicalFile == destinationFile.canonicalFile ||
            !temporaryFile.isFile ||
            destinationFile.isDirectory
        ) {
            return false
        }

        return try {
            moveFile(temporaryFile, destinationFile) &&
                destinationFile.isFile &&
                !temporaryFile.exists()
        } catch (_: SecurityException) {
            false
        } catch (_: java.io.IOException) {
            false
        }
    }

    /** Removes partial output on size, I/O, or stream interruption failures. */
    fun copyAndHashSafely(
        input: InputStream,
        destination: File,
        maximumBytes: Long
    ): DownloadDigest = try {
        copyAndHash(input, destination, maximumBytes)
    } catch (error: Exception) {
        destination.delete()
        throw error
    }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    fun matches(bytes: ByteArray, expectedLowercaseSha256: String): Boolean =
        expectedLowercaseSha256.matches(Regex("[0-9a-f]{64}")) &&
            sha256(bytes) == expectedLowercaseSha256
}
