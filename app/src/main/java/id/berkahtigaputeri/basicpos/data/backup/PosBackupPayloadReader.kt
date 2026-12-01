package id.berkahtigaputeri.basicpos.data.backup

/**
 * Opens either the current authenticated backup envelope or a legacy plaintext JSON payload.
 *
 * The returned byte array belongs to the caller and must be cleared after parsing.
 */
internal object PosBackupPayloadReader {
    fun unwrap(fileBytes: ByteArray, password: CharArray?): ByteArray {
        try {
            return if (PosBackupEncryption.isEncryptedBackup(fileBytes)) {
                val suppliedPassword = password
                    ?: throw IllegalArgumentException(
                        "File backup terenkripsi memerlukan kata sandi."
                    )
                PosBackupEncryption.decrypt(fileBytes, suppliedPassword)
            } else {
                require(password == null || password.all { it.isWhitespace() }) {
                    "File JSON lama tidak dienkripsi. Kosongkan kata sandi untuk memulihkannya."
                }
                fileBytes
            }
        } catch (error: Exception) {
            fileBytes.fill(0)
            throw error
        } finally {
            password?.fill('\u0000')
        }
    }
}
